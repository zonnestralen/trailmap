package io.github.zonnestralen.spits;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.media.browse.MediaBrowser;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import io.github.zonnestralen.car.CarCheck;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

/** The car screen on a real Android, with made-up TomTom answers. */
@RunWith(AndroidJUnit4.class)
public class CarTest {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());

    private static String title(MediaBrowser.MediaItem i) { return String.valueOf(i.getDescription().getTitle()); }

    @Test public void carScreen() throws Exception {
        SpitsWidget.web = url -> {
            asked.add(url);
            int min = !url.contains("departAt=now") ? 38 : url.contains("circle(52.0118") ? 41 : url.contains("51.9,4.5") ? 52 : 24;
            return "{\"routes\":[{\"summary\":{\"travelTimeInSeconds\":" + min * 60 + ",\"noTrafficTravelTimeInSeconds\":1320,\"historicTrafficTravelTimeInSeconds\":2400},\"legs\":[]}]}";
        };
        String routes = "{\"name\":\"A20-A13\",\"via\":[{\"lat\":51.9569,\"lon\":4.4372,\"r\":2500}]},{\"name\":\"N219-A12\",\"via\":[{\"lat\":52.0118,\"lon\":4.581,\"r\":1500}]}";
        SpitsAlert.prefs(c).edit().clear().commit();

        CarCheck car = new CarCheck(SpitsCar.class);
        car.quietStart();
        List<MediaBrowser.MediaItem> l = car.tiles();
        assertEquals("not set up yet: one tile that says so", 1, l.size());
        assertEquals("Open SpitsTracker on your phone to set it up", title(l.get(0)));

        SpitsAlert.prefs(c).edit().putString("config", "{\"key\":\"k\",\"home\":{\"lat\":52.158,\"lon\":4.529},\"work\":{\"lat\":51.9,\"lon\":4.5},\"workName\":\"Evides\",\"trips\":["
                + "{\"name\":\"Evides\",\"pos\":{\"lat\":51.9,\"lon\":4.5},\"main\":true,\"routes\":[" + routes + "]},"
                + "{\"name\":\"ISH\",\"pos\":{\"lat\":52.1,\"lon\":4.25},\"main\":false,\"routes\":[]}]}").commit();
        car.tap("problem", "trip0"); // a tap tries again
        l = car.tiles();
        assertEquals(3, l.size());
        assertTrue(title(l.get(0)), title(l.get(0)).endsWith("Evides: 52 min"));
        assertEquals("N219-A12 is 11 min faster", l.get(0).getDescription().getSubtitle());
        assertTrue(title(l.get(1)), title(l.get(1)).endsWith("ISH: 24 min"));
        assertTrue(title(l.get(2)), title(l.get(2)).startsWith("Leave at") && title(l.get(2)).endsWith("14 min less"));
        assertEquals("calls: 3 routes and 8 later moments", 11, asked.size());
        car.tap("trip1", "trip1");
        car.tap("later", "later");
        assertEquals("fresh numbers are not asked for again", 11, asked.size());
        Log.i("Smoke", "done");
        car.close();
    }
}
