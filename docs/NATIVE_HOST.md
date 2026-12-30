# 农帮首内置扩展宿主改造说明（NATIVE_HOST）

## 1. 基线选择

官方发布页 `https://myb.amorcloud.cn/APK/xiazaiGeneral.jsp?APPName=nbs-slaughterRelease` 的后端接口 `POST https://myb.amorcloud.cn/sssystem/api/appFileApi.jsp`（请求体 JSON `{"APPName":"nbs-slaughterRelease"}`）在 2026-12-29 返回：

```json
{
  "code": 200,
  "data": {
    "version_name": "v0.3.2",
    "version_code": "32",
    "release_date": "2026-12-29",
    "app_url_relative": "/images/attachment/000000000000000000/18_0_1967751086/__UNI__E7709CF_1229140334.apk",
    "update_context": "1、代客下单、修刮优化开发"
  }
}
```

- 官方 APK 大小 `31,963,254` B，SHA-256 `FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA`。
- 该文件与手持机于 2026-12-29 15:03 自动/手动升级到的 `an.amorcloud.slaughter` v0.3.2 原包**逐字节相同**。早期仓库里的 v0.3.1 已被取代。

## 2. 为什么不能直接 `apktool d && apktool b`

实测踩坑（均已定位根因）：

1. **`NotADexFile` 报错**：`assets/39285EFA.dex` 是原包自带的加密文件（文件头 `CF 77 4C C7...`，v0.3.1/v0.3.2 都有），不是 Dalvik dex。默认 `apktool d` 会尝试反编译它并抛 `DexBackedDexFile$NotADexFile`。用 `apktool d -s`（保留原 dex 二进制不反编译）即可绕开。
2. **启动 0.8 秒自杀（SIG:9）**：默认 `apktool b` 只打包 `smali*/` 与 `res/` 等白名单目录，**漏掉 `io/dcloud/all.js`、`io/dcloud/uni-app-service.js`、`io/dcloud/weexUniJs.js` 以及根目录下约 789 个非 `res` 文件**。启动时 DCloud `FeatureMgr`（`io.dcloud.p.i1.c`）通过 `DCloudAdapterUtil.getRuntimeJsPath()` 读运行时 JS 得到 `null`，`StringFactory.newStringFromBytes` 抛 NPE，`processEvent case 2` 直接调用 `Process.killProcess` 自杀。
3. **结论**：采用**外科式 ZIP 构建**——不解包也不回编原包任何 dex、arsc、assets 或 so，只替换编译好的二进制 `AndroidManifest.xml`，并新增 `classes4.dex`。构建脚本内嵌逐条目 SHA/bytes 相等性断言。

## 3. 原生入口为什么不用 `app-view.js` 注入

早期版本向 `assets/apps/__UNI__E7709CF/www/app-view.js` 追加 DOM 浮动按钮脚本，但在 v0.3.2 实测中主界面 WebView 未渲染出该 DOM 按钮（uni-app 视图生命周期/页面加载时机问题）。

现版改为**原生 Android 层注入**：
- `NbsApplication extends io.dcloud.application.DCloudApplication`：`onCreate()` 先调用 `super.onCreate()` 保留全部 DCloud 初始化，然后注册 `ActivityLifecycleCallbacks`。
- 在 Activity `onActivityStarted` / `onActivityResumed` 时延迟 0ms / 1.2s / 3.5s 幂等挂载一个原生 `Button`（文字「扩展插件」，蓝色圆角背景，尺寸约 92×36dp，`Gravity.TOP | Gravity.END`，`topMargin=112dp, rightMargin=8dp`，`tag="nbs_native_entry_button_v2"`）到该 Activity 的 `DecorView`。
- 跳过包前缀 `com.nongbang.plugins.`、`com.weida.rfidprint.` 以及启动闪屏 `io.dcloud.PandoraEntry`，避免把按钮加到插件页自己身上。
- 点击按钮用 `Intent.FLAG_ACTIVITY_REORDER_TO_FRONT` 拉起 `PluginCenterActivity`。
- 因为按钮挂在原生窗口层，即使 WebView 正在白屏、未登录或加载慢，也一定能看到并点到。

