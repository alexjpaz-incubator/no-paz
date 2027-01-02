package com.agentjpaz.nopaz;

import android.content.ComponentName;
import android.content.Context;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import org.json.JSONObject;

/**
 * The Quick Settings tile: one tap starts the first timer of the list, in the app itself, and a tap while that one
 * runs stops it.
 */
public final class TimerTile extends TileService {
    /** After the timers changed: the tile shows it the next time it is in view. */
    static void refresh(Context context) {
        try {
            requestListeningState(context, new ComponentName(context, TimerTile.class));
        } catch (RuntimeException e) {
            // the tile isn't added, or this Android doesn't say
        }
    }

    @Override
    public void onStartListening() {
        show();
    }

    @Override
    public void onClick() {
        Timers.toggleFirst(this);
        show();
    }

    private void show() {
        Tile tile = getQsTile();
        JSONObject first = Store.presets(this).optJSONObject(0);
        if (tile == null) {
            return;
        }
        if (first == null) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setLabel(getString(R.string.tile));
        } else {
            JSONObject running = Timers.running(this, first.optString("label"));
            tile.setState(running == null ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
            tile.setLabel(first.optString("label"));
            tile.setSubtitle(running == null ? ClockApp.length(first.optInt("seconds"))
                    : getString(R.string.tile_stop));
        }
        tile.updateTile();
    }
}
