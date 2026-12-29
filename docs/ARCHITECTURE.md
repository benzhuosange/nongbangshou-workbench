# 架构、清单与扩展规范

## 工作台

工作台是单进程 Python HTTP 服务，监听 `127.0.0.1:8765`（可改），提供静态前端与 JSON API。它不修改自身代码来适配业务，只理解三类通用对象：

1. **安装包产物 `packages`**：一个 APK 及其身份信息。
2. **扩展 `plugins`**：若干产物的部署顺序、配套服务及说明。
3. **服务 `services`**：本地可启动的辅助进程，例如模拟接口。

数据目录默认 `%LOCALAPPDATA%\NongbangshouWorkbench`，可用 `NB_WORKBENCH_HOME` 覆盖，保存：

- `config.json`：ADB 路径、仓库、分支、模拟端口、下载镜像；
- `cache/`：远程拉取的清单与 APK；
- `mock-api.log`：模拟服务输出。

## `catalog.json`

根索引结构：

```json
{
  "schema": 1,
  "name": "农帮首安装包工作台",
  "version": "1.1.0",
  "repo": "benzhuosange/nongbangshou-workbench",
  "branch": "main",
  "packages": [
    {
      "id": "rfid-print-assistant",
      "name": "RFID 打印助手",
      "category": "extension",
      "package": "com.weida.rfidprint",
      "version": "1.3.1",
      "description": "……",
      "file": "artifacts/RFIDPrint-v1.3.1.apk",
      "size": 242145,
      "sha256": "<64位大写十六进制>",
      "requires": []
    }
  ],
  "plugins": [
    {
      "id": "rfid-print",
      "manifest": "plugins/rfid-print/plugin.json"
    }
  ]
}
```

字段约定：

- `id`：工作台内唯一稳定标识。
- `file`：必须位于 `artifacts/`，不允许 `..` 路径穿越。
- `sha256`：下载后或使用本地文件前强制校验。
- `uninstall_first`：声明不同签名时允许先卸后装。普通包默认不卸载。
- `parts`（可选）：超过网页单文件上传上限的大 APK 可按顺序拆为多个 `artifacts/` 分片，每片声明 `file`、`size`、`sha256`。工作台逐片校验并拼接为缓存中的完整 `file`，再核对整包 `sha256` 与 `size`；安装和清单接口看到的仍是同一个完整 APK。

本地开发时优先读仓库内 `catalog.json`；点击「从仓库刷新清单」后强制读取远端 `catalog.json`（GitHub raw / 镜像），失败时回退本地或上次远程缓存。下载产物时优先本地文件，其次本地 `artifacts/` 分片（离线校验拼接），最后远端 `raw.githubusercontent.com` 与镜像 `gh-proxy.com` 回退。

## 当前清单两套并存说明

1. **PC 工作台清单 `catalog.json` + `plugins/*/plugin.json`**：面向电脑端 ADB 分发与安装 APK。当前推荐扩展 `rfid-native`（基于官网 v0.3.2 改造的单 APK 内置扩展宿主）；`rfid-print`（UHF-G + 独立打印助手）仅作早期备查。
2. **应用内模块清单 `modules/index.json`**：面向已安装内置扩展宿主的农帮首 App，在其原生 `PluginCenterActivity` 内搜索仓库、下载 `archive` zip、校验 SHA-256 与 `manifest.json` 后安装到 `files/plugins/<id>`。模块仓库与宿主 APK 解耦，升级业务模块配置时不需要重装整个 32MB 的农帮首 APK。

## `plugin.json`

扩展清单示例：

```json
{
  "schema": 1,
  "id": "rfid-print",
  "name": "RFID 耳标取号打印扩展",
  "version": "1.3.1",
  "hostMinVersion": "1.0.0",
  "artifacts": [
    {
      "id": "rfid-print-assistant",
      "package": "com.weida.rfidprint",
      "version": "1.3.1",
      "file": "artifacts/RFIDPrint-v1.3.1.apk",
      "sha256": "<sha256>",
      "uninstall_first": false,
      "launch": true
    }
  ],
  "services": [
    {
      "type": "mock-api",
      "script": "mock_api/server.py",
      "port": 18080,
      "health": "GET /health",
      "endpoint": "POST /api/tag",
      "adb_reverse": true
    }
  ]
}
```

部署顺序固定为：

1. 若 `any(uninstall_first)`，要求操作者明确允许替换旧签名应用。
2. 确认选定序列号在线。
3. 按需启动 `mock-api`。
4. 按 `artifacts` 顺序逐一校验 SHA-256、安装并检查结果，任何一步失败立即中止。
5. 需要时建立 ADB USB 反向代理。
6. 启动声明 `launch: true` 的应用。
7. 返回逐步骤结果。

### 新增扩展

1. 把 APK 放入 `artifacts/`，计算大小与 SHA-256。
2. 新建 `plugins/<id>/plugin.json`。
3. 在 `catalog.json` 的 `packages` 登记可独立安装的 APK，在 `plugins` 登记扩展入口。
4. 验证 JSON、哈希及设备流程；若扩展需要新的服务类型，应在 `workbench/server.py` 实现对应驱动，而不是写死某个业务包名。

## 工作台 API

| 方法 | 路径 | 作用 |
|---|---|---|
| GET | `/api/status` | ADB 可用性、版本、模拟服务状态 |
| GET | `/api/catalog?refresh=1` | 获取安装包与扩展索引 |
| GET | `/api/devices` | 枚举 ADB 设备与在线状态 |
| GET | `/api/device-packages?serial=` | 查看设备已安装包 |
| GET | `/api/plugins/{id}/manifest` | 读取扩展清单 |
| POST | `/api/install` | 安装目录中的安装包 |
| POST | `/api/uninstall` | 卸载指定包 |
| POST | `/api/launch` | 启动指定包 |
| POST | `/api/plugins/{id}/deploy` | 一键部署扩展 |
| POST | `/api/mock/start` `/api/mock/stop` | 启停模拟接口 |
| GET | `/api/mock/log` | 查看模拟接口日志 |
| POST | `/api/config` | 修改本机配置 |

服务只监听本机回环地址。不要把它直接暴露到不受信任网络；设备列表、安装和卸载操作都依赖本机 ADB 的授权。

## 边界

工作台做的是「分发、完整性校验、编排与本机 ADB 操作」。在推荐方案（`rfid-native`）中，业务取数、模板、打印和 UHF 读卡全部内嵌在农帮首扩展宿主的 `PrintService` 内，模块配置与业务参数通过 `modules/index.json` 下发；在旧三件套备查方案中，才由独立应用负责取数打印、UHF-G 负责读卡。
