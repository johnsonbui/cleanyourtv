package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The Recents menu (recent_items, local change): two cards, centered over whatever is on screen, for the apps and
 * inputs used last. Opened only by a remote button mapped to the "recent_menu" action. It is an accessibility
 * overlay drawn by InputKeyService, so the app behind it keeps playing; it takes no focus, and the service hands
 * it the remote's keys while it is open: Left/Right pick a card, OK opens it, Back or the same button closes it,
 * and it closes by itself after 10 s without a key.
 */
final class RecentMenu {
    private static final long TIMEOUT_MS = 10_000;

    private final AccessibilityService service;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::hide;
    private View root;
    private final List<View> cards = new ArrayList<>();
    private final List<Recents.Item> items = new ArrayList<>();
    private int focus;
    /** The key whose press opened the menu: its release (and repeats) must not close it again. */
    private int openingKey = KeyEvent.KEYCODE_UNKNOWN;
    /** False until the opening press is released, when the menu opened on its press rather than its release. */
    private boolean openingKeyReleased;
    /** A key pressed while open, so only its own release acts (a release left over from before is ignored). */
    private int downKey = KeyEvent.KEYCODE_UNKNOWN;
    private float density;

    RecentMenu(AccessibilityService service) {
        this.service = service;
    }

    boolean showing() {
        return root != null;
    }

    /** Opens the menu, or closes it when it is open (the same button again). */
    /** current: what is on screen ("app:<pkg>" or "input:<id>"), left out of the cards; null for none. */
    void toggle(KeyEvent opening, int count, Collection<String> excluded, String current) {
        if (showing()) {
            hide();
            return;
        }
        show(opening, count, excluded, current);
    }

    private void show(KeyEvent opening, int count, Collection<String> excluded, String current) {
        items.clear();
        items.addAll(Recents.items(service, Math.max(1, count), excluded, current));
        density = service.getResources().getDisplayMetrics().density;
        Typeface medium = UiFont.get(service, R.string.font_medium);
        Typeface regular = UiFont.get(service, R.string.font_regular);

        FrameLayout scrim = new FrameLayout(service);
        scrim.setBackgroundColor(0x8C04060C);

        LinearLayout panel = new LinearLayout(service);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(20), dp(22), dp(16));
        // The glass card of the quick settings panel and the Inputs dropdown (local change).
        panel.setBackground(service.getDrawable(R.drawable.glass_card));
        panel.setElevation(dp(20));

