package com.fnmusic.car;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Lyrics {
    private static final Pattern TIME = Pattern.compile("\\[(\\d{1,4}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:([+-]?\\d{1,8})\\]", Pattern.CASE_INSENSITIVE);
    private final TreeMap<Integer, String> lines = new TreeMap<>();

    Lyrics(String text) {
        Matcher offset = OFFSET.matcher(text);
        int adjustment = offset.find() ? Integer.parseInt(offset.group(1)) : 0;
        for (String line : text.split("\\r?\\n")) {
            Matcher times = TIME.matcher(line);
            List<Integer> stamps = new ArrayList<>();
            int end = 0;
            while (times.find()) {
                String fraction = times.group(3);
                int millis = fraction == null ? 0 : Integer.parseInt((fraction + "00").substring(0, 3));
                int stamp = Integer.parseInt(times.group(1)) * 60000 +
                        Integer.parseInt(times.group(2)) * 1000 + millis;
                stamps.add(stamp + adjustment);
                end = times.end();
            }
            String content = line.substring(end).trim();
            for (int stamp : stamps) lines.put(stamp, content);
        }
    }

    String at(int position) {
        Map.Entry<Integer, String> entry = lines.floorEntry(position);
        return entry == null ? "" : entry.getValue();
    }

    String lineAtTimestamp(Integer timestamp) {
        if (timestamp == null) return "";
        String content = lines.get(timestamp);
        return content == null ? "" : content;
    }

    boolean isEmpty() { return lines.isEmpty(); }

    Integer activeTimestamp(int position) {
        return lines.floorKey(position);
    }

    Integer adjacentTimestamp(Integer timestamp, int offset) {
        Integer key = timestamp;
        for (int i = 0; i < Math.abs(offset); i++) {
            if (key == null) {
                if (i != 0 || offset < 0 || lines.isEmpty()) return null;
                key = lines.firstKey();
            } else {
                key = offset < 0 ? lines.lowerKey(key) : lines.higherKey(key);
            }
        }
        return key;
    }

    String adjacent(Integer timestamp, int offset) {
        return lineAtTimestamp(adjacentTimestamp(timestamp, offset));
    }

    String adjacent(Integer timestamp, boolean next) {
        return adjacent(timestamp, next ? 1 : -1);
    }
}
