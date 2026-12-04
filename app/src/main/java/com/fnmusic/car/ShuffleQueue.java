package com.fnmusic.car;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;

final class ShuffleQueue {
    private final List<Integer> history = new ArrayList<>();
    private final Set<String> played = new HashSet<>();
    private final Random random = new Random();
    private int cursor;

    void reset(int index, Track track) {
        history.clear();
        played.clear();
        cursor = -1;
        if (track != null) {
            cursor = 0;
            history.add(index);
            played.add(track.id);
        }
    }

    void beginRound(Track current) {
        played.clear();
        if (current != null) played.add(current.id);
    }

    int previous() {
        return cursor > 0 ? history.get(--cursor) : -1;
    }

    int next(List<Track> queue) {
        int selected = previewNext(queue);
        return selected >= 0 && commitNext(queue, selected) ? selected : -1;
    }

    int previewNext(List<Track> queue) {
        if (cursor + 1 < history.size()) return history.get(cursor + 1);
        LinkedHashMap<String, Integer> candidates = new LinkedHashMap<>();
        for (int i = 0; i < queue.size(); i++) {
            String id = queue.get(i).id;
            if (!played.contains(id) && !candidates.containsKey(id)) candidates.put(id, i);
        }
        if (candidates.isEmpty()) return -1;
        return new ArrayList<>(candidates.values()).get(random.nextInt(candidates.size()));
    }

    boolean commitNext(List<Track> queue, int selected) {
        if (selected < 0 || selected >= queue.size()) return false;
        if (cursor + 1 < history.size()) {
            if (history.get(cursor + 1) != selected) return false;
            cursor++;
            return true;
        }
        if (!played.add(queue.get(selected).id)) return false;
        history.add(selected);
        if (history.size() > 512) history.remove(0);
        cursor = history.size() - 1;
        return true;
    }
}
