package com.multiexpo;

import android.content.SharedPreferences;
import android.hardware.Camera;
import android.os.Handler;
import android.os.Looper;
import android.util.Pair;
import android.view.SurfaceHolder;

import com.sony.scalar.hardware.CameraEx;

/**
 * Wraps Sony's CameraEx: live view and the current shutter speed, aperture and ISO.
 *
 * Lifecycle, as in TimeLapse and Recipe Lab: open() in onResume, attach the surface when it exists,
 * release() in onPause. What the app attaches to the camera while it is open (listeners, the picture review control)
 * is detached again in release().
 *
 * Camera settings it can change: ISO (lockIso) and live look parameters (applyLook). MultiExpo 0.1 changes neither.
 * The values the camera had are written to preferences first and set back in release(); if the app dies in between,
 * the next open() restores them. The camera writes some live values (exposure compensation, WB fine-tune) into its
 * settings store itself (Recipe Lab DEVELOPMENT.md), which is why every key is put back explicitly rather than left
 * to expire.
 */
public class CameraController implements SurfaceHolder.Callback {
    public interface Listener {
        void onExposureChanged(CameraController camera);

        /** The exposure is done (ok) or the camera refused/cancelled it; live view is back either way. */
        void onShotDone(boolean ok);

        /** The camera finished writing a file of the last shot. RAW+JPEG gives two calls. */
        void onImageStored(String path, String takenAt);
    }

    /** If the shutter gets no callback, release it and bring live view back after this long. */
    private static final int SHOT_TIMEOUT_MS = 4000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private CameraEx cameraEx;
    private Camera camera;
    private SurfaceHolder holder;

    // Current values, raw from the camera (see Exposure for units).
    private int shutterN, shutterD, apertureX100, isoSetting, isoAuto;
    private String sceneMode;
    private String lastRead, lastPosted;
    private String driveMode, storageFormat;
    private CameraEx.AutoPictureReviewControl review;
    private boolean shooting;
    /** ISO the app wants, as the camera can shoot it; 0 = no lock. */
    private int lockedIso;
    private final SharedPreferences prefs;
    private static final String PREF_RESTORE_ISO = "restoreIso";
    private static final String PREF_RESTORE_LOOK = "restoreLook";
    private static boolean paramsLogged;

    public CameraController(Listener listener, SharedPreferences prefs) {
        this.listener = listener;
        this.prefs = prefs;
    }

