package com.example.akplayer.screens;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Typeface;
import android.os.IBinder;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.eq.DeviceEqualizer;
import com.example.akplayer.eq.EqPreferences;
import com.example.akplayer.eq.SystemEqualizerService;
import com.example.akplayer.ui.EqBandView;
import com.example.akplayer.ui.EqCurveView;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public final class EqualizerScreen extends Screen {
    private DeviceEqualizer equalizer;
    private SystemEqualizerService eqService;
    private boolean eqBound;
    private final ServiceConnection eqConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            eqService = ((SystemEqualizerService.LocalBinder) binder).getService();
            try {
                eqService.restoreIfEnabled();
            } catch (RuntimeException e) {
                android.util.Log.w("CrimsonEQ", "Could not start system EQ", e);
            }
            equalizer = eqService.getEqualizer();
            if (nav.isEqualizerShown()) show();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            eqService = null;
            equalizer = null;
            if (nav.isEqualizerShown()) show();
        }
    };

    public EqualizerScreen(ScreenHost host) {
        super(host);
    }

    public void bind() {
        eqBound = activity.bindService(new Intent(activity, SystemEqualizerService.class), eqConnection, Context.BIND_AUTO_CREATE);
    }

    public void refreshFromService() {
        if (eqService != null) equalizer = eqService.getEqualizer();
    }

    public void unbind() {
        if (eqBound) {
            activity.unbindService(eqConnection);
            eqBound = false;
        }
        equalizer = null;
        eqService = null;
    }

    @Override
    public void show() {
        if (eqService != null && equalizer == null && eqService.getEqualizer() == null) {
            eqService.retryEqualizer();
            equalizer = eqService.getEqualizer();
        }
        nav.setCurrent(this);
        nav.setEqualizerShown(true);
        nav.setAmpShown(false);
        nav.setExternalShown(false);
        nav.releaseExternal();
        nav.setPlayerShown(false);
        nav.base();
        root().setBackgroundColor(Palette.PLAYER_BG);
        pageHeader("Equalizer", this::resetEqualizer);
        if (equalizer == null) {
            LinearLayout message = ui.column();
            message.setPadding(ui.dp(24), ui.dp(25), ui.dp(24), 0);
            TextView info = ui.text("System EQ is unavailable or still connecting. This device must support EQ on the Android output mix. Direct/bit-perfect output may bypass it.", 15, Palette.WHITE);
            ui.add(message, info, -1, -2);
            ui.add(message, ui.button("RETRY SYSTEM EQ", 13, () -> {
                if (eqService != null) {
                    eqService.retryEqualizer();
                    equalizer = eqService.getEqualizer();
                }
                show();
            }), -1, 48);
            TextView open = ui.button("OPEN FiiO SYSTEM EQ", 13, this::openFiioEq);
            open.setBackground(ui.shape(Palette.PLAYER_TEXT, 18));
            open.setTextColor(Palette.BG);
            open.setTypeface(null, Typeface.BOLD);
            open.setLetterSpacing(.08f);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, ui.dp(48));
            p.topMargin = ui.dp(22);
            message.addView(open, p);
            ui.add(root(), message, -1, -2);
            return;
        }
        try {
            LinearLayout selection = ui.row();
            selection.setPadding(ui.dp(20), 0, ui.dp(18), 0);
            LinearLayout profileArea = ui.column();
            LinearLayout profileRow = ui.row();
            TextView profile = ui.text(profileName(profileId()), 16, Palette.WHITE);
            ui.weighted(profileRow, profile);
            ui.add(profileRow, ui.icon("down", true, this::showEqProfiles, "Choose EQ profile"), 36, 42);
            ui.add(profileArea, profileRow, -1, 44);
            View underline = new View(activity);
            underline.setBackgroundColor(Palette.PLAYER_DIM);
            ui.add(profileArea, underline, -1, 1);
            profileArea.setOnClickListener(v -> showEqProfiles());
            ui.weighted(selection, profileArea);
            Switch enabled = new Switch(activity);
            enabled.setContentDescription("Enable equalizer");
            enabled.setThumbTintList(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}}, new int[]{Palette.PLAYER_TEXT, 0xff8e8e93}));
            enabled.setTrackTintList(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}}, new int[]{0xff7a7262, 0xff3a3b3d}));
            enabled.setChecked(equalizer.getEnabled());
            enabled.setEnabled(equalizer.hasControl());
            enabled.setOnCheckedChangeListener((button, on) -> {
                try {
                    if (eqService == null)
                        throw new IllegalStateException("System EQ is disconnected");
                    if (on) host.askNotifications();
                    eqService.setEqEnabled(on);
                    if (equalizer.getEnabled() != on) {
                        com.example.akplayer.ui.Toasts.show(activity, "Device EQ could not be changed", Toast.LENGTH_SHORT);
                        button.setOnCheckedChangeListener(null);
                        button.setChecked(equalizer.getEnabled());
                        return;
                    }
                    show();
                } catch (RuntimeException e) {
                    com.example.akplayer.ui.Toasts.show(activity, "System EQ could not be changed", Toast.LENGTH_SHORT);
                    show();
                }
            });
            ui.add(selection, enabled, 60, 48);
            ui.add(root(), selection, -1, 58);
            LinearLayout tabs = ui.row();
            tabs.setPadding(ui.dp(4), ui.dp(3), ui.dp(4), ui.dp(3));
            tabs.setBackground(ui.shape(0xff29282a, 5));
            TextView main = ui.button("Main", 14, () -> {
            });
            main.setTypeface(null, Typeface.BOLD);
            main.setBackground(ui.shape(Palette.PLAYER_TEXT, 4));
            main.setTextColor(Palette.BG);
            ui.weighted(tabs, main);
            TextView advanced = ui.button("Advanced", 14, () -> com.example.akplayer.ui.Toasts.show(activity, "Q and parametric controls are not available on this EQ", Toast.LENGTH_LONG));
            advanced.setTextColor(Palette.PLAYER_DIM);
            ui.weighted(tabs, advanced);
            LinearLayout wrap = ui.column();
            wrap.setPadding(ui.dp(20), 0, ui.dp(20), 0);
            ui.add(wrap, tabs, -1, 40);
            ui.add(root(), wrap, -1, 40);
            short[] range = equalizer.getBandLevelRange();
            boolean adjustable = equalizer.hasControl();
            TextView note = ui.text(eqStatus(), 11, Palette.MUTED);
            note.setGravity(Gravity.CENTER);
            TextView selectedGain = ui.text("GAIN    0.0 dB", 15, Palette.WHITE);
            TextView selectedFreq = ui.text("FREQ    - Hz", 15, Palette.WHITE);
            HorizontalScrollView scroll = new HorizontalScrollView(activity);
            scroll.setFillViewport(true);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setHorizontalFadingEdgeEnabled(true);
            scroll.setFadingEdgeLength(ui.dp(28));
            LinearLayout bands = ui.row();
            bands.setGravity(Gravity.CENTER);
            bands.setPadding(ui.dp(18), 0, ui.dp(18), 0);
            EqCurveView curve = new EqCurveView(activity, bands, Palette.PLAYER_TEXT);
            for (short i = 0; i < equalizer.getNumberOfBands(); i++) {
                final short band = i;
                int freq = equalizer.getCenterFreq(i) / 1000;
                short gain = equalizer.getBandLevel(i);
                if (i == 0) {
                    selectedGain.setText(String.format(Locale.US, "GAIN    %.1f dB", gain / 100f));
                    selectedFreq.setText("FREQ    " + freq + " Hz");
                }
                EqBandView v = new EqBandView(activity, freq, range[0], range[1], gain, adjustable, value -> {
                    if (equalizer == null) return value;
                    try {
                        equalizer.setBandLevel(band, value);
                        short actual = equalizer.getBandLevel(band);
                        host.prefs.edit().putInt(bandKey(equalizer, band), actual).apply();
                        selectedGain.setText(String.format(Locale.US, "GAIN    %.1f dB", actual / 100f));
                        selectedFreq.setText("FREQ    " + freq + " Hz");
                        note.setText(eqStatus());
                        curve.invalidate();
                        return actual;
                    } catch (RuntimeException e) {
                        com.example.akplayer.ui.Toasts.show(activity, "Unable to adjust EQ band", Toast.LENGTH_SHORT);
                        return value;
                    }
                });
                int width = Math.max(36, (int) (activity.getResources().getDisplayMetrics().widthPixels / activity.getResources().getDisplayMetrics().density - 36) / equalizer.getNumberOfBands());
                ui.add(bands, v, width, -1);
            }
            FrameLayout graph = new FrameLayout(activity);
            graph.addView(curve, new FrameLayout.LayoutParams(-1, -1));
            graph.addView(bands, new FrameLayout.LayoutParams(-1, -1));
            scroll.addView(graph);
            root().addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            ui.divider(root());
            LinearLayout details = ui.column();
            details.setPadding(ui.dp(24), 0, ui.dp(24), 0);
            ui.add(details, selectedGain, -1, 38);
            ui.divider(details);
            ui.add(details, selectedFreq, -1, 38);
            ui.add(root(), details, -1, 77);
            ui.add(root(), note, -1, 30);
            LinearLayout footer = ui.row();
            ui.weighted(footer, ui.button("SAVE", 12, this::saveCurrentEqProfile));
            ui.weighted(footer, ui.button("REVERT", 12, this::revertEqProfile));
            ui.weighted(footer, ui.button("SAVE AS", 12, this::saveEqProfile));
            ui.add(root(), footer, -1, 42);
        } catch (RuntimeException e) {
            com.example.akplayer.ui.Toasts.show(activity, "Device EQ unavailable", Toast.LENGTH_LONG);
            equalizer = null;
            show();
        }
    }

    private String profileId() {
        return host.prefs.getString("eq_profile_selected", "default");
    }

    private String profileName(String id) {
        return EqPreferences.profileName(host.prefs, id);
    }

    private String bandKey(DeviceEqualizer eq, short band) {
        return EqPreferences.draftKey(host.prefs, eq.getCenterFreq(band));
    }

    private void applyProfile() {
        if (equalizer != null) EqPreferences.apply(host.prefs, equalizer);
    }

    private void saveCurrentEqProfile() {
        if (equalizer == null) return;
        try {
            EqPreferences.save(host.prefs, equalizer);
            show();
            com.example.akplayer.ui.Toasts.show(activity, "Saved to " + profileName(profileId()), Toast.LENGTH_SHORT);
        } catch (RuntimeException e) {
            com.example.akplayer.ui.Toasts.show(activity, "Could not save EQ profile", Toast.LENGTH_SHORT);
        }
    }

    private void revertEqProfile() {
        if (equalizer == null) return;
        try {
            EqPreferences.revert(host.prefs, equalizer);
            show();
            com.example.akplayer.ui.Toasts.show(activity, "Restored last saved profile", Toast.LENGTH_SHORT);
        } catch (RuntimeException e) {
            com.example.akplayer.ui.Toasts.show(activity, "Could not restore EQ profile", Toast.LENGTH_SHORT);
        }
    }

    private void showEqProfiles() {
        LinearLayout list = host.drawers.open("EQ PROFILES");
        ArrayList<String> own = new ArrayList<>(), presets = new ArrayList<>();
        for (String id : EqPreferences.profileIds(host.prefs))
            (EqPreferences.isUserProfile(id) || "default".equals(id) ? own : presets).add(id);
        java.util.Comparator<String> byName = (a, b) -> profileName(a).compareToIgnoreCase(profileName(b));
        Collections.sort(own, (a, b) -> "default".equals(a) ? -1 : "default".equals(b) ? 1 : byName.compare(a, b));
        Collections.sort(presets, byName);
        profileSection(list, "Your profiles", own);
        host.drawers.item(list, "+  Save as new profile", this::saveEqProfile);
        profileSection(list, "Presets", presets);
    }

    private void profileSection(LinearLayout list, String title, List<String> ids) {
        TextView label = ui.sectionLabel();
        label.setText(title.toUpperCase(Locale.ROOT));
        ui.add(list, label, -1, -2);
        for (String id : ids) {
            LinearLayout item = ui.row();
            item.setPadding(ui.dp(24), 0, ui.dp(8), 0);
            ui.weighted(item, ui.text(profileName(id), 15, Palette.WHITE));
            if (id.equals(profileId())) {
                PlayerIcon check = ui.icon("check", true, () -> {
                }, "Selected profile");
                check.setClickable(false);
                ui.add(item, check, 36, 44);
            }
            if (EqPreferences.isUserProfile(id)) {
                PlayerIcon delete = ui.icon("close", true, () -> host.drawers.close(() -> confirmDelete(id)), "Delete " + profileName(id));
                delete.setIconScale(0.7f);
                ui.add(item, delete, 44, 44);
            }
            item.setOnClickListener(v -> host.drawers.close(() -> {
                host.prefs.edit().putString("eq_profile_selected", id).apply();
                try {
                    applyProfile();
                    show();
                } catch (RuntimeException e) {
                    com.example.akplayer.ui.Toasts.show(activity, "Unable to load EQ profile", Toast.LENGTH_SHORT);
                }
            }));
            ui.add(list, item, -1, 54);
            ui.divider(list);
        }
    }

    private void confirmDelete(String id) {
        String name = profileName(id);
        LinearLayout list = host.drawers.open("DELETE PROFILE");
        TextView info = ui.text("Delete \"" + name + "\"? This can't be undone.", 15, Palette.WHITE);
        info.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(16));
        ui.add(list, info, -1, -2);
        host.drawers.item(list, "DELETE", () -> {
            boolean wasSelected = EqPreferences.delete(host.prefs, id);
            if (wasSelected) {
                try {
                    applyProfile();
                } catch (RuntimeException ignored) {
                }
            }
            show();
            com.example.akplayer.ui.Toasts.show(activity, "Deleted " + name, Toast.LENGTH_SHORT);
        });
        host.drawers.item(list, "CANCEL", this::showEqProfiles);
    }

    private void saveEqProfile() {
        LinearLayout list = host.drawers.open("SAVE EQ PROFILE");
        list.setPadding(ui.dp(20), 0, ui.dp(20), 0);
        EditText name = new EditText(activity);
        name.setSingleLine();
        name.setTextColor(Palette.WHITE);
        name.setHintTextColor(Palette.MUTED);
        name.setHint("Profile name");
        name.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
                host.drawers.resetTimeout();
            }

            public void afterTextChanged(Editable e) {
            }
        });
        ui.add(list, name, -1, 56);
        host.drawers.item(list, "SAVE", () -> {
            String label = name.getText().toString().trim();
            if (label.isEmpty()) {
                com.example.akplayer.ui.Toasts.show(activity, "Enter a profile name", Toast.LENGTH_SHORT);
                saveEqProfile();
                return;
            }
            if (equalizer == null) {
                com.example.akplayer.ui.Toasts.show(activity, "Device EQ is unavailable", Toast.LENGTH_SHORT);
                return;
            }
            try {
                String id = UUID.randomUUID().toString();
                Set<String> ids = new HashSet<>(host.prefs.getStringSet("eq_profile_ids", Collections.singleton("default")));
                ids.add(id);
                android.content.SharedPreferences.Editor edit = host.prefs.edit().putStringSet("eq_profile_ids", ids).putString("eq_profile_name_" + id, label).putString("eq_profile_selected", id);
                for (short i = 0; i < equalizer.getNumberOfBands(); i++)
                    edit.putInt("eq_profile_" + id + "_gain_" + equalizer.getCenterFreq(i), equalizer.getBandLevel(i));
                edit.apply();
                show();
                com.example.akplayer.ui.Toasts.show(activity, "EQ profile saved", Toast.LENGTH_SHORT);
            } catch (RuntimeException e) {
                com.example.akplayer.ui.Toasts.show(activity, "Could not save EQ profile", Toast.LENGTH_SHORT);
            }
        });
    }

    private String eqStatus() {
        return equalizer.getNumberOfBands() + " BANDS - " + (!equalizer.hasControl() ? "CONTROL LOST" : equalizer.getEnabled() ? "SYSTEM ON" : "OFF") + (EqPreferences.isDirty(host.prefs, equalizer) ? " - UNSAVED" : "");
    }

    private void resetEqualizer() {
        if (equalizer == null) return;
        try {
            android.content.SharedPreferences.Editor editor = host.prefs.edit();
            for (short b = 0; b < equalizer.getNumberOfBands(); b++) {
                equalizer.setBandLevel(b, (short) 0);
                editor.putInt(bandKey(equalizer, b), 0);
            }
            editor.apply();
            show();
        } catch (RuntimeException e) {
            com.example.akplayer.ui.Toasts.show(activity, "Unable to reset device EQ", Toast.LENGTH_SHORT);
        }
    }

    private void openFiioEq() {
        Intent intent = activity.getPackageManager().getLaunchIntentForPackage("com.fiio.fiioeq");
        try {
            if (intent != null) activity.startActivity(intent);
            else activity.startActivity(new Intent(Settings.ACTION_SOUND_SETTINGS));
        } catch (Exception e) {
            com.example.akplayer.ui.Toasts.show(activity, "FiiO EQ is unavailable", Toast.LENGTH_LONG);
        }
    }
}
