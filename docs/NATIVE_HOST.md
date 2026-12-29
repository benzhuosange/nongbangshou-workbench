# 农帮首内置扩展宿主

## 交付形态

`an.amorcloud.slaughter` 原版 v0.3.1 的改造包，安装后在原应用界面出现蓝色浮动按钮「扩展插件」。点击进入原生插件页，在这里搜索仓库、安装模块、连接打印机和扫描耳标。RFID 打印能力不再要求另装两个独立辅助 App。

## 模块仓库

- 索引：`modules/index.json`
- 模块：`rfid-ear-tag-print` v1.0.0
- 归档：`modules/rfid-ear-tag-print/rfid-ear-tag-print-v1.0.0.zip`
- 归档 SHA-256：`0d1488c7c1c2f918b9e9a466937e94cd9df20773c638cbb2e3297ae876656d9f`

宿主依次尝试 GitHub Raw、jsDelivr、gh-proxy 拉取索引及模块。下载后必须校验清单声明的 SHA-256，并验证 ZIP 内的 `manifest.json` id；安装目录为应用私有 `files/plugins/<id>`。模块是**声明式能力包**：清单和配置声明所需能力、默认参数及入口，RFID 驱动、HTTP 与德佟打印实现由宿主内嵌提供；当前不会在手机上执行任意模块原生代码。

## 组件

1. `app-view.js` 末尾追加一个小型挂载器，显示「扩展插件」；优先通过 DCloud `plus.android.runtimeMainActivity().startActivity(...)` 直接打开原生页面，保留 `nbsplugin://open` 作为备用。
2. `com.nongbang.plugins.PluginCenterActivity`：原生 Material-light 页面，搜索/下载/校验/安装/卸载模块；首次运行申请定位与 Android 12+ 附近设备权限。仅在模块已安装时启动打印服务和启用扫描。
3. 内嵌 `com.weida.rfidprint.PrintService`：经德佟 LPAPI 操作 DT5150；业务接口取数、红脏/白脏标题、时间/客户/耳标/二维码/电话排版、每日 06:00 去重与补打沿用已验证实现。
4. UHF：通过反射调用原农帮首 APK 自带的 `com.handheld.uhfr.UHFRManager` 和原机 JNI；屏幕按钮或硬件扳机 keyCode 133/134/137 触发，取本轮 RSSI 最强的第一枚 EPC 后停止，交给打印服务。

原始 `classes.dex/classes2.dex/classes3.dex`、原生库及 uni-app 业务包不改，只新增 `classes4.dex`。脚本 `patch_original.py` 可向 apktool `-s` 解码目录重放补丁。

## 构建与签名

源码归档见 `artifacts/nongbangshou-native-host-source-v0.3.1.zip`。需要 JDK 17、Android build-tools 34、platform android-33、apktool 2.9.3、官方德佟 LPAPI Android JAR。Java 8 源/目标，D8 `--min-api 26`；APK 经 `zipalign -p 4`，使用项目独立 release 密钥签名 v2/v3。私钥、模拟器配置及厂商专有 SDK 不在仓库。

成品：`Nongbangshou-Extensions-v0.3.1.apk`。签名指纹 SHA-256 `20d92ff815e03def5a61473bbcf92a21e7b969765b77ca70395e5f698175e70c`。

## 安装注意

- 原版为其他签名；Android 不允许覆盖安装，需先备份/卸载旧版，卸载会清除原应用的登录与本机数据。
- 模块首次安装默认 API 为 `http://192.168.1.7:18080/api/tag`；可在页面修改为真实业务接口。电脑演示服务可用 `python mock_api/server.py 18080` 启动，设备需经同一局域网或 `adb reverse` 访问。
- 不要同时运行旧「RFID打印助手」或原改装 UHF-G；避免两个进程争用打印机或串口。
- **验证状态**：修改后的 APK 已完成静态校验、ZIP 完整性、签名、DEX 类存在性和注入 JS 语法检查；当前离线测试时 ADB 未发现设备，因此尚未在手机上完成本宿主的启动、权限、GitHub 下载、UHF 与打印实机回归。此包应视为待现场验收的构建，不应宣称已完成真机端到端验证。
