# 农帮首内置模块仓库索引

本目录是农帮首 App 内「扩展插件」页面直接读取的**应用内模块清单**（与 PC 工作台的 `catalog.json` 分开）。

- 索引地址：`modules/index.json`（插件页默认仓库 `benzhuosange/nongbangshou-workbench`）。
- 当前模块：`rfid-ear-tag-print` **v1.0.1**
  - 压缩包：`modules/rfid-ear-tag-print/rfid-ear-tag-print-v1.0.1.zip`（914 字节）
  - SHA-256：`1165CFEAE1B41F0E137B61859591AECA5DF8BACA6D813F112FFF8933D5A6C878`
- 安装机制（`PluginCenterActivity.installModule`）：
  1. 从 `raw.githubusercontent.com` / `cdn.jsdelivr.net` / `gh-proxy.com` 三个源依次尝试下载 `archive`（单包上限 4MB）；
  2. 校验整包 SHA-256 等于 `index.json` 中的 `sha256`；
  3. 解压到临时目录并防 ZipSlip，要求存在 `manifest.json` 且 `id` 与索引一致；
  4. 原子重命名到 App 私有目录 `files/plugins/<id>/`，记录版本与哈希并启动打印服务。
- 模块内 `manifest.json` / `config.json` 也单独放在仓库里，方便网页直接查看。
