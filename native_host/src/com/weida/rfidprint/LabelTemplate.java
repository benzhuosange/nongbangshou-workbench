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
 * Operator-editable print template. It is applied to the raw data returned by the
 * third-party API; the API itself remains the source of the values.
 *
 * Supported placeholders: {epc}, {title}, {qr}, {printTime}, {f1}..{fN} and any
 * non-empty API field label such as {名称}.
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

    public String title = "";
    public String qr = "";
    public boolean showQr = true;
    public boolean showTime = true;
    public boolean showEpc = true;
    public int qrAfterRow = DEFAULT_QR_AFTER_ROW;
    public final List<Row> rows = new ArrayList<Row>();

    /**
     * Built-in business layout for the current slaughterhouse ear-tag labels:
     * title comes from the API field 标签类型 (红脏 / 白脏), followed by
     * 打印时间 → 客户名 → 耳标号 → 溯源二维码 → 电话号码.
     */
    public static LabelTemplate defaults() {
        LabelTemplate t = new LabelTemplate();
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

    public static boolean exists(Context c) {
        return c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE).contains(KEY);
    }

    public static LabelTemplate load(Context c) {
        LabelTemplate t = new LabelTemplate();
        SharedPreferences p = c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE);
        String text = p.getString(KEY, "");
        if (text == null || text.trim().length() == 0) return t;
        try {
            JSONObject root = new JSONObject(text);
            t.title = root.optString("title", "");
            t.qr = root.optString("qr", "");
            t.showQr = root.optBoolean("showQr", true);
            t.showTime = root.optBoolean("showTime", true);
            t.showEpc = root.optBoolean("showEpc", true);
            t.qrAfterRow = Math.max(0, Math.min(MAX_ROWS, root.optInt("qrAfterRow", DEFAULT_QR_AFTER_ROW)));
            JSONArray arr = root.optJSONArray("rows");
            if (arr != null) {
                for (int i = 0; i < arr.length() && t.rows.size() < MAX_ROWS; i++) {
                    JSONObject r = arr.optJSONObject(i);
                    if (r == null) continue;
                    t.rows.add(new Row(r.optString("label", ""), r.optString("value", "")));
                }
            }
        } catch (Throwable ignore) {
            return new LabelTemplate();
        }
        return t;
    }

    public void save(Context c) {
        try {
            JSONObject root = new JSONObject();
            root.put("title", nvl(title).trim());
            root.put("qr", nvl(qr).trim());
            root.put("showQr", showQr);
            root.put("showTime", showTime);
            root.put("showEpc", showEpc);
            root.put("qrAfterRow", Math.max(0, Math.min(MAX_ROWS, qrAfterRow)));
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
            c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY, root.toString()).apply();
        } catch (Throwable ignore) { }
    }

    public static void clear(Context c) {
        c.getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY).apply();
    }

    /** Returns a printable copy of raw; raw itself is kept intact for later template edits / reprints. */
    public static LabelData apply(Context c, LabelData raw) {
        if (raw == null) return new LabelData();
        // No saved custom template yet → use the built-in red/white label layout.
        return applyTemplate(exists(c) ? load(c) : defaults(), raw);
    }

    /** Applies an in-memory template (used for live preview before saving). */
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
            out.fields.add(new String[]{f[0], f[1]});
        }
        if (t == null) return out;
        Map<String, String> map = placeholders(raw);
        String customTitle = render(nvl(t.title).trim(), map).trim();
        // If the API has no such field but already sent a ready title, keep raw.title.
        if (customTitle.length() > 0 && customTitle.indexOf('{') < 0) out.title = customTitle;
        String customQr = render(nvl(t.qr).trim(), map).trim();
        if (customQr.length() > 0 && customQr.indexOf('{') < 0) out.qr = customQr;

        out.showQr = t.showQr;
        out.showTime = t.showTime;
        out.showEpc = t.showEpc;
        out.qrAfterRow = Math.max(0, Math.min(MAX_ROWS, t.qrAfterRow));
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
        int n = tpl.length();
        while (i < n) {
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

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}
