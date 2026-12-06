package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Remote buttons (remote_buttons_screen, local change): a drawing of the remote, moved around with the D-pad. Each
 * button shows what it does; OK picks a new action for a press or a long press, from the same targets app_keys
 * takes. Choices go to RemoteMap, on top of the theme, and the key helpers read them again at once. "Teach a button"
 * learns any other button from a real press. Navigation, Home, Back and volume stay locked.
 */
public final class RemoteButtonsActivity extends Activity {
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));   // locale
    }

    /** A drawn button: label, tap slot (keycode or "scan:N"), or null for a locked one. */
    private static final class Key {
        final String label;
        final String slot;
        final int lockReason;

        Key(String label, String slot) {
            this(label, slot, 0);
        }

        Key(String label, String slot, int lockReason) {
            this.label = label;
            this.slot = slot;
            this.lockReason = lockReason;
        }
    }

    private static Key locked(String label, int reason) {
        return new Key(label, null, reason);
    }

    /** The remote, top to bottom (Hisense Google TV remote as seen on the U7SG; anything else is taught). */
    private static final Key[][] REMOTE = {
            {locked("Power", R.string.remote_locked_system), new Key("Input", "178"),
                    locked("Mic", R.string.remote_locked_system)},
            {locked("D-pad · OK", R.string.remote_locked_nav)},
            {locked("Back", R.string.remote_locked_nav), locked("Home", R.string.remote_locked_nav),
                    new Key("Settings", "83")},
            {locked("Volume", R.string.remote_locked_volume), new Key("Mute", "164"),
                    new Key("Ch +", "166"), new Key("Ch −", "167")},
            {new Key("Live TV", "297"), new Key("Guide", "172"), new Key("Apps", "284")},
            {new Key("YouTube", "190"), new Key("Prime Video", "1503")},
            {new Key("App 1562", "1562"), new Key("App 1593", "1593")},
    };

    /** Keys a taught press can't take: they stay what they are, so the remote can always get out. */
    private static boolean lockedKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_HOME: case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_SEARCH:
            case KeyEvent.KEYCODE_VOICE_ASSIST: case KeyEvent.KEYCODE_ASSIST:
                return true;
            default:
                return false;
        }
    }

    private static final long TEACH_TIMEOUT_MS = 20_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private float density;
    private RemoteMap saved;
    /** slot -> target, as the helpers use them now (theme plus choices). */
    private Map<String, String> current = Collections.emptyMap();
    /** Labels and targets for the picker, in order. */
    private final List<String> pickLabels = new ArrayList<>();
    private final List<String> pickTargets = new ArrayList<>();
    private final Map<String, String> inputLabels = new LinkedHashMap<>();

    private LinearLayout remote;
    private TextView detailTitle, detailPress, detailHold, detailNote;
    private String focusedSlot;

    // Teaching: the button being learned, until its UP has been taken too.
    private boolean teaching;
    private String learned;
    private long lastEventTime = -1;
    private int lastAction = -1;
    private final Runnable teachTimeout = () -> stopTeaching(R.string.remote_teach_cancelled);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        density = getResources().getDisplayMetrics().density;
        buildTargets();
        setContentView(buildScreen());
        reload();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (teaching) stopTeaching(0);
    }

    @Override
    protected void onDestroy() {
        InputKeyService.learner = null;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    // ---- data

    private void reload() {
        saved = RemoteMap.load(this);
        current = RemoteMap.slots(Config.load(this).appKeys, KeyEvent::keyCodeFromString);
        drawRemote();
    }

    private void buildTargets() {
        add(getString(R.string.remote_target_normal), "");
        add(getString(R.string.remote_target_nothing), "ignore");
        add(getString(R.string.remote_target_quick_panel), getPackageName() + "/.QuickSettingsActivity");
        add(getString(R.string.remote_target_home), "home");
        add(getString(R.string.remote_target_back), "back");
        add(getString(R.string.remote_target_inputs), RemoteKeys.INPUTS);
        add(getString(R.string.remote_target_library), "library");
        add(getString(R.string.remote_target_mute), "mute");
        add(getString(R.string.remote_target_sleep), "sleep");
        add(getString(R.string.remote_target_screensaver), "screensaver");
        add(getString(R.string.remote_target_settings), "settings");
        add(getString(R.string.remote_target_network), "wifi");
        add(getString(R.string.remote_target_recents), "recents");
        TvInputManager tim = getSystemService(TvInputManager.class);
        if (tim != null) {
            try {
                for (TvInputInfo info : tim.getTvInputList()) {
                    if (info.getType() == TvInputInfo.TYPE_TUNER || info.getParentId() != null) continue;
                    CharSequence name = info.loadCustomLabel(this);
                    if (name == null || name.length() == 0) name = info.loadLabel(this);
                    String label = getString(R.string.remote_target_input, name);
                    inputLabels.put(info.getId(), label);
                    add(label, "input:" + info.getId());
                }
            } catch (RuntimeException ignored) {
                // no TV input service on this set
            }
        }
        PackageManager pm = getPackageManager();
        List<String[]> apps = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
                apps.add(new String[]{String.valueOf(ri.loadLabel(pm)), pkg});
            }
        }
        Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        for (String[] app : apps) add(getString(R.string.remote_target_app, app[0]), app[1]);
    }

    private void add(String label, String target) {
        pickLabels.add(label);
        pickTargets.add(target);
    }

    /** What a target does, in words. */
    private String describe(String target) {
        if (target == null || target.isEmpty()) return getString(R.string.remote_target_normal);
        int i = pickTargets.indexOf(target);
        if (i > 0) return pickLabels.get(i);
        if (target.startsWith("input:")) {
            String label = inputLabels.get(target.substring(6).trim());
            return label != null ? label : target.substring(target.lastIndexOf('/') + 1);
        }
        if (target.endsWith("/.QuickSettingsActivity")) return getString(R.string.remote_target_quick_panel);
        String pkg = target.contains("/") ? target.substring(0, target.indexOf('/')) : target;
        try {
            PackageManager pm = getPackageManager();
            return getString(R.string.remote_target_app, pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (PackageManager.NameNotFoundException e) {
            return target;
        }
    }

    // ---- screen

    private View buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(0xFF101419);
        root.setPadding(dp(56), dp(24), dp(56), dp(24));

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        remote = new LinearLayout(this);
        remote.setOrientation(LinearLayout.VERTICAL);
        remote.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable body = new GradientDrawable();
        body.setColor(0xFF1B2029);
        body.setCornerRadius(dp(36));
        body.setStroke(dp(1), 0x33FFFFFF);
        remote.setBackground(body);
        scroll.addView(remote, new ScrollView.LayoutParams(dp(400), -2));
        root.addView(scroll, new LinearLayout.LayoutParams(dp(420), -1));

        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(dp(48), dp(8), 0, 0);
        TextView title = text(getString(R.string.remote_buttons), 34, 0xFFFFFFFF);
        side.addView(title);
        TextView help = text(getString(R.string.remote_buttons_help), 16, 0xB3FFFFFF);
        help.setPadding(0, dp(8), 0, dp(28));
        side.addView(help);
        detailTitle = text("", 26, 0xFFFFFFFF);
        detailTitle.setTypeface(Typeface.DEFAULT_BOLD);
        side.addView(detailTitle);
        detailPress = text("", 19, 0xE6FFFFFF);
        detailPress.setPadding(0, dp(14), 0, 0);
        side.addView(detailPress);
        detailHold = text("", 19, 0xE6FFFFFF);
        detailHold.setPadding(0, dp(6), 0, 0);
        side.addView(detailHold);
        detailNote = text("", 15, 0x99FFFFFF);
        detailNote.setPadding(0, dp(14), 0, 0);
        side.addView(detailNote);
        root.addView(side, new LinearLayout.LayoutParams(0, -1, 1));
        return root;
    }

    private TextView text(String value, float sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    private void drawRemote() {
        String keep = focusedSlot;
        remote.removeAllViews();
        View focus = null;
        java.util.Set<String> drawn = new java.util.HashSet<>();
        for (Key[] row : REMOTE) {
            LinearLayout line = row();
            for (Key key : row) {
                View tile = tile(key);
                line.addView(tile, cell());
                if (key.slot != null) drawn.add(key.slot);
                if (key.slot != null && key.slot.equals(keep)) focus = tile;
            }
            remote.addView(line);
        }
        // Taught buttons, and any the theme maps that the drawing doesn't have.
        List<String> others = new ArrayList<>(saved.names.keySet());
        for (String slot : current.keySet()) {
            String tap = slot.replaceFirst("^(hold|front):", "");
            if (!drawn.contains(tap) && !others.contains(tap)) others.add(tap);
        }
        others.removeAll(drawn);
        if (!others.isEmpty()) {
            TextView header = text(getString(R.string.remote_other_buttons), 14, 0x99FFFFFF);
            header.setPadding(dp(8), dp(10), 0, dp(2));
            remote.addView(header);
            LinearLayout line = null;
            for (int i = 0; i < others.size(); i++) {
                if (i % 3 == 0) {
                    line = row();
                    remote.addView(line);
                }
                String slot = others.get(i);
                View tile = tile(new Key(nameOf(slot), slot));
                line.addView(tile, cell());
                if (slot.equals(keep)) focus = tile;
            }
            for (int pad = others.size() % 3; pad != 0 && pad < 3; pad++) {
                line.addView(new View(this), cell());
            }
        }
        TextView teach = text(getString(R.string.remote_teach), 18, 0xFFFFFFFF);
        teach.setGravity(Gravity.CENTER);
        teach.setFocusable(true);
        teach.setClickable(true);
        teach.setBackground(tileBackground(false));
        teach.setOnClickListener(v -> startTeaching());
        teach.setOnFocusChangeListener((v, has) -> {
            if (!has) return;
            focusedSlot = null;
            detailTitle.setText(R.string.remote_teach);
            detailPress.setText(R.string.remote_teach_help);
            detailHold.setText("");
            detailNote.setText("");
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(46));
        lp.topMargin = dp(10);
        remote.addView(teach, lp);
        if (focus == null) focus = firstFree();
        if (focus != null) focus.requestFocus();
        // Start scrolled to the top, so the first row is never cut off; focus moves scroll it as needed.
        if (remote.getParent() instanceof ScrollView && keep == null) {
            ScrollView scroll = (ScrollView) remote.getParent();
            scroll.post(() -> scroll.scrollTo(0, 0));
        }
    }

    private View firstFree() {
        for (int r = 0; r < remote.getChildCount(); r++) {
            View line = remote.getChildAt(r);
            if (!(line instanceof LinearLayout)) continue;
            LinearLayout l = (LinearLayout) line;
            for (int c = 0; c < l.getChildCount(); c++) {
                Object tag = l.getChildAt(c).getTag();
                if (tag instanceof Key && ((Key) tag).slot != null) return l.getChildAt(c);
            }
        }
        return null;
    }

    private LinearLayout.LayoutParams cell() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(50), 1);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        return lp;
    }

    private LinearLayout row() {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_HORIZONTAL);
        return line;
    }

    private String nameOf(String slot) {
        String name = saved.names.get(slot);
        if (name != null) return name;
        for (Key[] row : REMOTE) for (Key key : row) if (slot.equals(key.slot)) return key.label;
        return getString(R.string.remote_button_n, slot.replace("scan:", "#"));
    }

    private StateListDrawable tileBackground(boolean lockedTile) {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(0xF5FFFFFF);
        focused.setCornerRadius(dp(16));
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(lockedTile ? 0x14FFFFFF : 0x2EFFFFFF);
        normal.setCornerRadius(dp(16));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    private View tile(Key key) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setTag(key);
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setBackground(tileBackground(key.slot == null));
        tile.setPadding(dp(4), dp(4), dp(4), dp(4));
        TextView name = text(key.label, 15, key.slot == null ? 0x80FFFFFF : 0xFFFFFFFF);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setDuplicateParentStateEnabled(true);
        tile.addView(name);
        TextView what = text(key.slot == null ? "🔒" : shortly(key.slot), 11, 0xB3FFFFFF);
        what.setGravity(Gravity.CENTER);
        what.setSingleLine(true);
        what.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tile.addView(what);
        tile.setOnFocusChangeListener((v, has) -> {
            int dark = 0xFF101419;
            name.setTextColor(has ? dark : key.slot == null ? 0x80FFFFFF : 0xFFFFFFFF);
            what.setTextColor(has ? 0xB3101419 : 0xB3FFFFFF);
            if (has) showDetails(key);
        });
        tile.setOnClickListener(v -> {
            if (key.slot == null) {
                Toast.makeText(this, key.lockReason, Toast.LENGTH_SHORT).show();
            } else {
                openButton(key.slot);
            }
        });
        return tile;
    }

    /** What a button's tap does, short enough for its tile. */
    private String shortly(String slot) {
        String tap = current.get(slot);
        String hold = current.get("hold:" + slot);
        String text = tap == null ? getString(R.string.remote_target_normal_short) : describe(tap);
        int colon = text.indexOf(": ");
        if (colon > 0 && colon < 8) text = text.substring(colon + 2);   // "App: YouTube" -> "YouTube"
        return hold != null ? text + " · ⏱" : text;
    }

    private void showDetails(Key key) {
        focusedSlot = key.slot;
        detailTitle.setText(key.slot == null ? key.label : nameOf(key.slot));
        if (key.slot == null) {
            detailPress.setText(key.lockReason);
            detailHold.setText("");
            detailNote.setText("");
            return;
        }
        detailPress.setText(getString(R.string.remote_press, describe(current.get(key.slot))));
        String hold = current.get("hold:" + key.slot);
        detailHold.setText(getString(R.string.remote_hold, hold == null
                ? getString(R.string.remote_hold_none) : describe(hold)));
        boolean mine = saved.chosen.containsKey(key.slot) || saved.chosen.containsKey("hold:" + key.slot);
        detailNote.setText(mine ? R.string.remote_set_here : R.string.remote_from_theme);
    }

    // ---- editing

    private void openButton(String slot) {
        List<String> options = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        options.add(getString(R.string.remote_press, describe(current.get(slot))));
        actions.add(() -> pick(slot, getString(R.string.remote_pick_press, nameOf(slot))));
        String hold = current.get("hold:" + slot);
        options.add(getString(R.string.remote_hold, hold == null ? getString(R.string.remote_hold_none) : describe(hold)));
        actions.add(() -> pick("hold:" + slot, getString(R.string.remote_pick_hold, nameOf(slot))));
        if (saved.chosen.containsKey(slot) || saved.chosen.containsKey("hold:" + slot)
                || saved.chosen.containsKey("front:" + slot)) {
            options.add(getString(R.string.remote_reset));
            actions.add(() -> {
                saved.chosen.remove(slot);
                saved.chosen.remove("hold:" + slot);
                saved.chosen.remove("front:" + slot);
                commit();
            });
        }
        if (saved.names.containsKey(slot)) {
            options.add(getString(R.string.remote_forget));
            actions.add(() -> {
                saved.names.remove(slot);
                saved.chosen.remove(slot);
                saved.chosen.remove("hold:" + slot);
                saved.chosen.remove("front:" + slot);
                focusedSlot = null;
                commit();
            });
        }
        new AlertDialog.Builder(this)
                .setTitle(nameOf(slot))
                .setItems(options.toArray(new CharSequence[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    private void pick(String slot, String title) {
        String now = current.get(slot);
        int checked = pickTargets.indexOf(now == null ? "" : now);
        List<String> labels = new ArrayList<>(pickLabels);
        List<String> targets = new ArrayList<>(pickTargets);
        if (slot.startsWith("hold:")) labels.set(0, getString(R.string.remote_hold_none));
        if (now != null && checked < 0) {
            // A theme target the list doesn't offer (an activity, an action:...): keep it choosable as it is.
            labels.add(1, describe(now));
            targets.add(1, now);
            checked = 1;
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels.toArray(new CharSequence[0]), checked, (d, which) -> {
                    d.dismiss();
                    String target = targets.get(which);
                    saved.chosen.put(slot, target);
                    // A theme's "front:" alternative belonged to the old target; it would surprise on the new one.
                    if (!slot.startsWith("hold:") && current.containsKey("front:" + slot)) {
                        saved.chosen.put("front:" + slot, "");
                    }
                    commit();
                })
                .show();
    }

    /** Saves, tells Home and the key helpers, and redraws. */
    private void commit() {
        if (!saved.save(this)) {
            Toast.makeText(this, R.string.remote_save_failed, Toast.LENGTH_LONG).show();
            return;
        }
        SharedPreferences choices = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE);
        choices.edit().putLong(Config.SETTINGS_REVISION_KEY, choices.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
        InputKeyService input = InputKeyService.running;
        if (input != null) input.reloadKeys();
        HomeKeyService home = HomeKeyService.running;
        if (home != null) home.reloadKeys();
        reload();
        Toast.makeText(this, R.string.remote_saved, Toast.LENGTH_SHORT).show();
    }

    // ---- teaching

    private void startTeaching() {
        teaching = true;
        learned = null;
        InputKeyService.learner = this::learn;
        detailTitle.setText(R.string.remote_teach);
        detailPress.setText(R.string.remote_teach_now);
        detailHold.setText("");
        detailNote.setText(R.string.remote_teach_back);
        handler.removeCallbacks(teachTimeout);
        handler.postDelayed(teachTimeout, TEACH_TIMEOUT_MS);
    }

    private void stopTeaching(int message) {
        teaching = false;
        learned = null;
        InputKeyService.learner = null;
        handler.removeCallbacks(teachTimeout);
        if (message != 0) handler.post(() -> {
            detailPress.setText(message);
            detailNote.setText("");
        });
    }

    /**
     * A key while teaching, from a key helper (any thread it calls on) or from this window. True consumes it. Both
     * helpers ask about the same event, so a repeat of the last one is consumed without counting twice.
     */
    private synchronized boolean learn(KeyEvent event) {
        if (!teaching) return false;
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_VOLUME_UP
                || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_POWER) {
            return false;   // these keep working while the screen waits
        }
        if (event.getEventTime() == lastEventTime && event.getAction() == lastAction) return true;
        lastEventTime = event.getEventTime();
        lastAction = event.getAction();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() != 0 || learned != null) return true;
            if (code == KeyEvent.KEYCODE_BACK) {
                learned = "";
                return true;
            }
            if (lockedKey(code)) {
                handler.post(() -> Toast.makeText(this, R.string.remote_locked_nav, Toast.LENGTH_SHORT).show());
                return true;
            }
            String slot = RemoteMap.slotFor(code, event.getScanCode());
            learned = slot == null ? "" : slot;
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP && learned != null) {
            // Taken through its UP, so the old mapping doesn't run on the release.
            String slot = learned;
            stopTeaching(slot.isEmpty() ? R.string.remote_teach_cancelled : 0);
            if (!slot.isEmpty()) handler.post(() -> taught(slot));
        }
        return true;
    }

    private void taught(String slot) {
        boolean drawnAlready = false;
        for (Key[] row : REMOTE) for (Key key : row) if (slot.equals(key.slot)) drawnAlready = true;
        if (!drawnAlready && !saved.names.containsKey(slot)) {
            saved.names.put(slot, getString(R.string.remote_button_n, slot.replace("scan:", "#")));
            saved.save(this);
        }
        focusedSlot = slot;
        reload();
        openButton(slot);
    }

    /** Without a key helper running, keys reach this window only; teaching still works for the ones that do. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (teaching && learn(event)) return true;
        return super.dispatchKeyEvent(event);
    }
}
