package com.agentjpaz.nopaz;

import android.content.Context;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The dialog that makes a routine, or changes or deletes one. */
final class RoutineDialog {
    static final int[] MINUTES = {1, 2, 3, 5, 10, 15, 20, 30, 45, 60};

    private RoutineDialog() {}

    /** "Weekdays, 7:00 AM", or "By hand". */
    static String when(Context context, JSONObject routine) {
        int at = routine.optInt("at", -1);
        if (at < 0) {
            return context.getString(R.string.routine_by_hand);
        }
        JSONArray days = routine.optJSONArray("days");
        List<String> names = new ArrayList<>();
        StringBuilder pattern = new StringBuilder();
        for (int day = 0; day < 7; day++) {
            boolean on = days == null || days.optBoolean(day, true);
            pattern.append(on ? '1' : '0');
            if (on) {
                names.add(DayOfWeek.of(day + 1).getDisplayName(TextStyle.SHORT, Locale.getDefault()));
            }
        }
        String which = switch (pattern.toString()) {
            case "1111111" -> context.getString(R.string.every_day);
            case "1111100" -> context.getString(R.string.weekdays);
            case "0000011" -> context.getString(R.string.weekends);
            default -> String.join(" ", names);
        };
        return context.getString(R.string.routine_when, which, SettingsPage.time(context, at));
    }

