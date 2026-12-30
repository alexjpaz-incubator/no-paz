package com.agentjpaz.nopaz;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.Iterator;

/**
 * The score: for each day, how each nudge ended. Moving before the nudge or at it is good. Moving only once a step
 * of "If I don't move" had begun is bad, and worse with each step. A nudge that got no move at all is a potato.
 */
final class Score {
    /** Moved without a nudge. */
    static final String EARLY = "early";
    /** Moved at the nudge, before any step. The steps count on from here: "1", "2" and so on. */
    static final String NUDGE = "0";
    /** Never moved. */
    static final String POTATO = "potato";
    /** Snoozes. They are neither good nor bad: what counts is how the nudge ends. */
    static final String SNOOZED = "snoozed";
    private static final int DAYS_KEPT = 60;

    private Score() {}

    /** A nudge came. The one before it, if nobody answered it, is a potato. */
    static void nudged(Context context) {
        gaveUp(context);
        Store.prefs(context).edit().putLong("open", Nudges.clock.millis()).apply();
    }

    /** "I moved". */
    static void moved(Context context, boolean running) {
        long open = Store.prefs(context).getLong("open", 0);
        if (open == 0) {
            if (running) {
                add(context, EARLY);
            }
            return;
        }
        long waited = Nudges.clock.millis() - open;
        JSONArray steps = Store.steps(context);
        int level = 0;
        for (int i = 0; i < steps.length(); i++) {
            if (waited >= steps.optJSONObject(i).optInt("after") * 1000L) {
                level = i + 1;
            }
        }
        Store.prefs(context).edit().remove("open").apply();
        add(context, String.valueOf(level));
    }

    static void snoozed(Context context) {
        add(context, SNOOZED);
    }

    /** The nudge that waits, if any, gets no move: it was stopped, or the next one came. */
    static void gaveUp(Context context) {
        if (Store.prefs(context).getLong("open", 0) > 0) {
            Store.prefs(context).edit().remove("open").apply();
            add(context, POTATO);
        }
    }

    /** What happened on a day: counts by EARLY, NUDGE, "1", "2"…, POTATO. Empty for a day without any. */
    static JSONObject day(Context context, LocalDate day) {
        JSONObject found = all(context).optJSONObject(day.toString());
        return found == null ? new JSONObject() : found;
    }

    static int good(JSONObject day) {
        return day.optInt(EARLY) + day.optInt(NUDGE);
    }

    /** Late moves and potatoes. */
    static int bad(JSONObject day) {
        int bad = 0;
        for (Iterator<String> keys = day.keys(); keys.hasNext(); ) {
            String key = keys.next();
            if (!EARLY.equals(key) && !NUDGE.equals(key) && !SNOOZED.equals(key)) {
                bad += day.optInt(key);
            }
        }
        return bad;
    }

    /** The highest step anyone moved at on that day, or 0. */
    static int steps(JSONObject day) {
        int most = 0;
        for (Iterator<String> keys = day.keys(); keys.hasNext(); ) {
            try {
                most = Math.max(most, Integer.parseInt(keys.next()));
            } catch (NumberFormatException e) {
                // EARLY, POTATO or SNOOZED
            }
        }
        return most;
    }

    private static JSONObject all(Context context) {
        try {
            return new JSONObject(Store.prefs(context).getString("score", "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static void add(Context context, String key) {
        SharedPreferences prefs = Store.prefs(context);
        LocalDate today = LocalDate.now(Nudges.clock);
        JSONObject all = all(context);
        try {
            JSONObject day = all.optJSONObject(today.toString());
            if (day == null) {
                day = new JSONObject();
                all.put(today.toString(), day);
            }
            day.put(key, day.optInt(key) + 1);
            String oldest = today.minusDays(DAYS_KEPT).toString();
            for (Iterator<String> days = all.keys(); days.hasNext(); ) {
                if (days.next().compareTo(oldest) < 0) {
                    days.remove();
                }
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        prefs.edit().putString("score", all.toString()).apply();
    }
}
