package com.example.cotalkproject.net;

import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 单个服务器的 TCP 连接：join、NDJSON 收发与心跳。
 * 重连策略由 SessionManager 统一管理。
 */
public class ServerConnection {

    private static final long HEARTBEAT_INTERVAL_MS = 25_000L;
    private static final int MAX_MISSED_PONGS = 2;

    private final String host;
    private final int port;
    private final ConnectionListener listener;

    private Socket socket;
    private FrameReader reader;
    private BufferedWriter writer;
    private final Object heartbeatLock = new Object();
    private ScheduledExecutorService heartbeat;

    private volatile boolean connected;
    private volatile boolean manuallyClosed;
    private volatile boolean versionMismatch;

    boolean hasVersionMismatch() {
        return versionMismatch;
    }
    private volatile long lastPongAt;
    private volatile long lastPingAt;
    private volatile int missedPongs;

    public ServerConnection(String host, int port, ConnectionListener listener) {
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    /**
     * 完成 TCP 连接与连接密钥握手，返回 hello_ok。调用方应在 IO 线程执行。
     */
    public JSONObject connectHandshake(String authKey,
                                       int clientVersionCode,
                                       String clientVersionName) throws Exception {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 8000);
        socket.setTcpNoDelay(true);
        socket.setKeepAlive(true);
        socket.setSoTimeout(10000);

        reader = new FrameReader(socket.getInputStream());
        writer = new BufferedWriter(new OutputStreamWriter(
                socket.getOutputStream(), StandardCharsets.UTF_8));

        JSONObject helloOk = handshake(
                authKey, clientVersionCode, clientVersionName);
        socket.setSoTimeout(0);
        return helloOk;
    }

    /**
     * 在已完成握手的连接上发送 JOIN，返回 join_ok。
     */
    public JSONObject join(String nickname,
                           String clientTag,
                           String avatarData,
                           String signature) throws Exception {
        JSONObject joinData = new JSONObject();
        joinData.put("nickname", nickname);
        joinData.put("clientTag", clientTag);
        if (signature != null && !signature.isEmpty()) {
            joinData.put("signature", signature);
        }
        if (socket.getLocalAddress() != null) {
            joinData.put("clientIp",
                    socket.getLocalAddress().getHostAddress());
        }
        if (avatarData != null && !avatarData.isEmpty()) {
            joinData.put("avatar", avatarData);
        }
        JSONObject joinFrame = Protocol.frame(Protocol.JOIN, joinData);
        joinFrame.put("reqId", "join-" + System.currentTimeMillis());
        send(joinFrame);

        JSONObject response = reader.required();
        String type = response.optString("type", "");
        if (Protocol.ERROR.equals(type)) {
            throwServerError(response, "加入失败");
        }
        if (!Protocol.JOIN_OK.equals(type)) {
            throw new IOException("服务器返回异常：" + type);
        }
        socket.setSoTimeout(0);
        return response;
    }

    public JSONObject identityLogin(String username, String password)
            throws Exception {
        JSONObject data = new JSONObject();
        data.put("username", username == null ? "" : username);
        data.put("password", password == null ? "" : password);
        return identityRequest(Protocol.IDENTITY_LOGIN, data);
    }

    public JSONObject identityRegister(String username,
                                       String password,
                                       String nickname,
                                       String adminProof) throws Exception {
        JSONObject data = new JSONObject();
        data.put("username", username == null ? "" : username);
        data.put("password", password == null ? "" : password);
        data.put("nickname", nickname == null ? "" : nickname);
        if (adminProof != null && !adminProof.isEmpty()) {
            data.put("adminProof", adminProof);
        }
        return identityRequest(Protocol.IDENTITY_REGISTER, data);
    }

    public JSONObject identityAdminChallenge() throws Exception {
        JSONObject frame = Protocol.frame(
                Protocol.IDENTITY_ADMIN_CHALLENGE_REQ, new JSONObject());
        frame.put("reqId", "identity-admin-" + System.currentTimeMillis());
        send(frame);
        return readFrameChecked();
    }

