"""Build the dual-install Nongbangshou extension host from official v0.3.2.

Surgical guarantee: all official ZIP entries remain byte-identical except
AndroidManifest.xml and the appended app-view.js; classes4.dex is added.
The extension uses a different applicationId and never overwrites the official app.
"""
import hashlib
import json
import os
import shutil
import subprocess
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
TASK = HERE.parent
ORIG = Path(os.environ.get("NB_ORIG_APK", str(TASK / "original_apk" / "nongbangshou-v0.3.2-official-original.apk")))
ORIG_SHA_EXPECTED = "FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA"
SRC = HERE / "src"
TOOLS = HERE / "tools"
BUILD = TASK / "build_work_dual"
DEC = BUILD / "dec"
OUT = Path(os.environ.get("NB_OUT_APK", str(TASK / "modified_apk" / "Nongbangshou-v0.3.2-Dual-Extensions.apk")))
ENTRY_JS = HERE / "workbench_entry.js"
VIEW_PATH = "assets/apps/__UNI__E7709CF/www/app-view.js"
SERVICE_PATH = "assets/apps/__UNI__E7709CF/www/app-service.js"
OLD_PACKAGE = "an.amorcloud.slaughter"
NEW_PACKAGE = "an.amorcloud.slaughter.ext"
APP_NAME = "农帮首扩展"
VERSION_CODE = "2"
VERSION_NAME = "0.3.2-ext2"

JDK = Path(os.environ.get("NB_JDK_HOME", r"E:\workspace\toolchain\jdk\jdk-17.0.21.1+2"))
JAVA = JDK / "bin" / "java.exe"
JAVAC = JDK / "bin" / "javac.exe"
JAR = JDK / "bin" / "jar.exe"
BT = Path(os.environ.get("NB_BUILD_TOOLS", r"E:\workspace\toolchain\android-14"))
ANDROID_JAR = Path(os.environ.get("NB_ANDROID_JAR", r"E:\workspace\toolchain\platform\android-13\android.jar"))
APKTOOL = Path(os.environ.get("NB_APKTOOL", r"E:\workspace\toolchain\dl\apktool_2.9.3.jar"))
LPAPI = Path(os.environ.get("NB_LPAPI", str(TOOLS / "LPAPI.jar")))
KEYSTORE = Path(os.environ.get("NB_KEYSTORE", str(TOOLS / "release.keystore")))
KEY_ALIAS = os.environ.get("NB_KEY_ALIAS", "nbs-release")
KS_PASS = os.environ.get("NB_KS_PASS", "")
KEY_PASS = os.environ.get("NB_KEY_PASS", KS_PASS)

env = dict(os.environ)
env["JAVA_HOME"] = str(JDK)
env["Path"] = str(JDK / "bin") + ";" + env.get("Path", "")
env["PYTHONUTF8"] = "1"


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest().upper()


def run(cmd, log=None):
    print("RUN:", " ".join(str(x) for x in cmd)[:220], flush=True)
    if log:
        with open(log, "w", encoding="utf-8", errors="replace") as f:
            result = subprocess.run([str(x) for x in cmd], env=env, stdout=f, stderr=subprocess.STDOUT)
        if result.returncode != 0:
            tail = Path(log).read_text(encoding="utf-8", errors="replace")[-3000:]
            raise SystemExit(f"command failed ({result.returncode}):\n{tail}")
    else:
        result = subprocess.run([str(x) for x in cmd], env=env)
        if result.returncode != 0:
            raise SystemExit(f"command failed ({result.returncode}): {cmd}")


if not KS_PASS:
    raise SystemExit("Set NB_KS_PASS (and optionally NB_KEY_PASS) before building.")
if not ENTRY_JS.is_file():
    raise SystemExit(f"Missing {ENTRY_JS}")
orig_sha = sha256_file(ORIG)
print(f"Official APK: {ORIG}\nsize={ORIG.stat().st_size} sha256={orig_sha}", flush=True)
assert orig_sha == ORIG_SHA_EXPECTED, "official original APK SHA-256 mismatch"

if BUILD.exists():
    shutil.rmtree(BUILD)
BUILD.mkdir(parents=True)

# Decode resources and manifest only; never disassemble the encrypted assets/*.dex.
run([JAVA, "-jar", APKTOOL, "d", "-s", "-f", "-o", DEC, ORIG], log=BUILD / "apktool_d.log")
mpath = DEC / "AndroidManifest.xml"
m = mpath.read_text(encoding="utf-8")
assert m.count(f'package="{OLD_PACKAGE}"') == 1
assert m.count('android:name="io.dcloud.application.DCloudApplication"') == 1

