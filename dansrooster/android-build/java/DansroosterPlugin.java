package io.github.zonnestralen.dansrooster;

import android.Manifest;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.CalendarContract;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import org.json.JSONArray;
import org.json.JSONObject;

/** The screen's door to the timetable, the reminders, the calendar and other apps. */
@CapacitorPlugin(name = "Dansrooster", permissions = @Permission(alias = "calendar", strings = {Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR}))
public class DansroosterPlugin extends Plugin {
    private interface Work { void run() throws Exception; }

    private void background(PluginCall call, Work w) {
        new Thread(() -> { try { w.run(); } catch (Exception e) { call.reject(e instanceof java.io.IOException ? "No connection with the school's timetable." : String.valueOf(e.getMessage())); } }).start();
    }

    private JSObject state() throws Exception {
        Context c = getContext();
        return JSObject.fromJSONObject(new JSONObject().put("data", Store.data(c)).put("cfg", Store.cfg(c)).put("news", Store.news(c)).put("cal", Store.object(c, "cal", "{}"))
                .put("sabaki", !Store.prefs(c).getString("sabaki", "").isEmpty()).put("holidays", new JSONArray(Logic.HOLIDAYS)).put("allowed", NotificationManagerCompat.from(c).areNotificationsEnabled()));
    }

    @PluginMethod
    public void load(PluginCall call) { background(call, () -> call.resolve(state())); }

    @PluginMethod
    public void refresh(PluginCall call) { background(call, () -> { Store.refresh(getContext()); call.resolve(state()); }); }

    /** Parties of other organisers, as far as their pages are due to be read again. */
    @PluginMethod
    public void parties(PluginCall call) { background(call, () -> { Store.parties(getContext()); call.resolve(state()); }); }

    /** The key for Sabaki goes in, and never comes back to the screen. */
    @PluginMethod
    public void setSabaki(PluginCall call) { background(call, () -> { Store.sabaki(getContext(), call.getString("key", "")); call.resolve(state()); }); }

    @PluginMethod
    public void info(PluginCall call) { background(call, () -> call.resolve(JSObject.fromJSONObject(Store.info(getContext(), call.getString("id", ""))))); }

    @PluginMethod
    public void setCfg(PluginCall call) {
        background(call, () -> {
            Store.prefs(getContext()).edit().putString("cfg", new JSONObject(call.getString("cfg", "")).toString()).apply();
            Alerts.schedule(getContext());
            call.resolve();
        });
    }

    @PluginMethod
    public void clearNews(PluginCall call) { Store.prefs(getContext()).edit().remove("news").apply(); call.resolve(); }

    @PluginMethod
    public void askNotifications(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(getContext(), "android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(getActivity(), new String[]{"android.permission.POST_NOTIFICATIONS"}, 4714);
        call.resolve();
    }

    /** The lesson that was tapped on the widget, once. */
    @PluginMethod
    public void tapped(PluginCall call) {
        String id = MainActivity.tapped;
        MainActivity.tapped = "";
        call.resolve(new JSObject().put("id", id));
    }

    /** Lets Android ask to put the widget on the home screen. */
    @PluginMethod
    public void addWidget(PluginCall call) {
        AppWidgetManager m = AppWidgetManager.getInstance(getContext());
        if (m != null && m.isRequestPinAppWidgetSupported() && m.requestPinAppWidget(new ComponentName(getContext(), NextWidget.class), null, null)) call.resolve();
        else call.reject("Your home screen does not allow this. Hold an empty spot on it, choose Widgets, then Dansrooster.");
    }

    /** Sends the reminder of the next starred lesson now. */
    @PluginMethod
    public void testReminder(PluginCall call) {
        background(call, () -> {
            Context c = getContext();
            if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) { call.reject("Notifications are off for Dansrooster in Android's settings."); return; }
            Logic.Due d = Logic.next(Store.data(c), Store.stars(c), 0, LocalDateTime.now(Store.ZONE));
            if (d == null) { call.reject("Star a lesson first."); return; }
            Alerts.reminder(c, d.lesson, true);
            call.resolve();
        });
    }

