package com.weida.rfidprint;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import com.dothantech.lpapi.LPAPI;
import com.dothantech.printer.IDzPrinter;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/**
 * Foreground worker:
 *   EPC in -> serial queue -> third-party API -> native LPAPI label -> exactly one page.
 * All LPAPI calls and blocking waits run on one private worker thread.
 */
public class PrintService extends Service {
    public static final String UI_UPDATE = "com.weida.rfidprint.UI_UPDATE";
    public static final String PREFS = "rfidprint";

    private static final String CHANNEL_ID = "rfid_print";
    private static final int NOTIFICATION_ID = 1001;
    private static final long WATCHDOG_MS = 40000L;
    private static final int MAX_LOGS = 80;
    private static final int MAX_LABEL_FIELDS = 4;
    private static final long DUPLICATE_WINDOW_MS = 2000L;

    // ------------------------------------------------------------ static state shared with UI
    private static PrintService instance;
    private static final Object HIST_LOCK = new Object();
    private static final LinkedList<String> logs = new LinkedList<String>();
    private static String recentEpc = "";
    private static String resultStatus = "等待读卡";
    private static int resultLevel = 0;
    private static String fieldsText = "尚未取数";
    /** Raw third-party label, kept so template edits can be previewed and applied on reprint. */
    private static LabelData lastRawLabel;
    private static volatile String printerStatus = "未连接（请点「搜索打印机」）";
    private static volatile boolean printerConnected = false;

    private static final Object DISC_LOCK = new Object();
    private static final List<IDzPrinter.PrinterAddress> discovered = new ArrayList<IDzPrinter.PrinterAddress>();

    private static volatile boolean pendingScan = false;
    private static LabelData pendingPrintLabel;
    private static int pendingPrintCopies = 1;

