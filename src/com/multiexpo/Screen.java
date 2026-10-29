package com.multiexpo;

import com.sony.scalar.hardware.avio.DisplayManager;

/** Works out Theme.H_SCALE from the active display's aspect ratio (Sony avio DisplayManager.getDeviceInfo). */
public final class Screen {
    private Screen() {}

    private static String lastLog;

    /**
     * @param manager an open Sony DisplayManager
     * @param fbWidth the app's drawing width (the window), fbHeight its height
     * @return true if H_SCALE changed
     */
    public static boolean update(DisplayManager manager, int fbWidth, int fbHeight) {
        float scale = 1f;
        String device = null;
        int aspect = -1, rw = 0, rh = 0;
        try {
            device = manager.getActiveDevice();
            DisplayManager.DeviceInfo info = device == null ? null : manager.getDeviceInfo(device);
            if (info != null) {
                aspect = info.aspect;
                rw = info.res_w;
                rh = info.res_h;
            }
        } catch (Throwable t) {
            Logger.w("display info unreadable", t);
        }
        float deviceAspect = aspectOf(aspect);
        if (deviceAspect <= 0 && DisplayManager.DEVICE_ID_PANEL.equals(device))
            deviceAspect = 16f / 9f;  // the a6500's rear panel, if the camera does not say
        if (deviceAspect > 0 && fbWidth > 0 && fbHeight > 0)
            scale = Math.max(0.5f, Math.min(1.5f, ((float) fbWidth / fbHeight) / deviceAspect));
        String log = device + " aspect " + aspect + " res " + rw + "x" + rh + " -> squeeze " + scale;
        if (!log.equals(lastLog)) {
            Logger.i("display " + log);
            lastLog = log;
        }
        boolean changed = Math.abs(scale - Theme.H_SCALE) > 0.01f;
        Theme.H_SCALE = scale;
        return changed;
    }

    static float aspectOf(int a) {
        switch (a) {
            case DisplayManager.ASPECT_RATIO_3_2: return 3f / 2f;
            case DisplayManager.ASPECT_RATIO_4_3: return 4f / 3f;
            case DisplayManager.ASPECT_RATIO_16_9: return 16f / 9f;
            case DisplayManager.ASPECT_RATIO_5_3: return 5f / 3f;
            case DisplayManager.ASPECT_RATIO_11_9: return 11f / 9f;
            default: return 0f;
        }
    }
}
