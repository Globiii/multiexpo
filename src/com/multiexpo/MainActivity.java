package com.multiexpo;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.sony.scalar.sysutil.ScalarInput;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashSet;

/**
 * Shooting screen: live view on whichever display the camera uses, the info line, and the exposure dials.
 * Milestone 2: each full press takes one picture, and the file the camera writes for it is found and logged
 * (shutter and frame tracking as in AnalogSim: a FIFO of shots waiting for a file, and a check of the next file
 * number on the card when the camera does not report one).
 * Milestone 3: the ghost, a screen-sized copy of the last shot over live view (GhostView); up/down set its opacity,
 * Fn turns it on and off. The frame buffer stays at the system's 16 bits: switching it to 32-bit on this screen (0.3.0)
 * left live view blank and rebooted the camera on exit, as in AnalogSim 0.2.4. Never call setColorDepth here.
 * Milestone 4: every shot is a layer of the stack (Stack), blended in linear light by Stacker; the ghost shows the
 * stack so far. Left/right choose the blend mode of the next layer, Trash undoes the last layer (one step); centre
 * then Trash twice deletes the whole stack (the single shots stay on the card). The stack survives MENU, crashes and
 * power-off.
 * Milestone 5: centre twice saves the stack as a full-resolution JPEG in the background (shooting goes on at once);
 * Fn opens the settings (SettingsView): Ghost on/off and Full-res "at save" / "per layer".
 * The camera ignores its dials while the app holds it, so dial turns are passed to CameraController.turn().
 */
public class MainActivity extends BaseActivity implements CameraController.Listener, Stacker.Listener {
    private static final int MESSAGE_MS = 4000;
    /** How long a shot may go without a reported file before the card is checked. */
    private static final int MISSING_FILE_MS = 3000;
    private static final String PREF_LAST_FILE = "lastFile";
    private static final String PREF_GHOST_ON = "ghostOn";
    private static final String PREF_GHOST_OPACITY = "ghostOpacity";
    /** Ghost opacity steps, percent; up/down move between them. */
    private static final int[] OPACITY = { 25, 50, 75 };
    private static final String PREF_BLEND_MODE = "blendMode";
    private static final String PREF_PER_LAYER = "perLayer";
    private static final String[] SETTING_LABELS = { "Ghost", "Full-res" };
    private static final String[] SETTING_HINTS = { "The stack so far over live view (up/down: opacity)",
            "At save: rendered when saved.  Per layer: after each shot (~1 min, 450 MB)" };
    /** Centre must be pressed again within this time to save. */
    private static final int CONFIRM_MS = 4000;
    private static final int SAVED_MESSAGE_MS = 8000;
    /** The auto power-off hold is renewed this often while saving (Recipe Lab: every minute). */
    private static final int APO_RENEW_MS = 60000;
    /** MENU waits at most this long for the files of shots just taken (AnalogSim's "Rewinding"). */
    private static final int LEAVE_WAIT_MS = 4000;
    /** Free card space needed to start a stack: three 10.5 MB working files and the JPEG, with margin. */
    private static final long MIN_FREE_BYTES = 100L * 1024 * 1024;

