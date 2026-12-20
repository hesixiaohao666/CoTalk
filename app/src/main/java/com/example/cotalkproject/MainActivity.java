package com.example.cotalkproject;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.example.cotalkproject.data.AppDatabase;
import com.example.cotalkproject.data.Prefs;
import com.example.cotalkproject.data.ProfileDao;
import com.example.cotalkproject.data.SessionDao;
import com.example.cotalkproject.model.Profile;
import com.example.cotalkproject.model.Session;
import com.example.cotalkproject.net.SessionManager;
import com.example.cotalkproject.service.CoTalkConnectionService;
import com.example.cotalkproject.ui.contacts.ContactsFragment;
import com.example.cotalkproject.ui.home.HomeFragment;
import com.example.cotalkproject.ui.identity.IdentityActivity;
import com.example.cotalkproject.ui.profile.ProfileFragment;
import com.example.cotalkproject.ui.setup.ProfileSetupActivity;
import com.example.cotalkproject.ui.widget.AnnouncementDialog;
import com.example.cotalkproject.util.UiUtil;
import com.google.android.material.bottomnavigation.BottomNavigationView;

import java.util.ArrayDeque;

public class MainActivity extends AppCompatActivity {

    private static final String TAG_HOME = "home";
    private static final String TAG_CONTACTS = "contacts";
    private static final String TAG_PROFILE = "profile";
    private static final String KEY_AUTO_CONNECT_ATTEMPTED = "auto_connect_attempted";
    private static final String KEY_SELECTED_TAB = "selected_tab";