    public JSONObject waitForIdentityApproved() throws Exception {
        for (int i = 0; i < 600; i++) {
            JSONObject frame = readFrameChecked();
            String type = frame.optString("type", "");
            if (Protocol.IDENTITY_APPROVED.equals(type)) {
                return frame;
            }
            if (Protocol.ERROR.equals(type)
                    || Protocol.IDENTITY_REJECTED.equals(type)) {
                throwServerError(frame, "身份审核失败");
            }
        }
        throw new IOException("等待身份审核超时");
    }

    private JSONObject identityRequest(String type, JSONObject data)
            throws Exception {
        JSONObject frame = Protocol.frame(type, data);
        frame.put("reqId", "identity-" + System.currentTimeMillis());
        send(frame);
        return readFrameChecked();
    }

    private JSONObject readFrameChecked() throws Exception {
        JSONObject frame = reader.required();
        if (Protocol.ERROR.equals(frame.optString("type", ""))) {
            throwServerError(frame, "身份验证失败");
        }
        return frame;
    }

    /**
     * 兼容旧调用：握手后直接 JOIN（无身份验证）。
     */
    public JSONObject connectAndJoin(String nickname,
                                     String clientTag,
                                     String avatarData,
                                     String signature,
                                     String authKey,
                                     int clientVersionCode,
                                     String clientVersionName) throws Exception {
        connectHandshake(authKey, clientVersionCode, clientVersionName);
        return join(nickname, clientTag, avatarData, signature);
    }

