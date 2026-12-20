package com.example.cotalkproject.ui.chat;

import android.Manifest;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.cotalkproject.CoTalkApp;
import com.example.cotalkproject.R;
import com.example.cotalkproject.data.AppDatabase;
import com.example.cotalkproject.data.ProfileDao;
import com.example.cotalkproject.data.MessageDao;
import com.example.cotalkproject.data.Prefs;
import com.example.cotalkproject.data.SessionDao;
import com.example.cotalkproject.model.Announcement;
import com.example.cotalkproject.model.Profile;
import com.example.cotalkproject.model.Message;
import com.example.cotalkproject.model.Session;
import com.example.cotalkproject.net.Protocol;
import com.example.cotalkproject.net.SessionManager;
import com.example.cotalkproject.ui.serverinfo.ServerInfoActivity;
import com.example.cotalkproject.ui.widget.AnnouncementDialog;
import com.example.cotalkproject.ui.widget.BottomSheetMenu;
import com.example.cotalkproject.ui.widget.ZoomImageView;
import com.example.cotalkproject.util.ChatFileStore;
import com.example.cotalkproject.util.EmojiStore;
import com.example.cotalkproject.util.GifPlaybackController;
import com.example.cotalkproject.util.GifUtil;
import com.example.cotalkproject.util.ImageUtil;
import com.example.cotalkproject.util.MediaSaver;
import com.example.cotalkproject.util.NotificationHelper;
import com.example.cotalkproject.util.UiUtil;
import com.example.cotalkproject.util.VoicePlayer;
import com.google.android.material.imageview.ShapeableImageView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class ChatActivity extends AppCompatActivity
        implements SessionManager.ChatListener,
        SessionManager.AnnouncementListener {

    public static final String EXTRA_SESSION_ID = "session_id";
    public static final String EXTRA_ROOM_NAME = "room_name";

    private static final int HISTORY_LIMIT = 50;
    private static final int MAX_MESSAGE_LENGTH = 500;
    private static final long SEND_TIMEOUT_MS = 10_000L;
    private static final long RECALL_WINDOW_MS = 2 * 60 * 1000L;
    private static final String AI_USERNAME = "AI";
    private static final String AI_USER_ID = "ai-90001";

    private long sessionId;
    private String roomName;
    private String selfNickname = "我";

    private RecyclerView rvMessages;
    private ChatAdapter adapter;
    private LinearLayoutManager layoutManager;
    private EditText etMessage;
    private Button btnSend;
    private ImageButton btnVoice;
    private ImageButton btnKeyboard;
    private ImageButton btnEmoji;
    private ImageButton btnMore;
    private TextView btnHoldVoice;
    private View voiceRecordOverlay;
    private TextView tvVoiceTimer;
    private TextView tvVoiceHint;
    private View inputActions;
    private View llEmptyActions;
    private TextView tvBanner;
    private TextView tvEmpty;
    private TextView tvHistoryHint;
    private TextView tvTitle;
    private RecyclerView rvEmoji;
    private View emojiPanel;
    private View morePanel;
    private EmojiStore emojiStore;
    private EmojiAdapter emojiAdapter;

    private AppDatabase database;
    private MessageDao messageDao;
    private SessionDao sessionDao;
    private SessionManager sessionManager;
    private Prefs prefs;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Runnable> pendingTimeouts = new HashMap<>();
    private final ArrayDeque<Announcement> announcementQueue =
            new ArrayDeque<>();
    private boolean announcementShowing;
    private long showingAnnouncementId = -1;
    private Dialog announcementDialog;
    private final Map<String, String> pendingPreviews = new HashMap<>();
    private final Set<String> pendingFileRequests = new HashSet<>();
    private final Set<String> failedFileRequests = new HashSet<>();

    private File pendingCameraFile;
    private Uri pendingCameraUri;

    private final VoiceRecordingController recording =
            new VoiceRecordingController(handler, new RecordingUi());
    private final VoicePlayer voicePlayer = new VoicePlayer();
    private Message pendingVoicePlayback;
    private Message pendingEmojiSave;
    private boolean kicked;
    private boolean muted;
    private String mutedDraft = "";
    private Message replyTarget;
    private ImageBatch<Uri> imageBatch;
    private SessionManager.ImageTarget imageTarget;
    private Message batchReply;
    private View replyComposerBar;
    private TextView tvComposerReply;
    private Message pendingImageSaveMessage;
    private File pendingSaveImageFile;
    private String playingVoiceKey = "";
    private String pausedVoiceKey = "";
    private final GifPlaybackController gifPlayback =
            new GifPlaybackController();
    private String pendingGifKey = "";
    private String pendingGifFileId = "";

    private final ActivityResultLauncher<String> storagePermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        File pending = pendingSaveImageFile;
                        pendingSaveImageFile = null;
                        if (granted && pending != null) {
                            saveImageFile(pending);
                        } else if (!granted) {
                            Toast.makeText(this,
                                    R.string.chat_storage_permission_denied,
                                    Toast.LENGTH_SHORT).show();
                        }
                    });

    private final ActivityResultLauncher<String> recordAudioPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (granted) {
                            Toast.makeText(this,
                                    R.string.chat_voice_permission_granted,
                                    Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(this,
                                    R.string.chat_voice_permission_denied,
                                    Toast.LENGTH_SHORT).show();
                        }
                    });

    private final ActivityResultLauncher<PickVisualMediaRequest> photoPicker =
            registerForActivityResult(
                    new ActivityResultContracts.PickMultipleVisualMedia(ImageBatch.LIMIT),
                    this::onGalleryResult);

    private final ActivityResultLauncher<String> galleryLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.GetMultipleContents(),
                    this::onGalleryResult);

    private final ActivityResultLauncher<String> emojiPickerLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.GetMultipleContents(),
                    uris -> {
                        if (uris != null && !uris.isEmpty()) {
                            processPickedEmojis(uris);
                        }
                    });

    private final ActivityResultLauncher<Uri> cameraLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.TakePicture(),
                    success -> handleCameraResult(success));

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (granted) {
                            launchCamera();
                        } else {
                            Toast.makeText(this,
                                    R.string.chat_camera_permission_denied,
                                    Toast.LENGTH_SHORT).show();
                        }
                    });

    private boolean historyHasMore = true;
    private boolean loadingHistory;
    private boolean atBottom = true;
    private boolean voiceMode;
    private Runnable draftSaveRunnable;
    private long lastSendFailureToastAt;

    public static Intent createIntent(Context context, long sessionId, String roomName) {
        Intent intent = new Intent(context, ChatActivity.class);
        intent.putExtra(EXTRA_SESSION_ID, sessionId);
        intent.putExtra(EXTRA_ROOM_NAME, roomName);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sessionId = getIntent().getLongExtra(EXTRA_SESSION_ID, -1);
        roomName = getIntent().getStringExtra(EXTRA_ROOM_NAME);
        if (sessionId <= 0) {
            finish();
            return;
        }
        historyHasMore = !historyCleared();

        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_chat);
        UiUtil.applyLightSystemBars(this);
        UiUtil.applyChatInsets(
                findViewById(R.id.chat_root),
                findViewById(R.id.title_bar),
                findViewById(R.id.input_bar)
        );

        TextView btnBack = findViewById(R.id.btn_back);
        btnBack.setVisibility(View.VISIBLE);
        btnBack.setOnClickListener(v -> finish());

        if (TextUtils.isEmpty(roomName)) {
            roomName = getString(R.string.chat_title_default);
        }
        tvTitle = findViewById(R.id.tv_title);
        tvTitle.setText(roomName);

        View actions = findViewById(R.id.ll_actions);
        View serverInfoButton = findViewById(R.id.btn_action_server_info);
        actions.setVisibility(View.VISIBLE);
        serverInfoButton.setVisibility(View.VISIBLE);
        serverInfoButton.setOnClickListener(v -> startActivity(
                ServerInfoActivity.createIntent(this, sessionId)));

        rvMessages = findViewById(R.id.rv_messages);
        etMessage = findViewById(R.id.et_message);
        btnSend = findViewById(R.id.btn_send);
        btnVoice = findViewById(R.id.btn_voice);
        btnKeyboard = findViewById(R.id.btn_keyboard);
        btnEmoji = findViewById(R.id.btn_emoji);
        btnMore = findViewById(R.id.btn_more);
        btnHoldVoice = findViewById(R.id.btn_hold_voice);
        voiceRecordOverlay = findViewById(R.id.voice_record_overlay);
        tvVoiceTimer = findViewById(R.id.tv_voice_timer);
        tvVoiceHint = findViewById(R.id.tv_voice_hint);
        inputActions = findViewById(R.id.ll_input_actions);
        replyComposerBar = findViewById(R.id.reply_composer_bar);
        tvComposerReply = findViewById(R.id.tv_composer_reply);
        findViewById(R.id.btn_cancel_reply).setOnClickListener(
                v -> clearReply());
        llEmptyActions = findViewById(R.id.ll_empty_actions);
        tvBanner = findViewById(R.id.tv_connection_banner);
        tvEmpty = findViewById(R.id.tv_chat_empty);
        tvHistoryHint = findViewById(R.id.tv_history_hint);
        rvEmoji = findViewById(R.id.rv_emoji);
        emojiPanel = findViewById(R.id.emoji_panel);
        morePanel = findViewById(R.id.more_panel);

        prefs = CoTalkApp.getInstance().getPrefs();
        emojiStore = new EmojiStore(this);
        setupComposer();
        setupPanels();

        database = CoTalkApp.getInstance().getDatabase();
        messageDao = new MessageDao(database);
        sessionDao = new SessionDao(database);
        sessionManager = CoTalkApp.getInstance().getSessionManager();

        layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true);
        rvMessages.setLayoutManager(layoutManager);
        adapter = new ChatAdapter(
                sessionId,
                CoTalkApp.getInstance().getAvatarLoader(),
                this::retryMessage,
                this::insertMention,
                this::pokeUser,
                this::showMessageActions,
                this::showImageFullscreen,
                this::playVoice,
                this::onGifClick,
                new ChatAdapter.MediaLoader() {
                    @Override
                    public void loadMedia(Message message,
                                          ShapeableImageView imageView,
                                          TextView placeholder,
                                          boolean emoji,
                                          boolean playGif) {
                        ChatActivity.this.loadMedia(message, imageView,
                                placeholder, emoji, playGif);
                    }

                    @Override
                    public void onGifDetached(String key) {
                        ChatActivity.this.onGifDetached(key);
                    }
                });
        rvMessages.setAdapter(adapter);
        rvMessages.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                atBottom = !recyclerView.canScrollVertically(1);
                if (dy < 0
                        && layoutManager.findFirstVisibleItemPosition() == 0
                        && adapter.getItemCount() > 0) {
                    loadOlder();
                }
            }
        });

        btnSend.setOnClickListener(v -> sendMessage());
        etMessage.setOnClickListener(v -> {
            closePanels();
            showKeyboard();
        });
        etMessage.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage();
                return true;
            }
            return false;
        });

        loadSelfNickname();
        loadSessionTitle();
        loadLocalMessages(true, -1);
        markRead();
    }

    private void setupComposer() {
        etMessage.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start,
                                          int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start,
                                      int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateComposerState();
                if (!muted) {
                    scheduleDraftSave();
                }
            }
        });

        btnVoice.setOnClickListener(v -> enterVoiceMode());
        btnKeyboard.setOnClickListener(v -> exitVoiceMode());
        btnHoldVoice.setOnTouchListener(this::onHoldVoiceTouch);

        if (prefs.isAutoSaveDraft()) {
            String draft = prefs.getDraft(sessionId);
            if (!TextUtils.isEmpty(draft)) {
                etMessage.setText(draft);
                etMessage.setSelection(draft.length());
            }
        }
        updateComposerState();
    }

    private void setupPanels() {
        emojiAdapter = new EmojiAdapter(new EmojiAdapter.Listener() {
            @Override
            public void onAdd() {
                emojiPickerLauncher.launch("image/*");
            }

            @Override
            public void onEmoji(File file) {
                sendMediaFile(file, "emoji");
            }

            @Override
            public void onEmojiLongPress(File file) {
                confirmDeleteEmoji(file);
            }
        });
        rvEmoji.setLayoutManager(new GridLayoutManager(this, 6));
        rvEmoji.setAdapter(emojiAdapter);

        btnEmoji.setOnClickListener(v -> toggleEmojiPanel());
        btnMore.setOnClickListener(v -> toggleMorePanel());
        findViewById(R.id.btn_gallery).setOnClickListener(v -> {
            if (imageTarget != null) {
                Toast.makeText(this, R.string.chat_image_batch_busy, Toast.LENGTH_SHORT).show();
                return;
            }
            imageTarget = sessionManager.imageTarget(sessionId);
            try {
                if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)) {
                    photoPicker.launch(new PickVisualMediaRequest.Builder()
                            .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                            .build());
                } else {
                    galleryLauncher.launch("image/*");
                }
            } catch (android.content.ActivityNotFoundException missing) {
                imageTarget = null;
                Toast.makeText(this, R.string.chat_image_pick_failed, Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btn_camera).setOnClickListener(v ->
                requestCameraPermission());
    }

    private void confirmDeleteEmoji(File file) {
        BottomSheetMenu.showConfirm(
                this,
                getString(R.string.chat_emoji_delete_title),
                getString(R.string.chat_emoji_delete_message),
                getString(R.string.chat_emoji_delete_action),
                () -> {
                    if (emojiStore.delete(file)) {
                        emojiAdapter.setFiles(emojiStore.list());
                        Toast.makeText(this,
                                R.string.chat_emoji_deleted,
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void toggleEmojiPanel() {
        boolean open = emojiPanel.getVisibility() != View.VISIBLE;
        closePanels();
        if (!open) {
            showKeyboard();
            return;
        }
        hideKeyboard();
        emojiAdapter.setFiles(emojiStore.list());
        emojiPanel.setVisibility(View.VISIBLE);
    }

    private void toggleMorePanel() {
        boolean open = morePanel.getVisibility() != View.VISIBLE;
        closePanels();
        if (!open) {
            showKeyboard();
            return;
        }
        hideKeyboard();
        morePanel.setVisibility(View.VISIBLE);
    }

    private void closePanels() {
        if (emojiPanel != null) {
            emojiPanel.setVisibility(View.GONE);
        }
        if (morePanel != null) {
            morePanel.setVisibility(View.GONE);
        }
    }

    private void showKeyboard() {
        showKeyboard(0L);
    }

    private void showKeyboard(long delayMs) {
        if (etMessage == null) {
            return;
        }
        etMessage.requestFocus();
        Runnable show = () -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            InputMethodManager manager = (InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (manager != null) {
                manager.showSoftInput(etMessage,
                        InputMethodManager.SHOW_IMPLICIT);
            }
        };
        if (delayMs > 0L) {
            etMessage.postDelayed(show, delayMs);
        } else {
            etMessage.post(show);
        }
    }

    private void updateComposerState() {
        if (voiceMode) {
            return;
        }
        boolean hasText = etMessage != null
                && !TextUtils.isEmpty(etMessage.getText());
        if (hasText) {
            closePanels();
        }
        etMessage.setVisibility(View.VISIBLE);
        btnHoldVoice.setVisibility(View.GONE);
        btnKeyboard.setVisibility(View.GONE);
        btnVoice.setVisibility(View.VISIBLE);
        inputActions.setVisibility(View.VISIBLE);
        llEmptyActions.setVisibility(hasText ? View.GONE : View.VISIBLE);
        btnSend.setVisibility(hasText ? View.VISIBLE : View.GONE);
    }

    private void enterVoiceMode() {
        voiceMode = true;
        closePanels();
        hideKeyboard();
        etMessage.setVisibility(View.GONE);
        btnHoldVoice.setVisibility(View.VISIBLE);
        btnVoice.setVisibility(View.GONE);
        btnKeyboard.setVisibility(View.VISIBLE);
        inputActions.setVisibility(View.GONE);
        llEmptyActions.setVisibility(View.GONE);
        btnSend.setVisibility(View.GONE);
        if (!hasRecordPermission()) {
            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
        }
    }

    private void exitVoiceMode() {
        voiceMode = false;
        updateComposerState();
        showKeyboard();
    }

    private boolean onHoldVoiceTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!hasRecordPermission()) {
                    recordAudioPermissionLauncher.launch(
                            Manifest.permission.RECORD_AUDIO);
                    return true;
                }
                recording.start(this, event.getRawY(),
                        getResources().getDisplayMetrics().density);
                return true;
            case MotionEvent.ACTION_MOVE:
                recording.move(event.getRawY());
                return true;
            case MotionEvent.ACTION_UP:
                recording.release();
                return true;
            case MotionEvent.ACTION_CANCEL:
                recording.cancel(true);
                return true;
            default:
                return false;
        }
    }

    private boolean hasRecordPermission() {
        return ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private final class RecordingUi implements VoiceRecordingController.Listener {
        @Override
        public void onStarted() {
            voiceRecordOverlay.setVisibility(View.VISIBLE);
            onElapsed(0L);
            updateVoiceCancelUi(false);
        }

        @Override
        public void onElapsed(long elapsedMs) {
            tvVoiceTimer.setText(formatVoiceDuration(elapsedMs));
        }

        @Override
        public void onCancelChanged(boolean cancel) {
            updateVoiceCancelUi(cancel);
        }

        @Override
        public void onStopped() {
            voiceRecordOverlay.setVisibility(View.GONE);
            btnHoldVoice.setText(R.string.chat_hold_to_talk);
        }

        @Override
        public void onReady(File file, long durationMs) {
            sendMediaFile(file, "voice", "audio/mp4",
                    String.valueOf(durationMs), file.getName());
        }

        @Override
        public void onNotice(VoiceRecordingController.Notice notice) {
            int text;
            switch (notice) {
                case START_FAILED: text = R.string.chat_voice_start_failed; break;
                case CANCELLED: text = R.string.chat_voice_cancelled; break;
                case TOO_SHORT: text = R.string.chat_voice_too_short; break;
                case LIMIT: text = R.string.chat_voice_max_reached; break;
                default: return;
            }
            Toast.makeText(ChatActivity.this, text, Toast.LENGTH_SHORT).show();
        }
    }

    private void updateVoiceCancelUi(boolean cancel) {
        tvVoiceHint.setText(cancel
                ? R.string.chat_voice_release_cancel
                : R.string.chat_voice_slide_cancel);
        tvVoiceHint.setTextColor(ContextCompat.getColor(
                this, cancel ? R.color.danger : R.color.white));
        btnHoldVoice.setText(cancel
                ? R.string.chat_voice_release_cancel
                : R.string.chat_voice_release_send);
    }

    private static String formatVoiceDuration(long ms) {
        long seconds = Math.max(0L, ms) / 1000L;
        long minutes = Math.min(99L, seconds / 60L);
        return String.format(Locale.ROOT, "%02d:%02d",
                minutes, seconds % 60L);
    }

    private void playVoice(Message message) {
        if (message == null) {
            return;
        }
        if (message.fileExpired) {
            Toast.makeText(this, R.string.chat_voice_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String key = ChatAdapter.messageKey(message);
        File file = resolveLocalFile(message);
        if (file == null) {
            if (!sessionManager.isActive(sessionId)) {
                Toast.makeText(this, R.string.chat_voice_unavailable,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (TextUtils.isEmpty(message.fileId)) {
                Toast.makeText(this, R.string.chat_voice_unavailable,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            pendingVoicePlayback = message;
            if (pendingFileRequests.contains(message.fileId)) {
                Toast.makeText(this, R.string.chat_voice_loading,
                        Toast.LENGTH_SHORT).show();
            } else {
                failedFileRequests.remove(message.fileId);
                requestFile(message.fileId);
                Toast.makeText(this, R.string.chat_voice_loading,
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }

        if (key.equals(playingVoiceKey) && voicePlayer.isPlaying()) {
            voicePlayer.pause();
            playingVoiceKey = "";
            pausedVoiceKey = key;
            adapter.setPlayingMessage("");
            return;
        }
        if (key.equals(pausedVoiceKey) && voicePlayer.isPaused()) {
            voicePlayer.resume();
            playingVoiceKey = key;
            pausedVoiceKey = "";
            adapter.setPlayingMessage(key);
            return;
        }

        pendingVoicePlayback = null;
        playingVoiceKey = "";
        pausedVoiceKey = "";
        adapter.setPlayingMessage("");
        voicePlayer.play(file, new VoicePlayer.Listener() {
            @Override
            public void onStarted() {
                playingVoiceKey = key;
                pausedVoiceKey = "";
                adapter.setPlayingMessage(key);
            }

            @Override
            public void onCompleted() {
                playingVoiceKey = "";
                pausedVoiceKey = "";
                adapter.setPlayingMessage("");
            }

            @Override
            public void onError(String detail) {
                playingVoiceKey = "";
                pausedVoiceKey = "";
                adapter.setPlayingMessage("");
                Toast.makeText(ChatActivity.this,
                        R.string.chat_voice_play_failed,
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void stopVoicePlayback() {
        voicePlayer.stop();
        playingVoiceKey = "";
        pausedVoiceKey = "";
        pendingVoicePlayback = null;
        if (adapter != null) {
            adapter.setPlayingMessage("");
        }
    }

    private void hideKeyboard() {
        InputMethodManager manager = (InputMethodManager)
                getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(etMessage.getWindowToken(), 0);
        }
    }

    private void scheduleDraftSave() {
        if (draftSaveRunnable != null) {
            handler.removeCallbacks(draftSaveRunnable);
            draftSaveRunnable = null;
        }
        if (!prefs.isAutoSaveDraft() || muted) {
            return;
        }
        draftSaveRunnable = () -> {
            draftSaveRunnable = null;
            prefs.setDraft(sessionId, etMessage.getText().toString());
        };
        handler.postDelayed(draftSaveRunnable, 300);
    }

    private void saveDraftNow() {
        if (draftSaveRunnable != null) {
            handler.removeCallbacks(draftSaveRunnable);
            draftSaveRunnable = null;
        }
        if (!prefs.isAutoSaveDraft()) {
            return;
        }
        prefs.setDraft(sessionId, muted
                ? mutedDraft : etMessage.getText().toString());
    }

    private void clearDraftNow() {
        if (draftSaveRunnable != null) {
            handler.removeCallbacks(draftSaveRunnable);
            draftSaveRunnable = null;
        }
        prefs.clearDraft(sessionId);
    }

    private void onGalleryResult(List<Uri> uris) {
        // onStart 尚未完成时，等待当前聊天重新注册后再核对会话。
        handler.post(() -> processGallerySelection(uris));
    }

    private void processGallerySelection(List<Uri> uris) {
        if (imageTarget == null || imageBatch != null || isDestroyed() || isFinishing()) return;
        if (uris == null || uris.isEmpty() || muted || kicked) {
            if (muted) Toast.makeText(this, R.string.muted_send, Toast.LENGTH_SHORT).show();
            imageTarget.cancel();
            imageTarget = null;
            return;
        }
        imageBatch = new ImageBatch<>(uris);
        batchReply = replyTarget;
        Toast.makeText(this, imageBatch.truncated() ? R.string.chat_image_batch_limit
                : R.string.chat_image_compressing, Toast.LENGTH_SHORT).show();
        prepareNextImage();
    }

    private void endImageBatch() {
        if (imageBatch == null) return;
        ImageBatch<Uri> batch = imageBatch;
        imageBatch = null;
        batchReply = null;
        imageTarget.cancel();
        imageTarget = null;
        if (!isFinishing() && !isDestroyed() && (batch.size() > 1 || batch.failed() > 0
                || batch.remaining() > 0)) {
            Toast.makeText(this, getString(R.string.chat_image_batch_result,
                    batch.sent(), batch.failed(), batch.remaining()), Toast.LENGTH_SHORT).show();
        }
    }

    private void prepareNextImage() {
        SessionManager.ImageTarget target = imageTarget;
        if (imageBatch.remaining() == 0 || isFinishing() || isDestroyed()
                || kicked || muted || !target.canStore()) {
            endImageBatch();
            return;
        }
        Uri uri = imageBatch.current();
        if (uri == null) return;
        Message message = newMediaMessage("image", "");
        message.senderId = target.senderId();
        if (batchReply != null && batchReply == replyTarget) applyReply(message);
        Context context = getApplicationContext();
        WeakReference<ChatActivity> owner = new WeakReference<>(this);
        AppDatabase db = database;
        MessageDao dao = messageDao;
        db.execute(() -> {
            JSONObject frame;
            try {
                frame = prepareImage(context, uri, message, target, dao);
            } catch (IOException | JSONException | RuntimeException failure) {
                frame = null;
            }
            JSONObject ready = frame;
            db.runOnMain(() -> {
                ChatActivity activity = owner.get();
                if (activity == null || activity.isFinishing() || activity.isDestroyed()
                        || activity.imageTarget != target) {
                    if (message.id > 0 && message.status == Message.STATUS_SENDING) {
                        db.execute(() -> dao.updateStatus(message.sessionId, message.clientMsgId,
                                Message.STATUS_FAILED, null, 0));
                    }
                    return;
                }
                if (message.id <= 0) {
                    if (target.canStore()) activity.imageBatch.skip();
                    activity.prepareNextImage();
                    return;
                }
                activity.submitImage(message, ready, target);
            });
        });
    }

    private void submitImage(Message message, JSONObject frame, SessionManager.ImageTarget target) {
        String id = message.clientMsgId;
        imageBatch.submitted(id);
        if (batchReply != null && batchReply == replyTarget) clearReply();
        batchReply = null;
        adapter.addMessage(message);
        toggleEmpty();
        scrollToBottom();
        if (message.status == Message.STATUS_FAILED) {
            imageBatch.finish(id, false);
            prepareNextImage();
            return;
        }
        if (frame == null || muted || kicked || !target.canSend()) {
            markFailed(id, false, false);
            return;
        }
        pendingPreviews.put(id, previewFor("image"));
        scheduleTimeout(message);
        sendPreparedImage(new WeakReference<>(this), target, frame, id);
    }

    private static void sendPreparedImage(WeakReference<ChatActivity> owner,
                                          SessionManager.ImageTarget target,
                                          JSONObject frame, String id) {
        target.send(frame, new SessionManager.SendCallback() {
            @Override public void onSuccess() {
                // Only MESSAGE_ACK confirms delivery.
            }

            @Override public void onError(String error) {
                ChatActivity activity = owner.get();
                if (activity != null && activity.imageTarget == target
                        && activity.pendingTimeouts.containsKey(id)) {
                    target.stopSending();
                    activity.markFailed(id, false);
                }
            }
        });
    }

    /** 在后台串行处理，只有成功入库的文件留给消息展示和重试。 */
    private static JSONObject prepareImage(Context context, Uri uri, Message message,
                                           SessionManager.ImageTarget target, MessageDao dao)
            throws IOException, JSONException {
        if (!target.canStore()) return null;
        String type = context.getContentResolver().getType(uri);
        if (type != null && !type.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw new IOException("图片类型无效");
        }
        File output = ImageUtil.compressForChat(context, uri);
        boolean stored = false;
        try {
            message.fileSize = output.length();
            if (!output.isFile() || message.fileSize <= 0
                    || message.fileSize > ImageUtil.MAX_CHAT_BYTES || !target.canStore()) {
                return null;
            }
            message.fileMime = GifUtil.isGifFile(output) ? "image/gif" : "image/jpeg";
            message.fileName = output.getName();
            message.localPath = output.getAbsolutePath();
            JSONObject frame = null;
            if (target.canSend()) {
                String data = ImageUtil.fileToDataUri(message.localPath, message.fileMime);
                if (!data.isEmpty()) frame = mediaFrame(message, data);
            }
            if (!target.canStore()) return null;
            message.timestamp = System.currentTimeMillis();
            message.isSelf = true;
            message.status = frame == null ? Message.STATUS_FAILED : Message.STATUS_SENDING;
            message.id = dao.insert(message);
            stored = message.id != -1;
            return stored ? frame : null;
        } finally {
            if (!stored) {
                //noinspection ResultOfMethodCallIgnored
                output.delete();
            }
        }
    }

    /** 批量添加表情，单个失败不影响同批其他文件。 */
    private void processPickedEmojis(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) {
            return;
        }
        int max = 9;
        boolean truncated = uris.size() > max;
        List<Uri> batch = new ArrayList<>(
                uris.subList(0, Math.min(max, uris.size())));
        Toast.makeText(this, R.string.chat_image_compressing,
                Toast.LENGTH_SHORT).show();
        database.execute(() -> {
            int added = 0;
            int failed = 0;
            boolean stockLimit = false;
            for (Uri uri : batch) {
                try {
                    emojiStore.add(uri);
                    added++;
                } catch (IOException e) {
                    if (EmojiStore.ERROR_LIMIT.equals(e.getMessage())) {
                        stockLimit = true;
                        break;
                    }
                    failed++;
                }
            }
            int addedCount = added;
            int failedCount = failed;
            boolean limitReached = stockLimit;
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                emojiAdapter.setFiles(emojiStore.list());
                if (truncated) {
                    Toast.makeText(this, R.string.chat_emoji_batch_limit,
                            Toast.LENGTH_SHORT).show();
                }
                if (addedCount > 0 && failedCount == 0) {
                    Toast.makeText(this,
                            getString(R.string.chat_emoji_batch_added,
                                    addedCount),
                            Toast.LENGTH_SHORT).show();
                } else if (addedCount > 0) {
                    Toast.makeText(this,
                            getString(R.string.chat_emoji_batch_partial,
                                    addedCount, failedCount),
                            Toast.LENGTH_SHORT).show();
                } else if (!limitReached) {
                    Toast.makeText(this, R.string.chat_emoji_batch_failed,
                            Toast.LENGTH_SHORT).show();
                }
                if (limitReached) {
                    Toast.makeText(this, R.string.chat_emoji_limit,
                            Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void processPickedImage(Uri uri, boolean addEmoji) {
        Toast.makeText(this, R.string.chat_image_compressing,
                Toast.LENGTH_SHORT).show();
        database.execute(() -> {
            try {
                File output = addEmoji
                        ? emojiStore.add(uri)
                        : ImageUtil.compressForChat(this, uri);
                deleteCameraTempIfNeeded(uri);
                database.runOnMain(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (addEmoji) {
                        emojiAdapter.setFiles(emojiStore.list());
                        Toast.makeText(this, R.string.chat_emoji_added,
                                Toast.LENGTH_SHORT).show();
                    } else {
                        sendMediaFile(output, "image");
                    }
                });
            } catch (IOException e) {
                deleteCameraTempIfNeeded(uri);
                String message = e.getMessage();
                int text;
                if (message != null && message.contains("1MB")) {
                    text = R.string.chat_image_too_large;
                } else if (addEmoji
                        && EmojiStore.ERROR_LIMIT.equals(message)) {
                    text = R.string.chat_emoji_limit;
                } else {
                    text = R.string.chat_image_pick_failed;
                }
                database.runOnMain(() -> Toast.makeText(
                        this, text, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void deleteCameraTempIfNeeded(Uri uri) {
        if (pendingCameraFile == null || uri == null
                || !"file".equalsIgnoreCase(uri.getScheme())) {
            return;
        }
        if (pendingCameraFile.getAbsolutePath().equals(uri.getPath())) {
            //noinspection ResultOfMethodCallIgnored
            pendingCameraFile.delete();
            pendingCameraFile = null;
            pendingCameraUri = null;
        }
    }

    private void requestCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            launchCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    private void launchCamera() {
        try {
            File dir = new File(getCacheDir(), "chat_camera");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("无法创建拍摄目录");
            }
            pendingCameraFile = new File(dir,
                    "camera_" + System.currentTimeMillis() + ".jpg");
            pendingCameraUri = FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", pendingCameraFile);
            cameraLauncher.launch(pendingCameraUri);
        } catch (Exception e) {
            pendingCameraFile = null;
            pendingCameraUri = null;
            Toast.makeText(this, R.string.chat_camera_failed,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void handleCameraResult(boolean success) {
        if (!success || pendingCameraFile == null
                || !pendingCameraFile.isFile()) {
            if (pendingCameraFile != null) {
                //noinspection ResultOfMethodCallIgnored
                pendingCameraFile.delete();
            }
            pendingCameraFile = null;
            pendingCameraUri = null;
            if (!success) {
                Toast.makeText(this, R.string.chat_camera_failed,
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        processPickedImage(Uri.fromFile(pendingCameraFile), false);
    }

    @Override
    protected void onStart() {
        super.onStart();
        sessionManager.addAnnouncementListener(this);
        sessionManager.setChatListener(this);
        sessionManager.setOpenChatSession(sessionId);
        NotificationHelper.cancelMessage(this, sessionId);
        loadSessionTitle();
        if (sessionManager.isActive(sessionId)) {
            hideBanner();
            btnSend.setEnabled(true);
            if (!historyCleared() && adapter.getItemCount() == 0) {
                requestHistory(null, "history-latest", true);
            }
        } else {
            showBanner(getString(R.string.offline_banner));
            btnSend.setEnabled(true);
        }
        markRead();
    }

    @Override
    protected void onStop() {
        if (imageBatch != null && (isFinishing() || isChangingConfigurations())) {
            endImageBatch();
        }
        if (sessionManager != null) {
            sessionManager.removeAnnouncementListener(this);
        }
        dismissAnnouncementDialog();
        recording.cancel(false);
        stopVoicePlayback();
        gifPlayback.stop();
        if (adapter != null) {
            adapter.setPlayingGif("");
        }
        pendingEmojiSave = null;
        pendingImageSaveMessage = null;
        pendingSaveImageFile = null;
        if (etMessage != null) {
            saveDraftNow();
        }
        sessionManager.setOpenChatSession(-1);
        markRead();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (imageTarget != null) {
            imageTarget.cancel();
            imageTarget = null;
            imageBatch = null;
            batchReply = null;
        }
        gifPlayback.release();
        sessionManager.clearChatListener(this);
        sessionManager.removeAnnouncementListener(this);
        dismissAnnouncementDialog();
        if (draftSaveRunnable != null) {
            handler.removeCallbacks(draftSaveRunnable);
            draftSaveRunnable = null;
        }
        for (Runnable runnable : pendingTimeouts.values()) {
            handler.removeCallbacks(runnable);
        }
        if (!pendingTimeouts.isEmpty()) {
            String[] pendingIds = pendingTimeouts.keySet().toArray(new String[0]);
            database.execute(() -> {
                for (String clientMsgId : pendingIds) {
                    messageDao.updateStatus(sessionId, clientMsgId,
                            Message.STATUS_FAILED, null, 0);
                }
            });
        }
        pendingTimeouts.clear();
        voicePlayer.stop();
        recording.cancel(false);
        super.onDestroy();
    }

    private void loadSelfNickname() {
        ProfileDao userDao = new ProfileDao(database);
        database.execute(() -> {
            Profile user = userDao.get();
            if (user != null) {
                String nickname = user.nickname;
                database.runOnMain(() -> selfNickname = nickname);
            }
        });
    }

    private void loadSessionTitle() {
        database.execute(() -> {
            Session session = sessionDao.getById(sessionId);
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (session != null) {
                    if (!TextUtils.isEmpty(session.displayName())) {
                        roomName = session.displayName();
                    }
                    kicked = session.kicked;
                    muted = !kicked && (session.selfMuted
                            || (session.muteAll
                            && !sessionManager.isSelfAdmin()));
                }
                tvTitle.setText(roomName);
                applyKickedState();
                applyMuteState();
            });
        });
    }

    private void loadLocalMessages(boolean scrollToBottom, int keepPosition) {
        database.execute(() -> {
            List<Message> messages = messageDao.queryAll(sessionId);
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                adapter.setMessages(messages);
                toggleEmpty();
                if (scrollToBottom) {
                    scrollToBottom();
                } else if (keepPosition >= 0 && !messages.isEmpty()) {
                    rvMessages.scrollToPosition(
                            Math.min(keepPosition, messages.size() - 1));
                }
            });
        });
    }

    private void loadMedia(Message message,
                           ShapeableImageView imageView,
                           TextView placeholder,
                           boolean emoji,
                           boolean playGif) {
        String token = ChatAdapter.messageKey(message);
        imageView.setTag(token);
        imageView.setVisibility(View.VISIBLE);
        imageView.setImageDrawable(null);
        placeholder.setVisibility(View.GONE);
        placeholder.setOnClickListener(null);

        if (message.fileExpired) {
            showMediaPlaceholder(imageView, placeholder,
                    R.string.file_expired, null);
            return;
        }

        File local = resolveLocalFile(message);
        if (local != null) {
            showLocalMedia(local, imageView, placeholder, token,
                    emoji, playGif);
            return;
        }

        String fileId = message.fileId;
        if (TextUtils.isEmpty(fileId)) {
            showMediaPlaceholder(imageView, placeholder,
                    R.string.chat_image_unavailable, null);
            return;
        }
        if (!sessionManager.isActive(sessionId)) {
            failedFileRequests.add(fileId);
            showMediaPlaceholder(imageView, placeholder,
                    R.string.chat_image_failed, fileId);
            return;
        }
        if (failedFileRequests.contains(fileId)) {
            showMediaPlaceholder(imageView, placeholder,
                    R.string.chat_image_failed, fileId);
            return;
        }
        if (pendingFileRequests.contains(fileId)) {
            showMediaPlaceholder(imageView, placeholder,
                    R.string.chat_image_loading, null);
            return;
        }
        showMediaPlaceholder(imageView, placeholder,
                R.string.chat_image_loading, null);
        requestFile(fileId);
    }

    private File resolveLocalFile(Message message) {
        if (!TextUtils.isEmpty(message.localPath)) {
            File local = new File(message.localPath);
            if (local.isFile()) {
                return local;
            }
        }
        return ChatFileStore.findCached(this, message.fileId, message.fileMime);
    }

    private void showLocalMedia(File file,
                                ShapeableImageView imageView,
                                TextView placeholder,
                                String token,
                                boolean emoji,
                                boolean playGif) {
        database.execute(() -> {
            if (playGif && GifUtil.isGifFile(file)) {
                GifUtil.GifAnimator animator = GifUtil.createAnimator(
                        this, file, () -> onGifFinished(token));
                if (animator != null) {
                    database.runOnMain(() -> {
                        if (!token.equals(imageView.getTag())) {
                            animator.release();
                            return;
                        }
                        imageView.setImageDrawable(animator.drawable());
                        imageView.setVisibility(View.VISIBLE);
                        placeholder.setVisibility(View.GONE);
                        gifPlayback.start(token, animator);
                    });
                    return;
                }
            }
            Bitmap bitmap = ImageUtil.decodeFileSampled(
                    file, emoji ? 512 : 1600);
            database.runOnMain(() -> {
                if (!token.equals(imageView.getTag())) {
                    return;
                }
                if (bitmap == null) {
                    showMediaPlaceholder(imageView, placeholder,
                            R.string.chat_image_unavailable, null);
                    return;
                }
                imageView.setImageBitmap(bitmap);
                imageView.setVisibility(View.VISIBLE);
                placeholder.setVisibility(View.GONE);
            });
        });
    }

    private void onGifClick(Message message) {
        if (message == null || message.fileExpired) {
            return;
        }
        String key = ChatAdapter.messageKey(message);
        pendingGifKey = "";
        pendingGifFileId = "";
        if (gifPlayback.isPlaying(key)) {
            gifPlayback.stop();
            adapter.setPlayingGif("");
            return;
        }
        File local = resolveLocalFile(message);
        if (local == null) {
            if (sessionManager.isActive(sessionId)
                    && !TextUtils.isEmpty(message.fileId)) {
                pendingGifKey = key;
                pendingGifFileId = message.fileId;
                failedFileRequests.remove(message.fileId);
                if (!pendingFileRequests.contains(message.fileId)) {
                    requestFile(message.fileId);
                }
                Toast.makeText(this, R.string.chat_image_loading,
                        Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, R.string.chat_image_unavailable,
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        gifPlayback.stop();
        adapter.setPlayingGif(key);
    }

    private void onGifFinished(String key) {
        if (!gifPlayback.isPlaying(key)) {
            return;
        }
        gifPlayback.stop();
        adapter.setPlayingGif("");
    }

    private void onGifDetached(String key) {
        if (gifPlayback.isPlaying(key)) {
            gifPlayback.stop();
        }
        adapter.clearPlayingGifIf(key);
    }

    private void showMediaPlaceholder(ShapeableImageView imageView,
                                      TextView placeholder,
                                      int textRes,
                                      String retryFileId) {
        imageView.setVisibility(View.GONE);
        imageView.setImageDrawable(null);
        placeholder.setVisibility(View.VISIBLE);
        placeholder.setText(textRes);
        if (retryFileId == null) {
            placeholder.setOnClickListener(null);
        } else {
            placeholder.setOnClickListener(v -> {
                failedFileRequests.remove(retryFileId);
                pendingFileRequests.remove(retryFileId);
                adapter.notifyDataSetChanged();
            });
        }
    }

    private void requestFile(String fileId) {
        if (TextUtils.isEmpty(fileId)) {
            return;
        }
        if (!sessionManager.isActive(sessionId)) {
            failedFileRequests.add(fileId);
            return;
        }
        pendingFileRequests.add(fileId);
        try {
            JSONObject data = new JSONObject();
            data.put("fileId", fileId);
            JSONObject frame = Protocol.frame(Protocol.FILE_REQ, data);
            frame.put("reqId", "file|" + fileId);
            sessionManager.sendFrame(frame, new SessionManager.SendCallback() {
                @Override
                public void onSuccess() {
                }

                @Override
                public void onError(String error) {
                    database.runOnMain(() -> {
                        pendingFileRequests.remove(fileId);
                        failedFileRequests.add(fileId);
                        adapter.notifyDataSetChanged();
                    });
                }
            });
        } catch (JSONException e) {
            pendingFileRequests.remove(fileId);
            failedFileRequests.add(fileId);
        }
    }

    private void handleFileResponse(JSONObject data) {
        String fileId = data.optString("fileId", "");
        if (fileId.isEmpty()) {
            return;
        }
        pendingFileRequests.remove(fileId);
        if (data.optBoolean("expired", false)) {
            failedFileRequests.remove(fileId);
            if (pendingVoicePlayback != null
                    && fileId.equals(pendingVoicePlayback.fileId)) {
                pendingVoicePlayback = null;
                Toast.makeText(this, R.string.chat_voice_unavailable,
                        Toast.LENGTH_SHORT).show();
            }
            if (pendingEmojiSave != null
                    && fileId.equals(pendingEmojiSave.fileId)) {
                pendingEmojiSave = null;
                Toast.makeText(this, R.string.chat_emoji_unavailable,
                        Toast.LENGTH_SHORT).show();
            }
            if (pendingImageSaveMessage != null
                    && fileId.equals(pendingImageSaveMessage.fileId)) {
                pendingImageSaveMessage = null;
                Toast.makeText(this, R.string.chat_image_unavailable,
                        Toast.LENGTH_SHORT).show();
            }
            if (fileId.equals(pendingGifFileId)) {
                pendingGifKey = "";
                pendingGifFileId = "";
            }
            database.execute(() -> messageDao.markFileExpiredByFileId(
                    sessionId, fileId));
            adapter.markFileExpired(fileId);
            return;
        }

        String encoded = data.optString("data", "");
        String mime = data.optString("mime", "image/jpeg");
        if (encoded.isEmpty()) {
            failedFileRequests.add(fileId);
            if (fileId.equals(pendingGifFileId)) {
                pendingGifKey = "";
                pendingGifFileId = "";
            }
            if (pendingVoicePlayback != null
                    && fileId.equals(pendingVoicePlayback.fileId)) {
                pendingVoicePlayback = null;
                Toast.makeText(this, R.string.chat_voice_unavailable,
                        Toast.LENGTH_SHORT).show();
            }
            if (pendingEmojiSave != null
                    && fileId.equals(pendingEmojiSave.fileId)) {
                pendingEmojiSave = null;
                Toast.makeText(this, R.string.chat_emoji_unavailable,
                        Toast.LENGTH_SHORT).show();
            }
            if (pendingImageSaveMessage != null
                    && fileId.equals(pendingImageSaveMessage.fileId)) {
                pendingImageSaveMessage = null;
                Toast.makeText(this, R.string.chat_image_unavailable,
                        Toast.LENGTH_SHORT).show();
            }
            adapter.notifyFileChanged(fileId);
            return;
        }
        database.execute(() -> {
            try {
                byte[] bytes = decodeBase64(encoded);
                File file = ChatFileStore.save(this, fileId, mime, bytes);
                messageDao.updateLocalPathByFileId(
                        sessionId, fileId, file.getAbsolutePath());
                database.runOnMain(() -> {
                    failedFileRequests.remove(fileId);
                    adapter.updateFilePath(fileId, file.getAbsolutePath());
                    if (!pendingGifFileId.isEmpty()
                            && fileId.equals(pendingGifFileId)) {
                        String key = pendingGifKey;
                        pendingGifKey = "";
                        pendingGifFileId = "";
                        if (!key.isEmpty()) {
                            gifPlayback.stop();
                            adapter.setPlayingGif(key);
                        }
                    }
                    Message pendingEmoji = pendingEmojiSave;
                    if (pendingEmoji != null
                            && fileId.equals(pendingEmoji.fileId)) {
                        pendingEmojiSave = null;
                        pendingEmoji.localPath = file.getAbsolutePath();
                        saveEmojiFile(file);
                    }
                    Message pendingImage = pendingImageSaveMessage;
                    if (pendingImage != null
                            && fileId.equals(pendingImage.fileId)) {
                        pendingImageSaveMessage = null;
                        pendingImage.localPath = file.getAbsolutePath();
                        saveImageToGallery(file);
                    }
                    Message pendingVoice = pendingVoicePlayback;
                    if (pendingVoice != null
                            && fileId.equals(pendingVoice.fileId)) {
                        pendingVoicePlayback = null;
                        pendingVoice.localPath = file.getAbsolutePath();
                        playVoice(pendingVoice);
                    }
                });
            } catch (Exception e) {
                database.runOnMain(() -> {
                    failedFileRequests.add(fileId);
                    if (fileId.equals(pendingGifFileId)) {
                        pendingGifKey = "";
                        pendingGifFileId = "";
                    }
                    adapter.notifyFileChanged(fileId);
                });
            }
        });
    }

    private static byte[] decodeBase64(String encoded) {
        String payload = encoded;
        int comma = payload.indexOf(',');
        if (payload.startsWith("data:") && comma > 0) {
            payload = payload.substring(comma + 1);
        }
        return Base64.decode(payload, Base64.DEFAULT);
    }

    private void handleFileRequestError(JSONObject frame) {
        String reqId = frame.optString("reqId", "");
        if (!reqId.startsWith("file|")) {
            return;
        }
        String fileId = reqId.substring("file|".length());
        pendingFileRequests.remove(fileId);
        failedFileRequests.add(fileId);
        if (fileId.equals(pendingGifFileId)) {
            pendingGifKey = "";
            pendingGifFileId = "";
        }
        if (pendingVoicePlayback != null
                && fileId.equals(pendingVoicePlayback.fileId)) {
            pendingVoicePlayback = null;
            Toast.makeText(this, R.string.chat_voice_unavailable,
                    Toast.LENGTH_SHORT).show();
        }
        if (pendingEmojiSave != null
                && fileId.equals(pendingEmojiSave.fileId)) {
            pendingEmojiSave = null;
            Toast.makeText(this, R.string.chat_emoji_unavailable,
                    Toast.LENGTH_SHORT).show();
        }
        if (pendingImageSaveMessage != null
                && fileId.equals(pendingImageSaveMessage.fileId)) {
            pendingImageSaveMessage = null;
            Toast.makeText(this, R.string.chat_image_unavailable,
                    Toast.LENGTH_SHORT).show();
        }
        adapter.notifyDataSetChanged();
    }

    private void toggleEmpty() {
        tvEmpty.setVisibility(adapter.getItemCount() == 0
                ? View.VISIBLE
                : View.GONE);
    }

    private void scrollToBottom() {
        rvMessages.post(() -> {
            if (adapter.getItemCount() > 0) {
                rvMessages.scrollToPosition(adapter.getItemCount() - 1);
                atBottom = true;
            }
        });
    }

    private void markRead() {
        if (sessionId > 0) {
            database.execute(() -> sessionDao.markRead(sessionId));
        }
    }

    private void insertMention(String nickname) {
        String name = TextUtils.isEmpty(nickname)
                ? getString(R.string.member_default)
                : nickname;
        String mention = getString(R.string.chat_mention_format, name);
        if (!mention.endsWith(" ")) {
            mention += " ";
        }
        Editable editable = etMessage.getText();
        int start = etMessage.getSelectionStart();
        if (start < 0) {
            start = editable.length();
        }
        boolean needSpace = start > 0
                && !Character.isWhitespace(editable.charAt(start - 1));
        String insertion = (needSpace ? " " : "") + mention;
        editable.insert(start, insertion);
        etMessage.setSelection(start + insertion.length());
        closePanels();
        // 底部操作菜单关闭后窗口焦点会短暂切换，延迟打开输入法更稳定。
        showKeyboard(180L);
    }

    private void pokeUser(String userId, String nickname) {
        if (TextUtils.isEmpty(userId)) {
            return;
        }
        if (!sessionManager.isActive(sessionId)) {
            Toast.makeText(this, R.string.send_offline, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            JSONObject data = new JSONObject();
            data.put("targetId", userId);
            JSONObject frame = Protocol.frame(Protocol.POKE_REQ, data);
            frame.put("reqId", "poke-" + System.currentTimeMillis());
            sessionManager.sendFrame(frame, new SessionManager.SendCallback() {
                @Override
                public void onSuccess() {
                }

                @Override
                public void onError(String error) {
                    Toast.makeText(ChatActivity.this,
                            R.string.poke_failed, Toast.LENGTH_SHORT).show();
                }
            });
        } catch (JSONException e) {
            Toast.makeText(this, R.string.poke_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void showMessageActions(Message message) {
        String type = message.msgType == null ? "text" : message.msgType;
        boolean system = "system".equals(type);
        boolean canCopy = !TextUtils.isEmpty(message.content)
                && ("text".equals(type) || "ai".equals(type) || system);
        boolean canSaveImage = "image".equals(type) && !message.fileExpired;
        boolean canSaveEmoji = "emoji".equals(type) && !message.fileExpired;
        boolean canReply = !system && !TextUtils.isEmpty(message.msgId);
        boolean admin = sessionManager.isSelfAdmin() && !kicked;
        boolean canRecall = !system
                && !TextUtils.isEmpty(message.msgId)
                && message.status == Message.STATUS_SENT
                && (admin || (message.isSelf
                && System.currentTimeMillis() - message.timestamp
                <= RECALL_WINDOW_MS));

        ArrayList<BottomSheetMenu.Action> actions = new ArrayList<>();
        if (canCopy) {
            actions.add(new BottomSheetMenu.Action(
                    getString(R.string.message_copy),
                    () -> copyMessage(message)));
        }
        if (canSaveImage) {
            actions.add(new BottomSheetMenu.Action(
                    getString(R.string.chat_image_save),
                    () -> saveImageMessage(message)));
        }
        if (canSaveEmoji) {
            actions.add(new BottomSheetMenu.Action(
                    getString(R.string.chat_emoji_save),
                    () -> saveEmojiMessage(message)));
        }
        if (canReply) {
            actions.add(new BottomSheetMenu.Action(
                    getString(R.string.message_reply),
                    () -> startReply(message)));
        }
        if (canRecall) {
            actions.add(new BottomSheetMenu.Action(
                    getString(R.string.message_recall),
                    () -> {
                        if (admin && !message.isSelf) {
                            confirmAdminRecall(message);
                        } else {
                            requestRecall(message);
                        }
                    }));
        }
        if (!actions.isEmpty()) {
            BottomSheetMenu.showActions(this, null, actions);
        }
    }

    private void startReply(Message message) {
        if (message == null || TextUtils.isEmpty(message.msgId)
                || kicked || muted) {
            return;
        }
        replyTarget = message;
        if (replyComposerBar != null) {
            replyComposerBar.setVisibility(View.VISIBLE);
        }
        if (tvComposerReply != null) {
            tvComposerReply.setText(replyLabel(message));
        }
        String name;
        if (isAiMessage(message)) {
            String aiName = message.senderName == null
                    ? "" : message.senderName.trim();
            name = aiName.isEmpty() ? AI_USERNAME : aiName;
        } else {
            name = TextUtils.isEmpty(message.senderName)
                    ? getString(R.string.member_default)
                    : message.senderName;
        }
        insertMention(name);
    }

    private static boolean isAiMessage(Message message) {
        if (message == null) {
            return false;
        }
        if ("ai".equals(message.msgType)
                || AI_USER_ID.equals(message.senderId)) {
            return true;
        }
        return message.senderUsername != null
                && AI_USERNAME.equalsIgnoreCase(
                message.senderUsername.trim());
    }

    private void clearReply() {
        replyTarget = null;
        if (replyComposerBar != null) {
            replyComposerBar.setVisibility(View.GONE);
        }
        if (tvComposerReply != null) {
            tvComposerReply.setText("");
        }
    }

    private String replyLabel(Message message) {
        String name = TextUtils.isEmpty(message.senderName)
                ? getString(R.string.member_default) : message.senderName;
        return name + "：" + replyPreview(message);
    }

    private static String replyPreview(Message message) {
        if (message == null) {
            return "";
        }
        String type = message.msgType == null ? "text" : message.msgType;
        if ("image".equals(type)) {
            return "[图片]";
        }
        if ("emoji".equals(type)) {
            return "[表情]";
        }
        if ("voice".equals(type)) {
            return "[语音]";
        }
        String content = message.content == null ? "" : message.content;
        return content.length() > 200
                ? content.substring(0, 200) + "…" : content;
    }

    private void applyReply(Message message) {
        if (replyTarget == null || message == null) {
            return;
        }
        message.replyToMsgId = replyTarget.msgId;
        message.replySenderName = replyTarget.senderName;
        message.replySenderUsername = replyTarget.senderUsername;
        message.replyPreview = replyPreview(replyTarget);
        message.replyType = replyTarget.msgType;
        message.replyRecalled = false;
    }

    private static void putReply(JSONObject data, Message message)
            throws JSONException {
        if (message.replyToMsgId != null
                && !message.replyToMsgId.isEmpty()) {
            data.put("replyToMsgId", message.replyToMsgId);
        }
    }

    private void saveImageMessage(Message message) {
        if (message == null || message.fileExpired) {
            Toast.makeText(this, R.string.chat_image_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        File local = resolveLocalFile(message);
        if (local != null) {
            saveImageToGallery(local);
            return;
        }
        if (!sessionManager.isActive(sessionId)
                || TextUtils.isEmpty(message.fileId)) {
            Toast.makeText(this, R.string.chat_image_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        pendingImageSaveMessage = message;
        failedFileRequests.remove(message.fileId);
        if (!pendingFileRequests.contains(message.fileId)) {
            requestFile(message.fileId);
        }
        Toast.makeText(this, R.string.chat_image_loading,
                Toast.LENGTH_SHORT).show();
    }

    private void saveEmojiMessage(Message message) {
        if (message == null || message.fileExpired) {
            Toast.makeText(this, R.string.chat_emoji_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        File local = resolveLocalFile(message);
        if (local != null) {
            saveEmojiFile(local);
            return;
        }
        if (!sessionManager.isActive(sessionId)
                || TextUtils.isEmpty(message.fileId)) {
            Toast.makeText(this, R.string.chat_emoji_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        pendingEmojiSave = message;
        failedFileRequests.remove(message.fileId);
        if (!pendingFileRequests.contains(message.fileId)) {
            requestFile(message.fileId);
        }
        Toast.makeText(this, R.string.chat_emoji_saving,
                Toast.LENGTH_SHORT).show();
    }

    private void saveEmojiFile(File source) {
        database.execute(() -> {
            try {
                emojiStore.importFile(source);
                database.runOnMain(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    emojiAdapter.setFiles(emojiStore.list());
                    Toast.makeText(this, R.string.chat_emoji_saved,
                            Toast.LENGTH_SHORT).show();
                });
            } catch (IOException e) {
                int text = EmojiStore.ERROR_LIMIT.equals(e.getMessage())
                        ? R.string.chat_emoji_limit
                        : R.string.chat_emoji_save_failed;
                database.runOnMain(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void copyMessage(Message message) {
        ClipboardManager manager = (ClipboardManager)
                getSystemService(CLIPBOARD_SERVICE);
        if (manager != null) {
            manager.setPrimaryClip(ClipData.newPlainText(
                    "CoTalk", message.content));
            Toast.makeText(this, R.string.message_copied,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmAdminRecall(Message message) {
        String sender = TextUtils.isEmpty(message.senderName)
                ? getString(R.string.admin_recall_unknown_sender)
                : message.senderName;
        BottomSheetMenu.showConfirm(
                this,
                getString(R.string.admin_recall_title),
                getString(R.string.admin_recall_message, sender),
                getString(R.string.admin_recall_action),
                true,
                () -> requestRecall(message));
    }

    private void requestRecall(Message message) {
        if (!sessionManager.isActive(sessionId)) {
            Toast.makeText(this, R.string.send_offline, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            JSONObject data = new JSONObject();
            data.put("msgId", message.msgId);
            JSONObject frame = Protocol.frame(Protocol.RECALL_REQ, data);
            frame.put("reqId", "recall-" + System.currentTimeMillis());
            sessionManager.sendFrame(frame, new SessionManager.SendCallback() {
                @Override
                public void onSuccess() {
                }

                @Override
                public void onError(String error) {
                    Toast.makeText(ChatActivity.this,
                            getString(R.string.message_recall_failed, error),
                            Toast.LENGTH_SHORT).show();
                }
            });
        } catch (JSONException e) {
            Toast.makeText(this,
                    getString(R.string.message_recall_failed, ""),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void showImageFullscreen(Message message) {
        if (!"image".equals(message.msgType) || message.fileExpired) {
            return;
        }
        File file = resolveLocalFile(message);
        if (file == null) {
            Toast.makeText(this, R.string.chat_image_loading,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        database.execute(() -> {
            Bitmap bitmap = ImageUtil.decodeFileSampled(file, 2048);
            database.runOnMain(() -> {
                if (bitmap == null || isFinishing() || isDestroyed()) {
                    if (bitmap != null) {
                        bitmap.recycle();
                    }
                    Toast.makeText(this, R.string.chat_image_loading_failed,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                Dialog dialog = new Dialog(this,
                        android.R.style.Theme_Black_NoTitleBar_Fullscreen);
                ZoomImageView imageView = new ZoomImageView(this);
                imageView.setImageBitmap(bitmap);
                imageView.setOnClickListener(v -> dialog.dismiss());
                imageView.setOnLongPressListener(() ->
                        showImageSaveDialog(file));
                dialog.setContentView(imageView,
                        new ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
                dialog.setOnDismissListener(d -> bitmap.recycle());
                dialog.show();
                Window window = dialog.getWindow();
                if (window != null) {
                    window.setBackgroundDrawable(
                            new ColorDrawable(Color.BLACK));
                    window.setLayout(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT);
                }
                imageView.post(imageView::resetMatrix);
            });
        });
    }

    private void showImageSaveDialog(File file) {
        ArrayList<BottomSheetMenu.Action> actions = new ArrayList<>();
        actions.add(new BottomSheetMenu.Action(
                getString(R.string.chat_image_save),
                () -> saveImageToGallery(file)));
        BottomSheetMenu.showActions(this, null, actions);
    }

    private void saveImageToGallery(File file) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingSaveImageFile = file;
            storagePermissionLauncher.launch(
                    Manifest.permission.WRITE_EXTERNAL_STORAGE);
            return;
        }
        saveImageFile(file);
    }

    private void saveImageFile(File file) {
        database.execute(() -> {
            try {
                MediaSaver.saveImageToGallery(this, file);
                database.runOnMain(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, R.string.chat_image_saved,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                database.runOnMain(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, R.string.chat_image_save_failed,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void applyKickedState() {
        if (!kicked) {
            return;
        }
        showBanner(getString(R.string.kicked_banner));
        etMessage.setEnabled(false);
        btnSend.setEnabled(false);
        btnEmoji.setEnabled(false);
        btnMore.setEnabled(false);
        btnVoice.setEnabled(false);
    }

    private void applyMuteState() {
        if (kicked) {
            return;
        }
        if (muted) {
            if (etMessage != null && etMessage.isEnabled()) {
                mutedDraft = etMessage.getText().toString();
            }
            showBanner(getString(sessionManager.isMuteAll()
                    ? R.string.mute_all_banner : R.string.muted_banner));
            if (etMessage != null) {
                etMessage.setEnabled(false);
                etMessage.setGravity(Gravity.CENTER);
                etMessage.setText(R.string.muted_placeholder);
            }
            if (btnSend != null) {
                btnSend.setEnabled(false);
            }
            if (btnEmoji != null) {
                btnEmoji.setEnabled(false);
            }
            if (btnMore != null) {
                btnMore.setEnabled(false);
            }
            if (btnVoice != null) {
                btnVoice.setEnabled(false);
            }
            return;
        }
        if (!sessionManager.isActive(sessionId)) {
            return;
        }
        hideBanner();
        if (etMessage != null) {
            etMessage.setEnabled(true);
            etMessage.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            if (etMessage.getText().toString().equals(
                    getString(R.string.muted_placeholder))) {
                etMessage.setText(mutedDraft);
                mutedDraft = "";
                etMessage.setSelection(etMessage.getText().length());
            }
        }
        if (btnSend != null) {
            btnSend.setEnabled(true);
        }
        if (btnEmoji != null) {
            btnEmoji.setEnabled(true);
        }
        if (btnMore != null) {
            btnMore.setEnabled(true);
        }
        if (btnVoice != null) {
            btnVoice.setEnabled(true);
        }
        updateComposerState();
    }

    private void sendMessage() {
        if (kicked) {
            Toast.makeText(this, R.string.kicked_send,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (muted) {
            Toast.makeText(this, R.string.muted_send,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String content = etMessage.getText().toString().trim();
        if (content.isEmpty()) {
            return;
        }
        if (content.length() > MAX_MESSAGE_LENGTH) {
            Toast.makeText(this, R.string.message_too_long, Toast.LENGTH_SHORT).show();
            return;
        }
        boolean online = sessionManager.isActive(sessionId);

        String clientMsgId = "cm-" + UUID.randomUUID().toString()
                .replace("-", "")
                .substring(0, 16);
        Message message = new Message();
        message.sessionId = sessionId;
        message.clientMsgId = clientMsgId;
        message.senderId = sessionManager.getSelfUserId();
        message.senderName = selfNickname;
        message.senderAvatarVersion = sessionManager.getSelfAvatarVersion();
        message.content = content;
        message.msgType = "text";
        message.timestamp = System.currentTimeMillis();
        message.isSelf = true;
        message.status = online
                ? Message.STATUS_SENDING : Message.STATUS_FAILED;
        applyReply(message);

        etMessage.setText("");
        clearDraftNow();
        clearReply();
        if (online) {
            pendingPreviews.put(clientMsgId, content);
        }

        database.execute(() -> {
            long id = messageDao.insert(message);
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (id == -1) {
                    pendingPreviews.remove(clientMsgId);
                    etMessage.setText(content);
                    Toast.makeText(this, R.string.send_failed, Toast.LENGTH_SHORT).show();
                    return;
                }
                message.id = id;
                adapter.addMessage(message);
                toggleEmpty();
                scrollToBottom();
                if (!online) {
                    showSendFailureToast();
                    return;
                }
                scheduleTimeout(message);
                sendChatFrame(message);
            });
        });
    }

    private void sendMediaFile(File file, String type) {
        if (muted) {
            Toast.makeText(this, R.string.muted_send,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String mime = file != null && GifUtil.isGifFile(file)
                ? "image/gif" : "image/jpeg";
        sendMediaFile(file, type, mime, "", file == null
                ? "" : file.getName());
    }

    private void sendMediaFile(File file,
                               String type,
                               String mime,
                               String content,
                               String fileName) {
        if (file == null || !file.isFile()) {
            Toast.makeText(this, R.string.chat_image_pick_failed,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        long size = file.length();
        if (size <= 0 || size > ImageUtil.MAX_CHAT_BYTES) {
            Toast.makeText(this, R.string.chat_image_too_large,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        boolean online = sessionManager.isActive(sessionId);
        boolean featureEnabled = isFeatureEnabled(type);

        Message message = newMediaMessage(type, content);
        String clientMsgId = message.clientMsgId;
        message.fileName = fileName == null ? file.getName() : fileName;
        message.fileMime = mime == null || mime.isEmpty()
                ? "image/jpeg" : mime;
        message.fileSize = size;
        message.localPath = file.getAbsolutePath();
        message.timestamp = System.currentTimeMillis();
        message.isSelf = true;
        applyReply(message);
        clearReply();
        message.status = online && featureEnabled
                ? Message.STATUS_SENDING : Message.STATUS_FAILED;
        if (online && featureEnabled) {
            pendingPreviews.put(clientMsgId, previewFor(type));
        }

        database.execute(() -> {
            long id = messageDao.insert(message);
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (id == -1) {
                    pendingPreviews.remove(clientMsgId);
                    Toast.makeText(this, R.string.send_failed,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                message.id = id;
                adapter.addMessage(message);
                toggleEmpty();
                scrollToBottom();
                if (!online) {
                    showSendFailureToast();
                    return;
                }
                if (!featureEnabled) {
                    Toast.makeText(this, R.string.room_feature_disabled,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                scheduleTimeout(message);
                sendMediaFrame(message);
            });
        });
    }

    private Message newMediaMessage(String type, String content) {
        Message message = new Message();
        message.sessionId = sessionId;
        message.clientMsgId = "cm-" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 16);
        message.senderId = sessionManager.getSelfUserId();
        message.senderName = selfNickname;
        message.senderAvatarVersion = sessionManager.getSelfAvatarVersion();
        message.content = content == null ? "" : content;
        message.msgType = type;
        return message;
    }

    private boolean isFeatureEnabled(String type) {
        if ("image".equals(type)) {
            return sessionManager.isImageEnabled();
        }
        if ("voice".equals(type)) {
            return sessionManager.isVoiceEnabled();
        }
        if ("emoji".equals(type)) {
            return sessionManager.isEmojiEnabled();
        }
        return true;
    }

    private static JSONObject mediaFrame(Message message, String dataUri) throws JSONException {
        JSONObject data = new JSONObject();
        data.put("content", message.content == null ? "" : message.content);
        data.put("clientMsgId", message.clientMsgId);
        data.put("type", message.msgType);
        data.put("mime", message.fileMime);
        data.put("fileName", message.fileName);
        data.put("data", dataUri);
        putReply(data, message);
        JSONObject frame = Protocol.frame(Protocol.CHAT, data);
        frame.put("reqId", "chat-" + message.clientMsgId);
        return frame;
    }

    private void sendMediaFrame(Message message) {
        SessionManager.ImageTarget target = "image".equals(message.msgType)
                ? sessionManager.imageTarget(message.sessionId) : null;
        database.execute(() -> {
            String dataUri;
            try {
                dataUri = ImageUtil.fileToDataUri(
                        message.localPath, message.fileMime);
            } catch (Exception e) {
                dataUri = "";
            }
            if (dataUri.isEmpty()) {
                database.runOnMain(() -> markFailed(message.clientMsgId, false));
                return;
            }
            try {
                JSONObject frame = mediaFrame(message, dataUri);
                SessionManager.SendCallback callback = new SessionManager.SendCallback() {
                    @Override
                    public void onSuccess() {
                        // 等 message_ack。
                    }

                    @Override
                    public void onError(String error) {
                        markFailed(message.clientMsgId, false);
                    }
                };
                if (target == null) {
                    sessionManager.sendFrame(frame, callback);
                } else {
                    database.runOnMain(() -> {
                        if (pendingTimeouts.containsKey(message.clientMsgId)) {
                            target.send(frame, callback);
                        }
                    });
                }
            } catch (JSONException e) {
                database.runOnMain(() ->
                        markFailed(message.clientMsgId, false));
            }
        });
    }

    private static String previewFor(String type) {
        if ("emoji".equals(type)) {
            return "[表情]";
        }
        if ("voice".equals(type)) {
            return "[语音]";
        }
        return "[图片]";
    }

    private void sendChatFrame(Message message) {
        try {
            JSONObject data = new JSONObject();
            data.put("content", message.content);
            data.put("clientMsgId", message.clientMsgId);
            putReply(data, message);
            JSONObject frame = Protocol.frame(Protocol.CHAT, data);
            frame.put("reqId", "chat-" + message.clientMsgId);

            sessionManager.sendFrame(frame, new SessionManager.SendCallback() {
                @Override
                public void onSuccess() {
                    // 等 message_ack。
                }

                @Override
                public void onError(String error) {
                    markFailed(message.clientMsgId, false);
                }
            });
        } catch (JSONException e) {
            markFailed(message.clientMsgId, false);
        }
    }

    private void scheduleTimeout(Message message) {
        Runnable timeout = () -> {
            if (pendingTimeouts.remove(message.clientMsgId) != null) {
                markFailed(message.clientMsgId, true);
            }
        };
        pendingTimeouts.put(message.clientMsgId, timeout);
        handler.postDelayed(timeout, SEND_TIMEOUT_MS);
    }

    private void markFailed(String clientMsgId, boolean timeout) {
        markFailed(clientMsgId, timeout, true);
    }

    private void markFailed(String clientMsgId,
                            boolean timeout,
                            boolean showToast) {
        Runnable pending = pendingTimeouts.remove(clientMsgId);
        if (pending != null) {
            handler.removeCallbacks(pending);
        }
        pendingPreviews.remove(clientMsgId);
        adapter.updateStatus(clientMsgId, Message.STATUS_FAILED);
        database.execute(() -> messageDao.updateStatus(
                sessionId, clientMsgId, Message.STATUS_FAILED, null, 0));
        if (imageBatch != null && imageBatch.finish(clientMsgId, false)) {
            if (timeout || !imageTarget.canSend()) imageTarget.stopSending();
            prepareNextImage();
            return;
        }
        if (!showToast) {
            return;
        }
        if (timeout) {
            Toast.makeText(this, R.string.send_timeout, Toast.LENGTH_SHORT).show();
        } else {
            showSendFailureToast();
        }
    }

    private void showSendFailureToast() {
        long now = System.currentTimeMillis();
        if (now - lastSendFailureToastAt < 1000L) {
            return;
        }
        lastSendFailureToastAt = now;
        Toast.makeText(this, R.string.send_failed_connection,
                Toast.LENGTH_SHORT).show();
    }

    private void retryMessage(Message message) {
        if (!sessionManager.isActive(sessionId)) {
            showSendFailureToast();
            return;
        }
        if (message.clientMsgId == null) {
            return;
        }
        boolean media = "image".equals(message.msgType)
                || "emoji".equals(message.msgType)
                || "voice".equals(message.msgType);
        if (media && !isFeatureEnabled(message.msgType)) {
            adapter.updateStatus(message.clientMsgId, Message.STATUS_FAILED);
            Toast.makeText(this, R.string.room_feature_disabled,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (media && (TextUtils.isEmpty(message.localPath)
                || !new File(message.localPath).isFile())) {
            Toast.makeText(this, "voice".equals(message.msgType)
                            ? R.string.chat_voice_unavailable
                            : R.string.chat_image_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        pendingPreviews.put(message.clientMsgId,
                media ? previewFor(message.msgType) : message.content);
        adapter.updateStatus(message.clientMsgId, Message.STATUS_SENDING);
        database.execute(() -> messageDao.updateStatus(
                sessionId, message.clientMsgId, Message.STATUS_SENDING, null, 0));
        scheduleTimeout(message);
        if (media) {
            sendMediaFrame(message);
        } else {
            sendChatFrame(message);
        }
    }

    private void handleAck(JSONObject data) {
        String clientMsgId = data.optString("clientMsgId", "");
        String msgId = data.optString("msgId", "");
        if (imageBatch != null && clientMsgId.equals(imageBatch.waitingId()) && msgId.isEmpty()) {
            return;
        }
        if (clientMsgId.isEmpty()) {
            return;
        }
        Runnable pending = pendingTimeouts.remove(clientMsgId);
        if (pending != null) {
            handler.removeCallbacks(pending);
        }
        String preview = pendingPreviews.remove(clientMsgId);
        long seq = data.optLong("seq", 0);
        long ts = data.optLong("ts", System.currentTimeMillis());
        String fileId = data.optString("fileId", "");
        String fileName = data.optString("fileName", "");
        String fileMime = data.optString("fileMime", "");
        long fileSize = data.optLong("fileSize", 0);
        boolean fileExpired = data.optBoolean("fileExpired", false);

        database.execute(() -> {
            int updated = messageDao.updateSent(
                    sessionId, clientMsgId, msgId, seq,
                    fileId, fileName, fileMime, fileSize, fileExpired);
            database.runOnMain(() -> {
                Message current = adapter.findMessage(clientMsgId);
                if (updated == 0 || current == null) {
                    loadLocalMessages(false, -1);
                } else {
                    current.msgId = msgId;
                    if (seq > 0) {
                        current.seq = seq;
                    }
                    current.status = Message.STATUS_SENT;
                    if (!TextUtils.isEmpty(fileId)) {
                        current.fileId = fileId;
                        current.fileName = fileName;
                        current.fileMime = fileMime;
                        current.fileSize = fileSize;
                        current.fileExpired = fileExpired;
                    }
                    adapter.updateMessage(current);
                }
                if (preview != null) {
                    sessionManager.updateLocalSummary(
                            sessionId, "我: " + preview, ts, seq);
                }
            });
        });
        if (imageBatch != null && !msgId.isEmpty() && imageBatch.finish(clientMsgId, true)) {
            prepareNextImage();
        }
    }

    private void handleIncoming(JSONObject data) {
        String msgId = data.optString("msgId", "");
        if (msgId.isEmpty()) {
            return;
        }
        Message message = new Message();
        message.sessionId = sessionId;
        message.msgId = msgId;
        message.seq = data.optLong("seq", 0);
        message.senderId = data.optString("senderId", "");
        message.senderName = data.optString("senderName", "");
        message.senderUsername = data.optString("senderUsername", "");
        message.senderAvatarVersion = data.optInt("senderAvatarVersion", 0);
        message.content = data.optString("content", "");
        message.msgType = data.optString("type", "text");
        message.fileId = data.optString("fileId", "");
        message.fileName = data.optString("fileName", "");
        message.fileMime = data.optString("fileMime", "");
        message.fileSize = data.optLong("fileSize", 0);
        message.fileExpired = data.optBoolean("fileExpired", false);
        message.senderAdmin = data.optBoolean("senderAdmin", false);
        JSONObject reply = data.optJSONObject("reply");
        if (reply != null) {
            message.replyToMsgId = reply.optString("msgId", "");
            message.replySenderName = reply.optString("senderName", "");
            message.replySenderUsername = reply.optString(
                    "senderUsername", "");
            message.replyPreview = reply.optString("preview", "");
            message.replyType = reply.optString("type", "text");
            message.replyRecalled = reply.optBoolean("recalled", false);
        }
        message.timestamp = data.optLong("ts", System.currentTimeMillis());
        message.isSelf = false;
        message.status = Message.STATUS_SENT;

        if (CoTalkApp.getInstance().getPrefs().isMessageNotify()) {
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager manager = (VibratorManager)
                        getSystemService(VIBRATOR_MANAGER_SERVICE);
                vibrator = manager == null ? null : manager.getDefaultVibrator();
            } else {
                vibrator = getSystemService(Vibrator.class);
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createOneShot(
                        40, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        }

        boolean scroll = atBottom;
        database.execute(() -> {
            // SessionManager 已经负责把该消息写入本地库；这里再次 insertOrIgnore
            // 只作兜底，不能因为唯一键冲突（返回 -1）就跳过 UI 插入。
            messageDao.insertOrIgnore(message);
            sessionDao.markRead(sessionId);
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                adapter.addMessage(message);
                toggleEmpty();
                if (scroll) {
                    scrollToBottom();
                }
            });
        });
    }

    private void handleHistory(JSONObject frame) {
        JSONObject data = frame.optJSONObject("data");
        if (data == null) {
            return;
        }
        JSONArray array = data.optJSONArray("messages");
        boolean latest = frame.optString("reqId", "").contains("latest");
        boolean hasMore = data.optBoolean("hasMore", false);
        int keepPosition = adapter.getItemCount();

        long clearSeq = CoTalkApp.getInstance().getPrefs()
                .getHistoryClearSeq(sessionId);
        database.execute(() -> {
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject object = array.optJSONObject(i);
                    if (object == null) {
                        continue;
                    }
                    String msgId = object.optString("msgId", "");
                    long seq = object.optLong("seq", 0);
                    if (msgId.isEmpty()
                            || (clearSeq >= 0 && seq <= clearSeq)) {
                        continue;
                    }
                    Message message = new Message();
                    message.sessionId = sessionId;
                    message.msgId = msgId;
                    message.seq = object.optLong("seq", 0);
                    message.senderId = object.optString("senderId", "");
                    message.senderName = object.optString("senderName", "");
                    message.senderAvatarVersion = object.optInt(
                            "senderAvatarVersion", 0);
                    message.content = object.optString("content", "");
                    message.msgType = object.optString("type", "text");
                    message.fileId = object.optString("fileId", "");
                    message.fileName = object.optString("fileName", "");
                    message.fileMime = object.optString("fileMime", "");
                    message.fileSize = object.optLong("fileSize", 0);
                    message.fileExpired = object.optBoolean("fileExpired", false);
                    message.senderAdmin = object.optBoolean("senderAdmin", false);
                    message.timestamp = object.optLong("ts", System.currentTimeMillis());
                    message.isSelf = object.optBoolean("self", false);
                    message.status = Message.STATUS_SENT;
                    messageDao.insertOrIgnore(message);
                }
            }
            sessionDao.markRead(sessionId);
            database.runOnMain(() -> {
                loadingHistory = false;
                historyHasMore = hasMore;
                tvHistoryHint.setVisibility(View.GONE);
                loadLocalMessages(latest, latest ? -1 : keepPosition);
            });
        });
    }

    private void requestHistory(Long beforeSeq, String reqId, boolean latest) {
        if (!sessionManager.isActive(sessionId)) {
            return;
        }
        try {
            JSONObject data = new JSONObject();
            data.put("limit", HISTORY_LIMIT);
            if (beforeSeq != null) {
                data.put("beforeSeq", beforeSeq);
            }
            JSONObject frame = Protocol.frame(Protocol.HISTORY_REQ, data);
            frame.put("reqId", reqId);
            sessionManager.sendFrame(frame, new SessionManager.SendCallback() {
                @Override
                public void onSuccess() {
                }

                @Override
                public void onError(String error) {
                    if (!latest) {
                        loadingHistory = false;
                        tvHistoryHint.setVisibility(View.GONE);
                    }
                }
            });
        } catch (JSONException e) {
            loadingHistory = false;
            tvHistoryHint.setVisibility(View.GONE);
        }
    }

    private void loadOlder() {
        if (loadingHistory || !historyHasMore || historyCleared()
                || !sessionManager.isActive(sessionId)) {
            return;
        }
        long oldestSeq = 0;
        for (Message message : adapter.getMessages()) {
            if (message.seq > 0) {
                oldestSeq = oldestSeq == 0
                        ? message.seq
                        : Math.min(oldestSeq, message.seq);
            }
        }
        if (oldestSeq <= 0) {
            historyHasMore = false;
            return;
        }
        loadingHistory = true;
        tvHistoryHint.setText(R.string.history_loading);
        tvHistoryHint.setVisibility(View.VISIBLE);
        requestHistory(oldestSeq, "history-older", false);
    }

    private void showBanner(String text) {
        tvBanner.setText(text);
        tvBanner.setVisibility(View.VISIBLE);
    }

    private void hideBanner() {
        tvBanner.setVisibility(View.GONE);
    }

    @Override
    public void onAnnouncement(Announcement announcement) {
        if (announcement == null || announcement.id <= 0
                || !sessionManager.isActive(sessionId)
                || isFinishing() || isDestroyed()) {
            return;
        }
        if (announcement.id == showingAnnouncementId) {
            return;
        }
        for (Announcement pending : announcementQueue) {
            if (pending.id == announcement.id) {
                return;
            }
        }
        announcementQueue.add(announcement);
        showNextAnnouncement();
    }

    private void showNextAnnouncement() {
        if (announcementShowing || announcementQueue.isEmpty()
                || !sessionManager.isActive(sessionId)
                || isFinishing() || isDestroyed()) {
            return;
        }
        Announcement announcement = announcementQueue.poll();
        if (announcement == null) {
            return;
        }
        announcementShowing = true;
        showingAnnouncementId = announcement.id;
        announcementDialog = AnnouncementDialog.show(
                this,
                TextUtils.isEmpty(announcement.title)
                        ? getString(R.string.announcement_default_title)
                        : announcement.title,
                announcement.content,
                () -> {
                    sessionManager.ackAnnouncement(announcement.id);
                    announcementDialog = null;
                    announcementShowing = false;
                    showingAnnouncementId = -1;
                    showNextAnnouncement();
                });
    }

    private void dismissAnnouncementDialog() {
        if (announcementDialog != null) {
            announcementDialog.dismiss();
            announcementDialog = null;
        }
        announcementQueue.clear();
        announcementShowing = false;
        showingAnnouncementId = -1;
    }

    @Override
    public void onChatFrame(JSONObject frame) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        // 只处理当前活动会话的帧；离线会话可能打开着另一个活动连接。
        if (!sessionManager.isActive(sessionId)) {
            return;
        }
        String type = frame.optString("type", "");
        if (Protocol.MESSAGE.equals(type)) {
            JSONObject data = frame.optJSONObject("data");
            if (data != null) {
                handleIncoming(data);
            }
        } else if (Protocol.MESSAGE_ACK.equals(type)) {
            JSONObject data = frame.optJSONObject("data");
            if (data != null) {
                handleAck(data);
            }
        } else if (Protocol.HISTORY_RES.equals(type)) {
            handleHistory(frame);
        } else if (Protocol.SYNC_RES.equals(type)) {
            // 后台 7 天同步已完成：从本地库重新合并，撤回与引用占位随之更新。
            loadLocalMessages(adapter.getItemCount() == 0, -1);
        } else if (Protocol.FILE_RES.equals(type)) {
            JSONObject data = frame.optJSONObject("data");
            if (data != null) {
                handleFileResponse(data);
            }
        } else if (Protocol.MESSAGE_RECALL.equals(type)) {
            JSONObject data = frame.optJSONObject("data");
            if (data != null) {
                String msgId = data.optString("msgId", "");
                String notice = data.optString("notice", "");
                if (!msgId.isEmpty() && !notice.isEmpty()) {
                    adapter.markReplyRecalled(msgId);
                    adapter.replaceWithSystem(
                            msgId,
                            notice,
                            data.optLong("seq", 0),
                            data.optLong("ts", System.currentTimeMillis()));
                    toggleEmpty();
                }
            }
        } else if (Protocol.ROOM_UPDATE.equals(type)) {
            loadSessionTitle();
        } else if (Protocol.MEMBER_LIST.equals(type)) {
            loadSessionTitle();
        } else if (Protocol.SYSTEM.equals(type)) {
            JSONObject data = frame.optJSONObject("data");
            if (data != null) {
                Toast.makeText(this, data.optString("content", ""),
                        Toast.LENGTH_SHORT).show();
            }
        } else if (Protocol.ERROR.equals(type)) {
            JSONObject data = frame.optJSONObject("data");
            String errorMessage = data == null
                    ? "服务器错误"
                    : data.optString("message", "服务器错误");
            String reqId = frame.optString("reqId", "");
            if (reqId.startsWith("chat-")) {
                markFailed(reqId.substring("chat-".length()), false, false);
            } else {
                handleFileRequestError(frame);
            }
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onChatDisconnected(String reason) {
        if (imageTarget != null) imageTarget.stopSending();
        recording.cancel(false);
        stopVoicePlayback();
        pendingEmojiSave = null;
        pendingImageSaveMessage = null;
        for (Runnable runnable : pendingTimeouts.values()) {
            handler.removeCallbacks(runnable);
        }
        pendingTimeouts.clear();
        pendingPreviews.clear();
        if (reason != null && reason.contains("移出群聊")) {
            kicked = true;
            applyKickedState();
        } else {
            showBanner(getString(R.string.connection_banner, reason));
            btnSend.setEnabled(true);
        }
        loadingHistory = false;
        tvHistoryHint.setVisibility(View.GONE);
        adapter.markAllSendingFailed();
        if (imageBatch != null && imageBatch.waitingId() != null) {
            imageBatch.finish(imageBatch.waitingId(), false);
            prepareNextImage();
        }
        database.execute(() -> {
            int failed = messageDao.markAllSendingFailed(sessionId);
            database.runOnMain(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (failed > 0) {
                    showSendFailureToast();
                }
            });
        });
    }

    @Override
    public void onChatReconnected() {
        hideBanner();
        btnSend.setEnabled(true);
        loadingHistory = false;
        pendingFileRequests.clear();
        failedFileRequests.clear();
        pendingVoicePlayback = null;
        pendingEmojiSave = null;
        pendingImageSaveMessage = null;
        tvHistoryHint.setVisibility(View.GONE);
        loadSessionTitle();
        loadLocalMessages(true, -1);
        if (!historyCleared() && adapter.getItemCount() == 0) {
            requestHistory(null, "history-latest", true);
        }
        markRead();
    }

    private boolean historyCleared() {
        return CoTalkApp.getInstance().getPrefs()
                .getHistoryClearSeq(sessionId) >= 0;
    }
}
