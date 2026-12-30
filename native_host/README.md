# 农帮首扩展宿主源码

此目录只包含新增 Java/JS 源码与外科构建脚本，不包含官方 APK、签名密钥或密码。官方 APK 通过仓库 `artifacts/` 中的完整文件取得。

## 构建前提

- 官方 v0.3.2 原包 SHA-256：`FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA`
- JDK 17、Android `android.jar`、build-tools（aapt2/d8/zipalign/apksigner）、apktool 2.9.3、LPAPI.jar。
- 自己的签名 keystore。仓库不发布私钥；使用其他签名生成的扩展包不能直接覆盖仓库签名版本，但始终不影响官方包。

## 环境变量

- `NB_ORIG_APK`：官方原包路径（必填，除非按脚本默认目录放置）。
- `NB_OUT_APK`：输出 APK 路径。
- `NB_JDK_HOME`、`NB_BUILD_TOOLS`、`NB_ANDROID_JAR`、`NB_APKTOOL`、`NB_LPAPI`：本机工具路径。
- `NB_KEYSTORE`、`NB_KEY_ALIAS`、`NB_KS_PASS`、`NB_KEY_PASS`：签名配置。

运行 `python build_host.py`。脚本只替换二进制 Manifest、向 `app-view.js` 追加工作台入口并加入 `classes4.dex`；对官方其他 ZIP 项逐字节校验。扩展包名为 `an.amorcloud.slaughter.ext`，官方包名保持 `an.amorcloud.slaughter`。
