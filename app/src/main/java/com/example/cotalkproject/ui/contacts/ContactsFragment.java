package com.example.cotalkproject.ui.contacts;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.cotalkproject.CoTalkApp;
import com.example.cotalkproject.R;
import com.example.cotalkproject.data.AppDatabase;
import com.example.cotalkproject.data.Prefs;
import com.example.cotalkproject.data.SessionDao;
import com.example.cotalkproject.model.Session;
import com.example.cotalkproject.net.SessionManager;
import com.example.cotalkproject.ui.chat.ChatActivity;
import com.example.cotalkproject.ui.identity.IdentityActivity;
import com.example.cotalkproject.ui.widget.BottomSheetMenu;

import java.util.List;

public class ContactsFragment extends Fragment implements SessionManager.Listener {
    private static final String KEY_SELECTED_SESSION = "selected_session";

    private EditText etHost;
    private EditText etPort;
    private EditText etAuthKey;
    private CheckBox cbRememberKey;
    private Button btnConnect;
    private RecyclerView rvServers;
    private TextView tvServersEmpty;

    private ServerAdapter serverAdapter;
    private SessionDao sessionDao;
    private SessionManager sessionManager;
    private Prefs prefs;

    private long selectedSessionId = -1;
    private ActivityResultLauncher<Intent> identityLauncher;
    private String pendingIdentityHost;
    private int pendingIdentityPort;
    private String pendingIdentityAuthKey;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_contacts, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (savedInstanceState != null) {
            selectedSessionId = savedInstanceState.getLong(KEY_SELECTED_SESSION, -1);
        }

        etHost = view.findViewById(R.id.et_host);
        etPort = view.findViewById(R.id.et_port);
        etAuthKey = view.findViewById(R.id.et_auth_key);
        cbRememberKey = view.findViewById(R.id.cb_remember_key);
        btnConnect = view.findViewById(R.id.btn_connect_server);
        rvServers = view.findViewById(R.id.rv_servers);
        tvServersEmpty = view.findViewById(R.id.tv_servers_empty);

