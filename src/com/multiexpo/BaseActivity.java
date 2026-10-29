package com.multiexpo;

import android.app.Activity;
import android.content.Intent;
import android.view.KeyEvent;

import com.sony.scalar.sysutil.ScalarInput;
import com.sony.scalar.sysutil.didep.Gpelibrary;

/**
 * Common PMCA plumbing, after ma1co's PMCADemo BaseActivity as used in TimeLapse by Jonas Juffinger (MIT).
 *
 * Camera-side state this class changes, and where it is restored:
 *  - frame buffer pixel format: ABGR8888 in onResume, back to RGBA4444 (the system default) in onPause.
 */
public abstract class BaseActivity extends Activity {
    public static final String TAG = "MultiExpo";
    private static final boolean SYSTEM_CALLS = false;

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Logger.installCrashHandler();
    }

    private com.sony.scalar.hardware.avio.DisplayManager displayWatcher;
    private final android.os.Handler displayHandler = new android.os.Handler();

    /** Screens keep Theme.H_SCALE current for the display in use unless they do it themselves. */
    protected boolean watchesDisplay() {
        return true;
    }

    private final Runnable displaySwitched = new Runnable() {
        public void run() {
            if (displayWatcher == null)
                return;
            if (Screen.update(displayWatcher, getWindowManager().getDefaultDisplay().getWidth(),
                    getWindowManager().getDefaultDisplay().getHeight()))
                invalidateAll(getWindow().getDecorView());
        }
    };

    private static void invalidateAll(android.view.View v) {
        v.invalidate();
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                invalidateAll(g.getChildAt(i));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isOnCamera() && watchesDisplay()) {
            try {
                displayWatcher = new com.sony.scalar.hardware.avio.DisplayManager();
                displayWatcher.setDisplayStatusListener(
                        new com.sony.scalar.hardware.avio.DisplayManager.DisplayEventListener() {
                            public void onDeviceStatusChanged(int event) {
                                if (event == com.sony.scalar.hardware.avio.DisplayManager.EVENT_SWITCH_DEVICE)
                                    displayHandler.post(displaySwitched);
                            }
                        });
                displaySwitched.run();
            } catch (Throwable t) {
                Logger.w("display watcher unavailable", t);
                displayWatcher = null;
            }
        }
        // Off since 0.2.5: Recipe Lab and Tweak, which run cleanly on the a6500, make neither call, and our exits
        // started rebooting the camera. setColorDepth(false) assumed RGBA4444 is the system default.
        if (isOnCamera() && SYSTEM_CALLS) {
            setColorDepth(true);
            notifyAppInfo();
        }
    }

    @Override
    protected void onPause() {
        displayHandler.removeCallbacks(displaySwitched);
        if (displayWatcher != null) {
            try { displayWatcher.releaseDisplayStatusListener(); } catch (Throwable t) {}
            try { displayWatcher.finish(); } catch (Throwable t) {}
            displayWatcher = null;
        }
        if (isOnCamera() && SYSTEM_CALLS)
            setColorDepth(false);
        Logger.flushSoon();
        super.onPause();
    }

    /** Sony keys arrive with a generic keyCode; the scan code says which physical control it was. */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        Logger.d("keyDown scan=" + event.getScanCode() + " (" + scanCodeName(event.getScanCode()) + ") code=" + keyCode);
        if (onScalarKeyDown(event.getScanCode(), event))
            return true;
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int scan = event.getScanCode();
        if (scan == ScalarInput.ISV_KEY_MENU || scan == ScalarInput.ISV_KEY_SK1) {
            onMenuKeyUp();
            return true;
        }
        if (onScalarKeyUp(scan, event))
            return true;
        return super.onKeyUp(keyCode, event);
    }

    protected boolean onScalarKeyDown(int scanCode, KeyEvent event) { return false; }
    protected boolean onScalarKeyUp(int scanCode, KeyEvent event) { return false; }

    /** MENU leaves the app everywhere unless a screen overrides it. */
    protected void onMenuKeyUp() {
        Logger.i("MENU: finishing " + getClass().getSimpleName());
        finish();
    }

    /** Tells the camera's app manager which activity is in front (needed for proper key routing and exit). */
    protected void notifyAppInfo() {
        Intent intent = new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
        intent.putExtra("package_name", getComponentName().getPackageName());
        intent.putExtra("class_name", getComponentName().getClassName());
        sendBroadcast(intent);
    }

    protected void setColorDepth(boolean highQuality) {
        try {
            Gpelibrary.changeFrameBufferPixel(highQuality
                    ? Gpelibrary.GS_FRAMEBUFFER_TYPE.ABGR8888
                    : Gpelibrary.GS_FRAMEBUFFER_TYPE.RGBA4444);
        } catch (Throwable t) {
            Logger.w("setColorDepth(" + highQuality + ") failed", t);
        }
    }

    /** False in the emulator, where the Sony classes do not exist. */
    public static boolean isOnCamera() {
        if (onCamera == null) {
            try {
                Class.forName("com.sony.scalar.sysutil.ScalarInput");
                onCamera = Boolean.TRUE;
            } catch (Throwable t) {
                onCamera = Boolean.FALSE;
            }
        }
        return onCamera.booleanValue();
    }
    private static Boolean onCamera;

    /** Reverse lookup of ScalarInput.ISV_* constants, for logs and the key probe. */
    public static String scanCodeName(int scanCode) {
        try {
            for (java.lang.reflect.Field f : ScalarInput.class.getFields()) {
                String n = f.getName();
                if ((n.startsWith("ISV_KEY_") || n.startsWith("ISV_DIAL_")) && f.getType() == int.class
                        && f.getInt(null) == scanCode)
                    return n.substring(4);
            }
        } catch (Throwable t) {
            // the class is missing off-camera; fall through
        }
        return "?";
    }
}
