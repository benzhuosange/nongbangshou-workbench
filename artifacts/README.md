# artifacts/ 构建产物与分片说明

本目录保存农帮首扩展宿主及 RFID 插件相关的可安装成品、分片与源码包。

GitHub 网页端提交对**单个文件超过约 16MB** 的负载会在提交阶段拒绝（`The file is too large and cannot be uploaded`），因此大于该限制的原版/改造版 APK 采用 **8,000,000 字节（约 7.63MB）分片**（`.part001`、`.part002`…）存放。

工作台 `workbench/server.py`（≥ v1.1.0）的 `ensure_artifact` 会自动：
1. 优先复用本地已存在且 SHA-256 匹配的完整 APK；
2. 否则按 `catalog.json` 中的 `parts` 列表依次读取本地分片（或从 GitHub raw / 镜像下载到缓存），逐个校验每片大小与 SHA-256；
3. 按顺序拼接后再次校验整包 `size` 与 `sha256`，全部一致才交给 ADB 安装。全程可离线使用本地分片。

## 文件指纹

| 文件 | 大小 (字节) | SHA-256 |
| --- | --- | --- |
| 改造扩展宿主 v0.3.2（`Nongbangshou-Extensions-v0.3.2.apk`，由下面 5 片拼出） | 32454832 | `A2C1B4F851D5CB283424BA84475A7A9B03AA9A4681330D65CA74B6D7D8332E82` |
| 官方原版 v0.3.2（`nbs-slaughterRelease-official-latest.apk`，由下面 4 片拼出） | 31963254 | `FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA` |
| `nongbangshou-native-host-source-v0.3.2-official.zip`（原生扩展宿主完整源码与构建脚本） | 449625 | `05E2DE5702246DD552535BC004DD773CAB4235B2FFEA03712651E50D9FFA661F` |
| `RFIDPrint-v1.3.1.apk`（早期独立助手，备查） | 242145 | `1DFE21611FB6824BE16FDA140629989904E0418C00DED09DB8E4CBB5470812EB` |
| `UHF-G-patched-print-bridge.apk`（早期 UHF-G 补丁，备查） | 6428973 | `CFDF205E2611BCB2294C34D24B9EC1AD23444C1BBE2F7C15723D01D22D825616` |

## 改造扩展宿主 v0.3.2 分片

| 分片 | 大小 (字节) | SHA-256 |
| --- | --- | --- |
| `Nongbangshou-v0.3.2-official-Extensions.apk.part001` | 8000000 | `3902C64009A932D51C92A66F78AE29CBC33BF9714D9B0980DDCCA97D18504D11` |
| `Nongbangshou-v0.3.2-official-Extensions.apk.part002` | 8000000 | `93CC77EECFF062609FC9E85BB344A2B22A34DB0B2029E3FF9B6CEF265287E79A` |
| `Nongbangshou-v0.3.2-official-Extensions.apk.part003` | 8000000 | `A9385D15949837EC7CEF58BF093FE382B6DA5A2C38D9E15FDCF8C95DAC5D2C29` |
| `Nongbangshou-v0.3.2-official-Extensions.apk.part004` | 8000000 | `5C318D285815DA1288648636BD03625020592A35D6770707D9FA8EC38F63953F` |
| `Nongbangshou-v0.3.2-official-Extensions.apk.part005` | 454832 | `D26222ECDBC9D75CCE5688A7F4A93F317ACDCAAD0C04F1413BEDEAA72DD74178` |

## 官方原版 v0.3.2 分片

| 分片 | 大小 (字节) | SHA-256 |
| --- | --- | --- |
| `nongbangshou-v0.3.2-official-original.apk.part001` | 8000000 | `D7AA16AF91CAC891C66EB5B94937FAB6F94EC4475E497D6E422CC38B4104C357` |
| `nongbangshou-v0.3.2-official-original.apk.part002` | 8000000 | `AE53FAD72F3DB32409E0ADBF18DAB00213D5AE350C91790A14C3D036AF6DEB51` |
| `nongbangshou-v0.3.2-official-original.apk.part003` | 8000000 | `2D976B9E81242EC3B62AFE1011A05CFCEC3DCBE7CDD53B32149B142ACD406D87` |
| `nongbangshou-v0.3.2-official-original.apk.part004` | 7963254 | `A601A6AF2E9AA46AA135D23D61A6EB867BCEE14527D1E6D2DC0FC4601E826B04` |

## 手工拼接（可选，通常由工作台自动完成）

Windows CMD（在 `artifacts/` 目录执行）：

```bat
copy /b Nongbangshou-v0.3.2-official-Extensions.apk.part001+Nongbangshou-v0.3.2-official-Extensions.apk.part002+Nongbangshou-v0.3.2-official-Extensions.apk.part003+Nongbangshou-v0.3.2-official-Extensions.apk.part004+Nongbangshou-v0.3.2-official-Extensions.apk.part005 Nongbangshou-Extensions-v0.3.2.apk
copy /b nongbangshou-v0.3.2-official-original.apk.part001+nongbangshou-v0.3.2-official-original.apk.part002+nongbangshou-v0.3.2-official-original.apk.part003+nongbangshou-v0.3.2-official-original.apk.part004 nongbangshou-v0.3.2-official-original.apk
```

签名说明：
- 官方原版使用农帮首官方签名；改造扩展宿主使用本地 `nbs-release` 证书签名。两者签名不同，互相替换前需先卸载旧版（会清除应用内部 `/data/data` 登录态；`/sdcard/Android/data` 外置数据请先备份）。工作台对 `nongbangshou-extensions` 默认在覆盖失败且用户勾选允许替换时执行卸载重装。
