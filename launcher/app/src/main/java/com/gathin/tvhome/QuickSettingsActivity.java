package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The panel the remote's Settings button opens when {@code settings_key_panel} is on (HomeKeyService):
 * a few glass rows under the Settings pill, over Home or whatever app is playing. Translucent and in a
 * task of its own, so the app behind keeps running and Back returns to it. Pressing Settings again
 * closes the panel.
 *
 * Row order (local change): hold OK on a row to pick it up, Up/Down moves it, OK or Back puts it down. The
 * order is kept in {@link #PREFS} by each row's title resource name, so rows added later need no key of their
 * own: one the saved order does not know yet goes in after the row it follows by default.
 *
 * More (local change): a row of its own, last by default. Rows moved below it are folded away until More is
 * pressed, so the owner can tuck rarely used rows out of sight. A new row never lands below More on its own.
 */
public final class QuickSettingsActivity extends Activity {
    private static final String PREFS = "quick_settings";
    private static final String KEY_ORDER = "order";
    /** The More row's key (its title's resource name). */
    static final String MORE_KEY = "quick_more";

    private LinearLayout rows;
    /** The row being moved, or null. */
    private View moving;
    private View more;
    private boolean expanded;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));   // locale
    }


    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_quick_settings);
        if (getResources().getBoolean(R.bool.rtl_menu_bar)) {
            View panel = findViewById(R.id.panel);
            android.widget.FrameLayout.LayoutParams position =
                    (android.widget.FrameLayout.LayoutParams) panel.getLayoutParams();
            position.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
            int inset = position.getMarginEnd();
            position.setMarginEnd(0);
            position.setMargins(inset, position.topMargin, 0, position.bottomMargin);
            panel.setLayoutParams(position);
        }
        findViewById(R.id.scrim).setOnClickListener(v -> finish());
        // The title's gear at the title's size (a vector drawable comes in at its own 24dp).
        TextView heading = findViewById(R.id.quick_title);
        android.graphics.drawable.Drawable gear = heading.getCompoundDrawablesRelative()[0];
        if (gear != null) {
            int size = Math.round(14 * getResources().getDisplayMetrics().density);
            gear.setBounds(0, 0, size, size);
            heading.setCompoundDrawablesRelative(gear, null, null, null);
        }
        rows = findViewById(R.id.rows);
        addRow(rows, R.drawable.ic_settings, R.string.tv_settings, 0, SystemSettings.intent(this, Settings.ACTION_SETTINGS));
        addRow(rows, R.drawable.ic_picture, R.string.quick_picture, 0, SystemSettings.displayIntent(this));
        addRow(rows, R.drawable.ic_wifi, R.string.quick_network, 0, SystemSettings.intent(this, Settings.ACTION_WIFI_SETTINGS));
        // Apps row removed (local change): its TV Settings screen leads to "Add more apps", which is pinned to the
        // disabled Google TV home and only crashes Settings. Get more apps below replaces it.
        // Get more apps (local change): opens the Play Store directly. TV Settings' own "Add more apps" is
        // pinned to the Google TV home (launcherx), which the debloat disables, so it only crashes Settings.
        Intent store = getPackageManager().getLeanbackLaunchIntentForPackage("com.android.vending");
        if (store != null) addRow(rows, R.drawable.ic_get_apps, R.string.get_more_apps, 0, store);
        // Through Home, so it rebuilds with the new choices when Launcher settings closes.
        addRow(rows, R.drawable.ic_home_settings, R.string.launcher_settings, 0,
                new Intent(this, MainActivity.class).setAction(MainActivity.ACTION_LAUNCHER_SETTINGS));
        // remote_buttons_screen (local change): Config.load sets the flag; Home has loaded it by now.
        Config.load(this);
        if (Config.remoteButtonsScreen) {
            addRow(rows, R.drawable.ic_input, R.string.remote_buttons, 0, new Intent(this, RemoteButtonsActivity.class));
        }
        // Recents (recent_items, local change): the Recents menu, drawn by the key helper once this panel closes.
        if (Config.recentItems > 0 && InputKeyService.running != null) {
            addRow(rows, R.drawable.ic_history, R.string.recent_menu_row, 0, new Intent(ACTION_RECENT_MENU));
        }
        // Hide apps (local change): through Home, which lists the apps over itself and rebuilds the tiles as they change.
        addRow(rows, R.drawable.ic_apps, R.string.hide_apps, 0,
                new Intent(this, MainActivity.class).setAction(MainActivity.ACTION_HIDE_APPS));
        rows.getChildAt(0).requestFocus();
    }

    /** After every row is in (from onCreate), put them in the owner's order. */
    @Override
    protected void onPostCreate(Bundle state) {
        super.onPostCreate(state);
        addRow(rows, R.drawable.ic_more, R.string.quick_more, 0, null);
        more = rows.getChildAt(rows.getChildCount() - 1);
        arrange();
        fold();
        if (rows.getChildCount() > 0) rows.getChildAt(0).requestFocus();
    }

    private void arrange() {
        Map<String, View> byKey = new LinkedHashMap<>();
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            byKey.put((String) row.getTag(), row);
        }
        List<String> defaults = new ArrayList<>(byKey.keySet());
        String saved = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_ORDER, "");
        if (saved.isEmpty()) return;
        List<String> order = merge(Arrays.asList(saved.split(",")), defaults);
        rows.removeAllViews();
        for (String key : order) rows.addView(byKey.get(key));
    }

    /**
     * The saved keys that still have a row, with each row the saved order lacks placed after the nearest row
     * before it in the default order (first when none is). Package-private for tests.
     */
    static List<String> merge(List<String> saved, List<String> defaults) {
        List<String> order = new ArrayList<>();
        for (String key : saved) if (defaults.contains(key) && !order.contains(key)) order.add(key);
        for (int i = 0; i < defaults.size(); i++) {
            String key = defaults.get(i);
            if (order.contains(key)) continue;
            if (MORE_KEY.equals(key)) {   // an order saved before More existed: nothing folded
                order.add(key);
                continue;
            }
            int at = 0;
            for (int j = i - 1; j >= 0; j--) {
                int found = order.indexOf(defaults.get(j));
                if (found >= 0) { at = found + 1; break; }
            }
            int fold = order.indexOf(MORE_KEY);
            if (!MORE_KEY.equals(key) && fold >= 0 && at > fold) at = fold;
            order.add(at, key);
        }
        return order;
    }

    /** Shows or hides the rows below More, and puts how many are folded on the More row. */
    private void fold() {
        int at = rows.indexOfChild(more);
        int below = rows.getChildCount() - at - 1;
        for (int i = at + 1; i < rows.getChildCount(); i++) {
            rows.getChildAt(i).setVisibility(expanded ? View.VISIBLE : View.GONE);
        }
        TextView hint = more.findViewById(R.id.status);
        if (below > 0 && !expanded) {
            hint.setText(String.valueOf(below));
            hint.setVisibility(View.VISIBLE);
        } else {
            hint.setVisibility(View.GONE);
        }
    }

    private void save() {
        StringBuilder keys = new StringBuilder();
        for (int i = 0; i < rows.getChildCount(); i++) {
            if (i > 0) keys.append(',');
            keys.append((String) rows.getChildAt(i).getTag());
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_ORDER, keys.toString()).apply();
    }

    private void pickUp(View row) {
        moving = row;
        expanded = true;
        fold();
        row.setPressed(false);
        row.setActivated(true);
        TextView hint = row.findViewById(R.id.status);
        hint.setTag(hint.getVisibility() == View.VISIBLE ? hint.getText() : null);
        hint.setText(R.string.quick_move_hint);
        hint.setVisibility(View.VISIBLE);
    }

    private void putDown() {
        View row = moving;
        moving = null;
        row.setActivated(false);
        TextView hint = row.findViewById(R.id.status);
        CharSequence was = (CharSequence) hint.getTag();
        if (was != null) hint.setText(was);
        else hint.setVisibility(View.GONE);
        save();
        fold();
        row.requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (moving == null) return super.dispatchKeyEvent(event);
        int code = event.getKeyCode();
        if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) {
            // The OK that picked the row up comes back up here: swallow it so it does not open the row.
            return true;
        }
        switch (code) {
            case android.view.KeyEvent.KEYCODE_DPAD_UP:
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN: {
                int from = rows.indexOfChild(moving);
                int to = from + (code == android.view.KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                if (to >= 0 && to < rows.getChildCount()) {
                    View row = moving;
                    rows.removeViewAt(from);
                    rows.addView(row, to);
                    row.requestFocus();
                }
                return true;
            }
            case android.view.KeyEvent.KEYCODE_DPAD_CENTER:
            case android.view.KeyEvent.KEYCODE_ENTER:
            case android.view.KeyEvent.KEYCODE_NUMPAD_ENTER:
            case android.view.KeyEvent.KEYCODE_BACK:
                if (event.getRepeatCount() == 0) putDown();
                return true;
            default:
                return true;
        }
    }

    /** Settings pressed again while the panel is up. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        finish();
    }

    /** Anything else taking the screen (Home, an app, a screensaver) closes the panel. */
    @Override
    @SuppressWarnings("deprecation")
    protected void onPause() {
        super.onPause();
        finish();
        overridePendingTransition(0, 0);
    }

    /** The Recents row's marker: no activity answers it, the row hands the menu to InputKeyService. */
    private static final String ACTION_RECENT_MENU = "com.gathin.tvhome.action.RECENT_MENU";

    private void addRow(LinearLayout rows, int icon, int title, int status, Intent target) {
        View row = getLayoutInflater().inflate(R.layout.item_quick_row, rows, false);
        ((ImageView) row.findViewById(R.id.icon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.title)).setText(title);
        row.findViewById(R.id.dot).setVisibility(View.GONE);
        TextView hint = row.findViewById(R.id.status);
        if (status != 0) hint.setText(status);
        else hint.setVisibility(View.GONE);
        row.setTag(getResources().getResourceEntryName(title));
        // The focused row lifts a little, as a Recents card does.
        row.setOnFocusChangeListener((v, on) ->
                v.animate().scaleX(on ? 1.03f : 1f).scaleY(on ? 1.03f : 1f).setDuration(140).start());
        row.setOnLongClickListener(v -> {
            pickUp(v);
            return true;
        });
        row.setOnClickListener(v -> {
            if (target == null) {   // More
                expanded = !expanded;
                fold();
                return;
            }
            if (ACTION_RECENT_MENU.equals(target.getAction())) {
                finish();
                overridePendingTransition(0, 0);
                InputKeyService helper = InputKeyService.running;
                if (helper != null) v.getRootView().postDelayed(helper::showRecentMenu, 150);
                return;
            }
            try {
                startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException | SecurityException e) {
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            }
            finish();
        });
        rows.addView(row);
    }
}
