# 农帮首 v0.3.2 内置扩展宿主（源码与构建）

这里是农帮首「单 APK 内置扩展」的完整 Java 源码和可复现构建脚本。
它**不是**重写农帮首，而是在**官方最新原版 v0.3.2** 上做最小外科手术：

## 母包与版本来源

- 官方下载页：`https://myb.amorcloud.cn/APK/xiazaiGeneral.jsp?APPName=nbs-slaughterRelease`
- 下载页后端接口：`POST https://myb.amorcloud.cn/sssystem/api/appFileApi.jsp`（JSON `{"APPName":"nbs-slaughterRelease"}`）
- 2026-12-29 查询结果：`version_name = v0.3.2`、`version_code = 32`、`release_date = 2026-12-29`、更新说明「1、代客下单、修刮优化开发」
- 安装包：`https://myb.amorcloud.cn/images/attachment/000000000000000000/18_0_1967751086/__UNI__E7709CF_1229140334.apk`
- 原版大小：`31,963,254` 字节；SHA-256：`FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA`

## 外科式改造到底改了什么

`build_host.py` 直接以原版 zip 为底包：

1. 只重编译 `AndroidManifest.xml`（`apktool d -s` → 改 XML → `apktool b` 取出编译后的二进制 `AndroidManifest.xml`）：
   - `application android:name` 由 `io.dcloud.application.DCloudApplication` 改为子类 `com.nongbang.plugins.NbsApplication`（`onCreate` 先调 `super.onCreate()`，再走 DCloud 原逻辑）；
   - 声明 `com.nongbang.plugins.PluginCenterActivity`（支持 `nbsplugin://` scheme）与 `com.weida.rfidprint.PrintService`。
2. 编译 8 个 Java 文件 + `LPAPI.jar`（德佟打印 SDK）生成单个 `classes4.dex`（`ZIP_STORED` 写入）。
3. 重新用 `zipalign` 对齐并用你自己的 keystore 签名（V1+V2+V3）。

**保持不变（逐字节校验，脚本内 assert）**：`classes.dex`、`classes2.dex`、`classes3.dex`、`resources.arsc`、`app-service.js`、`app-view.js`、`io/dcloud/all.js`、加密文件 `assets/39285EFA.dex`、全部 `lib/` 原生库及其余所有资源。
> 教训：不要用 apktool 全量反编译再回编打包这个 App。`assets/39285EFA.dex` 是加密 payload（非标准 dex 头）会报 `NotADexFile`；而普通 `apktool b` 会漏掉根目录与 `io/dcloud/*.js` 共 700+ 个运行时文件，导致 `FeatureMgr` 读 `all.js` 为空后 `Process.killProcess` 自杀。

## 目录说明

- `src/com/nongbang/plugins/NbsApplication.java`：原生悬浮「扩展插件」入口注入（挂在 Activity `DecorView` 上，不依赖 uni-app WebView 是否渲染成功；顶部右上角 `top=112dp, right=8dp`，排除自身插件页/打印服务页）。
- `src/com/nongbang/plugins/PluginCenterActivity.java`：原生插件中心（仓库搜索 → 下载/校验/安装模块 → 状态即时刷新 → UHF 读卡、防连发锁、模拟耳标测试、调 `PrintService`）。
- `src/com/weida/rfidprint/`：`PrintService`（UHF 串口反射 `UHFRManager` / 兼容手柄广播、蓝牙 LPAPI 连接打印、模板排版、每日去重台账）与 `ApiClient`、`LabelRenderer`、`LabelTemplate`、`LabelData`、`PrintLedger`。
- `tools/LPAPI.jar`：德佟 LPAPI 打印 SDK（仅用于编译链接进 `classes4.dex`）。
- `build_host.py`：参数全部通过环境变量传入，仓库内**不包含任何签名私钥或密码**。

## 本地重编译步骤

前置：JDK 17、Android build-tools（含 `d8`、`zipalign`、`apksigner`）、`android.jar`（API 28+）、`apktool` 2.9.3+。

1. 准备官方原版 APK（两种任选其一）：
   - 直接放到仓库外的 `original_apk/nongbangshou-v0.3.2-official-original.apk` 或用 `NB_ORIG_APK` 指定路径；或
   - 不准备原包，让脚本自动调用 `workbench/server.py` 的 `ensure_artifact` 从仓库 `artifacts/` 的两个分片下载校验并离线拼接（缓存在工作台数据目录）。
2. 设置环境变量（PowerShell 示例）：

```powershell
$env:NB_JDK_HOME = "C:\path\to\jdk-17"
$env:NB_BUILD_TOOLS = "C:\path\to\android-sdk\build-tools\34.0.0"
$env:NB_ANDROID_JAR = "C:\path\to\android-sdk\platforms\android-28\android.jar"
$env:NB_APKTOOL = "C:\path\to\apktool_2.9.3.jar"
$env:NB_KEYSTORE = "C:\secure\my-release.keystore"
$env:NB_KS_PASS = "<你的keystore密码>"
$env:NB_KEY_PASS = "<你的key密码>"
$env:NB_KEY_ALIAS = "nbs-release"
python .\native_host\build_host.py
```

输出：`native_host/dist/Nongbangshou-v0.3.2-official-Extensions.apk`（以及 `build-info.json` 和 `SHA256SUMS.txt`）。

> 本仓库公开成品使用 `nbs-release` 证书签名，证书 SHA-256 为 `20D92FF815E03DEF5A61473BBCF92A21E7B969765B77CA70395E5F698175E70C`。
> - 已装本仓库成品 → **同签名可直接覆盖升级（保留农帮首数据和已下载模块）**。
> - 装的是厂商官方原版 → 签名不同，不能直接 `install -r` 覆盖；需先备份 `/sdcard/Android/data/an.amorcloud.slaughter` 再卸载厂商版安装（`/data/data` 登录态会重置）。
> - 你自己用新 keystore 重编译 → 证书哈希会变，同样不能与仓库预编译版直接互相覆盖。

## 安装后使用流程

1. 允许定位与「附近蓝牙设备」权限。
2. 主界面右上角点蓝色「扩展插件」按钮。
3. 仓库保持 `benzhuosange/nongbangshou-workbench`，点「搜索仓库」，安装「RFID 耳标取号打印 v1.0.1」。
4. 检查接口地址（默认演示 `http://192.168.1.7:18080/api/tag`，电脑 IP 不同需改成本机局域网 IP 或正式接口）与打印机 `DT5150-C61191978` (`28:D4:1E:9A:B8:54`, DUAL)。
5. **真耳标**：按住扳机开始盘点，锁到信号最强一枚后自动停止并取数打印，**不松手不会连续打印**；松开扳机复位。
6. **无耳标测试**：在「模拟 / 指定耳标测试」卡片点「用此耳标号取数并打印」，默认耳标号 `6180000000012346`（已写入本仓库模拟接口测试集）。
