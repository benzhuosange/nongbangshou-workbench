package com.nongbang.plugins;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.weida.rfidprint.PrintService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Native extension host injected into the Nongbangshou handheld APK.
 *
 * The host, hardware bridges and task-aware print queue are local. Feature
 * modules are discovered from the configured public repository and installed
 * under filesDir/plugins. An installed RFID module enables the ear-tag scan
 * button and the hardware trigger receiver.
 */
public class PluginCenterActivity extends Activity {
    private static final String PREFS = "rfidprint";
    private static final String MODULE_ID = "rfid-ear-tag-print";
    private static final String DEFAULT_REPO = "benzhuosange/nongbangshou-workbench";
    private static final String DEFAULT_API = "http://192.168.1.7:18080/api/tag";
    private static final int BLUE = 0xFF1557D6;
    private static final int INK = 0xFF17233D;
    private static final int MUTED = 0xFF64748B;
    private static final int BG = 0xFFF3F6FB;

    private Handler ui;
    private LinearLayout moduleList;
    private LinearLayout workflow;
    private TextView repoStatus;
    private TextView printerStatus;
    private TextView resultStatus;
    private TextView fieldsView;
    private TextView scanStatus;
    private TextView logsView;
    private EditText repoInput;
    private EditText apiInput;
    private Button scanButton;
    private Button printerButton;
    private EditText manualEpcInput;
    private volatile boolean triggerHeld = false;
    private volatile String pendingTestEpc = "";

    private volatile boolean pageAlive = false;
    private volatile boolean scanning = false;
    private volatile int scanGeneration = 0;
    private volatile Object uhfManager;
    private volatile Method inventoryByTimer;
    private volatile boolean uhfInitTried = false;
    private volatile String uhfInitError = "";
    private volatile String moduleRevision = "";

