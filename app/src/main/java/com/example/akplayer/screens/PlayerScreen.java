package com.example.akplayer.screens;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.SeekPositionTracker;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Format;
import com.example.akplayer.ui.AdaptiveBackground;
import com.example.akplayer.ui.ArtView;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.playback.Playback;
import com.example.akplayer.ui.PlayerIcon;
import com.example.akplayer.ui.Ui;

public final class PlayerScreen extends Screen {
    private final LyricsPanel lyrics;
    private final SeekPositionTracker seekPosition = new SeekPositionTracker();
    private SeekBar seek;
    private TextView elapsed, duration;
    private boolean dragging;
    private PlayerIcon playIcon;
    private TextView sourceView;
    private String shownKey, shownError, meltedKey;
    private Bitmap melted;
    private AdaptiveBackground background;

    private final DimLyrics dim;

    public PlayerScreen(ScreenHost host) {
        super(host);
        lyrics = new LyricsPanel(host);
        dim = new DimLyrics(host);
    }

    public boolean dimVisible() {
        return dim.isVisible();
    }

    public void showDim() {
        dim.show();
    }

    public void hideDim() {
        dim.hide();
    }

    public String shownKey() {
        return shownKey;
    }

    public boolean lyricsVisible() {
        return lyrics.isVisible();
    }

    public void updateLyrics() {
        lyrics.update();
        dim.update();
    }

    boolean isSeeking() {
        return dragging || seekPosition.isPending();
    }

    void clearSeek() {
        seekPosition.clear();
    }

    public void resetViews() {
        playIcon = null;
        sourceView = null;
        lyrics.reset();
        if (dim.isVisible()) dim.hide();
    }

    public void reportError() {
        if (pb.error != null && !pb.error.equals(shownError)) {
            shownError = pb.error;
            host.toast(pb.error);
        } else if (pb.error == null) shownError = null;
    }

    public void refreshControls() {
        if (playIcon != null) playIcon.setIcon(pb.isPlaying() ? "pause" : "play");
        if (sourceView != null) sourceView.setText(pb.sourceLabel());
        updateProgress();
    }

    @Override
    public void show() {
        nav.setExternalShown(false);
        nav.releaseExternal();
        Song s = pb.currentSong();
        if (s == null) {
            nav.showLibrary();
            return;
        }
        nav.setCurrent(this);
        nav.setPlayerShown(true);
        ArtView cover = artView();
        images.loadFull(cover, s, coverPixels());
        layout(cover, s.title, s.artist, pb.sourceLabel(), pb.isPlaying(), false, pb.duration(), pb::previous, pb::toggle, pb::next, host.queue::show);
        shownKey = s.key();
        shownError = pb.error;
    }

    private int coverPixels() {
        return Math.min(ui.dp(340), activity.getResources().getDisplayMetrics().widthPixels);
    }

    /** Decodes the artwork ahead of time, so it is there on the first frame. */
    void prepare(Song s) {
        images.loadFull(new ImageView(activity), s, coverPixels());
    }

    void setMelted(String key, Bitmap colors) {
        meltedKey = key;
        melted = colors;
    }

