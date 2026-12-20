package com.example.cotalkproject.ui.chat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Main-thread queue. Only a matching receipt can finish a submitted item. */
final class ImageBatch<T> {
    static final int LIMIT = 9;
    private final List<T> items = new ArrayList<>(LIMIT);
    private int completed;
    private int failures;
    private String waitingId;
    private boolean truncated;

    ImageBatch(List<T> selection) {
        Set<T> seen = new HashSet<>();
        for (T item : selection) {
            if (item == null || !seen.add(item)) {
                continue;
            }
            if (items.size() == LIMIT) {
                truncated = true;
                break;
            }
            items.add(item);
        }
    }

    int size() { return items.size(); }
    int remaining() { return size() - completed; }
    int sent() { return completed - failures; }
    int failed() { return failures; }
    boolean truncated() { return truncated; }
    String waitingId() { return waitingId; }

    T current() {
        return remaining() == 0 || waitingId != null ? null : items.get(completed);
    }

    void skip() {
        if (current() == null) throw new IllegalStateException();
        failures++;
        completed++;
    }

    void submitted(String id) {
        if (current() == null || id == null || id.isEmpty()) throw new IllegalStateException();
        waitingId = id;
    }

    boolean finish(String id, boolean success) {
        if (waitingId == null || !waitingId.equals(id)) return false;
        waitingId = null;
        if (!success) failures++;
        completed++;
        return true;
    }
}
