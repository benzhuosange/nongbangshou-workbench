"""Surgical builder for the official latest Nongbangshou APK + embedded extension host.

All paths/secrets are supplied via environment variables (nothing secret is stored in git):
  NB_KEYSTORE      path to your .keystore / .jks file (required for signing)
  NB_KS_PASS       keystore password (required)
  NB_KEY_PASS      key password (defaults to NB_KS_PASS)
  NB_KEY_ALIAS     key alias (default: nbs-release)
  NB_LPAPI_JAR     path to LPAPI.jar (default: native_host/tools/LPAPI.jar next to this script)
  NB_JDK_HOME      JDK 17+ home (falls back to JAVA_HOME)
  NB_BUILD_TOOLS   Android build-tools dir containing zipalign / d8 / apksigner (or uses ANDROID_HOME)
  NB_ANDROID_JAR   android.jar for javac/d8 classpath (default: %ANDROID_HOME%/platforms/android-28/android.jar)
  NB_APKTOOL       path to apktool jar (required, tested with apktool 2.9.3)
  NB_ORIG_APK      path to official v0.3.2 original APK (default: ../original_apk/nongbangshou-v0.3.2-official-original.apk,
                   if missing and workbench/server.py is present it can be assembled from repo parts via ensure_artifact)
  NB_OUT_DIR       output directory (default: ./dist next to script)

Surgical guarantee: every non-signature entry of the official APK is preserved byte-for-byte
except AndroidManifest.xml (recompiled with our Application subclass + Activity + Service)
and the newly added STORED classes4.dex. Original app-service.js / app-view.js / classes1-3.dex /
resources.arsc / io/dcloud/all.js / encrypted assets are NEVER recompiled by apktool.
"""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO_ROOT = HERE.parent
ORIG_SHA_EXPECTED = "FFC312619E1498258A7C665E01101E59F172E9225C90803FF044222B99A042BA"
OFFICIAL_URL = "https://myb.amorcloud.cn/images/attachment/000000000000000000/18_0_1967751086/__UNI__E7709CF_1229140334.apk"


