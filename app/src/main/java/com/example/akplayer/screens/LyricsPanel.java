package com.example.akplayer.screens;

import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.LyricLine;
import com.example.akplayer.online.Lyrics;
import com.example.akplayer.online.LyricsSource;
import com.example.akplayer.online.LyricsTranslator;
import com.example.akplayer.playback.OfflineExtras;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.KaraokeText;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;

final class LyricsPanel extends HostComponent {
    private ImageView lyricsCover;
    private PlayerIcon lyricsIcon;
    private boolean lyricsJump;
    private final Runnable lyricsTick = this::lyricsFrame;
    private ScrollView lyricsScroll;
    private LinearLayout lyricsLines;
    private Lyrics lyrics;
    private String lyricsKey;
    private int lyricsIndex = -1;
    private boolean lyricsVisible;
    private android.animation.ValueAnimator lyricsScrollAnim;
    private KaraokeText[] karaoke;
    private View[] lineViews;
    private java.util.List<String> translations;
    private String translationKey;
    private String translating;

    LyricsPanel(ScreenHost host) {
        super(host);
    }

    boolean isVisible() {
        return lyricsVisible;
    }

    void setIcon(PlayerIcon icon) {
        lyricsIcon = icon;
    }

    void reset() {
        lyricsScroll = null;
        lyricsLines = null;
        lyricsIndex = -1;
        lyricsVisible = false;
        karaoke = null;
        lineViews = null;
    }

    void attach(ImageView cover, FrameLayout progress, int side) {
        lyricsCover = cover;
        lyricsScroll = new ScrollView(activity);
        lyricsScroll.setVerticalScrollBarEnabled(false);
        lyricsScroll.setVerticalFadingEdgeEnabled(true);
        lyricsScroll.setFadingEdgeLength(ui.dp(56));
        lyricsScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        lyricsScroll.setVisibility(View.GONE);
        lyricsLines = ui.column();
        lyricsLines.setPadding(ui.dp(4), side / 3, ui.dp(4), side * 2 / 3);
        lyricsScroll.addView(lyricsLines);
        progress.addView(lyricsScroll, new FrameLayout.LayoutParams(side, side));
        lyricsScroll.setOnClickListener(v -> toggle());
    }

    void toggle() {
        if (lyricsScroll == null) return;
        Song s = pb.currentSong();
        if (s == null) return;
        lyricsVisible = !lyricsVisible;
        host.prefs.edit().putBoolean("lyrics_open", lyricsVisible).apply();
        lyricsScroll.setVisibility(lyricsVisible ? View.VISIBLE : View.GONE);
        if (lyricsCover != null)
            lyricsCover.setVisibility(lyricsVisible ? View.INVISIBLE : View.VISIBLE);
        if (lyricsIcon != null)
            lyricsIcon.setColor(lyricsVisible ? Palette.PLAYER_TEXT : Palette.PLAYER_DIM);
        if (!lyricsVisible) {
            stopLyricsTick();
            return;
        }
        String source = host.settings.lyricsSource();
        String key = s.key() + "|" + source;
        if (key.equals(lyricsKey) && lyrics != null) {
            renderLyrics();
            return;
        }
        lyricsLines.removeAllViews();
        lyricsIndex = -1;
        lyricsLines.addView(host.skeletons.loadingDots(Palette.PLAYER_TEXT));
        lyricsKey = key;
        lyrics = null;
        long duration = s.duration > 0 ? s.duration : pb.duration();
        boolean downloaded = pb.isDownloaded(s);
        host.net.execute(() -> {
            Lyrics saved = downloaded ? OfflineExtras.lyrics(activity, s.videoId) : null;
            Lyrics found = null;
            if (saved != null && source.equals(OfflineExtras.lyricsSource(activity, s.videoId))) found = saved;
            else {
                try {
                    found = LyricsSource.find(s.online() ? s.videoId : null, s.title, s.artist, duration, source);
                } catch (Throwable e) {
                    android.util.Log.w("Crimson/Lyrics", "lookup failed", e);
                }
                if (found != null && downloaded) OfflineExtras.saveLyrics(activity, s.videoId, found, source);
                if (found == null) found = saved;
            }
            Lyrics result = found;
            host.handler.post(() -> {
                if (!key.equals(lyricsKey)) return;
                lyrics = result;
                if (lyricsLines != null && lyricsVisible) renderLyrics();
            });
        });
    }

