# 双开扩展宿主源码与构建

完整可审阅源码在 `source/nongbangshou-dual-extension-source-v1.1.0.zip`。压缩包不含签名私钥、密码、编译缓存或 OEM 私有 `LPAPI.jar`。

## 环境

- Python 3.8+
- JDK 17
- Android SDK `android.jar` 与 build-tools（aapt2、d8、zipalign、apksigner）
- apktool 2.9.3
- 官方农帮首 v0.3.2 APK，SHA-256 `FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA`
- 自己的签名 keystore
- 合法取得的 LPAPI jar（仅编译期使用；其公开 `lpapi` 类由项目源码编译进 classes4.dex）

## 环境变量

```text
NB_ORIG_APK       官方原包路径
NB_OUT_APK        输出双开 APK 路径
NB_JDK_HOME       JDK 17 根目录
NB_BUILD_TOOLS    build-tools 目录
NB_ANDROID_JAR    android.jar 路径
NB_APKTOOL        apktool jar 路径
NB_KEYSTORE       自己的 keystore 路径
NB_KS_PASS        keystore 密码（只通过环境传入，不写入源码）
NB_KEY_PASS       key 密码（可选）
```

脚本默认包名 `an.amorcloud.slaughter.ext`、label `农帮首扩展`、versionName `0.3.2-ext2`、versionCode 2。不要改回官方包名，否则失去双开意义。

## 构建

```bat
python build_host.py
```

构建顺序：
1. `apktool d -s` 只解资源，不反编译原 dex；
2. 修改二进制 Manifest 源码并 `apktool b` 取得编译后的 Manifest；
3. javac + d8 编译自有 Java 源码为 `classes4.dex`；
4. 以官方 ZIP 为底包，仅替换 Manifest、追加 `app-view.js` 工作台入口、新增 classes4.dex；
5. 强制断言其余非签名条目逐字节一致；
6. zipalign、apksigner 签名并验证。

`workbench_entry.js` 只匹配官方 v0.3.2 工作台 `.work-container[data-v-693dd1d9]`，把卡片插入 `.module-section` 正常文档流，不是悬浮按钮。若官方更新改变 scope 或 DOM，应重新定位，不要直接复用到其他版本。

`prepare_dual_release.py` 用于生成 8 MB 分片和仓库清单，仍包含当前任务暂存路径，发布到其他环境前请先调整 `ROOT` 与 `REPO_STAGE`。

## 真机验证建议

- 同时保留官方包和 `.ext` 包，检查两个启动器名称。
- 分别登录账号，检查工作台/我的页面路由。
- 安装应用内模块，检查下载 SHA-256 和 manifest id。
- 手工 EPC 取数、字段编辑、预览、打印；再测试接口断开后的离线模板。
- 有真实耳标时验证扳机按下/松开、单次触发和 DT5150 出纸。
