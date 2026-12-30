package com.nongbang.plugins;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.weida.rfidprint.ApiClient;
import com.weida.rfidprint.LabelData;
import com.weida.rfidprint.LabelPreviewView;
import com.weida.rfidprint.LabelTemplate;
import com.weida.rfidprint.LabelTemplateStore;
import com.weida.rfidprint.PrintService;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** RFID capture -> API lookup -> editable label -> explicit print. */
public class RfidPrintActivity extends Activity {
    private static final String MODULE_ID = "rfid-ear-tag-print";
    private static final int BLUE = 0xFF1557D6;
    private static final int INK = 0xFF17233D;
    private static final int MUTED = 0xFF64748B;
    private static final int BG = 0xFFF3F6FB;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<EditText[]> fieldEditors = new ArrayList<EditText[]>();
    private LabelData originalRaw;
    private LabelData working;
    private List<LabelTemplate> templates = new ArrayList<LabelTemplate>();

    private EditText epcInput;
    private EditText titleInput;
    private EditText qrInput;
    private LinearLayout contentSection;
    private LinearLayout fieldsContainer;
    private LabelPreviewView preview;
    private Spinner templateSpinner;
    private Spinner copiesSpinner;
    private CheckBox autoPrint;
    private TextView printerStatus;
    private TextView resultStatus;
    private TextView scanStatus;
    private Button scanButton;
    private Button fetchButton;
    private boolean suppressWatchers = false;
    private boolean suppressTemplate = false;
    private volatile boolean fetching = false;

    private volatile boolean pageAlive = false;
    private volatile boolean scanning = false;
    private volatile int scanGeneration = 0;
    private volatile boolean triggerHeld = false;
    private volatile Object uhfManager;
    private volatile Method inventoryByTimer;

