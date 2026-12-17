package com.example.akplayer.playback;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

import com.example.akplayer.MainActivity;
import com.example.akplayer.R;

/**
 * Keeps playback alive off screen and answers the player's hardware buttons through a media session.
 */
public class PlaybackService extends Service implements Playback.Listener {
    private static final String CHANNEL = "playback";
    private static final int NOTIFICATION = 30;
    private static final String ACTION_TOGGLE = "com.example.akplayer.TOGGLE";
    private static final String ACTION_NEXT = "com.example.akplayer.NEXT";
    private static final String ACTION_PREVIOUS = "com.example.akplayer.PREVIOUS";
    private static final String ACTION_STOP = "com.example.akplayer.STOP";

    private Playback playback;
    private MediaSession session;
    private boolean foreground;
    private String artKey;
    private Bitmap art;
    private String published;
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (playback.isPlaying()) playback.pause();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        playback = Playback.get(this);
        session = new MediaSession(this, "Luric");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                playback.resume();
            }

            @Override
            public void onPause() {
                playback.pause();
            }

            @Override
            public void onSkipToNext() {
                playback.next();
            }

            @Override
            public void onSkipToPrevious() {
                playback.previous();
            }

            @Override
            public void onSeekTo(long pos) {
                playback.seekTo(pos);
            }

            @Override
            public void onStop() {
                playback.pause();
            }
        });
        Intent open = new Intent(this, MainActivity.class).setAction(MainActivity.SHOW_PLAYER);
        session.setSessionActivity(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        session.setActive(true);
        playback.addListener(this);
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
        onPlaybackChanged();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE.equals(action)) playback.toggle();
        else if (ACTION_NEXT.equals(action)) playback.next();
        else if (ACTION_PREVIOUS.equals(action)) playback.previous();
        else if (ACTION_STOP.equals(action)) {
            playback.pause();
            stopForegroundCompat(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        onPlaybackChanged();
        return START_NOT_STICKY;
    }

    @Override
    public void onPlaybackChanged() {
        Song s = playback.currentSong();
        if (s == null) {
            published = null;
            stopForegroundCompat(true);
            return;
        }
        boolean playing = playback.isPlaying();
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP;
        int state = playback.isLoading() ? PlaybackState.STATE_BUFFERING : playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions).setState(state, playback.position(), playing ? 1f : 0f).build());
        String key = ImageLoader.key(s, 512);
        if (key == null || !key.equals(artKey)) {
            artKey = key;
            art = null;
            ImageLoader.get(this).bitmap(s, 512, bitmap -> {
                if (key != null && key.equals(artKey)) {
                    art = bitmap;
                    publish(s, playback.isPlaying());
                }
            });
        }
        publish(s, playing);
    }

    private void publish(Song s, boolean playing) {
        String sig = s.key() + "|" + playing + "|" + playback.duration() + "|" + System.identityHashCode(art);
        if (sig.equals(published)) return;
        published = sig;
        MediaMetadata.Builder meta = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, s.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, playback.duration());
        if (art != null) meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(meta.build());
        Notification notification = notification(s, playing);
        if (playing) {
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(NOTIFICATION, notification);
            foreground = true;
        } else {
            if (foreground) stopForegroundCompat(false);
            getSystemService(NotificationManager.class).notify(NOTIFICATION, notification);
        }
    }

    private Notification notification(Song s, boolean playing) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_crimson)
                .setContentTitle(s.title)
                .setContentText(s.artist)
                .setLargeIcon(art)
                .setOngoing(playing)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(session.getController().getSessionActivity())
                .setDeleteIntent(action(ACTION_STOP, 4))
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_n_previous), "Previous", action(ACTION_PREVIOUS, 1)).build())
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, playing ? R.drawable.ic_n_pause : R.drawable.ic_n_play), playing ? "Pause" : "Play", action(ACTION_TOGGLE, 2)).build())
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_n_next), "Next", action(ACTION_NEXT, 3)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }

    private PendingIntent action(String name, int code) {
        return PendingIntent.getService(this, code, new Intent(this, PlaybackService.class).setAction(name), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void stopForegroundCompat(boolean remove) {
        if (Build.VERSION.SDK_INT >= 24)
            stopForeground(remove ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
        else stopForeground(remove);
        foreground = false;
        if (remove) getSystemService(NotificationManager.class).cancel(NOTIFICATION);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (!playback.isPlaying()) {
            stopForegroundCompat(true);
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        playback.removeListener(this);
        unregisterReceiver(noisy);
        session.setActive(false);
        session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
