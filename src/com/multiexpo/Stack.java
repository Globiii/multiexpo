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
 * The stack being shot (its layers: source file and blend mode each) and the stacks waiting to be saved. Saved after
 * every change (app storage, stack.json, written atomically), so a crash, MENU or a battery pull resumes it, saves
 * included.
 *
 * Every layer has an id. The ghost (Stacker) keeps the ids it holds and compares them with the layers: a prefix means
 * "blend the rest", the previous ids being a prefix means "one step undone", anything else means "start again from
 * the first layer". That one rule covers new shots, Undo, Undo followed by a new shot, and resuming after power-off.
 * All methods are synchronized: the main thread adds and removes layers, Stacker's threads read them and finish saves.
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
        int failures;
        /**
         * How far the save got, to go on from there after a stop (Stacker.checkpoint): the unfinished file, the rows
         * in it, its length then, and the JPEG quality it is written with. rows 0: nothing to continue.
         */
        String tmp;
        int rows, quality;
        long bytes;

        SaveJob(int id, Layer[] layers, int failures) {
            this.id = id;
            this.layers = layers;
            this.failures = failures;
        }
    }

    private final File stateFile;
    private final ArrayList<Layer> layers = new ArrayList<Layer>();
    private final ArrayList<SaveJob> jobs = new ArrayList<SaveJob>();
    private int nextId = 1, nextJobId = 1;

    public Stack(File stateFile) {
        this.stateFile = stateFile;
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

    /** Finish the stack: it becomes a save job and a new, empty stack begins at once (shooting goes on while it saves). */
    public synchronized SaveJob finish() throws IOException {
        SaveJob job = new SaveJob(nextJobId++, snapshot(), 0);
        jobs.add(job);
        layers.clear();
        save();
        return job;
    }

    /**
     * Other blend modes for the layers (the finish screen's choice), one per layer. A layer whose mode changes gets a
     * new id, so the ghost blends it again; the first keeps its id, because it is copied in whatever its mode.
     * @return true if the blend changed (a layer after the first has another mode)
     */
    public synchronized boolean setModes(int[] modes) throws IOException {
        boolean blendChanged = false;
        for (int i = 0; i < layers.size(); i++) {
            Layer l = layers.get(i);
            if (l.mode == modes[i])
                continue;
            layers.set(i, new Layer(i == 0 ? l.id : nextId++, l.file, modes[i]));
            blendChanged |= i > 0;
        }
        save();
        return blendChanged;
    }

    /** Delete the stack: no layers. */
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

    /** The job is written (or given up): forget it. */
    public synchronized void jobDone(SaveJob job) throws IOException {
        jobs.remove(job);
        save();
    }

    /** @return the failures so far; the job stays queued (it is retried at the next start). */
    public synchronized int jobFailed(SaveJob job) throws IOException {
        job.failures++;
        job.rows = 0;  // the next try starts the file again
        save();
        return job.failures;
    }

    /** The job's unfinished file holds these rows in its first bytes bytes, safely on the card. */
    public synchronized void checkpoint(SaveJob job, String tmp, int rows, long bytes, int quality) throws IOException {
        job.tmp = tmp;
        job.rows = rows;
        job.bytes = bytes;
        job.quality = quality;
        save();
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
            JSONArray js = new JSONArray();
            for (SaveJob j : jobs)
                js.put(new JSONObject().put("id", j.id).put("layers", layersJson(j.layers))
                        .put("failures", j.failures).put("tmp", j.tmp).put("rows", j.rows).put("bytes", j.bytes)
                        .put("quality", j.quality));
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

    /** Loads the saved stack, if any (fields of the per-layer composites, up to 0.7.8, are ignored). */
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
            jobs.clear();
            JSONArray js = o.optJSONArray("saves");
            for (int i = 0; js != null && i < js.length(); i++) {
                JSONObject j = js.getJSONObject(i);
                SaveJob job = new SaveJob(j.getInt("id"), layersFrom(j.getJSONArray("layers")), j.optInt("failures"));
                job.tmp = j.optString("tmp", null);
                job.rows = j.optInt("rows");
                job.bytes = j.optLong("bytes");
                job.quality = j.optInt("quality");
                jobs.add(job);
            }
        } catch (org.json.JSONException e) {
            throw new IOException("stack from JSON: " + e);
        }
    }

    public synchronized String describe() {
        return layers.size() + " layers, " + jobs.size() + " save(s) waiting";
    }
}
