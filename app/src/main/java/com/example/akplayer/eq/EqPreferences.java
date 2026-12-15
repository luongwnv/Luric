package com.example.akplayer.eq;

import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Shared with the service; retains profiles saved by the activity before system EQ.
 */
public final class EqPreferences {
    public static final String FILE = "MainActivity";

    public static Set<String> profileIds(SharedPreferences prefs) {
        Set<String> ids = new HashSet<>(prefs.getStringSet("eq_profile_ids", Collections.singleton("default")));
        for (EqPresets.Preset preset : EqPresets.ALL) ids.add(preset.id);
        return ids;
    }

    public static boolean isUserProfile(String id) {
        return !"default".equals(id) && EqPresets.find(id) == null;
    }

    /** Removes a saved profile and its gains; falls back to the default profile if it was selected. */
    public static boolean delete(SharedPreferences prefs, String id) {
        if (!isUserProfile(id)) return false;
        Set<String> ids = new HashSet<>(prefs.getStringSet("eq_profile_ids", Collections.singleton("default")));
        ids.remove(id);
        SharedPreferences.Editor edit = prefs.edit().putStringSet("eq_profile_ids", ids).remove("eq_profile_name_" + id);
        String prefix = "eq_profile_" + id + "_";
        for (String key : prefs.getAll().keySet()) if (key.startsWith(prefix)) edit.remove(key);
        boolean selected = id.equals(prefs.getString("eq_profile_selected", "default"));
        if (selected) edit.putString("eq_profile_selected", "default");
        edit.apply();
        return selected;
    }

    public static String profileName(SharedPreferences prefs, String id) {
        EqPresets.Preset preset = EqPresets.find(id);
        return prefs.getString("eq_profile_name_" + id, preset == null ? "User EQ 01" : preset.name);
    }

    private static String savedKey(SharedPreferences prefs, int frequency) {
        return "eq_profile_" + prefs.getString("eq_profile_selected", "default") + "_gain_" + frequency;
    }

    public static String draftKey(SharedPreferences prefs, int frequency) {
        return savedKey(prefs, frequency) + "_draft";
    }

    public static int savedGain(SharedPreferences prefs, int frequency) {
        String profile = prefs.getString("eq_profile_selected", "default");
        EqPresets.Preset preset = EqPresets.find(profile);
        int legacy = preset != null ? preset.gainAt(frequency)
                : "default".equals(profile) ? prefs.getInt("eq_gain_" + frequency, 0) : 0;
        return prefs.getInt(savedKey(prefs, frequency), legacy);
    }

    public static void apply(SharedPreferences prefs, DeviceEqualizer eq) {
        short[] range = eq.getBandLevelRange();
        for (short band = 0; band < eq.getNumberOfBands(); band++) {
            int frequency = eq.getCenterFreq(band);
            int gain = prefs.getInt(draftKey(prefs, frequency), savedGain(prefs, frequency));
            eq.setBandLevel(band, (short) Math.max(range[0], Math.min(range[1], gain)));
        }
    }

    public static void save(SharedPreferences prefs, DeviceEqualizer eq) {
        SharedPreferences.Editor edit = prefs.edit();
        for (short band = 0; band < eq.getNumberOfBands(); band++) {
            int frequency = eq.getCenterFreq(band);
            edit.putInt(savedKey(prefs, frequency), eq.getBandLevel(band));
            edit.remove(draftKey(prefs, frequency));
        }
        edit.apply();
    }

    public static void revert(SharedPreferences prefs, DeviceEqualizer eq) {
        SharedPreferences.Editor edit = prefs.edit();
        short[] range = eq.getBandLevelRange();
        for (short band = 0; band < eq.getNumberOfBands(); band++) {
            int frequency = eq.getCenterFreq(band);
            int gain = savedGain(prefs, frequency);
            eq.setBandLevel(band, (short) Math.max(range[0], Math.min(range[1], gain)));
            edit.remove(draftKey(prefs, frequency));
        }
        edit.apply();
    }

    public static boolean isDirty(SharedPreferences prefs, DeviceEqualizer eq) {
        for (short band = 0; band < eq.getNumberOfBands(); band++) {
            if (eq.getBandLevel(band) != savedGain(prefs, eq.getCenterFreq(band))) return true;
        }
        return false;
    }
}