    private Fragment homeFragment;
    private Fragment contactsFragment;
    private Fragment profileFragment;
    private TextView titleView;
    private SessionDao sessionDao;
    private Prefs prefs;
    private SessionManager sessionManager;
    private boolean autoConnectStarted;
    private int selectedTab;
    private boolean fragmentsResumed;
    private boolean profileChecked;
    private boolean hasProfile;
    private boolean mainStarted;
    private ActivityResultLauncher<String> notificationPermissionLauncher;
    private ActivityResultLauncher<Intent> identityLauncher;
    private String pendingIdentityHost;
    private int pendingIdentityPort;
    private String pendingIdentityAuthKey;
    private SessionManager.ConnectCallback pendingIdentityCallback;
    private final ArrayDeque<Runnable> announcementQueue = new ArrayDeque<>();
    private boolean announcementShowing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        identityLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK
                            && pendingIdentityHost != null) {
                        identityRetry();
                    } else {
                        pendingIdentityHost = null;
                        pendingIdentityCallback = null;
                        if (result.getResultCode()
                                != IdentityActivity.RESULT_PENDING) {
                            Toast.makeText(this, R.string.identity_cancelled,
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                });
        notificationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (!granted) {
                        prefs.setMessageNotify(false);
                        Toast.makeText(this,
                                R.string.notification_permission_denied,
                                Toast.LENGTH_LONG).show();
                    }
                });

        CoTalkApp app = CoTalkApp.getInstance();
        prefs = app.getPrefs();
        sessionManager = app.getSessionManager();
        // FragmentManager 在 onStart 恢复视图，容器不能等后台资料查询完成才创建。
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        findViewById(R.id.main).setVisibility(View.INVISIBLE);
        UiUtil.applyLightSystemBars(this);
        UiUtil.applyEdgeToEdgeInsets(
                findViewById(R.id.main),
                findViewById(R.id.title_bar)
        );
        titleView = findViewById(R.id.tv_title);
        selectedTab = savedInstanceState == null ? R.id.navigation_home
                : savedInstanceState.getInt(KEY_SELECTED_TAB, View.NO_ID);
        autoConnectStarted = savedInstanceState != null
                && savedInstanceState.getBoolean(KEY_AUTO_CONNECT_ATTEMPTED, false);

        AppDatabase database = app.getDatabase();
        sessionDao = new SessionDao(database);
        database.execute(() -> {
            ProfileDao profileDao = new ProfileDao(database);
            profileDao.ensureMigrated();
            Profile profile = profileDao.get();
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                profileChecked = true;
                hasProfile = profile != null;
                startMainIfReady();
            });
        });
    }

    @Override
    protected void onResumeFragments() {
        super.onResumeFragments();
        fragmentsResumed = true;
        startMainIfReady();
    }

    @Override
    protected void onPause() {
        fragmentsResumed = false;
        super.onPause();
    }

    private void startMainIfReady() {
        if (!profileChecked || !fragmentsResumed || mainStarted
                || isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved()) {
            return;
        }
        mainStarted = true;
        if (!hasProfile) {
            startActivity(new Intent(this, ProfileSetupActivity.class));
            finish();
            return;
        }

        BottomNavigationView navigation = findViewById(R.id.navigation_bar);
        if (selectedTab == View.NO_ID) {
            selectedTab = navigation.getSelectedItemId();
        }
        if (selectedTab != R.id.navigation_contacts && selectedTab != R.id.navigation_profile) {
            selectedTab = R.id.navigation_home;
        }
        restoreFragments();
        navigation.setSelectedItemId(selectedTab);
        showTab(selectedTab);
        navigation.setOnItemSelectedListener(item -> {
            if (getSupportFragmentManager().isStateSaved()) return false;
            showTab(item.getItemId());
            return true;
        });
        findViewById(R.id.main).setVisibility(View.VISIBLE);
        CoTalkConnectionService.sync(this, prefs);
        maybeRequestNotificationPermission();
        maybeShowVersionAnnouncement();
        maybeAutoConnect();
    }

    private void maybeShowVersionAnnouncement() {
        if (!prefs.shouldShowVersionAnnouncement(BuildConfig.VERSION_CODE)) {
            return;
        }
        enqueueAnnouncement(() -> AnnouncementDialog.show(
                this,
                getString(R.string.version_announcement_title,
                        BuildConfig.VERSION_NAME),
                getString(R.string.about_changelog_body),
                () -> {
                    prefs.markVersionAnnouncementShown(
                            BuildConfig.VERSION_CODE);
                    finishAnnouncement();
                }));
    }

    private void enqueueAnnouncement(Runnable show) {
        announcementQueue.add(show);
        showNextAnnouncement();
    }

    private void showNextAnnouncement() {
        if (announcementShowing || isFinishing() || isDestroyed()) {
            return;
        }
        Runnable next = announcementQueue.poll();
        if (next == null) {
            return;
        }
        announcementShowing = true;
        next.run();
    }

    private void finishAnnouncement() {
        announcementShowing = false;
        showNextAnnouncement();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_SELECTED_TAB, selectedTab);
        outState.putBoolean(KEY_AUTO_CONNECT_ATTEMPTED, autoConnectStarted);
    }

    /**
     * 旧版本升级后“消息通知”可能已默认开启，但 Android 13+ 尚未授权；
     * 首次进入主界面时补一次授权请求，避免后台收消息却无法显示通知。
     */
    private void maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || !prefs.isMessageNotify()
                || prefs.isNotificationPermissionAsked()) {
            return;
        }
        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        prefs.setNotificationPermissionAsked(true);
        notificationPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS);
    }

    /**
     * 登录后自动连接最近一次成功连接的服务器；无密钥、失败或超时都不自动重试。
     */
    private void maybeAutoConnect() {
        if (autoConnectStarted) {
            return;
        }
        autoConnectStarted = true;
        if (!prefs.isAutoConnectAfterLogin()) {
            return;
        }
        if (sessionManager.isConnecting()
                || sessionManager.getActiveSessionId() > 0) {
            return;
        }
        AppDatabase database = CoTalkApp.getInstance().getDatabase();
        database.execute(() -> {
            Session session = sessionDao.findLatestConnected();
            if (session == null || session.kicked) {
                return;
            }
            String authKey = prefs.getServerAuthKey(
                    session.host, session.port);
            if (TextUtils.isEmpty(authKey)) {
                return;
            }
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()
                        || sessionManager.isConnecting()
                        || sessionManager.getActiveSessionId() > 0) {
                    return;
                }
                sessionManager.connect(session.host, session.port, authKey,
                        new SessionManager.ConnectCallback() {
                            @Override
                            public void onSuccess(Session connected) {
                                // 启动自动连接只建立连接并刷新首页，不自动进入房间。
                            }

                            @Override
                            public void onAuthKeyError(String message) {
                                prefs.clearServerAuthKey(
                                        session.host, session.port);
                                if (!isFinishing() && !isDestroyed()) {
                                    Toast.makeText(MainActivity.this,
                                            R.string.auto_connect_failed,
                                            Toast.LENGTH_LONG).show();
                                }
                            }

                            @Override
                            public void onError(String message) {
                                if (!isFinishing() && !isDestroyed()) {
                                    Toast.makeText(MainActivity.this,
                                            R.string.auto_connect_failed,
                                            Toast.LENGTH_LONG).show();
                                }
                            }

                            @Override
                            public void onIdentityRequired(
                                    SessionManager.IdentityRequest request) {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                pendingIdentityHost = request.host;
                                pendingIdentityPort = request.port;
                                pendingIdentityAuthKey = request.authKey;
                                pendingIdentityCallback = this;
                                identityLauncher.launch(
                                        IdentityActivity.createIntent(
                                                MainActivity.this,
                                                request.host, request.port,
                                                request.authKey));
                            }

                            @Override
                            public void onIdentityPending(String message) {
                                // 启动自动连接遇到待审核时保持首页，不弹身份页。
                            }
                        });
            });
        });
    }

    private void identityRetry() {
        String host = pendingIdentityHost;
        int port = pendingIdentityPort;
        String key = pendingIdentityAuthKey;
        SessionManager.ConnectCallback callback = pendingIdentityCallback;
        pendingIdentityHost = null;
        pendingIdentityCallback = null;
        if (host == null || callback == null) {
            return;
        }
        sessionManager.connect(host, port, key, callback);
    }

    private void restoreFragments() {
        FragmentManager fm = getSupportFragmentManager();
        homeFragment = fm.findFragmentByTag(TAG_HOME);
        contactsFragment = fm.findFragmentByTag(TAG_CONTACTS);
        profileFragment = fm.findFragmentByTag(TAG_PROFILE);

        if (homeFragment == null) {
            homeFragment = new HomeFragment();
        }
        if (contactsFragment == null) {
            contactsFragment = new ContactsFragment();
        }
        if (profileFragment == null) {
            profileFragment = new ProfileFragment();
        }
    }

    private void showTab(int itemId) {
        FragmentTransaction tx = getSupportFragmentManager().beginTransaction();
        setTabVisible(tx, homeFragment, TAG_HOME, itemId == R.id.navigation_home);
        setTabVisible(tx, contactsFragment, TAG_CONTACTS, itemId == R.id.navigation_contacts);
        setTabVisible(tx, profileFragment, TAG_PROFILE, itemId == R.id.navigation_profile);
        tx.commitNow();
        selectedTab = itemId;
        titleView.setText(itemId == R.id.navigation_contacts ? R.string.title_contacts
                : itemId == R.id.navigation_profile ? R.string.title_profile : R.string.title_home);
    }

    private static void setTabVisible(FragmentTransaction tx, Fragment page,
                                      String tag, boolean visible) {
        if (!page.isAdded()) {
            tx.add(R.id.fragment_container, page, tag);
        }
        if (visible && page.isHidden()) {
            tx.show(page);
        } else if (!visible && !page.isHidden()) {
            tx.hide(page);
        }
    }
}
