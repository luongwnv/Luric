package com.example.akplayer.screens;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.example.akplayer.MediaNotificationListener;
import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.ui.Palette;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ExternalScreen extends Screen {
    private MediaController externalController;
    private boolean externalQueueOpen;
    private final MediaController.Callback externalCallback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            if (nav.isExternalShown() && !nav.player().isSeeking()) renderExternal();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            if (nav.isExternalShown()) {
                nav.player().updateProgress();
                if (!nav.player().isSeeking()) renderExternal();
            }
        }

        @Override
        public void onQueueChanged(List<MediaSession.QueueItem> items) {
            if (nav.isExternalShown() && externalQueueOpen) showExternalQueue();
        }

        @Override
        public void onSessionDestroyed() {
            externalController = null;
            if (nav.isExternalShown()) show();
        }
    };

    public ExternalScreen(ScreenHost host) {
        super(host);
    }

    public MediaController controller() {
        return externalController;
    }

    public void setQueueOpen(boolean open) {
        externalQueueOpen = open;
    }

    public void release() {
        if (externalController != null) {
            nav.player().clearSeek();
            externalController.unregisterCallback(externalCallback);
            externalController = null;
        }
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setExternalShown(true);
        nav.setPlayerShown(false);
        release();
        ComponentName listener = new ComponentName(activity, MediaNotificationListener.class);
        String enabled = Settings.Secure.getString(activity.getContentResolver(), "enabled_notification_listeners");
        boolean allowed = false;
        if (enabled != null) for (String part : enabled.split(":")) {
            ComponentName c = ComponentName.unflattenFromString(part);
            if (listener.equals(c)) {
                allowed = true;
                break;
            }
        }
        if (!allowed) {
            nav.base();
            externalHeader();
            externalMessage("Allow notification access to view and control other music apps.", "OPEN SETTINGS", () -> {
                try {
                    activity.startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                } catch (Exception e) {
                    Toast.makeText(activity, "Could not open notification settings", Toast.LENGTH_LONG).show();
                }
            });
            return;
        }
        try {
            MediaSessionManager manager = (MediaSessionManager) activity.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> sessions = manager.getActiveSessions(listener);
            ArrayList<MediaController> others = new ArrayList<>();
            for (MediaController c : sessions)
                if (!activity.getPackageName().equals(c.getPackageName())) others.add(c);
            if (others.isEmpty()) {
                nav.base();
                externalHeader();
                externalMessage("No active music app found. Play a song in Spotify, Tidal, or another app.", "REFRESH", this::show);
                return;
            }
            externalController = others.get(0);
            externalController.registerCallback(externalCallback, host.handler);
            renderExternal();
        } catch (SecurityException e) {
            nav.base();
            externalHeader();
            externalMessage("Notification access has not been granted.", "OPEN SETTINGS", () -> activity.startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")));
        }
    }

    private void externalHeader() {
        LinearLayout h = ui.row();
        ui.add(h, ui.icon("back", true, nav::showLibrary, "Back"), 55, 55);
        TextView title = ui.text("OTHER APPS", 13, Palette.WHITE);
        title.setLetterSpacing(.08f);
        ui.weighted(h, title);
        ui.add(h, ui.iconAt("refresh", 0.95f, this::show, "Refresh"), 55, 55);
        ui.add(root(), h, -1, 56);
        ui.divider(root());
    }

    private void externalMessage(String message, String action, Runnable click) {
        LinearLayout box = ui.column();
        box.setGravity(Gravity.CENTER);
        box.setPadding(ui.dp(30), 0, ui.dp(30), 0);
        TextView t = ui.text(message, 15, Palette.MUTED);
        t.setGravity(Gravity.CENTER);
        ui.add(box, t, -1, 120);
        TextView b = ui.pillButton(action, click);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, ui.dp(36));
        bp.topMargin = ui.dp(18);
        box.addView(b, bp);
        root().addView(box, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void renderExternal() {
        if (!nav.isExternalShown() || externalController == null) return;
        MediaMetadata m = externalController.getMetadata();
        PlaybackState state = externalController.getPlaybackState();
        String app = externalController.getPackageName();
        try {
            app = activity.getPackageManager().getApplicationLabel(activity.getPackageManager().getApplicationInfo(app, 0)).toString();
        } catch (Exception ignored) {
        }
        ImageView cover = new ImageView(activity);
        if (m != null) {
            android.graphics.Bitmap bitmap = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (bitmap == null) bitmap = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (bitmap != null) cover.setImageBitmap(bitmap);
        }
        String title = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_TITLE), artist = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        long length = m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        boolean isPlaying = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        nav.player().layout(cover, title, artist, app.toUpperCase(Locale.ROOT), isPlaying, true, length,
                () -> {
                    if (externalController != null)
                        externalController.getTransportControls().skipToPrevious();
                },
                () -> {
                    if (externalController != null) {
                        PlaybackState st = externalController.getPlaybackState();
                        if (st != null && st.getState() == PlaybackState.STATE_PLAYING)
                            externalController.getTransportControls().pause();
                        else externalController.getTransportControls().play();
                    }
                },
                () -> {
                    if (externalController != null)
                        externalController.getTransportControls().skipToNext();
                }, host.queue::show);
        if (externalQueueOpen) showExternalQueue();
    }

    private void showExternalQueue() {
        if (externalController == null) return;
        List<MediaSession.QueueItem> entries = externalController.getQueue();
        LinearLayout list = host.drawers.open("NOW PLAYING");
        externalQueueOpen = true;
        if (entries == null || entries.isEmpty()) {
            TextView info = ui.text("The current app does not share its queue with Android. Open the source app to view it.", 14, Palette.MUTED);
            info.setPadding(ui.dp(24), ui.dp(20), ui.dp(24), ui.dp(20));
            ui.add(list, info, -1, -2);
            host.drawers.item(list, "Open source app", this::openExternalApp);
            return;
        }
        PlaybackState state = externalController.getPlaybackState();
        long currentId = state == null ? MediaSession.QueueItem.UNKNOWN_ID : state.getActiveQueueItemId();
        long actions = state == null ? 0 : state.getActions();
        boolean canSkip = (actions & PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM) != 0;
        for (MediaSession.QueueItem item : entries) {
            MediaDescription desc = item.getDescription();
            CharSequence title = desc.getTitle(), subtitle = desc.getSubtitle();
            String label = (item.getQueueId() == currentId ? "▶   " : "") + (title == null ? "Untitled" : title.toString()) + (subtitle == null ? "" : "  -  " + subtitle);
            host.drawers.item(list, label, () -> {
                if (externalController != null && canSkip)
                    externalController.getTransportControls().skipToQueueItem(item.getQueueId());
                else
                    Toast.makeText(activity, "The source app does not support selecting tracks from the queue", Toast.LENGTH_SHORT).show();
            });
        }
    }

    public void openExternalApp() {
        if (externalController == null) return;
        android.app.PendingIntent intent = externalController.getSessionActivity();
        try {
            if (intent != null) intent.send();
            else {
                Intent launch = activity.getPackageManager().getLaunchIntentForPackage(externalController.getPackageName());
                if (launch != null) activity.startActivity(launch);
                else unavailable();
            }
        } catch (Exception e) {
            unavailable();
        }
    }

    public void unavailable() {
        Toast.makeText(activity, "This action is managed by the source app", Toast.LENGTH_SHORT).show();
    }
}