    private boolean landscape() {
        return activity.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    private int portraitSide() {
        int height = (int) ((activity.getResources().getDisplayMetrics().heightPixels - nav.navInset()) / activity.getResources().getDisplayMetrics().density);
        return Math.min(activity.getResources().getDisplayMetrics().widthPixels - ui.dp(72), ui.dp(Math.max(150, Math.min(340, height - 388))));
    }

    /** Where the artwork sits below the header, or null when it is not there to land on. */
    android.graphics.RectF coverBounds(int width) {
        if (landscape() || host.prefs.getBoolean("lyrics_open", false)) return null;
        int side = portraitSide(), left = (width - side) / 2, top = ui.dp(48);
        return new android.graphics.RectF(left, top, left + side, top + side);
    }

    ArtView artView() {
        return new ArtView(activity, ui.shape(0xff303337, 0));
    }

    private void backdrop(ImageView cover, boolean external) {
        AdaptiveBackground shown = background = new AdaptiveBackground(melted);
        nav.setBackdrop(shown);
        if (external) {
            meltedKey = null;
            Bitmap art = cover.getDrawable() instanceof BitmapDrawable ? ((BitmapDrawable) cover.getDrawable()).getBitmap() : null;
            melted = art == null ? null : AdaptiveBackground.melt(art);
            shown.change(melted);
            return;
        }
        Song s = pb.currentSong();
        if (s == null || s.key().equals(meltedKey)) return;
        images.bitmap(s, ui.dp(40), art -> {
            if (background != shown) return;
            meltedKey = art == null ? null : s.key();
            melted = art == null ? null : AdaptiveBackground.melt(art);
            shown.change(melted);
        });
    }

    void layout(ImageView cover, String title, String artist, String source, boolean isPlaying, boolean external, long length, Runnable back, Runnable togglePlayback, Runnable forward, Runnable queueAction) {
        nav.base();
        backdrop(cover, external);
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        ui.add(header, ui.icon("logo-menu", true, host.menu::show, "Menu"), 48, 48);
        TextView format = ui.text(source, 14, Palette.PLAYER_TEXT);
        format.setGravity(Gravity.CENTER);
        format.setSingleLine();
        format.setLetterSpacing(.05f);
        ui.weighted(header, format);
        if (!external) sourceView = format;
        ui.add(header, ui.icon("queue", true, queueAction, "Queue"), 48, 48);
        ui.add(root(), header, -1, 48);
        boolean landscape = landscape();
        int side;
        if (landscape) {
            int availH = activity.getResources().getDisplayMetrics().heightPixels - nav.navInset() - ui.dp(72);
            int byWidth = activity.getResources().getDisplayMetrics().widthPixels / 2 - ui.dp(56);
            side = Math.max(ui.dp(150), Math.min(Math.min(byWidth, availH - ui.dp(80)), ui.dp(300)));
        } else {
            side = portraitSide();
        }
        FrameLayout progress = new FrameLayout(activity);
        progress.addView(cover, new FrameLayout.LayoutParams(side, side));
        if (!external) {
            lyrics.attach(cover, progress, side);
            cover.setOnLongClickListener(v -> {
                nav.navigate(CoverFlowScreen.queue(host));
                return true;
            });
        }
        seek = new SeekBar(activity);
        seek.setContentDescription("Playback position");
        seek.setPadding(0, 0, 0, 0);
        seek.setThumb(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        seek.setThumbOffset(0);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(Palette.PLAYER_TEXT));
        seek.setSecondaryProgressTintList(android.content.res.ColorStateList.valueOf(0xff6c6f70));
        seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff555859));
        long actions = external && externalController() != null && externalController().getPlaybackState() != null ? externalController().getPlaybackState().getActions() : 0;
        seek.setEnabled(!external || (actions & PlaybackState.ACTION_SEEK_TO) != 0);
        seek.setMax((int) Math.min(Integer.MAX_VALUE, Math.max(0, length)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar b) {
                dragging = true;
            }

            public void onStopTrackingTouch(SeekBar b) {
                seekPosition.begin(b.getProgress(), SystemClock.elapsedRealtime());
                try {
                    if (external) {
                        if (externalController() != null)
                            externalController().getTransportControls().seekTo(b.getProgress());
                        else seekPosition.clear();
                    } else if (pb.currentSong() != null) pb.seekTo(b.getProgress());
                    else seekPosition.clear();
                } catch (RuntimeException e) {
                    seekPosition.clear();
                }
                dragging = false;
            }

            public void onProgressChanged(SeekBar b, int p, boolean u) {
                if (u && elapsed != null) elapsed.setText(Format.time(p));
            }
        });
        FrameLayout.LayoutParams seekBounds = new FrameLayout.LayoutParams(-1, ui.dp(48));
        seekBounds.topMargin = side - ui.dp(20);
        progress.addView(seek, seekBounds);
        LinearLayout times = ui.row();
        elapsed = ui.text("0:00", 13, 0xffb2afa8);
        duration = ui.text(length > 0 ? Format.time(length) : "--:--", 13, 0xffb2afa8);
        duration.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        ui.weighted(times, elapsed);
        ui.weighted(times, duration);
        FrameLayout.LayoutParams timeBounds = new FrameLayout.LayoutParams(-1, ui.dp(28));
        timeBounds.topMargin = side + ui.dp(8);
        progress.addView(times, timeBounds);
        Song s = external ? null : pb.currentSong();
        LinearLayout tools = ui.row();
        tools.setPadding(ui.dp(25), 0, ui.dp(25), 0);
        ui.weighted(tools, ui.icon(external ? "expand" : "dim", false, () -> {
            if (!external) dim.show();
            else nav.external().openExternalApp();
        }, external ? "Source app" : "Dim lyrics"));
        ui.weighted(tools, ui.icon("plus", false, () -> {
            if (!external && s != null) {
                pb.enqueue(s);
            } else nav.external().unavailable();
        }, "Add to queue"));
        ui.weighted(tools, ui.icon("star", !external && s != null && host.library.isFavorite(s), () -> {
            if (!external && s != null) {
                host.library.toggleFavorite(s);
                show();
            } else nav.external().unavailable();
        }, "Favorites"));
        if (!external) {
            PlayerIcon lyricsIcon = ui.icon("lyrics", lyrics.isVisible(), lyrics::toggle, "Lyrics");
            lyrics.setIcon(lyricsIcon);
            ui.weighted(tools, lyricsIcon);
        }
        boolean repeating = !external && pb.repeatMode != Playback.REPEAT_OFF;
        PlayerIcon repeat = ui.icon(!external && pb.repeatMode == Playback.REPEAT_ONE ? "repeat_one" : "repeat", repeating, () -> {
            if (!external) {
                pb.cycleRepeat();
                show();
            } else nav.external().unavailable();
        }, "Repeat");
        ui.weighted(tools, repeat);
        PlayerIcon shuffle = ui.icon("shuffle", !external && pb.shuffle, () -> {
            if (!external) {
                pb.toggleShuffle();
                show();
            } else nav.external().unavailable();
        }, "Shuffle");
        ui.weighted(tools, shuffle);
        ui.weighted(tools, ui.icon("more", false, () -> {
            if (external) nav.external().openExternalApp();
            else if (s != null) playerOptions(s);
        }, "Options"));
        TextView name = ui.text(title == null ? "No track information" : title, 22, Palette.PLAYER_TEXT);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setGravity(Gravity.CENTER);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        name.setMarqueeRepeatLimit(-1);
        name.setHorizontalFadingEdgeEnabled(true);
        Ui.marquee(name);
        name.setPadding(ui.dp(20), 0, ui.dp(20), 0);
        TextView by = ui.text(artist == null ? "Unknown artist" : artist, 14, Palette.PLAYER_TEXT);
        by.setLetterSpacing(.05f);
        by.setGravity(Gravity.CENTER);
        by.setSingleLine();
        by.setEllipsize(TextUtils.TruncateAt.END);
        by.setPadding(ui.dp(20), 0, ui.dp(20), 0);
        if (s != null && s.online() && s.artistId != null)
            by.setOnClickListener(v -> nav.openBrowse(s.artistId, null, s.artist));
        LinearLayout controls = ui.row();
        controls.setPadding(ui.dp(48), 0, ui.dp(48), 0);
        ui.weighted(controls, ui.icon("previous", true, back, "Previous track"));
        PlayerIcon toggle = ui.icon(isPlaying ? "pause" : "play", true, togglePlayback, isPlaying ? "Pause" : "Play");
        ui.weighted(controls, toggle);
        if (!external) playIcon = toggle;
        ui.weighted(controls, ui.icon("next", true, forward, "Next track"));
        if (landscape) {
            LinearLayout content = ui.row();
            LinearLayout left = ui.column();
            left.setGravity(Gravity.CENTER);
            left.setPadding(ui.dp(16), 0, ui.dp(8), ui.dp(8));
            left.addView(progress, new LinearLayout.LayoutParams(side, side + ui.dp(36)));
            content.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
            LinearLayout right = ui.column();
            right.setGravity(Gravity.CENTER_VERTICAL);
            right.setPadding(ui.dp(8), 0, ui.dp(20), 0);
            ui.add(right, name, -1, 44);
            ui.add(right, by, -1, 28);
            ui.add(right, new View(activity), -1, 14);
            ui.add(right, tools, -1, 48);
            ui.add(right, controls, -1, 84);
            content.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
            root().addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            LinearLayout album = ui.column();
            album.setGravity(Gravity.CENTER_HORIZONTAL);
            album.setPadding(ui.dp(36), 0, ui.dp(36), 0);
            album.addView(progress, new LinearLayout.LayoutParams(side, side + ui.dp(36)));
            ui.add(root(), album, -1, -2);
            ui.add(root(), new View(activity), -1, 18);
            ui.add(root(), tools, -1, 48);
            ui.add(root(), name, -1, 44);
            ui.add(root(), by, -1, 28);
            ui.add(root(), controls, -1, 90);
            View rest = new View(activity);
            root().addView(rest, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        updateProgress();
        if (!external && s != null && host.prefs.getBoolean("lyrics_open", false))
            lyrics.toggle();
    }

    private void playerOptions(Song s) {
        LinearLayout d = host.drawers.open(s.title);
        host.drawers.item(d, "Lyrics source  -  " + host.settings.lyricsLabel(host.settings.lyricsSource()), () -> host.settings.showLyricsSource(this::show));
        host.drawers.item(d, "Translate lyrics  -  " + host.settings.translateLabel(host.settings.translateLang()), () -> host.settings.showTranslate(lyrics::refreshTranslation));
        host.drawers.item(d, "Start radio", () -> pb.startRadio(s));
        host.drawers.item(d, "Add to playlist", () -> host.playlists.addToPlaylist(java.util.Collections.singletonList(s)));
        host.songOptions.downloadItem(d, s);
        host.drawers.item(d, host.library.isFavorite(s) ? "Remove from favorites" : "Add to favorites", () -> {
            host.library.toggleFavorite(s);
            show();
        });
        if (s.online() && s.albumBrowseId != null)
            host.drawers.item(d, "Go to album", () -> nav.openBrowse(s.albumBrowseId, null, s.album));
        if (s.online() && s.artistId != null)
            host.drawers.item(d, "Go to artist", () -> nav.openBrowse(s.artistId, null, s.artist));
        host.songOptions.fileInfo(d, s);
    }

    public void updateProgress() {
        if (dragging || seek == null) return;
        long now = SystemClock.elapsedRealtime();
        if (nav.isPlayerShown() && pb.currentSong() != null) {
            long length = pb.duration();
            if (length > 0 && seek.getMax() != length) {
                seek.setMax((int) length);
                duration.setText(Format.time(length));
            }
            long pos = seekPosition.displayedPosition(pb.position(), now, 0);
            seek.setProgress((int) Math.max(0, Math.min(pos, seek.getMax())));
            seek.setSecondaryProgress((int) Math.min(pb.buffered(), seek.getMax()));
            elapsed.setText(Format.time(pos));
            if (seekPosition.isPending() && Math.abs(pb.position() - pos) < 1500)
                seekPosition.clear();
        } else if (nav.isExternalShown() && externalController() != null) {
            PlaybackState state = externalController().getPlaybackState();
            if (state != null && state.getPosition() >= 0) {
                long pos = state.getPosition();
                if (state.getState() == PlaybackState.STATE_PLAYING)
                    pos += (long) ((now - state.getLastPositionUpdateTime()) * state.getPlaybackSpeed());
                pos = seekPosition.displayedPosition(pos, now, state.getLastPositionUpdateTime());
                pos = Math.max(0, Math.min(pos, seek.getMax()));
                seek.setProgress((int) pos);
                elapsed.setText(Format.time(pos));
            }
        }
    }

    private MediaController externalController() {
        return nav.external().controller();
    }
}
