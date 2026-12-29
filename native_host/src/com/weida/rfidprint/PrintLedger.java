package com.weida.rfidprint;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Daily auto-print ledger.
 *
 * A tag (EPC) is auto-printed at most once per business day. The business day
 * rolls over at 06:00 local time: 00:00-05:59 still belongs to the previous day.
 * The ledger (printed EPCs + their raw API labels) is persisted, so restarting
 * the app does not defeat duplicate suppression. Manual "补打" bypasses it.
 */
public final class PrintLedger {
    public static final int RESET_HOUR = 6;

    private static final String KEY_DAY = "ledger_day";
    private static final String KEY_EPCS = "ledger_epcs";
    private static final String KEY_LABELS = "ledger_labels";
    private static final String KEY_LAST_RAW = "last_raw_json";

    private static String cacheDay = null;
    private static HashSet<String> cacheEpcs = new HashSet<String>();
    private static JSONObject cacheLabels = new JSONObject();

    private PrintLedger() { }

    public static String normalize(String epc) {
        return epc == null ? "" : epc.trim().toUpperCase(Locale.US);
    }

    /** Business day key, e.g. 2026-12-25; before 06:00 it is still the previous day. */
    public static String businessDay(long nowMillis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(nowMillis);
        if (c.get(Calendar.HOUR_OF_DAY) < RESET_HOUR) {
            c.add(Calendar.DAY_OF_MONTH, -1);
        }
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.getTime());
    }

    /** Milliseconds until the next local 06:00:00.000 boundary. */
    public static long millisUntilNextReset(long nowMillis) {
        Calendar next = Calendar.getInstance();
        next.setTimeInMillis(nowMillis);
        next.set(Calendar.HOUR_OF_DAY, RESET_HOUR);
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        if (next.getTimeInMillis() <= nowMillis) {
            next.add(Calendar.DAY_OF_MONTH, 1);
        }
        return next.getTimeInMillis() - nowMillis;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(ApiClient.PREFS, Context.MODE_PRIVATE);
    }

    /** Load cache from disk, rolling it over if the stored day is stale. Caller holds the class lock. */
    private static void loadLocked(Context context, long nowMillis) {
        SharedPreferences p = prefs(context);
        String today = businessDay(nowMillis);
        if (cacheDay == null) {
            String storedDay = p.getString(KEY_DAY, "");
            Set<String> storedEpcs = p.getStringSet(KEY_EPCS, null);
            if (today.equals(storedDay)) {
                cacheDay = today;
                cacheEpcs = storedEpcs == null ? new HashSet<String>() : new HashSet<String>(storedEpcs);
                try {
                    JSONObject storedLabels = new JSONObject(p.getString(KEY_LABELS, "{}"));
                    // Deep copy through text so the in-memory cache never aliases a pref value.
                    cacheLabels = new JSONObject(storedLabels.toString());
                } catch (Throwable t) {
                    cacheLabels = new JSONObject();
                }
            } else {
                cacheDay = today;
                cacheEpcs = new HashSet<String>();
                cacheLabels = new JSONObject();
                p.edit().putString(KEY_DAY, today).remove(KEY_EPCS).remove(KEY_LABELS).apply();
            }
        } else if (!cacheDay.equals(today)) {
            cacheDay = today;
            cacheEpcs = new HashSet<String>();
            cacheLabels = new JSONObject();
            p.edit().putString(KEY_DAY, today).remove(KEY_EPCS).remove(KEY_LABELS).apply();
        }
    }

    /**
     * Check the 06:00 boundary.
     * @return true only when an existing ledger actually rolled over to a new business day.
     */
    public static synchronized boolean rolloverIfNeeded(Context context) {
        long now = System.currentTimeMillis();
        String today = businessDay(now);
        if (cacheDay == null) {
            String storedDay = prefs(context).getString(KEY_DAY, "");
            if (storedDay.length() > 0 && !storedDay.equals(today)) {
                cacheDay = today;
                cacheEpcs = new HashSet<String>();
                cacheLabels = new JSONObject();
                prefs(context).edit().putString(KEY_DAY, today).remove(KEY_EPCS).remove(KEY_LABELS).apply();
                return true;
            }
            loadLocked(context, now);
            return false;
        }
        boolean rolled = !cacheDay.equals(today);
        if (rolled) loadLocked(context, now);
        return rolled;
    }

    /** True when this EPC has already been printed automatically in the current business day. */
    public static synchronized boolean isPrinted(Context context, String epc) {
        loadLocked(context, System.currentTimeMillis());
        String key = normalize(epc);
        return key.length() > 0 && cacheEpcs.contains(key);
    }

    /**
     * Record a successful automatic print and cache its raw API label for manual 补打.
     * @return number of distinct EPCs auto-printed in the current business day.
     */
    public static synchronized int markPrinted(Context context, LabelData raw) {
        loadLocked(context, System.currentTimeMillis());
        if (raw == null) return cacheEpcs.size();
        String key = normalize(raw.epc);
        if (key.length() == 0) return cacheEpcs.size();
        boolean changed = cacheEpcs.add(key);
        try {
            cacheLabels.put(key, toJson(raw));
            changed = true;
        } catch (Throwable ignore) { }
        if (changed) {
            prefs(context).edit()
                    .putStringSet(KEY_EPCS, new HashSet<String>(cacheEpcs))
                    .putString(KEY_LABELS, cacheLabels.toString())
                    .apply();
        }
        return cacheEpcs.size();
    }

    /** Cached original API label for an EPC printed today, or null. Used when a duplicate is scanned. */
    public static synchronized LabelData getLabel(Context context, String epc) {
        loadLocked(context, System.currentTimeMillis());
        JSONObject o = cacheLabels.optJSONObject(normalize(epc));
        return o == null ? null : fromJson(o);
    }

    public static synchronized int count(Context context) {
        loadLocked(context, System.currentTimeMillis());
        return cacheEpcs.size();
    }

    /** Keep the most recent raw label across app restarts so 补打 still works. */
    public static synchronized void saveLastRaw(Context context, LabelData raw) {
        if (raw == null) return;
        try {
            prefs(context).edit().putString(KEY_LAST_RAW, toJson(raw).toString()).apply();
        } catch (Throwable ignore) { }
    }

    public static synchronized LabelData loadLastRaw(Context context) {
        try {
            String json = prefs(context).getString(KEY_LAST_RAW, "");
            if (json == null || json.length() == 0) return null;
            return fromJson(new JSONObject(json));
        } catch (Throwable t) {
            return null;
        }
    }

    private static JSONObject toJson(LabelData d) throws Exception {
        JSONObject o = new JSONObject();
        o.put("epc", nvl(d.epc));
        o.put("title", nvl(d.title));
        o.put("qr", nvl(d.qr));
        o.put("printTime", nvl(d.printTime));
        o.put("serialNo", d.serialNo);
        o.put("showQr", d.showQr);
        o.put("showTime", d.showTime);
        o.put("showEpc", d.showEpc);
        o.put("qrAfterRow", d.qrAfterRow);
        o.put("paperWidthMm", d.paperWidthMm);
        o.put("paperHeightMm", d.paperHeightMm);
        o.put("titleSizeMm", d.titleSizeMm);
        o.put("textSizeMm", d.textSizeMm);
        o.put("qrSizeMm", d.qrSizeMm);
        o.put("contentOffsetYmm", d.contentOffsetYmm);
        o.put("titleBold", d.titleBold);
        o.put("textBold", d.textBold);
        o.put("titleAlign", d.titleAlign);
        JSONArray arr = new JSONArray();
        for (String[] f : d.fields) {
            JSONObject j = new JSONObject();
            j.put("label", nvl(f[0]));
            j.put("value", nvl(f[1]));
            arr.put(j);
        }
        o.put("fields", arr);
        return o;
    }

    private static LabelData fromJson(JSONObject o) {
        if (o == null) return null;
        try {
            LabelData d = new LabelData();
            d.epc = o.optString("epc", "");
            d.title = o.optString("title", "");
            d.qr = o.optString("qr", "");
            d.printTime = o.optString("printTime", "");
            d.serialNo = o.optInt("serialNo", 0);
            d.showQr = o.optBoolean("showQr", true);
            d.showTime = o.optBoolean("showTime", true);
            d.showEpc = o.optBoolean("showEpc", true);
            d.qrAfterRow = Math.max(0, Math.min(LabelTemplate.MAX_ROWS, o.optInt("qrAfterRow", 0)));
            d.paperWidthMm = o.optDouble("paperWidthMm", 0);
            d.paperHeightMm = o.optDouble("paperHeightMm", 0);
            d.titleSizeMm = o.optDouble("titleSizeMm", 0);
            d.textSizeMm = o.optDouble("textSizeMm", 0);
            d.qrSizeMm = o.optDouble("qrSizeMm", 18);
            d.contentOffsetYmm = o.optDouble("contentOffsetYmm", 0);
            d.titleBold = o.optBoolean("titleBold", true);
            d.textBold = o.optBoolean("textBold", false);
            d.titleAlign = o.optInt("titleAlign", 1);
            JSONArray arr = o.optJSONArray("fields");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject j = arr.optJSONObject(i);
                    if (j == null) continue;
                    d.fields.add(new String[]{j.optString("label", ""), j.optString("value", "")});
                }
            }
            return d;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}