    private final Handler handler = new Handler();
    private SurfaceView surface;
    private View blackout;
    private GhostView ghost;
    private SettingsView settings;
    private int settingsRow;
    private boolean perLayer;
    /** The running save's progress, -1 if none. */
    private int savePercent = -1;
    private SharedPreferences ghostPrefs;
    private boolean ghostOn;
    private int opacityStep;
    private Stack stack;
    private Stacker stacker;
    /** Blend mode for the next layer; the default is the last one used. */
    private int blendMode;
    /** Undo is one step: after an undo, the next one needs a new layer first. */
    private boolean justUndone;
    /** Centre was pressed once: centre again saves, Trash asks to delete the stack. */
    private boolean confirmSave;
    /** Trash after centre: Trash again deletes the whole stack. */
    private boolean confirmDelete;
    private boolean leaving;
    /** MENU was pressed once while saving: the next MENU leaves. */
    private boolean menuConfirm;
    /** Between onResume and onPause: only then may the camera be kept awake. */
    private boolean resumed;
    /** The stack's preview size (width, height), to refuse a layer of another size (e.g. 16:9 after 3:2). */
    private int[] stackSize;
    private HudView hud;
    private TextView message;
    private CameraController camera;
    /** Shots taken since the app opened, numbered for the log; a shot becomes a layer when its file arrives. */
    private int shots;
    /**
     * Shots whose file has not arrived yet, oldest first. The camera writes a file about a second after the shutter,
     * so with quick shooting the next shot is already taken when a file arrives: each file belongs to the oldest
     * shot still waiting.
     */
    private final ArrayDeque<Integer> awaitingFile = new ArrayDeque<Integer>();
    /** Files already linked to a shot: RAW+JPEG may report the same base name twice. */
    private final HashSet<String> linked = new HashSet<String>();
    /**
     * Newest file number on the card and its folder. The camera sometimes writes a file without reporting it
     * (AnalogSim 0.6.2: DSC07269); then the next number after this one is that shot's file.
     */
    private String knownFolder;
    private int knownNo = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Logger.i("=== MultiExpo " + BuildInfo.version(this) + " onCreate: model=" + Build.MODEL + " sdk="
                + Build.VERSION.SDK_INT + " onCamera=" + isOnCamera());

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        surface = new SurfaceView(this);
        surface.getHolder().setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
        root.addView(surface, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));

        // The ghost over live view; under the blackout, so it disappears with live view during a shot.
        ghost = new GhostView(this);
        root.addView(ghost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
        ghostPrefs = getSharedPreferences("ghost", MODE_PRIVATE);
        ghostOn = ghostPrefs.getBoolean(PREF_GHOST_ON, true);
        opacityStep = Math.max(0, Math.min(OPACITY.length - 1, ghostPrefs.getInt(PREF_GHOST_OPACITY, 1)));
        applyGhost();
        blendMode = Math.max(0, Math.min(Blend.NAMES.length - 1, ghostPrefs.getInt(PREF_BLEND_MODE, Blend.FILM)));

        stack = new Stack(new File(getFilesDir(), "stack.json"),
                new File(Environment.getExternalStorageDirectory(), "MULTIEXP/WORK"));
        try {
            stack.load();
        } catch (IOException e) {
            Logger.e("stack could not be loaded; starting a new one", e);
        }
        Logger.i("stack: " + stack.describe() + "; heap max " + Runtime.getRuntime().maxMemory() / (1024 * 1024)
                + " MB");
        stacker = new Stacker(stack, this);
        perLayer = ghostPrefs.getBoolean(PREF_PER_LAYER, false);
        stacker.setPerLayer(perLayer);  // also starts both threads on the loaded stack

        // Covers live view from the shutter press until live view is back, so the review image is never seen.
        blackout = new View(this);
        blackout.setBackgroundColor(Theme.BLACK);
        blackout.setVisibility(View.GONE);
        root.addView(blackout, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));

        hud = new HudView(this);
        root.addView(hud, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));

        message = new TextView(this);
        Theme.pill(message);
        message.setTextSize(17);
        message.setPadding(14, 8, 14, 8);
        message.setVisibility(View.GONE);
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mp.topMargin = 48;
        root.addView(message, mp);

        settings = new SettingsView(this);
        settings.setVisibility(View.GONE);
        root.addView(settings, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));

        setContentView(root);
    }

    @Override
    protected void onDestroy() {
        stacker.close();
        ghost.close();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Logger.i("onResume");
        if (!isOnCamera())
            return;
        awaitingFile.clear();
        seedFileNumber();
        camera = new CameraController(this, getSharedPreferences("camera", MODE_PRIVATE));
        try {
            camera.open(surface.getHolder());
            camera.lockIso(0);  // changes nothing; restores an ISO a crashed run may have left changed
            camera.applyLook(null, false);
        } catch (Throwable t) {
            Logger.e("camera did not open", t);
            showMessage("Camera did not open: " + t);
            camera.release();
            camera = null;
        }
        leaving = false;
        resumed = true;
        updateInfo();
    }

    @Override
    protected void onPause() {
        Logger.i("onPause");
        resumed = false;
        keepAwake(false);  // the save stops with the app; the camera's auto power-off comes back
        handler.removeCallbacksAndMessages(null);
        if (camera != null) {
            camera.release();
            camera = null;
        }
        message.setVisibility(View.GONE);
        blackout.setVisibility(View.GONE);
        if (!awaitingFile.isEmpty())
            Logger.w("leaving with " + awaitingFile.size() + " shot(s) still waiting for a file");
        super.onPause();
    }

    // ---------------------------------------------------------------- keys

    @Override
    protected boolean onScalarKeyDown(int scanCode, KeyEvent event) {
        if (settings.getVisibility() == View.VISIBLE && event.getRepeatCount() == 0 && settingsKey(scanCode))
            return true;
        if (camera == null)
            return false;
        switch (scanCode) {
            case ScalarInput.ISV_KEY_S1_1:
                if (event.getRepeatCount() == 0)
                    camera.focus(true);
                return true;
            case ScalarInput.ISV_KEY_S1_2:
                return true;
            case ScalarInput.ISV_KEY_S2:
                if (event.getRepeatCount() == 0)
                    shutterPressed();
                return true;
            // a6500: the top dial sends DIAL_1, the rear wheel DIAL_2; DIAL_3 and KURU are other bodies' codes.
            case ScalarInput.ISV_DIAL_1_CLOCKWISE:
            case ScalarInput.ISV_DIAL_3_CLOCKWISE:
                camera.turn(false, +1);
                return true;
            case ScalarInput.ISV_DIAL_1_COUNTERCW:
            case ScalarInput.ISV_DIAL_3_COUNTERCW:
                camera.turn(false, -1);
                return true;
            case ScalarInput.ISV_DIAL_2_CLOCKWISE:
            case ScalarInput.ISV_DIAL_KURU_CLOCKWISE:
                camera.turn(true, +1);
                return true;
            case ScalarInput.ISV_DIAL_2_COUNTERCW:
            case ScalarInput.ISV_DIAL_KURU_COUNTERCW:
                camera.turn(true, -1);
                return true;
            case ScalarInput.ISV_KEY_UP:
            case ScalarInput.ISV_KEY_DOWN:
                if (event.getRepeatCount() == 0)
                    stepOpacity(scanCode == ScalarInput.ISV_KEY_UP ? +1 : -1);
                return true;
            case ScalarInput.ISV_KEY_FN:
                if (event.getRepeatCount() == 0)
                    openSettings();
                return true;
            case ScalarInput.ISV_KEY_LEFT:
            case ScalarInput.ISV_KEY_RIGHT:
                // The wheel's edge presses; turning the wheel stays an exposure dial.
                if (event.getRepeatCount() == 0)
                    stepBlendMode(scanCode == ScalarInput.ISV_KEY_RIGHT ? +1 : -1);
                return true;
            case ScalarInput.ISV_KEY_DELETE:
                if (event.getRepeatCount() == 0)
                    trashPressed();
                return true;
            case ScalarInput.ISV_KEY_ENTER:
                if (event.getRepeatCount() == 0)
                    finishPressed();
                return true;
            case ScalarInput.ISV_KEY_MODE_DIAL:
                // No settings callback reports a mode dial turn while the app holds the camera.
                camera.modeDialTurned();
                return false;
        }
        return false;
    }

    @Override
    protected boolean onScalarKeyUp(int scanCode, KeyEvent event) {
        if (camera == null)
            return false;
        switch (scanCode) {
            case ScalarInput.ISV_KEY_S1_1:
                camera.focus(false);
                return true;
            case ScalarInput.ISV_KEY_S1_2:
                return true;
            case ScalarInput.ISV_KEY_S2:
                camera.shutterReleased();
                return true;
        }
        return false;
    }

    private void shutterPressed() {
        if (stack.size() == 0 && awaitingFile.isEmpty()) {
            long free = freeCardBytes();
            if (free >= 0 && free < MIN_FREE_BYTES) {
                showMessage("Card nearly full (" + free / (1024 * 1024) + " MB free).");
                return;
            }
        }
        String blocker = camera.shootBlocker();
        if (blocker != null) {
            if (!"busy".equals(blocker))
                showMessage(blocker);
            return;
        }
        shots++;
        awaitingFile.add(shots);
        endConfirm.run();
        Logger.i("shot " + shots + " (" + Blend.NAMES[blendMode] + ")");
        blackout.setVisibility(View.VISIBLE);
        updateInfo();
        camera.takePicture();
    }

    private static long freeCardBytes() {
        return Stacker.freeCardBytes();
    }

    // ---------------------------------------------------------------- settings (Fn)

    private void openSettings() {
        settingsRow = 0;
        renderSettings();
        settings.setVisibility(View.VISIBLE);
    }

    private void renderSettings() {
        settings.set(SETTING_LABELS, new String[] { ghostOn ? "On" : "Off", perLayer ? "Per layer" : "At save" },
                SETTING_HINTS, settingsRow);
    }

    /** Keys while the settings are open. @return true if the key was used (others work as usual, e.g. shutter) */
    private boolean settingsKey(int scanCode) {
        switch (scanCode) {
            case ScalarInput.ISV_KEY_UP:
            case ScalarInput.ISV_KEY_DOWN:
                settingsRow = (settingsRow + 1) % SETTING_LABELS.length;  // two lines: up and down both switch
                renderSettings();
                return true;
            case ScalarInput.ISV_KEY_LEFT:
            case ScalarInput.ISV_KEY_RIGHT:
                if (settingsRow == 0) {
                    setGhostOn(!ghostOn);
                } else {
                    perLayer = !perLayer;
                    ghostPrefs.edit().putBoolean(PREF_PER_LAYER, perLayer).commit();
                    Logger.i("full-res: " + (perLayer ? "per layer" : "at save"));
                    stacker.setPerLayer(perLayer);
                }
                renderSettings();
                return true;
            case ScalarInput.ISV_KEY_FN:
            case ScalarInput.ISV_KEY_ENTER:
                settings.setVisibility(View.GONE);
                return true;
            case ScalarInput.ISV_KEY_S2:
                settings.setVisibility(View.GONE);
                return false;  // and shoot
        }
        return false;
    }

    // ---------------------------------------------------------------- stack

    private void stepBlendMode(int dir) {
        int n = Blend.NAMES.length;
        blendMode = (blendMode + dir + n) % n;
        ghostPrefs.edit().putInt(PREF_BLEND_MODE, blendMode).commit();
        Logger.i("blend mode " + Blend.NAMES[blendMode]);
        updateInfo();
    }

    /** A shot's file arrived: it becomes the stack's next layer, with the mode chosen now. */
    private void addLayer(String path) {
        int[] size = CardImages.previewSize(path);
        if (size == null) {
            showMessage("This shot cannot be used (no JPEG?). It is not a layer.");
            return;
        }
        if (stack.size() == 0)
            stackSize = size;
        else if (stackSize == null)
            stackSize = CardImages.previewSize(stack.snapshot()[0].file);
        if (stackSize != null && (size[0] != stackSize[0] || size[1] != stackSize[1])) {
            showMessage("Image size changed (" + size[0] + "x" + size[1] + "). Not added to the stack.");
            return;
        }
        try {
            Stack.Layer l = stack.add(path, blendMode);
            justUndone = false;
            Logger.i("layer " + stack.size() + " = " + path + " " + Blend.NAMES[l.mode] + " (id " + l.id + ")");
        } catch (IOException e) {
            Logger.e("saving the stack failed", e);
            showMessage("Could not save the stack: " + e.getMessage());
        }
        stacker.sync();
        updateInfo();
    }

    /** Trash: Undo, unless centre was just pressed (then: delete the whole stack, after one more Trash). */
    private void trashPressed() {
        if (confirmDelete) {
            endConfirm.run();
            handler.removeCallbacks(endConfirm);
            deleteStack();
        } else if (confirmSave) {
            confirmSave = false;
            confirmDelete = true;
            showMessage("Delete all " + stack.size() + " layers? Press Trash again.");
            handler.removeCallbacks(endConfirm);
            handler.postDelayed(endConfirm, CONFIRM_MS);
        } else {
            undo();
        }
    }

    /** The stack is forgotten and its working files go; the single shots on the card are not touched. */
    private void deleteStack() {
        int n = stack.size();
        try {
            stack.discard();
            Logger.i("stack deleted: " + n + " layers");
            showMessage("Stack deleted (" + n + " layers). The single shots stay on the card.");
        } catch (IOException e) {
            Logger.e("saving the stack failed", e);
            showMessage("Could not save the stack: " + e.getMessage());
        }
        stackSize = null;
        justUndone = false;
        stacker.sync();  // the ghost empties, the composite thread deletes the working files
        updateInfo();
    }

    private void undo() {
        if (stack.size() == 0) {
            showMessage("Nothing to undo.");
            return;
        }
        if (justUndone) {
            showMessage("Undo is one step. Take a new layer first.");
            return;
        }
        try {
            Stack.Layer l = stack.removeLast();
            justUndone = true;
            confirmSave = false;
            Logger.i("undo: layer " + (stack.size() + 1) + " (" + l.file + ") removed");
            showMessage("Layer " + (stack.size() + 1) + " undone.");
        } catch (IOException e) {
            Logger.e("saving the stack failed", e);
            showMessage("Could not save the stack: " + e.getMessage());
        }
        stacker.sync();
        updateInfo();
    }

    /** Centre: finish the stack. Pressed twice, saves it at full resolution in the background and starts anew. */
    private void finishPressed() {
        if (stack.size() == 0) {
            showMessage("No layers yet.");
            return;
        }
        if (!awaitingFile.isEmpty()) {
            showMessage("Waiting for the last picture...");
            return;
        }
        if (!confirmSave) {
            confirmSave = true;
            confirmDelete = false;
            showMessage("Centre again: save " + stack.size() + " layers.  Trash: delete all.");
            handler.removeCallbacks(endConfirm);
            handler.postDelayed(endConfirm, CONFIRM_MS);
            return;
        }
        confirmSave = false;
        handler.removeCallbacks(endConfirm);
        int n = stack.size();
        try {
            Stack.SaveJob job = stack.finish();
            Logger.i("save " + job.id + " queued: " + n + " layers, " + (job.slot >= 0 ? "per-layer composite"
                    + " ready" : "rendered from the files") + "; " + stack.describe());
            showMessage("Saving " + n + " layers in the background. New stack.");
        } catch (IOException e) {
            Logger.e("saving the stack failed", e);
            showMessage("Could not save the stack: " + e.getMessage());
        }
        stackSize = null;
        justUndone = false;
        stacker.sync();  // the ghost empties, the save starts
        updateInfo();
    }

    private final Runnable endConfirm = new Runnable() {
        public void run() {
            confirmSave = false;
            confirmDelete = false;
        }
    };

    public void onGhost(Bitmap b, int layers) {
        ghost.setBitmap(b);
        updateInfo();
    }

    public void onProgress(int percent) {
        savePercent = percent;
        updateInfo();
    }

    public void onSaved(File file, int layers) {
        showMessage("Ready: MULTIEXP/" + file.getParentFile().getName() + "/" + file.getName() + " (" + layers
                + " layers)", SAVED_MESSAGE_MS);
        updateInfo();
    }

    public void onError(String text) {
        showMessage(text);
        updateInfo();
    }

    // ---------------------------------------------------------------- leaving

    /** MENU: the stack is kept; shots whose file has not arrived yet are waited for (max LEAVE_WAIT_MS). */
    @Override
    protected void onMenuKeyUp() {
        if (settings.getVisibility() == View.VISIBLE) {
            settings.setVisibility(View.GONE);
            return;
        }
        if (stack.jobCount() > 0 && !menuConfirm) {
            // leaving stops the save; it starts again from the beginning next time (0.5.0: users left mid-save)
            menuConfirm = true;
            showMessage("Saving " + Math.max(0, savePercent) + "%. Leaving restarts it next time. MENU again to "
                    + "leave.");
            handler.removeCallbacks(endMenuConfirm);
            handler.postDelayed(endMenuConfirm, CONFIRM_MS);
            return;
        }
        if (stack.jobCount() > 0)
            Logger.i("MENU while saving: the save starts again at the next start");
        if (awaitingFile.isEmpty() || leaving) {
            super.onMenuKeyUp();
            return;
        }
        leaving = true;
        Logger.i("MENU: waiting for " + awaitingFile.size() + " file(s) before leaving");
        showMessage("Keeping the last picture...");
        handler.postDelayed(leaveNow, LEAVE_WAIT_MS);
    }

    private final Runnable endMenuConfirm = new Runnable() {
        public void run() { menuConfirm = false; }
    };

    private final Runnable leaveNow = new Runnable() {
        public void run() {
            if (!awaitingFile.isEmpty())
                Logger.w("leaving without the file of " + awaitingFile.size() + " shot(s)");
            finish();
        }
    };

    // ---------------------------------------------------------------- ghost

    /** Up/down: one opacity step; when the ghost is off, the first press only turns it on. */
    private void stepOpacity(int dir) {
        if (!ghostOn) {
            setGhostOn(true);
            return;
        }
        opacityStep = Math.max(0, Math.min(OPACITY.length - 1, opacityStep + dir));
        ghostPrefs.edit().putInt(PREF_GHOST_OPACITY, opacityStep).commit();
        applyGhost();
        Logger.i("ghost opacity " + OPACITY[opacityStep] + "%");
    }

    private void setGhostOn(boolean on) {
        ghostOn = on;
        ghostPrefs.edit().putBoolean(PREF_GHOST_ON, on).commit();
        applyGhost();
        Logger.i("ghost " + (on ? "on" : "off"));
    }

    private void applyGhost() {
        ghost.setOpacity(OPACITY[opacityStep]);
        ghost.setVisibility(ghostOn ? View.VISIBLE : View.GONE);
        updateInfo();
    }

    // ---------------------------------------------------------------- files

    /**
     * Finds the newest file on the card: from the last file the app linked, count up while the next number exists.
     * A few file checks; photos taken outside the app are counted too.
     */
    private void seedFileNumber() {
        knownNo = -1;
        String last = getSharedPreferences("files", MODE_PRIVATE).getString(PREF_LAST_FILE, null);
        if (last == null || CardNames.number(last) < 0)
            return;  // no baseline yet: the first reported file gives one
        knownFolder = CardNames.folder(last);
        knownNo = CardNames.number(last);
        int start = knownNo;
        while (knownNo - start < 500 && onCard(CardNames.path(knownFolder, knownNo + 1)))
            knownNo++;
        Logger.d("newest file on card: " + CardNames.path(knownFolder, knownNo) + " (from " + last + ")");
    }

    private static boolean onCard(String path) {
        File root = android.os.Environment.getExternalStorageDirectory();
        return new File(root, path + ".JPG").exists() || new File(root, path + ".ARW").exists();
    }

    private void noteFileNumber(String path) {
        int n = CardNames.number(path);
        if (n < 0)
            return;
        String folder = CardNames.folder(path);
        if (!folder.equals(knownFolder) || n > knownNo) {
            knownFolder = folder;
            knownNo = n;
        }
    }

    /** A shot whose file was not reported: take the next file number on the card, if it is there. */
    private final Runnable checkMissingFile = new Runnable() {
        public void run() {
            if (awaitingFile.isEmpty() || knownNo < 0)
                return;
            String next = CardNames.path(knownFolder, knownNo + 1);
            if (onCard(next)) {
                Logger.w("shot " + awaitingFile.peek() + ": camera did not report its file; found " + next + " on the card");
                onImageStored(next, "");
            } else {
                Logger.w("shot " + awaitingFile.peek() + ": no file reported and " + next + " not on the card");
            }
        }
    };

    // ---------------------------------------------------------------- camera callbacks

    public void onExposureChanged(CameraController c) {
        updateInfo();
    }

    public void onShotDone(boolean ok) {
        if (ok) {
            handler.removeCallbacks(checkMissingFile);
            handler.postDelayed(checkMissingFile, MISSING_FILE_MS);
        }
        if (!ok && !awaitingFile.isEmpty()) {
            // No picture means no file: the shot must not take the next shot's file.
            int lost = awaitingFile.pollLast();
            Logger.w("shot " + lost + ": the camera reported no picture");
        }
        // A short dark gap after the shot, like a mirror blackout, then live view again.
        handler.postDelayed(new Runnable() {
            public void run() { blackout.setVisibility(View.GONE); }
        }, 300);
    }

    public void onImageStored(String path, String takenAt) {
        noteFileNumber(path);
        if (!linked.add(path)) {
            Logger.d("file " + path + " already linked");
            return;
        }
        getSharedPreferences("files", MODE_PRIVATE).edit().putString(PREF_LAST_FILE, path).commit();
        Integer shot = awaitingFile.poll();
        if (shot == null) {
            Logger.w("file " + path + " stored with no shot waiting; not linked");
            return;
        }
        Logger.i("shot " + shot + " <- " + path + (takenAt.length() > 0 ? " taken " + takenAt : ""));
        addLayer(path);
        if (leaving && awaitingFile.isEmpty()) {
            handler.removeCallbacks(leaveNow);
            handler.postDelayed(leaveNow, 300);  // RAW+JPEG may report the same name once more
        }
        // The check belonged to this shot; the next shot waiting (if any) gets its own full wait.
        handler.removeCallbacks(checkMissingFile);
        if (!awaitingFile.isEmpty())
            handler.postDelayed(checkMissingFile, MISSING_FILE_MS);
    }

    private void updateInfo() {
        if (hud == null)
            return;  // onCreate: the ghost is set up before the info line exists
        if (camera != null)
            hud.set(camera.modeLabel(), camera.shutterText(), camera.apertureText(), camera.isoText(),
                    status());
        else
            hud.set("", "", "", "", status());
        hud.setSave(saveStatus(), stack != null && stack.jobCount() > 0 ? Math.max(0, savePercent) : -1);
        keepAwake(resumed && stack != null && stack.jobCount() > 0);
    }

    private String status() {
        int layers = stack == null ? 0 : stack.size() + awaitingFile.size();
        StringBuilder s = new StringBuilder();
        s.append(layers == 1 ? "1 layer" : layers + " layers");
        if (perLayer && stack != null && stack.pending() > 0)
            s.append(" (" + stack.pending() + " to blend)");
        s.append("  ·  ").append(Blend.NAMES[blendMode]);
        s.append("  ·  ghost ").append(ghostOn ? OPACITY[opacityStep] + "%" : "off");
        return s.toString();
    }

    /** While a save runs: no auto power-off and the screen stays on; afterwards the camera's own settings again. */
    private void keepAwake(boolean on) {
        if (on == AutoPowerOff.held())
            return;
        AutoPowerOff.set(this, on);
        if (on) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            handler.postDelayed(renewAwake, APO_RENEW_MS);
        } else {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            handler.removeCallbacks(renewAwake);
        }
    }

    private final Runnable renewAwake = new Runnable() {
        public void run() {
            if (!AutoPowerOff.held())
                return;
            AutoPowerOff.set(MainActivity.this, true);
            handler.postDelayed(this, APO_RENEW_MS);
        }
    };

    /** The band on top while saves run in the background, e.g. "Saving 2 layers  35%  (1 more waiting)". */
    private String saveStatus() {
        Stack.SaveJob job = stack == null ? null : stack.firstJob();
        if (job == null)
            return "";
        int more = stack.jobCount() - 1;
        return "Saving " + job.layers.length + " layers  " + (savePercent >= 0 ? savePercent + "%" : "starting")
                + (more > 0 ? "  (" + more + " more waiting)" : "");
    }

    private void showMessage(String text) {
        showMessage(text, MESSAGE_MS);
    }

    private void showMessage(String text, int ms) {
        Logger.i("message: " + text);
        message.setText(text);
        message.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideMessage);
        handler.postDelayed(hideMessage, ms);
    }

    private final Runnable hideMessage = new Runnable() {
        public void run() { message.setVisibility(View.GONE); }
    };
}
