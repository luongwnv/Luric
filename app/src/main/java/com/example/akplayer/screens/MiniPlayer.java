package com.example.akplayer.screens;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.MediaNotificationListener;
import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;
import com.example.akplayer.ui.Ui;

public final class MiniPlayer extends HostComponent {
    private MediaController miniController;
    private TextView miniTitle;
    private PlayerIcon miniToggle;
    private View miniBar;
    private ImageView miniArt;
    private String miniKey;
    private android.widget.ProgressBar miniProgress;

    public MiniPlayer(ScreenHost host) {
        super(host);
    }

    public void reset() {
        miniController = null;
        miniTitle = null;
        miniToggle = null;
        miniBar = null;
        miniArt = null;
        miniKey = null;
        miniProgress = null;
    }

    private void updateProgress() {
        if (miniProgress == null) return;
        long position = 0, length = 0;
        if (miniController != null) {
            PlaybackState state = miniController.getPlaybackState();
            MediaMetadata m = miniController.getMetadata();
            length = m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
            if (state != null) {
                position = state.getPosition();
                if (state.getState() == PlaybackState.STATE_PLAYING)
                    position += (long) ((android.os.SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime()) * state.getPlaybackSpeed());
            }
        } else if (pb.currentSong() != null) {
            position = pb.position();
            length = pb.duration();
        }
        miniProgress.setProgress(length <= 0 ? 0 : (int) (Math.max(0, Math.min(position, length)) * 1000 / length));
    }

    public boolean hasBar() {
        return miniBar != null;
    }

    public boolean showsLocal() {
        return miniTitle != null && miniController == null;
    }

    public void update(Song s) {
        Ui.setIfChanged(miniTitle, s.title);
        if (miniArt != null && !s.key().equals(miniKey)) {
            miniKey = s.key();
            images.load(miniArt, s, ui.dp(40));
        }
        if (miniToggle != null) miniToggle.setIcon(pb.isPlaying() ? "pause" : "play");
        updateProgress();
    }

    public void tick() {
        updateProgress();
        if (miniController != null && miniTitle != null && miniToggle != null) {
            Ui.setIfChanged(miniTitle, externalTitle());
            PlaybackState miniState = miniController.getPlaybackState();
            miniToggle.setIcon(miniState != null && miniState.getState() == PlaybackState.STATE_PLAYING ? "pause" : "play");
        }
    }

    private MediaController findExternalPlayback() {
        ComponentName listener = new ComponentName(activity, MediaNotificationListener.class);
        try {
            MediaSessionManager manager = (MediaSessionManager) activity.getSystemService(Context.MEDIA_SESSION_SERVICE);
            for (MediaController c : manager.getActiveSessions(listener)) {
                PlaybackState state = c.getPlaybackState();
                if (!activity.getPackageName().equals(c.getPackageName()) && state != null && state.getState() == PlaybackState.STATE_PLAYING)
                    return c;
            }
        } catch (SecurityException ignored) {
        }
        return null;
    }

    public void showHome() {
        MediaController external = findExternalPlayback();
        if (external != null && !pb.isPlaying()) {
            miniController = external;
            show(true);
        } else if (pb.currentSong() != null) show(false);
    }

    public void show(boolean external) {
        if (external && miniController == null) return;
        Song s = pb.currentSong();
        if (!external && s == null) return;
        miniProgress = new android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        miniProgress.setMax(1000);
        miniProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(Palette.PLAYER_TEXT));
        miniProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff3a3d40));
        miniProgress.setMinimumHeight(0);
        ui.divider(nav.root());
        LinearLayout bar = ui.row();
        bar.setBackgroundColor(0xff24272a);
        bar.setPadding(ui.dp(12), 0, ui.dp(8), 0);
        ImageView artwork = new ImageView(activity);
        artwork.setBackground(ui.shape(0xff343639, 0));
        artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (external) {
            MediaMetadata m = miniController.getMetadata();
            if (m != null) {
                android.graphics.Bitmap bitmap = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (bitmap == null) bitmap = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (bitmap != null) artwork.setImageBitmap(bitmap);
            }
        } else {
            images.load(artwork, s, ui.dp(40));
            miniArt = artwork;
            miniKey = s.key();
        }
        ui.add(bar, artwork, 40, 40);
        miniTitle = ui.text(external ? externalTitle() : s.title, 16, Palette.WHITE);
        miniTitle.setSingleLine();
        miniTitle.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        miniTitle.setMarqueeRepeatLimit(-1);
        miniTitle.setHorizontalFadingEdgeEnabled(true);
        Ui.marquee(miniTitle);
        miniTitle.setPadding(ui.dp(12), 0, ui.dp(5), 0);
        bar.addView(miniTitle, new LinearLayout.LayoutParams(0, -1, 1));
        ui.add(bar, ui.compactIcon("previous", true, () -> {
            if (external) {
                if (miniController != null) miniController.getTransportControls().skipToPrevious();
            } else pb.previous();
        }, "Previous track"), 40, 52);
        miniToggle = ui.compactIcon(external ? "pause" : (pb.isPlaying() ? "pause" : "play"), true, () -> {
            if (external) {
                if (miniController != null) {
                    PlaybackState state = miniController.getPlaybackState();
                    if (state != null && state.getState() == PlaybackState.STATE_PLAYING)
                        miniController.getTransportControls().pause();
                    else miniController.getTransportControls().play();
                }
            } else pb.toggle();
        }, "Play or pause");
        ui.add(bar, miniToggle, 40, 52);
        ui.add(bar, ui.compactIcon("next", true, () -> {
            if (external) {
                if (miniController != null) miniController.getTransportControls().skipToNext();
            } else pb.next();
        }, "Next track"), 40, 52);
        bar.setOnClickListener(v -> {
            if (external) nav.showExternal();
            else nav.openPlayer();
        });
        ui.add(nav.root(), bar, -1, 58);
        nav.root().addView(miniProgress, new LinearLayout.LayoutParams(-1, ui.dp(2)));
        miniBar = bar;
        if (!external) miniController = null;
        updateProgress();
    }

    private String externalTitle() {
        if (miniController == null) return "No track";
        MediaMetadata metadata = miniController.getMetadata();
        String title = metadata == null ? null : metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        return title == null ? "No track information" : title;
    }
}
