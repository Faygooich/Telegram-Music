package org.telegram.ui.Music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Musigram: reads the LRC format, "[mm:ss.xx] a line of the song". */
final class LyricsText {

    static final class Line {
        /** When the line starts, milliseconds. */
        final long time;
        /** Empty for a break without words. */
        final String text;

        Line(long time, String text) {
            this.time = time;
            this.text = text;
        }
    }

    private static final Pattern STAMP = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:\\s*([+-]?\\d{1,7})\\s*]");
    private static final Pattern WORD_STAMP = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:\\.\\d{1,3})?>");

    private LyricsText() {}

    /** @return the lines in the order they are sung, or null when the text has no times */
    static List<Line> parse(String text) {
        if (text == null) {
            return null;
        }
        final Matcher offsetMatcher = OFFSET.matcher(text);
        final long offset = offsetMatcher.find() ? Long.parseLong(offsetMatcher.group(1).replace("+", "")) : 0;
        final ArrayList<Line> lines = new ArrayList<>();
        final ArrayList<Long> times = new ArrayList<>();
        boolean words = false;
        for (String row : text.split("\r\n|\r|\n")) {
            final Matcher matcher = STAMP.matcher(row);
            times.clear();
            int end = 0;
            // a repeated line has all its times at its start
            while (matcher.find(end) && row.substring(end, matcher.start()).trim().isEmpty()) {
                final String fraction = matcher.group(3);
                long time = Long.parseLong(matcher.group(1)) * 60_000 + Long.parseLong(matcher.group(2)) * 1000;
                if (fraction != null) {
                    time += Long.parseLong((fraction + "00").substring(0, 3));
                }
                times.add(Math.max(0, time - offset));
                end = matcher.end();
            }
            if (times.isEmpty()) {
                continue;
            }
            final String line = WORD_STAMP.matcher(row.substring(end)).replaceAll("").trim();
            words |= !line.isEmpty();
            for (long time : times) {
                lines.add(new Line(time, line));
            }
        }
        if (!words) {
            return null;
        }
        Collections.sort(lines, (a, b) -> Long.compare(a.time, b.time));
        return lines;
    }

    /** The line sung at this time, -1 before the first one. */
    static int lineAt(List<Line> lines, long time) {
        int low = 0, high = lines.size() - 1, found = -1;
        while (low <= high) {
            final int middle = (low + high) >>> 1;
            if (lines.get(middle).time <= time) {
                found = middle;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return found;
    }
}
