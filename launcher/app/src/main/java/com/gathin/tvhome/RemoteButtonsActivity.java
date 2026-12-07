package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Remote buttons (remote_buttons_screen, local change): a drawing of the remote, laid out like the real one and moved
 * around with the D-pad. OK on a button picks a new action for a press or a long press, from the same targets
 * app_keys takes; a button whose key isn't known yet is learned from one real press; and any button can be moved, so
 * the drawing can be made to match another remote. Choices, learned keys and the layout go to RemoteMap, on top of
 * the theme, and the key helpers read them again at once. Navigation, Home, Back and volume stay locked.
 */
public final class RemoteButtonsActivity extends Activity {
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));   // locale
    }

    private static final int NORMAL = 0, TALL = 1, DPAD = 2;

    /** A drawn button. slot null: its key isn't known until it is learned. lockReason != 0: it can only be moved. */
    private static final class Key {
        final String id, glyph, name, slot;
        final int lockReason, shape;
        final boolean light;

        Key(String id, String glyph, String name, String slot, int lockReason, int shape, boolean light) {
            this.id = id;
            this.glyph = glyph;
            this.name = name;
            this.slot = slot;
            this.lockReason = lockReason;
            this.shape = shape;
            this.light = light;
        }
    }

    private static final Map<String, Key> BUILT_IN = new LinkedHashMap<>();

    private static void key(String id, String glyph, String name, String slot, int lock, int shape, boolean light) {
        BUILT_IN.put(id, new Key(id, glyph, name, slot, lock, shape, light));
    }

    static {
        // The Hisense U7SG (Google TV) remote. Keys seen on this TV are filled in; the rest are learned on first use.
        key("power", "Power", "Power", null, R.string.remote_locked_system, NORMAL, false);
        key("input", "⇥", "Input", "178", 0, NORMAL, false);
        key("netflix", "NETFLIX", "Netflix", null, 0, NORMAL, true);
        key("youtube", "YouTube", "YouTube", "190", 0, NORMAL, true);
        key("prime", "prime", "Prime Video", "1503", 0, NORMAL, true);
        key("disney", "Disney+", "Disney+", null, 0, NORMAL, true);
        key("kid", "KiD", "KiD", null, 0, NORMAL, true);
        key("star", "★", "Star", null, 0, NORMAL, true);
        key("profile", "👤", "Profile", null, 0, NORMAL, false);
        key("mic", "🎤", "Mic", null, R.string.remote_locked_system, NORMAL, true);
        key("settings", "⚙", "Settings", "83", 0, NORMAL, false);
        key("dpad", "OK", "D-pad and OK", null, R.string.remote_locked_nav, DPAD, false);
        key("back", "←", "Back", null, R.string.remote_locked_nav, NORMAL, false);
        key("home", "⌂", "Home", null, R.string.remote_locked_nav, NORMAL, true);
        key("livetv", "📺", "Live TV", "297", 0, NORMAL, false);
        key("vol", "VOL", "Volume", null, R.string.remote_locked_volume, TALL, false);
        key("freetv", "Free TV", "Free TV", null, 0, NORMAL, true);
        key("chup", "CH ⌃", "Channel up", "166", 0, NORMAL, false);
        key("chdown", "CH ⌄", "Channel down", "167", 0, NORMAL, false);
        key("menu", "MENU", "Menu", null, 0, NORMAL, false);
        key("num", "123", "123", null, 0, NORMAL, false);
        key("mute", "🔇", "Mute", "164", 0, NORMAL, false);
    }

    private static final String DEFAULT_LAYOUT = "power,input;netflix,youtube,prime;disney,kid,star;"
            + "profile,mic,settings;dpad;back,home,livetv;vol,freetv,chup+chdown;menu,num,mute";

    /** A taught button's id. */
    private static final String TAUGHT = "k:";
    private static final int MAX_PER_ROW = 4;

    /** Keys a taught press can't take: they stay what they are, so the remote can always get out. */
    private static boolean lockedKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SEARCH: case KeyEvent.KEYCODE_VOICE_ASSIST: case KeyEvent.KEYCODE_ASSIST:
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
    private final List<String> pickLabels = new ArrayList<>();
    private final List<String> pickTargets = new ArrayList<>();
    private final Map<String, String> inputLabels = new LinkedHashMap<>();

    private LinearLayout remote, others, sideActions;
    private ScrollView remoteScroll;
    private TextView detailTitle, detailPress, detailHold, detailNote;
    private String focusedId;
    private final Map<String, View> tiles = new LinkedHashMap<>();

    // Rearranging: the cell being moved ("a" or "a+b"), and the rows being edited.
    private String moving;
    /** The key whose DOWN ended a move; its UP is swallowed so it doesn't click the button under it. */
    private int swallowUp = -1;
    private List<List<String>> rows;

    // Teaching: the button being learned, until its UP has been taken too.
    private boolean teaching;
    /** The drawn button the next press is learned for; null for a new button. */
    private String teachFor;
    private String learnedSlot;
    private long lastEventTime = -1;
    private int lastAction = -1;
    private final Runnable teachTimeout = () -> stopTeaching(R.string.remote_teach_cancelled);
    /**
     * Unhooks the helpers a moment after teaching ends. Not at once: both helpers see every key, and the second one
     * gets the learned button's UP after the first ended teaching; unhooked, it would open the button's old target.
     */
    private final Runnable unhook = () -> {
        if (!teaching) InputKeyService.learner = null;
    };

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
        if (moving != null) finishMove();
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
        rows = layoutRows();
        draw();
    }

    /** The saved layout, or the built-in one; unknown buttons are dropped and missing built-in ones appended. */
    private List<List<String>> layoutRows() {
        List<List<String>> parsed = RemoteMap.rows(saved.layout != null ? saved.layout : DEFAULT_LAYOUT);
        Set<String> seen = new HashSet<>();
        List<List<String>> result = new ArrayList<>();
        for (List<String> row : parsed) {
            List<String> cells = new ArrayList<>();
            for (String cell : row) {
                List<String> ids = new ArrayList<>();
                for (String id : cell.split("\\+")) if (keyFor(id) != null && seen.add(id)) ids.add(id);
                if (!ids.isEmpty()) cells.add(String.join("+", ids));
            }
            if (!cells.isEmpty()) result.add(cells);
        }
        for (String id : BUILT_IN.keySet()) {
            if (!seen.contains(id)) result.add(new ArrayList<>(Collections.singletonList(id)));
        }
        return result;
    }

    /** A built-in button with its learned key, or a taught one; null for an id that is neither. */
    private Key keyFor(String id) {
        Key key = BUILT_IN.get(id);
        if (key != null) {
            String learned = saved.learned.get(id);
            if (learned == null) return key;
            return new Key(id, key.glyph, key.name, learned.isEmpty() ? null : learned, key.lockReason, key.shape, key.light);
        }
        if (!id.startsWith(TAUGHT)) return null;
        String slot = id.substring(TAUGHT.length());
        String name = saved.names.get(slot);
        if (name == null && !current.containsKey(slot) && !current.containsKey("hold:" + slot)) return null;
        String label = name != null ? name : getString(R.string.remote_button_n, slot.replace("scan:", "#"));
        return new Key(id, label, label, slot, 0, NORMAL, false);
    }

    /** The drawn button that has this key, if any. */
    private String idForSlot(String slot) {
        for (List<String> row : rows) for (String cell : row) for (String id : cell.split("\\+")) {
            Key key = keyFor(id);
            if (key != null && slot.equals(key.slot)) return id;
        }
        return null;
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
        add(getString(R.string.remote_target_play_pause), "play_pause");
        add(getString(R.string.remote_target_next), "next");
        add(getString(R.string.remote_target_previous), "previous");
        add(getString(R.string.remote_target_fast_forward), "fast_forward");
        add(getString(R.string.remote_target_rewind), "rewind");
        add(getString(R.string.remote_target_stop), "stop");
        add(getString(R.string.remote_target_volume_up), "volume_up");
        add(getString(R.string.remote_target_volume_down), "volume_down");
        add(getString(R.string.remote_target_sleep), "sleep");
        add(getString(R.string.remote_target_screensaver), "screensaver");
        add(getString(R.string.remote_target_settings), "settings");
        add(getString(R.string.remote_target_network), "wifi");
        add(getString(R.string.remote_target_recents), "recents");
        if (Config.recentItems > 0) add(getString(R.string.remote_target_recent_menu), "recent_menu");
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
        Set<String> seen = new HashSet<>();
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

    /** A tile's caption: what a press does, short. */
    private String caption(Key key) {
        if (key.lockReason != 0) return "";
        if (key.slot == null) return getString(R.string.remote_not_learned_short);
        String tap = current.get(key.slot);
        String text = tap == null ? getString(R.string.remote_target_normal_short) : describe(tap);
        int colon = text.indexOf(": ");
        if (colon > 0 && colon < 8) text = text.substring(colon + 2);   // "App: YouTube" -> "YouTube"
        return current.containsKey("hold:" + key.slot) ? text + " ⏱" : text;
    }

    // ---- screen

    private View buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(0xFF101419);
        root.setPadding(dp(56), dp(12), dp(48), dp(12));

        remoteScroll = new ScrollView(this);
        remoteScroll.setClipToPadding(false);
        remoteScroll.setVerticalScrollBarEnabled(false);
        remote = new LinearLayout(this);
        remote.setOrientation(LinearLayout.VERTICAL);
        remote.setPadding(dp(10), dp(12), dp(10), dp(12));
        GradientDrawable body = new GradientDrawable();
        body.setColor(0xFF3A3F47);
        body.setCornerRadius(dp(28));
        body.setStroke(dp(1), 0x40FFFFFF);
        remote.setBackground(body);
        remoteScroll.addView(remote, new ScrollView.LayoutParams(dp(270), -2));
        root.addView(remoteScroll, new LinearLayout.LayoutParams(dp(290), -1));

        ScrollView sideScroll = new ScrollView(this);
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(dp(44), dp(10), 0, dp(10));
        side.addView(text(getString(R.string.remote_buttons), 30, 0xFFFFFFFF));
        TextView help = text(getString(R.string.remote_buttons_help), 15, 0xB3FFFFFF);
        help.setPadding(0, dp(6), 0, dp(20));
        side.addView(help);
        detailTitle = text("", 24, 0xFFFFFFFF);
        detailTitle.setTypeface(Typeface.DEFAULT_BOLD);
        side.addView(detailTitle);
        detailPress = text("", 18, 0xE6FFFFFF);
        detailPress.setPadding(0, dp(10), 0, 0);
        side.addView(detailPress);
        detailHold = text("", 18, 0xE6FFFFFF);
        detailHold.setPadding(0, dp(4), 0, 0);
        side.addView(detailHold);
        detailNote = text("", 14, 0x99FFFFFF);
        detailNote.setPadding(0, dp(10), 0, dp(18));
        side.addView(detailNote);
        sideActions = new LinearLayout(this);
        sideActions.setOrientation(LinearLayout.HORIZONTAL);
        side.addView(sideActions);
        others = new LinearLayout(this);
        others.setOrientation(LinearLayout.VERTICAL);
        side.addView(others);
        sideScroll.addView(side, new ScrollView.LayoutParams(-1, -2));
        root.addView(sideScroll, new LinearLayout.LayoutParams(0, -1, 1));
        return root;
    }

    private TextView text(String value, float sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    private void draw() {
        String keep = focusedId;
        remote.removeAllViews();
        tiles.clear();
        Set<String> drawn = new HashSet<>();
        for (List<String> row : rows) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER);
            for (String cell : row) {
                LinearLayout column = new LinearLayout(this);
                column.setOrientation(LinearLayout.VERTICAL);
                column.setGravity(Gravity.CENTER_HORIZONTAL);
                for (String id : cell.split("\\+")) {
                    Key key = keyFor(id);
                    if (key == null) continue;
                    drawn.add(id);
                    column.addView(tile(key, cell));
                }
                line.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(2);
            remote.addView(line, lp);
        }

        sideActions.removeAllViews();
        sideActions.addView(action(R.string.remote_teach, this::teachNew));
        if (saved.layout != null) sideActions.addView(action(R.string.remote_reset_layout, this::resetLayout));

        // Taught buttons, and any the theme maps that no drawn button has.
        others.removeAllViews();
        List<String> extra = new ArrayList<>();
        for (String slot : saved.names.keySet()) extra.add(TAUGHT + slot);
        for (String slot : current.keySet()) {
            String tap = slot.replaceFirst("^(hold|front):", "");
            if (!extra.contains(TAUGHT + tap)) extra.add(TAUGHT + tap);
        }
        List<String> shown = new ArrayList<>();
        for (String id : extra) {
            Key key = keyFor(id);
            if (key == null || drawn.contains(id) || idForSlot(key.slot) != null) continue;
            shown.add(id);
        }
        if (!shown.isEmpty()) {
            TextView header = text(getString(R.string.remote_other_buttons), 14, 0x99FFFFFF);
            header.setPadding(0, dp(18), 0, dp(4));
            others.addView(header);
            LinearLayout line = null;
            for (int i = 0; i < shown.size(); i++) {
                if (i % 4 == 0) {
                    line = new LinearLayout(this);
                    line.setOrientation(LinearLayout.HORIZONTAL);
                    others.addView(line);
                }
                LinearLayout column = new LinearLayout(this);
                column.setOrientation(LinearLayout.VERTICAL);
                column.setGravity(Gravity.CENTER_HORIZONTAL);
                column.addView(tile(keyFor(shown.get(i)), null));
                line.addView(column, new LinearLayout.LayoutParams(dp(88), -2));
            }
        }

        View focus = keep != null ? tiles.get(keep) : null;
        if (focus == null) focus = firstEditable();
        if (focus != null) focus.requestFocus();
        if (keep == null) remoteScroll.post(() -> remoteScroll.scrollTo(0, 0));
    }

    private View firstEditable() {
        for (Map.Entry<String, View> tile : tiles.entrySet()) {
            Key key = keyFor(tile.getKey());
            if (key != null && key.lockReason == 0) return tile.getValue();
        }
        return tiles.isEmpty() ? null : tiles.values().iterator().next();
    }

    private TextView action(int label, Runnable run) {
        TextView view = text(getString(label), 16, 0xFFFFFFFF);
        view.setGravity(Gravity.CENTER);
        view.setFocusable(true);
        view.setClickable(true);
        view.setPadding(dp(18), 0, dp(18), 0);
        view.setBackground(pill(0x2EFFFFFF, 0xF5FFFFFF, dp(20)));
        view.setOnFocusChangeListener((v, has) -> view.setTextColor(has ? 0xFF101419 : 0xFFFFFFFF));
        view.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
        lp.setMarginEnd(dp(10));
        view.setLayoutParams(lp);
        return view;
    }

    private android.graphics.drawable.StateListDrawable pill(int normal, int focused, int radius) {
        GradientDrawable on = new GradientDrawable();
        on.setColor(focused);
        on.setCornerRadius(radius);
        GradientDrawable off = new GradientDrawable();
        off.setColor(normal);
        off.setCornerRadius(radius);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, on);
        states.addState(new int[]{}, off);
        return states;
    }

    /** One drawn button and its caption. cell: the layout cell it belongs to, or null for Other buttons. */
    private View tile(Key key, String cell) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView button = text(key.glyph, key.shape == DPAD ? 18 : 12, 0xFFFFFFFF);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(key.shape != TALL);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setFocusable(true);
        button.setClickable(true);
        int width, height, radius;
        int base = key.light ? 0xFFE9E9EA : 0xFF25282D;
        if (key.shape == DPAD) {
            width = height = dp(92);
            radius = dp(46);
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setColor(0xFF25282D);
            ring.setStroke(dp(18), 0xFFB9BDC3);
            base = 0;
            button.setBackground(ring);
        } else {
            width = dp(60);
            height = key.shape == TALL ? dp(70) : dp(32);
            radius = dp(16);
        }
        boolean isMoving = cell != null && cell.equals(moving);
        int focusColor = 0xFF4DA3FF;
        if (key.shape != DPAD) {
            GradientDrawable off = new GradientDrawable();
            off.setColor(base);
            off.setCornerRadius(radius);
            if (isMoving) off.setStroke(dp(3), 0xFFFFB13B);
            GradientDrawable on = new GradientDrawable();
            on.setColor(focusColor);
            on.setCornerRadius(radius);
            if (isMoving) on.setStroke(dp(3), 0xFFFFB13B);
            android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
            states.addState(new int[]{android.R.attr.state_focused}, on);
            states.addState(new int[]{}, off);
            button.setBackground(states);
        }
        int textColor = key.light ? 0xFF15171A : 0xFFFFFFFF;
        if (key.lockReason != 0 && key.shape != DPAD) textColor = key.light ? 0xFF6B6E73 : 0xFF9A9EA5;
        final int restColor = textColor;
        button.setTextColor(restColor);
        box.addView(button, new LinearLayout.LayoutParams(width, height));

        TextView under = text(caption(key), 9, 0xB3FFFFFF);
        under.setGravity(Gravity.CENTER);
        under.setSingleLine(true);
        under.setEllipsize(TextUtils.TruncateAt.END);
        if (key.shape == DPAD) under.setVisibility(View.GONE);
        box.addView(under, new LinearLayout.LayoutParams(dp(78), -2));

        button.setOnFocusChangeListener((v, has) -> {
            button.setTextColor(has ? 0xFFFFFFFF : restColor);
            if (key.shape == DPAD) {
                GradientDrawable ring = (GradientDrawable) button.getBackground();
                ring.setStroke(dp(18), has ? focusColor : 0xFFB9BDC3);
            }
            if (has) showDetails(key);
        });
        button.setOnClickListener(v -> openButton(key, cell));
        tiles.put(key.id, button);
        return box;
    }

    private void showDetails(Key key) {
        focusedId = key.id;
        detailTitle.setText(key.name);
        if (moving != null) {
            detailPress.setText(R.string.remote_move_help);
            detailHold.setText("");
            detailNote.setText("");
            return;
        }
        if (key.lockReason != 0) {
            detailPress.setText(key.lockReason);
            detailHold.setText("");
            detailNote.setText(R.string.remote_move_hint);
            return;
        }
        if (key.slot == null) {
            detailPress.setText(R.string.remote_not_learned);
            detailHold.setText("");
            detailNote.setText("");
            return;
        }
        detailPress.setText(getString(R.string.remote_press, describe(current.get(key.slot))));
        String hold = current.get("hold:" + key.slot);
        detailHold.setText(getString(R.string.remote_hold, hold == null
                ? getString(R.string.remote_hold_none) : describe(hold)));
        boolean mine = saved.chosen.containsKey(key.slot) || saved.chosen.containsKey("hold:" + key.slot);
        detailNote.setText(getString(R.string.remote_key_code, codeText(key.slot)) + " · "
                + getString(mine ? R.string.remote_set_here : R.string.remote_from_theme));
    }

    /** "1562 (KEYCODE_PROG_RED)" for a keycode Android names, "1562" for a vendor one, "scan 490" for a scancode. */
    private static String codeText(String slot) {
        if (slot.startsWith("scan:")) return "scan " + slot.substring(5);
        try {
            String name = KeyEvent.keyCodeToString(Integer.parseInt(slot));
            return name.startsWith("KEYCODE_") ? slot + " (" + name.substring(8) + ")" : slot;
        } catch (NumberFormatException e) {
            return slot;
        }
    }

    // ---- editing

    private void openButton(Key key, String cell) {
        if (moving != null) {
            finishMove();
            return;
        }
        List<String> options = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        String slot = key.slot;
        if (key.lockReason == 0 && slot == null) {
            options.add(getString(R.string.remote_learn));
            actions.add(() -> startTeaching(key.id));
        }
        if (key.lockReason == 0 && slot != null) {
            options.add(getString(R.string.remote_press, describe(current.get(slot))));
            actions.add(() -> pick(slot, getString(R.string.remote_pick_press, key.name)));
            String hold = current.get("hold:" + slot);
            options.add(getString(R.string.remote_hold, hold == null ? getString(R.string.remote_hold_none) : describe(hold)));
            actions.add(() -> pick("hold:" + slot, getString(R.string.remote_pick_hold, key.name)));
        }
        options.add(getString(R.string.remote_move));
        actions.add(() -> startMove(key.id, cell));
        if (key.lockReason == 0 && slot != null && BUILT_IN.containsKey(key.id)) {
            options.add(getString(R.string.remote_learn_again));
            actions.add(() -> startTeaching(key.id));
        }
        if (slot != null && (saved.chosen.containsKey(slot) || saved.chosen.containsKey("hold:" + slot)
                || saved.chosen.containsKey("front:" + slot))) {
            options.add(getString(R.string.remote_reset));
            actions.add(() -> {
                clearChoices(slot);
                commit();
            });
        }
        if (key.id.startsWith(TAUGHT) && saved.names.containsKey(slot)) {
            options.add(getString(R.string.remote_forget));
            actions.add(() -> {
                saved.names.remove(slot);
                clearChoices(slot);
                removeFromLayout(key.id);
                focusedId = null;
                commit();
            });
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(key.name)
                .setItems(options.toArray(new CharSequence[0]), (d, which) -> actions.get(which).run());
        dialog.show();
    }

    private void clearChoices(String slot) {
        saved.chosen.remove(slot);
        saved.chosen.remove("hold:" + slot);
        saved.chosen.remove("front:" + slot);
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
                    saved.chosen.put(slot, targets.get(which));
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
    }

    // ---- rearranging

    private void startMove(String id, String cell) {
        if (cell == null) {
            // From Other buttons: it joins the bottom row of the drawing (or a new row), then moves from there.
            List<String> last = rows.get(rows.size() - 1);
            if (last.size() >= MAX_PER_ROW) {
                last = new ArrayList<>();
                rows.add(last);
            }
            last.add(id);
            cell = id;
        }
        moving = cell;
        focusedId = id;
        draw();
        detailPress.setText(R.string.remote_move_help);
        detailHold.setText("");
        detailNote.setText("");
    }

    private void moveBy(int dRow, int dCol) {
        int r = -1, c = -1;
        for (int i = 0; i < rows.size() && r < 0; i++) {
            int j = rows.get(i).indexOf(moving);
            if (j >= 0) {
                r = i;
                c = j;
            }
        }
        if (r < 0) return;
        List<String> row = rows.get(r);
        if (dCol != 0) {
            int to = c + dCol;
            if (to < 0 || to >= row.size()) return;
            Collections.swap(row, c, to);
        } else {
            row.remove(c);
            int target = r + dRow;
            if (row.isEmpty()) {
                rows.remove(r);
                if (dRow > 0) target--;
            }
            if (target < 0) {
                rows.add(0, new ArrayList<>());
                target = 0;
            } else if (target >= rows.size()) {
                rows.add(new ArrayList<>());
                target = rows.size() - 1;
            } else if (rows.get(target).size() >= MAX_PER_ROW) {
                // A full row: a new row of its own just past it, so the button never vanishes.
                rows.add(dRow > 0 ? target + 1 : target, new ArrayList<>());
                if (dRow > 0) target++;
            }
            List<String> into = rows.get(target);
            into.add(Math.min(c, into.size()), moving);
        }
        draw();
    }

    private void finishMove() {
        moving = null;
        saved.layout = RemoteMap.layout(rows);
        if (saved.layout.equals(DEFAULT_LAYOUT)) saved.layout = null;
        saved.save(this);
        draw();
        detailNote.setText(R.string.remote_saved);
    }

    private void removeFromLayout(String id) {
        for (List<String> row : rows) {
            for (int i = row.size() - 1; i >= 0; i--) {
                List<String> ids = new ArrayList<>(java.util.Arrays.asList(row.get(i).split("\\+")));
                if (!ids.remove(id)) continue;
                if (ids.isEmpty()) row.remove(i);
                else row.set(i, String.join("+", ids));
            }
        }
        rows.removeIf(List::isEmpty);
        saved.layout = RemoteMap.layout(rows);
        if (saved.layout.equals(DEFAULT_LAYOUT)) saved.layout = null;
    }

    private void resetLayout() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.remote_reset_layout)
                .setMessage(R.string.remote_reset_layout_message)
                .setPositiveButton(R.string.remote_reset_layout, (d, w) -> {
                    saved.layout = null;
                    saved.save(this);
                    focusedId = null;
                    reload();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---- teaching

    private void teachNew() {
        startTeaching(null);
    }

    private void startTeaching(String forId) {
        teaching = true;
        teachFor = forId;
        learnedSlot = null;
        handler.removeCallbacks(unhook);
        InputKeyService.learner = this::learn;
        Key key = forId != null ? keyFor(forId) : null;
        detailTitle.setText(key != null ? key.name : getString(R.string.remote_teach));
        detailPress.setText(key != null ? getString(R.string.remote_teach_for, key.name)
                : getString(R.string.remote_teach_now));
        detailHold.setText("");
        detailNote.setText(R.string.remote_teach_back);
        handler.removeCallbacks(teachTimeout);
        handler.postDelayed(teachTimeout, TEACH_TIMEOUT_MS);
    }

    private void stopTeaching(int message) {
        teaching = false;
        learnedSlot = null;
        handler.removeCallbacks(teachTimeout);
        handler.removeCallbacks(unhook);
        handler.postDelayed(unhook, 1500);
        if (message != 0) handler.post(() -> {
            detailPress.setText(message);
            detailNote.setText("");
        });
    }

    /**
     * A key while teaching, from a key helper or from this window. True consumes it. Both helpers ask about the
     * same event, so a repeat of the last one is consumed without counting twice.
     */
    private synchronized boolean learn(KeyEvent event) {
        // The other helper's copy of a key already taken, even the UP that ended teaching.
        if (event.getEventTime() == lastEventTime && event.getAction() == lastAction) return true;
        if (!teaching) return false;
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_VOLUME_UP
                || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_POWER) {
            return false;   // these keep working while the screen waits
        }
        lastEventTime = event.getEventTime();
        lastAction = event.getAction();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() != 0 || learnedSlot != null) return true;
            if (code == KeyEvent.KEYCODE_BACK) {
                learnedSlot = "";
                return true;
            }
            if (lockedKey(code)) {
                handler.post(() -> Toast.makeText(this, R.string.remote_locked_nav, Toast.LENGTH_SHORT).show());
                return true;
            }
            String slot = RemoteMap.slotFor(code, event.getScanCode());
            learnedSlot = slot == null ? "" : slot;
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP && learnedSlot != null) {
            // Taken through its UP, so the old mapping doesn't run on the release.
            String slot = learnedSlot;
            String forId = teachFor;
            stopTeaching(slot.isEmpty() ? R.string.remote_teach_cancelled : 0);
            if (!slot.isEmpty()) handler.post(() -> taught(slot, forId));
        }
        return true;
    }

    private void taught(String slot, String forId) {
        if (forId != null) {
            // Another drawn button that had this key gives it up; a taught copy of it merges into this one.
            for (String id : BUILT_IN.keySet()) {
                Key key = keyFor(id);
                if (!id.equals(forId) && key != null && slot.equals(key.slot)) saved.learned.put(id, "");
            }
            if (saved.names.remove(slot) != null) removeFromLayout(TAUGHT + slot);
            saved.learned.put(forId, slot);
            saved.save(this);
            focusedId = forId;
            reload();
            Key key = keyFor(forId);
            if (key != null) openButton(key, null);
            return;
        }
        String existing = idForSlot(slot);
        if (existing == null) {
            saved.names.put(slot, getString(R.string.remote_button_n, slot.replace("scan:", "#")));
            saved.save(this);
            existing = TAUGHT + slot;
        }
        focusedId = existing;
        reload();
        Key key = keyFor(existing);
        if (key != null) openButton(key, cellOf(existing));
    }

    private String cellOf(String id) {
        for (List<String> row : rows) for (String cell : row) {
            for (String part : cell.split("\\+")) if (part.equals(id)) return cell;
        }
        return null;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (teaching && learn(event)) return true;
        if (event.getAction() == KeyEvent.ACTION_UP && event.getKeyCode() == swallowUp) {
            swallowUp = -1;
            return true;
        }
        if (moving != null && event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT: moveBy(0, -1); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: moveBy(0, 1); return true;
                case KeyEvent.KEYCODE_DPAD_UP: moveBy(-1, 0); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: moveBy(1, 0); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BACK:
                    swallowUp = event.getKeyCode();
                    finishMove();
                    return true;
                default:
                    break;
            }
        }
        if (moving != null && event.getAction() == KeyEvent.ACTION_UP) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BACK
                    || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
