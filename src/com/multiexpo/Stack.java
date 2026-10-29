package com.multiexpo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * The stack being shot: its layers (source file and blend mode each) and which working composite holds which layers.
 * Saved after every change (app storage, stack.json, written atomically), so a crash, MENU or a battery pull resumes it.
 *
 * Every layer has an id. The working composite (Stacker) records the ids it holds (curIds) and the ids of the one
 * before (prevIds, for Undo); the ghost keeps its own in memory. Each compares its ids with the layers: a prefix means
 * "blend the rest", the previous ids being a prefix means "one step undone", anything else means "start again from
 * the first layer". That one rule covers new shots, Undo, Undo followed by a new shot, and resuming after power-off.
 *
 * Working composites live on the card in MULTIEXP/WORK: three slot files C0.RAW..C2.RAW, so a new composite is always
 * written to a slot that neither cur nor prev uses (a power cut mid-write leaves both intact).
 * All methods are synchronized: the main thread adds and removes layers, the workers commit composites.
 */
public final class Stack {
    public static final class Layer {
        public final int id;
        public final String file;
        public final int mode;

        Layer(int id, String file, int mode) {
            this.id = id;
            this.file = file;
            this.mode = mode;
        }
    }

    private final File stateFile;
    private final File workDir;
    private final ArrayList<Layer> layers = new ArrayList<Layer>();
    private int nextId = 1;
    /** Working composite size (1616x1080 on the a6500), 0 until the first layer is blended. */
    private int width, height;
    private int curSlot = -1, prevSlot = -1;
    private int[] curIds = new int[0];
    /** null: no previous composite to undo to. An empty array with prevSlot -1 is the empty stack. */
    private int[] prevIds;
    private boolean saveRequested;

    public Stack(File stateFile, File workDir) {
        this.stateFile = stateFile;
        this.workDir = workDir;
    }

    public File slotFile(int slot) {
        return new File(workDir, "C" + slot + ".RAW");
    }

    public File workDir() {
        return workDir;
    }

    // ---------------------------------------------------------------- layers (main thread)

    public synchronized int size() {
        return layers.size();
    }

    public synchronized Layer[] snapshot() {
        return layers.toArray(new Layer[layers.size()]);
    }

    public synchronized Layer last() {
        return layers.isEmpty() ? null : layers.get(layers.size() - 1);
    }

    public synchronized Layer add(String file, int mode) throws IOException {
        Layer l = new Layer(nextId++, file, mode);
        layers.add(l);
        save();
        return l;
    }

    public synchronized Layer removeLast() throws IOException {
        if (layers.isEmpty())
            return null;
        Layer l = layers.remove(layers.size() - 1);
        save();
        return l;
    }

    /** Layers whose working composite is not written yet (shown as "processing"). */
    public synchronized int pending() {
        Layer[] all = layers.toArray(new Layer[layers.size()]);
        return isPrefix(curIds, all) ? all.length - curIds.length : all.length;
    }

    public synchronized void requestSave() {
        saveRequested = true;
    }

    /** Saving failed: back to shooting with the stack as it is. */
    public synchronized void cancelSave() {
        saveRequested = false;
    }

    public synchronized boolean saveRequested() {
        return saveRequested;
    }

    // ---------------------------------------------------------------- working composite (Stacker's thread)

    public synchronized int width() {
        return width;
    }

    public synchronized int height() {
        return height;
    }

    public synchronized void setSize(int w, int h) {
        width = w;
        height = h;
    }

    public synchronized int curSlot() {
        return curSlot;
    }

    public synchronized int prevSlot() {
        return prevSlot;
    }

    public synchronized int[] curIds() {
        return curIds.clone();
    }

    public synchronized int[] prevIds() {
        return prevIds == null ? null : prevIds.clone();
    }

    /** A slot that neither the current nor the previous composite uses. */
    public synchronized int freeSlot() {
        for (int s = 0; s < 3; s++)
            if (s != curSlot && s != prevSlot)
                return s;
        throw new IllegalStateException("no free slot");
    }

    /**
     * A new composite with these layers is in slot; the current one becomes the previous (for Undo). Refused (false)
     * if the layers changed meanwhile so that ids are no longer a prefix of them.
     */
    public synchronized boolean commit(int slot, int[] ids) throws IOException {
        if (!isPrefix(ids, layers.toArray(new Layer[layers.size()])))
            return false;
        prevSlot = curSlot;
        prevIds = curIds;
        curSlot = slot;
        curIds = ids;
        save();
        return true;
    }

    /** One step back: the previous composite becomes the current one. */
    public synchronized void commitUndo() throws IOException {
        curSlot = prevSlot;
        curIds = prevIds == null ? new int[0] : prevIds;
        prevSlot = -1;
        prevIds = null;
        save();
    }

    /** Forgets the working composites and deletes their files (rebuilt from the layers' files, if any). */
    public synchronized void resetComposite() throws IOException {
        curSlot = prevSlot = -1;
        curIds = new int[0];
        prevIds = null;
        save();
        deleteSlotFiles();
    }

