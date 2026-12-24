package com.example.akplayer.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.Settings;
import android.util.DisplayMetrics;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;

/** The other apps on the player. */
public final class InstalledApps {
    private static List<App> known = new ArrayList<>();

    private InstalledApps() {
    }

    public static final class App {
        public final String label, version;
        public final ComponentName component;
        public final Bitmap thumb;
        private final PackageManager pm;
        private final ResolveInfo info;

        private App(String label, String version, ComponentName component, PackageManager pm, ResolveInfo info, int thumb) {
            this.label = label;
            this.version = version;
            this.component = component;
            this.pm = pm;
            this.info = info;
            this.thumb = draw(info.loadIcon(pm), thumb);
        }

        /** The icon alone, at a size far above a launcher's. */
        public Bitmap large(int size) {
            return draw(icon(pm, info), size);
        }

        private static Bitmap draw(Drawable icon, int size) {
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            icon.setBounds(0, 0, size, size);
            icon.draw(new Canvas(out));
            return out;
        }
    }

    /** The list from the last {@link #load}, so a page can draw before reading it again. */
    public static List<App> known() {
        return known;
    }

    public static List<App> load(Activity a) {
        PackageManager pm = a.getPackageManager();
        int thumb = Math.round(52 * a.getResources().getDisplayMetrics().density);
        List<App> apps = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String name = r.activityInfo.packageName;
            if (name.equals(a.getPackageName())) continue;
            apps.add(new App(r.loadLabel(pm).toString(), version(pm, name), new ComponentName(name, r.activityInfo.name), pm, r, thumb));
        }
        Collator order = Collator.getInstance();
        apps.sort((x, y) -> order.compare(x.label, y.label));
        known = apps;
        return apps;
    }

    // Read at the largest density, for the view that shows one big icon.
    private static Drawable icon(PackageManager pm, ResolveInfo r) {
        try {
            Drawable d = pm.getResourcesForApplication(r.activityInfo.applicationInfo)
                    .getDrawableForDensity(r.activityInfo.getIconResource(), DisplayMetrics.DENSITY_XXXHIGH, null);
            if (d != null) return d;
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException e) {
            return r.loadIcon(pm);
        }
        return r.loadIcon(pm);
    }

    private static String version(PackageManager pm, String name) {
        try {
            String v = pm.getPackageInfo(name, 0).versionName;
            return v == null ? "" : "Version " + v;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    public static boolean open(ScreenHost host, App app) {
        try {
            host.activity.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            host.toast("Could not open " + app.label);
            return false;
        }
    }

    public static void details(ScreenHost host, App app) {
        try {
            host.activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", app.component.getPackageName(), null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            host.toast("Could not open the settings for " + app.label);
        }
    }
}
