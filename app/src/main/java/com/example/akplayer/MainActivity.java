package com.example.akplayer;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

import com.example.akplayer.app.Navigator;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.eq.SystemEqualizerService;
import com.example.akplayer.playback.LocalLibrary;
import com.example.akplayer.playback.Playback;
import com.example.akplayer.ui.Palette;

public class MainActivity extends Activity implements Playback.Listener {
    public static final String SHOW_PLAYER = "com.example.akplayer.SHOW_PLAYER";
    public static final String SHOW_DOWNLOADS = "com.example.akplayer.SHOW_DOWNLOADS";
    private ScreenHost host;
    private Navigator nav;

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Palette.BG);
        getWindow().setNavigationBarColor(Palette.NAV);
        if (Build.VERSION.SDK_INT >= 28) getWindow().setNavigationBarDividerColor(Palette.NAV);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        host = new ScreenHost(this);
        nav = host.nav;
        host.pb.addListener(this);
        host.library.loadFavorites();
        nav.equalizer().bind();
        nav.showLibrary();
        host.library.request();
        if (SystemEqualizerService.SHOW_EQ.equals(getIntent().getAction())) nav.showEqualizer();
        else if (SHOW_PLAYER.equals(getIntent().getAction()) && host.pb.currentSong() != null)
            nav.showPlayer();
        else if (SHOW_DOWNLOADS.equals(getIntent().getAction())) nav.showCategory("DOWNLOADS");
        nav.startTicking();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == LocalLibrary.PERMISSION_REQUEST) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
                host.library.load();
            else nav.showLibrary();
        }
    }

    @Override
    public void onPlaybackChanged() {
        nav.onPlaybackChanged();
    }

    @Override
    protected void onResume() {
        super.onResume();
        nav.onResume();
    }

    @Override
    public void onBackPressed() {
        nav.back();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (SystemEqualizerService.SHOW_EQ.equals(intent.getAction())) nav.showEqualizer();
        else if (SHOW_PLAYER.equals(intent.getAction()) && host.pb.currentSong() != null && !nav.isPlayerShown())
            nav.openPlayer();
        else if (SHOW_DOWNLOADS.equals(intent.getAction())) {
            nav.library().clearQuery();
            nav.showCategory("DOWNLOADS");
        }
    }

    @Override
    protected void onDestroy() {
        host.library.release();
        host.net.shutdownNow();
        host.pb.removeListener(this);
        host.drawers.cancelTimeout();
        nav.stopTicking();
        nav.releaseExternal();
        nav.equalizer().unbind();
        super.onDestroy();
    }
}