    /** Opens the browser or a navigation app. */
    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url", "");
        if (!url.startsWith("https://") && !url.startsWith("geo:")) { call.reject("Unknown link"); return; }
        try { getActivity().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); call.resolve(); } catch (Exception e) { call.reject("No app on this phone can open that."); }
    }

    // ---------- calendar ----------
    @PluginMethod
    public void addCalendar(PluginCall call) {
        if (getPermissionState("calendar") == PermissionState.GRANTED) add(call); else requestPermissionForAlias("calendar", call, "calendarAnswer");
    }

    @PermissionCallback
    private void calendarAnswer(PluginCall call) {
        if (getPermissionState("calendar") == PermissionState.GRANTED) add(call); else call.reject("Dansrooster may not use your calendar. You can allow it in Android's settings.");
    }

    private void add(PluginCall call) {
        background(call, () -> {
            Context c = getContext();
            String id = call.getString("id", ""), end = call.getString("end", ""), sig = call.getString("sig", "");
            JSONObject l = Store.lesson(c, id), cal = Store.object(c, "cal", "{}");
            ContentResolver r = c.getContentResolver();
            long calendar = -1;
            String name = "";
            try (Cursor q = r.query(CalendarContract.Calendars.CONTENT_URI, new String[]{CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME},
                    CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + ">=" + CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR + " AND " + CalendarContract.Calendars.VISIBLE + "=1", null,
                    CalendarContract.Calendars.IS_PRIMARY + " DESC, " + CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + " DESC, " + CalendarContract.Calendars._ID)) {
                if (q != null && q.moveToFirst()) { calendar = q.getLong(0); name = q.getString(1); }
            }
            if (calendar < 0) throw new Exception("No calendar found on this phone.");
            JSONArray dates = l.getJSONArray("dates"), ids = new JSONArray();
            LocalDate today = LocalDate.now(Store.ZONE);
            LocalTime from = LocalTime.parse(l.getString("time")), to = end.isEmpty() ? from.plusHours(l.getString("kind").equals("lesson") ? 1 : 4) : LocalTime.parse(end);
            remove(c, cal.optJSONObject(id));
            cal.remove(id);
            try {
                for (int i = 0; i < dates.length(); i++) {
                    LocalDate d = LocalDate.parse(dates.getString(i));
                    if (d.isBefore(today)) continue;
                    ContentValues v = new ContentValues();
                    v.put(CalendarContract.Events.CALENDAR_ID, calendar);
                    v.put(CalendarContract.Events.TITLE, l.getString("title"));
                    v.put(CalendarContract.Events.DTSTART, d.atTime(from).atZone(Store.ZONE).toInstant().toEpochMilli());
                    v.put(CalendarContract.Events.DTEND, (to.isAfter(from) ? d : d.plusDays(1)).atTime(to).atZone(Store.ZONE).toInstant().toEpochMilli());
                    v.put(CalendarContract.Events.EVENT_TIMEZONE, "Europe/Amsterdam");
                    v.put(CalendarContract.Events.EVENT_LOCATION, spot(l));
                    v.put(CalendarContract.Events.DESCRIPTION, ((l.getString("kind").equals("lesson") ? l.getString("room") : spot(l)) + "\n" + l.getString("who") + (l.optString("price").isEmpty() ? "" : "\n" + l.optString("price")) + (l.optString("url").isEmpty() ? "" : "\n" + l.optString("url")) + (l.getString("kind").equals("lesson") && dates.length() > 1 ? "\nLesson " + (i + 1) + " of " + dates.length() : "")).trim());
                    Uri u = r.insert(CalendarContract.Events.CONTENT_URI, v);
                    if (u != null) ids.put(ContentUris.parseId(u));
                }
            } finally { // also after a failure halfway, so they can still be removed
                if (ids.length() > 0) cal.put(id, new JSONObject().put("ids", ids).put("sig", sig).put("name", name));
                Store.prefs(c).edit().putString("cal", cal.toString()).apply();
            }
            if (ids.length() == 0) throw new Exception("There are no dates left to add.");
            call.resolve(state().put("added", ids.length()).put("name", name));
        });
    }

    @PluginMethod
    public void removeCalendar(PluginCall call) {
        background(call, () -> {
            Context c = getContext();
            JSONObject cal = Store.object(c, "cal", "{}");
            remove(c, cal.optJSONObject(call.getString("id", "")));
            cal.remove(call.getString("id", ""));
            Store.prefs(c).edit().putString("cal", cal.toString()).apply();
            call.resolve(state());
        });
    }

    /** "SnowWorld, Buytenparklaan 30, Zoetermeer" */
    private static String spot(JSONObject l) {
        String room = l.optString("room"), where = l.optString("where", Logic.HOME);
        return l.optBoolean("away") ? room.isEmpty() || where.startsWith(room) ? where : room + ", " + where : l.optString("kind").equals("lesson") ? where : (where.equals(Logic.HOME) ? "Dos Bailadores, " : "") + where;
    }

    /** Takes out only the events that this app put in. */
    private static void remove(Context c, JSONObject had) throws Exception {
        if (had == null) return;
        JSONArray ids = had.getJSONArray("ids");
        for (int i = 0; i < ids.length(); i++) c.getContentResolver().delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, ids.getLong(i)), null, null);
    }
}
