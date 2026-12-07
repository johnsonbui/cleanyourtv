package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import java.util.HashSet;
import java.util.Set;
import java.util.Collections;
import java.util.Map;

/**
 * Maps the remote's Input button to the system input switcher, from any app. Remotes such as the Chromecast voice
 * remote send KEYCODE_TV for it, others (KTC and Kalley Realtek Google TV remotes) KEYCODE_TV_INPUT; on Google TV
 * the stock launcher handles both, so with the stock launcher disabled the button does nothing. Buttons listed in
 * input_key_keycodes (config.xml or a theme) open the input switcher the same way, and app_keys start an app (a
 * YouTube button that only the stock launcher answered). Every other key passes through untouched.
 * Opt-in: INPUT_KEY_SERVICE=1 build-and-install.sh (or -InputKeyService on Windows) enables it.
 */
public class InputKeyService extends AccessibilityService {

    private static final String ACTION_VIEW_INPUTS = "com.android.tv.action.VIEW_INPUTS";

    private int[] inputKeycodes = new int[0];
    private Map<Integer, String> appKeys = Collections.emptyMap();
    private Map<Integer, String> appScancodes = Collections.emptyMap();
    private Map<Integer, String> holdAppKeys = Collections.emptyMap();
    private Map<Integer, String> holdAppScancodes = Collections.emptyMap();
    /** app_keys "front:" entries, chosen the way HomeKeyService chooses them (RemoteKeys.tap). */
    private Map<Integer, String> frontAppKeys = Collections.emptyMap();
    private Map<Integer, String> frontAppScancodes = Collections.emptyMap();
    /** restore_key_services was on when the config was read: this helper is noted for ServiceRepair. */
    private boolean repairRecord;
    /** consume_volume_keys: Volume Up/Down go to VolumeKeys instead of on to the firmware. */
    private boolean consumeVolumeKeys;
    /** Stops key filtering while a game controller is connected or after a volume change; null unless gamepad_passthrough or volume_pauses_filter, and key_filter. */
    private GamepadPassthrough gamepads;
    /** The bound helper, for global actions Home's own key path asks for (RemoteKeys). */
    static InputKeyService running;
    /** volume_badge (local change): "Vol N" in the top-right corner for 2 s after a music volume change, drawn
     *  as an accessibility overlay so it needs no permission; reacts to the system broadcast, polls nothing. */
    private BroadcastReceiver volumeBadge;
    private TextView badge;
    /** recent_items (local change): watches the vendor's current_source, so every input switch lands in Recents. */
    private ContentObserver sourceWatch;
    /** Apps that never count as recent: Home itself, the Live TV app (its input counts instead) and hidden_apps. */
    private final Set<String> notRecent = new HashSet<>();
    /** recent_items: the Recents menu, drawn over the current app by a "recent_menu" button. */
    private RecentMenu recentMenu;
    /** The key event being handled, so the Recents menu knows which button opened it. */
    private KeyEvent currentKey;

    /** Quick Settings' Recents row: opens the menu with no button to close it again (Back closes it). */
    void showRecentMenu() {
        if (Config.recentItems <= 0) return;
        if (recentMenu == null) recentMenu = new RecentMenu(this);
        if (!recentMenu.showing()) recentMenu.toggle(null, Config.recentItems, notRecent, currentRecent());
    }

    /** The package whose window came to the front last (system UI aside), so the menu can leave it out. */
    private String frontPackage;

    /** What is on screen now as a Recents entry, or null for Home: the input when one is showing, else the app. */
    String currentRecent() {
        int source = Settings.Global.getInt(getContentResolver(), "current_source", -1);
        String input = Recents.inputForSource(this, source);
        if (input != null) return "input:" + input;
        return frontPackage == null ? null : "app:" + frontPackage;
    }

