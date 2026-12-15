package com.example.akplayer.ui;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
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
import java.util.Locale;

public final class Rows extends BaseAdapter {
    private static final int ROW_HEADER = 0, ROW_ITEM = 1;

    private static final class Row {
        int kind;
        String title, sub, art;
        Song song;
        Runnable click, more;
        View view;
        java.util.function.Supplier<View> make;
    }

    private static final class Holder {
        ImageView art;
        TextView title, sub;
        View more;
    }

    private final Ui ui;
    private final ImageLoader images;
    private final ArrayList<Row> items = new ArrayList<>();

    public Rows(Ui ui, ImageLoader images) {
        this.ui = ui;
        this.images = images;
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
        return 2;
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
        View v = convert != null && convert.getTag() instanceof Holder ? convert : itemView();
        Holder h = (Holder) v.getTag();
        h.title.setText(r.title);
        h.sub.setText(r.sub);
        if (r.song != null) images.load(h.art, r.song, ui.dp(48));
        else images.loadUrl(h.art, r.art, ui.dp(48));
        h.more.setVisibility(r.more == null ? View.INVISIBLE : View.VISIBLE);
        h.more.setOnClickListener(r.more == null ? null : x -> r.more.run());
        return v;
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
        ui.add(r, h.art, 48, 48);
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
        h.more = ui.iconAt("more", 0.85f, () -> {
        }, "More");
        h.more.setFocusable(false);
        ui.add(r, h.more, 36, 48);
        r.setTag(h);
        r.setLayoutParams(new AbsListView.LayoutParams(-1, ui.dp(76)));
        return r;
    }

    public ListView listView() {
        ListView list = new ListView(ui.context());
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
}
