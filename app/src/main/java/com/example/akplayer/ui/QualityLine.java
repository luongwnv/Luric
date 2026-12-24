package com.example.akplayer.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.akplayer.R;

/** The quality logo and format of a song on one line. */
public final class QualityLine extends LinearLayout {
    private final ImageView icon;
    private final TextView text;

    public QualityLine(Context context, Ui ui) {
        super(context);
        setGravity(Gravity.CENTER_VERTICAL);
        icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.FIT_START);
        icon.setAdjustViewBounds(true);
        icon.setVisibility(View.GONE);
        LayoutParams ip = new LayoutParams(-2, ui.dp(15));
        ip.rightMargin = ui.dp(7);
        addView(icon, ip);
        text = ui.text("", 11, 0x80c8bda7);
        text.setSingleLine();
        text.setLetterSpacing(.06f);
        addView(text, new LayoutParams(-2, -2));
    }

    public void setTextColor(int color) {
        text.setTextColor(color);
    }

    public void setLabel(String label) {
        text.setText(label == null ? "" : label);
        int logo = label == null ? 0
                : label.contains("HI-RES") ? R.drawable.q_hires
                : label.contains("LOSSLESS") ? R.drawable.q_lossless
                : label.contains("ATMOS") || label.contains("DOLBY") ? R.drawable.q_dolby : 0;
        icon.setVisibility(logo == 0 ? View.GONE : View.VISIBLE);
        if (logo != 0) icon.setImageResource(logo);
    }
}