# Dual-install identity: package, private provider authorities and display label.
m = m.replace(OLD_PACKAGE, NEW_PACKAGE)
m = m.replace("com.raybaca.androidPlugin.fileprovider", NEW_PACKAGE + ".raybaca.fileprovider")
m = m.replace('android:label="@string/app_name"', f'android:label="{APP_NAME}"')

components = ""
if 'android:name="com.nongbang.plugins.PluginCenterActivity"' not in m:
    components += (
        '\n        <activity android:name="com.nongbang.plugins.PluginCenterActivity" android:exported="true" android:label="扩展插件" '
        'android:configChanges="orientation|screenSize|keyboardHidden" android:theme="@android:style/Theme.Material.Light.NoActionBar" '
        'android:windowSoftInputMode="adjustResize">\n'
        '            <intent-filter>\n'
        '                <action android:name="android.intent.action.VIEW"/>\n'
        '                <category android:name="android.intent.category.DEFAULT"/>\n'
        '                <category android:name="android.intent.category.BROWSABLE"/>\n'
        '                <data android:scheme="nbsplugin"/>\n'
        '            </intent-filter>\n'
        '        </activity>\n'
    )
for cls, label in (
    ("com.nongbang.plugins.RfidPrintActivity", "RFID 耳标打印"),
    ("com.weida.rfidprint.LabelTemplateActivity", "标签模板"),
):
    if f'android:name="{cls}"' not in m:
        components += (
            f'\n        <activity android:name="{cls}" android:exported="false" android:label="{label}" '
            'android:configChanges="orientation|screenSize|keyboardHidden" android:theme="@android:style/Theme.Material.Light.NoActionBar" '
            'android:windowSoftInputMode="adjustResize"/>\n'
        )
if 'android:name="com.weida.rfidprint.PrintService"' not in m:
    components += ('\n        <service android:name="com.weida.rfidprint.PrintService" android:exported="false" '
                   'android:foregroundServiceType="connectedDevice"/>\n')
m = m.replace("</application>", components + "    </application>", 1)
assert 'android:name="com.nongbang.plugins.NbsApplication"' not in m
assert 'android:usesCleartextTraffic="true"' in m
mpath.write_text(m, encoding="utf-8")
(BUILD / "AndroidManifest.injected.xml").write_text(m, encoding="utf-8")

yml_path = DEC / "apktool.yml"
yml = yml_path.read_text(encoding="utf-8")
yml = yml.replace("versionCode: 1", f"versionCode: {VERSION_CODE}", 1)
yml = yml.replace("versionName: 0.3.2", f"versionName: {VERSION_NAME}", 1)
yml_path.write_text(yml, encoding="utf-8")

run([JAVA, "-jar", APKTOOL, "b", "-o", BUILD / "manifest_build.apk", DEC], log=BUILD / "apktool_b.log")
with zipfile.ZipFile(BUILD / "manifest_build.apk") as z:
    bin_manifest = z.read("AndroidManifest.xml")

# Compile Java and LPAPI into classes4.dex. DCloudApplication stub is compile-only.
stub_dir = BUILD / "stub_src" / "io" / "dcloud" / "application"
stub_dir.mkdir(parents=True)
(stub_dir / "DCloudApplication.java").write_text(
    "package io.dcloud.application;\npublic class DCloudApplication extends android.app.Application {\n"
    "  public DCloudApplication() { super(); }\n  public void onCreate() { super.onCreate(); }\n}\n", encoding="utf-8")
stub_classes = BUILD / "stub_classes"
stub_classes.mkdir(parents=True)
run([JAVAC, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-nowarn",
     "-classpath", ANDROID_JAR, "-d", stub_classes, stub_dir / "DCloudApplication.java"])
run([JAR, "cf", BUILD / "dcloud-stub.jar", "-C", stub_classes, "."])

java_files = sorted(str(p) for p in SRC.rglob("*.java"))
argfile = BUILD / "sources.txt"
argfile.write_text("\n".join('"' + p.replace("\\", "/") + '"' for p in java_files), encoding="utf-8")
javac_classes = BUILD / "javac_classes"
javac_classes.mkdir(parents=True)
run([JAVAC, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-nowarn",
     "-classpath", f"{ANDROID_JAR};{LPAPI};{BUILD / 'dcloud-stub.jar'}",
     "-d", javac_classes, f"@{argfile}"], log=BUILD / "javac.log")