    private final BroadcastReceiver triggerReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            int code = intent.getIntExtra("keyCode", 0);
            if (code == 0) code = intent.getIntExtra("keycode", 0);
            boolean down = intent.getBooleanExtra("keydown", false);
            if (code == 133 || code == 134 || code == 137) handleTrigger(down);
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!pageAlive) return;
            refreshState();
            ui.postDelayed(this, 700L);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences p = getSharedPreferences(ApiClient.PREFS, MODE_PRIVATE);
        if (!p.contains("api_url")) p.edit().putString("api_url", ApiClient.DEFAULT_URL).apply();
        if (!p.contains("printer_mac")) {
            p.edit().putString("printer_name", "DT5150-C61191978")
                    .putString("printer_mac", "28:D4:1E:9A:B8:54")
                    .putString("printer_type", "DUAL").apply();
        }
        setContentView(buildUi());
        reloadTemplates();
        requestRuntimePermissions();
        IntentFilter filter = new IntentFilter();
        filter.addAction("android.rfid.FUN_KEY");
        filter.addAction("android.intent.action.FUN_KEY");
        try { registerReceiver(triggerReceiver, filter); } catch (Exception ignored) { }
        PrintService.ensureStarted(getApplicationContext());
        handleIntent(getIntent());
    }

    private void handleIntent(Intent it) {
        if (it == null) return;
        final String epc = it.getStringExtra("epc");
        if (epc != null && epc.trim().length() > 0) {
            it.removeExtra("epc");
            epcInput.setText(epc.trim().toUpperCase(Locale.ROOT));
            ui.postDelayed(new Runnable() { @Override public void run() {
                if (pageAlive) fetchEpc(epc);
            }}, 500L);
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
    }

    @Override protected void onPause() {
        pageAlive = false;
        ui.removeCallbacks(ticker);
        triggerHeld = false;
        stopScan("页面已切到后台，扫描停止");
        super.onPause();
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(triggerReceiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int k = event.getKeyCode();
        if (k == 133 || k == 134 || k == 137) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) handleTrigger(true);
            } else if (event.getAction() == KeyEvent.ACTION_UP) handleTrigger(false);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private synchronized void handleTrigger(boolean down) {
        if (down) {
            if (triggerHeld) return;
            triggerHeld = true;
            startScan("硬件扳机");
        } else {
            triggerHeld = false;
            stopScan("已松开扳机，停止扫描");
        }
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(16), dp(14), dp(30));
        scroll.addView(root);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button back = button("‹ 返回", 0xFFE4EBF7, BLUE);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { finish(); } });
        top.addView(back, new LinearLayout.LayoutParams(dp(88), dp(46)));
        TextView title = text("RFID 耳标打印", 23, INK, true);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, dp(52), 1));
        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(dp(88), 1));
        root.addView(top);

        LinearLayout stateCard = card(14);
        printerStatus = text("打印机状态读取中…", 14, MUTED, true);
        stateCard.addView(printerStatus);
        TextView api = text("取数接口：" + getSharedPreferences(ApiClient.PREFS, MODE_PRIVATE)
                .getString("api_url", ApiClient.DEFAULT_URL), 12, MUTED, false);
        stateCard.addView(api, matchWrap(6));
        resultStatus = text("先读取耳标并取数，确认内容后再打印", 14, BLUE, true);
        stateCard.addView(resultStatus, matchWrap(6));
        root.addView(stateCard, matchWrap(10));

        LinearLayout scanCard = card(14);
        scanCard.addView(text("① 读取耳标", 18, INK, true));
        scanCard.addView(text("按住扳机扫描，松开停止；一次按住只锁定 RSSI 最强的一枚。也可以用下方耳标号模拟取数。", 13, MUTED, false), matchWrap(4));
        scanButton = button("开始扫描耳标", BLUE, Color.WHITE);
        scanButton.setMinHeight(dp(54));
        scanButton.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (scanning) stopScan("已取消扫描"); else startScan("屏幕按钮");
        }});
        scanCard.addView(scanButton, matchWrap(10));
        scanStatus = text("等待读取", 13, MUTED, true);
        scanCard.addView(scanStatus, matchWrap(7));
        epcInput = input("例如 6180000000012346");
        epcInput.setText("6180000000012346");
        epcInput.setSingleLine(true);
        scanCard.addView(epcInput, matchWrap(8));
        fetchButton = button("用此耳标号取数（不自动打印）", 0xFFE6F4FF, BLUE);
        fetchButton.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            fetchEpc(epcInput.getText().toString());
        }});
        scanCard.addView(fetchButton, matchWrap(8));
        autoPrint = new CheckBox(this);
        autoPrint.setText("取数成功后自动打印（关闭时可先编辑标签）");
        autoPrint.setTextColor(INK);
        autoPrint.setTextSize(13);
        autoPrint.setChecked(getSharedPreferences(ApiClient.PREFS, MODE_PRIVATE).getBoolean("auto_print_after_fetch", false));
        autoPrint.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                getSharedPreferences(ApiClient.PREFS, MODE_PRIVATE).edit().putBoolean("auto_print_after_fetch", checked).apply();
            }
        });
        scanCard.addView(autoPrint, matchWrap(6));
        root.addView(scanCard, matchWrap(10));

        contentSection = new LinearLayout(this);
        contentSection.setOrientation(LinearLayout.VERTICAL);
        contentSection.setVisibility(View.GONE);
        LinearLayout editCard = card(14);
        editCard.addView(text("② 编辑本次打印内容", 18, INK, true));
        editCard.addView(text("这里修改只影响本次打印，不会回写业务服务器。字段变化会同步刷新下方版式预览。", 13, MUTED, false), matchWrap(4));
        editCard.addView(text("使用模板", 13, MUTED, true), matchWrap(8));
        templateSpinner = new Spinner(this);
        templateSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (suppressTemplate || originalRaw == null || position < 0 || position >= templates.size()) return;
                LabelTemplate t = templates.get(position);
                LabelTemplateStore.setSelectedId(getApplicationContext(), t.id);
                showData(LabelTemplate.applyTemplate(t, originalRaw));
                PrintService.notifyConfigChanged(getApplicationContext());
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        editCard.addView(templateSpinner, matchWrap(5));
        Button editTemplates = button("管理 / 编辑标签模板", 0xFFE4EBF7, BLUE);
        editTemplates.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            startActivityForResult(new Intent(RfidPrintActivity.this, com.weida.rfidprint.LabelTemplateActivity.class), 42);
        }});
        editCard.addView(editTemplates, matchWrap(7));
        editCard.addView(text("标签标题", 13, MUTED, true), matchWrap(8));
        titleInput = input("标签标题");
        watch(titleInput);
        editCard.addView(titleInput, matchWrap(4));
        editCard.addView(text("打印字段（最多 4 行）", 13, MUTED, true), matchWrap(8));
        fieldsContainer = new LinearLayout(this);
        fieldsContainer.setOrientation(LinearLayout.VERTICAL);
        editCard.addView(fieldsContainer);
        editCard.addView(text("溯源二维码内容", 13, MUTED, true), matchWrap(8));
        qrInput = input("二维码内容");
        watch(qrInput);
        editCard.addView(qrInput, matchWrap(4));
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button restore = button("恢复接口内容", 0xFFFFF0DC, 0xFF9A4A00);
        restore.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (originalRaw != null) showData(LabelTemplate.apply(RfidPrintActivity.this, originalRaw));
        }});
        actions.addView(restore, new LinearLayout.LayoutParams(0, dp(48), 1));
        contentSection.addView(editCard, matchWrap(10));
        contentSection.addView(actions, matchWrap(8));

        LinearLayout previewCard = card(14);
        previewCard.addView(text("③ 标签版式预览", 18, INK, true));
        preview = new LabelPreviewView(this);
        previewCard.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(370)));
        contentSection.addView(previewCard, matchWrap(10));

        LinearLayout printCard = card(14);
        printCard.addView(text("④ 确认打印", 18, INK, true));
        printCard.addView(text("打印份数", 13, MUTED, true), matchWrap(6));
        copiesSpinner = new Spinner(this);
        ArrayAdapter<String> copies = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"1 份", "2 份", "3 份", "4 份", "5 份"});
        copiesSpinner.setAdapter(copies);
        printCard.addView(copiesSpinner);
        Button print = button("确认打印当前标签", BLUE, Color.WHITE);
        print.setMinHeight(dp(56));
        print.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            collectEdits();
            if (working == null) { toast("请先读取耳标并取数"); return; }
            PrintService.requestPrintLabel(getApplicationContext(), working, copiesSpinner.getSelectedItemPosition() + 1);
        }});
        printCard.addView(print, matchWrap(9));
        Button reprint = button("补打服务中保留的上一条", 0xFFFFF0DC, 0xFF9A4A00);
        reprint.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            PrintService.requestReprint(getApplicationContext());
        }});
        printCard.addView(reprint, matchWrap(8));
        contentSection.addView(printCard, matchWrap(10));
        root.addView(contentSection);
        return scroll;
    }

    private void reloadTemplates() {
        templates = LabelTemplateStore.list(getApplicationContext());
        List<String> names = new ArrayList<String>();
        String selected = LabelTemplateStore.getSelectedId(getApplicationContext());
        int selectedIndex = 0;
        for (int i = 0; i < templates.size(); i++) {
            names.add(templates.get(i).name);
            if (templates.get(i).id.equals(selected)) selectedIndex = i;
        }
        suppressTemplate = true;
        templateSpinner.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, names));
        templateSpinner.setSelection(selectedIndex);
        suppressTemplate = false;
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 42) {
            reloadTemplates();
            if (originalRaw != null) showData(LabelTemplate.apply(this, originalRaw));
        }
    }

    private void fetchEpc(String rawEpc) {
        if (fetching) { toast("上一项取数尚未结束"); return; }
        final String epc = rawEpc == null ? "" : rawEpc.trim().replace(" ", "").toUpperCase(Locale.ROOT);
        if (epc.length() < 4 || !epc.matches("[0-9A-F]+")) { toast("请输入有效的十六进制耳标号"); return; }
        fetching = true;
        fetchButton.setEnabled(false);
        fetchButton.setText("正在取数…");
        scanStatus.setText("正在请求接口：" + epc);
        scanStatus.setTextColor(BLUE);
        new Thread(new Runnable() { public void run() {
            try {
                final LabelData data = ApiClient.fetch(getApplicationContext(), epc);
                PrintService.publishFetchedLabel(getApplicationContext(), data);
                ui.post(new Runnable() { public void run() {
                    fetching = false;
                    fetchButton.setEnabled(true);
                    fetchButton.setText("用此耳标号取数（不自动打印）");
                    originalRaw = data.copy();
                    epcInput.setText(epc);
                    showData(LabelTemplate.apply(RfidPrintActivity.this, originalRaw));
                    scanStatus.setText("取数成功，已生成可编辑标签");
                    scanStatus.setTextColor(0xFF07875F);
                    if (autoPrint.isChecked()) {
                        PrintService.requestPrintLabel(getApplicationContext(), working,
                                copiesSpinner.getSelectedItemPosition() + 1);
                    }
                }});
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    fetching = false;
                    fetchButton.setEnabled(true);
                    fetchButton.setText("用此耳标号取数（不自动打印）");
                    scanStatus.setText("取数失败：" + e.getMessage());
                    scanStatus.setTextColor(0xFFC92A2A);
                    resultStatus.setText("取数失败，未生成打印任务");
                    resultStatus.setTextColor(0xFFC92A2A);
                }});
            }
        }}, "nbs-label-fetch").start();
    }

    private void showData(LabelData data) {
        if (data == null) return;
        working = data.copy();
        contentSection.setVisibility(View.VISIBLE);
        suppressWatchers = true;
        titleInput.setText(working.title);
        qrInput.setText(working.qr);
        fieldsContainer.removeAllViews();
        fieldEditors.clear();
        int count = Math.min(LabelTemplate.MAX_ROWS, working.fields.size());
        for (int i = 0; i < count; i++) {
            String[] f = working.fields.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            EditText label = input("字段名");
            label.setText(f[0]);
            EditText value = input("字段内容");
            value.setText(f[1]);
            LinearLayout.LayoutParams lpLabel = new LinearLayout.LayoutParams(0, dp(52), 0.92f);
            lpLabel.rightMargin = dp(6);
            row.addView(label, lpLabel);
            row.addView(value, new LinearLayout.LayoutParams(0, dp(52), 1.55f));
            fieldsContainer.addView(row, matchWrap(5));
            fieldEditors.add(new EditText[]{label, value});
            watch(label);
            watch(value);
        }
        suppressWatchers = false;
        preview.setLabelData(working);
    }

    private void collectEdits() {
        if (working == null || suppressWatchers) return;
        working.title = titleInput.getText().toString().trim();
        working.qr = qrInput.getText().toString().trim();
        working.fields.clear();
        for (EditText[] editors : fieldEditors) {
            String label = editors[0].getText().toString().trim();
            String value = editors[1].getText().toString().trim();
            if (value.length() > 0) working.fields.add(new String[]{label, value});
        }
        preview.setLabelData(working);
    }

    private void watch(EditText e) {
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            public void afterTextChanged(Editable s) { if (!suppressWatchers) collectEdits(); }
        });
    }

    private void refreshState() {
        printerStatus.setText(PrintService.getPrinterStatus());
        printerStatus.setTextColor(PrintService.isPrinterConnected() ? 0xFF07875F : MUTED);
        String status = PrintService.getResultStatus();
        if (status != null && status.length() > 0) resultStatus.setText(status);
        int level = PrintService.getResultLevel();
        resultStatus.setTextColor(level == 2 ? 0xFF07875F : (level >= 3 ? 0xFFC92A2A : BLUE));
        scanButton.setText(scanning ? "停止扫描" : "开始扫描耳标");
        scanButton.setBackground(round(scanning ? 0xFFD64545 : BLUE, 10));
    }

    // ---------------------------------------------------------- RFID hardware
    private synchronized void initUhf() throws Exception {
        if (uhfManager != null && inventoryByTimer != null) return;
        Class<?> mgrClass = Class.forName("com.handheld.uhfr.UHFRManager");
        Object mgr = mgrClass.getMethod("getInstance").invoke(null);
        if (mgr == null) throw new Exception("UHF 模块初始化失败");
        try { mgrClass.getMethod("setPower", int.class, int.class).invoke(mgr, 15, 15); } catch (Exception ignored) { }
        try {
            @SuppressWarnings({"rawtypes", "unchecked"})
            Class regionClass = Class.forName("com.uhf.api.cls.Reader$Region_Conf");
            Object region = Enum.valueOf(regionClass, "RG_PRC");
            mgrClass.getMethod("setRegion", regionClass).invoke(mgr, region);
        } catch (Exception ignored) { }
        inventoryByTimer = mgrClass.getMethod("tagInventoryByTimer", short.class);
        uhfManager = mgr;
    }

    private void startScan(String source) {
        if (!moduleInstalled()) { toast("请先在扩展插件仓库安装 RFID 模块"); return; }
        if (scanning) return;
        scanning = true;
        final int generation = ++scanGeneration;
        scanStatus.setText("正在扫描（" + source + "）…");
        scanStatus.setTextColor(0xFF8A4B08);
        refreshState();
        new Thread(new Runnable() { public void run() {
            try {
                initUhf();
                while (pageAlive && scanning && generation == scanGeneration) {
                    Object raw = inventoryByTimer.invoke(uhfManager, (short) 80);
                    if (!(raw instanceof List)) continue;
                    String bestEpc = "";
                    int bestRssi = Integer.MIN_VALUE;
                    for (Object tag : (List<?>) raw) {
                        if (tag == null) continue;
                        try {
                            Field ef = tag.getClass().getField("EpcId");
                            Object id = ef.get(tag);
                            if (!(id instanceof byte[]) || ((byte[]) id).length == 0) continue;
                            int rssi = 0;
                            try { rssi = tag.getClass().getField("RSSI").getInt(tag); } catch (Exception ignored) { }
                            if (bestEpc.length() == 0 || rssi > bestRssi) {
                                StringBuilder hex = new StringBuilder();
                                for (byte b : (byte[]) id) hex.append(String.format(Locale.ROOT, "%02X", b & 255));
                                bestEpc = hex.toString();
                                bestRssi = rssi;
                            }
                        } catch (Exception ignored) { }
                    }
                    if (bestEpc.length() > 0) {
                        final String epc = bestEpc;
                        final int rssi = bestRssi;
                        scanning = false;
                        ui.post(new Runnable() { public void run() {
                            scanStatus.setText("已锁定 " + epc + "（RSSI " + rssi + "），开始取数");
                            epcInput.setText(epc);
                            fetchEpc(epc);
                        }});
                        break;
                    }
                    try { Thread.sleep(25); } catch (InterruptedException ie) { break; }
                }
            } catch (final Exception e) {
                scanning = false;
                ui.post(new Runnable() { public void run() {
                    scanStatus.setText("UHF 不可用：" + (e.getCause() == null ? e.toString() : e.getCause().toString()));
                    scanStatus.setTextColor(0xFFC92A2A);
                }});
            }
        }}, "nbs-rfid-inventory").start();
    }

    private void stopScan(String why) {
        if (!scanning) return;
        scanGeneration++;
        scanning = false;
        scanStatus.setText(why);
        scanStatus.setTextColor(MUTED);
        refreshState();
    }

    private boolean moduleInstalled() {
        return new File(new File(getFilesDir(), "plugins"), MODULE_ID + "/manifest.json").isFile();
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
        if (!wanted.isEmpty()) requestPermissions(wanted.toArray(new String[0]), 1002);
    }

    // ---------------------------------------------------------- UI utilities
    private int dp(int n) { return (int) Math.ceil(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable round(int color, int radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g; }
    private TextView text(String s, int size, int color, boolean bold) {
        TextView v = new TextView(this); v.setText(s); v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD); v.setLineSpacing(dp(2), 1f); return v;
    }
    private Button button(String label, int bg, int fg) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); b.setTextColor(fg); b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setBackground(round(bg, 10)); b.setPadding(dp(12), dp(6), dp(12), dp(6)); b.setMinHeight(dp(46)); return b;
    }
    private EditText input(String hint) {
        EditText e = new EditText(this); e.setHint(hint); e.setTextSize(14); e.setTextColor(INK); e.setSingleLine(true);
        e.setBackground(round(0xFFF1F5FB, 8)); e.setPadding(dp(10), dp(5), dp(10), dp(5));
        e.setInputType(InputType.TYPE_CLASS_TEXT); return e;
    }
    private LinearLayout card(int pad) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        GradientDrawable g = round(Color.WHITE, 14); g.setStroke(dp(1), 0xFFE0E7F1); c.setBackground(g); c.setElevation(dp(1)); return c;
    }
    private LinearLayout.LayoutParams matchWrap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); p.topMargin = dp(top); return p;
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