    /** RemoteKeys' "recent_menu" action: opens the Recents menu, or closes it when open. */
    void toggleRecentMenu() {
        if (Config.recentItems <= 0) return;
        if (recentMenu == null) recentMenu = new RecentMenu(this);
        recentMenu.toggle(currentKey, Config.recentItems, notRecent, currentRecent());
    }
    private final Runnable hideBadge = () -> {
        if (badge == null) return;
        try {
            getSystemService(WindowManager.class).removeView(badge);
        } catch (RuntimeException ignored) {
        }
        badge = null;
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        running = this;
        // From config.xml or a theme's config.json; theme.sh rebinds this service after a push.
        Config config = Config.load(this);
        // restore_key_services: note that this helper runs, so Home can put it back after a force stop.
        repairRecord = config.restoreKeyServices;
        if (repairRecord) ServiceRepair.connected(this, getClass());
        inputKeycodes = config.inputKeycodes;
        consumeVolumeKeys = config.consumeVolumeKeys;
        appKeys = RemoteKeys.parseAppKeys(config.appKeys);
        appScancodes = RemoteKeys.parseAppScancodes(config.appKeys);
        RemoteKeys.applyKeyFilter(this, config.keyFilter);
        holdAppKeys = RemoteKeys.parseHoldAppKeys(config.appKeys);
        holdAppScancodes = RemoteKeys.parseHoldAppScancodes(config.appKeys);
        frontAppKeys = RemoteKeys.parseFrontAppKeys(config.appKeys);
        frontAppScancodes = RemoteKeys.parseFrontAppScancodes(config.appKeys);
        // gamepad_passthrough and volume_pauses_filter, off by default.
        if (gamepads == null) gamepads = GamepadPassthrough.start(this, config);
        if (volumeBadge == null && Config.volumeBadge) {
            volumeBadge = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    showVolume(0);   // the alarm and notification streams follow music on a TV
                }
            };
            // A protected system broadcast, so Android 14 needs no exported flag.
            registerReceiver(volumeBadge, new IntentFilter("android.media.VOLUME_CHANGED_ACTION"));
        }
        watchRecents(config);
    }

    /**
     * recent_items: asks for window-state events (the XML asks for none, so the helper stays key-only otherwise)
     * and watches Settings.Global current_source, which the TV sets on every input switch, CEC wake-ups included.
     */
    private void watchRecents(Config config) {
        notRecent.clear();
        notRecent.add(getPackageName());
        notRecent.add("com.android.tv.settings");
        notRecent.add("com.android.systemui");
        if (config.liveTvPackage != null) notRecent.add(config.liveTvPackage);
        notRecent.addAll(config.hiddenApps);
        boolean on = Config.recentItems > 0;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            int types = on ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED : 0;
            if (info.eventTypes != types) {
                info.eventTypes = types;
                setServiceInfo(info);
            }
        }
        if (on && sourceWatch == null) {
            sourceWatch = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    int source = Settings.Global.getInt(getContentResolver(), "current_source", -1);
                    String input = Recents.inputForSource(InputKeyService.this, source);
                    if (input != null) Recents.recordInput(InputKeyService.this, input);
                }
            };
            try {
                getContentResolver().registerContentObserver(Settings.Global.getUriFor("current_source"), false, sourceWatch);
            } catch (RuntimeException e) {
                sourceWatch = null;
            }
        } else if (!on && sourceWatch != null) {
            getContentResolver().unregisterContentObserver(sourceWatch);
            sourceWatch = null;
        }
    }

    /** step: +1 or -1 for a volume key just pressed (shown before the change lands), 0 for the level as it is. */
    private void showVolume(int step) {
        AudioManager audio = getSystemService(AudioManager.class);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int level = Math.max(0, audio.getStreamVolume(AudioManager.STREAM_MUSIC) + step) * 100 / max;
        if (badge == null) {
            TextView view = new TextView(this);
            view.setTextColor(Color.WHITE);
            view.setTextSize(26);
            view.setPadding(44, 20, 44, 20);   // pixels; this set is 320 dpi
            view.setBackgroundColor(0xCC10141F);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.x = 96;
            lp.y = 72;
            try {
                getSystemService(WindowManager.class).addView(view, lp);
            } catch (RuntimeException unavailable) {
                return;
            }
            badge = view;
        }
        badge.setText("Vol " + level);
        badge.removeCallbacks(hideBadge);
        badge.postDelayed(hideBadge, 2000);
    }

    private boolean isInputKey(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_TV || keyCode == KeyEvent.KEYCODE_TV_INPUT) return true;
        for (int code : inputKeycodes) if (keyCode == code) return true;
        return false;
    }

    /** Set by Remote buttons while it waits for a button to learn; it sees every key first and consumes it. */
    static java.util.function.Predicate<KeyEvent> learner;

    /** Remote buttons saved a change: read app_keys again without rebinding the service. */
    void reloadKeys() {
        Config config = Config.load(this);
        appKeys = RemoteKeys.parseAppKeys(config.appKeys);
        appScancodes = RemoteKeys.parseAppScancodes(config.appKeys);
        holdAppKeys = RemoteKeys.parseHoldAppKeys(config.appKeys);
        holdAppScancodes = RemoteKeys.parseHoldAppScancodes(config.appKeys);
        frontAppKeys = RemoteKeys.parseFrontAppKeys(config.appKeys);
        frontAppScancodes = RemoteKeys.parseFrontAppScancodes(config.appKeys);
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        java.util.function.Predicate<KeyEvent> learning = learner;
        if (learning != null && learning.test(event)) return true;
        // The Recents menu takes the remote while it is open; volume and power still go on.
        if (recentMenu != null && recentMenu.showing() && recentMenu.onKey(event)) return true;
        currentKey = event;
        // volume_badge: show the number on the key press itself; the volume broadcast lands later (CEC round-trip).
        int code = event.getKeyCode();
        if (volumeBadge != null && event.getAction() == KeyEvent.ACTION_DOWN
                && (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            showVolume(code == KeyEvent.KEYCODE_VOLUME_UP ? 1 : -1);
        }
        if (consumeVolumeKeys && VolumeKeys.handle(this, event)) return true;
        // A scancode entry is more specific than any keycode, so it goes first.
        if (RemoteKeys.handle(this, event, RemoteKeys.tap(appScancodes.get(event.getScanCode()),
                frontAppScancodes.get(event.getScanCode())),
                holdAppScancodes.get(event.getScanCode()))) return true;
        if (RemoteKeys.handle(this, event, RemoteKeys.tap(appKeys.get(event.getKeyCode()),
                frontAppKeys.get(event.getKeyCode())),
                holdAppKeys.get(event.getKeyCode()))) return true;
        if (!isInputKey(event.getKeyCode())) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
            try {
                startActivity(new Intent(ACTION_VIEW_INPUTS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        return true;
    }

    /** Unbound by Android: the user turned the helper off, so Home doesn't put it back (ServiceRepair). */
    @Override
    public boolean onUnbind(Intent intent) {
        RemoteKeys.release(this);
        if (repairRecord) ServiceRepair.disconnected(this, getClass());
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (running == this) running = null;
        RemoteKeys.release(this);
        if (gamepads != null) gamepads.stop();
        if (volumeBadge != null) unregisterReceiver(volumeBadge);
        if (sourceWatch != null) getContentResolver().unregisterContentObserver(sourceWatch);
        if (recentMenu != null) recentMenu.hide();
        hideBadge.run();
        if (consumeVolumeKeys) VolumeKeys.stop();
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // recent_items only: no other setting asks for events.
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null) return;
        String p = pkg.toString();
        // Home's own panels (Quick Settings) and this menu sit over the app: only Home itself replaces it.
        CharSequence cls = event.getClassName();
        boolean ownPanel = p.equals(getPackageName()) && (cls == null || !cls.toString().endsWith(".MainActivity"));
        if (!p.equals("com.android.systemui") && !ownPanel) frontPackage = p;
        if (notRecent.contains(p) || !Recents.launchable(this, p)) return;
        Recents.recordApp(this, p);
    }

    @Override
    public void onInterrupt() {
    }
}
