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
 * The stack being shot (its layers: source file and blend mode each), the full-resolution working composite of the
 * "per layer" setting, and the stacks waiting to be saved. Saved after every change (app storage, stack.json, written
 * atomically), so a crash, MENU or a battery pull resumes it, saves included.
 *
 * Every layer has an id. The working composite (Stacker) records the ids it holds (curIds) and the ids of the one
 * before (prevIds, for Undo); the ghost keeps its own in memory. Each compares its ids with the layers: a prefix means
 * "blend the rest", the previous ids being a prefix means "one step undone", anything else means "start again from
 * the first layer". That one rule covers new shots, Undo, Undo followed by a new shot, and resuming after power-off.
 *
 * Working composites live on the card in MULTIEXP/WORK as slot files Cn.RAW (16-bit linear RGB, 144 MB at 24 MP). A
 * new composite is always written to a slot no one refers to (not cur, prev, or a waiting save), so a power cut
 * mid-write leaves everything that matters intact.
 * All methods are synchronized: the main thread adds and removes layers, Stacker's threads commit and save.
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

    /** A finished stack waiting to be written as a JPEG. */
    public static final class SaveJob {
        public final int id;
        public final Layer[] layers;
        /** The full-resolution composite to encode, or -1: render it from the layers' files. */
        public final int slot;
        public final int width, height;
        int failures;

        SaveJob(int id, Layer[] layers, int slot, int width, int height, int failures) {
            this.id = id;
            this.layers = layers;
            this.slot = slot;
            this.width = width;
            this.height = height;
            this.failures = failures;
        }
    }

    private final File stateFile;
    private final File workDir;
    private final ArrayList<Layer> layers = new ArrayList<Layer>();
    private final ArrayList<SaveJob> jobs = new ArrayList<SaveJob>();
    private int nextId = 1, nextJobId = 1;
    /** Working composite size (6000x4000 on the a6500), 0 until the first layer is blended per layer. */
    private int width, height;
    private int curSlot = -1, prevSlot = -1;
    private int[] curIds = new int[0];
    /** null: no previous composite to undo to. An empty array with prevSlot -1 is the empty stack. */
    private int[] prevIds;

    public Stack(File stateFile, File workDir) {
        this.stateFile = stateFile;
        this.workDir = workDir;
    }

    public File slotFile(int slot) {
        return new File(workDir, "C" + slot + ".RAW");
    }

    // ---------------------------------------------------------------- layers (main thread)

    public synchronized int size() {
        return layers.size();
    }

    public synchronized Layer[] snapshot() {
        return layers.toArray(new Layer[layers.size()]);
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

    /** Layers the per-layer working composite does not hold yet. */
    public synchronized int pending() {
        Layer[] all = snapshot();
        return isPrefix(curIds, all) ? all.length - curIds.length : all.length;
    }

    /**
     * Finish the stack: it becomes a save job and a new, empty stack begins at once (shooting goes on while it saves).
     * If the per-layer composite holds exactly these layers, the job encodes it; otherwise it renders from the files.
     */
    public synchronized SaveJob finish() throws IOException {
        Layer[] all = snapshot();
        boolean ready = curSlot >= 0 && all.length > 0 && Arrays.equals(curIds, ids(all, all.length));
        SaveJob job = new SaveJob(nextJobId++, all, ready ? curSlot : -1, ready ? width : 0, ready ? height : 0, 0);
        jobs.add(job);
        layers.clear();
        width = height = 0;
        curSlot = prevSlot = -1;
        curIds = new int[0];
        prevIds = null;
        save();
        deleteSlotFiles();
        return job;
    }

    /** Delete the stack: no layers. Stacker sees that its composite no longer matches and resets it. */
    public synchronized void discard() throws IOException {
        layers.clear();
        save();
    }

    // ---------------------------------------------------------------- saves (Stacker's save thread)

    public synchronized SaveJob firstJob() {
        return jobs.isEmpty() ? null : jobs.get(0);
    }

    /** The waiting saves, the one being saved first (for the grid's placeholders). */
    public synchronized SaveJob[] jobs() {
        return jobs.toArray(new SaveJob[jobs.size()]);
    }

    public synchronized int jobCount() {
        return jobs.size();
    }

    /** The job is written (or given up): forget it and its working composite. */
    public synchronized void jobDone(SaveJob job) throws IOException {
        jobs.remove(job);
        save();
        deleteSlotFiles();
    }

    /** @return the failures so far; the job stays queued (it is retried at the next start). */
    public synchronized int jobFailed(SaveJob job) throws IOException {
        job.failures++;
        save();
        return job.failures;
    }

    // ---------------------------------------------------------------- per-layer working composite (Stacker)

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

    public synchronized int[] curIds() {
        return curIds.clone();
    }

    public synchronized int[] prevIds() {
        return prevIds == null ? null : prevIds.clone();
    }

    /** The lowest slot nothing refers to: not the current or previous composite, nor a waiting save. */
    public synchronized int freeSlot() {
        for (int s = 0; ; s++)
            if (!inUse(s))
                return s;
    }

    private boolean inUse(int s) {
        if (s == curSlot || s == prevSlot)
            return true;
        for (SaveJob j : jobs)
            if (j.slot == s)
                return true;
        return false;
    }

    /**
     * A new composite with these layers is in slot; the current one becomes the previous (for Undo). Refused (false)
     * if the layers changed meanwhile so that ids are no longer a prefix of them.
     */
    public synchronized boolean commit(int slot, int[] ids) throws IOException {
        if (!isPrefix(ids, snapshot()))
            return false;
        prevSlot = curSlot;
        prevIds = curIds;
        curSlot = slot;
        curIds = ids;
        save();
        deleteSlotFiles();  // the composite before prev
        return true;
    }

    /** One step back: the previous composite becomes the current one. */
    public synchronized void commitUndo() throws IOException {
        curSlot = prevSlot;
        curIds = prevIds == null ? new int[0] : prevIds;
        prevSlot = -1;
        prevIds = null;
        save();
        deleteSlotFiles();
    }

    /** Forgets the working composites and deletes their files (rebuilt from the layers' files, if needed). */
    public synchronized void resetComposite() throws IOException {
        curSlot = prevSlot = -1;
        curIds = new int[0];
        prevIds = null;
        width = height = 0;
        save();
        deleteSlotFiles();
    }

    /** Deletes the slot files nothing refers to. */
    public synchronized void deleteSlotFiles() {
        File[] files = workDir.listFiles();
        if (files == null)
            return;
        for (File f : files) {
            String n = f.getName();
            if (!n.startsWith("C") || !n.endsWith(".RAW"))
                continue;
            try {
                if (!inUse(Integer.parseInt(n.substring(1, n.length() - 4))) && !f.delete())
                    Logger.w("could not delete " + f);
            } catch (NumberFormatException e) {
                // not ours
            }
        }
    }

    // ---------------------------------------------------------------- helpers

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

    /** MULTIEXP/ subfolder (8.3) of a saved stack: its blend mode, or MIXED if its layers use more than one. */
    public static String folderFor(Layer[] layers) {
        for (Layer l : layers)
            if (l.mode != layers[0].mode)
                return "MIXED";
        return Blend.NAMES[layers[0].mode].toUpperCase();
    }

    // ---------------------------------------------------------------- disk

    private static JSONArray layersJson(Layer[] ls) throws org.json.JSONException {
        JSONArray a = new JSONArray();
        for (Layer l : ls)
            a.put(new JSONObject().put("id", l.id).put("file", l.file).put("mode", Blend.NAMES[l.mode]));
        return a;
    }

    private static Layer[] layersFrom(JSONArray a) throws org.json.JSONException {
        Layer[] ls = new Layer[a.length()];
        for (int i = 0; i < ls.length; i++) {
            JSONObject l = a.getJSONObject(i);
            ls[i] = new Layer(l.getInt("id"), l.getString("file"),
                    Math.max(0, Arrays.asList(Blend.NAMES).indexOf(l.getString("mode"))));
        }
        return ls;
    }

    private void save() throws IOException {
        try {
            JSONObject o = new JSONObject();
            o.put("layers", layersJson(snapshot()));
            o.put("nextId", nextId);
            o.put("nextJobId", nextJobId);
            o.put("width", width);
            o.put("height", height);
            o.put("curSlot", curSlot);
            o.put("prevSlot", prevSlot);
            o.put("curIds", toJson(curIds));
            if (prevIds != null)
                o.put("prevIds", toJson(prevIds));
            JSONArray js = new JSONArray();
            for (SaveJob j : jobs)
                js.put(new JSONObject().put("id", j.id).put("layers", layersJson(j.layers)).put("slot", j.slot)
                        .put("width", j.width).put("height", j.height).put("failures", j.failures));
            o.put("saves", js);
            File tmp = new File(stateFile.getPath() + ".tmp");  // app storage: long names are fine here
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
            layers.addAll(Arrays.asList(layersFrom(o.getJSONArray("layers"))));
            nextId = o.getInt("nextId");
            nextJobId = o.optInt("nextJobId", 1);
            width = o.getInt("width");
            height = o.getInt("height");
            curSlot = o.getInt("curSlot");
            prevSlot = o.getInt("prevSlot");
            curIds = fromJson(o.getJSONArray("curIds"));
            prevIds = o.has("prevIds") ? fromJson(o.getJSONArray("prevIds")) : null;
            jobs.clear();
            JSONArray js = o.optJSONArray("saves");
            for (int i = 0; js != null && i < js.length(); i++) {
                JSONObject j = js.getJSONObject(i);
                int slot = j.getInt("slot");
                if (slot >= 0 && !slotFile(slot).exists())
                    slot = -1;  // its composite is gone: render from the files instead
                jobs.add(new SaveJob(j.getInt("id"), layersFrom(j.getJSONArray("layers")), slot,
                        slot >= 0 ? j.getInt("width") : 0, slot >= 0 ? j.getInt("height") : 0, j.optInt("failures")));
            }
            if (!o.has("nextJobId") && curSlot >= 0) {
                // 0.4.x: its working composites are 1616x1080 (milestone 4), not full resolution
                Logger.i("stack: dropping the 0.4.x low-resolution working composite");
                curSlot = prevSlot = -1;
                curIds = new int[0];
                prevIds = null;
                width = height = 0;
                deleteSlotFiles();
            } else if (curSlot >= 0 && !slotFile(curSlot).exists()) {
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
                + (prevIds == null ? "none" : prevIds.length + " (slot " + prevSlot + ")") + ", " + width + "x" + height
                + ", " + jobs.size() + " save(s) waiting";
    }
}
