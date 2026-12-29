# 农帮首安装包工作台（Nongbangshou Workbench）

面向农帮首（包名 `an.amorcloud.slaughter`）手持机的 **APK 管理、设备安装、分片分发与可插拔扩展仓库**。

当前主推荐方案：**单 APK 内置扩展宿主**——直接基于**官网最新农帮首 v0.3.2**（2026-12-29 发布，`versionCode 32`）做外科式改造，把「扩展插件中心 + 模块在线安装 + UHF 耳标读取 + 接口取数 + 德佟 DT5150 蓝牙打印」全部装进农帮首一个 App 里，**不再需要改装 UHF-G，也不需要另装独立的 RFID 打印助手**。

- PC 工作台：**Python 3.8+ 纯标准库、零第三方依赖**，双击 `start-workbench.bat` 即可启动网页界面。
- 公开仓库：`https://github.com/benzhuosange/nongbangshou-workbench`（`main` 分支）。

---

## 一、以官方最新 v0.3.2 为准（不再用旧 v0.3.1 打包）

官方渠道已核实：

- 下载页：<https://myb.amorcloud.cn/APK/xiazaiGeneral.jsp?APPName=nbs-slaughterRelease>
- 下载页接口：`POST https://myb.amorcloud.cn/sssystem/api/appFileApi.jsp`（body `{"APPName":"nbs-slaughterRelease"}`）
- 接口返回：`version_name = v0.3.2`，`version_code = 32`，`release_date = 2026-12-29`，更新说明「1、代客下单、修刮优化开发」
- 最新安装包：<https://myb.amorcloud.cn/images/attachment/000000000000000000/18_0_1967751086/__UNI__E7709CF_1229140334.apk>

| 产物 | 大小 | SHA-256 | 说明 |
|---|---:|---|---|
| `nongbangshou-v0.3.2-official-original.apk`（仓库分片分发） | 31,963,254 B | `FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA` | 官网最新原版（厂商签名） |
| `Nongbangshou-v0.3.2-official-Extensions.apk`（仓库分片分发） | 32,454,832 B | `A2C1B4F851D5CB283424BA84475A7A9B03AA9A4681330D65CA74B6D7D8332E82` | **内置扩展宿主改造版**（`nbs-release` 签名） |
| `rfid-ear-tag-print-v1.0.1.zip` | 见 `modules/index.json` | 见 `modules/index.json` | App 内「扩展插件」在线下载的模块包 |

> GitHub 网页上传单文件限制 25MiB，上述 30MB 级 APK 在 `artifacts/` 中以 `.part001` / `.part002` 四个 8MB 分片保存。工作台下载或本地读取时会逐片校验 SHA-256 并自动拼接，使用者拿到的始终是完整 APK。

---

## 二、最快安装方式

### 方式 1：PC 工作台一键部署（推荐用电脑管设备时用）

1. 电脑安装 Python 3.8+，并安装/找到 ADB（工作台会自动探测常见路径，也可在网页「设置」中指定 `adb.exe`）。
2. 双击根目录 `start-workbench.bat`（或运行 `python workbench/server.py --open`），浏览器打开 `http://127.0.0.1:8765`。
3. 手机用 USB 连接电脑并授权 USB 调试，在顶部选择设备序列号。
4. 切到「扩展插件」标签页，选 **「农帮首内置扩展插件（单 APK · 推荐）」**（id `rfid-native`）：
   - 如果手机当前装的是**本仓库同签名扩展版**：直接点「一键部署」，它会原地覆盖（`install -r`）保留数据。
   - 如果手机当前装的是**厂商官方原版**（签名不同）：先备份好账号和业务数据，勾选 **「允许替换旧签名应用」** 再部署；只有 `install -r` 因签名冲突失败时才会执行卸载重装。
5. 手机端装完会自动拉起农帮首，继续看下面「三、手机端使用流程」。

也可以直接切到「安装包」标签页单独安装 `农帮首 v0.3.2 内置扩展版` 或 `农帮首 v0.3.2（官网最新原版基线）`——分片下载拼接与哈希校验完全由工作台处理。

### 方式 2：完全脱离电脑 ADB（Wi-Fi 下载安装）

网络受限或 USB 不便时，可把 `Nongbangshou-v0.3.2-official-Extensions.apk` 手动拼接好发给手机（局域网共享或聊天工具传输），手机点击 APK 调起系统安装器安装。

在拥有 `artifacts/` 目录的电脑上手动拼接（Windows `cmd`，无需 Python）：

```bat
copy /b artifacts\Nongbangshou-v0.3.2-official-Extensions.apk.part001 + artifacts\Nongbangshou-v0.3.2-official-Extensions.apk.part002 Nongbangshou-v0.3.2-official-Extensions.apk
```

