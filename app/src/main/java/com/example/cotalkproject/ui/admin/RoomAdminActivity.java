package com.example.cotalkproject.ui.admin;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import com.example.cotalkproject.CoTalkApp;
import com.example.cotalkproject.R;
import com.example.cotalkproject.data.AppDatabase;
import com.example.cotalkproject.data.SessionDao;
import com.example.cotalkproject.model.Session;
import com.example.cotalkproject.net.SessionManager;
import com.example.cotalkproject.ui.serverinfo.RoomInfoEditActivity;
import com.example.cotalkproject.util.UiUtil;

/**
 * 房间管理聚合页：房间信息、成员、公告与全员禁言入口。
 */
public class RoomAdminActivity extends AppCompatActivity {

    public static final String EXTRA_SESSION_ID = "session_id";

    private long sessionId;
    private SwitchCompat muteAllSwitch;
    private boolean updatingMuteAll;

    private AppDatabase database;
    private SessionDao sessionDao;
    private SessionManager sessionManager;

    public static Intent createIntent(Context context, long sessionId) {
        Intent intent = new Intent(context, RoomAdminActivity.class);
        intent.putExtra(EXTRA_SESSION_ID, sessionId);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sessionId = getIntent().getLongExtra(EXTRA_SESSION_ID, -1);
        if (sessionId <= 0) {
            finish();
            return;
        }

        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_room_admin);
        UiUtil.applyLightSystemBars(this);
        UiUtil.applyEdgeToEdgeInsets(
                findViewById(R.id.room_admin_root),
                findViewById(R.id.title_bar)
        );

        TextView btnBack = findViewById(R.id.btn_back);
        btnBack.setVisibility(View.VISIBLE);
        btnBack.setOnClickListener(v -> finish());
        TextView title = findViewById(R.id.tv_title);
        title.setText(R.string.room_admin_title);

        database = CoTalkApp.getInstance().getDatabase();
        sessionDao = new SessionDao(database);
        sessionManager = CoTalkApp.getInstance().getSessionManager();

        muteAllSwitch = findViewById(R.id.switch_room_mute_all);
        findViewById(R.id.row_room_info_management).setOnClickListener(v ->
                startActivity(RoomInfoEditActivity.createIntent(
                        this, sessionId)));
        findViewById(R.id.row_members).setOnClickListener(v ->
                startActivity(AdminModerationActivity.createIntent(
                        this, sessionId)));
        findViewById(R.id.row_publish_announcement).setOnClickListener(v ->
                startActivity(AnnouncementComposeActivity.createIntent(
                        this, sessionId)));
        muteAllSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            if (updatingMuteAll) {
                return;
            }
            if (!sessionManager.isActive(sessionId)
                    || !sessionManager.isSelfAdmin()) {
                return;
            }
            muteAllSwitch.setEnabled(false);
            sessionManager.setMuteAll(checked,
                    new SessionManager.AdminAuthCallback() {
                        @Override
                        public void onSuccess() {
                            if (!isFinishing() && !isDestroyed()) {
                                muteAllSwitch.setEnabled(true);
                            }
                        }

                        @Override
                        public void onError(String message, int code) {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            muteAllSwitch.setEnabled(true);
                            muteAllSwitch.setChecked(!checked);
                            Toast.makeText(RoomAdminActivity.this,
                                    getString(R.string.room_admin_mute_failed,
                                            message),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
        });

        loadSession();
    }

    private void loadSession() {
        database.execute(() -> {
            Session session = sessionDao.getById(sessionId);
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (session == null) {
                    finish();
                    return;
                }
                if (!sessionManager.isActive(sessionId)) {
                    Toast.makeText(this, R.string.room_admin_offline,
                            Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                if (!sessionManager.isSelfAdmin()) {
                    Toast.makeText(this, R.string.room_admin_not_admin,
                            Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                updatingMuteAll = true;
                muteAllSwitch.setChecked(session.muteAll);
                updatingMuteAll = false;
            });
        });
    }
}
