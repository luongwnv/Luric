package com.example.akplayer;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.widget.RemoteViews;

import com.example.akplayer.playback.ImageLoader;
import com.example.akplayer.playback.Playback;
import com.example.akplayer.playback.Song;

public class PlayerWidget extends AppWidgetProvider {
    private static final String PREV = "com.example.akplayer.widget.PREV";
    private static final String TOGGLE = "com.example.akplayer.widget.TOGGLE";
    private static final String NEXT = "com.example.akplayer.widget.NEXT";

    private static String lastSig;
    private static String artKey;
    private static Bitmap art;

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        push(context, true);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String action = intent.getAction();
        if (action == null) return;
        Playback pb = Playback.get(context);
        boolean empty = pb.currentSong() == null;
        if (empty && (TOGGLE.equals(action) || NEXT.equals(action) || PREV.equals(action))) {
            open(context, false);
            return;
        }
        if (TOGGLE.equals(action)) pb.toggle();
        else if (NEXT.equals(action)) pb.next();
        else if (PREV.equals(action)) pb.previous();
    }

    public static void refresh(Context context) {
        push(context, false);
    }

    private static void push(Context context, boolean force) {
        Playback pb = Playback.get(context);
        Song s = pb.currentSong();
        boolean playing = pb.isPlaying();
        String key = ImageLoader.key(s, 256);
        String sig = (s == null ? "" : s.title + "|" + s.artist + "|" + key) + "|" + playing;
        if (!force && sig.equals(lastSig)) return;
        lastSig = sig;
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, PlayerWidget.class));
        if (ids.length == 0) return;
        if (key == null) {
            artKey = null;
            art = null;
        } else if (!key.equals(artKey)) {
            artKey = key;
            art = null;
            ImageLoader.get(context).bitmap(s, 256, b -> {
                if (key.equals(artKey)) {
                    art = b == null ? null : square(b);
                    push(context, true);
                }
            });
        }
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_player);
        v.setTextViewText(R.id.widget_title, s == null ? "Luric" : s.title);
        v.setTextViewText(R.id.widget_artist, s == null ? "Tap to start listening" : s.artist);
        if (art != null) v.setImageViewBitmap(R.id.widget_art, art);
        else v.setImageViewResource(R.id.widget_art, R.drawable.widget_placeholder);
        v.setImageViewResource(R.id.widget_play, playing ? R.drawable.wg_pause : R.drawable.wg_play);
        v.setContentDescription(R.id.widget_play, playing ? "Pause" : "Play");
        v.setOnClickPendingIntent(R.id.widget_prev, action(context, PREV, 1));
        v.setOnClickPendingIntent(R.id.widget_play, action(context, TOGGLE, 2));
        v.setOnClickPendingIntent(R.id.widget_next, action(context, NEXT, 3));
        v.setOnClickPendingIntent(R.id.widget_root, openIntent(context, s != null));
        manager.updateAppWidget(ids, v);
    }

    private static PendingIntent action(Context context, String name, int code) {
        Intent i = new Intent(context, PlayerWidget.class).setAction(name);
        return PendingIntent.getBroadcast(context, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent openIntent(Context context, boolean player) {
        Intent i = new Intent(context, MainActivity.class).setAction(player ? MainActivity.SHOW_PLAYER : Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(context, 9, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void open(Context context, boolean player) {
        try {
            openIntent(context, player).send();
        } catch (PendingIntent.CanceledException ignored) {
        }
    }

    private static Bitmap square(Bitmap b) {
        int size = Math.min(b.getWidth(), b.getHeight());
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        BitmapShader shader = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setTranslate(-(b.getWidth() - size) / 2f, -(b.getHeight() - size) / 2f);
        shader.setLocalMatrix(m);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(shader);
        new Canvas(out).drawRect(0, 0, size, size, p);
        return out;
    }
}
