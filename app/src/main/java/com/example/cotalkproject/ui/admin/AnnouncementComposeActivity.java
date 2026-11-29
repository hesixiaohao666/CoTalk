package com.example.cotalkproject.ui.admin;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.example.cotalkproject.CoTalkApp;
import com.example.cotalkproject.R;
import com.example.cotalkproject.net.SessionManager;
import com.example.cotalkproject.util.UiUtil;
import com.google.android.material.button.MaterialButton;

/**
 * 管理员发布服务端公告弹窗。
 */
public class AnnouncementComposeActivity extends AppCompatActivity {

    public static final String EXTRA_SESSION_ID = "session_id";

    private static final int MAX_TITLE = 64;
    private static final int MAX_CONTENT = 2000;

    private long sessionId;
    private EditText etTitle;
    private EditText etContent;
    private MaterialButton btnPublish;
    private SessionManager sessionManager;

    public static Intent createIntent(Context context, long sessionId) {
        Intent intent = new Intent(context, AnnouncementComposeActivity.class);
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
        setContentView(R.layout.activity_announcement_compose);
        UiUtil.applyLightSystemBars(this);
        UiUtil.applyEdgeToEdgeInsets(
                findViewById(R.id.announcement_compose_root),
                findViewById(R.id.title_bar)
        );

        TextView btnBack = findViewById(R.id.btn_back);
        btnBack.setVisibility(View.VISIBLE);
        btnBack.setOnClickListener(v -> finish());
        TextView title = findViewById(R.id.tv_title);
        title.setText(R.string.room_admin_publish_announcement);

        etTitle = findViewById(R.id.et_announcement_title);
        etContent = findViewById(R.id.et_announcement_content);
        btnPublish = findViewById(R.id.btn_announcement_publish);
        sessionManager = CoTalkApp.getInstance().getSessionManager();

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

        btnPublish.setOnClickListener(v -> publish());
    }

    private void publish() {
        String title = etTitle.getText().toString().trim();
        String content = etContent.getText().toString().trim();
        if (title.isEmpty() || title.length() > MAX_TITLE) {
            Toast.makeText(this, R.string.announcement_title_invalid,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (content.isEmpty() || content.length() > MAX_CONTENT) {
            Toast.makeText(this, R.string.announcement_content_invalid,
                    Toast.LENGTH_SHORT).show();
            return;
        }

        btnPublish.setEnabled(false);
        btnPublish.setText(R.string.announcement_publishing);
        sessionManager.publishAnnouncement(title, content,
                new SessionManager.AdminAuthCallback() {
                    @Override
                    public void onSuccess() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        Toast.makeText(AnnouncementComposeActivity.this,
                                R.string.announcement_published,
                                Toast.LENGTH_SHORT).show();
                        finish();
                    }

                    @Override
                    public void onError(String message, int code) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        btnPublish.setEnabled(true);
                        btnPublish.setText(R.string.announcement_publish);
                        Toast.makeText(AnnouncementComposeActivity.this,
                                getString(R.string.announcement_publish_failed,
                                        message),
                                Toast.LENGTH_LONG).show();
                    }
                });
    }
}
