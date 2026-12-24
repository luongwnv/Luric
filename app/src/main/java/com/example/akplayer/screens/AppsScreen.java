package com.example.akplayer.screens;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.example.akplayer.app.InstalledApps;
import com.example.akplayer.app.InstalledApps.App;
import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.ui.CoverFlow;
import com.example.akplayer.ui.PagedGrid;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;
import com.example.akplayer.ui.Rows;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** The other apps, shown the way the user picked: one at a time, in pages, as a grid or as a list. */
public final class AppsScreen extends Screen {
    public static final String VIEW = "apps_view";
    public static final String[][] VIEWS = {
            {"SWIPE", "Swipe", "One large icon at a time"},
            {"PAGES", "Pages", "A grid that turns sideways"},
            {"GRID", "Grid", "A grid that scrolls down"},
            {"LIST", "List", "Names and versions"}};
    private static final int CELL_HEIGHT = 124;

    private String query = "";
    private FrameLayout body;
    private FrameLayout top;
    private EditText input;
    private List<App> shown = new ArrayList<>();
    private App last;
    private int lastPage;

    public AppsScreen(ScreenHost host) {
        super(host);
    }

    private String view() {
        return host.prefs.getString(VIEW, "SWIPE");
    }

    public void onViewChanged() {
        lastPage = 0;
        fill();
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        topBar();
        body = new FrameLayout(activity);
        root().addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        if (pb.currentSong() != null) host.mini.show(false);
        fill();
        List<App> before = InstalledApps.known();
        host.async(() -> InstalledApps.load(activity), apps -> {
            if (!same(before, apps)) fill();
        }, e -> host.toast("Could not read the installed apps"));
    }