    private void renderLyrics() {
        lyricsLines.removeAllViews();
        lyricsIndex = -1;
        karaoke = null;
        lineViews = null;
        if (lyricsScroll != null) lyricsScroll.scrollTo(0, 0);
        if (lyrics == null || lyrics.lines.isEmpty()) {
            TextView none = ui.text("No lyrics found for this song.", 18, Palette.PLAYER_DIM);
            none.setGravity(Gravity.CENTER);
            ui.add(lyricsLines, none, -1, -2);
            return;
        }
        String lang = host.prefs.getString("lyrics_translate_lang", "");
        java.util.List<String> tr = lang.isEmpty() || translationKey == null
                || !translationKey.equals(lyricsKey + "|" + lang) ? null : translations;
        int dim = (Palette.PLAYER_TEXT & 0x00ffffff) | 0x5c000000;
        int size = lyrics.lines.size();
        karaoke = new KaraokeText[size];
        lineViews = new View[size];
        for (int li = 0; li < size; li++) {
            LyricLine line = lyrics.lines.get(li);
            LinearLayout group = ui.column();
            group.setPadding(0, ui.dp(9), 0, ui.dp(9));
            KaraokeText t = new KaraokeText(activity, dim, Palette.WHITE, lyrics.synced);
            if (!lyrics.synced) t.setTextColor(Palette.PLAYER_TEXT);
            t.setText(line.text.isEmpty() ? "♪" : line.text);
            t.setTextSize(lyrics.synced ? 23 : 19);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            t.setLineSpacing(ui.dp(2), 1f);
            t.setGravity(Gravity.CENTER);
            t.setPadding(ui.dp(6), 0, ui.dp(6), 0);
            group.addView(t, new LinearLayout.LayoutParams(-1, -2));
            if (tr != null && li < tr.size() && !tr.get(li).isEmpty() && !line.text.isEmpty()) {
                TextView sub = ui.text(tr.get(li), lyrics.synced ? 16 : 14, Palette.PLAYER_DIM);
                sub.setGravity(Gravity.CENTER);
                sub.setLineSpacing(ui.dp(1), 1f);
                sub.setPadding(ui.dp(6), ui.dp(3), ui.dp(6), 0);
                group.addView(sub, new LinearLayout.LayoutParams(-1, -2));
            }
            if (lyrics.synced) group.setOnClickListener(v -> pb.seekTo(line.timeMs));
            else group.setOnClickListener(v -> toggle());
            karaoke[li] = t;
            lineViews[li] = group;
            ui.add(lyricsLines, group, -1, -2);
        }
        if (!lang.isEmpty() && tr == null) startTranslate(lang);
        stopLyricsTick();
        lyricsJump = true;
        lyricsLines.post(this::lyricsFrame);
    }

    private void startTranslate(String lang) {
        Lyrics current = lyrics;
        String key = lyricsKey;
        if (current == null || key == null) return;
        String token = key + "|" + lang;
        if (token.equals(translating)) return;
        translating = token;
        java.util.ArrayList<String> texts = new java.util.ArrayList<>(current.lines.size());
        for (LyricLine l : current.lines) texts.add(l.text);
        java.io.File cacheDir = LyricsTranslator.dir(activity.getFilesDir());
        host.net.execute(() -> {
            java.util.List<String> result = null;
            try {
                result = LyricsTranslator.translate(texts, lang, cacheDir);
            } catch (Throwable e) {
                android.util.Log.w("Crimson/Lyrics", "translate failed", e);
            }
            java.util.List<String> done = result;
            host.handler.post(() -> {
                if (!token.equals(translating)) return;
                translating = null;
                if (done == null) return;
                if (!key.equals(lyricsKey)) return;
                if (!lang.equals(host.prefs.getString("lyrics_translate_lang", ""))) return;
                translations = done;
                translationKey = token;
                if (lyricsVisible && lyricsLines != null) renderLyrics();
            });
        });
    }

    void refreshTranslation() {
        if (lyricsVisible && lyrics != null && lyricsLines != null) renderLyrics();
    }

    private void stopLyricsTick() {
        host.handler.removeCallbacks(lyricsTick);
        if (lyricsScroll != null) lyricsScroll.removeCallbacks(lyricsTick);
    }

    void update() {
        if (lyricsVisible && lyrics != null && lyrics.synced && lyricsLines != null) {
            stopLyricsTick();
            lyricsFrame();
        }
    }

    private void scrollLyricsTo(int y, boolean jump) {
        if (lyricsScrollAnim != null) lyricsScrollAnim.cancel();
        if (jump) {
            lyricsScroll.scrollTo(0, y);
            return;
        }
        ScrollView view = lyricsScroll;
        lyricsScrollAnim = android.animation.ValueAnimator.ofInt(view.getScrollY(), y);
        lyricsScrollAnim.setDuration(620);
        lyricsScrollAnim.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
        lyricsScrollAnim.addUpdateListener(a -> view.scrollTo(0, (int) a.getAnimatedValue()));
        lyricsScrollAnim.start();
    }

    private void lyricsFrame() {
        if (!lyricsVisible || lyrics == null || !lyrics.synced || lyricsLines == null || lyricsScroll == null
                || karaoke == null || lineViews == null)
            return;
        if (host.drawers.isMoving()) {
            lyricsScroll.postOnAnimation(lyricsTick);
            return;
        }
        long at = pb.position() + 120;
        int i = lyrics.indexAt(at);
        int count = karaoke.length;
        if (i != lyricsIndex) {
            if (lyricsIndex >= 0 && lyricsIndex < count)
                karaoke[lyricsIndex].setActive(false, !lyricsJump);
            lyricsIndex = i;
            int y = 0;
            if (i >= 0 && i < count) {
                View line = lineViews[i];
                karaoke[i].setActive(true, !lyricsJump);
                y = Math.max(0, line.getTop() + line.getHeight() / 2 - lyricsScroll.getHeight() / 3);
            }
            scrollLyricsTo(y, lyricsJump);
        }
        lyricsJump = false;
        if (i >= 0 && i < count) {
            LyricLine line = lyrics.lines.get(i);
            long next = i + 1 < lyrics.lines.size() ? lyrics.lines.get(i + 1).timeMs : line.timeMs + 5000;
            long span = Math.max(400, Math.min(next - line.timeMs, line.text.length() * 85L + 700));
            karaoke[i].setProgress(Math.min(1f, (at - line.timeMs) / (float) span));
        }
        if (pb.isPlaying()) lyricsScroll.postOnAnimation(lyricsTick);
    }
}
