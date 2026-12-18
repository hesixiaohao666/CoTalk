package com.example.cotalkproject.ui.chat;

import android.content.Context;
import android.os.Handler;

import com.example.cotalkproject.util.VoiceRecorder;

import java.io.File;
import java.io.IOException;

/** 触摸、计时和页面生命周期事件均在主线程串行处理。 */
final class VoiceRecordingController {
    interface Listener {
        void onStarted();
        void onElapsed(long elapsedMs);
        void onCancelChanged(boolean cancel);
        void onStopped();
        void onReady(File file, long durationMs);
        void onNotice(Notice notice);
    }

    enum Notice { START_FAILED, CANCELLED, TOO_SHORT, LIMIT }

    private final Handler handler;
    private final Listener listener;
    private final VoiceRecorder recorder = new VoiceRecorder();
    private Runnable tick;
    private float downY;
    private float cancelDistance;
    private boolean cancelling;

    VoiceRecordingController(Handler handler, Listener listener) {
        this.handler = handler;
        this.listener = listener;
    }

    void start(Context context, float rawY, float density) {
        if (tick != null) {
            return;
        }
        try {
            if (!recorder.start(VoiceRecorder.createOutputFile(context))) {
                listener.onNotice(Notice.START_FAILED);
                return;
            }
        } catch (IOException e) {
            listener.onNotice(Notice.START_FAILED);
            return;
        }
        downY = rawY;
        cancelDistance = 80f * density;
        cancelling = false;
        tick = new Runnable() {
            @Override
            public void run() {
                // 上一次按压遗留的回调不能操作本次录音。
                if (tick != this) {
                    return;
                }
                long elapsed = recorder.elapsedMs();
                listener.onElapsed(elapsed);
                if (elapsed >= VoiceRecorder.MAX_DURATION_MS) {
                    if (cancelling) {
                        cancel(true);
                    } else {
                        release();
                        listener.onNotice(Notice.LIMIT);
                    }
                } else {
                    handler.postDelayed(this, 100L);
                }
            }
        };
        listener.onStarted();
        handler.post(tick);
    }

    void move(float rawY) {
        if (tick == null) {
            return;
        }
        boolean next = downY - rawY > cancelDistance;
        if (next != cancelling) {
            cancelling = next;
            listener.onCancelChanged(next);
        }
    }

    void release() {
        if (cancelling) {
            cancel(true);
            return;
        }
        if (!stopTimer()) {
            return;
        }
        long duration = recorder.stop();
        File output = recorder.getOutput();
        listener.onStopped();
        if (duration > 0 && output != null && output.isFile()) {
            listener.onReady(output, duration);
        } else {
            listener.onNotice(Notice.TOO_SHORT);
        }
    }

    void cancel(boolean showNotice) {
        if (!stopTimer()) {
            return;
        }
        recorder.cancel();
        listener.onStopped();
        if (showNotice) {
            listener.onNotice(Notice.CANCELLED);
        }
    }

    private boolean stopTimer() {
        if (tick == null) {
            return false;
        }
        handler.removeCallbacks(tick);
        tick = null;
        cancelling = false;
        return true;
    }
}
