# artifacts/ 完整成品

本目录通过 Git 直接保存完整 APK，不再提供 `.part001` 等分片。三个大 APK 均约 32 MB，低于 GitHub Git 单文件 100 MB 上限，不需要 Git LFS。

电脑工作台优先读取本地完整文件；本地没有时从 GitHub raw 下载，并按 `catalog.json` 或插件清单核对大小和 SHA-256。旧分片格式仅作为兼容输入保留。

## 文件清单

| 文件 | 大小（字节） | SHA-256 |
|---|---:|---|
| `nongbangshou-native-host-source-v0.3.1.zip` | 32930 | `0E7EAF3D8968229D116384A19BA85282E42A6AD9A0D86BE1AFE974F50298A22B` |
| `nongbangshou-native-host-source-v0.3.2-official.zip` | 449625 | `05E2DE5702246DD552535BC004DD773CAB4235B2FFEA03712651E50D9FFA661F` |
| `nongbangshou-v0.3.1-original.apk` | 31963254 | `D5FF645D3AABBCAF6F7515D23C12C90D5D1FB71F216816BF46CF627009715C42` |
| `Nongbangshou-v0.3.2-Dual-Extensions.apk` | 32508080 | `3D15580E3E27D8DB8D9D575363146E791C85331023C392473391A0F865B69F5E` |
| `nongbangshou-v0.3.2-official-original.apk` | 31963254 | `FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA` |
| `rfidprint-source-v1.3.1.zip` | 59180 | `9B9059593AA618E3C364D4E99AF9F752F62FF4311D03BCF35D69BC875D972A19` |
| `RFIDPrint-v1.3.1.apk` | 242145 | `1DFE21611FB6824BE16FDA140629989904E0418C00DED09DB8E4CBB5470812EB` |
| `UHF-G-patched-print-bridge.apk` | 6428973 | `CFDF205E2611BCB2294C34D24B9EC1AD23444C1BBE2F7C15723D01D22D825616` |

## 当前安装关系

- `Nongbangshou-v0.3.2-Dual-Extensions.apk`：包名 `an.amorcloud.slaughter.ext`，当前推荐扩展版。
- `nongbangshou-v0.3.2-official-original.apk`：包名 `an.amorcloud.slaughter`，厂商签名的官方原版。
- `nongbangshou-v0.3.1-original.apk`：历史原版，仅作回查。

官方版与 Dual 扩展版包名不同，可同时安装，不需要相互卸载或覆盖。仓库不包含签名私钥或密码。

Windows 可用 `Get-FileHash -Algorithm SHA256 <APK路径>` 核对成品。
