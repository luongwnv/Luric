package com.example.akplayer.ui.drawer;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.LyricsSource;
import com.example.akplayer.online.ExtensionManager;
import com.example.akplayer.playback.Playback;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;

import java.util.function.Consumer;

public final class SettingsDrawer extends HostComponent {
    public SettingsDrawer(ScreenHost host) {
        super(host);
    }

    public void show() {
        settingsPage(host.drawers.open("SETTINGS"));
    }

    private void reopen() {
        settingsPage(host.drawers.page("SETTINGS", null));
    }

    private void settingsPage(LinearLayout list) {
        settingRow(list, "Audio quality", qualityLabel(pb.quality()), () -> optionsPage("AUDIO QUALITY", new String[][]{
                {"HIGH", "Best available", "Opus up to 160 kbps, AAC on tracks the player cannot decode"},
                {"NORMAL", "Up to 128 kbps", "Saves data with little audible difference"},
                {"LOW", "Up to 64 kbps", "For slow or metered connections"}}, pb.quality(), v -> pb.setQuality(v), "Applies from the next song. Songs already cached keep their quality."));
        int cf = pb.crossfadeSeconds();
        settingRow(list, "Crossfade", cf == 0 ? "Off" : cf + " seconds", () -> {
            String[][] o = new String[Playback.CROSSFADES.length][];
            for (int i = 0; i < o.length; i++) {
                int v = Playback.CROSSFADES[i];
                o[i] = new String[]{"" + v, v == 0 ? "Off" : v + " seconds", v == 0 ? "Songs change instantly" : v <= 3 ? "A short blend between songs" : v <= 6 ? "The current song fades out as the next fades in" : "A long, slow blend"};
            }
            optionsPage("CROSSFADE", o, "" + cf, v -> pb.setCrossfadeSeconds(Integer.parseInt(v)), "Skipping a song always fades it out briefly when crossfade is on. Gapless albums from your device are never blended.");
        });
        settingRow(list, "Normalize volume", pb.normalize() ? "On" : "Off", () -> optionsPage("NORMALIZE VOLUME", new String[][]{
                {"ON", "On", "Plays every song at a similar loudness"},
                {"OFF", "Off", "Plays songs at their mastered level"}}, pb.normalize() ? "ON" : "OFF", v -> pb.setNormalize("ON".equals(v)), null));
        settingRow(list, "Skip silence", pb.skipSilence() ? "On" : "Off", () -> optionsPage("SKIP SILENCE", new String[][]{
                {"ON", "On", "Skips silent gaps inside songs"},
                {"OFF", "Off", "Plays every song exactly as recorded"}}, pb.skipSilence() ? "ON" : "OFF", v -> pb.setSkipSilence("ON".equals(v)), null));
        settingRow(list, "Screen orientation", orientationLabel(), () -> optionsPage("SCREEN ORIENTATION", new String[][]{
                {"portrait", "Portrait", "Upright - the usual view"},
                {"landscape", "Landscape", "Sideways - cover on the left"},
                {"landscape_reverse", "Landscape (flipped)", "Sideways, turned the other way"}}, orientation(), v -> {
            host.prefs.edit().putString("orientation", v).apply();
            ((com.example.akplayer.MainActivity) host.activity).applyOrientation();
        }, "This device has no rotation sensor, so choose the orientation here."));
        String ls = lyricsSource();
        settingRow(list, "Lyrics source", lyricsLabel(ls), () -> optionsPage("LYRICS SOURCE", lyricsOptions(), ls, this::setLyricsSource, "Songs on your device always use LRCLIB."));
        settingRow(list, "Translate lyrics", translateLabel(translateLang()), () -> optionsPage("TRANSLATE LYRICS", TRANSLATE_LANGS, translateLang(), this::setTranslateLang, "Shows a translation under each line. Needs a connection; results are cached per song."));
        settingRow(list, "Extensions", ExtensionManager.installed().size() + " installed", host.extensions::show);
        long usedMb = pb.cacheUsedBytes() / (1024 * 1024);
        settingRow(list, "Song cache", usedMb + " MB of 1024 MB used", () -> {
            LinearLayout page = host.drawers.page("SONG CACHE", this::reopen);
            TextView info = ui.text("Played songs are kept on the device and replay without the network. The oldest songs are removed when the cache is full.", 13, Palette.MUTED);
            info.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(8));
            ui.add(page, info, -1, -2);
            optionRow(page, "Clear song cache", "Removes " + usedMb + " MB, keeps the song that is playing", false, () -> {
                pb.clearCache();
                host.toast("Song cache cleared");
                reopen();
            });
        });
    }

    private static final String[][] LYRICS_SOURCES = {
            {LyricsSource.AUTO, "Automatic", "YouTube Music, LRCLIB and installed extensions"},
            {LyricsSource.YOUTUBE, "YouTube Music", "Lyrics matched to the exact song that is playing"},
            {LyricsSource.LRCLIB, "LRCLIB", "Community lyrics matched by title, artist and length"}};

    private String orientation() {
        return host.prefs.getString("orientation", "portrait");
    }

    private String orientationLabel() {
        String o = orientation();
        return "landscape".equals(o) ? "Landscape" : "landscape_reverse".equals(o) ? "Landscape (flipped)" : "Portrait";
    }

    public String lyricsSource() {
        return host.prefs.getString("lyrics_source", LyricsSource.AUTO);
    }

    private void setLyricsSource(String source) {
        host.prefs.edit().putString("lyrics_source", source).apply();
    }

    public static final String[][] TRANSLATE_LANGS = {
            {"", "Off", "Show the original lyrics only"},
            {"vi", "Tiếng Việt", "Vietnamese"},
            {"en", "English", "English"},
            {"zh-CN", "中文 (简体)", "Chinese, Simplified"},
            {"zh-TW", "中文 (繁體)", "Chinese, Traditional"},
            {"ja", "日本語", "Japanese"},
            {"ko", "한국어", "Korean"},
            {"fr", "Français", "French"},
            {"es", "Español", "Spanish"},
            {"de", "Deutsch", "German"},
            {"ru", "Русский", "Russian"},
            {"th", "ไทย", "Thai"}};

    public String translateLang() {
        return host.prefs.getString("lyrics_translate_lang", "");
    }

    public String translateLast() {
        return host.prefs.getString("lyrics_translate_last", "vi");
    }

    private void setTranslateLang(String lang) {
        host.prefs.edit().putString("lyrics_translate_lang", lang).apply();
        if (!lang.isEmpty()) host.prefs.edit().putString("lyrics_translate_last", lang).apply();
    }

    public void setTranslate(String lang) {
        setTranslateLang(lang);
    }

    public String translateLabel(String lang) {
        for (String[] o : TRANSLATE_LANGS) if (o[0].equals(lang)) return o[1];
        return "Off";
    }

    public void showTranslate(Runnable after) {
        LinearLayout page = host.drawers.open("TRANSLATE LYRICS");
        String current = translateLang();
        for (String[] o : TRANSLATE_LANGS)
            optionRow(page, o[1], o[2], o[0].equals(current), () -> {
                setTranslateLang(o[0]);
                host.drawers.close(after);
            });
    }

    public String lyricsLabel(String source) {
        for (String[] o : LYRICS_SOURCES) if (o[0].equals(source)) return o[1];
        if (source.startsWith(LyricsSource.EXTENSION_PREFIX)) {
            String id = source.substring(LyricsSource.EXTENSION_PREFIX.length());
            for (ExtensionManager.InstalledExtension extension : ExtensionManager.installed())
                if (extension.getId().equals(id)) return extension.getName();
        }
        return LYRICS_SOURCES[0][1];
    }

    private String[][] lyricsOptions() {
        java.util.ArrayList<String[]> options = new java.util.ArrayList<>();
        java.util.Collections.addAll(options, LYRICS_SOURCES);
        for (ExtensionManager.InstalledExtension extension : ExtensionManager.installed()) {
            if (extension.getEnabled() && extension.supports("lyrics"))
                options.add(new String[]{LyricsSource.EXTENSION_PREFIX + extension.getId(), extension.getName(), extension.getDescription().isEmpty() ? "Community lyrics source" : extension.getDescription()});
        }
        return options.toArray(new String[0][]);
    }

    public void showLyricsSource(Runnable after) {
        LinearLayout page = host.drawers.open("LYRICS SOURCE");
        String current = lyricsSource();
        for (String[] o : lyricsOptions())
            optionRow(page, o[1], o[2], o[0].equals(current), () -> {
                setLyricsSource(o[0]);
                host.drawers.close(after);
            });
    }

    private String qualityLabel(String q) {
        return "LOW".equals(q) ? "Low - up to 64 kbps" : "NORMAL".equals(q) ? "Normal - up to 128 kbps" : "High - best available";
    }

    private void optionsPage(String title, String[][] options, String current, Consumer<String> apply, String note) {
        LinearLayout page = host.drawers.page(title, this::reopen);
        for (String[] o : options)
            optionRow(page, o[1], o[2], o[0].equals(current), () -> {
                apply.accept(o[0]);
                reopen();
            });
        if (note != null) {
            TextView info = ui.text(note, 13, Palette.MUTED);
            info.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(16));
            ui.add(page, info, -1, -2);
        }
    }

    private void settingRow(LinearLayout list, String label, String value, Runnable open) {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(24), 0, ui.dp(12), 0);
        r.setBackground(ui.pressable());
        LinearLayout texts = ui.column();
        TextView t = ui.text(label, 15, Palette.WHITE);
        texts.addView(t);
        TextView v = ui.text(value, 13, Palette.MUTED);
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(v);
        r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        PlayerIcon chevron = ui.compactIcon("next_small", false, () -> {
        }, "");
        chevron.setClickable(false);
        chevron.setFocusable(false);
        ui.add(r, chevron, 32, 48);
        r.setOnClickListener(x -> open.run());
        ui.add(list, r, -1, 68);
        ui.divider(list);
    }

    private void optionRow(LinearLayout list, String label, String desc, boolean selected, Runnable pick) {
        LinearLayout r = ui.row();
        r.setPadding(ui.dp(24), ui.dp(10), ui.dp(12), ui.dp(10));
        r.setBackground(ui.pressable());
        LinearLayout texts = ui.column();
        TextView t = ui.text(label, 15, selected ? Palette.PLAYER_TEXT : Palette.WHITE);
        if (selected) t.setTypeface(null, Typeface.BOLD);
        texts.addView(t);
        TextView d = ui.text(desc, 13, Palette.MUTED);
        d.setPadding(0, ui.dp(2), 0, 0);
        texts.addView(d);
        r.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        if (selected) {
            PlayerIcon check = ui.compactIcon("done", true, () -> {
            }, "Selected");
            check.setClickable(false);
            check.setFocusable(false);
            ui.add(r, check, 32, 48);
        }
        r.setOnClickListener(x -> pick.run());
        ui.add(list, r, -1, -2);
        ui.divider(list);
    }
}