    private static boolean same(List<App> a, List<App> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++)
            if (!a.get(i).component.equals(b.get(i).component) || !a.get(i).version.equals(b.get(i).version)) return false;
        return true;
    }

    private void topBar() {
        top = new FrameLayout(activity);
        ui.add(root(), top, -1, 56);
        if (query.isEmpty()) showHeader();
        else showSearch();
    }

    private void showHeader() {
        input = null;
        top.removeAllViews();
        top.addView(homeHeader(() -> {
            showSearch();
            input.requestFocus();
            EditText field = input;
            field.postDelayed(() -> keyboard().showSoftInput(field, 0), 100);
        }));
    }

    /** Puts the header back when the search field is open; false when there was nothing to close. */
    public boolean closeSearch() {
        if (input == null) return false;
        hideKeyboard();
        boolean filtered = !query.isEmpty();
        query = "";
        showHeader();
        if (filtered) fill();
        return true;
    }

    private void showSearch() {
        LinearLayout h = ui.row();
        h.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), 0);
        LinearLayout bar = ui.row();
        bar.setBackground(ui.shape(Palette.PANEL, 22));
        bar.setPadding(ui.dp(2), 0, ui.dp(2), 0);
        PlayerIcon back = ui.icon("back", true, this::closeSearch, "Back");
        back.setIconScale(.8f);
        bar.addView(back, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        input = new EditText(activity);
        input.setSingleLine();
        input.setTextColor(Palette.WHITE);
        input.setHintTextColor(Palette.MUTED);
        input.setTextSize(16);
        input.setHint("Search apps");
        input.setBackground(null);
        input.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setText(query);
        bar.addView(input, new LinearLayout.LayoutParams(0, ui.dp(44), 1));
        EditText field = input;
        PlayerIcon clear = ui.icon("close", false, () -> field.setText(""), "Clear");
        clear.setIconScale(.8f);
        bar.addView(clear, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        h.addView(bar, new LinearLayout.LayoutParams(0, ui.dp(44), 1));
        top.removeAllViews();
        top.addView(h);
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString();
                lastPage = 0;
                fill();
            }
        });
        // Keeps the keyboard down until the field is tapped.
        root().setFocusableInTouchMode(true);
        root().requestFocus();
    }

    private void fill() {
        String q = query.trim().toLowerCase(Locale.ROOT);
        shown = new ArrayList<>();
        for (App a : InstalledApps.known()) if (a.label.toLowerCase(Locale.ROOT).contains(q)) shown.add(a);
        body.removeAllViews();
        if (shown.isEmpty()) {
            if (!InstalledApps.known().isEmpty()) body.addView(ui.message("No apps match.", null, null));
            return;
        }
        String view = view();
        body.addView(view.equals("PAGES") ? pages() : view.equals("GRID") ? grid() : view.equals("LIST") ? list() : swipe());
    }

    private void open(App app) {
        hideKeyboard();
        InstalledApps.open(host, app);
    }

    private void details(App app) {
        hideKeyboard();
        InstalledApps.details(host, app);
    }

    private View swipe() {
        List<App> apps = shown;
        LinearLayout column = ui.column();
        TextView title = label(21, Palette.WHITE);
        title.setTypeface(null, Typeface.BOLD);
        TextView version = label(14, Palette.MUTED);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = ui.dp(20);
        column.addView(title, tp);
        ui.add(column, version, -1, -2);
        int start = 0;
        for (int i = 0; i < apps.size(); i++) if (last != null && apps.get(i).component.equals(last.component)) start = i;
        Consumer<Integer> select = i -> {
            last = apps.get(i);
            title.setText(last.label);
            version.setText(last.version);
        };
        CoverFlow[] flow = new CoverFlow[1];
        flow[0] = new CoverFlow(activity, new CoverFlow.Covers() {
            @Override
            public int count() {
                return apps.size();
            }

            @Override
            public boolean bare() {
                return true;
            }

            @Override
            public void load(int i, int size, Consumer<Bitmap> ready) {
                App app = apps.get(i);
                host.async(host.search, () -> app.large(size), ready, e -> ready.accept(app.thumb));
            }
        }, start, new CoverFlow.Listener() {
            @Override
            public void selected(int i) {
                select.accept(i);
            }

            @Override
            public RectF target(int i) {
                return null;
            }

            @Override
            public void lifting(float t) {
                float alpha = Math.max(0, 1 - t * 2.5f);
                title.setAlpha(alpha);
                version.setAlpha(alpha);
            }

            @Override
            public void open(int i) {
                hideKeyboard();
                // The icon stays raised until the other app covers the screen.
                if (InstalledApps.open(host, apps.get(i))) flow[0].postDelayed(flow[0]::lower, 700);
                else flow[0].lower();
            }
        });
        select.accept(start);
        column.addView(flow[0], new LinearLayout.LayoutParams(-1, 0, 1));
        return column;
    }

    private TextView label(int size, int color) {
        TextView t = ui.text("", size, color);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(ui.dp(24), 0, ui.dp(24), 0);
        return t;
    }

    private int columns() {
        return activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? 6 : 3;
    }

    private View pages() {
        PagedGrid grid = new PagedGrid(activity, columns(), ui.dp(CELL_HEIGHT), lastPage, page -> lastPage = page);
        for (App a : shown) {
            View cell = cell();
            bind(cell, a);
            cell.setBackground(ui.pressable());
            cell.setOnClickListener(v -> open(a));
            cell.setOnLongClickListener(v -> {
                details(a);
                return true;
            });
            grid.addView(cell);
        }
        return grid;
    }

    private View grid() {
        List<App> apps = shown;
        GridView grid = new GridView(activity);
        grid.setNumColumns(columns());
        grid.setSelector(ui.pressable());
        grid.setVerticalScrollBarEnabled(false);
        grid.setClipToPadding(false);
        grid.setPadding(0, ui.dp(10), 0, ui.dp(10));
        grid.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return apps.size();
            }

            @Override
            public Object getItem(int i) {
                return apps.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View old, ViewGroup parent) {
                View cell = old;
                if (cell == null) {
                    cell = cell();
                    cell.setLayoutParams(new AbsListView.LayoutParams(-1, ui.dp(CELL_HEIGHT)));
                }
                bind(cell, apps.get(i));
                return cell;
            }
        });
        grid.setOnItemClickListener((p, v, i, id) -> open(apps.get(i)));
        grid.setOnItemLongClickListener((p, v, i, id) -> {
            details(apps.get(i));
            return true;
        });
        hideKeyboardOnScroll(grid);
        return grid;
    }

    private View cell() {
        LinearLayout cell = ui.column();
        cell.setGravity(Gravity.CENTER);
        ui.add(cell, new ImageView(activity), 68, 68);
        TextView name = ui.text("", 13, Palette.WHITE);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(ui.dp(6), ui.dp(8), ui.dp(6), 0);
        ui.add(cell, name, -1, -2);
        return cell;
    }

    private void bind(View cell, App app) {
        ((ImageView) ((LinearLayout) cell).getChildAt(0)).setImageBitmap(app.thumb);
        ((TextView) ((LinearLayout) cell).getChildAt(1)).setText(app.label);
    }

    private View list() {
        Rows rows = new Rows(ui, images);
        for (App a : shown)
            rows.item(a.label, a.version, new BitmapDrawable(activity.getResources(), a.thumb), () -> open(a), () -> details(a));
        ListView list = rows.listView();
        hideKeyboardOnScroll(list);
        return list;
    }

    private void hideKeyboardOnScroll(AbsListView list) {
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) hideKeyboard();
            }

            @Override
            public void onScroll(AbsListView v, int first, int visible, int total) {
            }
        });
    }

    private InputMethodManager keyboard() {
        return (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    private void hideKeyboard() {
        if (input != null) keyboard().hideSoftInputFromWindow(input.getWindowToken(), 0);
    }
}
