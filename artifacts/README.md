# artifacts/ 成品与分片

GitHub 网页上传单文件限制 25 MiB，两个约 32 MB APK 均以 8,000,000 字节分片保存。工作台 `ensure_artifact` 优先复用本地完整 APK，否则校验并拼接本地分片；本地没有时从 raw 下载并回退 `gh-proxy.com`。每片和整包都校验大小与 SHA-256。

## 双开扩展版（推荐）

- 文件：`Nongbangshou-v0.3.2-Dual-Extensions.apk`
- 包名：`an.amorcloud.slaughter.ext`，与官方包可同时安装
- 大小：32,508,080 B
- SHA-256：`3D15580E3E27D8DB8D9D575363146E791C85331023C392473391A0F865B69F5E`

| 分片 | 大小 | SHA-256 |
|---|---:|---|
| `.part001` | 8000000 | `3902C64009A932D51C92A66F78AE29CBC33BF9714D9B0980DDCCA97D18504D11` |
| `.part002` | 8000000 | `93CC77EECFF062609FC9E85BB344A2B22A34DB0B2029E3FF9B6CEF265287E79A` |
| `.part003` | 8000000 | `A9385D15949837EC7CEF58BF093FE382B6DA5A2C38D9E15FDCF8C95DAC5D2C29` |
| `.part004` | 8000000 | `BFE9375401F82CA1051B44DAAF1AB60005B70A18C71CCAADA0CE9A1F92352805` |
| `.part005` | 508080 | `7E3D13059C002DF5BB72525209299429F06D3AC63CB41CA688CC6C7CB6BA0730` |

完整分片文件名前缀均为 `Nongbangshou-v0.3.2-Dual-Extensions.apk`。

## 官方原版 v0.3.2

- 文件：`nongbangshou-v0.3.2-official-original.apk`
- 包名：`an.amorcloud.slaughter`，厂商原签名
- 大小：31,963,254 B
- SHA-256：`FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA`

| 分片 | 大小 | SHA-256 |
|---|---:|---|
| `.part001` | 8000000 | `D7AA16AF91CAC891C66EB5B94937FAB6F94EC4475E497D6E422CC38B4104C357` |
| `.part002` | 8000000 | `AE53FAD72F3DB32409E0ADBF18DAB00213D5AE350C91790A14C3D036AF6DEB51` |
| `.part003` | 8000000 | `2D976B9E81242EC3B62AFE1011A05CFCEC3DCBE7CDD53B32149B142ACD406D87` |
| `.part004` | 7963254 | `A601A6AF2E9AA46AA135D23D61A6EB867BCEE14527D1E6D2DC0FC4601E826B04` |

完整分片文件名前缀均为 `nongbangshou-v0.3.2-official-original.apk`。

## 其他产物

| 文件 | 大小 | SHA-256 |
|---|---:|---|
| `../source/nongbangshou-dual-extension-source-v1.1.0.zip` | 71119 | `5CFF900274DBF439EDE7DFE2FA77645136DA194C1DDF2D930F002C47699CD1A9` |
| `RFIDPrint-v1.3.1.apk`（旧独立助手，备查） | 242145 | `1DFE21611FB6824BE16FDA140629989904E0418C00DED09DB8E4CBB5470812EB` |
| `UHF-G-patched-print-bridge.apk`（旧桥接版，备查） | 6428973 | `CFDF205E2611BCB2294C34D24B9EC1AD23444C1BBE2F7C15723D01D22D825616` |

## 手动拼接

在 `artifacts/` 目录的 Windows CMD 执行：

```bat
copy /b Nongbangshou-v0.3.2-Dual-Extensions.apk.part001+Nongbangshou-v0.3.2-Dual-Extensions.apk.part002+Nongbangshou-v0.3.2-Dual-Extensions.apk.part003+Nongbangshou-v0.3.2-Dual-Extensions.apk.part004+Nongbangshou-v0.3.2-Dual-Extensions.apk.part005 Nongbangshou-v0.3.2-Dual-Extensions.apk

copy /b nongbangshou-v0.3.2-official-original.apk.part001+nongbangshou-v0.3.2-official-original.apk.part002+nongbangshou-v0.3.2-official-original.apk.part003+nongbangshou-v0.3.2-official-original.apk.part004 nongbangshou-v0.3.2-official-original.apk
```

拼接后必须核对整包 SHA-256。双开包与官方包包名不同，可同时安装，不需要相互卸载或覆盖。仓库不包含签名私钥或密码。
