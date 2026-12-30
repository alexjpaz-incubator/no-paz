package com.agentjpaz.nopaz;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZonedDateTime;

/**
 * Routines: named sets of nudge settings, such as "Gym". Starting one puts its settings in place and starts the
 * nudges. One with a time ("at", minutes after midnight) starts by itself on its days (seven of them, from Monday).
 */
final class Routines {
    /** What a routine carries, and puts in the settings when it starts. */
    static final String[] SETS = {"minutes", "hours", "steps", "ringFor", "sound", "volume", "rising", "music"};
    /** Of those, what comes from the settings page. */
    static final String[] RINGS = {"steps", "ringFor", "sound", "volume", "rising", "music"};

    private Routines() {}

    static JSONArray all(Context context) {
        JSONArray saved = Store.config(context).optJSONArray("routines");
        if (saved != null) {
            return saved;
        }
        try {
            return new JSONArray()
                    .put(routine("Morning wakeup", 5, 1).put("ack", "I\u2019m awake").put("steps", new JSONArray()
                            .put(Store.step(30, "erratic", false)).put(Store.step(120, "erratic", true))))
                    .put(routine("Gym", 3, 2).put("steps", new JSONArray().put(Store.step(60, "strong", false))))
                    .put(routine("Leisure", 20, 4).put("steps", new JSONArray()
                            .put(Store.step(120, "gentle", false)).put(Store.step(600, "gentle", true))));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Every so many minutes, for so many hours. It starts by hand, until it is given a time. */
    static JSONObject routine(String name, int minutes, int hours) {
        try {
            return new JSONObject().put("name", name).put("minutes", minutes).put("hours", hours).put("at", -1)
                    .put("days", new JSONArray("[true,true,true,true,true,true,true]"));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static void save(Context context, JSONArray routines) {
        try {
            Store.save(context, Store.config(context).put("routines", routines));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        arm(context);
    }

    /** The name of the routine that runs, or null. */
    static String running(Context context) {
        return Nudges.running(context) ? Store.prefs(context).getString("routine", null) : null;
    }

    /** Puts the routine's settings in place and starts the nudges, over ones that run. */
    static void start(Context context, int index) {
        JSONObject routine = all(context).optJSONObject(index);
        if (routine == null) {
            return;
        }
        JSONObject config = Store.config(context);
        try {
            for (String key : SETS) {
                if (routine.has(key)) {
                    config.put(key, routine.get(key));
                }
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        Store.save(context, config);
        Nudges.start(context);
        Store.prefs(context).edit().putString("routine", routine.optString("name")).apply();
        PazWidget.refresh(context);
    }

    /** When the routine starts by itself next, after the given time. 0: never. */
    static long next(JSONObject routine, long after) {
        int at = routine.optInt("at", -1);
        JSONArray days = routine.optJSONArray("days");
        if (at < 0 || at >= 1440) {
            return 0;
        }
        ZonedDateTime now = Instant.ofEpochMilli(after).atZone(Nudges.clock.getZone());
        for (int ahead = 0; ahead <= 7; ahead++) {
            ZonedDateTime start = now.toLocalDate().plusDays(ahead).atStartOfDay(now.getZone()).plusMinutes(at);
            boolean day = days == null || days.optBoolean(start.getDayOfWeek().getValue() - 1, true);
            if (day && start.toInstant().toEpochMilli() > after) {
                return start.toInstant().toEpochMilli();
            }
        }
        return 0;
    }

    /** Sets the alarm for the routine that starts by itself next. After each change, start and restart. */
    static void arm(Context context) {
        JSONArray routines = all(context);
        long soonest = 0;
        for (int i = 0; i < routines.length(); i++) {
            long next = next(routines.optJSONObject(i), Nudges.clock.millis());
            if (next > 0 && (soonest == 0 || next < soonest)) {
                soonest = next;
            }
        }
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        PendingIntent alarm = PendingIntent.getBroadcast(context, 1,
                new Intent(context, NudgeReceiver.class).setAction(NudgeReceiver.ROUTINE)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Store.prefs(context).edit().putLong("routineAt", soonest).apply();
        if (soonest == 0) {
            alarms.cancel(alarm);
            return;
        }
        // As an alarm clock, like the nudges, so that sleep doesn't delay it. The phone shows when it is due.
        alarms.setAlarmClock(new AlarmManager.AlarmClockInfo(soonest, MainActivity.open(context)), alarm);
    }

    /** The alarm went off: the routine that is due starts. */
    static void due(Context context) {
        long due = Store.prefs(context).getLong("routineAt", 0);
        long now = Nudges.clock.millis();
        if (due > 0 && now >= due - 1000 && now < due + 10 * 60_000) { // not one that the phone slept through
            JSONArray routines = all(context);
            for (int i = 0; i < routines.length(); i++) {
                if (next(routines.optJSONObject(i), due - 1) == due) {
                    start(context, i);
                    break;
                }
            }
        }
        arm(context);
    }
}
