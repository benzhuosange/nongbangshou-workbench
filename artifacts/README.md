# 产物清单

这些文件由工作台作为可校验的安装包或源码归档分发。安装前 `catalog.json` 与扩展清单会核对大小和 SHA-256。

| 文件 | 大小（字节） | SHA-256 |
|---|---:|---|
| `nongbangshou-v0.3.1-original.apk` | 31,963,254 | `D5FF645D3AABBCAF6F7515D23C12C90D5D1FB71F216816BF46CF627009715C42` |
| `RFIDPrint-v1.3.1.apk` | 242,145 | `1DFE21611FB6824BE16FDA140629989904E0418C00DED09DB8E4CBB5470812EB` |
| `UHF-G-patched-print-bridge.apk` | 6,428,973 | `CFDF205E2611BCB2294C34D24B9EC1AD23444C1BBE2F7C15723D01D22D825616` |
| `rfidprint-source-v1.3.1.zip` | 59,180 | `9B9059593AA618E3C364D4E99AF9F752F62FF4311D03BCF35D69BC875D972A19` |
| `nongbangshou-native-host-source-v0.3.1.zip` | 32,930 | `0E7EAE3D8968229D116384A19BA85282E42A6AD9A0D86BE1AFE974F50298A22B` |

原版农帮首 APK 为 31,963,254 字节，超过 GitHub 网页单文件 25 MB 上传上限，因此在仓库里按顺序存为两个等长分片：

| 分片 | 大小（字节） | SHA-256 |
|---|---:|---|
| `nongbangshou-v0.3.1-original.apk.part001` | 15,981,627 | `A739421B6802FBFC4569DE82FADEF1095BC139CDA91523D298B33CEA64BA858B` |
| `nongbangshou-v0.3.1-original.apk.part002` | 15,981,627 | `3124827E5CBC35518BF82DA3CA735649AFE05D0C8E46B8578C9D65366A5078C8` |

工作台 `ensure_artifact` 读取 `catalog.json` 的 `parts` 字段，自动逐片校验并顺序拼接成原 APK，再验证总 SHA-256，调用方不需要手工合并。手工还原可用 Windows 命令：

```bat
copy /b nongbangshou-v0.3.1-original.apk.part001+nongbangshou-v0.3.1-original.apk.part002 nongbangshou-v0.3.1-original.apk
```

推荐直接使用工作台自动拼接；手动还原后应核对总 SHA-256。

## 2026-12-29 新版：农帮首内置扩展宿主

这是对最终交付形态的后续改造，不替换上方原版基线和旧开发工具。签名后的完整 APK 为 **`Nongbangshou-Extensions-v0.3.1.apk`**，大小 32,277,547 字节，SHA-256 `6E630F318E748EEEFEC218E096E7D5022C7B8551546CC24A15968B38BC1C63E4`。由于超过 GitHub 网页 25 MiB 单文件限制，仓库按顺序存放两片，下载后执行：

```bat
copy /b Nongbangshou-Extensions-v0.3.1.apk.part001+Nongbangshou-Extensions-v0.3.1.apk.part002 Nongbangshou-Extensions-v0.3.1.apk
certutil -hashfile Nongbangshou-Extensions-v0.3.1.apk SHA256
```

| 分片 | 大小（字节） | SHA-256 |
|---|---:|---|
| `Nongbangshou-Extensions-v0.3.1.apk.part001` | 16,777,216 | `31524F805AE7EF1E10B56290A919FE90AFA622663CF9E438B2FE4305BA722611` |
| `Nongbangshou-Extensions-v0.3.1.apk.part002` | 15,500,331 | `57AE66F184E661EB715A42D5C5AFCCC24690C0B4A1370A2DE43BEAB68AF438DE` |

宿主以独立 release 证书 v2/v3 签名（证书 SHA-256 `20D92FF815E03DEF5A61473BBFC92A21E7B969765B77CA70395E5F698175E70C`）。它保留了原版农帮首的包名，因此不能覆盖安装在旧签名版本上；必须先备份并卸载旧版，原应用数据会被清除。源码归档不包含签名私钥、厂商 JAR、完整原版反编译工程及原生库。模块仓库索引位于 `modules/index.json`，真机验收状态详见 `docs/NATIVE_HOST.md`。

## 文件说明

- **农帮首原版基线**：来自手持机已安装应用的原占位导出留存，保留原包名、签名与功能。
- **RFID 打印助手**：本项目编写的业务打印应用，使用官方德佟 Android LPAPI 调用 DT5150。
- **UHF-G 后台桥接版**：在厂商调试版 UHF-G 上修改签名并加入以下补丁后重建：后台保持读卡模块与扳机接收、按住启动/松开停止、每次触发只保留首个有效批次的 RSSI 最强耳标、EPC 定向广播到 `com.weida.rfidprint`。原始 UHF-G、完整原生库与厂商 SDK 不在此归档中。
- **源码归档**：打印助手 Java 工程与 UHF 修改后的 smali 文件；不含私钥、厂商 JAR、完整反编译工程。

SHA-256 以本页和机器可读清单的一致值为准。第三方组件权利归原厂商；本项目自有代码见根目录 `LICENSE`。
