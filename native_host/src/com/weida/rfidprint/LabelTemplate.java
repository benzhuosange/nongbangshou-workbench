package com.weida.rfidprint;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Operator-editable print template. Values can reference {epc}, {title}, {qr},
 * {printTime}, {f1}..{fN} or any API field label such as {客户名}.
 * JSON remains compatible with the original single-template format.
 */
public final class LabelTemplate {
    public static final String KEY = "template_json";
    public static final int MAX_ROWS = 4;
    public static final int DEFAULT_QR_AFTER_ROW = 3;

    public static final class Row {
        public String label = "";
        public String value = "";
        public Row() { }
        public Row(String label, String value) {
            this.label = label == null ? "" : label;
            this.value = value == null ? "" : value;
        }
    }

    public String id = "default";
    public String name = "通用耳标标签";
    public String title = "";
    public String qr = "";
    public boolean showQr = true;
    public boolean showTime = true;
    public boolean showEpc = true;
    public int qrAfterRow = DEFAULT_QR_AFTER_ROW;
    public final List<Row> rows = new ArrayList<Row>();

    public double paperWidthMm = 40;
    public double paperHeightMm = 60;
    /** Zero selects the renderer's automatic maximum. */
    public double titleSizeMm = 3.4;
    public double textSizeMm = 3.4;
    public double qrSizeMm = 18;
    public double contentOffsetYmm = 0;
    public boolean titleBold = true;
    public boolean textBold = false;
    /** 0=left, 1=center, 2=right. */
    public int titleAlign = 1;

    public static LabelTemplate defaults() {
        LabelTemplate t = new LabelTemplate();
        t.id = "default";
        t.name = "通用耳标标签";
        t.title = "{标签类型}标签";
        t.qr = "{qr}";
        t.showQr = true;
        t.showTime = false;
        t.showEpc = false;
        t.qrAfterRow = DEFAULT_QR_AFTER_ROW;
        t.rows.add(new Row("打印时间", "{打印时间}"));
        t.rows.add(new Row("客户名", "{客户名}"));
        t.rows.add(new Row("耳标号", "{耳标号}"));
        t.rows.add(new Row("电话号码", "{电话号码}"));
        return t;
    }

    public static LabelTemplate redTemplate() {
        LabelTemplate t = defaults();
        t.id = "red";
        t.name = "红脏标签";
        t.title = "红脏标签";
        return t;
    }

    public static LabelTemplate whiteTemplate() {
        LabelTemplate t = defaults();
        t.id = "white";
        t.name = "白脏标签";
        t.title = "白脏标签";
        return t;
    }

    public JSONObject toJson() {
        JSONObject root = new JSONObject();
        try {
            root.put("schema", 2);
            root.put("id", safeId(id));
            root.put("name", nvl(name).trim());
            root.put("title", nvl(title).trim());
            root.put("qr", nvl(qr).trim());
            root.put("showQr", showQr);
            root.put("showTime", showTime);
            root.put("showEpc", showEpc);
            root.put("qrAfterRow", clampInt(qrAfterRow, 0, MAX_ROWS));
            root.put("paperWidthMm", clampDouble(paperWidthMm, 10, 120, 40));
            root.put("paperHeightMm", clampDouble(paperHeightMm, 10, 300, 60));
            root.put("titleSizeMm", clampDouble(titleSizeMm, 0, 12, 3.4));
            root.put("textSizeMm", clampDouble(textSizeMm, 0, 12, 3.4));
            root.put("qrSizeMm", clampDouble(qrSizeMm, 5, 60, 18));
            root.put("contentOffsetYmm", clampDouble(contentOffsetYmm, -8, 30, 0));
            root.put("titleBold", titleBold);
            root.put("textBold", textBold);
            root.put("titleAlign", clampInt(titleAlign, 0, 2));
            JSONArray arr = new JSONArray();
            for (int i = 0; i < rows.size() && i < MAX_ROWS; i++) {
                Row r = rows.get(i);
                if (r == null) continue;
                JSONObject j = new JSONObject();
                j.put("label", nvl(r.label).trim());
                j.put("value", nvl(r.value).trim());
                arr.put(j);
            }
            root.put("rows", arr);
        } catch (Throwable ignore) { }
        return root;
    }

