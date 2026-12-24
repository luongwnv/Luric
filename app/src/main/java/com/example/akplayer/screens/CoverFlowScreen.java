package com.example.akplayer.screens;

import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.AdaptiveBackground;
import com.example.akplayer.ui.CoverFlow;
import com.example.akplayer.ui.Crossfade;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.QualityLine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Songs or albums browsed as a row of covers. */
public final class CoverFlowScreen extends Screen {
    private final String heading;
    private final List<String> names = new ArrayList<>();
    private final List<Song> covers = new ArrayList<>();
    private IntConsumer open;
    private boolean playsSongs;
    private int selected;
    private AdaptiveBackground background;
    private Bitmap melted;
    private String meltedKey;
    private final Runnable recolor = this::recolor;
    private QualityLine quality;
    private final Runnable requality = this::awaitQuality;

    private CoverFlowScreen(ScreenHost host, String heading) {
        super(host);
        this.heading = heading;
    }

    public static CoverFlowScreen albums(ScreenHost host, Map<String, ArrayList<Song>> groups) {
        CoverFlowScreen screen = new CoverFlowScreen(host, "Albums");
        List<ArrayList<Song>> tracks = new ArrayList<>(groups.values());
        for (Map.Entry<String, ArrayList<Song>> e : groups.entrySet()) {
            screen.names.add(TextUtils.isEmpty(e.getKey()) ? "Unknown album" : e.getKey());
            screen.covers.add(e.getValue().get(0));
        }
        screen.open = i -> screen.nav.openGroup(screen.names.get(i), tracks.get(i));
        return screen;
    }

    /** A song list, opened on the current song when it is in there. */
    public static CoverFlowScreen songs(ScreenHost host, List<Song> list) {
        CoverFlowScreen screen = new CoverFlowScreen(host, "Songs");
        Song current = host.pb.currentSong();
        for (Song s : list) {
            if (current != null && s.key().equals(current.key())) screen.selected = screen.covers.size();
            screen.covers.add(s);
            screen.names.add(s.title);
        }
        screen.playsSongs = true;
        screen.open = screen::playListed;
        return screen;
    }

    /** The queue, or every song on the device when the queue holds nothing else. */
    public static CoverFlowScreen queue(ScreenHost host) {
        if (host.pb.queue.size() > 1) {
            CoverFlowScreen screen = songs(host, host.pb.queue);
            screen.selected = Math.max(0, host.pb.current);
            screen.open = screen::playQueued;
            return screen;
        }
        Set<String> seen = new HashSet<>();
        List<Song> all = new ArrayList<>();
        collect(all, seen, host.pb.queue);
        collect(all, seen, host.pb.store.downloads());
        collect(all, seen, host.library.songs());
        return songs(host, all);
    }

    private static void collect(List<Song> out, Set<String> seen, List<Song> songs) {
        for (Song s : songs) if (seen.add(s.key())) out.add(s);
    }

    private void playListed(int i) {
        nav.tapSong(covers, i);
        Song now = pb.currentSong();
        if (!nav.isPlayerShown() && now != null && now.key().equals(covers.get(i).key())) nav.openPlayer();
    }

    private void playQueued(int i) {
        Song s = covers.get(i);
        int at = i < pb.queue.size() && pb.queue.get(i) == s ? i : pb.queue.indexOf(s);
        if (at < 0) {
            playListed(i);
            return;
        }
        if (at != pb.current) pb.play(at);
        nav.back();
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        background = new AdaptiveBackground(melted);
        nav.setBackdrop(background);
        playerHeader(heading, ui.icon("close", true, nav::back, "Close"));
        if (covers.isEmpty()) return;

        TextView title = label(21, Palette.WHITE);
        title.setTypeface(null, Typeface.BOLD);
        TextView artist = label(14, Palette.MUTED);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = ui.dp(10);
        root().addView(title, tp);
        ui.add(root(), artist, -1, -2);
        quality = null;
        if (playsSongs) {
            quality = new QualityLine(activity, ui);
            quality.setGravity(Gravity.CENTER);
            quality.setTextColor(Palette.PLAYER_TEXT);
            quality.setPadding(0, ui.dp(6), 0, 0);
            ui.add(root(), quality, -1, 26);
        }

        CoverFlow[] flow = new CoverFlow[1];
        flow[0] = new CoverFlow(activity, new CoverFlow.Covers() {
            @Override
            public int count() {
                return covers.size();
            }

            @Override
            public void load(int i, int size, Consumer<Bitmap> ready) {
                images.bitmap(covers.get(i), size, ready::accept);
            }
        }, selected, new CoverFlow.Listener() {
            @Override
            public void selected(int i) {
                select(i, title, artist);
            }

            @Override
            public RectF target(int i) {
                if (!playsSongs) return null;
                nav.player().prepare(covers.get(i));
                RectF r = nav.player().coverBounds(root().getWidth());
                if (r != null) r.offset(-flow[0].getLeft(), -flow[0].getTop());
                return r;
            }

            @Override
            public void lifting(float t) {
                float alpha = Math.max(0, 1 - t * 2.5f);
                title.setAlpha(alpha);
                artist.setAlpha(alpha);
                if (quality != null) quality.setAlpha(alpha);
            }

            @Override
            public void open(int i) {
                Crossfade.run(activity, () -> {
                    if (!flow[0].isAttachedToWindow()) return;
                    flow[0].lower();
                    if (playsSongs && covers.get(i).key().equals(meltedKey)) nav.player().setMelted(meltedKey, melted);
                    open.accept(i);
                });
            }
        });
        root().setClipChildren(false);
        select(selected, title, artist);
        root().addView(flow[0], new LinearLayout.LayoutParams(-1, 0, 1));
        if (pb.currentSong() != null) host.mini.show(false);
    }

    private TextView label(int size, int color) {
        TextView t = ui.text("", size, color);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(ui.dp(24), 0, ui.dp(24), 0);
        return t;
    }

    private void select(int i, TextView title, TextView artist) {
        selected = i;
        title.setText(names.get(i));
        artist.setText(covers.get(i).artist);
        host.handler.removeCallbacks(recolor);
        host.handler.postDelayed(recolor, 90);
        host.handler.removeCallbacks(requality);
        if (quality == null) return;
        quality.setLabel(pb.qualityLabel(covers.get(i)));
        host.handler.postDelayed(requality, 120);
    }

    // Reads once more after a file has been probed; a file that cannot be read is not tried again.
    private void awaitQuality() {
        if (quality == null || !quality.isAttachedToWindow()) return;
        Song s = covers.get(selected);
        if (pb.isProbingDownload(s) || pb.isProbingLocal(s)) host.handler.postDelayed(requality, 120);
        else quality.setLabel(pb.qualityLabel(s));
    }

    private void recolor() {
        AdaptiveBackground shown = background;
        Song s = covers.get(selected);
        if (s.key().equals(meltedKey)) return;
        images.bitmap(s, ui.dp(40), art -> {
            if (background != shown || covers.get(selected) != s) return;
            meltedKey = s.key();
            melted = art == null ? null : AdaptiveBackground.melt(art);
            shown.change(melted);
        });
    }
}
