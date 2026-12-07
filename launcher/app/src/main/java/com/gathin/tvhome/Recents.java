package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * recent_items (local change): the apps and TV inputs used last, newest first, for the Recents menu (RecentMenu).
 * An entry is "app:<package>" or "input:<TvInputInfo id>", each with the time it was used. InputKeyService notes
 * every app that comes to the front and every input the TV switches to (a PS5 waking the TV over CEC included);
 * Home notes its own launches as well. Nothing leaves the TV.
 */
final class Recents {
    private static final String PREFS = "recents";
    private static final String KEY = "items";
    /** Kept beyond what the menu shows, so an app that is uninstalled or hidden leaves a replacement behind it. */
    private static final int KEEP = 8;

    private Recents() {
    }

    /** One entry the menu can show: what to call it, what to draw, and what to open. */
    static final class Item {
        final String key;
        final String label;
        /** An app's TV banner, or null: the menu then draws the icon (apps) or the port name (inputs). */
        final Drawable banner;
        final Drawable icon;
        /** For an input, its port ("HDMI 3"); null for an app. */
        final String port;
        /** What RemoteKeys.launch opens: a package, or "input:<id>". */
        final String target;
        final long when;

        Item(String key, String label, Drawable banner, Drawable icon, String port, String target, long when) {
            this.key = key;
            this.label = label;
            this.banner = banner;
            this.icon = icon;
            this.port = port;
            this.target = target;
            this.when = when;
        }
    }

    static void recordApp(Context ctx, String pkg) {
        if (pkg != null && !pkg.isEmpty()) record(ctx, "app:" + pkg);
    }

    static void recordInput(Context ctx, String inputId) {
        if (inputId != null && !inputId.isEmpty()) record(ctx, "input:" + inputId);
    }

    private static synchronized void record(Context ctx, String item) {
        List<String[]> items = raw(ctx);
        long now = System.currentTimeMillis();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i)[0].equals(item)) {
                items.remove(i);
                break;
            }
        }
        items.add(0, new String[] {item, Long.toString(now)});
        while (items.size() > KEEP) items.remove(items.size() - 1);
        StringBuilder out = new StringBuilder();
        for (String[] entry : items) {
            if (out.length() > 0) out.append('\n');
            out.append(entry[0]).append('\t').append(entry[1]);
        }
        prefs(ctx).edit().putString(KEY, out.toString()).apply();
    }

    /** Newest first: {entry, time in ms}. */
    private static List<String[]> raw(Context ctx) {
        String saved = prefs(ctx).getString(KEY, "");
        List<String[]> items = new ArrayList<>();
        if (saved == null || saved.isEmpty()) return items;
        for (String line : saved.split("\n")) {
            if (line.isEmpty()) continue;
            int tab = line.indexOf('\t');
            items.add(tab < 0 ? new String[] {line, "0"} : new String[] {line.substring(0, tab), line.substring(tab + 1)});
        }
        return items;
    }

    /**
     * Up to max entries the menu can open, newest first. Apps no longer installed, Home itself, the excluded
     * packages (hidden_apps, the Live TV app), the current app or input and inputs the TV no longer lists are skipped.
     */
    static List<Item> items(Context ctx, int max, Collection<String> excluded, String current) {
        List<Item> out = new ArrayList<>();
        PackageManager pm = ctx.getPackageManager();
        List<TvInputInfo> inputs = Collections.emptyList();
        TvInputManager tim = (TvInputManager) ctx.getSystemService(Context.TV_INPUT_SERVICE);
        if (tim != null) {
            try {
                inputs = tim.getTvInputList();
            } catch (RuntimeException ignored) {
            }
        }
        for (String[] entry : raw(ctx)) {
            if (out.size() >= max) break;
            String key = entry[0];
            // What is on screen now is not a place to switch to: the two cards are the ones before it.
            if (key.equals(current)) continue;
            long when;
            try {
                when = Long.parseLong(entry[1]);
            } catch (NumberFormatException e) {
                when = 0;
            }
            if (key.startsWith("app:")) {
                String pkg = key.substring(4);
                if (pkg.equals(ctx.getPackageName()) || excluded.contains(pkg) || !launchable(ctx, pkg)) continue;
                try {
                    ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                    out.add(new Item(key, String.valueOf(info.loadLabel(pm)), info.loadBanner(pm), info.loadIcon(pm),
                            null, pkg, when));
                } catch (PackageManager.NameNotFoundException ignored) {
                }
            } else if (key.startsWith("input:")) {
                String id = key.substring(6);
                TvInputInfo port = null, device = null;
                for (TvInputInfo info : inputs) {
                    if (info.getId().equals(id)) port = info;
                    else if (id.equals(info.getParentId()) && info.isPassthroughInput() && device == null) device = info;
                }
                if (port == null) continue;
                CharSequence l = port.loadLabel(ctx);
                String portName = l == null ? id : l.toString();
                if (port.getType() == TvInputInfo.TYPE_HDMI && !portName.toUpperCase(Locale.ROOT).contains("HDMI")) {
                    portName = "HDMI " + portName;
                }
                CharSequence name = InputNames.tidy(port.loadCustomLabel(ctx));
                if (device != null) {
                    CharSequence own = InputNames.tidy(device.loadCustomLabel(ctx));
                    if (own == null || own.length() == 0) own = device.loadLabel(ctx);
                    if (own != null && own.length() > 0) name = own;
                }
                String label = name != null && name.length() > 0 ? name.toString() : portName;
                // The CEC device when there is one: switching to it also wakes it (a PS5 in rest mode).
                String target = "input:" + (device != null ? device.getId() : id);
                out.add(new Item(key, label, null, null, portName, target, when));
            }
        }
        return out;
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
