package com.gathin.tvhome;

import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.Map;

/**
 * Theme keys changed on the TV in Launcher settings (wallpaper type, rotation, dimming, greeting...). Each is saved
 * in the launcher's settings as {@code theme.<key>} holding a JSON value, and laid over config.json before Config
 * reads it, so a key changed here behaves exactly as if the theme had it. A theme push or Follow theme clears them.
 */
final class ThemeChoices {
    static final String PREFIX = "theme.";

    private ThemeChoices() {}

    /** The theme with the TV's choices on top; the theme itself when there are none. */
    static JSONObject apply(JSONObject theme, SharedPreferences choices) {
        JSONObject merged = null;
        for (Map.Entry<String, ?> entry : choices.getAll().entrySet()) {
            if (!entry.getKey().startsWith(PREFIX) || !(entry.getValue() instanceof String)) continue;
            try {
                Object value = new JSONTokener((String) entry.getValue()).nextValue();
                if (merged == null) merged = theme == null ? new JSONObject() : new JSONObject(theme.toString());
                merged.put(entry.getKey().substring(PREFIX.length()), value);
            } catch (JSONException ignored) {
                // an unreadable choice is no choice
            }
        }
        return merged == null ? theme : merged;
    }

    static void put(SharedPreferences choices, String key, Object value) {
        String json = value instanceof String ? JSONObject.quote((String) value) : String.valueOf(value);
        choices.edit().putString(PREFIX + key, json).apply();
    }

    static void remove(SharedPreferences choices, String key) {
        choices.edit().remove(PREFIX + key).apply();
    }

    static boolean has(SharedPreferences choices, String key) {
        return choices.contains(PREFIX + key);
    }

    static boolean any(SharedPreferences choices) {
        for (String key : choices.getAll().keySet()) if (key.startsWith(PREFIX)) return true;
        return false;
    }

    /** Adds the removal of every theme choice to an edit (theme push, Follow theme). */
    static SharedPreferences.Editor clear(SharedPreferences choices, SharedPreferences.Editor editor) {
        for (String key : choices.getAll().keySet()) if (key.startsWith(PREFIX)) editor.remove(key);
        return editor;
    }
}
