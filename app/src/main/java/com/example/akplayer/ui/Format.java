package com.example.akplayer.ui;

import java.util.Locale;

public final class Format {
    private Format() {
    }

    public static String time(long ms) {
        long sec = ms / 1000;
        return String.format(Locale.US, "%d:%02d", sec / 60, sec % 60);
    }

    public static String totalTime(long ms) {
        long m = Math.max(1, Math.round(ms / 60000.0));
        return m >= 60 ? m / 60 + " hr " + m % 60 + " min" : m + " min";
    }
}
