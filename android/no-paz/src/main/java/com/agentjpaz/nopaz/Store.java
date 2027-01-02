package com.agentjpaz.nopaz;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.FileUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** The timers and settings, for the page and the widget alike. Until something is changed they are the web app's defaults.json. */
final class Store {
    static final int MIN_MINUTES = 1;
    static final int MAX_MINUTES = 60;
    /** Everything in the settings but the timers. Without one of these, it is as it was at first. */
    static final String[] SETTINGS = {"minutes", "hours", "ring", "ringFor", "sound", "volume", "rising", "music", "vibrate", "steps",
        "quiet", "quietFrom", "quietTo", "moves", "routines", "ack", "snooze", "gestures", "keys", "buttons", "timers"};

    private Store() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("no-paz", Context.MODE_PRIVATE);
    }

    static JSONObject config(Context context) {
        String saved = prefs(context).getString("config", null);
        try {
            return saved == null ? defaults(context) : new JSONObject(saved);
        } catch (JSONException e) {
            return defaults(context);
        }
    }

    /** Saves it, and shows it on the widget. */
    static void save(Context context, JSONObject config) {
        prefs(context).edit().putString("config", config.toString()).apply();
        PazWidget.refresh(context);
    }

    private static String defaults; // read once: the screen asks four times a second

    static synchronized JSONObject defaults(Context context) {
        try {
            if (defaults == null) {
                defaults = asset(context, "defaults.json").toString();
            }
            return new JSONObject(defaults);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static JSONArray presets(Context context) {
        JSONArray presets = config(context).optJSONArray("presets");
        return presets == null ? new JSONArray() : presets;
    }

    static int minutes(Context context) {
        return Math.max(MIN_MINUTES, Math.min(MAX_MINUTES, config(context).optInt("minutes", 10)));
    }

    /** 0: until stopped. */
    static int hours(Context context) {
        return Math.max(0, config(context).optInt("hours", 8));
    }

    /** How many seconds a nudge may be ignored before the first step. 0: nothing happens. */
    static int ring(Context context) {
        JSONArray steps = steps(context);
        return steps.length() == 0 ? 0 : steps.optJSONObject(0).optInt("after");
    }

    /**
     * What happens to a nudge that is ignored, in order: "after" so many seconds, the phone vibrates ("erratic",
     * "strong", "gentle" or "off") and plays the sound or not, until the next step. Until some are saved: it vibrates
     * erratically after the old "ring" setting, and the sound starts after five minutes.
     */
    static JSONArray steps(Context context) {
        JSONObject config = config(context);
        JSONArray saved = config.optJSONArray("steps");
        List<JSONObject> steps = new ArrayList<>();
        if (saved == null) {
            int first = Math.max(0, config.optInt("ring", 45));
            if (first > 0) {
                steps.add(step(first, "erratic", false));
                steps.add(step(Math.max(300, first * 2), "erratic", true));
            }
        } else {
            for (int i = 0; i < saved.length(); i++) {
                JSONObject step = saved.optJSONObject(i);
                if (step != null && step.optInt("after") > 0) {
                    steps.add(step);
                }
            }
            steps.sort((a, b) -> a.optInt("after") - b.optInt("after"));
        }
        return new JSONArray(steps);
    }

    static JSONObject step(int after, String vibrate, boolean sound) {
        try {
            return new JSONObject().put("after", after).put("vibrate", vibrate).put("sound", sound);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How many seconds it goes on after the last step began. 0: until "I moved". */
    static int ringFor(Context context) {
        return Math.max(0, config(context).optInt("ringFor", 60));
    }

    /** "tone" is the app's own, "alarm" the phone's alarm sound, "none" is silence. Anything else is the address of a sound. */
    static String sound(Context context) {
        return config(context).optString("sound", "tone");
    }

    /** How loud it rings at most, as a percentage of the phone's alarm volume. */
    static int volume(Context context) {
        return Math.max(10, Math.min(100, config(context).optInt("volume", 100)));
    }

    /** What the sound does to music that is playing: "pause" it, "lower" it, or "mix" with it. */
    static String music(Context context) {
        return config(context).optString("music", "pause");
    }

    /** True if the ringing starts quiet and gets louder. */
    static boolean rising(Context context) {
        return config(context).optBoolean("rising", true);
    }

    /** True if no nudges come between quietFrom and quietTo, which are minutes after midnight. */
    static boolean quiet(Context context) {
        return config(context).optBoolean("quiet", false);
    }

    static int quietFrom(Context context) {
        return Math.floorMod(config(context).optInt("quietFrom", 22 * 60), 1440);
    }

    static int quietTo(Context context) {
        return Math.floorMod(config(context).optInt("quietTo", 7 * 60), 1440);
    }

    /** What the nudges say, in turn. */
    static JSONArray moves(Context context) {
        JSONArray moves = config(context).optJSONArray("moves");
        return moves == null || moves.length() == 0 ? defaults(context).optJSONArray("moves") : moves;
    }

    static JSONObject asset(Context context, String name) {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            FileUtils.copy(in, text);
            return new JSONObject(text.toString("UTF-8"));
        } catch (IOException | JSONException e) {
            throw new IllegalStateException(name, e); // it is built in
        }
    }
}
