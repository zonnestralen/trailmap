package io.github.zonnestralen.dansrooster;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.FrameLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDateTime;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Test only: draws the widget at several sizes, light on the left and dark on the right, into files/widget.png. */
public class WidgetShots extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try {
            JSONObject data = Store.data(c);
            JSONArray some = new JSONArray();
            String had = "";
            for (int k = 0; k < data.getJSONArray("lessons").length(); k++) { // the first of each style
                JSONObject l = data.getJSONArray("lessons").getJSONObject(k);
                if (l.getString("kind").equals("lesson") && !had.contains(l.getString("style") + ",")) { had += l.getString("style") + ","; some.put(l.getString("id")); }
            }
            LocalDateTime now = LocalDateTime.now(Store.ZONE);
            int[][] sizes = {{120, 60}, {150, 150}, {300, 60}, {300, 90}, {300, 160}, {360, 330}, {300, 90}};
            float d = c.getResources().getDisplayMetrics().density;
            Bitmap b = Bitmap.createBitmap((int) (780 * d), (int) (1040 * d), Bitmap.Config.ARGB_8888);
            Canvas v = new Canvas(b);
            v.drawColor(0xFF7F8FA0);
            for (int dark = 0; dark < 2; dark++) {
                Configuration o = new Configuration(c.getResources().getConfiguration());
                o.uiMode = o.uiMode & ~Configuration.UI_MODE_NIGHT_MASK | (dark == 1 ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
                Context x = c.createConfigurationContext(o);
                float y = 12;
                for (int n = 0; n < sizes.length; n++) {
                    int[] s = sizes[n];
                    List<Logic.Due> next = Logic.coming(data, n == sizes.length - 1 ? new JSONArray() : some, now, 6);
                    if (n < 5 && next.size() > n) next = next.subList(n, next.size()); // another lesson each time
                    View w = NextWidget.build(x, next, now, s[0], s[1]).apply(x, new FrameLayout(x));
                    w.measure(View.MeasureSpec.makeMeasureSpec((int) (s[0] * d), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((int) (s[1] * d), View.MeasureSpec.EXACTLY));
                    w.layout(0, 0, w.getMeasuredWidth(), w.getMeasuredHeight());
                    v.save(); v.translate((12 + dark * 385) * d, y * d); w.draw(v); v.restore();
                    y += s[1] + 12;
                }
            }
            try (FileOutputStream f = new FileOutputStream(new File(c.getFilesDir(), "widget.png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, f); }
            setResultData("drawn");
        } catch (Exception e) { setResultData("failed: " + android.util.Log.getStackTraceString(e).replace('\n', ' ')); }
    }
}
