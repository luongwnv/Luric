package com.example.akplayer.ui;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.example.akplayer.playback.ImageLoader;
import com.example.akplayer.playback.Song;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class Rows extends BaseAdapter {
    private static final int ROW_HEADER = 0, ROW_ITEM = 1, ROW_TILES = 2;

    private static final class Row {
        int kind;
        String title, sub, art;
        android.graphics.drawable.Drawable icon;
        Song song;
        Runnable click, more;
        View view;
        java.util.function.Supplier<View> make;
        List<Tile> tiles;
        int columns;
    }

    /** A large cover with its title and subtitle, standing for a group of songs. */
    public static final class Tile {
        final String title, sub;
        final List<Song> songs;
        final Runnable click;

        public Tile(String title, String sub, List<Song> songs, Runnable click) {
            this.title = title;
            this.sub = sub;
            this.songs = songs;
            this.click = click;
        }

        boolean playing() {
            if (playingKey != null) for (Song s : songs) if (playingKey.equals(s.key())) return true;
            return false;
        }
    }

    private static final class Holder {
        ImageView art;
        View shade;
        PlayingBars bars;
        TextView title, sub;
        PlayerIcon badge;
        ImageView logo;
        View more;
    }

    private java.util.function.Function<Song, String> badges;

    /** A small quality tag shown between the labels and the "more" button. */
    public void setBadges(java.util.function.Function<Song, String> badges) {
        this.badges = badges;
    }

    private final Ui ui;
    private final ImageLoader images;
    private final ArrayList<Row> items = new ArrayList<>();

    private static final java.util.Set<Rows> live = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static String playingKey;
    private static java.util.function.BooleanSupplier playing = () -> false;

    public Rows(Ui ui, ImageLoader images) {
        this.ui = ui;
        this.images = images;
        live.add(this);
    }

    /** Marks the song now playing in every list, redrawing them only when it changes. */
    public static void nowPlaying(Song song, java.util.function.BooleanSupplier isPlaying) {
        playing = isPlaying;
        String key = song == null ? null : song.key();
        if (java.util.Objects.equals(key, playingKey)) return;
        playingKey = key;
        for (Rows r : new ArrayList<>(live)) r.notifyDataSetChanged();
    }

    public void clear() {
        items.clear();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Object getItem(int i) {
        return items.get(i);
    }

    @Override
    public long getItemId(int i) {
        return i;
    }

    @Override
    public int getViewTypeCount() {
        return 3;
    }

    @Override
    public int getItemViewType(int i) {
        Row r = items.get(i);
        return r.view != null || r.make != null ? IGNORE_ITEM_VIEW_TYPE : r.kind;
    }

    @Override
    public boolean isEnabled(int i) {
        Row r = items.get(i);
        return r.view == null && r.make == null && r.kind == ROW_ITEM;
    }

    @Override
    public View getView(int i, View convert, ViewGroup parent) {
        Row r = items.get(i);
        if (r.view == null && r.make != null) r.view = r.make.get();
        if (r.view != null) return r.view;
        if (r.kind == ROW_HEADER) {
            TextView t = convert instanceof TextView ? (TextView) convert : ui.sectionLabel();
            t.setText(r.title);
            return t;
        }
        if (r.kind == ROW_TILES) return tilesView(r, convert);
        View v = convert != null && convert.getTag() instanceof Holder ? convert : itemView();
        Holder h = (Holder) v.getTag();
        h.title.setText(r.title);
        h.sub.setText(r.sub);
        if (r.icon != null) {
            h.art.setBackground(null);
            h.art.setImageDrawable(r.icon);
        } else if (r.song != null) images.load(h.art, r.song, ui.dp(48));
        else images.loadUrl(h.art, r.art, ui.dp(48));
        boolean now = r.song != null && playingKey != null && playingKey.equals(r.song.key());
        h.shade.setVisibility(now ? View.VISIBLE : View.GONE);
        h.bars.setVisibility(now ? View.VISIBLE : View.GONE);
        h.title.setTextColor(now ? Palette.PLAYER_TEXT : Palette.WHITE);
        h.title.setTypeface(null, now ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        String badge = badges == null || r.song == null ? null : badges.apply(r.song);
        int logo = badge == null ? 0 : badge.equals("HI-RES") ? com.example.akplayer.R.drawable.q_hires
                : badge.equals("LOSSLESS") ? com.example.akplayer.R.drawable.q_lossless
                : badge.equals("ATMOS") || badge.equals("DOLBY") ? com.example.akplayer.R.drawable.q_dolby : 0;
        h.badge.setVisibility(badge != null && logo == 0 ? View.VISIBLE : View.GONE);
        h.logo.setVisibility(logo != 0 ? View.VISIBLE : View.GONE);
        if (logo != 0) {
            h.logo.setImageResource(logo);
            int side = badge.equals("ATMOS") || badge.equals("DOLBY") ? ui.dp(2) : 0;
            int pad = badge.equals("HI-RES") ? ui.dp(1) : 0;
            h.logo.setPadding(side, pad, side, pad);
            h.logo.setContentDescription(badge);
        } else if (badge != null) {
            h.badge.setIcon(badge.equals("HD") ? "q_hd" : "q_sd");
            h.badge.setContentDescription(badge);
        }
        h.more.setVisibility(r.more == null ? View.INVISIBLE : View.VISIBLE);
        h.more.setOnClickListener(r.more == null ? null : x -> r.more.run());
        return v;
    }

    public boolean setSub(Song song, String sub) {
        boolean changed = false;
        for (Row r : items)
            if (r.song == song && !java.util.Objects.equals(r.sub, sub)) {
                r.sub = sub;
                changed = true;
            }
        return changed;
    }

    public void header(String title) {
        if (title == null || title.isEmpty()) return;
        Row r = new Row();
        r.kind = ROW_HEADER;
        r.title = title.toUpperCase(Locale.ROOT);
        items.add(r);
    }

    public void item(String title, String sub, Song song, String art, Runnable click, Runnable more) {
        Row r = new Row();
        r.kind = ROW_ITEM;
        r.title = title;
        r.sub = sub;
        r.song = song;
        r.art = art;
        r.click = click;
        r.more = more;
        items.add(r);
    }

    public void item(String title, String sub, android.graphics.drawable.Drawable icon, Runnable click, Runnable more) {
        item(title, sub, null, null, click, more);
        items.get(items.size() - 1).icon = icon;
    }

    public void tiles(List<Tile> all, int columns) {
        for (int i = 0; i < all.size(); i += columns) {
            Row r = new Row();
            r.kind = ROW_TILES;
            r.tiles = all.subList(i, Math.min(all.size(), i + columns));
            r.columns = columns;
            items.add(r);
        }
    }

    private View tilesView(Row r, View convert) {
        LinearLayout line = convert instanceof LinearLayout && ((LinearLayout) convert).getChildCount() == r.columns
                ? (LinearLayout) convert : tileLine(r.columns);
        int side = (ui.context().getResources().getDisplayMetrics().widthPixels - ui.dp(24)) / r.columns - ui.dp(16);
        for (int i = 0; i < r.columns; i++) {
            LinearLayout cell = (LinearLayout) line.getChildAt(i);
            boolean used = i < r.tiles.size();
            cell.setVisibility(used ? View.VISIBLE : View.INVISIBLE);
            if (!used) continue;
            Tile tile = r.tiles.get(i);
            ImageView art = (ImageView) cell.getChildAt(0);
            art.getLayoutParams().height = side;
            images.load(art, tile.songs.get(0), side);
            TextView title = (TextView) cell.getChildAt(1);
            title.setText(tile.title);
            title.setTextColor(tile.playing() ? Palette.PLAYER_TEXT : Palette.WHITE);
            ((TextView) cell.getChildAt(2)).setText(tile.sub);
            cell.setOnClickListener(x -> tile.click.run());
        }
        return line;
    }

    private LinearLayout tileLine(int columns) {
        LinearLayout line = ui.row();
        line.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        for (int i = 0; i < columns; i++) {
            LinearLayout cell = ui.column();
            cell.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(10));
            cell.setBackground(ui.pressable());
            ImageView art = new ImageView(ui.context());
            art.setBackground(ui.shape(0xff29282a, 2));
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cell.addView(art, new LinearLayout.LayoutParams(-1, 0));
            TextView title = ui.text("", 16, Palette.WHITE);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(0, ui.dp(9), 0, 0);
            cell.addView(title, new LinearLayout.LayoutParams(-1, -2));
            TextView sub = ui.text("", 13, Palette.MUTED);
            sub.setSingleLine();
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, ui.dp(2), 0, 0);
            cell.addView(sub, new LinearLayout.LayoutParams(-1, -2));
            line.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        line.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        return line;
    }

    public void view(View v) {
        Row r = new Row();
        r.kind = ROW_ITEM;
        r.view = v;
        items.add(r);
    }

    /** A view built only when the list first scrolls it into sight. */
    public void lazy(java.util.function.Supplier<View> make) {
        Row r = new Row();
        r.kind = ROW_ITEM;
        r.make = make;
        items.add(r);
    }

    private View itemView() {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(20), ui.dp(7), ui.dp(14), ui.dp(7));
        Holder h = new Holder();
        h.art = new ImageView(ui.context());
        h.art.setBackground(ui.shape(0xff29282a, 2));
        h.art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        android.widget.FrameLayout artBox = new android.widget.FrameLayout(ui.context());
        artBox.addView(h.art, new android.widget.FrameLayout.LayoutParams(-1, -1));
        h.shade = new View(ui.context());
        h.shade.setBackgroundColor(0x99000000);
        h.shade.setVisibility(View.GONE);
        artBox.addView(h.shade, new android.widget.FrameLayout.LayoutParams(-1, -1));
        h.bars = new PlayingBars(ui.context(), Palette.WHITE, () -> playing.getAsBoolean());
        h.bars.setContentDescription("Now playing");
        h.bars.setVisibility(View.GONE);
        artBox.addView(h.bars, new android.widget.FrameLayout.LayoutParams(-1, -1));
        ui.add(r, artBox, 48, 48);
        LinearLayout labels = ui.column();
        labels.setPadding(ui.dp(14), 0, 0, 0);
        h.title = ui.text("", 17, Palette.WHITE);
        h.title.setSingleLine();
        h.title.setEllipsize(TextUtils.TruncateAt.END);
        h.sub = ui.text("", 14, Palette.MUTED);
        h.sub.setSingleLine();
        h.sub.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(labels, h.title, -1, 29);
        ui.add(labels, h.sub, -1, 24);
        r.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        h.badge = new PlayerIcon(ui.context(), "q_sd", Palette.MUTED, () -> {
        }, "");
        h.badge.setClickable(false);
        h.badge.setFocusable(false);
        h.badge.setVisibility(View.GONE);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(20));
        badgeParams.leftMargin = ui.dp(8);
        r.addView(h.badge, badgeParams);
        h.logo = new ImageView(ui.context());
        h.logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        h.logo.setVisibility(View.GONE);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(20));
        logoParams.leftMargin = ui.dp(8);
        r.addView(h.logo, logoParams);
        h.more = ui.iconAt("more", 0.85f, () -> {
        }, "More");
        h.more.setFocusable(false);
        ui.add(r, h.more, 36, 48);
        r.setTag(h);
        r.setLayoutParams(new AbsListView.LayoutParams(-1, ui.dp(76)));
        return r;
    }

    public ListView listView() {
        ListView list = new MoreAwareList(ui.context());
        list.setDivider(null);
        list.setSelector(new ColorDrawable(0x14ffffff));
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setVerticalScrollBarEnabled(false);
        list.setAdapter(this);
        list.setOnItemClickListener((parent, view, position, id) -> {
            Row r = items.get(position);
            if (r.click != null) r.click.run();
        });
        if (items.size() > 80) list.setFastScrollEnabled(true);
        return list;
    }

    // The fast scroller claims touches within 48dp of the right edge, so it is shown a shifted x for touches on "more".
    private static final class MoreAwareList extends ListView {
        private boolean onMore;

        MoreAwareList(android.content.Context context) {
            super(context);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) onMore = hitsMore(event.getX(), event.getY());
            if (!onMore) return super.onInterceptTouchEvent(event);
            MotionEvent shifted = shifted(event);
            try {
                return super.onInterceptTouchEvent(shifted);
            } finally {
                shifted.recycle();
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!onMore) return super.onTouchEvent(event);
            MotionEvent shifted = shifted(event);
            try {
                return super.onTouchEvent(shifted);
            } finally {
                shifted.recycle();
            }
        }

        private MotionEvent shifted(MotionEvent event) {
            MotionEvent copy = MotionEvent.obtain(event);
            copy.setLocation(getWidth() / 2f, event.getY());
            return copy;
        }

        private boolean hitsMore(float x, float y) {
            for (int i = 0; i < getChildCount(); i++) {
                View row = getChildAt(i);
                if (!(row.getTag() instanceof Holder) || y < row.getTop() || y >= row.getBottom()) continue;
                View more = ((Holder) row.getTag()).more;
                float cx = x - row.getLeft(), cy = y - row.getTop();
                return more.getVisibility() == View.VISIBLE && cx >= more.getLeft() && cx < more.getRight()
                        && cy >= more.getTop() && cy < more.getBottom();
            }
            return false;
        }
    }
}