    /**
     * Delete the stack: no layers. The working composites are left to Stacker, which sees that they no longer match
     * and resets them (deleting the files) once it is not writing one.
     */
    public synchronized void discard() throws IOException {
        layers.clear();
        width = height = 0;
        saveRequested = false;
        save();
    }

    /** After saving: an empty stack, working files deleted. */
    public synchronized void clear() throws IOException {
        layers.clear();
        width = height = 0;
        curSlot = prevSlot = -1;
        curIds = new int[0];
        prevIds = null;
        saveRequested = false;
        save();
        for (int s = 0; s < 3; s++)
            slotFile(s).delete();
    }

    /** Deletes the working files no composite refers to (all of them for an empty stack). */
    public synchronized void deleteSlotFiles() {
        for (int s = 0; s < 3; s++)
            if (s != curSlot && s != prevSlot && slotFile(s).exists() && !slotFile(s).delete())
                Logger.w("could not delete " + slotFile(s));
    }

    /** True if every id in ids is, in order, the id of the layer at that position. */
    public static boolean isPrefix(int[] ids, Layer[] layers) {
        if (ids.length > layers.length)
            return false;
        for (int i = 0; i < ids.length; i++)
            if (ids[i] != layers[i].id)
                return false;
        return true;
    }

    public static int[] ids(Layer[] layers, int count) {
        int[] ids = new int[count];
        for (int i = 0; i < count; i++)
            ids[i] = layers[i].id;
        return ids;
    }

    /** Film shoulder at output: only if a Film layer after the first is among these (the first is copied as is). */
    public static boolean shoulder(Layer[] layers, int count) {
        for (int i = 1; i < count; i++)
            if (layers[i].mode == Blend.FILM)
                return true;
        return false;
    }

    // ---------------------------------------------------------------- disk

    private void save() throws IOException {
        try {
            JSONObject o = new JSONObject();
            JSONArray ls = new JSONArray();
            for (Layer l : layers)
                ls.put(new JSONObject().put("id", l.id).put("file", l.file).put("mode", Blend.NAMES[l.mode]));
            o.put("layers", ls);
            o.put("nextId", nextId);
            o.put("width", width);
            o.put("height", height);
            o.put("curSlot", curSlot);
            o.put("prevSlot", prevSlot);
            o.put("curIds", toJson(curIds));
            if (prevIds != null)
                o.put("prevIds", toJson(prevIds));
            File tmp = new File(stateFile.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(o.toString().getBytes("UTF-8"));
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (!tmp.renameTo(stateFile))
                throw new IOException("rename " + tmp + " failed");
        } catch (org.json.JSONException e) {
            throw new IOException("stack to JSON: " + e);
        }
    }

    /** Loads the saved stack, if any. Slot files that are missing are treated as not written. */
    public synchronized void load() throws IOException {
        if (!stateFile.exists())
            return;
        try {
            FileInputStream in = new FileInputStream(stateFile);
            byte[] b = new byte[(int) stateFile.length()];
            try {
                int off = 0;
                while (off < b.length) {
                    int r = in.read(b, off, b.length - off);
                    if (r < 0)
                        break;
                    off += r;
                }
            } finally {
                in.close();
            }
            JSONObject o = new JSONObject(new String(b, "UTF-8"));
            layers.clear();
            JSONArray ls = o.getJSONArray("layers");
            for (int i = 0; i < ls.length(); i++) {
                JSONObject l = ls.getJSONObject(i);
                layers.add(new Layer(l.getInt("id"), l.getString("file"),
                        Math.max(0, Arrays.asList(Blend.NAMES).indexOf(l.getString("mode")))));
            }
            nextId = o.getInt("nextId");
            width = o.getInt("width");
            height = o.getInt("height");
            curSlot = o.getInt("curSlot");
            prevSlot = o.getInt("prevSlot");
            curIds = fromJson(o.getJSONArray("curIds"));
            prevIds = o.has("prevIds") ? fromJson(o.getJSONArray("prevIds")) : null;
            if (curSlot >= 0 && !slotFile(curSlot).exists()) {
                Logger.w("stack: working composite " + slotFile(curSlot) + " missing; rebuilding");
                curSlot = prevSlot = -1;
                curIds = new int[0];
                prevIds = null;
            } else if (prevSlot >= 0 && !slotFile(prevSlot).exists()) {
                prevSlot = -1;
                prevIds = null;
            }
        } catch (org.json.JSONException e) {
            throw new IOException("stack from JSON: " + e);
        }
    }

    private static JSONArray toJson(int[] a) {
        JSONArray j = new JSONArray();
        for (int v : a)
            j.put(v);
        return j;
    }

    private static int[] fromJson(JSONArray j) throws org.json.JSONException {
        int[] a = new int[j.length()];
        for (int i = 0; i < a.length; i++)
            a[i] = j.getInt(i);
        return a;
    }

    public synchronized String describe() {
        return layers.size() + " layers, composite " + curIds.length + " (slot " + curSlot + "), undo "
                + (prevIds == null ? "none" : prevIds.length + " (slot " + prevSlot + ")") + ", " + width + "x" + height;
    }
}
