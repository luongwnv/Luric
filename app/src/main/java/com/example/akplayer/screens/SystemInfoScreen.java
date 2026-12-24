package com.example.akplayer.screens;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.Build;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.ui.Palette;

import java.io.File;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class SystemInfoScreen extends Screen {
    private static final int C_AVAILABLE = 0xff8e98a6;
    private static final int C_CONTENTS = 0xffd3e6ec;
    private static final int C_SYSTEM = 0xffffffff;
    private static final int C_ACCENT = 0xffee3e6d;
    private static final int C_BAND = 0xff3a3e46;
    private static final int C_RULE = 0xff4a4e56;
    private static final int C_TEXT = 0xfff4f5f7;
    private static final int SIDE = 24;
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    public SystemInfoScreen(ScreenHost host) {
        super(host);
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setPlayerShown(false);
        nav.base();
        root().setBackgroundColor(Palette.PLAYER_BG);

        pageHeader("System information", null);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = ui.column();
        scroll.addView(content);
        root().addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        section(content, "Device information", "device");
        gap(content, 14);
        stackRow(content, "Model number", Build.MODEL);
        stackRow(content, "Firmware version", Build.ID);
        stackRow(content, "MAC address", macAddress());
        gap(content, 14);

        for (Vol v : volumes()) storage(content, v);

        ui.add(content, new View(activity), -1, ui.dp(28));

        if (pb.currentSong() != null) host.mini.show(false);
    }

    private void storage(LinearLayout page, Vol v) {
        section(page, v.label, v.primary ? "storage" : "sdcard");
        long used = Math.max(0, v.total - v.avail);
        long contents = Math.min(used, v.musicBytes);
        long system = used - contents;
        String tracks = v.music + (v.music == 1 ? " track" : " tracks");

        gap(page, 10);
        valueRow(page, 0, "Total space", humanBytes(v.total));
        segmentBar(page, contents, system, v.avail);
        valueRow(page, C_AVAILABLE, "Available", humanBytes(v.avail));
        valueRow(page, C_CONTENTS, "Contents (" + tracks + ")", humanBytes(contents));
        valueRow(page, C_SYSTEM, "System", humanBytes(system));
        gap(page, 24);
    }

    private void segmentBar(LinearLayout page, long contents, long system, long available) {
        LinearLayout bar = ui.row();
        addSegment(bar, C_CONTENTS, contents);
        addSegment(bar, C_SYSTEM, system);
        addSegment(bar, C_AVAILABLE, available);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, ui.dp(23));
        lp.setMargins(ui.dp(SIDE), ui.dp(4), ui.dp(SIDE), ui.dp(10));
        page.addView(bar, lp);
    }

    private void addSegment(LinearLayout bar, int color, long bytes) {
        if (bytes <= 0) return;
        View seg = new View(activity);
        seg.setBackgroundColor(color);
        bar.addView(seg, new LinearLayout.LayoutParams(0, -1, bytes / (float) (1 << 20)));
    }

    private void gap(LinearLayout page, int height) {
        ui.add(page, new View(activity), -1, height);
    }

    private void section(LinearLayout page, String label, String glyph) {
        View rule = new View(activity);
        rule.setBackgroundColor(C_RULE);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, ui.dp(1));
        rp.setMargins(ui.dp(18), 0, ui.dp(18), ui.dp(9));
        page.addView(rule, rp);

        LinearLayout band = ui.row();
        band.setBackgroundColor(C_BAND);
        band.setPadding(ui.dp(SIDE), 0, ui.dp(SIDE), 0);
        ui.add(band, new Glyph(activity, glyph), 17, 17);
        TextView h = ui.text(label, 14, C_ACCENT);
        h.setTypeface(MEDIUM);
        h.setPadding(ui.dp(10), 0, 0, 0);
        ui.weighted(band, h);
        ui.add(page, band, -1, 39);
    }

    private static final class Glyph extends View {
        private final String type;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glyph(Context ctx, String type) {
            super(ctx);
            this.type = type;
            p.setColor(C_ACCENT);
        }

        @Override
        protected void onDraw(Canvas c) {
            float u = Math.min(getWidth(), getHeight()) / 17f;
            c.scale(u, u);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f);
            if ("device".equals(type)) {
                c.drawRect(2, 1, 14, 16, p);
                p.setStyle(Paint.Style.FILL);
                c.drawRect(4.5f, 3.5f, 11.5f, 12.5f, p);
            } else if ("sdcard".equals(type)) {
                Path card = new Path();
                card.moveTo(6.5f, 1);
                card.lineTo(14, 1);
                card.lineTo(14, 16);
                card.lineTo(2, 16);
                card.lineTo(2, 5.5f);
                card.close();
                c.drawPath(card, p);
                c.drawLine(8, 3.5f, 8, 6.5f, p);
                c.drawLine(11, 3.5f, 11, 6.5f, p);
            } else {
                c.drawRect(1, 1, 16, 16, p);
                c.drawCircle(8.5f, 8.5f, 3.2f, p);
                p.setStyle(Paint.Style.FILL);
                for (int x : new int[]{4, 13}) for (int y : new int[]{4, 13}) c.drawCircle(x, y, .8f, p);
            }
        }
    }

    private void stackRow(LinearLayout page, String label, String value) {
        LinearLayout col = ui.column();
        col.setGravity(Gravity.CENTER_VERTICAL);
        col.setPadding(ui.dp(SIDE), 0, ui.dp(SIDE), 0);
        TextView l = ui.text(label, 17, C_TEXT);
        l.setTypeface(MEDIUM);
        ui.add(col, l, -1, -2);
        ui.add(col, ui.text(value, 14, C_TEXT), -1, -2);
        ui.add(page, col, -1, 66);
    }

    private void valueRow(LinearLayout page, int swatch, String label, String value) {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(SIDE), 0, ui.dp(SIDE), 0);
        if (swatch != 0) {
            View sw = new View(activity);
            sw.setBackgroundColor(swatch);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
            lp.rightMargin = ui.dp(12);
            r.addView(sw, lp);
        }
        ui.weighted(r, ui.text(label, 14, C_TEXT));
        ui.add(r, ui.text(value, 14, C_TEXT), -2, -2);
        ui.add(page, r, -1, 28);
    }

    private String macAddress() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!"wlan0".equalsIgnoreCase(nif.getName())) continue;
                byte[] mac = nif.getHardwareAddress();
                if (mac == null || mac.length == 0) break;
                StringBuilder sb = new StringBuilder();
                for (byte b : mac) sb.append(String.format(Locale.US, "%02x:", b));
                sb.setLength(sb.length() - 1);
                return sb.toString();
            }
        } catch (Exception ignore) {
        }
        return "Unavailable";
    }

    private String humanBytes(long b) {
        if (b >= (1L << 30)) return String.format(Locale.US, "%.1fGB", b / (float) (1L << 30));
        if (b >= (1L << 20)) return String.format(Locale.US, "%.1fMB", b / (float) (1L << 20));
        if (b >= 1024) return (b / 1024) + "KB";
        return b + "B";
    }

    private static final class Vol {
        final String label;
        final long total, avail, musicBytes;
        final int music;
        final boolean primary;

        Vol(String label, long total, long avail, int music, long musicBytes, boolean primary) {
            this.label = label;
            this.total = total;
            this.avail = avail;
            this.music = music;
            this.musicBytes = musicBytes;
            this.primary = primary;
        }
    }

    private List<Vol> volumes() {
        List<Vol> out = new ArrayList<>();
        StorageManager sm = (StorageManager) activity.getSystemService(Context.STORAGE_SERVICE);
        File[] dirs = activity.getExternalFilesDirs(null);
        if (dirs == null) return out;
        List<String[]> music = musicFiles();
        for (File dir : dirs) {
            if (dir == null) continue;
            try {
                StatFs st = new StatFs(dir.getPath());
                long total = st.getTotalBytes();
                long avail = st.getAvailableBytes();
                String root = volumeRoot(dir);
                boolean primary = false;
                try {
                    StorageVolume vol = sm.getStorageVolume(dir);
                    primary = vol != null && vol.isPrimary();
                } catch (Exception ignore) {
                }
                String label = primary ? "Internal storage" : "SD card";
                int count = 0;
                long bytes = 0;
                for (String[] m : music) {
                    if (m[0] != null && m[0].startsWith(root)) {
                        count++;
                        try {
                            bytes += Long.parseLong(m[1]);
                        } catch (Exception ignore) {
                        }
                    }
                }
                out.add(new Vol(label, total, avail, count, bytes, primary));
            } catch (Exception ignore) {
            }
        }
        return out;
    }

    private String volumeRoot(File dir) {
        String p = dir.getAbsolutePath();
        int i = p.indexOf("/Android/");
        return i > 0 ? p.substring(0, i) : p;
    }

    private List<String[]> musicFiles() {
        List<String[]> list = new ArrayList<>();
        try (Cursor c = activity.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.SIZE},
                MediaStore.Audio.Media.IS_MUSIC + " != 0", null, null)) {
            if (c != null) while (c.moveToNext()) list.add(new String[]{c.getString(0), c.getString(1)});
        } catch (Exception ignore) {
        }
        return list;
    }
}
