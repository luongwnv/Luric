package com.example.akplayer.screens;

import android.content.Context;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.YouTube;
import com.example.akplayer.playback.Song;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;
import com.example.akplayer.ui.Rows;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

public final class SearchScreen extends Screen {
    private final String initial;
    private final boolean local, downloads;

    public SearchScreen(ScreenHost host, String initial, boolean local) {
        this(host, initial, local, false);
    }

    public SearchScreen(ScreenHost host, String initial, boolean local, boolean downloads) {
        super(host);
        this.initial = initial;
        this.local = local || downloads;
        this.downloads = downloads;
    }

    @Override
    public void show() {
        if (!local) pb.warmOnline();
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        LinearLayout h = ui.row();
        h.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(6));
        LinearLayout bar = ui.row();
        bar.setBackground(ui.shape(Palette.PANEL, 22));
        bar.setPadding(ui.dp(2), 0, ui.dp(2), 0);
        PlayerIcon back = ui.icon("back", true, nav::back, "Back");
        back.setIconScale(0.8f);
        bar.addView(back, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        EditText input = new EditText(activity);
        input.setSingleLine();
        input.setTextColor(Palette.WHITE);
        input.setHintTextColor(Palette.MUTED);
        input.setTextSize(16);
        input.setHint(downloads ? "Search your downloads" : local ? "Search your music" : "Songs, artists, albums");
        input.setBackground(null);
        input.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setText(initial);
        input.setSelection(input.getText().length());
        bar.addView(input, new LinearLayout.LayoutParams(0, ui.dp(44), 1));
        PlayerIcon clear = ui.icon("close", false, () -> input.setText(""), "Clear");
        clear.setIconScale(0.8f);
        bar.addView(clear, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        h.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(44)));
        ui.add(root(), h, -1, 60);
        ui.divider(root());
        Rows rows = new Rows(ui, images);
        ListView list = rows.listView();
        root().addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        Runnable hideKeyboard = () -> {
            if (im != null) im.hideSoftInputFromWindow(input.getWindowToken(), 0);
        };
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView v, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) hideKeyboard.run();
            }

            public void onScroll(AbsListView v, int a, int b, int c) {
            }
        });
        Consumer<String> search = q -> {
            if (q.isEmpty()) return;
            hideKeyboard.run();
            if (local) return;
            rememberSearch(q);
            nav.openResults(q, 0);
        };
        Consumer<String> render = new Consumer<String>() {
            public void accept(String q) {
                rows.clear();
                if (local) {
                    if (!q.isEmpty())
                        rows.view(searchRow("Search all music for \"" + q + "\"", "search", () -> {
                            rememberSearch(q);
                            nav.openResults(q, 0);
                        }, null));
                    ArrayList<Song> found = new ArrayList<>();
                    String lower = q.toLowerCase(Locale.ROOT);
                    for (Song s : downloads ? pb.store.downloads() : host.library.songs())
                        if (lower.isEmpty() || (s.title + " " + s.artist + " " + s.album).toLowerCase(Locale.ROOT).contains(lower))
                            found.add(s);
                    for (int i = 0; i < found.size(); i++) {
                        final int n = i;
                        Song s = found.get(i);
                        rows.item(s.title, s.artist, s, null, () -> {
                            hideKeyboard.run();
                            nav.tapSong(found, n);
                        }, () -> host.songOptions.show(s));
                    }
                    if (found.isEmpty() && !q.isEmpty())
                        rows.view(ui.message(downloads ? "No downloads match." : "No local songs match.", null, null));
                } else if (q.isEmpty()) {
                    List<String> recent = recentSearches();
                    if (!recent.isEmpty()) rows.header("Recent searches");
                    for (String r : recent)
                        rows.view(searchRow(r, "history", () -> search.accept(r), () -> {
                            input.setText(r + " ");
                            input.setSelection(input.getText().length());
                        }));
                }
                rows.notifyDataSetChanged();
            }
        };
        final Runnable[] pending = {null};
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence t, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence t, int a, int b, int c) {
            }

            public void afterTextChanged(Editable e) {
                String q = e.toString().trim();
                clear.setVisibility(q.isEmpty() ? View.INVISIBLE : View.VISIBLE);
                if (pending[0] != null) host.handler.removeCallbacks(pending[0]);
                if (local || q.isEmpty()) {
                    render.accept(q);
                    return;
                }
                int token = nav.token();
                pending[0] = () -> host.net.execute(() -> {
                    List<String> found;
                    try {
                        found = YouTube.suggestions(q);
                    } catch (Exception ex) {
                        found = new ArrayList<>();
                    }
                    List<String> result = found;
                    host.handler.post(() -> {
                        if (token != nav.token() || !q.equals(input.getText().toString().trim()))
                            return;
                        rows.clear();
                        for (String s : result)
                            rows.view(searchRow(s, "search", () -> search.accept(s), () -> {
                                input.setText(s + " ");
                                input.setSelection(input.getText().length());
                            }));
                        rows.notifyDataSetChanged();
                    });
                });
                host.handler.postDelayed(pending[0], 180);
            }
        });
        input.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                search.accept(input.getText().toString().trim());
                return true;
            }
            return false;
        });
        clear.setVisibility(initial.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        render.accept(initial.trim());
        if (!local && !initial.trim().isEmpty()) input.setText(initial);
        input.requestFocus();
        host.handler.postDelayed(() -> {
            if (im != null) im.showSoftInput(input, 0);
        }, 200);
    }

    private List<String> recentSearches() {
        String raw = host.prefs.getString("recent_searches", "");
        ArrayList<String> out = new ArrayList<>();
        for (String q : raw.split("\n")) if (!q.trim().isEmpty()) out.add(q);
        return out;
    }

    private void rememberSearch(String q) {
        List<String> list = recentSearches();
        list.remove(q);
        list.add(0, q);
        while (list.size() > 12) list.remove(list.size() - 1);
        host.prefs.edit().putString("recent_searches", TextUtils.join("\n", list)).apply();
    }

    private View searchRow(String label, String iconName, Runnable click, Runnable fill) {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(10), 0, ui.dp(6), 0);
        r.setBackground(ui.pressable());
        PlayerIcon glyph = ui.icon(iconName, true, () -> {
        }, "");
        glyph.setIconScale(0.8f);
        glyph.setClickable(false);
        glyph.setFocusable(false);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ui.add(r, glyph, 40, 56);
        TextView t = ui.text(label, 16, Palette.WHITE);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(ui.dp(10), 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (fill != null) {
            PlayerIcon arrow = ui.icon("north_west", false, fill, "Edit search");
            arrow.setIconScale(0.75f);
            ui.add(r, arrow, 48, 56);
        }
        r.setOnClickListener(v -> click.run());
        r.setLayoutParams(new AbsListView.LayoutParams(-1, ui.dp(56)));
        return r;
    }
}
