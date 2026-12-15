package com.example.akplayer.screens;

import android.text.TextUtils;
import android.view.View;
import android.widget.AbsListView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.OnlineItem;
import com.example.akplayer.online.Section;
import com.example.akplayer.online.YouTube;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.Rows;

public final class MoodsScreen extends Screen {
    public MoodsScreen(ScreenHost host) {
        super(host);
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        LinearLayout h = ui.row();
        ui.add(h, ui.icon("back", true, nav::back, "Back"), 55, 55);
        TextView label = ui.text("Moods & genres", 18, Palette.WHITE);
        ui.weighted(h, label);
        ui.add(h, new View(activity), 55, 55);
        ui.add(root(), h, -1, 56);
        ui.divider(root());
        Rows rows = new Rows(ui, images);
        ListView list = rows.listView();
        root().addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (pb.currentSong() != null) host.mini.show(false);
        host.cachedSections("moods", YouTube::moods, result -> {
            rows.clear();
            for (Section s : result) {
                rows.header(s.title);
                for (int i = 0; i < s.items.size(); i += 2) {
                    LinearLayout pair = ui.row();
                    pair.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4));
                    for (int j = i; j < Math.min(i + 2, s.items.size()); j++) {
                        OnlineItem item = s.items.get(j);
                        TextView b = ui.button(item.title, 14, () -> nav.openBrowse(item.browseId, item.params, item.title));
                        b.setBackground(ui.shape(0xff24272a, 4));
                        b.setSingleLine();
                        b.setEllipsize(TextUtils.TruncateAt.END);
                        b.setPadding(ui.dp(10), 0, ui.dp(10), 0);
                        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.dp(48), 1);
                        p.leftMargin = j == i ? 0 : ui.dp(8);
                        pair.addView(b, p);
                    }
                    if (i + 1 >= s.items.size()) {
                        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.dp(48), 1);
                        p.leftMargin = ui.dp(8);
                        pair.addView(new View(activity), p);
                    }
                    pair.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
                    rows.view(pair);
                }
            }
            rows.notifyDataSetChanged();
        }, () -> {
            rows.view(host.skeletons.skeletonMoods());
            rows.notifyDataSetChanged();
        }, e -> {
            rows.clear();
            rows.view(ui.message("Could not load moods.", "RETRY", this::show));
            rows.notifyDataSetChanged();
        });
    }
}