    public static void ensureStarted(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        try {
            Intent i = new Intent(app, PrintService.class);
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i);
            else app.startService(i);
        } catch (Throwable ignore) { }
    }

    public static void handleEpc(Context context, String epc, String source) {
        ensureStarted(context);
        PrintService s = instance;
        if (s == null || epc == null || epc.trim().length() == 0) return;
        s.enqueueEpc(epc.trim(), source);
    }

    public static void requestScan(Context context) {
        ensureStarted(context);
        PrintService s = instance;
        if (s != null && s.worker != null) {
            s.worker.post(new Runnable() {
                @Override public void run() { s.startDiscoveryInternal(); }
            });
        } else {
            pendingScan = true;
        }
    }

    public static void requestConnect(Context context, final IDzPrinter.PrinterAddress addr) {
        ensureStarted(context);
        PrintService s = instance;
        if (s != null && s.worker != null && addr != null) {
            s.worker.post(new Runnable() {
                @Override public void run() { s.connectInternal(addr); }
            });
        }
    }

    public static void requestReprint(Context context) {
        ensureStarted(context);
        PrintService s = instance;
        if (s != null && s.worker != null) {
            s.worker.post(new Runnable() {
                @Override public void run() { s.reprintInternal(); }
            });
        }
    }

    /** Publish API data without printing, so the operator can edit it first. */
    public static void publishFetchedLabel(Context context, LabelData raw) {
        if (context == null || raw == null) return;
        Context app = context.getApplicationContext();
        ensureStarted(app);
        LabelData saved = raw.copy();
        synchronized (HIST_LOCK) {
            recentEpc = saved.epc;
            lastRawLabel = saved.copy();
            fieldsText = formatFields(LabelTemplate.apply(app, saved));
            resultStatus = "取数成功，可编辑内容后确认打印";
            resultLevel = 1;
        }
        PrintLedger.saveLastRaw(app, saved);
        PrintService s = instance;
        if (s != null) s.notifyUi();
    }

    /** Print the edited in-memory label on the service worker, 1..20 copies. */
    public static void requestPrintLabel(Context context, LabelData label, int copies) {
        if (context == null || label == null) return;
        Context app = context.getApplicationContext();
        ensureStarted(app);
        synchronized (HIST_LOCK) {
            pendingPrintLabel = label.copy();
            pendingPrintCopies = Math.max(1, Math.min(20, copies));
            resultStatus = "标签已提交，等待打印服务…";
            resultLevel = 1;
        }
        PrintService s = instance;
        if (s != null && s.worker != null) {
            s.worker.post(new Runnable() { @Override public void run() { s.drainPendingPrint(); } });
        }
    }

    public static void notifyConfigChanged(Context context) {
        PrintService s = instance;
        if (s != null && s.worker != null) {
            final PrintService target = s;
            s.worker.post(new Runnable() {
                @Override public void run() { target.applyTemplateChange(); }
            });
        } else if (s != null) {
            s.notifyUi();
        }
    }

    /** Called when the hardware trigger is pressed. The actual EPC arrives separately from UHF-G. */
    public static void onTriggerPressed(Context context, int keyCode) {
        ensureStarted(context);
        PrintService s = instance;
        if (s == null) return;
        synchronized (HIST_LOCK) {
            addLogLocked("检测到扳机 keyCode=" + keyCode + "，等待 UHF-G 回传 EPC…");
        }
        s.notifyUi();
    }

    public static LabelData getRawLabelForEditing() {
        synchronized (HIST_LOCK) { return lastRawLabel == null ? null : lastRawLabel.copy(); }
    }

    /** Distinct EPCs auto-printed since the most recent local 06:00 rollover. */
    public static int getTodayPrintedCount() {
        PrintService s = instance;
        return s == null ? 0 : PrintLedger.count(s);
    }

    public static List<IDzPrinter.PrinterAddress> getDiscovered() {
        synchronized (DISC_LOCK) {
            return new ArrayList<IDzPrinter.PrinterAddress>(discovered);
        }
    }

    public static boolean isPrinterConnected() { return printerConnected; }
    public static String getPrinterStatus() { return printerStatus; }

    public static String getRecentEpc() {
        synchronized (HIST_LOCK) { return recentEpc; }
    }

    public static String getResultStatus() {
        synchronized (HIST_LOCK) { return resultStatus; }
    }

    public static int getResultLevel() {
        synchronized (HIST_LOCK) { return resultLevel; }
    }

    public static String getFieldsText() {
        synchronized (HIST_LOCK) { return fieldsText; }
    }

    public static List<String> getLogs() {
        synchronized (HIST_LOCK) { return new ArrayList<String>(logs); }
    }

    // ------------------------------------------------------------ instance state
    private final Object queueLock = new Object();
    private final ArrayDeque<String> queue = new ArrayDeque<String>();
    private boolean processing = false;
    private String lastSubmittedEpc = "";
    private long lastSubmitAt = 0L;

    private final Object jobMonitor = new Object();
    private boolean jobFinished = false;
    private boolean jobSucceeded = false;
    private String jobFailDetail = null;

    private HandlerThread workerThread;
    private Handler worker;
    private Handler mainHandler;
    private LPAPI api;
    private boolean lpapiReady = false;
    private IDzPrinter.PrinterAddress target;
    private boolean connecting = false;
    private boolean discoveryRunning = false;
    private Runnable discoveryStopTask;
    private Runnable connectTimeoutTask;
    private Runnable dailyResetTask;
    private int serial = 0;

    // ------------------------------------------------------------ lifecycle
    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        mainHandler = new Handler(Looper.getMainLooper());
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        serial = p.getInt("serial", 0);
        PrintLedger.rolloverIfNeeded(this);
        LabelData savedRaw = PrintLedger.loadLastRaw(this);

        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());

        workerThread = new HandlerThread("rfid-print-worker");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        synchronized (HIST_LOCK) {
            logs.add(lastTimestamp() + " 服务已启动");
            if (savedRaw != null) {
                lastRawLabel = savedRaw;
                fieldsText = formatFields(LabelTemplate.apply(this, savedRaw));
            }
            logs.add(lastTimestamp() + " 今日去重记录：" + PrintLedger.count(this)
                    + " 枚不同标签（相同 EPC 当天只自动打印一次，每天 06:00 刷新）");
        }
        notifyUi();

        worker.post(new Runnable() {
            @Override public void run() {
                initLpapi();
                if (pendingScan) {
                    pendingScan = false;
                    startDiscoveryInternal();
                }
                drainPendingPrint();
            }
        });
        scheduleDailyReset();
    }

    /** Wake at the next local 06:00 to clear the daily ledger; every EPC also checks the boundary lazily. */
    private void scheduleDailyReset() {
        if (worker == null) return;
        if (dailyResetTask != null) worker.removeCallbacks(dailyResetTask);
        long delay = PrintLedger.millisUntilNextReset(System.currentTimeMillis());
        dailyResetTask = new Runnable() {
            @Override public void run() {
                boolean rolled = PrintLedger.rolloverIfNeeded(PrintService.this);
                if (rolled) addLog("已到 06:00，今日打印记录已刷新，同一标签重新允许自动打印");
                notifyUi();
                scheduleDailyReset();
            }
        };
        worker.postDelayed(dailyResetTask, Math.max(1000L, delay));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        instance = null;
        printerConnected = false;
        printerStatus = "未连接（请点「搜索打印机」）";
        synchronized (jobMonitor) {
            jobFinished = true;
            jobSucceeded = false;
            jobFailDetail = "Cancelled";
            jobMonitor.notifyAll();
        }
        try {
            if (api != null) {
                try { api.closePrinter(); } catch (Throwable ignore) { }
                try { api.quit(); } catch (Throwable ignore) { }
            }
        } catch (Throwable ignore) { }
        try {
            if (workerThread != null) workerThread.quitSafely();
        } catch (Throwable ignore) { }
        super.onDestroy();
    }

    // ------------------------------------------------------------ LPAPI setup
    private void initLpapi() {
        try {
            LPAPI.Callback callback = new LPAPI.Callback() {
                @Override
                public void onProgressInfo(IDzPrinter.ProgressInfo info, Object extra) { }

                @Override
                public void onStateChange(final IDzPrinter.PrinterAddress addr, final IDzPrinter.PrinterState state) {
                    Handler h = worker;
                    if (h != null) {
                        h.post(new Runnable() {
                            @Override public void run() { handleStateChange(addr, state); }
                        });
                    }
                }

                @Override
                public void onPrintProgress(IDzPrinter.PrinterAddress addr, IDzPrinter.PrintData data,
                                            IDzPrinter.PrintProgress progress, Object addiInfo) {
                    handlePrintProgressDirect(progress, addiInfo);
                }

                @Override
                public void onPrinterDiscovery(final IDzPrinter.PrinterAddress addr, Object extra) {
                    Handler h = worker;
                    if (h != null) {
                        h.post(new Runnable() {
                            @Override public void run() { handleDiscovery(addr); }
                        });
                    }
                }
            };
            api = LPAPI.Factory.createInstance(callback);
            if (api == null) {
                addLog("打印组件初始化失败（LPAPI 为空）");
                setPrinterStatus("打印组件不可用");
                return;
            }
            lpapiReady = true;
            addLog("打印组件已就绪");

            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            String mac = sp.getString("printer_mac", "");
            if (mac != null && mac.trim().length() > 0) {
                IDzPrinter.PrinterAddress saved = makeAddress(
                        sp.getString("printer_name", ""), mac, sp.getString("printer_type", "SPP"));
                target = saved;
                connectInternal(saved);
            } else {
                setPrinterStatus("未连接（请点「搜索打印机」）");
            }
        } catch (Throwable t) {
            lpapiReady = false;
            addLog("打印组件初始化异常：" + describe(t));
            setPrinterStatus("打印组件不可用");
        }
    }

    private static IDzPrinter.PrinterAddress makeAddress(String name, String mac, String typeName) {
        IDzPrinter.AddressType type = IDzPrinter.AddressType.SPP;
        try { type = IDzPrinter.AddressType.valueOf(typeName); } catch (Throwable ignore) { }
        return new IDzPrinter.PrinterAddress(name == null ? "" : name, mac, type);
    }

    private void handleStateChange(IDzPrinter.PrinterAddress addr, IDzPrinter.PrinterState state) {
        if (addr == null || addr.macAddress == null) return;
        IDzPrinter.PrinterAddress t = target;
        if (t == null || !t.macAddress.equalsIgnoreCase(addr.macAddress)) return;

        if (isConnectedState(state)) {
            boolean was = printerConnected;
            connecting = false;
            clearConnectTimeout();
            printerConnected = true;
            if (addr.shownName != null && addr.shownName.trim().length() > 0) target = addr;
            setPrinterStatus("已连接：" + displayName(addr));
            persistPrinter(target);
            if (!was) addLog("打印机已连接：" + displayName(target));
        } else if (state == IDzPrinter.PrinterState.Disconnected) {
            boolean was = printerConnected;
            printerConnected = false;
            if (connecting) {
                setPrinterStatus("正在连接 " + displayName(addr) + " …");
            } else {
                setPrinterStatus("未连接（请点「搜索打印机」）");
            }
            if (was) addLog("打印机连接已断开");
        } else if (state == IDzPrinter.PrinterState.Connecting) {
            setPrinterStatus("正在连接 " + displayName(addr) + " …");
        } else {
            // Printing / Working: connection is still alive; result line shows print progress.
            notifyUi();
        }
    }

    private static boolean isConnectedState(IDzPrinter.PrinterState state) {
        return state == IDzPrinter.PrinterState.Connected || state == IDzPrinter.PrinterState.Connected2;
    }

    private void persistPrinter(IDzPrinter.PrinterAddress addr) {
        if (addr == null) return;
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString("printer_name", addr.shownName == null ? "" : addr.shownName)
                    .putString("printer_mac", addr.macAddress == null ? "" : addr.macAddress)
                    .putString("printer_type", addr.addressType == null ? "SPP" : addr.addressType.name())
                    .apply();
        } catch (Throwable ignore) { }
    }

    private void handleDiscovery(IDzPrinter.PrinterAddress addr) {
        if (addr == null || addr.macAddress == null) return;
        boolean added = false;
        synchronized (DISC_LOCK) {
            boolean exists = false;
            for (IDzPrinter.PrinterAddress a : discovered) {
                if (a.macAddress != null && a.macAddress.equalsIgnoreCase(addr.macAddress)
                        && a.addressType == addr.addressType) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                discovered.add(addr);
                added = true;
            }
        }
        if (added) {
            addLog("发现设备：" + displayName(addr) + " [" + addr.macAddress + "] " + addr.addressType.name());
        }
    }

    private void handlePrintProgressDirect(IDzPrinter.PrintProgress progress, Object addiInfo) {
        if (progress == IDzPrinter.PrintProgress.Success || progress == IDzPrinter.PrintProgress.Failed) {
            synchronized (jobMonitor) {
                jobSucceeded = (progress == IDzPrinter.PrintProgress.Success);
                jobFailDetail = (progress == IDzPrinter.PrintProgress.Failed && addiInfo != null)
                        ? String.valueOf(addiInfo) : null;
                jobFinished = true;
                jobMonitor.notifyAll();
            }
        }
    }

    // ------------------------------------------------------------ discovery / connect
    private void startDiscoveryInternal() {
        if (api == null || !lpapiReady) {
            addLog("打印组件尚未就绪，无法搜索打印机");
            return;
        }
        try {
            if (discoveryRunning) api.stopDiscovery();
        } catch (Throwable ignore) { }
        discoveryRunning = false;
        if (discoveryStopTask != null) {
            worker.removeCallbacks(discoveryStopTask);
            discoveryStopTask = null;
        }
        synchronized (DISC_LOCK) { discovered.clear(); }
        notifyUi();

        boolean ok = false;
        try {
            ok = api.discovery();
        } catch (Throwable t) {
            addLog("搜索异常：" + describe(t));
        }
        if (ok) {
            discoveryRunning = true;
            addLog("开始搜索蓝牙打印机（约 7 秒）…");
            discoveryStopTask = new Runnable() {
                @Override public void run() { stopDiscoveryInternal(); }
            };
            worker.postDelayed(discoveryStopTask, 7000L);
        } else {
            addLog("搜索启动失败：请确认蓝牙已开启、定位权限已授予且打印机已开机");
        }
        notifyUi();
    }

    private void stopDiscoveryInternal() {
        if (discoveryStopTask != null) {
            worker.removeCallbacks(discoveryStopTask);
            discoveryStopTask = null;
        }
        if (discoveryRunning) {
            discoveryRunning = false;
            try { api.stopDiscovery(); } catch (Throwable ignore) { }
        }
        int count;
        synchronized (DISC_LOCK) { count = discovered.size(); }
        addLog("搜索结束，共发现 " + count + " 台设备");
    }

    private void connectInternal(IDzPrinter.PrinterAddress addr) {
        if (api == null || !lpapiReady || addr == null) {
            addLog("打印组件尚未就绪，无法连接打印机");
            return;
        }
        clearConnectTimeout();
        if (discoveryRunning) {
            discoveryRunning = false;
            try { api.stopDiscovery(); } catch (Throwable ignore) { }
            if (discoveryStopTask != null) {
                worker.removeCallbacks(discoveryStopTask);
                discoveryStopTask = null;
            }
        }
        target = addr;
        connecting = true;
        printerConnected = false;
        setPrinterStatus("正在连接 " + displayName(addr) + " …");
        addLog("正在连接：" + displayName(addr) + " [" + addr.macAddress + "] " + addr.addressType.name());
        try {
            if (api.isPrinterOpened()) api.closePrinter();
        } catch (Throwable ignore) { }

        boolean ok = false;
        String err = null;
        try {
            ok = api.openPrinterByAddress(addr);
        } catch (Throwable t) {
            err = describe(t);
        }
        if (!ok) {
            connecting = false;
            printerConnected = false;
            setPrinterStatus("连接失败，请确认打印机已开机且未被其他设备占用");
            addLog("连接失败：" + (err == null ? "设备未响应或暂不可连接" : err));
            return;
        }
        scheduleConnectTimeout(addr);
        notifyUi();
    }

    private void scheduleConnectTimeout(final IDzPrinter.PrinterAddress pending) {
        clearConnectTimeout();
        connectTimeoutTask = new Runnable() {
            @Override public void run() {
                if (connecting && target == pending && !printerConnected) {
                    connecting = false;
                    setPrinterStatus("连接失败（超时），请重试或重新搜索打印机");
                    addLog("连接超时：打印机未响应");
                    try { if (api != null) api.closePrinter(); } catch (Throwable ignore) { }
                }
            }
        };
        worker.postDelayed(connectTimeoutTask, 18000L);
    }

    private void clearConnectTimeout() {
        if (connectTimeoutTask != null && worker != null) {
            worker.removeCallbacks(connectTimeoutTask);
            connectTimeoutTask = null;
        }
    }

    // ------------------------------------------------------------ queue
    private void enqueueEpc(String epc, String source) {
        boolean ignore = false;
        boolean queued = false;
        boolean duplicateToday = false;
        boolean busy = false;
        synchronized (queueLock) {
            long now = SystemClock.uptimeMillis();
            boolean rolled = PrintLedger.rolloverIfNeeded(this);
            boolean alreadyPrintedToday = PrintLedger.isPrinted(this, epc);
            boolean repeat = epc.equals(lastSubmittedEpc) && (now - lastSubmitAt) < DUPLICATE_WINDOW_MS;
            lastSubmittedEpc = epc;
            lastSubmitAt = now;
            busy = processing;
            synchronized (HIST_LOCK) {
                recentEpc = epc;
                if (rolled) addLogLocked("已到 06:00，今日打印记录已刷新，同一标签重新允许自动打印");
            }

            if (alreadyPrintedToday) {
                LabelData cached = PrintLedger.getLabel(this, epc);
                synchronized (HIST_LOCK) {
                    if (cached != null) {
                        // 补打 targets the tag currently shown, even if it was printed earlier today.
                        lastRawLabel = cached;
                        fieldsText = formatFields(LabelTemplate.apply(this, cached));
                    }
                    addLogLocked("重复标签：今日已打印过，自动跳过（如需重打请点「补打」）");
                }
                ignore = true;
                duplicateToday = true;
            } else if (repeat) {
                synchronized (HIST_LOCK) { addLogLocked("忽略重复读卡（2 秒内同一标签）"); }
                ignore = true;
            } else if (queue.contains(epc)) {
                synchronized (HIST_LOCK) { addLogLocked("该标签已在处理或排队中，忽略重复上报"); }
                ignore = true;
            } else {
                queue.addLast(epc);
                queued = true;
                synchronized (HIST_LOCK) {
                    addLogLocked("读到标签：" + shortEpc(epc));
                    if (processing && queue.size() > 1) addLogLocked("已排队，等待上一张完成（前方 " + (queue.size() - 1) + " 张）");
                }
            }
        }
        if (ignore) {
            if (duplicateToday && !busy) {
                setResult("重复标签，今日已打印，已跳过（可点「补打」）", 4);
            } else {
                notifyUi();
            }
            return;
        }
        if (queued) {
            setResult("已读到标签，准备处理…", 1);
            scheduleProcessing();
        }
    }

    private void scheduleProcessing() {
        boolean start = false;
        synchronized (queueLock) {
            if (!processing && !queue.isEmpty()) {
                processing = true;
                start = true;
            }
        }
        if (start) {
            Handler h = worker;
            if (h != null) {
                h.post(new Runnable() {
                    @Override public void run() { processNext(); }
                });
            } else {
                synchronized (queueLock) { processing = false; }
            }
        }
    }

    private void processNext() {
        String epc;
        synchronized (queueLock) {
            if (queue.isEmpty()) {
                processing = false;
                return;
            }
            epc = queue.peekFirst();
        }
        setResult("正在读取接口…", 1);

        LabelData data;
        try {
            data = ApiClient.fetch(this, epc);
        } catch (ApiClient.ApiException e) {
            failCurrent(epc, "取数失败：" + e.getMessage());
            return;
        } catch (Throwable t) {
            failCurrent(epc, "取数异常：" + describe(t));
            return;
        }

        LabelData printable;
        LabelData raw;
        synchronized (HIST_LOCK) {
            data.serialNo = serial + 1;
            lastRawLabel = data;
            raw = data;
            printable = LabelTemplate.apply(this, data);
            fieldsText = formatFields(printable);
            addLogLocked("取数成功：" + data.title + "（接口 " + data.fields.size()
                    + " 项 / 模板打印 " + printable.fields.size() + " 项）");
        }
        // Persist the raw response before printing: even if the printer fails, 补打 can retry it.
        PrintLedger.saveLastRaw(this, raw);
        notifyUi();

        PrintOutcome out = printLabel(printable);
        if (out.ok) onPrintSuccess(printable, raw);
        else failCurrent(epc, out.error);
    }

    /** Re-render the retained raw API data after the operator edits the template. */
    private void applyTemplateChange() {
        synchronized (HIST_LOCK) {
            LabelData raw = lastRawLabel;
            if (raw != null) {
                LabelData shown = LabelTemplate.apply(this, raw);
                fieldsText = formatFields(shown);
                addLogLocked("标签模板已更新（重打上一条将打印 " + shown.fields.size() + " 项）");
            }
        }
        notifyUi();
    }

    private void onPrintSuccess(LabelData data, LabelData raw) {
        int todayCount = PrintLedger.markPrinted(this, raw);
        synchronized (HIST_LOCK) {
            serial = Math.max(serial, data.serialNo);
            addLogLocked("打印完成 #" + data.serialNo + "：" + data.title
                    + "（今日已打印 " + todayCount + " 枚不同标签）");
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("serial", serial).apply();
        finishCurrentAndContinue(true, "打印完成（序号 #" + data.serialNo + "）", 2);
    }

    private void failCurrent(String epc, String reason) {
        synchronized (HIST_LOCK) {
            addLogLocked(reason + (epc == null || epc.length() == 0 ? "" : "  [" + shortEpc(epc) + "]"));
        }
        finishCurrentAndContinue(true, reason, 3);
    }

    private void finishCurrentAndContinue(boolean removeFirst, String status, int level) {
        synchronized (queueLock) {
            if (removeFirst && !queue.isEmpty()) queue.removeFirst();
            processing = false;
        }
        setResult(status, level);
        scheduleProcessing();
    }

    private void reprintInternal() {
        LabelData raw;
        synchronized (HIST_LOCK) { raw = lastRawLabel; }
        if (raw == null) {
            addLog("补打失败：还没有可补打的标签");
            return;
        }
        synchronized (queueLock) {
            if (processing) {
                synchronized (HIST_LOCK) { addLogLocked("正在处理上一张，请稍候再补打"); }
                notifyUi();
                return;
            }
            processing = true;
        }
        LabelData data = LabelTemplate.apply(this, raw);
        setResult("正在补打 #" + data.serialNo + " …", 1);
        addLog("补打上一条 #" + data.serialNo + "：" + data.title
                + "（手动补打不受今日重复限制）");
        PrintOutcome out = printLabel(data);
        if (out.ok) {
            synchronized (HIST_LOCK) {
                serial = Math.max(serial, data.serialNo);
                addLogLocked("补打完成 #" + data.serialNo);
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("serial", serial).apply();
            finishCurrentAndContinue(false, "补打完成（序号 #" + data.serialNo + "）", 2);
        } else {
            synchronized (HIST_LOCK) { addLogLocked(out.error); }
            finishCurrentAndContinue(false, out.error, 3);
        }
    }

    /** Runs on worker: print data edited in RfidPrintActivity, without another API request. */
    private void drainPendingPrint() {
        LabelData data;
        int copies;
        synchronized (HIST_LOCK) {
            if (pendingPrintLabel == null) return;
            data = pendingPrintLabel;
            copies = pendingPrintCopies;
            pendingPrintLabel = null;
            pendingPrintCopies = 1;
        }
        synchronized (queueLock) {
            if (processing) {
                setResult("上一张仍在处理，请完成后重新点击打印", 3);
                return;
            }
            processing = true;
        }
        data.serialNo = serial + 1;
        final LabelData raw = data.copy();
        synchronized (HIST_LOCK) {
            lastRawLabel = raw.copy();
            recentEpc = raw.epc;
            fieldsText = formatFields(data);
            addLogLocked("确认打印编辑后的标签：" + shortEpc(raw.epc) + "，份数 " + copies);
        }
        PrintLedger.saveLastRaw(this, raw);
        PrintOutcome out = printLabel(data, copies);
        if (out.ok) {
            int todayCount = PrintLedger.markPrinted(this, raw);
            synchronized (HIST_LOCK) {
                serial = Math.max(serial, data.serialNo);
                addLogLocked("打印完成 #" + data.serialNo + "（" + copies + " 份，今日 "
                        + todayCount + " 枚不同标签）");
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("serial", serial).apply();
            finishCurrentAndContinue(false, "打印完成（序号 #" + data.serialNo + "，" + copies + " 份）", 2);
        } else {
            synchronized (HIST_LOCK) { addLogLocked(out.error); }
            finishCurrentAndContinue(false, out.error, 3);
        }
    }

    // ------------------------------------------------------------ printing
    private PrintOutcome printLabel(LabelData data) {
        return printLabel(data, 1);
    }

    private PrintOutcome printLabel(LabelData data, int copies) {
        if (api == null || !lpapiReady || !printerConnected) {
            return new PrintOutcome(false, "打印失败：打印机未连接");
        }
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        double w = data.paperWidthMm > 0 ? data.paperWidthMm : parseNum(p.getString("label_width", "40"), 40);
        double h = data.paperHeightMm > 0 ? data.paperHeightMm : parseNum(p.getString("label_height", "60"), 60);
        if (w < 10 || w > 120 || h < 10 || h > 300) {
            return new PrintOutcome(false, "打印失败：标签尺寸设置无效");
        }

        synchronized (jobMonitor) {
            jobFinished = false;
            jobSucceeded = false;
            jobFailDetail = null;
        }
        setResult("正在打印 #" + data.serialNo + " …", 1);
        addLog("开始打印 #" + data.serialNo + "：" + data.title);

        boolean jobStarted = false;
        try {
            if (!api.isPrinterOpened()) {
                return new PrintOutcome(false, "打印失败：打印机未连接");
            }
            jobStarted = api.startJob(w, h, 0);
            if (!jobStarted) return new PrintOutcome(false, "打印失败：无法创建打印任务（可能上一任务尚未结束）");

            boolean drawn = LabelRenderer.draw(api, data, w, h);
            if (!drawn) return new PrintOutcome(false, "打印失败：标签内容绘制失败");

            boolean committed = api.commitJobWithParam(buildPrintParams(copies));
            if (!committed) return new PrintOutcome(false, "打印失败：提交打印任务失败");
        } catch (Throwable t) {
            if (jobStarted) {
                try { api.abortJob(); } catch (Throwable ignore) { }
            }
            return new PrintOutcome(false, "打印异常：" + describe(t));
        }

        long deadline = SystemClock.uptimeMillis() + WATCHDOG_MS;
        synchronized (jobMonitor) {
            while (!jobFinished) {
                long remain = deadline - SystemClock.uptimeMillis();
                if (remain <= 0) break;
                try {
                    jobMonitor.wait(Math.min(remain, 500L));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (!jobFinished) {
                try { api.abortJob(); } catch (Throwable ignore) { }
                return new PrintOutcome(false, "打印超时：打印机 40 秒内未返回完成状态");
            }
            if (jobSucceeded) return new PrintOutcome(true, null);
            return new PrintOutcome(false, "打印失败：" + friendlyFail(jobFailDetail));
        }
    }

    private static Bundle buildPrintParams(int copies) {
        Bundle b = new Bundle();
        b.putInt(LPAPI.PrintParamName.PRINT_COPIES, Math.max(1, Math.min(20, copies)));
        b.putInt(LPAPI.PrintParamName.PRINT_DENSITY, -1);
        b.putInt(LPAPI.PrintParamName.PRINT_SPEED, -1);
        b.putInt(LPAPI.PrintParamName.GAP_TYPE, -1);
        b.putInt(LPAPI.PrintParamName.GAP_LENGTH_01MM, 3);
        return b;
    }

    private static final class PrintOutcome {
        final boolean ok;
        final String error;
        PrintOutcome(boolean ok, String error) {
            this.ok = ok;
            this.error = error;
        }
    }

    private static String friendlyFail(String detail) {
        if (detail == null || detail.length() == 0 || "null".equals(detail)) return "打印机返回失败";
        if (detail.contains("No_Paper") || detail.contains("NoPaper")) return "打印机缺纸";
        if (detail.contains("No_Label")) return "未检测到标签纸";
        if (detail.contains("CoverOpened") || detail.contains("CoverOpen")) return "纸仓或打印头未闭合";
        if (detail.contains("No_Ribbon") || detail.contains("Unmatched_Ribbon") || detail.contains("Ribbon")) return "碳带异常（缺碳带或不匹配）";
        if (detail.contains("TphTooHot")) return "打印头过热";
        if (detail.contains("VolTooLow")) return "电量过低";
        if (detail.contains("TphNotFound") || detail.contains("TphOpened")) return "打印头异常";
        if (detail.contains("Disconnected")) return "打印机已断开";
        if (detail.contains("Timeout")) return "打印机响应超时";
        if (detail.contains("Cancelled")) return "打印已取消";
        if (detail.contains("IsPrinting")) return "打印机正在忙";
        return detail;
    }

    // ------------------------------------------------------------ history / UI helpers
    private void setResult(String status, int level) {
        synchronized (HIST_LOCK) {
            resultStatus = status;
            resultLevel = level;
        }
        notifyUi();
    }

    private void setPrinterStatus(String s) {
        printerStatus = s;
        notifyUi();
    }

    private void addLog(String msg) {
        synchronized (HIST_LOCK) { addLogLocked(msg); }
        notifyUi();
    }

    private static void addLogLocked(String msg) {
        logs.addLast(lastTimestamp() + " " + msg);
        while (logs.size() > MAX_LOGS) logs.removeFirst();
    }

    private static String lastTimestamp() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    private static String formatFields(LabelData d) {
        StringBuilder sb = new StringBuilder();
        int max = Math.min(8, d.fields.size());
        for (int i = 0; i < max; i++) {
            if (i > 0) sb.append('\n');
            String[] f = d.fields.get(i);
            if (f[0] != null && f[0].length() > 0) sb.append(f[0]).append("：");
            sb.append(f[1]);
        }
        if (d.fields.size() > max) {
            sb.append("\n… 接口共返回 ").append(d.fields.size()).append(" 项，此处仅显示前 ").append(max).append(" 项");
        }
        if (d.fields.size() > MAX_LABEL_FIELDS) {
            sb.append("\n（标签排版打印前 ").append(MAX_LABEL_FIELDS).append(" 项）");
        }
        return sb.length() == 0 ? "（无字段）" : sb.toString();
    }

    private static String shortEpc(String epc) {
        if (epc == null) return "";
        if (epc.length() <= 24) return epc;
        return epc.substring(0, 10) + "…" + epc.substring(epc.length() - 8);
    }

    private static double parseNum(String s, double fallback) {
        try { return Double.parseDouble(s.trim()); } catch (Throwable t) { return fallback; }
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        return (m == null || m.length() == 0) ? t.getClass().getSimpleName() : m;
    }

    private static String displayName(IDzPrinter.PrinterAddress a) {
        if (a == null) return "";
        if (a.shownName != null && a.shownName.trim().length() > 0) return a.shownName;
        return a.macAddress == null ? "" : a.macAddress;
    }

    private void notifyUi() {
        Handler h = mainHandler;
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                try {
                    Intent i = new Intent(UI_UPDATE);
                    i.setPackage(getPackageName());
                    sendBroadcast(i);
                } catch (Throwable ignore) { }
                updateNotification();
            }
        });
    }

    // ------------------------------------------------------------ notification
    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "RFID 打印服务", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("保持读卡、取数与打印服务运行");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        Intent i = new Intent(this, com.nongbang.plugins.PluginCenterActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, flags);

        String text;
        synchronized (HIST_LOCK) { text = resultStatus; }
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL_ID);
        else b = new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("RFID 打印助手")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        if (Build.VERSION.SDK_INT >= 21) b.setCategory(Notification.CATEGORY_SERVICE);
        return b.build();
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification());
        } catch (Throwable ignore) { }
    }
}