拼接后用任意 SHA-256 工具核对等于 `A2C1B4F8...D8332E82` 即可。签名冲突处理方式同上（厂商签名 → 先卸载；同签名 → 直接覆盖）。

---

## 三、手机端使用流程（内置扩展版）

1. 首次启动农帮首，允许定位、存储与「附近蓝牙设备」权限。
2. 主界面右上角会出现原生蓝色悬浮按钮 **「扩展插件」**（由 `NbsApplication` 挂在 Activity `DecorView` 上，**不依赖 uni-app 页面是否渲染或是否登录成功**）。
3. 点「扩展插件」进入原生插件中心：
   - 仓库默认 `benzhuosange/nongbangshou-workbench`，点 **「搜索仓库」** 读取 `modules/index.json`；
   - 点「RFID 耳标取号打印 v1.0.1」卡片上的安装按钮。插件页会自动下载模块 zip、校验 SHA-256、校验 `manifest.json` 的 `id`、防 ZipSlip 解压到 App 私有目录 `files/plugins/rfid-ear-tag-print/`，装完按钮立刻变为「重新安装」、状态显示「● 已安装到本机」，并启动打印服务。
4. 检查两项配置（自动持久化在 App 私有 `rfidprint` preferences，与 `PrintService` 共享）：
   - 接口地址：默认演示地址 `http://192.168.1.7:18080/api/tag`。**电脑局域网 IP 不是 `192.168.1.7` 时改成你的电脑 IP**（手机与电脑同一 Wi-Fi 直连，不需要 USB 隧道），或改成正式业务接口；改完点「保存接口地址」。`AndroidManifest.xml` 已保留 `usesCleartextTraffic="true"` 支持局域网 HTTP。
   - 蓝牙打印机：默认 `DT5150-C61191978`（MAC `28:D4:1E:9A:B8:54`，类型 `DUAL`）。手机上先在系统蓝牙里与打印机配对。
5. 打印触发（两种任选）：
   - **按住扳机扫描**：按住开始盘点，锁到信号最强（RSSI 最大）一枚耳标后**立即停止并取数打印**；内置 `triggerHeld` 防连发锁，**不松开扳机不会连续打第二张**。松开扳机复位。同时兼容手柄实体键 keycode `133/134/137` 与广播 action `android.rfid.FUN_KEY` / `android.intent.action.FUN_KEY`。
   - **无耳标测试 / 补打**：页面下方「模拟 / 指定耳标测试」卡片输入 EPC（默认预填 `6180000000012346`），点「用此耳标号取数并打印」。
6. 标签样式：由打印服务按接口返回的 `title`、`fields`、`溯源二维码` 排版到 **40mm × 60mm** 标签，并做每日 EPC 去重（默认早上 6 点重置）。若提示已打印过，可在设置/补打逻辑里按业务需要处理。

> 使用内置扩展版时，请**关闭/卸载**旧的独立「RFID 打印助手」、改装版 `UHF-G` 或「微打」前台读卡，避免争抢 `/dev/ttyS0` 射频串口与打印机蓝牙连接。

---

## 四、外科改造保证了什么（为什么不改坏农帮首业务）

`native_host/build_host.py` 直接以官方原版 zip 为底包，**只用 apktool `-s` 处理 `AndroidManifest.xml` 并编译 `classes4.dex`**：

- 替换 `application android:name` 为 `com.nongbang.plugins.NbsApplication`（继承 `io.dcloud.application.DCloudApplication`，`onCreate` 调 `super`）；
- 声明 `PluginCenterActivity` 与 `PrintService`；
- 加入 `classes4.dex`（含 8 个自有 Java 类及 LPAPI 类）；
- 其余所有原包非签名条目——`classes.dex`、`classes2.dex`、`classes3.dex`、`app-service.js`、`app-view.js`、`io/dcloud/all.js`、`resources.arsc`、`assets/39285EFA.dex`、全部 `lib/*.so` 与图片资源——**逐字节与官方原版一致**（构建脚本有 `assert` 强制检查）。

完整构建方法、工具链环境变量和踩坑记录见 [native_host/README.md](native_host/README.md) 与 [docs/NATIVE_HOST.md](docs/NATIVE_HOST.md)。

---

## 五、模块仓库（App 内在线安装来源）

`modules/` 目录是给农帮首 App 内「扩展插件」页面读的，和 PC 工作台的 `catalog.json` 是**两套独立但共存的清单**：

- `modules/index.json`：模块列表索引（当前 `rfid-ear-tag-print` **v1.0.1**）。
- `modules/rfid-ear-tag-print/rfid-ear-tag-print-v1.0.1.zip`：模块压缩包（内嵌 `manifest.json` 与 `config.json`）。
- `modules/rfid-ear-tag-print/manifest.json`、`config.json`：同一份文本文件直接放在仓库里，方便在线查看配置。