    public void open(SurfaceHolder holder) {
        cameraEx = CameraEx.open(0, null);
        camera = cameraEx.getNormalCamera();
        readAll(camera.getParameters());
        cameraEx.setShutterSpeedChangeListener(new CameraEx.ShutterSpeedChangeListener() {
            public void onShutterSpeedChange(CameraEx.ShutterSpeedInfo info, CameraEx c) {
                Logger.d("shutter change n=" + info.currentShutterSpeed_n + " d=" + info.currentShutterSpeed_d);
                shutterN = info.currentShutterSpeed_n;
                shutterD = info.currentShutterSpeed_d;
                changed();
            }
        });
        cameraEx.setApertureChangeListener(new CameraEx.ApertureChangeListener() {
            public void onApertureChange(CameraEx.ApertureInfo info, CameraEx c) {
                Logger.d("aperture change " + info.currentAperture);
                apertureX100 = info.currentAperture;
                changed();
            }
        });
        cameraEx.setAutoISOSensitivityListener(new CameraEx.AutoISOSensitivityListener() {
            public void onChanged(int iso, CameraEx c) {
                if (iso != isoAuto)
                    Logger.d("auto ISO " + iso);
                isoAuto = iso;
                changed();
            }
        });
        // Catches a manual ISO or mode-dial change, which have no listener of their own.
        cameraEx.setSettingChangedListener(new CameraEx.SettingChangedListener() {
            public void onChanged(int[] types, Camera.Parameters params, CameraEx c) {
                Logger.d("settings changed " + java.util.Arrays.toString(types));
                readAll(params != null ? params : camera.getParameters());
                changed();
            }
        });

        cameraEx.setShutterListener(new CameraEx.ShutterListener() {
            public void onShutter(final int status, CameraEx c) {
                main.post(new Runnable() {
                    public void run() { shotFinished(status == CameraEx.ShutterListener.STATUS_OK, "onShutter status " + status); }
                });
            }
        });
        cameraEx.setStoreImageCompleteListener(new CameraEx.StoreImageCompleteListener() {
            public void onDone(int status, CameraEx.StoreImageInfo info, CameraEx c) {
                // a6500: DirectoryName "DCIM/100MSDCF/", FileName "DSC07180" (no extension).
                final String path = info == null || info.FileName == null ? null
                        : cardPath(info.DirectoryName, info.FileName);
                final String taken = info == null ? "" : String.format("%04d-%02d-%02d %02d:%02d:%02d",
                        info.CaptureDateYear, info.CaptureDateMonth, info.CaptureDateDay,
                        info.CaptureDateHour, info.CaptureDateMinute, info.CaptureDateSecond);
                Logger.i("image stored: status " + status + " " + path + " taken " + taken
                        + (info == null ? "" : " dirNo " + info.DirectoryNo + " fileNo " + info.FileNo
                        + " mediaId " + info.MediaId));
                if (path == null)
                    return;
                main.post(new Runnable() {
                    public void run() {
                        if (cameraEx != null)
                            listener.onImageStored(path, taken);
                    }
                });
            }
        });
        // With a review control attached, the review image goes to the app's own surface instead of the camera's
        // screen (TimeLapse). The app covers it with black and cancels it as soon as it starts.
        review = new CameraEx.AutoPictureReviewControl();
        try {
            Logger.i("review times supported " + java.util.Arrays.toString(review.getPictureReviewSupportedTimes())
                    + ", current " + review.getPictureReviewTime());
        } catch (Throwable t) {
            Logger.w("review times unreadable", t);
        }
        review.setPictureReviewStartListener(new CameraEx.PictureReviewStartListener() {
            public void onStart(CameraEx c) {
                Logger.d("picture review started; cancelling it");
                try { review.cancelAutoPictureReview(); } catch (Throwable t) { Logger.w("cancel review", t); }
            }
        });
        cameraEx.setAutoPictureReviewControl(review);

        this.holder = holder;
        holder.addCallback(this);
        if (holder.getSurface() != null && holder.getSurface().isValid())
            surfaceCreated(holder);
        changed();
    }

    /**
     * Sets the camera to a fixed ISO (the nearest it supports). The camera's own ISO is saved first, unless an
     * earlier run already saved one and never got to restore it: that older value is the user's.
     * @param iso the wanted ISO; 0 releases the lock (and restores, if a restore is pending).
     */
    public void lockIso(int iso) {
        if (camera == null)
            return;
        if (iso <= 0) {
            restoreIso();
            return;
        }
        try {
            Camera.Parameters params = camera.getParameters();
            CameraEx.ParametersModifier m = cameraEx.createParametersModifier(params);
            int[] supported = toArray(m.getSupportedISOSensitivities());
            int target = nearestSupported(iso, supported);
            int before = m.getISOSensitivity();
            Logger.i("ISO lock: wanted " + iso + " -> " + target + ", camera " + before
                    + ", supported " + java.util.Arrays.toString(supported));
            if (!prefs.contains(PREF_RESTORE_ISO))
                prefs.edit().putInt(PREF_RESTORE_ISO, before).commit();  // on disk before the camera changes
            lockedIso = target;
            if (before != target) {
                m.setISOSensitivity(target);
                camera.setParameters(params);
            }
            readAll(camera.getParameters());
            if (isoSetting != target)
                Logger.w("ISO lock: camera reads " + isoSetting + " after setting " + target);
            changed();
        } catch (Throwable t) {
            Logger.e("ISO lock failed", t);
        }
    }

    public int lockedIso() {
        return lockedIso;
    }

