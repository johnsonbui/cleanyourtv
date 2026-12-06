package com.gathin.tvhome;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class RemoteMapTest {
    // android.view.KeyEvent isn't available in JVM tests.
    private static int keyCode(String name) {
        return name.equals("KEYCODE_BUTTON_3") ? 190 : 0;
    }

    @Test public void splitsSlotsAndTargets() {
        assertArrayEquals(new String[]{"297", "input:a/.b/HW4"}, RemoteMap.split("297:input:a/.b/HW4", RemoteMapTest::keyCode));
        assertArrayEquals(new String[]{"hold:190", "home"}, RemoteMap.split("hold:KEYCODE_BUTTON_3:home", RemoteMapTest::keyCode));
        assertArrayEquals(new String[]{"hold:scan:490", "x"}, RemoteMap.split("hold:scan:490:x", RemoteMapTest::keyCode));
        assertArrayEquals(new String[]{"front:83", "back"}, RemoteMap.split(" front: 83:back", RemoteMapTest::keyCode));
        assertNull(RemoteMap.split("KEYCODE_NOPE:x", RemoteMapTest::keyCode));
        assertNull(RemoteMap.split("297:", RemoteMapTest::keyCode));
        assertNull(RemoteMap.split("nonsense", RemoteMapTest::keyCode));
    }

    @Test public void choicesReplaceOrClearTheThemesSlots() {
        List<String> theme = Arrays.asList("KEYCODE_BUTTON_3:com.google.android.youtube.tv", "297:input:hdmi/HW4",
                "front:297:back", "284:home");
        Map<String, String> chosen = new LinkedHashMap<>();
        chosen.put("190", "com.netflix.ninja");
        chosen.put("front:297", "");
        chosen.put("hold:284", "library");
        assertEquals(Arrays.asList("297:input:hdmi/HW4", "284:home", "190:com.netflix.ninja", "hold:284:library"),
                RemoteMap.merge(theme, chosen, RemoteMapTest::keyCode));
    }

    @Test public void mergedListReadsBackAsTheHelpersReadIt() {
        Map<String, String> chosen = new LinkedHashMap<>();
        chosen.put("1562", "input:x/HW2");
        List<String> merged = RemoteMap.merge(Arrays.asList("1562:com.hulu.livingroomplus"), chosen, RemoteMapTest::keyCode);
        assertEquals("input:x/HW2", RemoteKeys.parseAppKeys(merged, RemoteMapTest::keyCode).get(1562));
    }

    @Test public void fileRoundTrips() {
        RemoteMap map = new RemoteMap();
        map.names.put("scan:490", "Red button");
        map.chosen.put("scan:490", "home");
        map.chosen.put("hold:83", "");
        map.learned.put("disney", "1562");
        map.learned.put("kid", "");
        map.layout = "power,input;vol,chup+chdown";
        RemoteMap back = RemoteMap.parse(map.format());
        assertEquals(map.names, back.names);
        assertEquals(map.chosen, back.chosen);
        assertEquals(map.learned, back.learned);
        assertEquals(map.layout, back.layout);
        assertEquals(0, RemoteMap.parse("garbage\n\n#x\ty").chosen.size());
    }

    @Test public void layoutRoundTripsAndDropsEmpties() {
        List<List<String>> rows = RemoteMap.rows("a, b;;c+d,,e; ");
        assertEquals(Arrays.asList(Arrays.asList("a", "b"), Arrays.asList("c+d", "e")), rows);
        assertEquals("a,b;c+d,e", RemoteMap.layout(rows));
    }

    @Test public void slotForPrefersTheKeycode() {
        assertEquals("297", RemoteMap.slotFor(297, 12));
        assertEquals("scan:490", RemoteMap.slotFor(0, 490));
        assertNull(RemoteMap.slotFor(0, 0));
    }
}
