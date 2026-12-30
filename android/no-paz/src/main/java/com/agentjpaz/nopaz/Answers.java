package com.agentjpaz.nopaz;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The ways to answer a nudge: acknowledge it ("I moved", or what the routine calls it), snooze it for a while, or
 * stop the nudges. Each has a gesture on the screen, may be a button on the notification, and may be a volume button.
 */
final class Answers {
    static final String ACK = "ack";
    static final String SNOOZE = "snooze";
    static final String STOP = "stop";
    static final String NONE = "none";
    static final String[] ALL = {ACK, SNOOZE, STOP};
    /** What a volume button can do. */
    static final String[] KEYS = {ACK, SNOOZE, STOP, NONE};

    /** The gestures: one tap, a slide to the right, a hold of a second, or three taps. */
    static final String TAP = "tap";
    static final String SLIDE = "slide";
    static final String HOLD = "hold";
    static final String TAPS = "taps";
    static final String[] GESTURES = {TAP, SLIDE, HOLD, TAPS};

    static final int[] SNOOZES = {10, 30, 60, 120, 300, 600};

    private Answers() {}

    /** What the acknowledging button says: the running routine's word, or the setting's, or "I moved". */
    static String ack(Context context) {
        String name = Routines.running(context);
        if (name == null) {
            name = Store.prefs(context).getString("routine", null); // its last nudge may still wait
        }
        if (name != null) {
            JSONArray routines = Routines.all(context);
            for (int i = 0; i < routines.length(); i++) {
                JSONObject routine = routines.optJSONObject(i);
                if (routine != null && name.equals(routine.optString("name")) && !routine.optString("ack").trim().isEmpty()) {
                    return routine.optString("ack").trim();
                }
            }
        }
        String own = Store.config(context).optString("ack").trim();
        return own.isEmpty() ? context.getString(R.string.moved) : own;
    }

    static String label(Context context, String answer) {
        return switch (answer) {
            case ACK -> ack(context);
            case SNOOZE -> context.getString(R.string.snooze);
            case STOP -> context.getString(R.string.stop);
            default -> context.getString(R.string.nothing);
        };
    }

    /** For how many seconds a snooze keeps the nudge quiet. */
    static int snooze(Context context) {
        return Math.max(5, Math.min(3600, Store.config(context).optInt("snooze", 60)));
    }

    static String gesture(Context context, String answer) {
        JSONObject gestures = Store.config(context).optJSONObject("gestures");
        String gesture = gestures == null ? TAP : gestures.optString(answer, TAP);
        return java.util.Arrays.asList(GESTURES).contains(gesture) ? gesture : TAP;
    }

    /** What a volume button does while a nudge waits: "up" acknowledges and "down" snoozes, until set otherwise. */
    static String key(Context context, boolean up) {
        JSONObject keys = Store.config(context).optJSONObject("keys");
        String answer = keys == null ? "" : keys.optString(up ? "up" : "down");
        return java.util.Arrays.asList(KEYS).contains(answer) ? answer : up ? ACK : SNOOZE;
    }

    /** True if the notification has a button for it. Acknowledging always has one. */
    static boolean onNotification(Context context, String answer) {
        JSONObject buttons = Store.config(context).optJSONObject("buttons");
        return ACK.equals(answer) || buttons == null || buttons.optBoolean(answer, true);
    }

    /** Does it. */
    static void run(Context context, String answer) {
        switch (answer) {
            case ACK -> Nudges.moved(context);
            case SNOOZE -> Nudges.snooze(context);
            case STOP -> Nudges.stop(context);
            default -> { }
        }
    }
}
