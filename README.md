# 农帮首安装包工作台

公开仓库：`benzhuosange/nongbangshou-workbench`，用于农帮首手持机的 APK 管理、双开扩展宿主、应用内模块分发、UHF 耳标取数与 DT5150 标签打印。

## 当前推荐成品

| 成品 | 包名 | 版本 | 大小 | SHA-256 |
|---|---|---|---:|---|
| 农帮首扩展（双开版） | `an.amorcloud.slaughter.ext` | `0.3.2-ext2` / versionCode 2 | 32,508,080 B | `3D15580E3E27D8DB8D9D575363146E791C85331023C392473391A0F865B69F5E` |
| 农帮首官方原版 | `an.amorcloud.slaughter` | `0.3.2` / APK versionCode 1 | 31,963,254 B | `FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA` |
| RFID 耳标取号打印模块 | 应用内模块 | 1.1.0 | 见 `modules/index.json` | 见 `modules/index.json` |

两个 APK 是**不同包名，可以同时安装，不需要卸载或覆盖另一个**。双开版使用本地 `nbs-release` 证书；官方包保留厂商原签名。两个应用的登录态和私有数据各自独立。

官方最新版来源：
- 下载页：<https://myb.amorcloud.cn/APK/xiazaiGeneral.jsp?APPName=nbs-slaughterRelease>
- 发布接口标示 `v0.3.2`、发布代号 32、日期 2026-12-29；实际 APK manifest 的 `versionCode=1`，本文按 APK 实测值记录。
- 官方 APK：<https://myb.amorcloud.cn/images/attachment/000000000000000000/18_0_1967751086/__UNI__E7709CF_1229140334.apk>

## 安装

### 手持机直接安装

完整安装包可直接下载：
- [农帮首扩展 v0.3.2（推荐）](artifacts/Nongbangshou-v0.3.2-Dual-Extensions.apk)
- [农帮首官方 v0.3.2 原版](artifacts/nongbangshou-v0.3.2-official-original.apk)
- [农帮首 v0.3.1 历史原版](artifacts/nongbangshou-v0.3.1-original.apk)

1. 保留官方“农帮首”，安装“农帮首扩展”APK；不要卸载官方包。
2. 首次打开扩展版，允许定位、存储和附近蓝牙设备权限。
3. 登录扩展版自己的农帮首账号，进入工作台。
4. 点工作台内的“扩展插件”卡片；搜索仓库并安装 `RFID 耳标取号打印 1.1.0`。
5. 在系统蓝牙中配对 DT5150，在扩展设置里维护取数接口。

> 双开版修改了包名，官方 uni-app 热更新若按官方包名校验，不能混装到扩展包。工作台 DOM 卡片仅匹配本版 v0.3.2 的 `pages/work/index` 结构；页面改版时应按 `native_host/README.md` 重新定位。

### PC 工作台安装

1. 安装 Python 3.8+ 和 ADB，双击 `start-workbench.bat`。
2. 打开 `http://127.0.0.1:8765`，连接并授权手持机。
3. “安装包”中选择 `农帮首扩展 v0.3.2-ext2（双开）`，或在“扩展插件”中部署 `rfid-native`。
4. `nongbangshou-base` 是官方包备查条目；安装它会替换同包名的旧官方包，不会覆盖 `.ext` 双开包。

## 耳标打印流程

1. 首页输入 EPC 后点“用此耳标号取数”，或按住扳机扫描、松手停止；一次按住只接收一枚。
2. 取数成功后，标题、四行字段、二维码值都可编辑，页面和弹窗实时预览。
3. 设置份数，点“确认打印”。屏幕二维码是位置示意，实际打印使用当前二维码字段。
4. “标签模板”支持通用、红脏、白脏模板，新建、复制、修改、删除自定义模板，并保存选中项。
5. 接口失败、超时或返回空业务内容时，自动用离线模板生成一张标签；页面明确显示“离线模板”，不会冒充接口数据。
6. 每天按 EPC 去重，默认早上 6 点重置；首页“打印记录”可查看状态和最近一条数据。

默认接口 `http://192.168.1.7:18080/api/tag` 是局域网演示服务。手机与电脑同一 Wi-Fi 时可直接访问，不依赖 USB 隧道；电脑 IP 不同时必须修改。生产使用请替换为自己的接口。

## 完整 APK 与网络

仓库通过 Git 直接保存完整 APK，不再发布 `.part` 分片。工作台会：
- 优先校验并使用本地完整 APK；
- 本地没有时直接下载完整文件，并保留 `https://gh-proxy.com/` 镜像回退；
- 校验整包大小和 SHA-256，缓存后复用。

三个大 APK 均约 32 MB，低于 GitHub Git 单文件 100 MB 上限，不需要 Git LFS。应用内模块下载依次尝试 `raw.githubusercontent.com`、`cdn.jsdelivr.net`、`gh-proxy.com`。完整文件表见 [artifacts/README.md](artifacts/README.md)。工作台仍兼容旧分片清单，但当前 catalog 不再使用。

## 外科改造范围

`native_host/build_host.py` 以官方 APK ZIP 为底包，不重编原业务 dex、资源或 so：
- 只替换二进制 `AndroidManifest.xml` 的包名、label、版本和新增组件声明；
- 在 `app-view.js` 末尾追加工作台 DOM 卡片代码；
- 新增 `classes4.dex`（自有 Java 源码与 LPAPI 编译产物）；
- 删除旧签名、zipalign 后重新签名。

构建脚本强制断言：除上述三个目标条目外，其余原包非签名条目（包括原 classes1–3、`app-service.js`、`io/dcloud/all.js`、资源、加密 assets 和所有 so）逐字节不变。

## 目录

```text
catalog.json                       PC 工作台安装包与插件总目录
workbench/                         Python 零依赖本地工作台
plugins/rfid-native/               双开扩展 APK 部署清单
modules/                           应用内模块索引、manifest、配置和 zip
artifacts/                         完整官方包、历史包、双开包及旧工具
source/                            可审阅源码压缩包（不含密钥和 OEM 私有库）
mock_api/                          局域网模拟接口
native_host/README.md              构建环境变量与复现说明
docs/使用说明.md                    现场操作说明
start-workbench.bat                一键启动工作台
```

## 已验证范围

- 官方与 `.ext` 双开包已在同一台 Android 9 手持机同时安装，启动器分别显示“农帮首”和“农帮首扩展”。
- 扩展包可搜索并安装模块、连接 DT5150；手工 EPC 取数、编辑标题/四行/二维码、实时预览和实际打印已通过。
- 模板列表、模板编辑与预览已真机检查。
- 原业务 dex、资源、so 保持字节一致；APK 签名验证通过。
- 工作台 DOM 卡片要求先登录进入工作台，仍待账号登录后的最终回归；真实耳标在场时的扳机到出纸链路需现场标签配合。

仓库不包含签名私钥、密码或用户账号。旧 `RFIDPrint` 和 `UHF-G` 三件套只作备查，使用双开扩展版时应关闭它们，避免争用射频串口与打印机。
