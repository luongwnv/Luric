package com.example.akplayer;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.akplayer.app.HomeLauncher;
import com.example.akplayer.app.Navigator;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.eq.SystemEqualizerService;
import com.example.akplayer.online.ExtensionManager;
import com.example.akplayer.playback.LocalLibrary;
import com.example.akplayer.playback.Playback;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.VolumeOverlay;

public class MainActivity extends Activity implements Playback.Listener {
    public static final String SHOW_PLAYER = "com.example.akplayer.SHOW_PLAYER";
    public static final String SHOW_DOWNLOADS = "com.example.akplayer.SHOW_DOWNLOADS";
    private ScreenHost host;
    private Navigator nav;
    private static WeakReference<MainActivity> live;
    private boolean away;
    private int orientation;
    private VolumeOverlay volume;

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        if (HomeLauncher.redirect(this)) {
            finish();
            return;
        }
        MainActivity earlier = live == null ? null : live.get();
        if (earlier != null && !earlier.isDestroyed()) earlier.finishAndRemoveTask();
        live = new WeakReference<>(this);
        Intent asked = HomeLauncher.unwrap(getIntent());
        orientation = getResources().getConfiguration().orientation;
        getWindow().setStatusBarColor(Palette.BG);
        getWindow().setNavigationBarColor(Palette.NAV);
        if (Build.VERSION.SDK_INT >= 28) getWindow().setNavigationBarDividerColor(Palette.NAV);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        getWindow().getDecorView().addOnLayoutChangeListener((v, l, t, right, b2, ol, ot, or, ob) -> blockEdgeBack());
        host = new ScreenHost(this);
        nav = host.nav;
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        volume = new VolumeOverlay(this, host.ui);
        applyOrientation();
        host.pb.addListener(this);
        host.library.loadFavorites();
        nav.equalizer().bind();
        nav.showLibrary();
        host.library.request();
        if (SystemEqualizerService.SHOW_EQ.equals(asked.getAction())) nav.showEqualizer();
        else if (SHOW_PLAYER.equals(asked.getAction()) && host.pb.currentSong() != null)
            nav.showPlayer();
        else if (SHOW_DOWNLOADS.equals(asked.getAction())) nav.showCategory("DOWNLOADS");
        handleSessionGrant(asked);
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
        away = false;
        blockEdgeBack();
        nav.onResume();
    }

    // Android honors this along the full height of both edges only for the home screen.
    private void blockEdgeBack() {
        if (Build.VERSION.SDK_INT < 29) return;
        View window = getWindow().getDecorView();
        window.setSystemGestureExclusionRects(HomeLauncher.isDefault(this)
                ? java.util.Collections.singletonList(new android.graphics.Rect(0, 0, window.getWidth(), window.getHeight()))
                : java.util.Collections.emptyList());
    }

    @Override
    protected void onStop() {
        super.onStop();
        away = true;
    }

    @Override
    protected void onPause() {
        super.onPause();
        host.pb.saveSession();
    }

    @Override
    public void onBackPressed() {
        if (nav.player().dimVisible()) {
            return;
        }
        nav.back();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (c.orientation != orientation) {
            orientation = c.orientation;
            nav.relayout();
        }
    }

    // This device has no rotation sensor, so orientation is a manual choice from Settings.
    public void applyOrientation() {
        String o = host.prefs.getString("orientation", "portrait");
        int req;
        if ("landscape".equals(o)) req = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        else if ("landscape_reverse".equals(o)) req = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
        else req = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        setRequestedOrientation(req);
    }

    @Override
    protected void onNewIntent(Intent incoming) {
        super.onNewIntent(incoming);
        if (HomeLauncher.isHomePress(incoming)) {
            // Coming back from another app keeps the page that was open; pressing Home again goes to the first one.
            if (!away && !nav.player().dimVisible()) {
                if (host.drawers.isOpen()) host.drawers.close();
                nav.goHome();
            }
            return;
        }
        Intent intent = HomeLauncher.unwrap(incoming);
        setIntent(intent);
        if (handleSessionGrant(intent)) return;
        if (SystemEqualizerService.SHOW_EQ.equals(intent.getAction())) nav.showEqualizer();
        else if (SHOW_PLAYER.equals(intent.getAction()) && host.pb.currentSong() != null && !nav.isPlayerShown())
            nav.openPlayer();
        else if (SHOW_DOWNLOADS.equals(intent.getAction())) {
            nav.library().clearQuery();
            nav.showCategory("DOWNLOADS");
        }
    }

    private static final Pattern GRANT_LINK = Pattern.compile("spotiflac://session-grant\\S*grant=\\S+");
    private String pastedGrant;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) takeCopiedGrant();
    }

    // Browsers often block the page's jump back to the app; its fallback is a "Copy link" button.
    private void takeCopiedGrant() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        Matcher link = text == null ? null : GRANT_LINK.matcher(text);
        if (link == null || !link.find() || link.group().equals(pastedGrant)) return;
        pastedGrant = link.group();
        if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip();
        handleSessionGrant(new Intent(Intent.ACTION_VIEW, Uri.parse(pastedGrant)));
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        com.example.akplayer.online.UserActivity.touched();
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int key = event.getKeyCode();
        boolean up = key == android.view.KeyEvent.KEYCODE_VOLUME_UP;
        if (!up && key != android.view.KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(event);
        if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
        com.example.akplayer.online.UserActivity.touched();
        return volume.step(up ? android.media.AudioManager.ADJUST_RAISE : android.media.AudioManager.ADJUST_LOWER)
                || super.dispatchKeyEvent(event);
    }

    private boolean handleSessionGrant(Intent intent) {
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null || !"spotiflac".equalsIgnoreCase(uri.getScheme())
                || !("session-grant".equalsIgnoreCase(uri.getHost()) || "/session-grant".equalsIgnoreCase(uri.getPath())))
            return false;
        String extensionId = uri.getQueryParameter("state");
        String grant = uri.getQueryParameter("grant");
        if (grant == null || grant.isEmpty()) grant = uri.getQueryParameter("session_grant");
        String code = grant == null ? "" : grant;
        host.async(() -> ExtensionManager.completeSignedSessionGrant(extensionId, code),
                complete -> {
                    if (complete) {
                        host.pb.resumeAwaitingDownloads();
                        host.toast("Verification complete. Resuming downloads.");
                    } else {
                        host.toast("Could not complete the verification");
                    }
                },
                e -> host.toast("Could not complete the verification"));
        return true;
    }

    @Override
    protected void onDestroy() {
        if (host == null) {
            super.onDestroy();
            return;
        }
        volume.release();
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