    /** Puts back the ISO saved by lockIso, if any. */
    private void restoreIso() {
        lockedIso = 0;
        if (camera == null || !prefs.contains(PREF_RESTORE_ISO))
            return;
        int iso = prefs.getInt(PREF_RESTORE_ISO, 0);
        try {
            Camera.Parameters params = camera.getParameters();
            CameraEx.ParametersModifier m = cameraEx.createParametersModifier(params);
            if (m.getISOSensitivity() != iso) {
                m.setISOSensitivity(iso);
                camera.setParameters(params);
            }
            Logger.i("ISO restored to " + (iso == 0 ? "AUTO" : String.valueOf(iso)));
            prefs.edit().remove(PREF_RESTORE_ISO).commit();
        } catch (Throwable t) {
            Logger.e("restoring ISO " + iso + " failed; will retry on next open", t);
        }
    }

    /** The supported ISO closest to wanted (ties go to the lower one); 0 (AUTO) is never picked. */
    static int nearestSupported(int wanted, int[] supported) {
        if (supported == null || supported.length == 0)
            return wanted;
        int best = -1;
        for (int s : supported) {
            if (s <= 0)
                continue;  // 0 = AUTO
            if (best < 0 || Math.abs(s - wanted) < Math.abs(best - wanted)
                    || Math.abs(s - wanted) == Math.abs(best - wanted) && s < best)
                best = s;
        }
        return best < 0 ? wanted : best;
    }

    private static int[] toArray(java.util.List<?> list) {
        if (list == null)
            return new int[0];
        int[] a = new int[list.size()];
        for (int i = 0; i < a.length; i++)
            a[i] = list.get(i) instanceof Integer ? (Integer) list.get(i) : 0;
        return a;
    }