    private JSONObject handshake(String authKey,
                                 int clientVersionCode,
                                 String clientVersionName) throws Exception {
        JSONObject helloData = new JSONObject();
        helloData.put("clientVersionCode", clientVersionCode);
        helloData.put("clientVersionName", clientVersionName);

        String reqId = "hello-" + System.currentTimeMillis();
        JSONObject hello = Protocol.frame(Protocol.HELLO, helloData);
        hello.put("reqId", reqId);
        send(hello);

        JSONObject challenge = reader.required();
        throwIfError(challenge);
        if (!Protocol.AUTH_CHALLENGE.equals(challenge.optString("type", ""))) {
            throw new IOException("服务器未返回密钥挑战");
        }

        JSONObject challengeData = challenge.optJSONObject("data");
        checkHandshakeVersion(challengeData);
        String nonceBase64 = challengeData == null
                ? ""
                : challengeData.optString("nonce", "");
        if (nonceBase64.isEmpty()) {
            throw new IOException("服务器密钥挑战为空");
        }

        byte[] nonce = Base64.decode(nonceBase64, Base64.NO_WRAP);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(
                authKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String proof = Base64.encodeToString(
                mac.doFinal(nonce), Base64.NO_WRAP);

        JSONObject authData = new JSONObject();
        authData.put("proof", proof);
        JSONObject auth = Protocol.frame(Protocol.AUTH_RESPONSE, authData);
        auth.put("reqId", reqId);
        send(auth);

        JSONObject ok = reader.required();
        throwIfError(ok);
        if (!Protocol.HELLO_OK.equals(ok.optString("type", ""))) {
            throw new IOException("服务器未确认密钥验证");
        }
        checkHandshakeVersion(ok.optJSONObject("data"));
        return ok;
    }

    private static void checkHandshakeVersion(JSONObject data) throws VersionMismatchException {
        if (data == null || !data.has("serverVersionCode")) {
            return;
        }
        String value = data.optString("serverVersionCode", "");
        double version;
        try {
            version = Double.parseDouble(value);
        } catch (NumberFormatException ignored) {
            return; // 无明确版本时仍由 JOIN 复核。
        }
        if (version < Protocol.MIN_SERVER_VERSION_CODE
                || version > Protocol.MAX_SERVER_VERSION_CODE) {
            throw new VersionMismatchException("服务端版本不兼容，请检查客户端和服务端版本");
        }
    }

    private void throwIfError(JSONObject frame) throws IOException {
        if (!Protocol.ERROR.equals(frame.optString("type", ""))) {
            return;
        }
        throwServerError(frame, "服务器拒绝连接");
    }

    static final class IdentityDeniedException extends IOException {
        IdentityDeniedException(String message) {
            super(message);
        }
    }

    private void throwServerError(JSONObject frame, String fallback) throws IOException {
        JSONObject data = frame.optJSONObject("data");
        String message = data == null
                ? fallback
                : data.optString("message", fallback);
        int code = data == null ? 0 : data.optInt("code", 0);
        // 旧服务端限流、内部错误也使用 2031，不能仅凭错误码删除凭据。
        if (data != null && String.valueOf(Protocol.ERR_IDENTITY_FAILED)
                .equals(data.optString("code", ""))
                && ("用户名或密码错误".equals(message) || "账号状态不可用".equals(message))) {
            throw new IdentityDeniedException(message);
        }
        if (code == Protocol.ERR_AUTH_FAILED) {
            throw new AuthKeyException(message);
        }
        if (data != null
                && (code == Protocol.ERR_CLIENT_VERSION
                || code == Protocol.ERR_PROTOCOL)) {
            String name = data.optString("serverVersionName", "");
            int versionCode = data.optInt("serverVersionCode", 0);
            if (!name.isEmpty() || versionCode > 0) {
                String version = name.isEmpty()
                        ? String.valueOf(versionCode) : name;
                throw new VersionMismatchException("服务端版本 " + version
                        + "（" + versionCode + "），当前客户端版本不兼容");
            }
        }
        throw new IOException(message);
    }

    /**
     * join 成功后开始读线程与心跳。
     */
    public void start() {
        connected = true;
        manuallyClosed = false;
        lastPongAt = System.currentTimeMillis();
        lastPingAt = 0L;
        missedPongs = 0;

        Thread readThread = new Thread(this::readLoop, "cotalk-client-reader");
        synchronized (heartbeatLock) {
            if (manuallyClosed) {
                return;
            }
            startHeartbeat();
        }
        readThread.start();
    }

    private void readLoop() {
        String reason = "连接已断开";
        try {
            JSONObject frame;
            while ((frame = reader.nextPush()) != null) {
                if (Protocol.PONG.equals(frame.optString("type", ""))) {
                    lastPongAt = System.currentTimeMillis();
                }
                try {
                    listener.onFrame(this, frame);
                } catch (RuntimeException ignored) {
                    // 单次业务回调失败不影响后续帧，不记录消息内容。
                }
            }
        } catch (VersionMismatchException e) {
            versionMismatch = true;
            reason = e.getMessage();
        } catch (Exception e) {
            if (e.getMessage() != null && !e.getMessage().isEmpty()) {
                reason = e.getMessage();
            }
        } finally {
            closeSocket();
            stopHeartbeat();
            if (!manuallyClosed) {
                listener.onDisconnected(this, reason);
            }
        }
    }

    private void startHeartbeat() {
        heartbeat = Executors.newSingleThreadScheduledExecutor();
        heartbeat.scheduleAtFixedRate(() -> {
            if (!connected || manuallyClosed) {
                return;
            }
            long now = System.currentTimeMillis();
            if (lastPingAt > 0L && lastPongAt < lastPingAt) {
                missedPongs++;
            } else {
                missedPongs = 0;
            }
            if (missedPongs >= MAX_MISSED_PONGS) {
                closeSocket();
                stopHeartbeat();
                if (!manuallyClosed) {
                    listener.onDisconnected(this, "心跳超时");
                }
                return;
            }
            lastPingAt = now;
            try {
                JSONObject data = new JSONObject();
                data.put("t", now);
                send(Protocol.frame(Protocol.PING, data));
            } catch (Exception e) {
                closeSocket();
                stopHeartbeat();
                if (!manuallyClosed) {
                    listener.onDisconnected(this, "心跳发送失败");
                }
            }
        }, HEARTBEAT_INTERVAL_MS, HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    public synchronized void send(JSONObject frame) throws IOException {
        if (writer == null) {
            throw new IOException("尚未连接服务器");
        }
        writer.write(frame.toString());
        writer.write('\n');
        writer.flush();
    }

    public void close() {
        manuallyClosed = true;
        connected = false;
        stopHeartbeat();
        closeSocket();
    }

    private void closeSocket() {
        connected = false;
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // 忽略
        }
    }

    private void stopHeartbeat() {
        synchronized (heartbeatLock) {
            if (heartbeat != null) {
                heartbeat.shutdownNow();
                heartbeat = null;
            }
        }
    }

    public boolean isConnected() {
        return connected && !manuallyClosed;
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }
}