run([JAR, "cf", BUILD / "classes4_input.jar", "-C", javac_classes, "."])
dex_out = BUILD / "dex_out"
dex_out.mkdir(parents=True)
run([BT / "d8.bat", "--release", "--min-api", "24", "--lib", ANDROID_JAR,
     "--output", dex_out, BUILD / "classes4_input.jar", LPAPI], log=BUILD / "d8.log")
classes4 = dex_out / "classes.dex"
assert classes4.is_file()

# Surgical ZIP. Append the workbench module entry without changing app-service.js.
raw = BUILD / "surgical_raw.apk"
aligned = BUILD / "surgical_aligned.apk"
sig_exts = (".RSA", ".DSA", ".EC", ".SF", ".MF")
with zipfile.ZipFile(ORIG) as zin:
    original_view = zin.read(VIEW_PATH)
    original_service = zin.read(SERVICE_PATH)
patched_view = original_view + b"\n\n/* NBS_WORKBENCH_MODULE_ENTRY_V2 */\n" + ENTRY_JS.read_bytes()
with zipfile.ZipFile(ORIG) as zin, zipfile.ZipFile(raw, "w", allowZip64=True) as zout:
    for info in zin.infolist():
        name = info.filename
        if name.startswith("META-INF/") and name.upper().endswith(sig_exts):
            continue
        if name in ("AndroidManifest.xml", "classes4.dex", VIEW_PATH):
            continue
        zi = zipfile.ZipInfo(name, date_time=info.date_time)
        zi.compress_type = info.compress_type
        zi.external_attr = info.external_attr
        zi.internal_attr = info.internal_attr
        zi.create_system = info.create_system
        zout.writestr(zi, zin.read(name))
    for name, data, stored in (
        ("AndroidManifest.xml", bin_manifest, False),
        (VIEW_PATH, patched_view, False),
        ("classes4.dex", classes4.read_bytes(), True),
    ):
        zi = zipfile.ZipInfo(name, date_time=(2026, 12, 30, 0, 0, 0))
        zi.compress_type = zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED
        zout.writestr(zi, data)

with zipfile.ZipFile(ORIG) as z1, zipfile.ZipFile(raw) as z2:
    for name in z1.namelist():
        if name.startswith("META-INF/") and name.upper().endswith(sig_exts):
            continue
        if name in ("AndroidManifest.xml", VIEW_PATH):
            continue
        assert name in z2.namelist(), f"missing {name}"
        assert z1.read(name) == z2.read(name), f"entry changed: {name}"
    assert z2.read(SERVICE_PATH) == original_service
    assert z2.read(VIEW_PATH).startswith(original_view)
print("Integrity OK: only Manifest + appended app-view.js changed; classes4.dex added", flush=True)

run([BT / "zipalign.exe", "-f", "-p", "4", raw, aligned])
OUT.parent.mkdir(parents=True, exist_ok=True)
run([BT / "apksigner.bat", "sign", "--ks", KEYSTORE, "--ks-key-alias", KEY_ALIAS,
     "--ks-pass", "pass:" + KS_PASS, "--key-pass", "pass:" + KEY_PASS,
     "--v1-signing-enabled", "true", "--v2-signing-enabled", "true", "--v3-signing-enabled", "true",
     "--out", OUT, aligned])
run([BT / "apksigner.bat", "verify", "--print-certs", OUT], log=BUILD / "apksigner_verify.log")
print((BUILD / "apksigner_verify.log").read_text(encoding="utf-8"), flush=True)

sha = sha256_file(OUT)
size = OUT.stat().st_size
info = {
    "source_official_url": "https://myb.amorcloud.cn/images/attachment/000000000000000000/18_0_1967751086/__UNI__E7709CF_1229140334.apk",
    "original_size": ORIG.stat().st_size,
    "original_sha256": orig_sha,
    "modified_file": OUT.name,
    "modified_size": size,
    "modified_sha256": sha,
    "package": NEW_PACKAGE,
    "official_package": OLD_PACKAGE,
    "application_label": APP_NAME,
    "versionCode": int(VERSION_CODE),
    "versionName": VERSION_NAME,
    "signer_cert_sha256": "20d92ff815e03def5a61473bbcf92a21e7b969765b77ca70395e5f698175e70c",
    "dual_install": True,
}
(OUT.parent / "build-info.json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
(OUT.parent / "SHA256SUMS.txt").write_text(f"{sha}  {OUT.name}\n", encoding="utf-8")
print(f"FINAL: {OUT}\nsize={size} sha256={sha}\nDUAL PACKAGE: {NEW_PACKAGE}", flush=True)
shutil.rmtree(DEC, ignore_errors=True)