    /**
     * Sets a look's live parameters. Keys the camera does not have are skipped. The camera's own values are saved
     * first, unless an earlier run's are still waiting to be restored (those are the user's).
     * @param wanted Looks.params(stock), or null to release the look (and restore, if a restore is pending)
     * @param jpegOnly the stock is a Picture Effect: the camera drops effects with RAW, so shoot JPEG
     * @return a note for the user (e.g. "JPEG only"), or null
     */
    public String applyLook(java.util.Map<String, String> wanted, boolean jpegOnly) {
        if (camera == null)
            return null;
        if (wanted == null) {
            restoreLook();
            return null;
        }
        String note = null;
        try {
            Camera.Parameters params = camera.getParameters();
            if (!paramsLogged) {
                paramsLogged = true;  // once per process: the full list helps map this body's keys
                Logger.d("camera parameters: " + params.flatten());
            }
            java.util.LinkedHashMap<String, String> set = new java.util.LinkedHashMap<String, String>(wanted);
            if (jpegOnly && !"jpeg".equals(params.get("storage-fmt"))) {
                set.put("storage-fmt", "jpeg");
                note = "Picture Effect set: shooting JPEG only.";
            }
            StringBuilder saved = new StringBuilder();
            for (java.util.Iterator<java.util.Map.Entry<String, String>> it = set.entrySet().iterator(); it.hasNext(); ) {
                java.util.Map.Entry<String, String> e = it.next();
                String before = params.get(e.getKey());
                if (before == null) {
                    Logger.w("look: camera has no " + e.getKey() + "; skipped");
                    it.remove();
                    continue;
                }
                saved.append(e.getKey()).append('=').append(before).append('\n');
            }
            if (!prefs.contains(PREF_RESTORE_LOOK))
                prefs.edit().putString(PREF_RESTORE_LOOK, saved.toString()).commit();  // on disk before any change
            for (java.util.Map.Entry<String, String> e : set.entrySet())
                params.set(e.getKey(), e.getValue());
            camera.setParameters(params);

            Camera.Parameters back = camera.getParameters();  // a dropped value throws nothing (Recipe Lab #104)
            StringBuilder dropped = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : set.entrySet())
                if (!e.getValue().equals(back.get(e.getKey())))
                    dropped.append(' ').append(e.getKey()).append(' ').append(e.getValue()).append('>').append(back.get(e.getKey()));
            Logger.i("look applied: " + set + (dropped.length() > 0 ? "; not kept:" + dropped : ""));
            readAll(back);
            changed();
        } catch (Throwable t) {
            Logger.e("applying look failed", t);
            restoreLook();
            return "The look could not be set; shooting with the camera's own settings.";
        }
        return note;
    }

    /**
     * Film auto exposure: the camera's exposure compensation set to the user's own value plus thirds (1/3 EV steps,
     * negative = darker), within the camera's range; 0 puts the user's own value back. Through applyLook, so the
     * user's value is on disk before any change and restored when the app pauses or, after a crash, at the next open.
     * @return the compensation now set, in thirds
     */
    public int setExposureOffset(int thirds) {
        if (camera == null)
            return 0;
        if (thirds == 0) {
            restoreLook();
            return ownExposureCompensation();
        }
        try {
            Camera.Parameters p = camera.getParameters();
            int target = Math.max(p.getMinExposureCompensation(),
                    Math.min(p.getMaxExposureCompensation(), ownExposureCompensation() + thirds));
            Logger.d("exposure compensation step " + p.getExposureCompensationStep() + ", range "
                    + p.getMinExposureCompensation() + ".." + p.getMaxExposureCompensation());
            java.util.HashMap<String, String> set = new java.util.HashMap<String, String>();
            set.put("exposure-compensation", String.valueOf(target));
            applyLook(set, false);
            return target;
        } catch (Throwable t) {
            Logger.e("exposure offset " + thirds + " failed", t);
            return 0;
        }
    }

    /** The user's own exposure compensation: the one saved before the app changed it, else the camera's now. */
    private int ownExposureCompensation() {
        String saved = prefs.getString(PREF_RESTORE_LOOK, null);
        if (saved != null)
            for (String line : saved.split("\n"))
                if (line.startsWith("exposure-compensation="))
                    try {
                        return Integer.parseInt(line.substring(line.indexOf('=') + 1).trim());
                    } catch (NumberFormatException e) {
                        break;
                    }
        try {
            return camera.getParameters().getExposureCompensation();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** M with a fixed ISO: the camera ignores exposure compensation, the user sets the exposure by hand. */
    public boolean manualExposure() {
        return "manual-exposure".equals(sceneMode) && isoSetting != 0;
    }

    /** Puts back the values saved by applyLook, if any. */
    private void restoreLook() {
        if (camera == null || !prefs.contains(PREF_RESTORE_LOOK))
            return;
        String saved = prefs.getString(PREF_RESTORE_LOOK, "");
        try {
            Camera.Parameters params = camera.getParameters();
            for (String line : saved.split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0)
                    params.set(line.substring(0, eq), line.substring(eq + 1));
            }
            camera.setParameters(params);
            Logger.i("look restored: " + saved.replace('\n', ' ').trim());
            prefs.edit().remove(PREF_RESTORE_LOOK).commit();
        } catch (Throwable t) {
            Logger.e("restoring look failed; will retry on next open", t);
        }
    }

    public void release() {
        restoreLook();
        restoreIso();
        if (holder != null)
            holder.removeCallback(this);
        holder = null;
        if (cameraEx != null) {
            try { cameraEx.setShutterSpeedChangeListener(null); } catch (Throwable t) {}
            try { cameraEx.setApertureChangeListener(null); } catch (Throwable t) {}
            try { cameraEx.setAutoISOSensitivityListener(null); } catch (Throwable t) {}
            try { cameraEx.setSettingChangedListener(null); } catch (Throwable t) {}
            try { cameraEx.setShutterListener(null); } catch (Throwable t) {}
            try { cameraEx.setStoreImageCompleteListener(null); } catch (Throwable t) {}
            if (shooting)
                try { cameraEx.cancelTakePicture(); } catch (Throwable t) {}
            try { cameraEx.setAutoPictureReviewControl(null); } catch (Throwable t) { Logger.w("detach review", t); }
        }
        review = null;
        shooting = false;
        try { if (camera != null) camera.stopPreview(); } catch (Throwable t) { Logger.w("stopPreview", t); }
        try { if (cameraEx != null) cameraEx.release(); } catch (Throwable t) { Logger.w("release", t); }
        camera = null;
        cameraEx = null;
        main.removeCallbacksAndMessages(null);
    }

    private void readAll(Camera.Parameters params) {
        try {
            CameraEx.ParametersModifier m = cameraEx.createParametersModifier(params);
            Pair<Integer, Integer> ss = m.getShutterSpeed();
            if (ss != null) {
                shutterN = ss.first;
                shutterD = ss.second;
            }
            apertureX100 = m.getAperture();
            isoSetting = m.getISOSensitivity();
            sceneMode = params.get("scene-mode");
            driveMode = m.getDriveMode();
            storageFormat = m.getPictureStorageFormat();
            String read = "read: shutter " + shutterN + "/" + shutterD + " aperture " + apertureX100
                    + " iso " + isoSetting + " scene-mode " + sceneMode + " drive " + driveMode
                    + " format " + storageFormat;
            if (!read.equals(lastRead))
                Logger.d(read);
            lastRead = read;
        } catch (Throwable t) {
            Logger.w("reading exposure parameters failed", t);
        }
    }

    /**
     * Listeners may arrive on a camera thread, some (auto ISO) as often as every frame; the UI is only touched on
     * the main thread, and only when the text would change.
     */
    private void changed() {
        String line = infoLine();
        if (line.equals(lastPosted))
            return;
        lastPosted = line;
        main.post(new Runnable() {
            public void run() {
                if (cameraEx != null)
                    listener.onExposureChanged(CameraController.this);
            }
        });
    }

    /**
     * The camera ignores its dials while an app holds it, so dial turns are applied here, the way the camera's own
     * default "Dial/Wheel Setup" does: M = dial shutter, wheel aperture; A = both aperture; S = both shutter;
     * P = both program shift. These are the user's own exposure choices, kept after exit like a native dial turn.
     *
     * @param wheel true for the rear control wheel, false for a dial; @param dir +1 clockwise, -1 counter-clockwise
     */
    public void turn(boolean wheel, int dir) {
        if (cameraEx == null)
            return;
        readAll(camera.getParameters());  // the mode may have changed without a callback
        String mode = Exposure.mode(sceneMode);
        try {
            if (mode.equals("M") ? !wheel : mode.equals("S")) {
                if (dir > 0) cameraEx.incrementShutterSpeed(); else cameraEx.decrementShutterSpeed();
            } else if (mode.equals("M") || mode.equals("A")) {
                if (dir > 0) cameraEx.incrementAperture(); else cameraEx.decrementAperture();
            } else if (mode.equals("P")) {
                cameraEx.adjustProgramLine(dir);
            } else {
                return;
            }
        } catch (Throwable t) {
            Logger.w("turn(" + wheel + ", " + dir + ") in mode " + sceneMode + " failed", t);
            return;
        }
        // The change listeners should report the new value; re-read anyway in case one stays silent.
        main.postDelayed(reread, 150);
    }

    /** The mode dial sends a key but no settings callback, so the mode is read back once the camera has switched. */
    public void modeDialTurned() {
        main.removeCallbacks(reread);
        main.postDelayed(reread, 300);
    }

    private final Runnable reread = new Runnable() {
        public void run() {
            if (camera == null)
                return;
            readAll(camera.getParameters());
            changed();
        }
    };

    /** "DCIM/100MSDCF/" + "DSC07180" -> "DCIM/100MSDCF/DSC07180", whatever slashes the camera adds. */
    static String cardPath(String dir, String name) {
        String d = dir == null ? "" : dir.replace('\\', '/');
        while (d.startsWith("/"))
            d = d.substring(1);
        while (d.endsWith("/"))
            d = d.substring(0, d.length() - 1);
        return d.length() == 0 ? name : d + "/" + name;
    }

    /**
     * Why the shutter must not fire now, or null if it may. The app never changes these settings itself; it asks
     * the user to. RAW alone: the in-app shutter rebooted the A6000 on it (Recipe Lab #100), and there is no JPEG
     * to develop. Drive mode: one press must be one frame.
     */
    public String shootBlocker() {
        if (camera == null)
            return "Camera not ready";
        if (shooting)
            return "busy";
        readAll(camera.getParameters());
        if ("raw".equals(storageFormat))
            return "Quality is RAW only. Set RAW & JPEG or JPEG.";
        if (driveMode != null && !"single".equals(driveMode))
            return "Drive mode is " + driveMode + ". Set Single Shooting.";
        if (lockedIso > 0 && isoSetting != lockedIso) {
            lockIso(lockedIso);  // something moved it: try once more
            if (isoSetting != lockedIso)
                return "ISO is " + (isoSetting == 0 ? "AUTO" : String.valueOf(isoSetting)) + ", the app wants "
                        + lockedIso + ". The camera did not take it.";
        }
        return null;
    }

    public boolean isShooting() {
        return shooting;
    }

    /** The exposure time set now, in ms; 0 if unknown. */
    public long exposureMs() {
        return shutterN > 0 && shutterD > 0 ? 1000L * shutterN / shutterD : 0;
    }

    /** The shutter button's full press. Call shootBlocker() first. */
    public void takePicture() {
        shooting = true;
        main.removeCallbacks(shotTimeout);
        // plus the exposure, twice (long-exposure noise reduction): a slow shutter was cancelled mid-exposure after
        // 4 s (ExposureTriangle's test, A mode at 30 s; this fix is from pmca-core, untested there too)
        main.postDelayed(shotTimeout, SHOT_TIMEOUT_MS + 2 * exposureMs());
        Logger.i("takePicture, shutter " + shutterN + "/" + shutterD);  // before the call: if the camera dies on it, this is the last line
        try {
            camera.takePicture(null, null, null);
        } catch (Throwable t) {
            Logger.e("takePicture failed", t);
            shotFinished(false, "takePicture threw");
        }
    }

    /** The shutter button's release, as Recipe Lab sends it. */
    public void shutterReleased() {
        if (shooting)
            return;  // the shot's own end releases it; cancelling mid-exposure could abort the frame
        try { if (cameraEx != null) cameraEx.cancelTakePicture(); } catch (Throwable t) {}
    }

    public void focus(boolean start) {
        if (camera == null || shooting)
            return;
        try {
            if (start) camera.autoFocus(null); else camera.cancelAutoFocus();
        } catch (Throwable t) {
            Logger.w("autofocus " + (start ? "start" : "cancel") + " refused", t);
        }
    }

    private final Runnable shotTimeout = new Runnable() {
        public void run() { shotFinished(false, "no shutter callback after " + SHOT_TIMEOUT_MS + " ms"); }
    };

    private void shotFinished(boolean ok, String why) {
        if (!shooting || cameraEx == null)
            return;
        shooting = false;
        main.removeCallbacks(shotTimeout);
        Logger.i("shot done: " + why);
        try { cameraEx.cancelTakePicture(); } catch (Throwable t) { Logger.w("cancelTakePicture", t); }
        try { if (review != null) review.cancelAutoPictureReview(); } catch (Throwable t) {}
        try { camera.startPreview(); } catch (Throwable t) { Logger.w("startPreview after shot", t); }
        listener.onShotDone(ok);
    }

    public String modeLabel() {
        return Exposure.mode(sceneMode);
    }

    public String shutterText() {
        return Exposure.shutter(shutterN, shutterD);
    }

    public String apertureText() {
        return Exposure.aperture(apertureX100);
    }

    public String isoText() {
        return Exposure.iso(isoSetting, isoAuto);
    }

    public String infoLine() {
        String mode = Exposure.mode(sceneMode);
        return (mode.length() > 0 ? mode + "   " : "")
                + Exposure.shutter(shutterN, shutterD) + "   "
                + Exposure.aperture(apertureX100) + "   "
                + Exposure.iso(isoSetting, isoAuto);
    }

    // SurfaceHolder.Callback
    public void surfaceCreated(SurfaceHolder h) {
        if (camera == null)
            return;
        try {
            camera.setPreviewDisplay(h);
            camera.startPreview();
            Logger.i("live view started");
        } catch (Throwable t) {
            Logger.e("live view did not start", t);
        }
    }

    public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {}

    public void surfaceDestroyed(SurfaceHolder h) {}
}
