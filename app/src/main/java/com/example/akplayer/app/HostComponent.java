package com.example.akplayer.app;

import android.app.Activity;

import com.example.akplayer.playback.ImageLoader;
import com.example.akplayer.playback.Playback;
import com.example.akplayer.ui.Ui;

public abstract class HostComponent {
    protected final ScreenHost host;
    protected final Activity activity;
    protected final Ui ui;
    protected final Playback pb;
    protected final ImageLoader images;
    protected final Navigator nav;

    protected HostComponent(ScreenHost host) {
        this.host = host;
        this.activity = host.activity;
        this.ui = host.ui;
        this.pb = host.pb;
        this.images = host.images;
        this.nav = host.nav;
    }
}
