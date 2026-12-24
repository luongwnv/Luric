package com.example.akplayer.app;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

/** Luric as the home screen. The home entry is off until the user turns it on. */
public final class HomeLauncher {
    private static final String WRAPPED = "luric_intent";

    private HomeLauncher() {
    }

    private static ComponentName entry(Context c) {
        return new ComponentName(c, "com.example.akplayer.HomeActivity");
    }

    public static boolean isEnabled(Context c) {
        return c.getPackageManager().getComponentEnabledSetting(entry(c)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }

    public static void setEnabled(Context c, boolean on) {
        c.getPackageManager().setComponentEnabledSetting(entry(c),
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
    }

    /** Whether the Home button leads here. */
    public static boolean isDefault(Context c) {
        if (!isEnabled(c)) return false;
        ResolveInfo home = c.getPackageManager().resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY);
        return home != null && home.activityInfo != null && c.getPackageName().equals(home.activityInfo.packageName);
    }

    /** Opens the system page where the user picks the home app. */
    public static boolean choose(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static boolean isHomePress(Intent i) {
        return i != null && i.hasCategory(Intent.CATEGORY_HOME) && !i.hasExtra(WRAPPED);
    }

    /**
     * Android keeps the home screen apart from an app opened by its icon or a notification, which would leave two
     * copies running. While Luric is home, every other way in is sent through the home entry instead.
     */
    public static boolean redirect(Activity a) {
        Intent i = a.getIntent();
        if (i == null || i.hasCategory(Intent.CATEGORY_HOME) || !isDefault(a)) return false;
        a.startActivity(homeIntent().setPackage(a.getPackageName()).putExtra(WRAPPED, i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        a.overridePendingTransition(0, 0);
        return true;
    }

    /** What was really asked for, behind the redirect. */
    public static Intent unwrap(Intent i) {
        Intent real = i == null ? null : i.getParcelableExtra(WRAPPED);
        return real != null ? real : i;
    }

    private static Intent homeIntent() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
    }
}
