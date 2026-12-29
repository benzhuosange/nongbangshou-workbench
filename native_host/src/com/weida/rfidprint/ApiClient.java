package com.weida.rfidprint;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Third-party data lookup.
 * POST {"epc":"...","device":"BX6100-RFID","timestamp":...}
 * 200 {"code":0,"message":"ok","data":{"title":"...","qr":"...","printTime":"...",
 *      "fields":[{"label":"名称","value":"..."}]}}
 * Any non-2xx / non-zero business code / empty fields is a hard failure: nothing is printed.
 */
public final class ApiClient {
    public static final String PREFS = "rfidprint";
    public static final String DEFAULT_URL = "http://192.168.1.7:18080/api/tag";
    private static final int TIMEOUT_MS = 10000;
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;

    private ApiClient() { }

    public static LabelData fetch(Context context, String epc) throws ApiException {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String url = p.getString("api_url", DEFAULT_URL).trim();
        String token = p.getString("api_token", "").trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new ApiException("接口地址无效");
        }

        JSONObject req = new JSONObject();
        try {
            req.put("epc", epc);
            req.put("device", "BX6100-RFID");
            req.put("timestamp", System.currentTimeMillis());
        } catch (JSONException e) {
            throw new ApiException("构造请求失败");
        }
        byte[] body = req.toString().getBytes(StandardCharsets.UTF_8);

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setDoInput(true);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Connection", "close");
            if (token.length() > 0) conn.setRequestProperty("Authorization", "Bearer " + token);

            OutputStream os = conn.getOutputStream();
            try {
                os.write(body);
                os.flush();
            } finally {
                try { os.close(); } catch (Exception ignore) { }
            }

            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new ApiException("接口返回 HTTP " + status);
            }
            String text = readAll(conn.getInputStream());

            JSONObject root;
            try {
                root = new JSONObject(text);
            } catch (JSONException e) {
                throw new ApiException("接口返回不是 JSON");
            }
            String msg = root.optString("message", root.optString("msg", ""));
            if (root.has("code")) {
                Object c = root.opt("code");
                if (!isSuccessCode(c)) {
                    throw new ApiException("接口业务码异常 code=" + c + (msg.isEmpty() ? "" : "，" + msg));
                }
            } else if (root.has("success")) {
                if (!root.optBoolean("success", false)) {
                    throw new ApiException("接口返回失败" + (msg.isEmpty() ? "" : "：" + msg));
                }
            }

            JSONObject data = root.optJSONObject("data");
            if (data == null) throw new ApiException("接口缺少 data 字段");
            JSONArray arr = data.optJSONArray("fields");
            if (arr == null || arr.length() == 0) throw new ApiException("接口 data.fields 为空");

            LabelData d = new LabelData();
            d.epc = epc;
            d.title = clean(data.optString("title", ""));
            if (d.title.length() == 0) d.title = "标签";

            Set<String> seen = new HashSet<String>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.optJSONObject(i);
                if (f == null) continue;
                String label = clean(f.optString("label", f.optString("name", f.optString("key", ""))));
                String value = clean(f.optString("value", f.optString("val", "")));
                if (value.length() == 0) continue;
                if (!seen.add(label + "\u0001" + value)) continue;
                d.fields.add(new String[]{label, value});
            }
            if (d.fields.isEmpty()) throw new ApiException("接口 fields 中没有可打印的 value");

            d.qr = clean(data.optString("qr", ""));
            if (d.qr.length() == 0) d.qr = epc;
            d.printTime = clean(data.optString("printTime", ""));
            if (d.printTime.length() == 0) d.printTime = nowString();
            return d;
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException("接口超时（10 秒）");
        } catch (UnknownHostException e) {
            throw new ApiException("无法解析接口地址");
        } catch (ConnectException e) {
            throw new ApiException("无法连接接口服务");
        } catch (IOException e) {
            String m = e.getMessage();
            throw new ApiException("接口通信失败" + (m == null || m.isEmpty() ? "" : "：" + m));
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignore) { }
            }
        }
    }

    private static boolean isSuccessCode(Object c) {
        if (c instanceof Number) return ((Number) c).doubleValue() == 0d;
        if (c == null) return false;
        String s = c.toString().trim();
        return "0".equals(s) || "200".equals(s) || "ok".equalsIgnoreCase(s) || "success".equalsIgnoreCase(s);
    }

    private static String readAll(InputStream is) throws IOException {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > MAX_RESPONSE_BYTES) throw new IOException("响应超过 512KB");
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { is.close(); } catch (Exception ignore) { }
        }
    }

    /** Single-line, trimmed, with control characters replaced by spaces. */
    private static String clean(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\r' || ch == '\n' || ch == '\t') sb.append(' ');
            else if (ch >= 0x20) sb.append(ch);
        }
        String out = sb.toString();
        while (out.indexOf("  ") >= 0) out = out.replace("  ", " ");
        return out.trim();
    }

    static String nowString() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    public static class ApiException extends Exception {
        public ApiException(String message) {
            super(message);
        }
    }
}