    /** For the routine at the index, or a new one at -1. */
    static void show(MainActivity activity, int index) {
        JSONArray all = Routines.all(activity);
        JSONObject old = all.optJSONObject(index);
        JSONObject routine;
        try {
            routine = old == null ? Routines.routine("", Store.minutes(activity), Store.hours(activity))
                    : new JSONObject(old.toString());
            if (old == null) {
                copyRings(activity, routine);
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        int[] at = {routine.optInt("at", -1)};
        int[] lastAt = {at[0] < 0 ? 7 * 60 : at[0]};
        float density = activity.getResources().getDisplayMetrics().density;
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(0, Math.round(8 * density), 0, 0);

        TextInputEditText name = new TextInputEditText(activity);
        name.setId(R.id.routine_name);
        name.setHint(R.string.name);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setText(routine.optString("name"));
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wide.setMargins(Math.round(20 * density), 0, Math.round(20 * density), 0);
        form.addView(name, wide);

        TextInputEditText ack = new TextInputEditText(activity);
        ack.setId(R.id.routine_ack);
        ack.setHint(R.string.routine_ack);
        ack.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        ack.setText(routine.optString("ack"));
        form.addView(ack, wide);

        TextView every = row(activity, form, R.id.routine_every, R.string.routine_every);
        every.setText(activity.getString(R.string.routine_min, routine.optInt("minutes")));
        ((View) every.getParent()).setOnClickListener(view -> {
            String[] names = new String[MINUTES.length];
            int checked = -1;
            for (int i = 0; i < MINUTES.length; i++) {
                names[i] = activity.getString(R.string.routine_min, MINUTES[i]);
                checked = MINUTES[i] == routine.optInt("minutes") ? i : checked;
            }
            activity.choose(R.string.routine_every, names, checked, which -> {
                put(routine, "minutes", MINUTES[which]);
                every.setText(names[which]);
            });
        });

        TextView lasts = row(activity, form, R.id.routine_for, R.string.routine_for);
        lasts.setText(activity.hours(routine.optInt("hours")));
        ((View) lasts.getParent()).setOnClickListener(view -> {
            String[] names = new String[MainActivity.HOURS.length];
            int checked = -1;
            for (int i = 0; i < names.length; i++) {
                names[i] = activity.hours(MainActivity.HOURS[i]);
                checked = MainActivity.HOURS[i] == routine.optInt("hours") ? i : checked;
            }
            activity.choose(R.string.routine_for, names, checked, which -> {
                put(routine, "hours", MainActivity.HOURS[which]);
                lasts.setText(names[which]);
            });
        });

        TextView rings = row(activity, form, R.id.routine_rings, R.string.routine_rings);
        int steps = routine.has("steps") ? routine.optJSONArray("steps").length() : Store.steps(activity).length();
        rings.setText(steps == 0 ? activity.getString(R.string.nothing)
                : activity.getResources().getQuantityString(R.plurals.steps, steps, steps));
        ((View) rings.getParent()).setOnClickListener(view -> {
            copyRings(activity, routine);
            rings.setText(R.string.routine_rings_now);
        });

        MaterialSwitch auto = (MaterialSwitch) activity.getLayoutInflater().inflate(R.layout.row_switch, form, false);
        auto.setId(R.id.routine_auto);
        auto.setText(R.string.routine_auto);
        auto.setChecked(at[0] >= 0);
        form.addView(auto);

        TextView time = row(activity, form, R.id.routine_at, R.string.routine_at);
        time.setText(SettingsPage.time(activity, lastAt[0]));
        View timeRow = (View) time.getParent();
        timeRow.setOnClickListener(view -> {
            MaterialTimePicker picker = new MaterialTimePicker.Builder()
                    .setTimeFormat(DateFormat.is24HourFormat(activity) ? TimeFormat.CLOCK_24H : TimeFormat.CLOCK_12H)
                    .setHour(lastAt[0] / 60)
                    .setMinute(lastAt[0] % 60)
                    .build();
            picker.addOnPositiveButtonClickListener(ok -> {
                lastAt[0] = picker.getHour() * 60 + picker.getMinute();
                time.setText(SettingsPage.time(activity, lastAt[0]));
            });
            picker.show(activity.getSupportFragmentManager(), "routine");
        });

        ChipGroup days = new ChipGroup(activity);
        days.setId(R.id.routine_days);
        days.setPadding(Math.round(20 * density), 0, Math.round(20 * density), 0);
        JSONArray on = routine.optJSONArray("days");
        for (int day = 0; day < 7; day++) {
            Chip chip = (Chip) activity.getLayoutInflater().inflate(R.layout.item_routine, days, false);
            chip.setText(DayOfWeek.of(day + 1).getDisplayName(TextStyle.SHORT, Locale.getDefault()));
            chip.setChecked(on == null || on.optBoolean(day, true));
            days.addView(chip);
        }
        form.addView(days);
        Runnable timed = () -> {
            timeRow.setVisibility(auto.isChecked() ? View.VISIBLE : View.GONE);
            days.setVisibility(auto.isChecked() ? View.VISIBLE : View.GONE);
        };
        auto.setOnCheckedChangeListener((view, checked) -> timed.run());
        timed.run();

        androidx.core.widget.NestedScrollView scroll = new androidx.core.widget.NestedScrollView(activity);
        scroll.addView(form);
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(old == null ? R.string.routine_new : R.string.routine_change)
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save, (view, which) -> {
                    String named = String.valueOf(name.getText()).trim();
                    put(routine, "name", named.isEmpty() ? activity.getString(R.string.routine_unnamed) : named);
                    put(routine, "ack", String.valueOf(ack.getText()).trim());
                    put(routine, "at", auto.isChecked() ? lastAt[0] : -1);
                    JSONArray chosen = new JSONArray();
                    for (int day = 0; day < 7; day++) {
                        chosen.put(((Chip) days.getChildAt(day)).isChecked());
                    }
                    put(routine, "days", chosen);
                    Routines.save(activity, replaced(all, index, routine));
                    activity.draw();
                });
        if (old != null) {
            dialog.setNeutralButton(R.string.delete, (view, which) -> {
                Routines.save(activity, replaced(all, index, null));
                activity.draw();
                activity.say(activity.getString(R.string.routine_deleted, old.optString("name")))
                        .setAction(R.string.undo, undo -> {
                            Routines.save(activity, all);
                            activity.draw();
                        });
            });
        }
        dialog.show();
    }

    /** The routine in place of the one at the index, or added at -1. Without a routine, that one goes. */
    private static JSONArray replaced(JSONArray all, int index, JSONObject routine) {
        JSONArray routines = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            if (i != index) {
                routines.put(all.optJSONObject(i));
            } else if (routine != null) {
                routines.put(routine);
            }
        }
        if (index < 0 && routine != null) {
            routines.put(routine);
        }
        return routines;
    }

    /** The steps and the sound as the settings page has them now. */
    private static void copyRings(Context context, JSONObject routine) {
        JSONObject config = Store.config(context);
        put(routine, "steps", Store.steps(context));
        for (String key : Routines.RINGS) {
            if (config.has(key) && !key.equals("steps")) {
                put(routine, key, config.opt(key));
            }
        }
    }

    private static void put(JSONObject routine, String key, Object value) {
        try {
            routine.put(key, value);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A row with a name and a value. Returns the value's text. */
    private static TextView row(MainActivity activity, LinearLayout form, int id, int label) {
        View row = activity.getLayoutInflater().inflate(R.layout.row_setting, form, false);
        row.setId(id);
        row.<TextView>findViewById(R.id.label).setText(label);
        form.addView(row);
        return row.findViewById(R.id.value);
    }
}
