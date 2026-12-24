package com.agentjpaz.nopaz;

import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/** The sheet that makes a timer, or changes, moves or deletes one. */
final class TimerSheet {
    static final String[] COLORS = {
        "#22c58b", "#e8705f", "#ff2f2f", "#6b7cff", "#e8a33d", "#35b8d4", "#c77dff", "#ff7eb6", "#e9ebf0"};
    private static final int ON_WIDGET = 3;

    private final MainActivity activity;
    private final BottomSheetDialog dialog;
    private final JSONObject config;
    private final JSONArray presets;
    private final int index; // -1: a new one

    private TimerSheet(MainActivity activity, int index) {
        this.activity = activity;
        this.index = index;
        config = Store.config(activity);
        presets = Store.presets(activity);
        dialog = new BottomSheetDialog(activity);
        dialog.setContentView(R.layout.sheet_timer);
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.getBehavior().setSkipCollapsed(true);
    }

    static void show(MainActivity activity, int index) {
        new TimerSheet(activity, index).fill();
    }

    static int color(String hex) {
        try {
            return Color.parseColor(hex);
        } catch (IllegalArgumentException e) {
            return Color.parseColor(COLORS[3]);
        }
    }

    private void fill() {
        JSONObject preset = presets.optJSONObject(index);
        boolean exists = preset != null;
        dialog.<TextView>findViewById(R.id.title).setText(exists ? R.string.change_timer : R.string.new_timer);
        if (exists) {
            text(R.id.label).setText(preset.optString("label"));
            text(R.id.length).setText(minutes(preset.optInt("seconds")));
        }

        ChipGroup icons = dialog.findViewById(R.id.icons);
        JSONObject drawings = Store.asset(activity, "icons.json");
        String icon = exists ? preset.optString("icon") : "clock";
        int tint = activity.getColor(R.color.text);
        for (Iterator<String> names = drawings.keys(); names.hasNext(); ) {
            String name = names.next();
            Chip chip = choice(icons, name, name, name.equals(icon));
            chip.setChipIcon(new BitmapDrawable(activity.getResources(), PazWidget.icon(activity, drawings, name, 24, tint)));
        }
        ChipGroup colors = dialog.findViewById(R.id.colors);
        String color = exists ? preset.optString("color") : COLORS[3];
        for (int i = 0; i < COLORS.length; i++) {
            Chip chip = choice(colors, COLORS[i], activity.getString(R.string.color_number, i + 1),
                    COLORS[i].equalsIgnoreCase(color));
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(color(COLORS[i]));
            chip.setChipIcon(dot);
        }

        dialog.findViewById(R.id.places).setVisibility(exists ? View.VISIBLE : View.GONE);
        dialog.findViewById(R.id.delete).setVisibility(exists ? View.VISIBLE : View.INVISIBLE);
        dialog.findViewById(R.id.earlier).setEnabled(index > 0);
        dialog.findViewById(R.id.later).setEnabled(index < presets.length() - 1);
        dialog.findViewById(R.id.earlier).setOnClickListener(view -> save(-1));
        dialog.findViewById(R.id.later).setOnClickListener(view -> save(1));
        dialog.findViewById(R.id.save).setOnClickListener(view -> save(0));
        dialog.findViewById(R.id.cancel).setOnClickListener(view -> dialog.dismiss());
        dialog.findViewById(R.id.delete).setOnClickListener(view -> delete());
        dialog.show();
    }

    /** One chip to choose. Its tag is what gets saved. */
    private Chip choice(ChipGroup group, String value, String name, boolean checked) {
        Chip chip = (Chip) dialog.getLayoutInflater().inflate(R.layout.item_choice, group, false);
        chip.setId(View.generateViewId());
        chip.setTag(value);
        chip.setContentDescription(name);
        chip.setChipIconTint(null);
        group.addView(chip);
        chip.setChecked(checked);
        return chip;
    }

    private String chosen(int group) {
        ChipGroup chips = dialog.findViewById(group);
        View chip = chips.findViewById(chips.getCheckedChipId());
        return chip == null ? null : (String) chip.getTag();
    }

    /** Saves the timer, `by` places from where it was. */
    private void save(int by) {
        float minutes;
        try {
            minutes = Float.parseFloat(text(R.id.length).getText().toString().trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            minutes = 0;
        }
        TextInputLayout box = dialog.findViewById(R.id.length_box);
        if (!(minutes > 0 && minutes <= 1440)) {
            box.setError(activity.getString(R.string.minutes_wrong));
            return;
        }
        String label = text(R.id.label).getText().toString().trim();
        try {
            JSONObject preset = new JSONObject()
                    .put("label", label.isEmpty() ? activity.getString(R.string.unnamed) : label)
                    .put("seconds", Math.max(1, Math.round(minutes * 60)))
                    .put("icon", chosen(R.id.icons))
                    .put("color", chosen(R.id.colors));
            int place = index < 0 ? presets.length() : index + by;
            JSONArray moved = new JSONArray();
            for (int i = 0; i < presets.length(); i++) {
                if (i != index) {
                    moved.put(presets.get(i));
                }
            }
            JSONArray all = new JSONArray();
            for (int i = 0; i <= moved.length(); i++) {
                if (i == place) {
                    all.put(preset);
                }
                if (i < moved.length()) {
                    all.put(moved.get(i));
                }
            }
            Store.save(activity, config.put("presets", all));
            dialog.dismiss();
            activity.draw();
            if (by != 0) {
                activity.say(activity.getString(
                        place < ON_WIDGET ? R.string.now_number_widget : R.string.now_number, place + 1));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void delete() {
        String before = config.toString();
        String label = presets.optJSONObject(index).optString("label");
        presets.remove(index);
        try {
            Store.save(activity, config.put("presets", presets));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        dialog.dismiss();
        activity.draw();
        activity.say(activity.getString(R.string.deleted, label)).setAction(R.string.undo, view -> {
            try {
                Store.save(activity, new JSONObject(before));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
            activity.draw();
        });
    }

    private TextView text(int id) {
        return dialog.findViewById(id);
    }

    /** 90 seconds is "1.5", 600 is "10". */
    private static String minutes(int seconds) {
        return seconds % 60 == 0 ? String.valueOf(seconds / 60) : String.valueOf(Math.round(seconds / 6f) / 10f);
    }
}
