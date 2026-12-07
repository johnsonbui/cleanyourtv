package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * recent_items (local change): the apps and TV inputs used last, newest first, for the Recent pills on Home.
 * An entry is "app:<package>" or "input:<TvInputInfo id>". InputKeyService notes every app that comes to the front
 * and every input the TV switches to (a PS5 waking the TV over CEC included); Home notes its own launches as well,
 * so the list still fills when the key helper is off. Nothing leaves the TV.
 */
final class Recents {
    private static final String PREFS = "recents";
    private static final String KEY = "items";
    /** Kept beyond what Home shows, so an app that is uninstalled or hidden leaves a replacement behind it. */
    private static final int KEEP = 8;

    private Recents() {
    }

    static void recordApp(Context ctx, String pkg) {
        if (pkg != null && !pkg.isEmpty()) record(ctx, "app:" + pkg);
    }

    static void recordInput(Context ctx, String inputId) {
        if (inputId != null && !inputId.isEmpty()) record(ctx, "input:" + inputId);
    }

    private static synchronized void record(Context ctx, String item) {
        List<String> items = list(ctx);
        if (!items.isEmpty() && items.get(0).equals(item)) return;
        items.remove(item);
        items.add(0, item);
        while (items.size() > KEEP) items.remove(items.size() - 1);
        prefs(ctx).edit().putString(KEY, String.join("\n", items)).apply();
    }

    /** Newest first. */
    static List<String> list(Context ctx) {
        String raw = prefs(ctx).getString(KEY, "");
        List<String> items = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return items;
        Collections.addAll(items, raw.split("\n"));
        items.remove("");
        return items;
    }

    /**
     * The input the vendor's current_source number names (Settings.Global, VIDAA/MediaTek "vt" firmware): the
     * framework hardware id plus one, so HDMI 3 (".../HW4") reads 5 and Home reads -1. Checked on a 65U7SG by
     * opening HDMI 1 (3) and HDMI 3 (5). Null when nothing matches.
     */
    static String inputForSource(Context ctx, int source) {
        if (source < 1) return null;
        TvInputManager tim = (TvInputManager) ctx.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim == null) return null;
        String suffix = "/HW" + (source - 1);
        try {
            for (TvInputInfo info : tim.getTvInputList()) {
                if (info.getId().endsWith(suffix) && info.isPassthroughInput()) return info.getId();
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    /** Packages that can be opened from Home, cached: window events come often and the answer rarely changes. */
    private static final Map<String, Boolean> launchable = new HashMap<>();

    static boolean launchable(Context ctx, String pkg) {
        synchronized (launchable) {
            Boolean known = launchable.get(pkg);
            if (known != null) return known;
        }
        PackageManager pm = ctx.getPackageManager();
        boolean yes;
        try {
            yes = pm.getLeanbackLaunchIntentForPackage(pkg) != null || pm.getLaunchIntentForPackage(pkg) != null;
        } catch (RuntimeException e) {
            yes = false;
        }
        synchronized (launchable) {
            launchable.put(pkg, yes);
        }
        return yes;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