## 4. 插件中心（`PluginCenterActivity`）职责

- **双清单关系**：插件中心读的是远端 `modules/index.json`（不是 PC 工作台的 `catalog.json`）。索引里每个模块包含 `id`、`name`、`version`、`type`、`description`、`author`、`manifest`、`archive`、`sha256`。
- **多源下载**：`downloadRepoFile` 依次尝试 `raw.githubusercontent.com`、`cdn.jsdelivr.net`、`gh-proxy.com` 三个地址（各 6500ms 超时），任一成功即返回。
- **安装校验**：校验 zip 字节数与 SHA-256；解压时规范化路径防 ZipSlip；要求包内存在 `manifest.json` 且其 `id` 与索引一致；解压到临时目录后重命名到 `getFilesDir()/plugins/<id>/`。安装/卸载完成后用缓存的 `lastRepo`、`lastModules` 立刻重绘列表，安装按钮马上变成「重新安装」。
- **读卡与防连发**：通过反射 `UHFRManager.getInstance()`（自动打开串口连接）、`setPower(int,int)`、`tagInventoryByTimer(short)` 读取标签（兼容返回元素 `EpcId:[B` 和 `RSSI:I` 字段），每次锁定 RSSI 最强一枚后立即停盘并交给 `PrintService` 处理。
  - `triggerHeld` 布尔锁 + `KeyEvent.getRepeatCount() == 0` 过滤确保按住扳机只触发一轮，不松手绝不重扫/重打；松手 `stopScan()` 并释放锁。
- **测试卡片**：「模拟 / 指定耳标测试」卡片支持手动输入任意 EPC（默认 `6180000000012346`）直接走「调接口取数 → 排版 → 打印」链路，方便无耳标环境验证。也支持 `adb shell am start ... --es epc <EPC>` 传入 `epc` extra 触发。

## 5. 打印与接口服务（`com.weida.rfidprint`）

`PrintService` 与插件中心共享同一个 `SharedPreferences` 文件 `rfidprint`：

| 键 | 默认值 | 说明 |
|---|---|---|
| `api_url` | `http://192.168.1.7:18080/api/tag` | 取数接口地址，局域网 HTTP（`usesCleartextTraffic="true"`） |
| `printer_mac` | `28:D4:1E:9A:B8:54` | 德佟 DT5150 蓝牙 MAC |
| `printer_name` | `DT5150-C61191978` | 设备显示名称 |
| `printer_type` | `DUAL` | LPAPI 机型类型 |

- 排版：标签 `40mm × 60mm`，`title` 为标题（红脏/白脏标签），二维码取 `溯源二维码` 字段，正文取接口返回字段（标签类型、打印时间、客户名、耳标号、电话号码）。
- 去重：`PrintLedger` 按日期记录已打 EPC（`resetHour` 默认 6 点分界），防止同一张耳标在流水线/盘点中重复打标。

## 6. 签名与覆盖安装矩阵

| 手机当前版本 | 签名证书 SHA-256 | 覆盖安装 `Nongbangshou-v0.3.2-official-Extensions.apk` 行为 |
|---|---|---|
| 厂商官方 v0.3.2（下载页原版） | 厂商原证书 | **签名不同**：`install -r` 报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。需备份后先卸载再安装（私有数据清空；`/sdcard/Android/data` 外置数据建议手动备份）。 |
| 本仓库预编译 v0.3.2 内置扩展版 | `20D92FF815E03DEF5A61473BBCF92A21E7B969765B77CA70395E5F698175E70C` | **同签名**：直接 `install -r` 原地升级，**保留登录态、已下载模块和接口配置**。 |
| 自行用新 keystore 编译的版本 | 你的证书 | 与其他证书互不相同，同上规则。 |

## 7. 构建与完整 APK 发布

详见 [`native_host/README.md`](../native_host/README.md)。完整 APK 通过 Git 上传到 `artifacts/`，在 `catalog.json` / `plugin.json` 中登记 `file`、`size`、`sha256`，不再填写 `parts`。工作台 `ensure_artifact` 优先复用本地完整文件，无本地文件时直接下载完整 APK 并保留镜像回退。
