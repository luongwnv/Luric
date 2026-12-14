package com.example.akplayer.screens;

import android.content.Intent;
import android.graphics.Typeface;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.example.akplayer.app.Screen;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.ui.Palette;

public final class AmpScreen extends Screen {
    public AmpScreen(ScreenHost host) {
        super(host);
    }

    @Override
    public void show() {
        nav.setCurrent(this);
        nav.setAmpShown(true);
        nav.setEqualizerShown(false);
        nav.setExternalShown(false);
        nav.releaseExternal();
        nav.setPlayerShown(false);
        nav.base();
        root().setBackgroundColor(Palette.PLAYER_BG);
        pageHeader("AMP", null);
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), 0);
        root().addView(content, new LinearLayout.LayoutParams(-1, -1));
        TextView section = ui.text("OUTPUT GAIN", 12, Palette.PLAYER_DIM);
        section.setLetterSpacing(.12f);
        ui.add(content, section, -1, 40);
        TextView description = ui.text("Adjust hardware gain in FiiO audio settings.", 14, Palette.MUTED);
        ui.add(content, description, -1, 36);
        for (String level : new String[]{"LOW", "MID", "HIGH", "SUPER"}) {
            boolean supported = !level.equals("SUPER");
            LinearLayout line = ui.row();
            line.setPadding(ui.dp(18), 0, ui.dp(14), 0);
            line.setBackground(ui.shape(supported ? 0xff29282a : 0xff222427, 5));
            TextView label = ui.text(level, 16, supported ? Palette.WHITE : Palette.PLAYER_DIM);
            label.setTypeface(null, Typeface.BOLD);
            ui.weighted(line, label);
            TextView status = ui.text(supported ? "OPEN SETTINGS" : "NOT AVAILABLE", 11, supported ? Palette.PLAYER_TEXT : Palette.PLAYER_DIM);
            status.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            ui.add(line, status, 120, 48);
            if (supported) {
                ui.add(line, ui.icon("next_small", true, this::openAmpSettings, "Open FiiO audio settings"), 30, 44);
                line.setOnClickListener(v -> openAmpSettings());
            } else {
                ui.add(line, new View(activity), 30, 44);
                line.setOnClickListener(v -> Toast.makeText(activity, "FiiO M11S does not support Super gain", Toast.LENGTH_SHORT).show());
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, ui.dp(62));
            lp.topMargin = ui.dp(9);
            content.addView(line, lp);
        }
        TextView note = ui.text("The current gain level is shown in FiiO settings. Super and tube modes are not available on M11S.", 12, Palette.PLAYER_DIM);
        note.setPadding(ui.dp(4), ui.dp(14), ui.dp(4), 0);
        ui.add(content, note, -1, -2);
    }

    private void openAmpSettings() {
        try {
            activity.startActivity(new Intent(Settings.ACTION_SOUND_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(activity, "Could not open device audio settings", Toast.LENGTH_LONG).show();
        }
    }
}
