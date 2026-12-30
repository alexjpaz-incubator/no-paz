package com.agentjpaz.nopaz;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Locale;

/** The score page: today's good and bad, by how far a nudge went before the move, and the days before. */
final class ScorePage {
    private static final int DAYS = 7;

    private final MainActivity activity;
    private final LinearLayout list;
    private String drawn; // what the page shows now

    ScorePage(MainActivity activity, LinearLayout list) {
        this.activity = activity;
        this.list = list;
    }

    void draw() {
        LocalDate today = LocalDate.now(Nudges.clock);
        JSONArray steps = Store.steps(activity);
        StringBuilder shows = new StringBuilder(today.toString()).append(steps);
        for (int back = 0; back < DAYS; back++) {
            shows.append(Score.day(activity, today.minusDays(back)));
        }
        if (shows.toString().equals(drawn)) {
            return;
        }
        drawn = shows.toString();
        list.removeAllViews();

        JSONObject day = Score.day(activity, today);
        int potatoes = day.optInt(Score.POTATO);
        View top = activity.getLayoutInflater().inflate(R.layout.score_today, list, false);
        top.<TextView>findViewById(R.id.good).setText(String.valueOf(Score.good(day)));
        top.<TextView>findViewById(R.id.bad).setText(String.valueOf(Score.bad(day)));
        TextView potato = top.findViewById(R.id.potato);
        potato.setVisibility(potatoes > 0 ? View.VISIBLE : View.GONE);
        potato.setText(potatoes > 1 ? activity.getString(R.string.potato_times, potatoes)
                : activity.getString(R.string.potato));
        list.addView(top);

        ViewGroup rows = group(R.string.score_today);
        row(rows, activity.getString(R.string.score_early), day.optInt(Score.EARLY), R.color.green);
        row(rows, activity.getString(R.string.score_nudge), day.optInt(Score.NUDGE), R.color.green);
        int levels = Math.max(steps.length(), Score.steps(day));
        for (int level = 1; level <= levels; level++) {
            JSONObject step = steps.optJSONObject(level - 1);
            row(rows, step == null ? activity.getString(R.string.score_step, level)
                    : activity.getString(R.string.score_step_after, level, activity.seconds(step.optInt("after"))),
                    day.optInt(String.valueOf(level)), level == 1 ? R.color.amber : R.color.red);
        }
        row(rows, activity.getString(R.string.score_potato), potatoes, R.color.potato);
        row(rows, activity.getString(R.string.score_snoozed), day.optInt(Score.SNOOZED), R.color.blue_light);
        hint(rows, R.string.score_hint);

        rows = group(R.string.score_days);
        for (int back = 1; back < DAYS; back++) {
            LocalDate date = today.minusDays(back);
            JSONObject before = Score.day(activity, date);
            String name = date.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault());
            String what = before.length() == 0 ? activity.getString(R.string.score_nothing)
                    : activity.getString(R.string.score_day, Score.good(before), Score.bad(before));
            int spuds = before.optInt(Score.POTATO);
            if (spuds > 0) {
                what += " · " + activity.getString(R.string.potato_short, spuds);
            }
            row(rows, name, what, spuds > 0 ? R.color.potato : R.color.muted);
        }
    }

    private ViewGroup group(int title) {
        View group = activity.getLayoutInflater().inflate(R.layout.row_group, list, false);
        group.<TextView>findViewById(R.id.title).setText(title);
        list.addView(group);
        return group.findViewById(R.id.rows);
    }

    private void row(ViewGroup rows, String label, int count, int color) {
        row(rows, label, String.valueOf(count), count > 0 ? color : R.color.muted);
    }

    private void row(ViewGroup rows, String label, String value, int color) {
        View row = activity.getLayoutInflater().inflate(R.layout.row_setting, rows, false);
        row.setClickable(false);
        row.setTag(label); // for tests to find it by
        row.<TextView>findViewById(R.id.label).setText(label);
        TextView text = row.findViewById(R.id.value);
        text.setMaxWidth(Integer.MAX_VALUE); // a day's line is longer than a setting's value
        text.setText(value);
        text.setTextColor(activity.getColor(color));
        rows.addView(row);
    }

    private void hint(ViewGroup rows, int text) {
        TextView hint = new TextView(activity);
        int side = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        hint.setPadding(side, side / 4, side, side / 4);
        hint.setText(text);
        hint.setTextColor(activity.getColor(R.color.muted));
        rows.addView(hint);
    }
}
