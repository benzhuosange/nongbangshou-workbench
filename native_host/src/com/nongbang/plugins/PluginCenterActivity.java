package com.nongbang.plugins;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.weida.rfidprint.ApiClient;
import com.weida.rfidprint.LabelData;
import com.weida.rfidprint.LabelTemplateStore;
import com.weida.rfidprint.PrintService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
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

/** Extension home, repository and settings. Daily RFID work has its own Activity. */
public class PluginCenterActivity extends Activity {
    private static final String PREFS = "rfidprint";
    private static final String MODULE_ID = "rfid-ear-tag-print";
    private static final String DEFAULT_REPO = "benzhuosange/nongbangshou-workbench";
    private static final int BLUE = 0xFF1557D6;
    private static final int INK = 0xFF17233D;
    private static final int MUTED = 0xFF64748B;
    private static final int BG = 0xFFF3F6FB;
    private static final int TAB_HOME = 0;
    private static final int TAB_REPO = 1;
    private static final int TAB_SETTINGS = 2;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout content;
    private final Button[] tabButtons = new Button[4];
    private int currentTab = -1;
    private volatile boolean pageAlive = false;

    private LinearLayout moduleList;
    private TextView repoStatus;
    private EditText repoInput;
    private TextView homePrinterStatus;
    private TextView homeModuleStatus;
    private TextView settingsPrinterStatus;
    private TextView logsView;
    private Button printerButton;
    private String lastRepo = "";
    private JSONArray lastModules;
    private boolean repositoryRequested = false;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!pageAlive) return;
            refreshPrintState();
            ui.postDelayed(this, 700L);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!p.contains("api_url")) p.edit().putString("api_url", ApiClient.DEFAULT_URL).apply();
        if (!p.contains("printer_mac")) {
            p.edit().putString("printer_name", "DT5150-C61191978")
                    .putString("printer_mac", "28:D4:1E:9A:B8:54")
                    .putString("printer_type", "DUAL").apply();
        }
        setContentView(buildShell());
        requestRuntimePermissions();
        if (moduleInstalled()) PrintService.ensureStarted(getApplicationContext());
        setTab(TAB_HOME);
        handleIntent(getIntent());
    }

    private void handleIntent(Intent it) {
        if (it == null) return;
        String tab = it.getStringExtra("tab");
        if ("repository".equals(tab) || "repo".equals(tab)) setTab(TAB_REPO);
        String epc = it.getStringExtra("epc");
        if (epc != null && epc.trim().length() > 0) {
            Intent print = new Intent(this, RfidPrintActivity.class);
            print.putExtra("epc", epc.trim());
            startActivity(print);
            it.removeExtra("epc");
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override protected void onResume() {
        super.onResume();
        pageAlive = true;
        ui.removeCallbacks(ticker);
        ui.post(ticker);
        if (currentTab == TAB_HOME) setTab(TAB_HOME);
    }

    @Override protected void onPause() {
        pageAlive = false;
        ui.removeCallbacks(ticker);
        super.onPause();
    }

    private View buildShell() {
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(BG);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(14), dp(14), dp(10));
        Button back = button("‹ 农帮首", 0xFFE4EBF7, BLUE);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { finish(); } });
        top.addView(back, new LinearLayout.LayoutParams(dp(112), dp(46)));
        TextView title = text("扩展插件", 24, INK, true);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(50), 1));
        Button templates = button("模板", 0xFFE4EBF7, BLUE);
        templates.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openTemplates(); } });
        top.addView(templates, new LinearLayout.LayoutParams(dp(88), dp(46)));
        shell.addView(top);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), 0, dp(14), dp(20));
        scroll.addView(content);
        shell.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(8), dp(7), dp(8), dp(7));
        tabs.setBackgroundColor(Color.WHITE);
        String[] names = {"首页", "标签模板", "模块仓库", "设置"};
        for (int i = 0; i < 4; i++) {
            final int index = i;
            Button b = button(names[i], 0xFFF1F5FB, MUTED);
            b.setTextSize(13);
            b.setPadding(0, 0, 0, 0);
            b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                if (index == 1) openTemplates();
                else if (index == 2) setTab(TAB_REPO);
                else if (index == 3) setTab(TAB_SETTINGS);
                else setTab(TAB_HOME);
            }});
            tabButtons[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
            if (i > 0) lp.leftMargin = dp(5);
            tabs.addView(b, lp);
        }
        shell.addView(tabs);
        return shell;
    }

    private void setTab(int tab) {
        currentTab = tab;
        content.removeAllViews();
        homePrinterStatus = null;
        homeModuleStatus = null;
        settingsPrinterStatus = null;
        logsView = null;
        printerButton = null;
        for (int i = 0; i < tabButtons.length; i++) {
            boolean selected = (tab == TAB_HOME && i == 0) || (tab == TAB_REPO && i == 2) || (tab == TAB_SETTINGS && i == 3);
            tabButtons[i].setBackground(round(selected ? BLUE : 0xFFF1F5FB, 10));
            tabButtons[i].setTextColor(selected ? Color.WHITE : MUTED);
        }
        if (tab == TAB_REPO) buildRepositoryTab();
        else if (tab == TAB_SETTINGS) buildSettingsTab();
        else buildHomeTab();
    }

    private void buildHomeTab() {
        content.addView(text("已安装能力", 18, INK, true), matchWrap(4));
        content.addView(text("从农帮首工作台进入，也可以使用底部标签管理模板、安装模块和配置设备。", 13, MUTED, false), matchWrap(4));

        LinearLayout status = card(14);
        homePrinterStatus = text("打印机状态读取中…", 14, MUTED, true);
        status.addView(homePrinterStatus);
        homeModuleStatus = text("", 13, MUTED, false);
        status.addView(homeModuleStatus, matchWrap(6));
        content.addView(status, matchWrap(10));

        boolean installed = moduleInstalled();
        LinearLayout rfid = card(16);
        rfid.addView(text("RFID 耳标取号打印", 20, INK, true));
        String version = installedVersion(MODULE_ID);
        rfid.addView(text((installed ? "已安装" : "未安装") + (version.length() > 0 ? " · v" + version : ""), 13,
                installed ? 0xFF07875F : 0xFFB42318, true), matchWrap(5));
        rfid.addView(text("读取耳标 EPC → 接口取数 → 编辑本次内容 → 标签预览 → DT5150 蓝牙打印", 14, INK, false), matchWrap(7));
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button open = button(installed ? "进入使用" : "去安装模块", BLUE, Color.WHITE);
        open.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (moduleInstalled()) startActivity(new Intent(PluginCenterActivity.this, RfidPrintActivity.class));
            else setTab(TAB_REPO);
        }});
        actions.addView(open, new LinearLayout.LayoutParams(0, dp(50), 1.35f));
        Button template = button("标签模板", 0xFFE4EBF7, BLUE);
        template.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openTemplates(); } });
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, dp(50), 1);
        tp.leftMargin = dp(8);
        actions.addView(template, tp);
        rfid.addView(actions, matchWrap(11));
        content.addView(rfid, matchWrap(10));

        LinearLayout tips = card(14);
        tips.addView(text("使用提示", 16, INK, true));
        tips.addView(text("• 按住扳机读取、松开停止，一次按住只取一枚。\n• 默认取数后不自动打印，可先修改客户名、二维码等内容。\n• 用户模板独立保存，更新或卸载功能模块不会删除。\n• 仓库离线时，已安装模块和模板仍可使用。", 13, MUTED, false), matchWrap(6));
        content.addView(tips, matchWrap(10));
        refreshPrintState();
    }

    private void buildRepositoryTab() {
        content.addView(text("模块仓库", 19, INK, true), matchWrap(4));
        content.addView(text("仓库只负责功能模块的安装和更新，不影响农帮首官方原版。", 13, MUTED, false), matchWrap(4));
        LinearLayout repoCard = card(14);
        repoInput = input("owner/repo");
        repoInput.setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString("repo", DEFAULT_REPO));
        repoCard.addView(repoInput);
        Button search = button("搜索 / 刷新仓库", BLUE, Color.WHITE);
        search.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { searchRepository(); } });
        repoCard.addView(search, matchWrap(8));
        repoStatus = text("等待搜索", 13, MUTED, false);
        repoCard.addView(repoStatus, matchWrap(7));
        content.addView(repoCard, matchWrap(10));
        content.addView(text("可用模块", 17, INK, true), matchWrap(14));
        moduleList = new LinearLayout(this);
        moduleList.setOrientation(LinearLayout.VERTICAL);
        content.addView(moduleList, matchWrap(5));
        if (lastModules != null) {
            repoStatus.setText("显示上次读取的模块清单，可点击刷新");
            renderModules(lastRepo, lastModules);
        } else if (!repositoryRequested) {
            repositoryRequested = true;
            searchRepository();
        }
    }

    private void buildSettingsTab() {
        content.addView(text("设备与接口", 19, INK, true), matchWrap(4));
        LinearLayout apiCard = card(14);
        apiCard.addView(text("取数接口", 17, INK, true));
        apiCard.addView(text("POST EPC 到此地址。测试只取数，不会打印。", 13, MUTED, false), matchWrap(4));
        final EditText apiInput = input("http://HOST:18080/api/tag");
        apiInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        apiInput.setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString("api_url", ApiClient.DEFAULT_URL));
        apiCard.addView(apiInput, matchWrap(7));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button save = button("保存接口", BLUE, Color.WHITE);
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            String url = apiInput.getText().toString().trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) { toast("接口需以 http:// 或 https:// 开头"); return; }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("api_url", url).apply();
            PrintService.notifyConfigChanged(getApplicationContext());
            toast("接口地址已保存");
        }});
        row.addView(save, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button test = button("测试取数", 0xFFE4EBF7, BLUE);
        test.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            String url = apiInput.getText().toString().trim();
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("api_url", url).apply();
            test.setEnabled(false);
            test.setText("测试中…");
            new Thread(new Runnable() { public void run() {
                try {
                    final LabelData d = ApiClient.fetch(getApplicationContext(), "6180000000012346");
                    ui.post(new Runnable() { public void run() {
                        test.setEnabled(true); test.setText("测试取数");
                        toast("取数成功：" + d.title + "，" + d.fields.size() + " 个字段");
                    }});
                } catch (final Exception e) {
                    ui.post(new Runnable() { public void run() {
                        test.setEnabled(true); test.setText("测试取数");
                        toast("取数失败：" + e.getMessage());
                    }});
                }
            }}).start();
        }});
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, dp(48), 1);
        rp.leftMargin = dp(8);
        row.addView(test, rp);
        apiCard.addView(row, matchWrap(8));
        content.addView(apiCard, matchWrap(10));

        LinearLayout printerCard = card(14);
        printerCard.addView(text("DT5150 蓝牙打印机", 17, INK, true));
        settingsPrinterStatus = text("状态读取中…", 14, MUTED, true);
        printerCard.addView(settingsPrinterStatus, matchWrap(6));
        printerButton = button("搜索并选择打印机", 0xFFE4EBF7, BLUE);
        printerButton.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { discoverPrinters(); } });
        printerCard.addView(printerButton, matchWrap(8));
        content.addView(printerCard, matchWrap(10));

        LinearLayout dataCard = card(14);
        dataCard.addView(text("模板与数据", 17, INK, true));
        dataCard.addView(text("当前默认模板：" + LabelTemplateStore.selected(getApplicationContext()).name
                + "\n今日已自动打印：" + PrintService.getTodayPrintedCount() + " 枚不同耳标"
                + "\n用户模板存放在应用独立目录，模块更新不会覆盖。", 13, MUTED, false), matchWrap(6));
        Button templates = button("打开标签模板编辑器", BLUE, Color.WHITE);
        templates.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openTemplates(); } });
        dataCard.addView(templates, matchWrap(8));
        content.addView(dataCard, matchWrap(10));

        LinearLayout logCard = card(14);
        logCard.addView(text("最近运行记录", 16, INK, true));
        logsView = text("", 12, MUTED, false);
        logCard.addView(logsView, matchWrap(6));
        content.addView(logCard, matchWrap(10));
        refreshPrintState();
    }

    private void openTemplates() {
        startActivity(new Intent(this, com.weida.rfidprint.LabelTemplateActivity.class));
    }

    // ---------------------------------------------------------- repository
    private String normalizeRepo(String raw) {
        String s = raw == null ? "" : raw.trim();
        s = s.replace("https://github.com/", "").replace("http://github.com/", "");
        if (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+") ? s : "";
    }

    private List<String> rawCandidates(String repo, String path) {
        String clean = path.startsWith("/") ? path.substring(1) : path;
        List<String> urls = new ArrayList<String>();
        urls.add("https://raw.githubusercontent.com/" + repo + "/main/" + clean);
        urls.add("https://cdn.jsdelivr.net/gh/" + repo + "@main/" + clean);
        urls.add("https://gh-proxy.com/https://raw.githubusercontent.com/" + repo + "/main/" + clean);
        return urls;
    }

    private byte[] download(String address, int maxBytes, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("Accept", "application/json, application/octet-stream, */*");
        c.setRequestProperty("User-Agent", "Nongbangshou-Dual-PluginCenter/1.1");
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
        if (repoInput == null || repoStatus == null) return;
        final String repo = normalizeRepo(repoInput.getText().toString());
        if (repo.length() == 0) { repoStatus.setText("仓库格式应为 owner/repo"); return; }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("repo", repo).apply();
        repoStatus.setText("正在搜索 " + repo + " …");
        if (moduleList != null) moduleList.removeAllViews();
        new Thread(new Runnable() { public void run() {
            try {
                byte[] bytes = downloadRepoFile(repo, "modules/index.json", 512 * 1024);
                final JSONObject index = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                final JSONArray modules = index.optJSONArray("modules");
                if (modules == null) throw new Exception("仓库清单缺少 modules");
                ui.post(new Runnable() { public void run() {
                    if (currentTab != TAB_REPO) return;
                    repoStatus.setText("仓库已连接 · " + modules.length() + " 个模块");
                    lastRepo = repo;
                    lastModules = modules;
                    renderModules(repo, modules);
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    if (repoStatus != null) repoStatus.setText("搜索失败：" + message(e) + "；已安装功能不受影响");
                }});
            }
        }}).start();
    }

    private String message(Exception e) {
        String s = e.getMessage();
        return s == null || s.length() == 0 ? e.getClass().getSimpleName() : s;
    }

    private void renderModules(final String repo, JSONArray modules) {
        if (moduleList == null) return;
        moduleList.removeAllViews();
        for (int i = 0; i < modules.length(); i++) {
            final JSONObject m = modules.optJSONObject(i);
            if (m == null) continue;
            final String id = m.optString("id");
            LinearLayout c = card(14);
            c.addView(text(m.optString("name", id), 18, INK, true));
            c.addView(text("远程版本 " + m.optString("version", "-") + " · " + m.optString("author", repo), 12, MUTED, false), matchWrap(3));
            c.addView(text(m.optString("description", ""), 14, INK, false), matchWrap(7));
            final boolean installed = moduleInstalled(id);
            String installedV = installedVersion(id);
            c.addView(text(installed ? "● 本机已安装 " + installedV : "○ 未安装", 13, installed ? 0xFF087F5B : MUTED, true), matchWrap(7));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            Button install = button(installed ? "更新 / 重新安装" : "安装模块", BLUE, Color.WHITE);
            install.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { installModule(repo, m, install); } });
            row.addView(install, new LinearLayout.LayoutParams(0, dp(48), 1));
            if (installed) {
                Button uninstall = button("卸载", 0xFFFFE8E8, 0xFFB42318);
                uninstall.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                    deleteTree(moduleDir(id));
                    toast("模块已卸载，用户标签模板已保留");
                    if (lastModules != null) renderModules(lastRepo, lastModules);
                }});
                LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(0, dp(48), 1);
                up.leftMargin = dp(8);
                row.addView(uninstall, up);
            }
            c.addView(row, matchWrap(8));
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
                byte[] bytes = downloadRepoFile(repo, archive, 4 * 1024 * 1024);
                String actual = sha256(bytes);
                if (expected.length() > 0 && !expected.equals(actual)) throw new Exception("SHA-256 校验失败，拒绝安装");
                writeFile(temp, bytes);
                File target = moduleDir(id);
                File staging = new File(getFilesDir(), "plugins/.staging-" + id);
                deleteTree(staging);
                if (!staging.mkdirs()) throw new Exception("无法创建模块目录");
                ZipInputStream zin = new ZipInputStream(new FileInputStream(temp));
                byte[] buf = new byte[8192];
                int total = 0;
                ZipEntry entry;
                while ((entry = zin.getNextEntry()) != null) {
                    String name = entry.getName().replace('\\', '/');
                    if (entry.isDirectory()) continue;
                    if (name.startsWith("/") || name.contains("..") || name.length() > 100) throw new Exception("模块包路径非法");
                    File outFile = new File(staging, name);
                    if (!outFile.getCanonicalPath().startsWith(staging.getCanonicalPath() + File.separator)) throw new Exception("模块包路径非法");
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
                JSONObject installed = new JSONObject(new String(readAll(new File(staging, "manifest.json")), StandardCharsets.UTF_8));
                if (!id.equals(installed.optString("id"))) throw new Exception("模块包与清单不匹配");
                deleteTree(target);
                if (!staging.renameTo(target)) throw new Exception("无法启用模块");
                getSharedPreferences("nbs_plugin_host", MODE_PRIVATE).edit()
                        .putString("module_" + id + "_version", m.optString("version"))
                        .putString("module_" + id + "_sha256", actual)
                        .putString("module_" + id + "_repo", repo).apply();
                ui.post(new Runnable() { public void run() {
                    trigger.setEnabled(true);
                    trigger.setText("更新 / 重新安装");
                    if (currentTab == TAB_REPO && lastModules != null) renderModules(repo, lastModules);
                    PrintService.ensureStarted(getApplicationContext());
                    toast("模块安装成功，已启用耳标打印");
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    trigger.setEnabled(true);
                    trigger.setText("重新安装");
                    toast("安装失败：" + message(e));
                }});
            } finally { if (temp.exists()) temp.delete(); }
        }}).start();
    }

    private File moduleDir(String id) { return new File(new File(getFilesDir(), "plugins"), id); }
    private boolean moduleInstalled() { return moduleInstalled(MODULE_ID); }
    private boolean moduleInstalled(String id) { return new File(moduleDir(id), "manifest.json").isFile(); }
    private String installedVersion(String id) {
        return getSharedPreferences("nbs_plugin_host", MODE_PRIVATE).getString("module_" + id + "_version", "");
    }

    // ---------------------------------------------------------- printer/status
    private void discoverPrinters() {
        if (!moduleInstalled()) { toast("请先安装 RFID 模块"); return; }
        if (printerButton == null) return;
        printerButton.setEnabled(false);
        printerButton.setText("正在搜索附近打印机…");
        PrintService.requestScan(getApplicationContext());
        ui.postDelayed(new Runnable() { public void run() {
            if (printerButton != null) { printerButton.setEnabled(true); printerButton.setText("搜索并选择打印机"); }
            final List<?> found = PrintService.getDiscovered();
            if (found == null || found.isEmpty()) { toast("没有发现打印机，请确认打印机已开机"); return; }
            final List<Object> choices = new ArrayList<Object>(found);
            final String[] labels = new String[choices.size()];
            for (int i = 0; i < choices.size(); i++) {
                Object a = choices.get(i);
                try {
                    labels[i] = String.valueOf(a.getClass().getField("shownName").get(a))
                            + " [" + a.getClass().getField("macAddress").get(a) + "]";
                } catch (Exception e) { labels[i] = String.valueOf(a); }
            }
            new AlertDialog.Builder(PluginCenterActivity.this).setTitle("选择标签打印机")
                    .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                        public void onClick(android.content.DialogInterface d, int which) {
                            PrintService.requestConnect(getApplicationContext(), (com.dothantech.printer.IDzPrinter.PrinterAddress) choices.get(which));
                            toast("正在连接打印机…");
                        }
                    }).setNegativeButton("取消", null).show();
        }}, 7800L);
    }

    private void refreshPrintState() {
        String ps = PrintService.getPrinterStatus();
        int color = PrintService.isPrinterConnected() ? 0xFF07875F : MUTED;
        if (homePrinterStatus != null) { homePrinterStatus.setText(ps); homePrinterStatus.setTextColor(color); }
        if (settingsPrinterStatus != null) { settingsPrinterStatus.setText(ps); settingsPrinterStatus.setTextColor(color); }
        if (homeModuleStatus != null) {
            homeModuleStatus.setText("RFID 模块：" + (moduleInstalled() ? "已安装" : "未安装")
                    + " · 模板：" + LabelTemplateStore.selected(getApplicationContext()).name
                    + " · 接口：" + getSharedPreferences(PREFS, MODE_PRIVATE).getString("api_url", ApiClient.DEFAULT_URL));
        }
        if (logsView != null) {
            List<String> logs = PrintService.getLogs();
            StringBuilder s = new StringBuilder();
            int from = Math.max(0, logs.size() - 8);
            for (int i = from; i < logs.size(); i++) s.append("· ").append(logs.get(i)).append("\n");
            logsView.setText(s.toString().trim());
        }
    }

    private void requestRuntimePermissions() {
        if (Build.VERSION.SDK_INT < 23) return;
        ArrayList<String> wanted = new ArrayList<String>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.ACCESS_FINE_LOCATION);
            wanted.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) wanted.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) wanted.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (!wanted.isEmpty()) requestPermissions(wanted.toArray(new String[0]), 1001);
    }

    // ---------------------------------------------------------- file/UI helpers
    private void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
    private void writeFile(File f, byte[] data) throws Exception { FileOutputStream out = new FileOutputStream(f); out.write(data); out.close(); }
    private byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f); ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[4096]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n); in.close(); return out.toByteArray();
    }
    private String sha256(byte[] b) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(b); StringBuilder s = new StringBuilder();
        for (byte x : h) s.append(String.format(Locale.ROOT, "%02x", x & 255)); return s.toString();
    }
    private int dp(int n) { return (int) Math.ceil(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable round(int color, int radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g; }
    private TextView text(String s, int size, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(s); v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD); v.setLineSpacing(dp(2), 1f); return v;
    }
    private Button button(String label, int bg, int fg) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); b.setTextColor(fg); b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setBackground(round(bg, 10)); b.setPadding(dp(10), dp(5), dp(10), dp(5)); b.setMinHeight(dp(44)); return b;
    }
    private EditText input(String hint) {
        EditText e = new EditText(this); e.setHint(hint); e.setTextSize(14); e.setTextColor(INK); e.setSingleLine(true);
        e.setBackground(round(0xFFF1F5FB, 8)); e.setPadding(dp(11), dp(6), dp(11), dp(6)); return e;
    }
    private LinearLayout card(int pad) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        GradientDrawable g = round(Color.WHITE, 14); g.setStroke(dp(1), 0xFFE0E7F1); c.setBackground(g); c.setElevation(dp(1)); return c;
    }
    private LinearLayout.LayoutParams matchWrap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); p.topMargin = dp(top); return p;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
