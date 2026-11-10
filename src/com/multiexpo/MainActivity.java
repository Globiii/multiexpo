package com.multiexpo;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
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
 * stack so far. Left/right choose the blend mode of the next layer, Trash undoes the last layer (again for the one before). The stack
 * survives MENU, crashes and power-off.
 * Milestone 5: a stack is saved as a full-resolution JPEG in the background (shooting goes on at once); Fn opens the
 * settings (SettingsView).
 * Milestone 6: centre opens the finish screen (Save / Keep shooting / Discard); the Film exposure hint; the saved
 * stacks can be viewed in the app (Fn, Saved stacks); button legends on every screen, as in AnalogSim. The finish
 * screen and the viewer are one PictureScreen over live view, not activities of their own. The plan's review after
 * each layer was dropped after the 0.6.0 test: it hid live view and delayed the ghost, which shows the stack anyway.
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
    private static final String PREF_FILM_LAYERS = "filmLayers";
    private static final String[] SETTING_LABELS = { "Ghost", "Film layers", "Series", "First layer", "Saved stacks" };
    private static final String[] SETTING_HINTS = {
            "The stack so far, see-through over live view. Up/down on the shooting screen set how strong.",
            "Film darkens each layer so this many layers add up to one normal exposure. In M with a fixed "
                    + "ISO, set it yourself.",
            "One press of the shutter takes this many layers in a row, e.g. light trails with Lighten. Any "
                    + "button stops it.",
            "Start a stack with a photo that is already on the card instead of a new shot.",
            "Your saved stacks as a grid, newest first. Centre opens it here, C1 while shooting." };
    private static final int ROW_GHOST = 0, ROW_FILM = 1, ROW_SERIES = 2, ROW_FIRST = 3, ROW_SAVED = 4;
    private static final String PREF_SERIES = "series";
    /**
     * "Series" choices: layers per shutter press. No more than 10: a save keeps one decoder per layer open (about
     * 5 MB of native memory each, LEARNINGS.md), and only 5 layers were ever saved on the camera.
     */
    private static final int[] SERIES = { 1, 3, 5, 10 };
    /** "Film layers" choices: the planned stack size whose exposure Film sets; 0 = off. */
    private static final int[] FILM_LAYERS = { 2, 3, 4, 0 };
    /**
     * The shooting screen's buttons, listed in the settings (Theme.legend: "LR" and "UD" draw arrows). The shooting
     * screen itself shows only "Fn Settings" in its info line (0.7.7: the legend band took too much of live view).
     */
    private static final String[] SHOOTING_KEYS = { "LR|Mode", "UD|Ghost", "OK|Finish", "TRASH|Undo",
            "C1|Stacks", "C2|Clean", "Fn|Settings", "MENU|Exit" };
    /** MENU must be pressed again within this time to leave during a save. */
    private static final int CONFIRM_MS = 4000;
    /** PICK is the grid again, showing the card's photos to choose a first layer from. */
    private static final int SHOOTING = 0, FINISH = 1, VIEWER = 2, MODES = 3, GRID = 4, PICK = 5;
    /** The info line warns when this much of a Film stack is burnt out to white. */
    private static final int BURNT_WARN_PERCENT = 3;
    private static final String[] FINISH_OPTIONS = { "Save", "Keep shooting", "Discard" };
    private static final int SAVED_MESSAGE_MS = 8000;
    /** The auto power-off hold is renewed this often while saving (Recipe Lab: every minute). */
    private static final int APO_RENEW_MS = 60000;
    /** MENU waits at most this long for the files of shots just taken (AnalogSim's "Rewinding"). */
    private static final int LEAVE_WAIT_MS = 4000;
    /** Free card space needed to start a stack: its shots and the saved JPEG (10-15 MB each), with margin. */
    private static final long MIN_FREE_BYTES = 100L * 1024 * 1024;

    private final Handler handler = new Handler();
    private SurfaceView surface;
    private View blackout;
    private GhostView ghost;
    private SettingsView settings;
    private int settingsRow;
    /** The running save's progress, -1 if none. */
    private int savePercent = -1;
    private SharedPreferences ghostPrefs;
    private boolean ghostOn;
    private int opacityStep;
    private Stack stack;
    private Stacker stacker;
    /** Blend mode for the next layer; the default is the last one used. */
    private int blendMode;
    /** What is in front: live view (SHOOTING), the picture screen as FINISH or VIEWER, the mode chooser, the grid. */
    private int screen = SHOOTING;
    private PictureScreen picture;
    private ModeChooser modes;
    private int finishChoice;
    /** The finish screen asks before Discard. */
    private boolean confirmDiscard;
    /** The layers' modes when the finish screen opened, and the one tried now for all of them (-1: as shot). */
    private int[] finishOriginal;
    private int finishMode;
    /** The finish screen's picture is being blended again after a mode change. */
    private boolean finishUpdating;
    /** Layers per shutter press (the "Series" setting), and how many of the running series are still to take. */
    private int series = 1, seriesLeft;
    /** How much of the Film stack so far is pure white (from the ghost), 0 for other stacks. */
    private int burntPercent;
    /** The saved stack Trash was pressed on once; a second press on it deletes it. */
    private File deleteAsked;
    /** C2: only live view, no info line, legend or ghost; C2 again, MENU or any other button brings them back. */
    private boolean clean;
    /** Planned layers for Film's automatic exposure (2..4), 0 for off. */
    private int filmLayers;
    /** The saved stacks as a grid (GRID); OK opens one full-screen in the picture screen (VIEWER). */
    private GridScreen grid;
    private int viewerIndex, viewerLoad;
    private android.os.HandlerThread viewerThread;
    private Handler viewerWorker;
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

        stack = new Stack(new File(getFilesDir(), "stack.json"));
        try {
            stack.load();
        } catch (IOException e) {
            Logger.e("stack could not be loaded; starting a new one", e);
        }
        Logger.i("stack: " + stack.describe() + "; heap max " + Runtime.getRuntime().maxMemory() / (1024 * 1024)
                + " MB, " + Runtime.getRuntime().availableProcessors() + " CPU core(s)");
        if (stack.jobCount() == 0)
            Stacker.cleanUp();
        filmLayers = ghostPrefs.getInt(PREF_FILM_LAYERS, 2);
        series = ghostPrefs.getInt(PREF_SERIES, 1);
        stacker = new Stacker(stack, this);
        stacker.sync();  // starts both threads on the loaded stack

        // Covers live view from the shutter press until live view is back, so the review image is never seen.
        blackout = new View(this);
        blackout.setBackgroundColor(Color.BLACK);
        blackout.setVisibility(View.GONE);
        root.addView(blackout, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));

        hud = new HudView(this);
        root.addView(hud, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));

        picture = new PictureScreen(this);
        picture.setVisibility(View.GONE);
        root.addView(picture, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
        modes = new ModeChooser(this);
        modes.setVisibility(View.GONE);
        root.addView(modes, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
        grid = new GridScreen(this);
        grid.setVisibility(View.GONE);
        root.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.FILL_PARENT, ViewGroup.LayoutParams.FILL_PARENT));
        viewerThread = new android.os.HandlerThread("MultiExpoViewer");
        viewerThread.start();
        viewerWorker = new Handler(viewerThread.getLooper());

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
        picture.close();
        modes.close();
        grid.close();
        viewerThread.quit();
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
            applyFilmExposure();
        } catch (Throwable t) {
            Logger.e("camera did not open", t);
            showMessage("Camera did not open: " + t);
            camera.release();
            camera = null;
        }
        leaving = false;
        setClean(false);
        resumed = true;
        stacker.setPaused(false);
        updateInfo();
    }

    @Override
    protected void onPause() {
        Logger.i("onPause");
        resumed = false;
        stacker.setPaused(true);  // no saving while the camera may go to USB, playback or power-off
        keepAwake(false);  // the save stops with the app; the camera's auto power-off comes back
        handler.removeCallbacksAndMessages(null);
        menuConfirm = false;  // its timeout was just removed
        seriesLeft = 0;
        if (camera != null) {
            camera.release();
            camera = null;
        }
        message.setVisibility(View.GONE);
        blackout.setVisibility(View.GONE);
        closeScreen();
        settings.setVisibility(View.GONE);
        if (!awaitingFile.isEmpty())
            Logger.w("leaving with " + awaitingFile.size() + " shot(s) still waiting for a file");
        super.onPause();
    }

    // ---------------------------------------------------------------- keys

    @Override
    protected boolean onScalarKeyDown(int scanCode, KeyEvent event) {
        if (screen != SHOOTING) {
            if (event.getRepeatCount() > 0 || screenKey(scanCode))
                return true;
        } else if (settings.getVisibility() == View.VISIBLE && event.getRepeatCount() == 0 && settingsKey(scanCode)) {
            return true;
        } else if (clean && event.getRepeatCount() == 0 && endsCleanView(scanCode)) {
            setClean(false);  // and the key does what it always does
        }
        if (seriesLeft > 0 && event.getRepeatCount() == 0 && endsCleanView(scanCode))
            endSeries("Series stopped.");  // the same buttons; the key still does what it always does
        if (camera == null)
            return false;
        switch (scanCode) {
            case ScalarInput.ISV_KEY_CUSTOM2:  // C2 (623, Recipe Lab's table; stubs: CUSTOM2)
                if (event.getRepeatCount() == 0)
                    setClean(!clean);
                return true;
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
            case ScalarInput.ISV_KEY_CUSTOM1:  // C1 (622, Recipe Lab's table; stubs: CUSTOM1)
                if (event.getRepeatCount() == 0)
                    openViewer();
                return true;
            case ScalarInput.ISV_KEY_LEFT:
            case ScalarInput.ISV_KEY_RIGHT:
                // The wheel's edge presses open the mode chooser; turning the wheel stays an exposure dial.
                if (event.getRepeatCount() == 0)
                    openModes();
                return true;
            case ScalarInput.ISV_KEY_DELETE:
                if (event.getRepeatCount() == 0)
                    undo();
                return true;
            case ScalarInput.ISV_KEY_ENTER:
                if (event.getRepeatCount() == 0)
                    openFinish();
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

    /** The shutter button: one layer, or the first of a series; during a series it stops the series. */
    private void shutterPressed() {
        if (seriesLeft > 0)
            endSeries("Series stopped.");
        else if (shoot())
            seriesLeft = series - 1;
    }

    private void endSeries(String text) {
        seriesLeft = 0;
        handler.removeCallbacks(seriesNext);
        showMessage(text);
        updateInfo();
    }

    /** The next layer of a series, once the camera is done with the one before (onShotDone). */
    private final Runnable seriesNext = new Runnable() {
        public void run() {
            if (seriesLeft <= 0 || camera == null)
                return;
            if (shoot())
                seriesLeft--;
            else
                seriesLeft = 0;  // shoot() said why
            updateInfo();
        }
    };

    /** Takes one picture, if nothing speaks against it. @return true if the shutter fired */
    private boolean shoot() {
        if (stack.size() == 0 && awaitingFile.isEmpty()) {
            long free = freeCardBytes();
            if (free >= 0 && free < MIN_FREE_BYTES) {
                showMessage("Card nearly full (" + free / (1024 * 1024) + " MB free).");
                return false;
            }
        }
        String blocker = camera.shootBlocker();
        if (blocker != null) {
            if (!"busy".equals(blocker))
                showMessage(blocker);
            return false;
        }
        shots++;
        awaitingFile.add(shots);
        Logger.i("shot " + shots + " (" + Blend.NAMES[blendMode] + ")");
        blackout.setVisibility(View.VISIBLE);
        updateInfo();
        camera.takePicture();
        return true;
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
        settings.set(SETTING_LABELS, new String[] { ghostOn ? "On" : "Off",
                filmLayers == 0 ? "Off" : filmLayers + "  (" + Blend.filmHint(filmLayers - 1) + ")",
                series <= 1 ? "Off" : series + " shots", "Pick", "Open" },
                SETTING_HINTS, settingsRow, SHOOTING_KEYS);
    }

    /** Keys while the settings are open. @return true if the key was used (others work as usual, e.g. shutter) */
    private boolean settingsKey(int scanCode) {
        switch (scanCode) {
            case ScalarInput.ISV_KEY_UP:
            case ScalarInput.ISV_KEY_DOWN: {
                int n = SETTING_LABELS.length;
                settingsRow = (settingsRow + (scanCode == ScalarInput.ISV_KEY_DOWN ? 1 : n - 1)) % n;
                renderSettings();
                return true;
            }
            case ScalarInput.ISV_KEY_LEFT:
            case ScalarInput.ISV_KEY_RIGHT:
                if (settingsRow == ROW_GHOST) {
                    setGhostOn(!ghostOn);
                } else if (settingsRow == ROW_FILM) {
                    int i = 0;
                    while (i < FILM_LAYERS.length && FILM_LAYERS[i] != filmLayers)
                        i++;
                    int n = FILM_LAYERS.length;
                    filmLayers = FILM_LAYERS[(i + (scanCode == ScalarInput.ISV_KEY_RIGHT ? 1 : n - 1)) % n];
                    ghostPrefs.edit().putInt(PREF_FILM_LAYERS, filmLayers).commit();
                    Logger.i("film layers " + (filmLayers == 0 ? "off" : String.valueOf(filmLayers)));
                    applyFilmExposure();
                } else if (settingsRow == ROW_SERIES) {
                    int i = 0;
                    while (i < SERIES.length - 1 && SERIES[i] != series)
                        i++;
                    int n = SERIES.length;
                    series = SERIES[(i + (scanCode == ScalarInput.ISV_KEY_RIGHT ? 1 : n - 1)) % n];
                    ghostPrefs.edit().putInt(PREF_SERIES, series).commit();
                    Logger.i("series " + series);
                } else if (settingsRow == ROW_FIRST) {
                    openPicker();
                    return true;
                } else {
                    openViewer();
                    return true;
                }
                renderSettings();
                return true;
            case ScalarInput.ISV_KEY_ENTER:
                if (settingsRow == ROW_SAVED)
                    openViewer();
                else if (settingsRow == ROW_FIRST)
                    openPicker();
                else
                    settings.setVisibility(View.GONE);
                return true;
            case ScalarInput.ISV_KEY_FN:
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
        applyFilmExposure();
        updateInfo();
    }

    /**
     * Film's automatic exposure: with Film chosen and "Film layers" on, the camera's exposure compensation is the
     * user's own minus log2(planned layers), so the layers add up to one normal exposure; otherwise the user's own
     * value. Restored when the app pauses (CameraController.release) like every setting the app changes.
     */
    private void applyFilmExposure() {
        if (camera == null)
            return;
        int thirds = blendMode == Blend.FILM ? Blend.filmThirds(filmLayers) : 0;
        int now = camera.setExposureOffset(thirds);
        Logger.i("film exposure: offset " + thirds + "/3 EV, compensation now " + now + "/3 EV");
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
            Logger.i("layer " + stack.size() + " = " + path + " " + Blend.NAMES[l.mode] + " (id " + l.id + ")");
        } catch (IOException e) {
            Logger.e("saving the stack failed", e);
            showMessage("Could not save the stack: " + e.getMessage());
        }
        stacker.sync();
        updateInfo();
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
        stacker.sync();  // the ghost empties
        updateInfo();
    }

    private void undo() {
        if (stack.size() == 0) {
            showMessage("Nothing to undo.");
            return;
        }
        try {
            // any number of steps: the ghost keeps one composite back, further back it rebuilds from the previews
            Stack.Layer l = stack.removeLast();
            Logger.i("undo: layer " + (stack.size() + 1) + " (" + l.file + ") removed");
            showMessage("Layer " + (stack.size() + 1) + " undone.");
        } catch (IOException e) {
            Logger.e("saving the stack failed", e);
            showMessage("Could not save the stack: " + e.getMessage());
        }
        stacker.sync();
        updateInfo();
    }

    /** Saves the stack at full resolution in the background; a new stack begins at once. */
    private void saveStack() {
        int n = stack.size();
        try {
            Stack.SaveJob job = stack.finish();
            Logger.i("save " + job.id + " queued: " + n + " layers; " + stack.describe());
            showMessage("Saving " + n + " layers in the background. New stack.");
        } catch (IOException e) {
            Logger.e("saving the stack failed", e);
            showMessage("Could not save the stack: " + e.getMessage());
        }
        stackSize = null;
        stacker.sync();  // the ghost empties, the save starts
        updateInfo();
    }

    public void onGhost(Bitmap b, int layers, int burnt) {
        ghost.setBitmap(b);
        burntPercent = burnt;
        if (screen == FINISH) {  // the mode was changed there: show the new blend
            finishUpdating = false;
            picture.setPicture(ghost.copyBitmap());
            renderFinish();
        }
        updateInfo();
    }

    // ---------------------------------------------------------------- picture screens

    /** Centre: the finish screen, the whole composite with Save / Keep shooting / Discard. */
    private void openFinish() {
        if (stack.size() == 0) {
            showMessage("No layers yet. Fn: start from a photo on the card.");
            return;
        }
        if (!awaitingFile.isEmpty()) {
            showMessage("Waiting for the last picture...");
            return;
        }
        picture.setPicture(ghost.copyBitmap());
        finishChoice = 0;
        confirmDiscard = false;
        Stack.Layer[] ls = stack.snapshot();
        finishOriginal = new int[ls.length];
        for (int i = 0; i < ls.length; i++)
            finishOriginal[i] = ls[i].mode;
        finishMode = mixed(finishOriginal) ? -1 : finishOriginal[0];
        finishUpdating = false;
        renderFinish();
        show(FINISH);
    }

    private void renderFinish() {
        int n = stack.size();
        String info = n + (n == 1 ? " layer" : " layers") + (finishUpdating ? "  ·  blending..." : "");
        if (confirmDiscard)
            picture.setFinish("Discard this stack?", "The single shots stay on the card.", null, "",
                    new String[] { "Delete " + n + (n == 1 ? " layer" : " layers"), "Cancel" }, finishChoice,
                    "UD|Choose", "OK|Confirm", "MENU|Back");
        else  // "Keep shooting" is a button, MENU goes back as everywhere
            picture.setFinish("Finish stack", info, modesOf(stack.snapshot()),
                    burntPercent >= BURNT_WARN_PERCENT ? "Burnt out " + burntPercent + "% of the picture" : "",
                    FINISH_OPTIONS, finishChoice, "UD|Choose", "LR|Blend mode", "OK|Confirm");
    }

    private static boolean mixed(int[] modes) {
        for (int m : modes)
            if (m != modes[0])
                return true;
        return false;
    }

    /**
     * Left/right on the finish screen: the same shots in another blend mode, all layers alike (and, for a stack shot in
     * mixed modes, as shot again). The ghost thread blends the previews again; onGhost shows the result. The stack
     * keeps the mode chosen last, whether it is saved or shot on. The mode for the next shot is not changed.
     */
    private void stepFinishMode(int dir) {
        if (finishOriginal.length < 2) {
            showMessage("One layer: nothing to blend yet.");
            return;
        }
        int lo = mixed(finishOriginal) ? -1 : 0, n = Blend.NAMES.length - lo;
        finishMode = lo + ((finishMode - lo + dir) % n + n) % n;
        int[] modes = finishOriginal.clone();
        if (finishMode >= 0)
            java.util.Arrays.fill(modes, finishMode);
        try {
            finishUpdating = stack.setModes(modes);  // false: only the first layer's, which blends nothing
            Logger.i("finish: blend mode " + (finishMode < 0 ? "as shot" : Blend.NAMES[finishMode]));
        } catch (IOException e) {
            Logger.e("saving the stack failed", e);
            showMessage("Could not save the stack: " + e.getMessage());
        }
        stacker.sync();
        renderFinish();
    }

    /** Trash in the grid or the viewer: the first press asks, the second on the same stack deletes it. */
    private void deleteSaved(int index) {
        java.util.List<SavedStacks.Entry> list = grid.entries();
        if (list == null || index >= list.size())
            return;
        SavedStacks.Entry e = list.get(index);
        if (!e.saved()) {
            showMessage("Still being saved.");
            return;
        }
        handler.removeCallbacks(endDeleteAsk);
        if (!e.jpg.equals(deleteAsked)) {
            deleteAsked = e.jpg;
            showMessage("Delete " + e.name() + "? Trash again. The single shots stay on the card.");
            handler.postDelayed(endDeleteAsk, CONFIRM_MS);
            return;
        }
        deleteAsked = null;
        boolean ok = SavedStacks.delete(e.jpg);
        Logger.i("saved stack " + e.jpg + (ok ? " deleted" : " could not be deleted"));
        showMessage(e.name() + (ok ? " deleted." : " could not be deleted."));
        if (screen == VIEWER)
            backToGrid();
        reloadGrid(index);
    }

    private final Runnable endDeleteAsk = new Runnable() {
        public void run() { deleteAsked = null; }
    };

    private static String modesOf(Stack.Layer[] layers) {
        if (layers.length == 0)
            return "";
        return Stack.folderFor(layers).equals("MIXED") ? "Mixed, as shot" : Blend.NAMES[layers[0].mode];
    }

    /** Left/right: the blend mode chooser, on the current mode; further presses change it. */
    private void openModes() {
        settings.setVisibility(View.GONE);
        modes.open(blendMode);
        screen = MODES;
        modes.setVisibility(View.VISIBLE);
    }

    /**
     * Fn, Saved stacks: the composites on the card as a grid, newest first by the time the first shot was taken
     * (0.7.4: by number they came out of order once a deleted save's number was reused).
     */
    private void openViewer() {
        settings.setVisibility(View.GONE);
        screen = GRID;
        grid.setLabels("Saved stacks", "No saved stacks on the card yet.", "LR|Browse", "UD|Row", "OK|Open",
                "TRASH|Delete", "C1|Close", "MENU|Back");
        grid.setEntries(null, 0);
        grid.setVisibility(View.VISIBLE);
        reloadGrid(0);
    }

    /** Fn, First layer: the card's photos as a grid, newest first; OK makes the chosen one the stack's first layer. */
    private void openPicker() {
        if (stack.size() > 0 || !awaitingFile.isEmpty()) {
            showMessage("The stack already has layers. Finish or discard it first.");
            return;
        }
        settings.setVisibility(View.GONE);
        screen = PICK;
        grid.setLabels("First layer", "No photos on the card.", "LR|Browse", "UD|Row", "OK|Use", "MENU|Back");
        grid.setEntries(null, 0);
        grid.setVisibility(View.VISIBLE);
        final int load = ++viewerLoad;
        viewerWorker.removeCallbacksAndMessages(null);
        viewerWorker.post(new Runnable() {
            public void run() {
                final java.util.List<SavedStacks.Entry> list = SavedStacks.photos();
                handler.post(new Runnable() {
                    public void run() {
                        if (load == viewerLoad && screen == PICK)
                            grid.setEntries(list, 0);
                    }
                });
            }
        });
    }

    /** OK in the picker: this photo is the first layer, in the blend mode chosen for the next shot. */
    private void pickFirstLayer() {
        java.util.List<SavedStacks.Entry> list = grid.entries();
        if (list == null || list.isEmpty())
            return;
        SavedStacks.Entry e = list.get(grid.selected());
        closeScreen();
        addLayer("DCIM/" + e.folder + "/" + e.name());  // as the camera reports a shot: no extension
        if (stack.size() == 1)
            showMessage(e.name() + " is the first layer.");
    }

    /** C2 in the full-screen view: the saved stack's shots become the stack again, to blend or extend it anew. */
    private void openAsStack() {
        SavedStacks.Entry e = grid.entries().get(viewerIndex);
        if (stack.size() > 0 || !awaitingFile.isEmpty()) {
            showMessage("The stack already has layers. Finish or discard it first.");
            return;
        }
        Stack.Layer[] ls = SavedStacks.layers(e.jpg);
        if (ls == null) {
            showMessage(e.name() + " has no record of its shots.");
            return;
        }
        for (Stack.Layer l : ls)
            if (CardImages.jpegFor(l.file) == null) {
                showMessage(l.file.substring(l.file.lastIndexOf('/') + 1) + " is no longer on the card.");
                return;
            }
        try {
            for (Stack.Layer l : ls)
                stack.add(l.file, l.mode);
            Logger.i(e.name() + " opened as the stack: " + stack.describe());
            showMessage(e.name() + " opened as the stack (" + ls.length + " layers). Centre to finish it again.");
        } catch (IOException ex) {
            Logger.e("saving the stack failed", ex);
            showMessage("Could not save the stack: " + ex.getMessage());
        }
        stackSize = null;
        closeScreen();
        stacker.sync();
        updateInfo();
    }

    /** Lists the stacks again (saved and still to be saved) on the viewer's worker, then selects this one. */
    private void reloadGrid(final int select) {
        final int load = ++viewerLoad;
        viewerWorker.removeCallbacksAndMessages(null);
        viewerWorker.post(new Runnable() {
            public void run() {
                final java.util.List<SavedStacks.Entry> list = SavedStacks.list(stack.jobs());
                handler.post(new Runnable() {
                    public void run() {
                        if (load == viewerLoad && screen == GRID) {
                            grid.setProgress(savePercent);
                            grid.setEntries(list, select);
                        }
                    }
                });
            }
        });
    }

    /** OK in the grid: the selected stack full-screen; left/right browse in the grid's order. */
    private void openFullView() {
        java.util.List<SavedStacks.Entry> list = grid.entries();
        if (list == null || list.isEmpty())
            return;
        if (!list.get(grid.selected()).saved()) {
            showMessage("Still being saved. It opens once it is ready.");
            return;
        }
        viewerIndex = grid.selected();
        grid.setVisibility(View.GONE);
        grid.release();
        show(VIEWER);
        loadViewer();
    }

    /** OK or MENU in the full-screen view: back to the grid, on the stack shown last. */
    private void backToGrid() {
        viewerLoad++;  // a picture still loading is dropped
        picture.setVisibility(View.GONE);
        picture.setPicture(null);
        screen = GRID;
        grid.setEntries(grid.entries(), viewerIndex);
        grid.setVisibility(View.VISIBLE);
    }

    private void loadViewer() {
        final java.util.List<SavedStacks.Entry> list = grid.entries();
        final SavedStacks.Entry e = list.get(viewerIndex);
        final int load = ++viewerLoad;
        final String title = e.name(), counter = (viewerIndex + 1) + " / " + list.size();
        final String info = e.describe();
        final String[] keys = { "LR|Browse", "OK|Grid", "C2|Open as stack", "TRASH|Delete" };
        picture.setPicture(null);
        picture.setViewer(title, "Loading...", counter, keys);
        viewerWorker.removeCallbacksAndMessages(null);
        viewerWorker.post(new Runnable() {
            public void run() {
                final Bitmap b = SavedStacks.load(e.jpg);
                handler.post(new Runnable() {
                    public void run() {
                        if (load != viewerLoad || screen != VIEWER) {
                            if (b != null)
                                b.recycle();
                            return;
                        }
                        picture.setPicture(b);
                        picture.setViewer(title, b == null ? "Could not be read." : info, counter, keys);
                    }
                });
            }
        });
    }

    private void show(int which) {
        screen = which;
        settings.setVisibility(View.GONE);
        picture.setVisibility(View.VISIBLE);
        picture.invalidate();
    }

    private void closeScreen() {
        deleteAsked = null;
        if (screen == SHOOTING)
            return;
        if (screen == MODES) {
            screen = SHOOTING;
            modes.setVisibility(View.GONE);
            modes.release();
            return;
        }
        grid.setVisibility(View.GONE);
        grid.release();
        screen = SHOOTING;
        viewerLoad++;  // a picture still loading is dropped
        picture.setVisibility(View.GONE);
        picture.setPicture(null);
    }

    /** Keys while a picture screen is in front. @return true if used; false lets the shooting screen have it too */
    private boolean screenKey(int scanCode) {
        int dir = 0;
        switch (scanCode) {
            case ScalarInput.ISV_KEY_LEFT:
            case ScalarInput.ISV_DIAL_2_COUNTERCW:
            case ScalarInput.ISV_DIAL_KURU_COUNTERCW:
                dir = -1;
                break;
            case ScalarInput.ISV_KEY_RIGHT:
            case ScalarInput.ISV_DIAL_2_CLOCKWISE:
            case ScalarInput.ISV_DIAL_KURU_CLOCKWISE:
                dir = +1;
                break;
        }
        if (screen == MODES) {
            if (dir != 0) {
                stepBlendMode(dir);
                modes.setMode(blendMode);
                return true;
            }
            if (scanCode == ScalarInput.ISV_KEY_ENTER || scanCode == ScalarInput.ISV_KEY_FN) {
                closeScreen();
                return true;
            }
            if (scanCode == ScalarInput.ISV_KEY_S1_1 || scanCode == ScalarInput.ISV_KEY_S1_2
                    || scanCode == ScalarInput.ISV_KEY_S2) {
                closeScreen();
                return false;  // focus or shoot with the mode just chosen
            }
            return true;
        }
        if (screen == PICK) {
            if (dir != 0) {
                grid.move(dir, 0);
            } else if (scanCode == ScalarInput.ISV_KEY_UP || scanCode == ScalarInput.ISV_KEY_DOWN) {
                grid.move(0, scanCode == ScalarInput.ISV_KEY_DOWN ? 1 : -1);
            } else if (scanCode == ScalarInput.ISV_KEY_ENTER) {
                pickFirstLayer();
            } else if (scanCode == ScalarInput.ISV_KEY_FN) {
                closeScreen();
            } else if (scanCode == ScalarInput.ISV_KEY_S1_1 || scanCode == ScalarInput.ISV_KEY_S1_2
                    || scanCode == ScalarInput.ISV_KEY_S2) {
                closeScreen();
                return false;  // back to shooting at once
            }
            return true;
        }
        if (screen == GRID) {
            if (dir != 0) {
                grid.move(dir, 0);
            } else if (scanCode == ScalarInput.ISV_KEY_UP || scanCode == ScalarInput.ISV_KEY_DOWN) {
                grid.move(0, scanCode == ScalarInput.ISV_KEY_DOWN ? 1 : -1);
            } else if (scanCode == ScalarInput.ISV_KEY_ENTER) {
                openFullView();
            } else if (scanCode == ScalarInput.ISV_KEY_DELETE) {
                deleteSaved(grid.selected());
            } else if (scanCode == ScalarInput.ISV_KEY_FN || scanCode == ScalarInput.ISV_KEY_CUSTOM1) {
                closeScreen();
            } else if (scanCode == ScalarInput.ISV_KEY_S1_1 || scanCode == ScalarInput.ISV_KEY_S1_2
                    || scanCode == ScalarInput.ISV_KEY_S2) {
                closeScreen();
                return false;  // back to shooting at once
            }
            return true;
        }
        if (screen == VIEWER) {
            int count = grid.entries() == null ? 0 : grid.entries().size();
            if (dir != 0 && count > 1) {
                // only the saved ones: placeholders of saves in progress have no picture yet
                int i = viewerIndex;
                do {
                    i = (i + dir + count) % count;
                } while (i != viewerIndex && !grid.entries().get(i).saved());
                if (i != viewerIndex) {
                    viewerIndex = i;
                    loadViewer();
                }
            } else if (scanCode == ScalarInput.ISV_KEY_ENTER) {
                backToGrid();
            } else if (scanCode == ScalarInput.ISV_KEY_DELETE) {
                deleteSaved(viewerIndex);
            } else if (scanCode == ScalarInput.ISV_KEY_CUSTOM2) {
                openAsStack();
            } else if (scanCode == ScalarInput.ISV_KEY_FN || scanCode == ScalarInput.ISV_KEY_CUSTOM1) {
                closeScreen();
            }
            return true;
        }
        // FINISH
        // The buttons are stacked, so up/down (and the wheel) move between them; left/right change the blend mode,
        // as its card's arrows show. (0.9.0 had it the other way round, left over from buttons in a row.)
        int count = confirmDiscard ? 2 : FINISH_OPTIONS.length;
        boolean leftRight = scanCode == ScalarInput.ISV_KEY_LEFT || scanCode == ScalarInput.ISV_KEY_RIGHT;
        int step = scanCode == ScalarInput.ISV_KEY_UP ? -1 : scanCode == ScalarInput.ISV_KEY_DOWN ? +1
                : leftRight ? 0 : dir;
        if (step != 0) {
            finishChoice = Math.max(0, Math.min(count - 1, finishChoice + step));
            renderFinish();
        } else if (leftRight) {
            if (!confirmDiscard)
                stepFinishMode(dir);
        } else if (scanCode == ScalarInput.ISV_KEY_ENTER) {
            finishConfirmed();
        } else if (scanCode == ScalarInput.ISV_KEY_S2) {
            closeScreen();
            return false;  // keep shooting, straight away
        }
        return true;
    }

    private void finishConfirmed() {
        if (confirmDiscard) {
            if (finishChoice == 0) {
                closeScreen();
                deleteStack();
            } else {
                confirmDiscard = false;
                finishChoice = 2;
                renderFinish();
            }
            return;
        }
        switch (finishChoice) {
            case 0:
                closeScreen();
                saveStack();
                break;
            case 1:
                closeScreen();
                break;
            default:
                confirmDiscard = true;
                finishChoice = 1;  // Cancel first: deleting takes a deliberate step up
                renderFinish();
        }
    }

    public void onProgress(int percent) {
        savePercent = percent;
        grid.setProgress(percent);
        updateInfo();
    }

    public void onSaved(File file, int layers) {
        if (screen == GRID)
            reloadGrid(grid.selected());  // the placeholder becomes the saved stack
        if (!clean)  // the clean view stays clean; errors still show
            showMessage("Ready: MULTIEXP/" + file.getParentFile().getName() + "/" + file.getName() + " (" + layers
                    + " layers)", SAVED_MESSAGE_MS);
        updateInfo();
    }

    public void onError(String text) {
        if (screen == GRID)
            reloadGrid(grid.selected());  // a save given up leaves the queue
        if (finishUpdating) {
            finishUpdating = false;
            renderFinish();
        }
        showMessage(text);
        updateInfo();
    }

    // ---------------------------------------------------------------- leaving

    /** MENU: the stack is kept; shots whose file has not arrived yet are waited for (max LEAVE_WAIT_MS). */
    @Override
    protected void onMenuKeyUp() {
        if (screen != SHOOTING) {
            if (screen == FINISH && confirmDiscard) {
                confirmDiscard = false;
                finishChoice = 2;
                renderFinish();
            } else if (screen == VIEWER) {
                backToGrid();
            } else {
                closeScreen();
            }
            return;
        }
        if (settings.getVisibility() == View.VISIBLE) {
            settings.setVisibility(View.GONE);
            return;
        }
        if (seriesLeft > 0) {
            endSeries("Series stopped.");  // MENU first stops the series; a second MENU leaves
            return;
        }
        if (clean) {
            setClean(false);  // MENU first brings the screen back; a second MENU leaves
            return;
        }
        if (stack.jobCount() > 0 && !menuConfirm) {
            // leaving stops the save; it goes on next time (0.8.0; before, it started again from the beginning)
            menuConfirm = true;
            showMessage("Saving " + Math.max(0, savePercent) + "%. It pauses while the app is closed. MENU again to "
                    + "leave.");
            handler.removeCallbacks(endMenuConfirm);
            handler.postDelayed(endMenuConfirm, CONFIRM_MS);
            return;
        }
        if (stack.jobCount() > 0)
            Logger.i("MENU while saving: the save goes on at the next start");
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

    /** The clean view (C2): live view alone. Shutter, half press and the dials keep it; other buttons end it. */
    private void setClean(boolean on) {
        if (on == clean)
            return;
        clean = on;
        // GONE left the camera showing the old frame (0.7.6): it seems to show a frame only when something is drawn.
        // So the info line stays and draws a single nearly transparent pixel instead.
        hud.setClean(on);
        if (on)
            message.setVisibility(View.GONE);
        applyGhost();
        Logger.i("clean view " + (on ? "on" : "off"));
    }

    /** Buttons that bring the info line back from the clean view (they show or change something on screen). */
    private static boolean endsCleanView(int scanCode) {
        switch (scanCode) {
            case ScalarInput.ISV_KEY_LEFT:
            case ScalarInput.ISV_KEY_RIGHT:
            case ScalarInput.ISV_KEY_UP:
            case ScalarInput.ISV_KEY_DOWN:
            case ScalarInput.ISV_KEY_ENTER:
            case ScalarInput.ISV_KEY_DELETE:
            case ScalarInput.ISV_KEY_FN:
            case ScalarInput.ISV_KEY_CUSTOM1:
                return true;
            default:
                return false;
        }
    }

    private void applyGhost() {
        ghost.setOpacity(OPACITY[opacityStep]);
        ghost.setVisibility(ghostOn && !clean ? View.VISIBLE : View.GONE);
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
                if (seriesLeft > 0)  // a series of long exposures: the file may only be on its way; look again
                    handler.postDelayed(this, MISSING_FILE_MS);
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
        if (seriesLeft > 0) {
            // The camera reports the shutter when it opens. The next shot follows when the exposure is over, not
            // when the file is there: waiting for the file made a series of short exposures take 3 s a frame
            // (0.9.1 log), and firing at once ran into long exposures (0.9.0 log).
            if (ok)
                handler.postDelayed(seriesNext, 400 + (camera == null ? 0 : camera.exposureMs()));
            else
                endSeries("Series stopped: the camera took no picture.");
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
        int layers = stack == null ? 0 : stack.size() + awaitingFile.size();
        String blend = Blend.NAMES[blendMode];
        if (blendMode == Blend.FILM && filmLayers > 0)
            blend += " " + Blend.filmHint(filmLayers - 1)
                    + (camera != null && camera.manualExposure() ? " by hand" : " auto");
        hud.set(camera == null ? "" : camera.modeLabel(), camera == null ? "" : camera.shutterText(),
                camera == null ? "" : camera.apertureText(), camera == null ? "" : camera.isoText(),
                ghostOn ? OPACITY[opacityStep] + "%" : "Off", layers == 1 ? "1 layer" : layers + " layers", blend,
                seriesLeft > 0 ? seriesLeft + " to go" : "",
                burntPercent >= BURNT_WARN_PERCENT ? "Burnt out " + burntPercent + "%" : "");
        hud.setSave(saveStatus(), stack != null && stack.jobCount() > 0 ? Math.max(0, savePercent) : -1);
        keepAwake(resumed && stack != null && stack.jobCount() > 0);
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
        return "Saving " + job.layers.length + " layers" + (more > 0 ? "  +" + more : "");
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
