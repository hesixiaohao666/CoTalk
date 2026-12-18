package com.example.cotalkproject.net;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 同一连接的握手、身份、JOIN 和推送共用缓冲区，避免丢失预读数据。 */
final class FrameReader {
    private final BufferedReader input;

    FrameReader(InputStream stream) {
        input = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }

    JSONObject required() throws IOException, JSONException {
        String line = input.readLine();
        if (line == null) {
            throw new IOException("服务器关闭了连接");
        }
        return parse(line);
    }

    JSONObject nextPush() throws IOException {
        String line;
        while ((line = input.readLine()) != null) {
            if (line.trim().isEmpty()) {
                continue;
            }
            try {
                return parse(line);
            } catch (JSONException ignored) {
                // 保持长连接原有容错，跳过单条损坏的推送。
            }
        }
        return null;
    }

    private JSONObject parse(String line) throws JSONException, IOException {
        JSONObject frame = new JSONObject(line);
        if (frame.has("v") && !String.valueOf(Protocol.VERSION).equals(frame.optString("v", ""))) {
            throw new VersionMismatchException("通信协议不兼容，请检查客户端和服务端版本");
        }
        return frame;
    }
}