    private final BroadcastReceiver triggerReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            int code = intent.getIntExtra("keyCode", 0);
            if (code == 0) code = intent.getIntExtra("keycode", 0);
            boolean down = intent.getBooleanExtra("keydown", false);
            if (code == 133 || code == 134 || code == 137) {
                handleTriggerSignal(down, "广播 keyCode=" + code);
            }
        }
    };

    private final Runnable uiTicker = new Runnable() {
        @Override public void run() {
            if (!pageAlive) return;
            refreshPrintState();
            ui.postDelayed(this, 650);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Handler(Looper.getMainLooper());
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!p.contains("api_url")) p.edit().putString("api_url", DEFAULT_API).apply();
        // The patch-verified DT5150 on this fixture is the default; users can
        // scan and pick another printer from the UI.
        if (!p.contains("printer_mac")) {
            p.edit().putString("printer_name", "DT5150-C61191978")
             .putString("printer_mac", "28:D4:1E:9A:B8:54")
             .putString("printer_type", "DUAL").apply();
        }
        setContentView(buildUi());
        requestRuntimePermissions();
        IntentFilter filter = new IntentFilter();
        filter.addAction("android.rfid.FUN_KEY");
        filter.addAction("android.intent.action.FUN_KEY");
        try { registerReceiver(triggerReceiver, filter); } catch (Exception ignored) { }
        String savedRepo = p.getString("repo", "");
        if (savedRepo != null && savedRepo.trim().length() > 0) repoInput.setText(savedRepo.trim());
        refreshModuleUi();
        searchRepository();
        handleIntentExtras(getIntent());
    }

    private void handleIntentExtras(Intent it) {
        if (it == null) return;
        String epc = it.getStringExtra("epc");
        if (epc != null && epc.trim().length() > 0) {
            pendingTestEpc = epc.trim();
            it.removeExtra("epc");
            tryDeliverPendingEpc();
        }
    }

    private void tryDeliverPendingEpc() {
        final String epc = pendingTestEpc;
        if (epc == null || epc.length() == 0) return;
        if (!moduleInstalled()) return;
        pendingTestEpc = "";
        ui.postDelayed(new Runnable() { public void run() {
            if (!pageAlive) return;
            PrintService.ensureStarted(getApplicationContext());
            PrintService.handleEpc(getApplicationContext(), epc, "指定耳标测试");
            toast("已提交耳标 " + epc + " 取数打印");
        }}, 800L);
    }

    /** BLE discovery needs location; Android 12+ also asks for nearby-device access. */
    private void requestRuntimePermissions() {
        if (Build.VERSION.SDK_INT < 23) return;
        ArrayList<String> wanted = new ArrayList<String>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.ACCESS_FINE_LOCATION);
            wanted.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                wanted.add(Manifest.permission.BLUETOOTH_SCAN);
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                wanted.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        }
        if (!wanted.isEmpty()) requestPermissions(wanted.toArray(new String[0]), 1001);
    }

    @Override protected void onResume() {
        super.onResume();
        pageAlive = true;
        ui.removeCallbacks(uiTicker);
        ui.post(uiTicker);
        if (moduleInstalled()) PrintService.ensureStarted(getApplicationContext());
        tryDeliverPendingEpc();
    }

    @Override protected void onPause() {
        pageAlive = false;
        ui.removeCallbacks(uiTicker);
        triggerHeld = false;
        stopScan("插件页已切到后台，扫描已停止");
        super.onPause();
    }

    @Override protected void onDestroy() {
        pageAlive = false;
        ui.removeCallbacks(uiTicker);
        try { unregisterReceiver(triggerReceiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntentExtras(intent);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int k = event.getKeyCode();
        if (k == 133 || k == 134 || k == 137) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) handleTriggerSignal(true, "按键 keyCode=" + k);
            } else if (event.getAction() == KeyEvent.ACTION_UP) {
                handleTriggerSignal(false, "按键 keyCode=" + k);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private synchronized void handleTriggerSignal(boolean down, String source) {
        if (down) {
            if (triggerHeld) return;
            triggerHeld = true;
            startHardwareScan(133);
        } else {
            triggerHeld = false;
            stopScan("已松开扳机，停止扫描");
        }
    }

    private int dp(int n) { return (int) Math.ceil(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }
    private TextView text(String s, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(2), 1.0f);
        return v;
    }
    private Button button(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(bg, 10));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setMinHeight(dp(46));
        return b;
    }
    private LinearLayout card(int pad) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        GradientDrawable g = round(Color.WHITE, 16);
        g.setStroke(dp(1), 0xFFE0E7F1);
        c.setBackground(g);
        c.setElevation(dp(1));
        return c;
    }
    private LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    private LinearLayout.LayoutParams matchWrap(int topMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topMargin);
        return p;
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(30));
        scroll.addView(root);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("扩展插件", 26, INK, true);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button back = button("返回农帮首", 0xFFE4EBF7, BLUE);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            try {
                Intent li = getPackageManager().getLaunchIntentForPackage(getPackageName());
                if (li != null) { li.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT); startActivity(li); }
                finish();
            } catch (Exception e) { finish(); }
        } });
        top.addView(back, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(top);
        TextView sub = text("农帮首 · 插件仓库与智能装备扩展", 14, MUTED, false);
        root.addView(sub, matchWrap(4));

        LinearLayout repoCard = card(16);
        repoCard.addView(text("插件仓库", 17, INK, true));
        repoCard.addView(text("输入 GitHub 仓库（owner/repo），搜索可安装的能力模块。", 13, MUTED, false), matchWrap(4));
        repoInput = new EditText(this);
        repoInput.setSingleLine(true);
        repoInput.setText(DEFAULT_REPO);
        repoInput.setTextSize(15);
        repoInput.setTextColor(INK);
        repoInput.setHint("owner/repo");
        repoInput.setBackground(round(0xFFF1F5FB, 9));
        repoInput.setPadding(dp(12), dp(9), dp(12), dp(9));
        repoCard.addView(repoInput, matchWrap(10));
        Button search = button("搜索仓库", BLUE, Color.WHITE);
        search.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { searchRepository(); } });
        repoCard.addView(search, matchWrap(10));
        repoStatus = text("等待搜索仓库…", 13, MUTED, false);
        repoCard.addView(repoStatus, matchWrap(9));
        root.addView(repoCard, matchWrap(16));

        TextView available = text("仓库里的模块", 18, INK, true);
        root.addView(available, matchWrap(18));
        moduleList = new LinearLayout(this);
        moduleList.setOrientation(LinearLayout.VERTICAL);
        root.addView(moduleList, matchWrap(6));

        workflow = new LinearLayout(this);
        workflow.setOrientation(LinearLayout.VERTICAL);
        workflow.addView(sectionTitle("已安装模块 · RFID 耳标取号打印"), matchWrap(18));

        LinearLayout printerCard = card(16);
        printerCard.addView(text("① 德佟蓝牙标签打印机", 17, INK, true));
        printerStatus = text("打印机服务准备中…", 15, MUTED, true);
        printerCard.addView(printerStatus, matchWrap(7));
        printerButton = button("搜索并选择打印机", 0xFFE4EBF7, BLUE);
        printerButton.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { discoverPrinters(); } });
        printerCard.addView(printerButton, matchWrap(10));
        workflow.addView(printerCard, matchWrap(10));

        LinearLayout apiCard = card(16);
        apiCard.addView(text("② 业务接口", 17, INK, true));
        apiCard.addView(text("扫描到的耳标号 POST 到此接口，由返回字段生成标签。", 13, MUTED, false), matchWrap(4));
        apiInput = new EditText(this);
        apiInput.setSingleLine(true);
        apiInput.setTextSize(14);
        apiInput.setTextColor(INK);
        apiInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        apiInput.setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString("api_url", DEFAULT_API));
        apiInput.setBackground(round(0xFFF1F5FB, 9));
        apiInput.setPadding(dp(12), dp(9), dp(12), dp(9));
        apiCard.addView(apiInput, matchWrap(9));
        Button saveApi = button("保存接口地址", 0xFFE4EBF7, BLUE);
        saveApi.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String url = apiInput.getText().toString().trim();
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    toast("接口地址需以 http:// 或 https:// 开头");
                    return;
                }
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("api_url", url).apply();
                PrintService.notifyConfigChanged(getApplicationContext());
                toast("接口地址已保存");
            }
        });
        apiCard.addView(saveApi, matchWrap(9));
        workflow.addView(apiCard, matchWrap(10));

        LinearLayout scanCard = card(16);
        scanCard.addView(text("③ 扫描耳标并打印", 17, INK, true));
        scanCard.addView(text("点击下方按钮，或按住手持机扳机。每次只取一枚耳标：停止扫描、取数并打印头一张标签；松开或再次点击可取消。", 13, MUTED, false), matchWrap(5));
        scanButton = button("开始扫描耳标", BLUE, Color.WHITE);
        scanButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        scanButton.setMinHeight(dp(58));
        scanButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (scanning) stopScan("已取消扫描");
                else startScan("屏幕按钮");
            }
        });
        scanCard.addView(scanButton, matchWrap(12));
        scanStatus = text("等待扫描", 14, MUTED, true);
        scanCard.addView(scanStatus, matchWrap(8));
        workflow.addView(scanCard, matchWrap(10));

        LinearLayout manualCard = card(16);
        manualCard.addView(text("模拟 / 指定耳标测试", 16, INK, true));
        manualCard.addView(text("不用读卡也能验证取数与打印：输入 EPC（十六进制耳标号）直接请求接口并打印。", 13, MUTED, false), matchWrap(4));
        manualEpcInput = new EditText(this);
        manualEpcInput.setSingleLine(true);
        manualEpcInput.setTextSize(15);
        manualEpcInput.setTextColor(INK);
        manualEpcInput.setHint("例如 6180000000012346");
        manualEpcInput.setText("6180000000012346");
        manualEpcInput.setBackground(round(0xFFF1F5FB, 9));
        manualEpcInput.setPadding(dp(12), dp(9), dp(12), dp(9));
        manualCard.addView(manualEpcInput, matchWrap(8));
        Button runManual = button("用此耳标号取数并打印", 0xFFE6F4FF, BLUE);
        runManual.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String epc = manualEpcInput.getText().toString().trim().toUpperCase(Locale.ROOT);
                epc = epc.replace(" ", "");
                if (epc.length() < 4 || !epc.matches("[0-9A-F]+")) { toast("请输入有效的十六进制耳标号"); return; }
                PrintService.ensureStarted(getApplicationContext());
                PrintService.handleEpc(getApplicationContext(), epc, "手动指定耳标");
            }
        });
        manualCard.addView(runManual, matchWrap(9));
        workflow.addView(manualCard, matchWrap(10));

        LinearLayout resultCard = card(16);
        resultCard.addView(text("打印任务", 17, INK, true));
        resultStatus = text("安装模块并连接打印机后即可取数打印", 16, MUTED, true);
        resultCard.addView(resultStatus, matchWrap(7));
        fieldsView = text("", 14, INK, false);
        resultCard.addView(fieldsView, matchWrap(7));
        Button reprint = button("补打上一条", 0xFFFFF0DC, 0xFF9A4A00);
        reprint.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { PrintService.requestReprint(getApplicationContext()); } });
        resultCard.addView(reprint, matchWrap(9));
        logsView = text("", 12, MUTED, false);
        resultCard.addView(logsView, matchWrap(8));
        workflow.addView(resultCard, matchWrap(10));
        root.addView(workflow);
        return scroll;
    }
    private TextView sectionTitle(String s) {
        TextView t = text(s, 18, INK, true);
        t.setPadding(dp(2), 0, 0, 0);
        return t;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------------------------------------------------------- repository
    private String normalizeRepo(String raw) {
        String s = raw == null ? "" : raw.trim();
        s = s.replace("https://github.com/", "").replace("http://github.com/", "");
        if (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (!s.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) return "";
        return s;
    }
    private List<String> rawCandidates(String repo, String path) {
        String clean = path.startsWith("/") ? path.substring(1) : path;
        List<String> u = new ArrayList<String>();
        u.add("https://raw.githubusercontent.com/" + repo + "/main/" + clean);
        u.add("https://cdn.jsdelivr.net/gh/" + repo + "@main/" + clean);
        u.add("https://gh-proxy.com/https://raw.githubusercontent.com/" + repo + "/main/" + clean);
        return u;
    }
    private byte[] download(String address, int maxBytes, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("Accept", "application/json, application/octet-stream, */*");
        c.setRequestProperty("User-Agent", "Nongbangshou-Workbench-PluginCenter/1.0");
        try {
            int status = c.getResponseCode();
            if (status < 200 || status >= 300) throw new RuntimeException("HTTP " + status);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n, total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new RuntimeException("响应超过大小限制");
                out.write(buf, 0, n);
            }
            in.close();
            return out.toByteArray();
        } finally { c.disconnect(); }
    }
    private byte[] downloadRepoFile(String repo, String path, int maxBytes) throws Exception {
        Exception last = null;
        StringBuilder errors = new StringBuilder();
        for (String u : rawCandidates(repo, path)) {
            try {
                byte[] b = download(u, maxBytes, 6500);
                if (b == null || b.length == 0) throw new RuntimeException("empty");
                return b;
            } catch (Exception e) {
                last = e;
                if (errors.length() > 0) errors.append("；");
                errors.append(new URL(u).getHost()).append(" ").append(e.getClass().getSimpleName());
            }
        }
        throw new Exception("仓库下载失败（" + errors + "）", last);
    }
    private void searchRepository() {
        final String repo = normalizeRepo(repoInput.getText().toString());
        if (repo.length() == 0) { repoStatus.setText("仓库格式应为 owner/repo，例如 " + DEFAULT_REPO); return; }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("repo", repo).apply();
        repoStatus.setText("正在搜索 " + repo + " …");
        moduleList.removeAllViews();
        new Thread(new Runnable() { public void run() {
            try {
                byte[] bytes = downloadRepoFile(repo, "modules/index.json", 512 * 1024);
                final JSONObject index = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                final JSONArray modules = index.optJSONArray("modules");
                if (modules == null) throw new Exception("仓库清单缺少 modules");
                ui.post(new Runnable() { public void run() {
                    repoStatus.setText("仓库已连接 · " + modules.length() + " 个模块 · " + "模块清单已从远程读取");
                    lastRepo = repo;
                    lastModules = modules;
                    renderModules(repo, modules);
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() { repoStatus.setText("搜索失败：" + message(e)); } });
            }
        }}).start();
    }
    private String lastRepo = "";
    private JSONArray lastModules = null;
    private String message(Exception e) {
        String s = e.getMessage();
        return s == null || s.length() == 0 ? e.getClass().getSimpleName() : s;
    }
    private void renderModules(final String repo, JSONArray modules) {
        moduleList.removeAllViews();
        for (int i = 0; i < modules.length(); i++) {
            final JSONObject m = modules.optJSONObject(i);
            if (m == null) continue;
            final String id = m.optString("id");
            LinearLayout c = card(15);
            c.addView(text(m.optString("name", id), 18, INK, true));
            c.addView(text("版本 " + m.optString("version", "-") + " · " + m.optString("author", repo), 12, MUTED, false), matchWrap(3));
            c.addView(text(m.optString("description", ""), 14, INK, false), matchWrap(7));
            final boolean installed = moduleInstalled(id);
            TextView state = text(installed ? "● 已安装到本机" : "○ 未安装", 13, installed ? 0xFF087F5B : MUTED, true);
            c.addView(state, matchWrap(8));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            Button install = button(installed ? "重新安装" : "安装到农帮首", BLUE, Color.WHITE);
            install.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { installModule(repo, m, install); } });
            row.addView(install, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (installed) {
                Button uninstall = button("卸载", 0xFFFFE8E8, 0xFFB42318);
                uninstall.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        deleteTree(moduleDir(id));
                        refreshModuleUi();
                        if (lastModules != null) {
                            renderModules(lastRepo, lastModules);
                        } else {
                            searchRepository();
                        }
                        toast("模块已卸载");
                    }
                });
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                rp.leftMargin = dp(8);
                row.addView(uninstall, rp);
            }
            c.addView(row, matchWrap(9));
            moduleList.addView(c, matchWrap(8));
        }
        if (modules.length() == 0) moduleList.addView(text("仓库暂时没有模块", 14, MUTED, false));
    }
    private void installModule(final String repo, final JSONObject m, final Button trigger) {
        final String id = m.optString("id", "");
        final String archive = m.optString("archive", "");
        final String expected = m.optString("sha256", "").toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9][a-z0-9-]+") || archive.length() == 0) { toast("模块清单无效"); return; }
        trigger.setEnabled(false);
        trigger.setText("下载校验中…");
        new Thread(new Runnable() { public void run() {
            File temp = new File(getCacheDir(), "plugin-download-" + System.currentTimeMillis() + ".zip");
            try {
                byte[] b = downloadRepoFile(repo, archive, 4 * 1024 * 1024);
                String actual = sha256(b);
                if (expected.length() > 0 && !expected.equals(actual)) throw new Exception("SHA-256 校验失败，拒绝安装");
                writeFile(temp, b);
                File target = moduleDir(id);
                File staging = new File(getFilesDir(), "plugins/.staging-" + id);
                deleteTree(staging);
                if (!staging.mkdirs()) throw new Exception("无法创建模块目录");
                ZipInputStream zin = new ZipInputStream(new FileInputStream(temp));
                byte[] buf = new byte[8192];
                int total = 0;
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    String name = e.getName().replace('\\', '/');
                    if (e.isDirectory()) continue;
                    if (name.startsWith("/") || name.contains("..") || name.length() > 100) throw new Exception("模块包路径非法");
                    File outFile = new File(staging, name);
                    String canonical = outFile.getCanonicalPath();
                    if (!canonical.startsWith(staging.getCanonicalPath() + File.separator)) throw new Exception("模块包路径非法");
                    File parent = outFile.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) throw new Exception("无法创建模块子目录");
                    FileOutputStream fos = new FileOutputStream(outFile);
                    int n;
                    while ((n = zin.read(buf)) > 0) {
                        total += n;
                        if (total > 8 * 1024 * 1024) throw new Exception("模块解压后过大");
                        fos.write(buf, 0, n);
                    }
                    fos.close();
                    zin.closeEntry();
                }
                zin.close();
                File manifest = new File(staging, "manifest.json");
                if (!manifest.isFile()) throw new Exception("模块包缺少 manifest.json");
                JSONObject installed = new JSONObject(new String(readAll(manifest), StandardCharsets.UTF_8));
                if (!id.equals(installed.optString("id"))) throw new Exception("模块包与清单不匹配");
                deleteTree(target);
                File plugins = target.getParentFile();
                if (plugins != null && !plugins.exists()) plugins.mkdirs();
                if (!staging.renameTo(target)) throw new Exception("无法启用模块");
                getSharedPreferences("nbs_plugin_host", MODE_PRIVATE).edit()
                    .putString("module_" + id + "_version", m.optString("version"))
                    .putString("module_" + id + "_sha256", actual)
                    .putString("module_" + id + "_repo", repo).apply();
                moduleRevision = actual;
                ui.post(new Runnable() { public void run() {
                    trigger.setEnabled(true);
                    if (lastModules != null) {
                        renderModules(repo, lastModules);
                    } else {
                        trigger.setText("重新安装");
                    }
                    refreshModuleUi();
                    toast("模块安装成功，已启用耳标扫描与打印");
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    trigger.setEnabled(true);
                    trigger.setText("安装到农帮首");
                    toolbarToast("安装失败：" + message(e));
                }});
            } finally { if (temp.exists()) temp.delete(); }
        }}).start();
    }
    private void toolbarToast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private File moduleDir(String id) { return new File(new File(getFilesDir(), "plugins"), id); }
    private boolean moduleInstalled() { return moduleInstalled(MODULE_ID); }
    private boolean moduleInstalled(String id) { return new File(moduleDir(id), "manifest.json").isFile(); }
    private void refreshModuleUi() {
        boolean ok = moduleInstalled();
        workflow.setVisibility(ok ? View.VISIBLE : View.GONE);
        if (ok && pageAlive) PrintService.ensureStarted(getApplicationContext());
        if (ok) tryDeliverPendingEpc();
        this.setTitle("扩展插件");
    }
    private void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
    private void writeFile(File f, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        out.write(data);
        out.close();
    }
    private byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[4096]; int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close(); return out.toByteArray();
    }
    private String sha256(byte[] b) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        byte[] h = d.digest(b);
        StringBuilder s = new StringBuilder();
        for (byte x : h) s.append(String.format(Locale.ROOT, "%02x", x & 255));
        return s.toString();
    }

    // ------------------------------------------------------- printer + API
    private void discoverPrinters() {
        if (!moduleInstalled()) return;
        printerButton.setEnabled(false);
        printerButton.setText("正在搜索附近打印机…");
        PrintService.requestScan(getApplicationContext());
        ui.postDelayed(new Runnable() { public void run() {
            printerButton.setEnabled(true);
            printerButton.setText("搜索并选择打印机");
            List<?> found = PrintService.getDiscovered();
            if (found == null || found.isEmpty()) { toast("没有发现德佟打印机，请确认打印机已开机"); return; }
            final List<Object> choices = new ArrayList<Object>(found);
            final String[] labels = new String[choices.size()];
            for (int i = 0; i < choices.size(); i++) {
                Object a = choices.get(i);
                try {
                    labels[i] = String.valueOf(a.getClass().getField("shownName").get(a))
                              + "  [" + a.getClass().getField("macAddress").get(a) + "]";
                } catch (Exception e) { labels[i] = String.valueOf(a); }
            }
            new AlertDialog.Builder(PluginCenterActivity.this).setTitle("选择标签打印机")
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        PrintService.requestConnect(getApplicationContext(), (com.dothantech.printer.IDzPrinter.PrinterAddress) choices.get(which));
                        toast("正在连接打印机…");
                    }
                }).setNegativeButton("取消", null).show();
        }}, 7800);
    }
    private void refreshPrintState() {
        if (!moduleInstalled()) return;
        String ps = PrintService.getPrinterStatus();
        boolean connected = PrintService.isPrinterConnected();
        printerStatus.setText(ps == null ? "正在连接打印机…" : ps);
        printerStatus.setTextColor(connected ? 0xFF07875F : (ps != null && ps.contains("失败") ? 0xFFC92A2A : MUTED));
        String st = PrintService.getResultStatus();
        resultStatus.setText(st == null || st.length() == 0 ? "等待新任务" : st);
        int level = PrintService.getResultLevel();
        resultStatus.setTextColor(level == 2 ? 0xFF07875F : (level == 1 ? 0xFFC2610A : (level < 0 ? 0xFFC92A2A : MUTED)));
        String ft = PrintService.getFieldsText();
        fieldsView.setText(ft == null ? "" : ft);
        List<String> logs = PrintService.getLogs();
        if (logs != null && !logs.isEmpty()) {
            StringBuilder s = new StringBuilder("运行记录\n");
            int from = Math.max(0, logs.size() - 6);
            for (int i = logs.size() - 1; i >= from; i--) {
                s.append("· ").append(logs.get(i)).append("\n");
            }
            logsView.setText(s.toString().trim());
        }
        scanButton.setText(scanning ? "停止扫描" : "开始扫描耳标");
        scanButton.setBackground(round(scanning ? 0xFFD64545 : BLUE, 10));
    }

    // ------------------------------------------------------ RFID hardware
    private synchronized void initUhf() throws Exception {
        if (uhfManager != null && inventoryByTimer != null) return;
        Class<?> mgrClass = Class.forName("com.handheld.uhfr.UHFRManager");
        Object mgr = mgrClass.getMethod("getInstance").invoke(null);
        if (mgr == null) throw new Exception("UHF 模块初始化失败");
        try {
            Method power = mgrClass.getMethod("setPower", int.class, int.class);
            power.invoke(mgr, 15, 15);
        } catch (Exception ignored) { }
        try {
            @SuppressWarnings({"rawtypes", "unchecked"})
            Class regionClass = Class.forName("com.uhf.api.cls.Reader$Region_Conf");
            Object region = Enum.valueOf(regionClass, "RG_PRC");
            mgrClass.getMethod("setRegion", regionClass).invoke(mgr, region);
        } catch (Exception ignored) { }
        inventoryByTimer = mgrClass.getMethod("tagInventoryByTimer", short.class);
        uhfManager = mgr;
    }
    private void startHardwareScan(int keyCode) {
        if (!moduleInstalled()) { toast("请先安装 RFID 耳标打印模块"); return; }
        startScan("硬件扳机 keyCode=" + keyCode);
    }
    private void startScan(String source) {
        if (!moduleInstalled()) { toast("请先安装 RFID 耳标打印模块"); return; }
        if (scanning) return;
        scanning = true;
        final int generation = ++scanGeneration;
        scanStatus.setText("正在扫描耳标（" + source + "）… 请将耳标靠近天线");
        scanStatus.setTextColor(0xFF8A4B08);
        scanButton.setText("停止扫描");
        scanButton.setBackground(round(0xFFD64545, 10));
        new Thread(new Runnable() { public void run() {
            try {
                initUhf();
                Object manager = uhfManager;
                Method inv = inventoryByTimer;
                while (pageAlive && scanning && generation == scanGeneration) {
                    Object raw = inv.invoke(manager, (short) 80);
                    if (!(raw instanceof List)) continue;
                    List<?> tags = (List<?>) raw;
                    Object best = null;
                    int bestRssi = Integer.MIN_VALUE;
                    String bestEpc = "";
                    for (Object tag : tags) {
                        if (tag == null) continue;
                        try {
                            Field epcField = tag.getClass().getField("EpcId");
                            Field rssiField = tag.getClass().getField("RSSI");
                            Object idObj = epcField.get(tag);
                            if (!(idObj instanceof byte[])) continue;
                            byte[] id = (byte[]) idObj;
                            if (id.length == 0) continue;
                            int rssi;
                            try { rssi = rssiField.getInt(tag); } catch (Exception ex) { rssi = 0; }
                            if (best == null || rssi > bestRssi) {
                                StringBuilder hex = new StringBuilder();
                                for (byte x : id) hex.append(String.format(Locale.ROOT, "%02X", x & 255));
                                best = tag; bestRssi = rssi; bestEpc = hex.toString();
                            }
                        } catch (Exception ignoredTag) { }
                    }
                    if (best != null && bestEpc.length() > 0) {
                        final String epc = bestEpc;
                        scanning = false;
                        ui.post(new Runnable() { public void run() {
                            scanStatus.setText("已锁定最近耳标（RSSI 最强）\n" + epc + "\n扫描已停止，正在取数并排队打印…");
                            scanStatus.setTextColor(0xFF07875F);
                            scanButton.setText("开始扫描耳标");
                            scanButton.setBackground(round(BLUE, 10));
                            PrintService.handleEpc(getApplicationContext(), epc, "农帮首扩展插件");
                        }});
                        break;
                    }
                    try { Thread.sleep(25); } catch (InterruptedException ignored) { break; }
                }
            } catch (final Exception e) {
                scanning = false;
                final String msg = e.getCause() == null ? e.toString() : e.getCause().toString();
                ui.post(new Runnable() { public void run() {
                    scanStatus.setText("UHF 扫描不可用：" + msg);
                    scanStatus.setTextColor(0xFFC92A2A);
                    scanButton.setText("开始扫描耳标");
                    scanButton.setBackground(round(BLUE, 10));
                }});
            }
        }}, "nbs-rfid-inventory").start();
    }
    private void stopScan(String why) {
        if (!scanning) return;
        scanGeneration++;
        scanning = false;
        if (scanStatus != null) {
            scanStatus.setText(why);
            scanStatus.setTextColor(MUTED);
            scanButton.setText("开始扫描耳标");
            scanButton.setBackground(round(BLUE, 10));
        }
    }
}