App 下载模块包时依次尝试三个 URL 源（各 6.5 秒超时，适合国内网络环境）：
`raw.githubusercontent.com` → `cdn.jsdelivr.net` → `gh-proxy.com` 镜像。

新增或更新应用内模块时：改 `manifest.json` / `config.json` → 重新打 zip → 计算 zip 的 `sha256`（小写）并更新 `modules/index.json` 的版本、`archive` 路径和 `sha256`。`PluginCenterActivity` 强校验这三项一致才会安装。

---

## 六、PC 工作台能力与目录结构

```text
catalog.json                         PC 工作台总目录（packages + plugins）
workbench/
  server.py                          零依赖本地 HTTP 服务（默认 127.0.0.1:8765，VERSION 1.1.0）
  start.bat                          Windows 启动脚本（自动寻找 py -3 / python）
  web/                               原生 HTML/CSS/JS 界面（安装包 / 扩展插件 / 模拟接口 / 设置）
plugins/
  rfid-native/plugin.json            推荐：单 APK 内置扩展宿主部署清单
  rfid-print/plugin.json             备查：旧三件套（UHF-G + 独立打印助手）部署清单
modules/                             App 内扩展插件页面读取的模块仓库
native_host/                         内置扩展宿主 Java 源码、LPAPI.jar、外科构建脚本
artifacts/                           APK 直传文件与 >25MiB 大 APK 的分片（自动拼接）
mock_api/                            本地模拟取数接口（/health、POST /api/tag，返回红脏/白脏标签字段）
docs/                                架构与宿主改造说明
start-workbench.bat                  一键启动入口
```

工作台主要特性：

- **分片拼接与离线复用**：本地 `artifacts/` 有完整文件直接用；只有分片时优先用本地分片离线拼接（全部校验 SHA-256），本地没有才去远端 `raw.githubusercontent.com` 拉取、失败回退 `https://gh-proxy.com/` 镜像。拼接结果缓存在数据目录，下次不再下载。
- **严格安全校验**：所有分片/整包先验 SHA-256 与字节数，路径必须位于 `artifacts/` 下，不允许 `..` 越界。
- **安装策略保守**：`install -r -d` 优先覆盖；只有明确允许替换（勾选替换框）且签名冲突失败时才卸载重装，操作全程串行加锁。
- 数据目录：默认 `%LOCALAPPDATA%\NongbangshouWorkbench`，可用环境变量 `NB_WORKBENCH_HOME` 指定；配置文件 `config.json` 内可改 `repo`、`branch`、`adb_path`、`mirror_prefix`、`mock_port`。

---

## 七、模拟接口与真实接口联调

工作台「模拟接口」标签页可一键启动 `mock_api/server.py`（默认 `0.0.0.0:18080`），健康检查 `GET /health` 返回 `200 {"status":"ok"}`。

`POST /api/tag` 请求体示例：

```json
{ "epc": "6180000000012346", "mac": "28:D4:1E:9A:B8:54" }
```

返回 `title`（如「白脏标签」/「红脏标签」）以及 `fields`（标签类型、打印时间、客户名、耳标号、溯源二维码、电话号码等）。`mock_api/README.md` 有详细说明。

---

## 八、验证状态与诚实边界

- 已完成离线验证：
  - 官方下载页接口核验为 v0.3.2（`version_code=32`），官网 APK 与手持机上 15:03 安装的 0.3.2 原版 SHA-256 完全一致；
  - 外科改造包通过签名验证（`apksigner verify`），且所有非 `AndroidManifest.xml` 原包条目与原版逐字节相等；
  - 工作台分片自动拼接逻辑已用真实 32MB 文件验证 SHA-256 完全一致；
  - 早期 v0.3.1 内置扩展原型在手持机上实测过：插件中心可成功连接本仓库搜索到模块、下载校验安装成功、`PrintService` 自动连接 DT5150（`DT5150-C61191978`）显示绿色已连接；但因 v0.3.1 早期包内网业务白屏与 USB 端点异常中断后续链路。
- 基于**官网最新 v0.3.2** 的成品（本 README 顶部 SHA-256 `A2C1B4F8...`）已生成并通过结构与签名静态验证；真机上「主界面原生悬浮按钮 → v0.3.2 业务页面正常渲染 → 仓库安装 v1.0.1 模块 → 扳机单枚耳标 → 接口取数 → DT5150 出纸」的最终端到端实测，需要在手持机连接状态下执行。

## 九、安全与授权说明

- 本仓库**不包含**任何签名私钥（`.keystore`/`.jks`）、密码或内部账号信息。重编译请使用你自己的签名密钥。
- 改造包与厂商原版签名不同，首次替换厂商版会清空 App 私有数据（如登录状态）；请自行做好业务备份。仓库只用于设备持有人的本地部署与联调测试。
