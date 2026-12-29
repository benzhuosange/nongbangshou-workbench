package com.weida.rfidprint;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Application-owned label template storage. Nothing in this class depends on
 * the install/uninstall state or directory of the RFID extension module.
 */
public final class LabelTemplateStore {
    public static final String BUILTIN_GENERAL = "builtin-general";
    public static final String BUILTIN_RED = "builtin-red";
    public static final String BUILTIN_WHITE = "builtin-white";

    private static final String DIRECTORY = "label_templates";
    private static final String PREFS = "label_template_store";
    private static final String KEY_SELECTED = "selected_id";
    private static final String SCHEMA_VERSION = "schemaVersion";
    private static final String TEMPLATE = "template";
    private static final int CURRENT_SCHEMA = 1;
    private static final int MAX_JSON_BYTES = 256 * 1024;

    private LabelTemplateStore() { }

    /** Returns built-ins first, followed by valid user templates in stable filename order. */
    public static synchronized List<LabelTemplate> list(Context context) {
        Context app = app(context);
        ArrayList<LabelTemplate> out = new ArrayList<LabelTemplate>();
        if (app == null) {
            out.add(builtin(BUILTIN_GENERAL));
            out.add(builtin(BUILTIN_RED));
            out.add(builtin(BUILTIN_WHITE));
            return out;
        }
        out.add(readBuiltIn(app, BUILTIN_GENERAL));
        out.add(readBuiltIn(app, BUILTIN_RED));
        out.add(readBuiltIn(app, BUILTIN_WHITE));

        File[] files = directory(app).listFiles();
        if (files != null) {
            Arrays.sort(files, new Comparator<File>() {
                @Override public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File file : files) {
                if (file == null || !file.isFile() || !file.getName().endsWith(".json")) continue;
                String id = file.getName().substring(0, file.getName().length() - 5);
                if (!validId(id) || isBuiltIn(id)) continue;
                LabelTemplate t = readTemplate(file, id);
                if (t != null) out.add(t);
            }
        }
        return out;
    }

    /** Always returns a usable template; unknown, missing or damaged ids fall back to 通用. */
    public static synchronized LabelTemplate get(Context context, String id) {
        Context app = app(context);
        String clean = clean(id);
        if (app == null) return isBuiltIn(clean) ? builtin(clean) : builtin(BUILTIN_GENERAL);
        if (isBuiltIn(clean)) return readBuiltIn(app, clean);
        if (validId(clean)) {
            LabelTemplate t = readTemplate(file(app, clean), clean);
            if (t != null) return t;
        }
        return readBuiltIn(app, BUILTIN_GENERAL);
    }

    /** Validates and atomically writes one template. Built-ins may be customized but not deleted. */
    public static synchronized boolean save(Context context, LabelTemplate template) {
        Context app = app(context);
        if (app == null || template == null) return false;
        FileOutputStream stream = null;
        AtomicFile atomic = null;
        try {
            LabelTemplate candidate = template.copy();
            if (candidate == null) return false;
            candidate.id = clean(candidate.id);
            candidate.name = clean(candidate.name);
            if (candidate.id.length() == 0) candidate.id = newId();
            if (!validId(candidate.id) || candidate.name.length() == 0 || candidate.name.length() > 80) return false;
            normalize(candidate);

            JSONObject root = new JSONObject();
            root.put(SCHEMA_VERSION, CURRENT_SCHEMA);
            root.put(TEMPLATE, candidate.toJson());
            if (!validEnvelope(root, candidate.id)) return false;

            File dir = directory(app);
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return false;
            atomic = new AtomicFile(file(app, candidate.id));
            stream = atomic.startWrite();
            stream.write(root.toString().getBytes("UTF-8"));
            stream.flush();
            atomic.finishWrite(stream);
            return true;
        } catch (Throwable ignore) {
            if (atomic != null && stream != null) {
                try { atomic.failWrite(stream); } catch (Throwable ignored) { }
            }
            return false;
        }
    }

    /** Deletes a user template. Built-in layouts are permanent and return false. */
    public static synchronized boolean delete(Context context, String id) {
        Context app = app(context);
        String clean = clean(id);
        if (app == null || isBuiltIn(clean) || !validId(clean)) return false;
        File target = file(app, clean);
        if (!target.isFile()) return false;
        boolean deleted = target.delete();
        if (deleted && clean.equals(preferences(app).getString(KEY_SELECTED, ""))) {
            preferences(app).edit().putString(KEY_SELECTED, BUILTIN_GENERAL).apply();
        }
        return deleted;
    }

    /** Creates and persists a user-owned deep copy, returning null only on failure. */
    public static synchronized LabelTemplate duplicate(Context context, String id, String newName) {
        Context app = app(context);
        if (app == null) return null;
        LabelTemplate copy = get(app, id).copy();
        copy.id = newId();
        String requested = clean(newName);
        if (requested.length() == 0) requested = clean(copy.name) + " 副本";
        copy.name = uniqueName(app, requested);
        return save(app, copy) ? copy : null;
    }

    /** Returns the selected valid template, repairing a missing/damaged selection to 通用. */
    public static synchronized LabelTemplate selected(Context context) {
        return get(context, getSelectedId(context));
    }

    public static synchronized String getSelectedId(Context context) {
        Context app = app(context);
        if (app == null) return BUILTIN_GENERAL;
        String id = clean(preferences(app).getString(KEY_SELECTED, BUILTIN_GENERAL));
        if (!exists(app, id)) {
            id = BUILTIN_GENERAL;
            preferences(app).edit().putString(KEY_SELECTED, id).apply();
        }
        return id;
    }

    /** Selects an existing template; an invalid id safely selects 通用 instead. */
    public static synchronized void setSelectedId(Context context, String id) {
        Context app = app(context);
        if (app == null) return;
        String clean = clean(id);
        preferences(app).edit().putString(KEY_SELECTED,
                exists(app, clean) ? clean : BUILTIN_GENERAL).apply();
    }

    public static boolean isBuiltIn(String id) {
        return BUILTIN_GENERAL.equals(id) || BUILTIN_RED.equals(id) || BUILTIN_WHITE.equals(id);
    }

    private static LabelTemplate readBuiltIn(Context app, String id) {
        if (validId(id)) {
            LabelTemplate override = readTemplate(file(app, id), id);
            if (override != null) return override;
        }
        return builtin(id);
    }

    private static LabelTemplate builtin(String id) {
        LabelTemplate t;
        if (BUILTIN_RED.equals(id)) t = LabelTemplate.redTemplate();
        else if (BUILTIN_WHITE.equals(id)) t = LabelTemplate.whiteTemplate();
        else t = LabelTemplate.defaults();

        // Keep identity stable even if a factory supplied a copy with no identity.
        if (BUILTIN_RED.equals(id)) {
            t.id = BUILTIN_RED;
            t.name = "红脏模板";
        } else if (BUILTIN_WHITE.equals(id)) {
            t.id = BUILTIN_WHITE;
            t.name = "白脏模板";
        } else {
            t.id = BUILTIN_GENERAL;
            t.name = "通用模板";
        }
        normalize(t);
        return t;
    }

    private static boolean exists(Context app, String id) {
        if (isBuiltIn(id)) return true;
        return validId(id) && readTemplate(file(app, id), id) != null;
    }

    private static LabelTemplate readTemplate(File source, String expectedId) {
        if (source == null || !source.isFile() || source.length() <= 0 || source.length() > MAX_JSON_BYTES) return null;
        FileInputStream in = null;
        try {
            in = new FileInputStream(source);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int total = 0;
            int count;
            while ((count = in.read(buffer)) >= 0) {
                total += count;
                if (total > MAX_JSON_BYTES) return null;
                out.write(buffer, 0, count);
            }
            JSONObject root = new JSONObject(new String(out.toByteArray(), "UTF-8"));
            if (!validEnvelope(root, expectedId)) return null;
            LabelTemplate t = LabelTemplate.fromJson(root.getJSONObject(TEMPLATE));
            if (t == null || !expectedId.equals(t.id)) return null;
            normalize(t);
            return t;
        } catch (Throwable ignore) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignore) { }
            }
        }
    }

    /** Structural schema validation is deliberately performed before fromJson(). */
    private static boolean validEnvelope(JSONObject root, String expectedId) {
        try {
            if (root == null || root.getInt(SCHEMA_VERSION) != CURRENT_SCHEMA) return false;
            JSONObject j = root.getJSONObject(TEMPLATE);
            String id = requiredString(j, "id", 64);
            String name = requiredString(j, "name", 80);
            if (!validId(id) || !id.equals(expectedId) || clean(name).length() == 0) return false;
            requiredString(j, "title", 512);
            requiredString(j, "qr", 1024);
            requiredBoolean(j, "showQr");
            requiredBoolean(j, "showTime");
            requiredBoolean(j, "showEpc");
            requiredInteger(j, "qrAfterRow", 0, LabelTemplate.MAX_ROWS);
            requiredNumber(j, "paperWidthMm", 10, 500, false);
            requiredNumber(j, "paperHeightMm", 10, 500, false);
            requiredNumber(j, "titleSizeMm", 0, 50, true);
            requiredNumber(j, "textSizeMm", 0, 50, true);
            requiredNumber(j, "qrSizeMm", 0, 300, true);
            requiredNumber(j, "contentOffsetYmm", -300, 300, true);
            requiredBoolean(j, "titleBold");
            requiredBoolean(j, "textBold");
            requiredInteger(j, "titleAlign", 0, 2);

            JSONArray rows = j.getJSONArray("rows");
            if (rows.length() > LabelTemplate.MAX_ROWS) return false;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                requiredString(row, "label", 256);
                requiredString(row, "value", 1024);
            }
            return true;
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static String requiredString(JSONObject object, String key, int maxLength) throws Exception {
        Object value = object.get(key);
        if (!(value instanceof String)) throw new Exception("string required: " + key);
        String text = (String) value;
        if (text.length() > maxLength) throw new Exception("string too long: " + key);
        return text;
    }

    private static void requiredBoolean(JSONObject object, String key) throws Exception {
        if (!(object.get(key) instanceof Boolean)) throw new Exception("boolean required: " + key);
    }

    private static void requiredInteger(JSONObject object, String key, int min, int max) throws Exception {
        Object value = object.get(key);
        if (!(value instanceof Number)) throw new Exception("number required: " + key);
        double number = ((Number) value).doubleValue();
        if (!finite(number) || number != Math.rint(number) || number < min || number > max) {
            throw new Exception("integer outside range: " + key);
        }
    }

    private static void requiredNumber(JSONObject object, String key, double min, double max,
                                       boolean zeroAllowed) throws Exception {
        Object value = object.get(key);
        if (!(value instanceof Number)) throw new Exception("number required: " + key);
        double number = ((Number) value).doubleValue();
        if (!finite(number)) throw new Exception("non-finite number: " + key);
        if (zeroAllowed && number == 0) return;
        if (number < min || number > max) throw new Exception("number outside range: " + key);
    }

    private static void normalize(LabelTemplate t) {
        if (t == null) return;
        t.id = clean(t.id);
        t.name = clean(t.name);
        t.title = t.title == null ? "" : t.title;
        t.qr = t.qr == null ? "" : t.qr;
        t.qrAfterRow = Math.max(0, Math.min(LabelTemplate.MAX_ROWS, t.qrAfterRow));
        t.titleAlign = Math.max(0, Math.min(2, t.titleAlign));
        for (int i = t.rows.size() - 1; i >= 0; i--) {
            LabelTemplate.Row row = t.rows.get(i);
            if (row == null || i >= LabelTemplate.MAX_ROWS) t.rows.remove(i);
            else {
                if (row.label == null) row.label = "";
                if (row.value == null) row.value = "";
            }
        }
    }

    private static String uniqueName(Context app, String requested) {
        String base = clean(requested);
        if (base.length() == 0) base = "新建模板";
        if (base.length() > 70) base = base.substring(0, 70);
        List<LabelTemplate> all = list(app);
        String candidate = base;
        int suffix = 2;
        while (nameUsed(all, candidate)) candidate = base + " " + suffix++;
        return candidate;
    }

    private static boolean nameUsed(List<LabelTemplate> all, String name) {
        for (LabelTemplate t : all) {
            if (t != null && name.equalsIgnoreCase(clean(t.name))) return true;
        }
        return false;
    }

    private static String newId() {
        return "user-" + UUID.randomUUID().toString();
    }

    private static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}");
    }

    private static File directory(Context app) {
        return new File(app.getFilesDir(), DIRECTORY);
    }

    private static File file(Context app, String id) {
        return new File(directory(app), id + ".json");
    }

    private static SharedPreferences preferences(Context app) {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static Context app(Context context) {
        if (context == null) return null;
        Context app = context.getApplicationContext();
        return app == null ? context : app;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean finite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }
}
