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

/** The timers and settings, for the page and the widget alike. Until something is changed they are the web app's defaults.json. */
final class Store {
    static final int MIN_MINUTES = 5;
    static final int MAX_MINUTES = 15;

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

    static JSONObject defaults(Context context) {
        return asset(context, "defaults.json");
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

    /** How many seconds a nudge may be ignored before it rings. 0: it never rings. */
    static int ring(Context context) {
        return Math.max(0, config(context).optInt("ring", 45));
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