def find_orig_apk():
    env_p = os.environ.get("NB_ORIG_APK")
    cands = []
    if env_p:
        cands.append(Path(env_p))
    cands.append(REPO_ROOT / "original_apk" / "nongbangshou-v0.3.2-official-original.apk")
    for c in cands:
        if c.is_file():
            return c
    # Reuse workbench's verified parts assembler (assembles into its cache)
    import sys
    sys.path.insert(0, str(REPO_ROOT / "workbench"))
    import server as wb  # noqa: E402
    cat = json.loads((REPO_ROOT / "catalog.json").read_text(encoding="utf-8"))
    entry = next(p for p in cat["packages"] if p["id"] == "nongbangshou-base")
    return wb.ensure_artifact(entry)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--out", default=os.environ.get("NB_OUT_DIR", str(HERE / "dist")))
    ap.add_argument("--work", default=str(HERE / "build_work"))
    args = ap.parse_args()

    ks = Path(os.environ.get("NB_KEYSTORE", "")) if os.environ.get("NB_KEYSTORE") else None
    ks_pass = os.environ.get("NB_KS_PASS")
    if not ks or not ks.is_file() or not ks_pass:
        raise SystemExit("Set NB_KEYSTORE and NB_KS_PASS (and optionally NB_KEY_ALIAS / NB_KEY_PASS) before building.")
    key_alias = os.environ.get("NB_KEY_ALIAS", "nbs-release")
    key_pass = os.environ.get("NB_KEY_PASS", ks_pass)

    java_home = os.environ.get("NB_JDK_HOME") or os.environ.get("JAVA_HOME")
    if not java_home:
        raise SystemExit("Set NB_JDK_HOME or JAVA_HOME to JDK 17+")
    JDK = Path(java_home)
    JAVA = JDK / "bin" / ("java.exe" if os.name == "nt" else "java")
    JAVAC = JDK / "bin" / ("javac.exe" if os.name == "nt" else "javac")
    JAR = JDK / "bin" / ("jar.exe" if os.name == "nt" else "jar")

    android_home = os.environ.get("ANDROID_HOME", "")
    BT = Path(os.environ.get("NB_BUILD_TOOLS", str(Path(android_home) / "build-tools" / "34.0.0" if android_home else "")))
    ANDROID_JAR = Path(os.environ.get("NB_ANDROID_JAR", str(Path(android_home) / "platforms" / "android-28" / "android.jar" if android_home else "")))
    APKTOOL = Path(os.environ.get("NB_APKTOOL", "")) if os.environ.get("NB_APKTOOL") else None
    if not APKTOOL or not APKTOOL.is_file():
        raise SystemExit("Set NB_APKTOOL to apktool jar path (tested with 2.9.3)")
    LPAPI = Path(os.environ.get("NB_LPAPI_JAR", str(HERE / "tools" / "LPAPI.jar")))
    if not LPAPI.is_file():
        raise SystemExit(f"LPAPI.jar missing: {LPAPI}")

    ext = ".bat" if os.name == "nt" else ""
    D8 = BT / ("d8" + ext)
    APKSIGNER = BT / ("apksigner" + ext)
    ZIPALIGN = BT / ("zipalign" + (".exe" if os.name == "nt" else ""))

    ORIG = find_orig_apk()
    OUT_DIR = Path(args.out)
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    OUT = OUT_DIR / "Nongbangshou-v0.3.2-official-Extensions.apk"
    BUILD = Path(args.work)

    env = dict(os.environ)
    env["JAVA_HOME"] = str(JDK)
    path_key = "Path" if "Path" in env else "PATH"
    env[path_key] = str(JDK / "bin") + os.pathsep + env.get(path_key, "")

    def sha256_file(p):
        h = hashlib.sha256()
        with open(p, "rb") as f:
            for chunk in iter(lambda: f.read(1024 * 1024), b""):
                h.update(chunk)
        return h.hexdigest().upper()

    def run(cmd, log=None):
        print("RUN:", " ".join(str(x) for x in cmd)[:180], flush=True)
        if log:
            with open(log, "w", encoding="utf-8", errors="replace") as f:
                r = subprocess.run([str(x) for x in cmd], env=env, stdout=f, stderr=subprocess.STDOUT)
            if r.returncode != 0:
                tail = Path(log).read_text(encoding="utf-8", errors="replace")[-2000:]
                raise SystemExit(f"command failed ({r.returncode}):\n{tail}")
        else:
            r = subprocess.run([str(x) for x in cmd], env=env)
            if r.returncode != 0:
                raise SystemExit(f"command failed ({r.returncode}): {cmd}")

    orig_sha = sha256_file(ORIG)
    print(f"Official original APK: {ORIG} ({ORIG.stat().st_size} B, sha256={orig_sha})", flush=True)
    if orig_sha != ORIG_SHA_EXPECTED:
        print("WARNING: official APK sha256 differs from recorded 2026-12-29 release; continuing because --orig was overridden.", flush=True)

    if BUILD.exists():
        shutil.rmtree(BUILD)
    BUILD.mkdir(parents=True)
    DEC = BUILD / "dec"

    # 1. Decode resources/manifest only (-s keeps original dex + encrypted assets untouched)
    run([JAVA, "-jar", APKTOOL, "d", "-s", "-f", "-o", DEC, ORIG], log=BUILD / "apktool_d.log")
    mpath = DEC / "AndroidManifest.xml"
    m = mpath.read_text(encoding="utf-8")

    app_pat = re.compile(r'(<application\b[^>]*\bandroid:name=")io\.dcloud\.application\.DCloudApplication(")')
    assert len(app_pat.findall(m)) == 1, "expected exactly one DCloudApplication android:name"
    m = app_pat.sub(r'\1com.nongbang.plugins.NbsApplication\2', m, count=1)

    if 'android:name="com.nongbang.plugins.PluginCenterActivity"' not in m:
        comp = (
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
        m = m.replace("</application>", comp + "    </application>", 1)
    if 'android:name="com.weida.rfidprint.PrintService"' not in m:
        svc = ('\n        <service android:name="com.weida.rfidprint.PrintService" android:exported="false" '
               'android:foregroundServiceType="connectedDevice"/>\n')
        m = m.replace("</application>", svc + "    </application>", 1)
    assert 'android:name="com.nongbang.plugins.NbsApplication"' in m
    mpath.write_text(m, encoding="utf-8")

    run([JAVA, "-jar", APKTOOL, "b", "-o", BUILD / "manifest_build.apk", DEC], log=BUILD / "apktool_b.log")
    with zipfile.ZipFile(BUILD / "manifest_build.apk", "r") as z:
        bin_manifest = z.read("AndroidManifest.xml")

    # 2. Compile Java -> classes4.dex (LPAPI.jar classes included in classes4.dex)
    stub_dir = BUILD / "stub_src" / "io" / "dcloud" / "application"
    stub_dir.mkdir(parents=True)
    (stub_dir / "DCloudApplication.java").write_text(
        "package io.dcloud.application;\n"
        "public class DCloudApplication extends android.app.Application {\n"
        "  public DCloudApplication() { super(); }\n"
        "  public void onCreate() { super.onCreate(); }\n"
        "}\n", encoding="utf-8")
    stub_classes = BUILD / "stub_classes"
    stub_classes.mkdir(parents=True)
    run([JAVAC, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-nowarn",
         "-classpath", ANDROID_JAR, "-d", stub_classes, stub_dir / "DCloudApplication.java"])
    run([JAR, "cf", BUILD / "dcloud-stub.jar", "-C", stub_classes, "."])

    java_files = sorted(str(p) for p in (HERE / "src").rglob("*.java"))
    assert len(java_files) == 8, f"expected 8 Java sources, got {len(java_files)}"
    argfile = BUILD / "sources.txt"
    argfile.write_text("\n".join('"' + p.replace("\\", "/") + '"' for p in java_files), encoding="utf-8")
    javac_classes = BUILD / "javac_classes"
    javac_classes.mkdir(parents=True)
    sep = ";" if os.name == "nt" else ":"
    run([JAVAC, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-nowarn",
         "-classpath", sep.join([str(ANDROID_JAR), str(LPAPI), str(BUILD / 'dcloud-stub.jar')]),
         "-d", javac_classes, f"@{argfile}"], log=BUILD / "javac.log")
    run([JAR, "cf", BUILD / "classes4_input.jar", "-C", javac_classes, "."])
    dex_out = BUILD / "dex_out"
    dex_out.mkdir(parents=True)
    run([D8, "--release", "--min-api", "26", "--lib", ANDROID_JAR,
         "--output", dex_out, BUILD / "classes4_input.jar", LPAPI], log=BUILD / "d8.log")
    classes4 = dex_out / "classes.dex"
    assert classes4.is_file()

    # 3. Surgical ZIP from official original
    RAW = BUILD / "surgical_raw.apk"
    ALIGNED = BUILD / "surgical_aligned.apk"
    sig_exts = (".RSA", ".DSA", ".EC", ".SF", ".MF")
    with zipfile.ZipFile(ORIG, "r") as zin, zipfile.ZipFile(RAW, "w", allowZip64=True) as zout:
        for info in zin.infolist():
            name = info.filename
            if name.startswith("META-INF/") and name.upper().endswith(sig_exts):
                continue
            if name in ("AndroidManifest.xml", "classes4.dex"):
                continue
            data = zin.read(name)
            zi = zipfile.ZipInfo(name, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            zi.internal_attr = info.internal_attr
            zi.create_system = info.create_system
            zout.writestr(zi, data)
        mi = zipfile.ZipInfo("AndroidManifest.xml", date_time=(2026, 12, 29, 18, 20, 0))
        mi.compress_type = zipfile.ZIP_DEFLATED
        zout.writestr(mi, bin_manifest)
        ci = zipfile.ZipInfo("classes4.dex", date_time=(2026, 12, 29, 18, 20, 0))
        ci.compress_type = zipfile.ZIP_STORED
        zout.writestr(ci, classes4.read_bytes())

    with zipfile.ZipFile(ORIG) as z1, zipfile.ZipFile(RAW) as z2:
        n1, n2 = set(z1.namelist()), set(z2.namelist())
        for n in n1:
            if n.startswith("META-INF/") and n.upper().endswith(sig_exts):
                continue
            if n == "AndroidManifest.xml":
                continue
            assert n in n2, f"missing {n}"
            assert z1.read(n) == z2.read(n), f"entry changed: {n}"
        assert "classes4.dex" in n2
    print("surgical integrity verified: all original non-signature entries except AndroidManifest.xml are byte-identical", flush=True)

    run([ZIPALIGN, "-f", "-p", "4", RAW, ALIGNED])
    run([APKSIGNER, "sign", "--ks", ks, "--ks-key-alias", key_alias,
         "--ks-pass", "pass:" + ks_pass, "--key-pass", "pass:" + key_pass,
         "--v1-signing-enabled", "true", "--v2-signing-enabled", "true", "--v3-signing-enabled", "true",
         "--out", OUT, ALIGNED])
    run([APKSIGNER, "verify", "--print-certs", OUT], log=BUILD / "apksigner_verify.log")
    print((BUILD / "apksigner_verify.log").read_text(encoding="utf-8"), flush=True)

    sha = sha256_file(OUT)
    print(f"FINAL: {OUT}\nsize={OUT.stat().st_size}  sha256={sha}", flush=True)
    info = {
        "source_official_url": OFFICIAL_URL,
        "original_file": ORIG.name,
        "original_size": ORIG.stat().st_size,
        "original_sha256": orig_sha,
        "modified_file": OUT.name,
        "modified_size": OUT.stat().st_size,
        "modified_sha256": sha,
    }
    (OUT_DIR / "build-info.json").write_text(json.dumps(info, ensure_ascii=False, indent=2), encoding="utf-8")
    (OUT_DIR / "SHA256SUMS.txt").write_text(f"{sha}  {OUT.name}\n", encoding="utf-8")
    shutil.rmtree(DEC, ignore_errors=True)


if __name__ == "__main__":
    main()