    public static LabelTemplate fromJson(JSONObject root) {
        LabelTemplate t = new LabelTemplate();
        if (root == null) return defaults();
        try {
            t.id = safeId(root.optString("id", "custom-" + System.currentTimeMillis()));
            t.name = root.optString("name", "自定义模板").trim();
            if (t.name.length() == 0) t.name = "自定义模板";
            t.title = root.optString("title", "");
            t.qr = root.optString("qr", "");
            t.showQr = root.optBoolean("showQr", true);
            t.showTime = root.optBoolean("showTime", true);
            t.showEpc = root.optBoolean("showEpc", true);
            t.qrAfterRow = clampInt(root.optInt("qrAfterRow", DEFAULT_QR_AFTER_ROW), 0, MAX_ROWS);
            t.paperWidthMm = clampDouble(root.optDouble("paperWidthMm", 40), 10, 120, 40);
            t.paperHeightMm = clampDouble(root.optDouble("paperHeightMm", 60), 10, 300, 60);
            t.titleSizeMm = clampDouble(root.optDouble("titleSizeMm", 3.4), 0, 12, 3.4);
            t.textSizeMm = clampDouble(root.optDouble("textSizeMm", 3.4), 0, 12, 3.4);
            t.qrSizeMm = clampDouble(root.optDouble("qrSizeMm", 18), 5, 60, 18);
            t.contentOffsetYmm = clampDouble(root.optDouble("contentOffsetYmm", 0), -8, 30, 0);
            t.titleBold = root.optBoolean("titleBold", true);
            t.textBold = root.optBoolean("textBold", false);
            t.titleAlign = clampInt(root.optInt("titleAlign", 1), 0, 2);
            JSONArray arr = root.optJSONArray("rows");
            if (arr != null) {
                for (int i = 0; i < arr.length() && t.rows.size() < MAX_ROWS; i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r != null) t.rows.add(new Row(r.optString("label", ""), r.optString("value", "")));
                }
            }
        } catch (Throwable ignore) {
            return defaults();
        }
        return t;
    }

    public LabelTemplate copy() {
        return fromJson(toJson());
    }

    // Legacy single-template API kept for data migration and older callers.
    public static boolean exists(Context c) {
        return c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE).contains(KEY);
    }

    public static LabelTemplate load(Context c) {
        SharedPreferences p = c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE);
        String text = p.getString(KEY, "");
        if (text == null || text.trim().length() == 0) return defaults();
        try { return fromJson(new JSONObject(text)); }
        catch (Throwable ignore) { return defaults(); }
    }

    public void save(Context c) {
        c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, toJson().toString()).apply();
    }

    public static void clear(Context c) {
        c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply();
    }

    /** Resolve the selected named template; migrate an old single custom template once. */
    public static LabelData apply(Context c, LabelData raw) {
        if (raw == null) return new LabelData();
        migrateLegacy(c);
        return applyTemplate(LabelTemplateStore.selected(c), raw);
    }

    private static void migrateLegacy(Context c) {
        SharedPreferences p = c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE);
        if (p.getBoolean("template_store_migrated_v1", false)) return;
        if (exists(c)) {
            LabelTemplate old = load(c);
            old.id = LabelTemplateStore.BUILTIN_GENERAL;
            old.name = "通用模板";
            LabelTemplateStore.save(c, old);
            clear(c);
        }
        p.edit().putBoolean("template_store_migrated_v1", true).apply();
    }

    public static LabelData applyTemplate(LabelTemplate t, LabelData raw) {
        LabelData out = new LabelData();
        if (raw == null) return out;
        out.epc = raw.epc;
        out.printTime = raw.printTime;
        out.serialNo = raw.serialNo;
        out.showQr = raw.showQr;
        out.showTime = raw.showTime;
        out.showEpc = raw.showEpc;
        out.qrAfterRow = raw.qrAfterRow;
        out.title = raw.title;
        out.qr = raw.qr;
        for (int i = 0; i < raw.fields.size(); i++) {
            String[] f = raw.fields.get(i);
            if (f != null) out.fields.add(new String[]{f[0], f[1]});
        }
        if (t == null) return out;
        out.paperWidthMm = t.paperWidthMm;
        out.paperHeightMm = t.paperHeightMm;
        out.titleSizeMm = t.titleSizeMm;
        out.textSizeMm = t.textSizeMm;
        out.qrSizeMm = t.qrSizeMm;
        out.contentOffsetYmm = t.contentOffsetYmm;
        out.titleBold = t.titleBold;
        out.textBold = t.textBold;
        out.titleAlign = t.titleAlign;
        Map<String, String> map = placeholders(raw);
        String customTitle = render(nvl(t.title).trim(), map).trim();
        if (customTitle.length() > 0 && customTitle.indexOf('{') < 0) out.title = customTitle;
        String customQr = render(nvl(t.qr).trim(), map).trim();
        if (customQr.length() > 0 && customQr.indexOf('{') < 0) out.qr = customQr;
        out.showQr = t.showQr;
        out.showTime = t.showTime;
        out.showEpc = t.showEpc;
        out.qrAfterRow = clampInt(t.qrAfterRow, 0, MAX_ROWS);
        out.fields.clear();
        for (int i = 0; i < t.rows.size() && i < MAX_ROWS; i++) {
            Row r = t.rows.get(i);
            if (r == null) continue;
            String label = render(nvl(r.label), map).trim();
            String value = render(nvl(r.value), map).trim();
            if (value.length() == 0) continue;
            out.fields.add(new String[]{label, value});
        }
        return out;
    }

    private static Map<String, String> placeholders(LabelData raw) {
        Map<String, String> m = new HashMap<String, String>();
        m.put("epc", nvl(raw.epc));
        m.put("EPC", nvl(raw.epc));
        m.put("title", nvl(raw.title));
        m.put("qr", nvl(raw.qr));
        m.put("printTime", nvl(raw.printTime));
        m.put("serial", String.valueOf(raw.serialNo));
        m.put("serialNo", String.valueOf(raw.serialNo));
        for (int i = 0; i < raw.fields.size(); i++) {
            String[] f = raw.fields.get(i);
            if (f == null) continue;
            String label = nvl(f[0]).trim();
            String value = nvl(f[1]);
            if (label.length() > 0) m.put(label, value);
            m.put("f" + (i + 1), value);
        }
        return m;
    }

    private static String render(String tpl, Map<String, String> map) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < tpl.length()) {
            char ch = tpl.charAt(i);
            if (ch == '{') {
                int end = tpl.indexOf('}', i + 1);
                if (end > i + 1) {
                    String key = tpl.substring(i + 1, end).trim();
                    if (map.containsKey(key)) {
                        out.append(nvl(map.get(key)));
                        i = end + 1;
                        continue;
                    }
                }
            }
            out.append(ch);
            i++;
        }
        return out.toString();
    }

    private static String safeId(String value) {
        String s = nvl(value).trim().toLowerCase();
        if (s.matches("[a-z0-9][a-z0-9_-]{0,48}")) return s;
        return "custom-" + System.currentTimeMillis();
    }
    private static int clampInt(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private static double clampDouble(double v, double lo, double hi, double fallback) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return fallback;
        return Math.max(lo, Math.min(hi, v));
    }
    private static String nvl(String s) { return s == null ? "" : s; }
}
