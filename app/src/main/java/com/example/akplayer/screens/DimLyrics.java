package com.example.akplayer.screens;

import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.akplayer.R;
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

final class DimLyrics extends HostComponent {
    private static final int DIM = 0x40ffffff;
    private static final int BRIGHT = 0xd8ffffff;
    private FrameLayout overlay;
    private ImageView art;
    private TextView titleView;
    private ImageView qualityIcon;
    private TextView qualityText;
    private ScrollView scroll;
    private LinearLayout lines;
    private KaraokeText[] karaoke;
    private View[] lineViews;
    private Lyrics lyrics;
    private String loadedKey;
    private java.util.List<String> translations;
    private String translationKey;
    private String translating;
    private int index = -1;
    private boolean jump;
    private android.animation.ValueAnimator slideHint;
    private android.animation.ValueAnimator shimmer;
    private long holdUntil;
    private int savedUiVis;
    private final Runnable tick = this::frame;

    DimLyrics(ScreenHost host) {
        super(host);
    }

    boolean isVisible() {
        return overlay != null;
    }

    void show() {
        Song s = pb.currentSong();
        if (s == null || overlay != null) return;
        FrameLayout frame = nav.frame();
        if (frame == null) return;
        int h = activity.getResources().getDisplayMetrics().heightPixels;
        boolean landscape = activity.getResources().getDisplayMetrics().widthPixels > h;

        overlay = new FrameLayout(activity);
        overlay.setClickable(true);
        overlay.setFocusableInTouchMode(true);
        overlay.setBackgroundColor(0xff000000);

        art = new ImageView(activity);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        overlay.addView(art, new FrameLayout.LayoutParams(-1, -1));

        View scrim = new View(activity);
        scrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xcc060606, 0xe0000000, 0xcc060606}));
        overlay.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(ui.dp(84));
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setOnTouchListener((v, e) -> {
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                holdUntil = android.os.SystemClock.uptimeMillis() + 5000;
                if (scrollAnim != null) scrollAnim.cancel();
            }
            return false;
        });
        lines = ui.column();
        lines.setPadding(ui.dp(28), h / 2, ui.dp(28), h / 2);
        scroll.addView(lines);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-1, -1);
        slp.topMargin = ui.dp(88);
        slp.bottomMargin = ui.dp(landscape ? 80 : 124) + nav.navInset();
        overlay.addView(scroll, slp);

        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-1, -2);
        hp.gravity = Gravity.TOP;
        hp.topMargin = ui.dp(30);
        overlay.addView(buildHeader(), hp);

        FrameLayout.LayoutParams sliderParams = new FrameLayout.LayoutParams(-1, ui.dp(58));
        sliderParams.gravity = Gravity.BOTTOM;
        sliderParams.leftMargin = ui.dp(40);
        sliderParams.rightMargin = ui.dp(40);
        sliderParams.bottomMargin = ui.dp(landscape ? 20 : 44) + nav.navInset();
        overlay.addView(buildSlider(), sliderParams);

        frame.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        applyBrightness(host.prefs.getFloat("dim_bright", 0.55f));
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        savedUiVis = activity.getWindow().getDecorView().getSystemUiVisibility();
        enterImmersive();
        int sw = activity.getResources().getDisplayMetrics().widthPixels;
        int sh = activity.getResources().getDisplayMetrics().heightPixels;
        overlay.setSystemGestureExclusionRects(java.util.Collections.singletonList(
                new android.graphics.Rect(0, 0, sw, sh)));
        overlay.requestFocus();
        overlay.setOnKeyListener((v, code, e) -> code == KeyEvent.KEYCODE_BACK);
        load(s);
    }

    private void enterImmersive() {
        View decor = activity.getWindow().getDecorView();
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        decor.setOnSystemUiVisibilityChangeListener(vis -> {
            if (overlay != null && (vis & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0)
                decor.postDelayed(() -> {
                    if (overlay != null) enterImmersive();
                }, 1800);
        });
    }

    void hide() {
        if (overlay == null) return;
        final View going = overlay;
        stopTick();
        if (slideHint != null) {
            slideHint.cancel();
            slideHint = null;
        }
        if (shimmer != null) {
            shimmer.cancel();
            shimmer = null;
        }
        activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        activity.getWindow().setAttributes(lp);
        View decor = activity.getWindow().getDecorView();
        decor.setOnSystemUiVisibilityChangeListener(null);
        decor.setSystemUiVisibility(savedUiVis);
        going.setSystemGestureExclusionRects(java.util.Collections.emptyList());
        overlay = null;
        art = null;
        titleView = null;
        qualityIcon = null;
        qualityText = null;
        scroll = null;
        lines = null;
        karaoke = null;
        lineViews = null;
        lyrics = null;
        loadedKey = null;
        translations = null;
        translationKey = null;
        translating = null;
        index = -1;
        going.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            android.view.ViewParent p = going.getParent();
            if (p instanceof android.view.ViewGroup) ((android.view.ViewGroup) p).removeView(going);
        }).start();
    }

    private void applyBrightness(float level) {
        WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        lp.screenBrightness = Math.max(0.02f, Math.min(1f, level));
        activity.getWindow().setAttributes(lp);
    }

    private View buildHeader() {
        LinearLayout header = ui.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(12));

        LinearLayout col = ui.column();
        titleView = ui.text("", 15, 0xe0ffffff);
        titleView.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        titleView.setSingleLine();
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(titleView, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout qrow = ui.row();
        qrow.setGravity(Gravity.CENTER_VERTICAL);
        qrow.setPadding(0, ui.dp(3), 0, 0);
        qualityIcon = new ImageView(activity);
        qualityIcon.setScaleType(ImageView.ScaleType.FIT_START);
        qualityIcon.setAdjustViewBounds(true);
        qualityIcon.setVisibility(View.GONE);
        LinearLayout.LayoutParams qip = new LinearLayout.LayoutParams(-2, ui.dp(15));
        qip.rightMargin = ui.dp(7);
        qrow.addView(qualityIcon, qip);
        qualityText = ui.text("", 11, 0x80c8bda7);
        qualityText.setSingleLine();
        qualityText.setLetterSpacing(.06f);
        qrow.addView(qualityText, new LinearLayout.LayoutParams(-2, -2));
        col.addView(qrow, new LinearLayout.LayoutParams(-1, -2));

        header.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        return header;
    }

    private void refreshQuality() {
        if (qualityText == null) return;
        String label = pb.sourceLabel();
        qualityText.setText(label == null ? "" : label);
        int icon = label == null ? 0
                : label.contains("HI-RES") ? R.drawable.q_hires
                : label.contains("LOSSLESS") ? R.drawable.q_lossless
                : label.contains("ATMOS") || label.contains("DOLBY") ? R.drawable.q_dolby : 0;
        if (icon == 0) {
            qualityIcon.setVisibility(View.GONE);
        } else {
            qualityIcon.setImageResource(icon);
            qualityIcon.setVisibility(View.VISIBLE);
        }
    }

    private View buildSlider() {
        int wPx = activity.getResources().getDisplayMetrics().widthPixels - ui.dp(80);
        int knobW = ui.dp(86);
        int knobH = ui.dp(46);
        FrameLayout track = new FrameLayout(activity);
        android.graphics.drawable.GradientDrawable trackBg = new android.graphics.drawable.GradientDrawable();
        trackBg.setColor(0xff141518);
        trackBg.setCornerRadius(ui.dp(29));
        trackBg.setStroke(ui.dp(1), 0x14ffffff);
        track.setBackground(trackBg);
        track.setElevation(ui.dp(6));
        final TextView label = ui.text("Slide to unlock", 15, Palette.MUTED);
        label.setGravity(Gravity.CENTER);
        label.setLetterSpacing(.01f);
        FrameLayout.LayoutParams lblp = new FrameLayout.LayoutParams(-1, -1);
        lblp.leftMargin = ui.dp(48);
        track.addView(label, lblp);
        shimmerText(label, 0xff6c6c70, 0xfff3f3f5);
        final FrameLayout knob = new FrameLayout(activity);
        android.graphics.drawable.GradientDrawable knobBg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xffffffff, 0xffe8e8ec});
        knobBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        knobBg.setCornerRadius(knobH / 2f);
        knob.setBackground(knobBg);
        knob.setElevation(ui.dp(5));
        final DottedArrow arrow = new DottedArrow(0xff1b1c1e);
        FrameLayout.LayoutParams arp = new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26));
        arp.gravity = Gravity.CENTER;
        knob.addView(arrow, arp);
        FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(knobW, knobH);
        kp.gravity = Gravity.CENTER_VERTICAL;
        kp.leftMargin = ui.dp(6);
        track.addView(knob, kp);
        final int travel = wPx - knobW - ui.dp(12);
        final int bounce = ui.dp(6);

        slideHint = android.animation.ValueAnimator.ofFloat(0f, 1f);
        slideHint.setDuration(1300);
        slideHint.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        slideHint.setInterpolator(new android.view.animation.LinearInterpolator());
        slideHint.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            arrow.setPhase(t);
            arrow.setTranslationX((float) Math.sin(t * Math.PI) * bounce);
        });
        slideHint.start();

        track.setOnTouchListener(new View.OnTouchListener() {
            float down;
            float start;

            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                        if (slideHint != null) slideHint.cancel();
                        arrow.setTranslationX(0);
                        down = e.getRawX();
                        start = knob.getTranslationX();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float x = Math.max(0, Math.min(travel, start + e.getRawX() - down));
                        knob.setTranslationX(x);
                        label.setAlpha(1f - x / travel);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (knob.getTranslationX() > travel * 0.7f) {
                            knob.setTranslationX(travel);
                            hide();
                            if (nav.isPlayerShown() && pb.currentSong() != null && !pb.currentSong().key().equals(nav.player().shownKey()))
                                nav.showPlayer();
                        } else {
                            knob.animate().translationX(0).setDuration(200).start();
                            label.animate().alpha(1f).setDuration(200).start();
                            if (slideHint != null && overlay != null) slideHint.start();
                        }
                        return true;
                }
                return false;
            }
        });
        return track;
    }

    private final class DottedArrow extends View {
        private final int rgb;
        private float phase;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final float[][] pts = {
                {-1.4f, 0}, {-0.7f, 0}, {0, 0}, {0.7f, 0}, {1.4f, 0},
                {0.75f, -0.7f}, {0.15f, -1.15f},
                {0.75f, 0.7f}, {0.15f, 1.15f},
        };

        DottedArrow(int color) {
            super(activity);
            this.rgb = color & 0xffffff;
        }

        void setPhase(float ph) {
            phase = ph;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float min = Math.min(getWidth(), getHeight());
            float u = min * 0.2f;
            float r = min * 0.06f;
            float wave = phase * 1.4f - 0.2f;
            for (float[] pt : pts) {
                float dnorm = (pt[0] + 1.4f) / 2.8f;
                float lit = Math.max(0f, 1f - Math.abs(dnorm - wave) / 0.33f);
                int a = (int) (90 + 165 * lit);
                p.setColor((a << 24) | rgb);
                c.drawCircle(cx + pt[0] * u, cy + pt[1] * u, r, p);
            }
        }
    }

    private void shimmerText(final TextView label, final int base, final int bright) {
        label.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                final int w = label.getWidth();
                if (w <= 0) return;
                label.removeOnLayoutChangeListener(this);
                final android.graphics.LinearGradient lg = new android.graphics.LinearGradient(
                        0, 0, w, 0,
                        new int[]{base, base, bright, base, base},
                        new float[]{0f, 0.38f, 0.5f, 0.62f, 1f},
                        android.graphics.Shader.TileMode.CLAMP);
                label.getPaint().setShader(lg);
                final android.graphics.Matrix m = new android.graphics.Matrix();
                shimmer = android.animation.ValueAnimator.ofFloat(0f, 1f);
                shimmer.setDuration(2200);
                shimmer.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                shimmer.setInterpolator(new android.view.animation.LinearInterpolator());
                shimmer.addUpdateListener(a -> {
                    float tt = (float) a.getAnimatedValue();
                    float pos = tt < 0.7f ? -w + (tt / 0.7f) * (2 * w) : 2 * w;
                    m.setTranslate(pos, 0);
                    lg.setLocalMatrix(m);
                    label.invalidate();
                });
                shimmer.start();
            }
        });
    }

    private void load(Song s) {
        loadedKey = s.key();
        if (art != null) {
            int px = Math.min(1080, Math.max(activity.getResources().getDisplayMetrics().widthPixels,
                    activity.getResources().getDisplayMetrics().heightPixels));
            images.loadFull(art, s, px);
        }
        if (titleView != null) titleView.setText(s.title == null ? "" : s.title);
        refreshQuality();
        lyrics = null;
        translations = null;
        translationKey = null;
        translating = null;
        index = -1;
        if (lines != null) {
            lines.removeAllViews();
            lines.addView(host.skeletons.loadingDots(DIM));
        }
        String source = host.settings.lyricsSource();
        String key = s.key();
        long duration = s.duration > 0 ? s.duration : pb.duration();
        boolean downloaded = pb.isDownloaded(s);
        host.net.execute(() -> {
            Lyrics found = null;
            try {
                Lyrics saved = downloaded ? OfflineExtras.lyrics(activity, s.videoId) : null;
                if (saved != null && source.equals(OfflineExtras.lyricsSource(activity, s.videoId))) found = saved;
                else found = LyricsSource.find(s.online() ? s.videoId : null, s.title, s.artist, duration, source);
            } catch (Throwable e) {
                android.util.Log.w("Crimson/DimLyrics", "lookup failed", e);
            }
            Lyrics result = found;
            host.handler.post(() -> {
                if (overlay == null || !key.equals(loadedKey)) return;
                lyrics = result;
                render();
            });
        });
    }

    private void render() {
        if (lines == null) return;
        lines.removeAllViews();
        karaoke = null;
        lineViews = null;
        index = -1;
        if (scroll != null) scroll.scrollTo(0, 0);
        if (lyrics == null || lyrics.lines.isEmpty()) {
            TextView none = ui.text("No lyrics found for this song.", 17, DIM);
            none.setGravity(Gravity.CENTER);
            ui.add(lines, none, -1, -2);
            return;
        }
        String lang = dimLang();
        java.util.List<String> tr = lang.isEmpty() || translationKey == null
                || !translationKey.equals(loadedKey + "|" + lang) ? null : translations;
        int size = lyrics.lines.size();
        karaoke = new KaraokeText[size];
        lineViews = new View[size];
        for (int i = 0; i < size; i++) {
            LyricLine line = lyrics.lines.get(i);
            LinearLayout group = ui.column();
            group.setPadding(0, ui.dp(10), 0, ui.dp(10));
            KaraokeText t = new KaraokeText(activity, DIM, BRIGHT, lyrics.synced);
            if (!lyrics.synced) t.setTextColor(0x8cffffff);
            t.setText(line.text.isEmpty() ? "♪" : line.text);
            t.setTextSize(lyrics.synced ? 24 : 20);
            t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            t.setLineSpacing(ui.dp(2), 1f);
            t.setGravity(Gravity.CENTER);
            t.setPadding(ui.dp(8), 0, ui.dp(8), 0);
            group.addView(t, new LinearLayout.LayoutParams(-1, -2));
            if (tr != null && i < tr.size() && !tr.get(i).isEmpty() && !line.text.isEmpty()) {
                TextView sub = ui.text(tr.get(i), lyrics.synced ? 15 : 13, 0x66ffffff);
                sub.setGravity(Gravity.CENTER);
                sub.setLineSpacing(ui.dp(1), 1f);
                sub.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), 0);
                group.addView(sub, new LinearLayout.LayoutParams(-1, -2));
            }
            if (lyrics.synced) group.setOnClickListener(v -> pb.seekTo(line.timeMs));
            else group.setOnClickListener(v -> hide());
            karaoke[i] = t;
            lineViews[i] = group;
            ui.add(lines, group, -1, -2);
        }
        if (!lang.isEmpty() && tr == null) startTranslate(lang);
        stopTick();
        jump = true;
        lines.post(this::frame);
    }

    private String dimLang() {
        String v = host.prefs.getString("dim_translate_lang", null);
        return v != null ? v : host.prefs.getString("lyrics_translate_lang", "");
    }

    private void startTranslate(String lang) {
        Lyrics current = lyrics;
        String key = loadedKey;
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
                android.util.Log.w("Crimson/DimLyrics", "translate failed", e);
            }
            java.util.List<String> done = result;
            host.handler.post(() -> {
                if (!token.equals(translating)) return;
                translating = null;
                if (done == null || overlay == null || !key.equals(loadedKey)) return;
                if (!lang.equals(dimLang())) return;
                translations = done;
                translationKey = token;
                render();
            });
        });
    }

    void update() {
        if (overlay == null) return;
        refreshQuality();
        stopTick();
        frame();
    }

    private void stopTick() {
        host.handler.removeCallbacks(tick);
        if (scroll != null) scroll.removeCallbacks(tick);
    }

    private void frame() {
        if (overlay == null) return;
        Song s = pb.currentSong();
        if (s == null) {
            hide();
            return;
        }
        if (!s.key().equals(loadedKey)) {
            load(s);
            return;
        }
        if (lyrics == null || !lyrics.synced || karaoke == null || lineViews == null || scroll == null) return;
        long at = pb.position() + 120;
        int i = lyrics.indexAt(at);
        int count = karaoke.length;
        if (i != index) {
            if (index >= 0 && index < count) karaoke[index].setActive(false, !jump);
            index = i;
            int y = 0;
            if (i >= 0 && i < count) {
                View line = lineViews[i];
                karaoke[i].setActive(true, !jump);
                y = Math.max(0, line.getTop() + line.getHeight() / 2 - scroll.getHeight() / 2);
            }
            if (android.os.SystemClock.uptimeMillis() >= holdUntil) {
                if (jump) scroll.scrollTo(0, y);
                else smoothScroll(y);
            }
        }
        jump = false;
        if (i >= 0 && i < count) {
            LyricLine line = lyrics.lines.get(i);
            long next = i + 1 < lyrics.lines.size() ? lyrics.lines.get(i + 1).timeMs : line.timeMs + 5000;
            long span = Math.max(400, Math.min(next - line.timeMs, line.text.length() * 85L + 700));
            karaoke[i].setProgress(Math.min(1f, (at - line.timeMs) / (float) span));
        }
        if (pb.isPlaying()) scroll.postOnAnimation(tick);
    }

    private android.animation.ValueAnimator scrollAnim;

    private void smoothScroll(int y) {
        if (scrollAnim != null) scrollAnim.cancel();
        ScrollView view = scroll;
        scrollAnim = android.animation.ValueAnimator.ofInt(view.getScrollY(), y);
        scrollAnim.setDuration(620);
        scrollAnim.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
        scrollAnim.addUpdateListener(a -> view.scrollTo(0, (int) a.getAnimatedValue()));
        scrollAnim.start();
    }
}
