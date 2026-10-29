package com.multiexpo;

import android.content.Context;
import android.content.Intent;

/**
 * Holds off the camera's auto power-off while a save runs: left alone, the camera switched itself off mid-save and the
 * save started again from the beginning at the next start (0.5.1). The camera framework's "apo" broadcast, as used by
 * TimeLapse (MIT, PMCADemo's BaseActivity.setAutoPowerOffMode) and Recipe Lab: "APO/NO" holds it, "APO/NORMAL" gives
 * it back. Recipe Lab renews the hold every minute. Rule: never leave a camera setting changed, so it is given back
 * when the saves are done, when the app pauses, and in the crash handler.
 */
final class AutoPowerOff {
    private AutoPowerOff() {}

    private static final String ACTION = "com.android.server.DAConnectionManagerService.apo";
    private static Context app;
    private static volatile boolean held;

    /** @param hold true: no auto power-off (renew it every minute); false: the camera's own setting again */
    static void set(Context c, boolean hold) {
        app = c.getApplicationContext();
        send(hold);
        if (hold != held)
            Logger.i("auto power-off " + (hold ? "held off while saving" : "back to the camera's setting"));
        held = hold;
    }

    static boolean held() {
        return held;
    }

    /** From the crash handler: give auto power-off back before the app dies. */
    static void restoreAfterCrash() {
        if (held && app != null) {
            send(false);
            held = false;
        }
    }

    private static void send(boolean hold) {
        try {
            Intent i = new Intent(ACTION);
            i.putExtra("apo_info", hold ? "APO/NO" : "APO/NORMAL");
            app.sendBroadcast(i);
        } catch (Throwable t) {
            Logger.w("auto power-off broadcast failed", t);
        }
    }
}
