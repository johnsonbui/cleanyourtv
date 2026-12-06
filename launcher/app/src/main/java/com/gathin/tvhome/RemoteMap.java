package com.gathin.tvhome;

import android.content.Context;
import android.util.AtomicFile;
import android.view.KeyEvent;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

/**
 * Button choices made on the TV in Remote buttons (RemoteButtonsActivity), kept apart from the theme so a theme push
 * does not erase them. They sit on top of app_keys: each choice replaces the theme's entry for the same slot (a
 * button's tap, its "hold:" or its "front:" entry), and a cleared choice drops the theme's entry, so the button
 * does what Android does with it. Stored as lines in the app's private files: "slot\ttarget" for a choice,
 * "#name\tslot\tlabel" for a button that was taught on the TV, "#key\tid\tslot" for a drawn button whose key was
 * learned ("" when it was unlearned), and "#layout\trows" for a rearranged drawing.
 */
final class RemoteMap {
    static final String FILE_NAME = "remote_keys.txt";

    private static final Pattern DIGITS = Pattern.compile("[0-9]{1,6}");
    private static final Pattern KEYCODE_NAME = Pattern.compile("KEYCODE_[A-Z0-9_]+");

    /** slot -> target ("" clears the slot); insertion order is kept so the file reads in the order choices were made. */
    final Map<String, String> chosen = new LinkedHashMap<>();
    /** tap slot ("297", "scan:490") -> label, for buttons taught on the TV. */
    final Map<String, String> names = new LinkedHashMap<>();
    /** drawn button id -> tap slot learned on the TV ("" = not known). */
    final Map<String, String> learned = new LinkedHashMap<>();
    /** The drawing's rows, "a,b;c+d,e" (a "+" stacks buttons in one place), or null for the built-in one. */
    String layout;

    /**
     * The slot and target of an app_keys entry: {"hold:297", "input:..."}, or null for an entry app_keys would skip.
     * A key name becomes its number, so "KEYCODE_BUTTON_3:x" and "190:x" fill the same slot.
     */
    static String[] split(String entry, ToIntFunction<String> keyNames) {
        if (entry == null) return null;
        String text = entry.trim();
        String prefix = "";
        for (String p : new String[]{"hold:", "front:"}) {
            if (text.startsWith(p)) {
                prefix = p;
                text = text.substring(p.length()).trim();
                break;
            }
        }
        String key;
        String target;
        if (text.startsWith("scan:")) {
            String[] parts = text.split(":", 3);
            if (parts.length != 3 || !DIGITS.matcher(parts[1].trim()).matches()) return null;
            int scan = Integer.parseInt(parts[1].trim());
            if (scan <= 0) return null;
            key = "scan:" + scan;
            target = parts[2].trim();
        } else {
            String[] parts = text.split(":", 2);
            if (parts.length != 2) return null;
            String k = parts[0].trim();
            int code;
            if (DIGITS.matcher(k).matches()) code = Integer.parseInt(k);
            else if (KEYCODE_NAME.matcher(k).matches()) code = keyNames.applyAsInt(k);
            else return null;
            if (code <= 0) return null;
            key = String.valueOf(code);
            target = parts[1].trim();
        }
        if (target.isEmpty()) return null;
        return new String[]{prefix + key, target};
    }

    /** The app_keys entry for a slot and target: "hold:297" and "x" give "hold:297:x". */
    static String entry(String slot, String target) {
        return slot + ":" + target;
    }

    /** The theme's app_keys with the TV's choices on top. */
    static List<String> merge(List<String> theme, Map<String, String> chosen, ToIntFunction<String> keyNames) {
        List<String> merged = new ArrayList<>();
        for (String entry : theme) {
            String[] parts = split(entry, keyNames);
            if (parts != null && chosen.containsKey(parts[0])) continue;
            merged.add(entry);
        }
        for (Map.Entry<String, String> choice : chosen.entrySet()) {
            if (!choice.getValue().isEmpty()) merged.add(entry(choice.getKey(), choice.getValue()));
        }
        return merged;
    }

