package com.example.akplayer.ui;

import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.AbsListView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.online.OnlineItem;
import com.example.akplayer.online.Section;
import com.example.akplayer.playback.ImageLoader;
import com.example.akplayer.playback.Song;

import java.util.Locale;
import java.util.function.Consumer;

public final class Shelves {
    private final Ui ui;
    private final ImageLoader images;
    private final Consumer<Song> options;
    // Keeps each section's horizontal scroll across screen rebuilds, keyed by the section's identity.
    private final java.util.Map<Integer, Integer> hScroll = new java.util.LinkedHashMap<Integer, Integer>() {
        protected boolean removeEldestEntry(java.util.Map.Entry<Integer, Integer> e) {
            return size() > 64;
        }
    };

    public Shelves(Ui ui, ImageLoader images, Consumer<Song> options) {
        this.ui = ui;
        this.images = images;
        this.options = options;
    }

    /** Forgets every section's horizontal scroll, so the next build starts each one at its start. */
    public void resetScroll() {
        hScroll.clear();
    }

    public View rowGrid(Section section, Runnable[] clicks) {
        HorizontalScrollView scroll = new SwipeScroll(ui.context());
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = ui.row();
        strip.setGravity(Gravity.TOP);
        strip.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(8));
        int colWidth = Math.min(ui.context().getResources().getDisplayMetrics().widthPixels - ui.dp(64), ui.dp(460));
        LinearLayout[] col = {null};
        scroll.addView(strip);
        grow(scroll, strip, section.items.size(), 8, System.identityHashCode(section), i -> {
            if (i % 4 == 0) {
                col[0] = ui.column();
                strip.addView(col[0], new LinearLayout.LayoutParams(colWidth, -2));
            }
            col[0].addView(gridRow(section.items.get(i), clicks[i]), new LinearLayout.LayoutParams(-1, ui.dp(60)));
        });
        swipe(scroll, colWidth);
        scroll.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        return scroll;
    }

    private View gridRow(OnlineItem item, Runnable click) {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(6), 0, ui.dp(8), 0);
        ImageView art = new ImageView(ui.context());
        art.setBackground(ui.shape(0xff29282a, 2));
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        images.loadUrl(art, item.thumbnail, ui.dp(48));
        ui.add(r, art, 48, 48);
        LinearLayout texts = ui.column();
        texts.setPadding(ui.dp(12), 0, 0, 0);
        TextView t = ui.text(item.title, 15, Palette.WHITE);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView sub = ui.text(item.artist != null && !item.artist.isEmpty() ? item.artist : item.subtitle, 12, Palette.MUTED);
        sub.setSingleLine();
        sub.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(sub);
        r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        r.setOnClickListener(v -> click.run());
        if (item.isPlayable()) r.setOnLongClickListener(v -> {
            options.accept(Song.from(item));
            return true;
        });
        return r;
    }

    public View carousel(Section section, Runnable[] clicks) {
        HorizontalScrollView scroll = new SwipeScroll(ui.context());
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout strip = ui.row();
        strip.setGravity(Gravity.TOP);
        strip.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(8));
        scroll.addView(strip);
        grow(scroll, strip, section.items.size(), 6, System.identityHashCode(section), i -> ui.add(strip, tile(section.items.get(i), clicks[i]), 136, -2));
        swipe(scroll, 0);
        scroll.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        return scroll;
    }

    private View tile(OnlineItem item, Runnable click) {
        LinearLayout tile = ui.column();
        tile.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        ImageView art = new ImageView(ui.context());
        boolean round = OnlineItem.ARTIST.equals(item.type);
        art.setBackground(round ? ui.oval(0xff29282a) : ui.shape(0xff29282a, 6));
        art.setClipToOutline(true);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        images.loadUrl(art, item.thumbnail, ui.dp(128));
        ui.add(tile, art, 128, 128);
        TextView t = ui.text(item.title, 14, Palette.WHITE);
        if (round) t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, ui.dp(6), 0, 0);
        ui.add(tile, t, 128, -2);
        TextView s = ui.text(item.subtitle, 12, Palette.MUTED);
        s.setSingleLine();
        s.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(tile, s, 128, -2);
        tile.setOnClickListener(v -> click.run());
        if (item.isPlayable()) tile.setOnLongClickListener(v -> {
            options.accept(Song.from(item));
            return true;
        });
        return tile;
    }

    // Builds the first batch now and the rest as the strip is swiped toward its end.
    private void grow(HorizontalScrollView scroll, LinearLayout strip, int total, int batch, int key, java.util.function.IntConsumer add) {
        int[] built = {0};
        Runnable more = () -> {
            int end = Math.min(total, built[0] + batch);
            for (; built[0] < end; built[0]++) add.accept(built[0]);
        };
        more.run();
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            hScroll.put(key, x);
            if (built[0] < total && x + v.getWidth() * 2 >= strip.getWidth()) more.run();
        });
        Integer saved = hScroll.get(key);
        if (saved != null && saved > 0) {
            while (built[0] < total) more.run();
            strip.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    if (strip.getWidth() <= 0) return;
                    strip.removeOnLayoutChangeListener(this);
                    scroll.scrollTo(saved, 0);
                }
            });
        }
    }

    public View sectionHeader(String title, String action, Runnable click) {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(22), ui.dp(18), ui.dp(14), ui.dp(6));
        TextView t = ui.sectionLabel();
        t.setText(title.toUpperCase(Locale.ROOT));
        t.setPadding(0, 0, 0, 0);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(t);
        TextView a = ui.button(action, 12, click);
        a.setTextColor(Palette.PLAYER_TEXT);
        a.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
        r.addView(a, new LinearLayout.LayoutParams(-2, -2));
        r.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        return r;
    }

    private void swipe(HorizontalScrollView scroll, int page) {
        if (scroll instanceof SwipeScroll) ((SwipeScroll) scroll).page = page;
    }
}
