package io.github.zonnestralen.luchtig;

import static org.junit.Assert.assertEquals;

import android.media.browse.MediaBrowser;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import io.github.zonnestralen.car.CarCheck;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

/** The car screen on a real Android, with today's real weather. */
@RunWith(AndroidJUnit4.class)
public class CarTest {
    @Test public void carScreen() throws Exception {
        CarCheck car = new CarCheck(LuchtigCar.class);
        car.quietStart();
        List<String> ids = new ArrayList<>();
        for (MediaBrowser.MediaItem i : car.tiles()) ids.add(i.getMediaId());
        assertEquals("[rain, drive, wind, radar]", ids.toString());
        for (String id : ids) car.tap(id, id);
        Log.i("Smoke", "done");
        car.close();
    }
}