        sessionManager = CoTalkApp.getInstance().getSessionManager();
        prefs = CoTalkApp.getInstance().getPrefs();
        sessionDao = new SessionDao(CoTalkApp.getInstance().getDatabase());
        identityLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (!isAdded()) {
                        return;
                    }
                    if (result.getResultCode() == android.app.Activity.RESULT_OK
                            && pendingIdentityHost != null) {
                        String host = pendingIdentityHost;
                        int port = pendingIdentityPort;
                        String key = pendingIdentityAuthKey;
                        pendingIdentityHost = null;
                        doConnect(host, port, key, false);
                    } else {
                        pendingIdentityHost = null;
                        btnConnect.setEnabled(true);
                        if (result.getResultCode()
                                != IdentityActivity.RESULT_PENDING) {
                            Toast.makeText(requireContext(),
                                    R.string.identity_cancelled,
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                });

        rvServers.setLayoutManager(new LinearLayoutManager(requireContext()));
        serverAdapter = new ServerAdapter(sessionManager, new ServerAdapter.Listener() {
            @Override
            public void onSelect(Session session) {
                selectedSessionId = session.id;
                etHost.setText(session.host);
                etPort.setText(String.valueOf(session.port));
                String savedKey = prefs.getServerAuthKey(session.host, session.port);
                if (!savedKey.isEmpty()) {
                    etAuthKey.setText(savedKey);
                }
            }

            @Override
            public void onConnect(Session session) {
                String savedKey = prefs.getServerAuthKey(session.host, session.port);
                if (!savedKey.isEmpty()) {
                    confirmAndConnect(session.host, session.port, savedKey);
                } else {
                    promptForAuthKey(session.host, session.port);
                }
            }

            @Override
            public void onDisconnect(Session session) {
                if (sessionManager.isActive(session.id)) {
                    sessionManager.disconnect();
                }
                selectedSessionId = session.id;
            }

            @Override
            public void onRemove(Session session) {
                confirmRemove(session);
            }
        });
        rvServers.setAdapter(serverAdapter);

        btnConnect.setOnClickListener(v -> {
            String host = etHost.getText().toString().trim();
            if (TextUtils.isEmpty(host)) {
                Toast.makeText(requireContext(), R.string.input_host_required,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            int port;
            try {
                port = Integer.parseInt(etPort.getText().toString().trim());
            } catch (NumberFormatException e) {
                Toast.makeText(requireContext(), R.string.input_port_invalid,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (port < 1 || port > 65535) {
                Toast.makeText(requireContext(), R.string.input_port_invalid,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            String authKey = etAuthKey.getText().toString().trim();
            if (authKey.isEmpty()) {
                Toast.makeText(requireContext(), R.string.input_auth_key_required,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            confirmAndConnect(host, port, authKey);
        });
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putLong(KEY_SELECTED_SESSION, selectedSessionId);
    }

    @Override
    public void onStart() {
        super.onStart();
        sessionManager.addListener(this);
        loadSessions();
    }

    @Override
    public void onStop() {
        sessionManager.removeListener(this);
        super.onStop();
    }

    private void confirmAndConnect(String host, int port, String authKey) {
        confirmAndConnect(host, port, authKey, true);
    }

    private void confirmAndConnect(String host, int port, String authKey,
                                   boolean allowAuthPrompt) {
        if (TextUtils.isEmpty(authKey)) {
            Toast.makeText(requireContext(), R.string.input_auth_key_required,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (sessionManager.isConnecting()) {
            Toast.makeText(requireContext(), "正在连接，请稍候",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (sessionManager.getActiveSessionId() > 0) {
            BottomSheetMenu.showConfirm(
                    requireContext(),
                    getString(R.string.switch_server_title),
                    getString(R.string.switch_server_message),
                    getString(R.string.confirm),
                    () -> doConnect(host, port, authKey, allowAuthPrompt));
            return;
        }
        doConnect(host, port, authKey, allowAuthPrompt);
    }

    private void doConnect(String host, int port, String authKey,
                           boolean allowAuthPrompt) {
        btnConnect.setEnabled(false);
        sessionManager.connect(host, port, authKey,
                new SessionManager.ConnectCallback() {
                    @Override
                    public void onSuccess(Session session) {
                        if (!isAdded()) {
                            return;
                        }
                        btnConnect.setEnabled(true);
                        selectedSessionId = session.id;
                        if (cbRememberKey.isChecked()) {
                            if (!prefs.saveServerAuthKey(host, port, authKey)) {
                                Toast.makeText(requireContext(),
                                        R.string.auth_key_save_failed,
                                        Toast.LENGTH_SHORT).show();
                            }
                        } else {
                            prefs.clearServerAuthKey(host, port);
                        }
                        Toast.makeText(requireContext(), R.string.connect_success,
                                Toast.LENGTH_SHORT).show();
                        loadSessions();
                        startActivity(ChatActivity.createIntent(
                                requireContext(), session.id, session.displayName()));
                    }

                    @Override
                    public void onAuthKeyError(String message) {
                        if (!isAdded()) {
                            return;
                        }
                        btnConnect.setEnabled(true);
                        boolean remembered = cbRememberKey.isChecked()
                                || !prefs.getServerAuthKey(host, port).isEmpty();
                        prefs.clearServerAuthKey(host, port);
                        etAuthKey.setText("");
                        if (allowAuthPrompt && remembered) {
                            cbRememberKey.setChecked(true);
                            Toast.makeText(requireContext(),
                                    R.string.auth_key_retry_hint,
                                    Toast.LENGTH_SHORT).show();
                            promptForAuthKey(host, port, true);
                        } else {
                            cbRememberKey.setChecked(false);
                            Toast.makeText(requireContext(),
                                    getString(R.string.connect_failed, message),
                                    Toast.LENGTH_LONG).show();
                        }
                        loadSessions();
                    }

                    @Override
                    public void onError(String message) {
                        if (!isAdded()) {
                            return;
                        }
                        btnConnect.setEnabled(true);
                        Toast.makeText(requireContext(),
                                getString(R.string.connect_failed, message),
                                Toast.LENGTH_LONG).show();
                        loadSessions();
                    }

                    @Override
                    public void onIdentityRequired(
                            SessionManager.IdentityRequest request) {
                        if (!isAdded()) {
                            return;
                        }
                        pendingIdentityHost = request.host;
                        pendingIdentityPort = request.port;
                        pendingIdentityAuthKey = request.authKey;
                        btnConnect.setEnabled(false);
                        identityLauncher.launch(
                                IdentityActivity.createIntent(
                                        requireContext(), request.host,
                                        request.port, request.authKey));
                    }

                    @Override
                    public void onIdentityPending(String message) {
                        if (!isAdded()) {
                            return;
                        }
                        btnConnect.setEnabled(true);
                        Toast.makeText(requireContext(),
                                R.string.identity_login_pending,
                                Toast.LENGTH_LONG).show();
                        loadSessions();
                    }
                });
    }

    private void promptForAuthKey(String host, int port) {
        promptForAuthKey(host, port, false);
    }

    private void promptForAuthKey(String host, int port, boolean afterFailure) {
        BottomSheetMenu.showInput(
                requireContext(),
                getString(afterFailure
                        ? R.string.auth_key_retry_title
                        : R.string.server_key_title),
                afterFailure
                        ? getString(R.string.auth_key_retry_message,
                        host + ":" + port)
                        : getString(R.string.server_key_message,
                        host + ":" + port),
                getString(R.string.hint_auth_key),
                true,
                new BottomSheetMenu.InputCallback() {
                    @Override
                    public boolean onInput(String text) {
                        String key = text.trim();
                        if (key.isEmpty()) {
                            cbRememberKey.setChecked(false);
                            prefs.clearServerAuthKey(host, port);
                            Toast.makeText(requireContext(),
                                    R.string.input_auth_key_required,
                                    Toast.LENGTH_SHORT).show();
                            return false;
                        }
                        etHost.setText(host);
                        etPort.setText(String.valueOf(port));
                        etAuthKey.setText(key);
                        confirmAndConnect(host, port, key, !afterFailure);
                        return true;
                    }

                    @Override
                    public void onCancel() {
                        cbRememberKey.setChecked(false);
                        prefs.clearServerAuthKey(host, port);
                        etAuthKey.setText("");
                        if (afterFailure) {
                            Toast.makeText(requireContext(),
                                    R.string.auth_key_remember_cancelled,
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                });
    }

    private void confirmRemove(Session session) {
        BottomSheetMenu.showConfirm(
                requireContext(),
                getString(R.string.remove_server_title),
                getString(R.string.remove_server_message),
                getString(R.string.confirm),
                () -> {
                    if (selectedSessionId == session.id) {
                        selectedSessionId = -1;
                    }
                    sessionManager.removeSession(session.id);
                    loadSessions();
                });
    }

    private void loadSessions() {
        AppDatabase database = CoTalkApp.getInstance().getDatabase();
        database.execute(() -> {
            List<Session> sessions = sessionDao.queryAll();
            database.runOnMain(() -> {
                if (!isAdded() || getView() == null) {
                    return;
                }
                serverAdapter.setSessions(sessions);
                boolean empty = sessions.isEmpty();
                tvServersEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
                rvServers.setVisibility(empty ? View.GONE : View.VISIBLE);

                if (!containsSession(sessions, selectedSessionId)) {
                    long active = sessionManager.getActiveSessionId();
                    if (active > 0 && containsSession(sessions, active)) {
                        selectedSessionId = active;
                    } else if (!sessions.isEmpty()) {
                        selectedSessionId = sessions.get(0).id;
                    } else {
                        selectedSessionId = -1;
                    }
                }
            });
        });
    }

    private boolean containsSession(List<Session> sessions, long sessionId) {
        for (Session session : sessions) {
            if (session.id == sessionId) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onSessionsChanged() {
        loadSessions();
    }

    @Override
    public void onMembersChanged(long sessionId) {
        // 在线成员改由房间信息页展示。
    }

    @Override
    public void onConnectionError(String message) {
        if (isAdded() && isVisible()) {
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
        }
        loadSessions();
    }
}