        TextView title = text(service.getString(R.string.recent_menu_title), 11, 0xBFFFFFFF, medium);
        title.setLetterSpacing(0.3f);
        Drawable clock = service.getDrawable(R.drawable.ic_history);
        if (clock != null) {
            clock.setBounds(0, 0, dp(14), dp(14));
            title.setCompoundDrawablesRelative(clock, null, null, null);
        }
        title.setCompoundDrawablePadding(dp(7));
        title.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(0xCCFFFFFF));
        title.setPadding(dp(4), 0, 0, dp(14));
        panel.addView(title);

        LinearLayout row = new LinearLayout(service);
        row.setOrientation(LinearLayout.HORIZONTAL);
        cards.clear();
        if (items.isEmpty()) {
            TextView empty = text(service.getString(R.string.recent_menu_empty), 15, 0xB3FFFFFF, regular);
            empty.setPadding(dp(4), dp(20), dp(4), dp(24));
            row.addView(empty, new LinearLayout.LayoutParams(dp(406), LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        for (int i = 0; i < items.size(); i++) {
            View card = card(items.get(i), medium, regular);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(196), LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(dp(14));
            row.addView(card, lp);
            cards.add(card);
        }
        panel.addView(row);

        TextView hint = text(service.getString(R.string.recent_menu_hint), 9, 0x80FFFFFF, regular);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(13), 0, 0);
        panel.addView(hint, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        scrim.addView(panel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.windowAnimations = android.R.style.Animation_Toast;
        try {
            service.getSystemService(WindowManager.class).addView(scrim, lp);
        } catch (RuntimeException unavailable) {
            return;
        }
        root = scrim;
        openingKey = opening != null ? opening.getKeyCode() : KeyEvent.KEYCODE_UNKNOWN;
        openingKeyReleased = opening == null || opening.getAction() == KeyEvent.ACTION_UP;
        downKey = KeyEvent.KEYCODE_UNKNOWN;
        focus = 0;
        paintFocus();
        handler.postDelayed(timeout, TIMEOUT_MS);
    }

    void hide() {
        handler.removeCallbacks(timeout);
        if (root == null) return;
        try {
            service.getSystemService(WindowManager.class).removeView(root);
        } catch (RuntimeException ignored) {
        }
        root = null;
        cards.clear();
    }

    /**
     * A key while the menu is open. Returns true when the menu used it, which is every key but volume and power:
     * the app behind must not act on a press meant for the menu.
     */
    boolean onKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE || code == KeyEvent.KEYCODE_POWER) return false;
        if (code == openingKey) {
            // The button that opened the menu: its own release and repeats are swallowed; the next press closes it.
            if (event.getAction() == KeyEvent.ACTION_UP) {
                if (openingKeyReleased) hide();
                else openingKeyReleased = true;
            }
            return true;
        }
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, TIMEOUT_MS);
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) downKey = code;
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    move(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    move(1);
                    return true;
                default:
                    return true;
            }
        }
        if (event.getAction() != KeyEvent.ACTION_UP || downKey != code) return true;
        downKey = KeyEvent.KEYCODE_UNKNOWN;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                open();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return true;
            default:
                // Back, Home or any other button closes the menu; Home also goes on to do its own job.
                hide();
                return code != KeyEvent.KEYCODE_HOME;
        }
    }

    private void move(int by) {
        if (cards.isEmpty()) return;
        int next = Math.max(0, Math.min(cards.size() - 1, focus + by));
        if (next == focus) return;
        focus = next;
        paintFocus();
    }

    private void open() {
        if (focus < 0 || focus >= items.size()) {
            hide();
            return;
        }
        Recents.Item item = items.get(focus);
        hide();
        RemoteKeys.launch(service, item.target);
    }

    private void paintFocus() {
        for (int i = 0; i < cards.size(); i++) {
            View card = cards.get(i);
            boolean on = i == focus;
            card.setBackground(on ? round(0xF5FFFFFF, dp(13), 0) : null);
            card.animate().scaleX(on ? 1.03f : 1f).scaleY(on ? 1.03f : 1f).setDuration(140).start();
            card.setElevation(on ? dp(10) : 0);
            TextView name = card.findViewWithTag("name");
            TextView when = card.findViewWithTag("when");
            if (name != null) name.setTextColor(on ? 0xFF111111 : Color.WHITE);
            if (when != null) when.setTextColor(on ? 0x99111111 : 0x99FFFFFF);
        }
    }

    private View card(Recents.Item item, Typeface medium, Typeface regular) {
        LinearLayout card = new LinearLayout(service);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(7), dp(7), dp(7), dp(9));

        FrameLayout thumb = new FrameLayout(service);
        thumb.setClipToOutline(true);
        int thumbH = dp(103);
        if (item.banner != null) {
            ImageView banner = new ImageView(service);
            banner.setScaleType(ImageView.ScaleType.CENTER_CROP);
            banner.setImageDrawable(item.banner);
            thumb.addView(banner, new FrameLayout.LayoutParams(-1, -1));
            thumb.setBackground(round(0xFF20242F, dp(9), 0));
        } else if (item.port == null) {
            // A phone app without a TV banner: its icon on a light card.
            thumb.setBackground(round(0xFFF4F4F4, dp(9), 0));
            ImageView icon = new ImageView(service);
            icon.setImageDrawable(item.icon);
            thumb.addView(icon, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        } else {
            // An input: the port on the deep-blue card of the design.
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[] {0xFF0B2A6B, 0xFF0A1A3F});
            bg.setCornerRadius(dp(9));
            thumb.setBackground(bg);
            TextView port = text(item.port, 12, Color.WHITE, medium);
            port.setGravity(Gravity.CENTER);
            Drawable plug = service.getDrawable(R.drawable.ic_input);
            if (plug != null) {
                plug = plug.mutate();
                plug.setTint(Color.WHITE);
                plug.setBounds(0, 0, dp(22), dp(22));
                port.setCompoundDrawables(null, plug, null, null);
                port.setCompoundDrawablePadding(dp(5));
            }
            thumb.addView(port, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        }
        thumb.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        card.addView(thumb, new LinearLayout.LayoutParams(-1, thumbH));

        TextView name = text(item.label, 15, Color.WHITE, medium);
        name.setTag("name");
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(3), dp(9), dp(3), dp(2));
        card.addView(name);

        String whenText = when(item.when);
        if (!whenText.isEmpty()) {
            TextView when = text(whenText, 10, 0x99FFFFFF, regular);
            when.setTag("when");
            when.setSingleLine(true);
            when.setPadding(dp(3), 0, dp(3), 0);
            card.addView(when);
        }
        return card;
    }

    /** "12 minutes ago" within the day, else LastOpened's wording ("yesterday, 9:40 pm"); empty when unknown. */
    private String when(long ms) {
        if (ms <= 0) return "";
        long now = System.currentTimeMillis();
        if (now - ms < DateUtils.DAY_IN_MILLIS && now - ms >= DateUtils.HOUR_IN_MILLIS) {
            return DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.HOUR_IN_MILLIS).toString();
        }
        return LastOpened.describe(service, ms);
    }

    private TextView text(String s, float sp, int color, Typeface face) {
        TextView t = new TextView(service);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (face != null) t.setTypeface(face);
        return t;
    }

    private static GradientDrawable round(int fill, float radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (stroke != 0) d.setStroke(1, stroke);
        return d;
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
