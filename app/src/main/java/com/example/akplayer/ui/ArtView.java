package com.example.akplayer.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

public final class ArtView extends ImageView {
    private final Drawable placeholder;

    public ArtView(Context context, Drawable placeholder) {
        super(context);
        this.placeholder = placeholder;
        setScaleType(ScaleType.FIT_CENTER);
        setBackground(placeholder);
    }

    @Override
    public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        setBackground(drawable == null ? placeholder : null);
    }
}
