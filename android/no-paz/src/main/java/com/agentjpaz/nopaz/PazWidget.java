package com.agentjpaz.nopaz;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import androidx.core.graphics.PathParser;

import org.json.JSONArray;
import org.json.JSONObject;

/** The home screen widget: the first three timers, and a title that starts and stops the nudges. */
public final class PazWidget extends AppWidgetProvider {
    private static final int[] BUTTONS = {R.id.button1, R.id.button2, R.id.button3};
    private static final int[] ICONS = {R.id.icon1, R.id.icon2, R.id.icon3};

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        manager.updateAppWidget(ids, draw(context));
    }

    static ComponentName name(Context context) {
        return new ComponentName(context, PazWidget.class);
    }

    static void refresh(Context context) {
        AppWidgetManager manager = context.getSystemService(AppWidgetManager.class);
        if (manager != null) { // some devices have no widgets
            manager.updateAppWidget(name(context), draw(context));
        }
    }

    static RemoteViews draw(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget);
        JSONObject icons = Store.asset(context, "icons.json");
        long next = Nudges.next(context);
        boolean running = next > 0;

        views.setImageViewBitmap(R.id.logo, icon(context, icons, running ? "walk" : "clock", 18,
                context.getColor(running ? R.color.green : R.color.blue)));
        views.setViewVisibility(R.id.title, running ? View.GONE : View.VISIBLE);
        views.setViewVisibility(R.id.countdown, running ? View.VISIBLE : View.GONE);
        // It counts on by itself, on the clock that says how long the phone has been on.
        views.setChronometer(R.id.countdown, SystemClock.elapsedRealtime() + next - Nudges.clock.millis(),
                context.getString(R.string.countdown), running);
        views.setChronometerCountDown(R.id.countdown, true);
        views.setContentDescription(R.id.head, context.getString(running ? R.string.tap_stop : R.string.tap_start));
        views.setOnClickPendingIntent(R.id.head, tap(context, TapActivity.toggle(context)));

        JSONArray presets = Store.presets(context);
        for (int i = 0; i < BUTTONS.length; i++) {
            JSONObject preset = presets.optJSONObject(i);
            views.setViewVisibility(BUTTONS[i], preset == null ? View.INVISIBLE : View.VISIBLE);
            if (preset != null) {
                views.setImageViewBitmap(ICONS[i], icon(context, icons, preset.optString("icon"), 22,
                        color(preset.optString("color"), context.getColor(R.color.blue))));
                views.setContentDescription(BUTTONS[i], context.getString(R.string.start_timer,
                        preset.optString("label"), ClockApp.length(preset.optInt("seconds"))));
                views.setOnClickPendingIntent(BUTTONS[i], tap(context, TapActivity.timer(context, i)));
            }
        }
        return views;
    }

    private static PendingIntent tap(Context context, Intent intent) {
        return PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The same drawings as the page, from the web app's icons.json. They are 24 units wide. */
    private static Bitmap icon(Context context, JSONObject icons, String name, int dp, int color) {
        int size = Math.round(dp * context.getResources().getDisplayMetrics().density);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(size / 24f, size / 24f);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        canvas.drawPath(PathParser.createPathFromPathData(icons.optString(name, icons.optString("clock"))), paint);
        return bitmap;
    }

    private static int color(String hex, int other) {
        try {
            return Color.parseColor(hex);
        } catch (IllegalArgumentException e) {
            return other;
        }
    }
}