    /** slot -> target of a list of app_keys entries; for a slot listed twice the last entry wins, as in RemoteKeys. */
    static Map<String, String> slots(List<String> entries, ToIntFunction<String> keyNames) {
        Map<String, String> slots = new LinkedHashMap<>();
        for (String entry : entries) {
            String[] parts = split(entry, keyNames);
            if (parts != null) slots.put(parts[0], parts[1]);
        }
        return slots;
    }

    /** The tap slot for a pressed button: its keycode, or "scan:N" when Android has no keycode for it. */
    static String slotFor(int keyCode, int scanCode) {
        if (keyCode > 0) return String.valueOf(keyCode);
        return scanCode > 0 ? "scan:" + scanCode : null;
    }

    static RemoteMap parse(String text) {
        RemoteMap map = new RemoteMap();
        if (text == null) return map;
        for (String line : text.split("\n")) {
            String[] parts = line.split("\t", -1);
            if (parts.length == 3 && parts[0].equals("#name")) {
                if (!parts[1].trim().isEmpty() && !parts[2].trim().isEmpty()) map.names.put(parts[1].trim(), parts[2].trim());
            } else if (parts.length == 3 && parts[0].equals("#key")) {
                if (!parts[1].trim().isEmpty()) map.learned.put(parts[1].trim(), parts[2].trim());
            } else if (parts.length == 2 && parts[0].equals("#layout")) {
                if (!parts[1].trim().isEmpty()) map.layout = parts[1].trim();
            } else if (parts.length == 2 && !parts[0].trim().isEmpty() && !parts[0].startsWith("#")) {
                map.chosen.put(parts[0].trim(), parts[1].trim());
            }
        }
        return map;
    }

    String format() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> name : names.entrySet()) {
            out.append("#name\t").append(name.getKey()).append('\t').append(clean(name.getValue())).append('\n');
        }
        for (Map.Entry<String, String> key : learned.entrySet()) {
            out.append("#key\t").append(clean(key.getKey())).append('\t').append(clean(key.getValue())).append('\n');
        }
        if (layout != null) out.append("#layout\t").append(clean(layout)).append('\n');
        for (Map.Entry<String, String> choice : chosen.entrySet()) {
            out.append(clean(choice.getKey())).append('\t').append(clean(choice.getValue())).append('\n');
        }
        return out.toString();
    }

    /** "a,b;c+d" -> rows of cells; a cell's buttons are split by "+". Empty cells and rows are dropped. */
    static List<List<String>> rows(String layout) {
        List<List<String>> rows = new ArrayList<>();
        if (layout == null) return rows;
        for (String row : layout.split(";")) {
            List<String> cells = new ArrayList<>();
            for (String cell : row.split(",")) if (!cell.trim().isEmpty()) cells.add(cell.trim());
            if (!cells.isEmpty()) rows.add(cells);
        }
        return rows;
    }

    static String layout(List<List<String>> rows) {
        StringBuilder out = new StringBuilder();
        for (List<String> row : rows) {
            if (row.isEmpty()) continue;
            if (out.length() > 0) out.append(';');
            out.append(String.join(",", row));
        }
        return out.toString();
    }

    private static String clean(String value) {
        return value.replace('\t', ' ').replace('\n', ' ').trim();
    }

    private static AtomicFile store(Context ctx) {
        return new AtomicFile(new File(ctx.getFilesDir(), FILE_NAME));
    }

    /** The choices saved on this TV; none when the file is missing or unreadable. */
    static RemoteMap load(Context ctx) {
        File file = new File(ctx.getFilesDir(), FILE_NAME);
        if (!file.isFile() || file.length() > 64 * 1024) return new RemoteMap();
        try (FileInputStream in = store(ctx).openRead()) {
            byte[] buf = new byte[(int) file.length()];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            return parse(new String(buf, 0, n, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new RemoteMap();
        }
    }

    boolean save(Context ctx) {
        AtomicFile file = store(ctx);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(format().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
            return true;
        } catch (IOException e) {
            if (out != null) file.failWrite(out);
            return false;
        }
    }

    /** Config.load's app_keys with this TV's choices on top. */
    static List<String> applyTo(Context ctx, List<String> theme) {
        RemoteMap map = load(ctx);
        return map.chosen.isEmpty() ? theme : merge(theme, map.chosen, KeyEvent::keyCodeFromString);
    }
}
