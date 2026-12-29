#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""农帮首安装包工作台 —— 零第三方依赖的本地服务（Python 3.8+）。

浏览器只负责展示；ADB、文件校验、插件编排、模拟接口全部在本机进程中完成。
默认只监听 127.0.0.1。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
WEB = HERE / "web"
VERSION = "1.1.0"
DEFAULT_CONFIG = {
    "repo": "benzhuosange/nongbangshou-workbench",
    "branch": "main",
    "adb_path": "",
    "mirror_enabled": True,
    "mirror_prefix": "https://gh-proxy.com/",
    "mock_port": 18080,
}
ALLOWED_CONFIG = set(DEFAULT_CONFIG)
OP_LOCK = threading.RLock()


class WorkbenchError(Exception):
    pass


def default_data_dir() -> Path:
    custom = os.environ.get("NB_WORKBENCH_HOME")
    if custom:
        return Path(custom)
    if os.name == "nt":
        return Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "NongbangshouWorkbench"
    return Path.home() / ".local" / "share" / "nongbangshou-workbench"


DATA_DIR = default_data_dir()
CACHE_DIR = DATA_DIR / "cache"
CONFIG_FILE = DATA_DIR / "config.json"
LOG_FILE = DATA_DIR / "mock-api.log"


def load_config() -> dict:
    cfg = dict(DEFAULT_CONFIG)
    try:
        saved = json.loads(CONFIG_FILE.read_text(encoding="utf-8"))
        cfg.update({k: v for k, v in saved.items() if k in ALLOWED_CONFIG})
    except (OSError, ValueError):
        pass
    return cfg


def save_config(cfg: dict) -> None:
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    CONFIG_FILE.write_text(json.dumps(cfg, ensure_ascii=False, indent=2), encoding="utf-8")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest().upper()


def run_process(argv, timeout=60, env=None, cwd=None):
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0) if os.name == "nt" else 0
    return subprocess.run(
        [str(x) for x in argv], capture_output=True, timeout=timeout, env=env,
        cwd=str(cwd) if cwd else None, creationflags=flags,
        encoding="utf-8", errors="replace",
    )


# ---------------------------------------------------------------- ADB -----
def find_adb() -> str:
    cfg = load_config()
    candidates = []
    if cfg.get("adb_path"):
        candidates.append(cfg["adb_path"])
    if os.environ.get("ADB_PATH"):
        candidates.append(os.environ["ADB_PATH"])
    if os.environ.get("ANDROID_HOME"):
        candidates.append(os.path.join(os.environ["ANDROID_HOME"], "platform-tools", "adb.exe"))
    candidates += [
        str(ROOT / "tools" / "adb.exe"),
        shutil.which("adb") or "",
        r"C:\Program Files (x86)\pcsuite\adb_41\adb.exe",
        r"C:\platform-tools\adb.exe",
    ]
    for c in candidates:
        if c and Path(c).is_file():
            return str(Path(c))
    raise WorkbenchError("没有找到 adb。请安装 Android platform-tools，或在「设置」里填写 adb.exe 的完整路径。")


def adb(serial, *args, timeout=60):
    cmd = [find_adb()]
    if serial:
        cmd += ["-s", serial]
    cmd += [str(a) for a in args]
    try:
        p = run_process(cmd, timeout=timeout)
    except subprocess.TimeoutExpired:
        raise WorkbenchError("ADB 命令超时：" + " ".join(str(a) for a in args[:2]))
    return p


def adb_text(p) -> str:
    return ((p.stdout or "") + ("\n" + p.stderr if p.stderr else "")).strip()


def list_devices() -> list:
    p = adb(None, "devices", "-l", timeout=15)
    if p.returncode != 0:
        raise WorkbenchError("ADB 无法运行：" + adb_text(p))
    out = []
    for line in (p.stdout or "").splitlines()[1:]:
        line = line.strip()
        if not line:
            continue
        parts = line.split()
        if len(parts) < 2:
            continue
        serial, state = parts[0], parts[1]
        item = {"serial": serial, "state": state, "model": "", "android": "", "brand": "", "product": state}
        for key, value in re.findall(r"(\w+):(\S+)", line):
            if key == "model":
                item["model"] = value
            elif key == "product":
                item["product"] = value
        if state == "device":
            q = adb(serial, "shell", "getprop ro.product.model; getprop ro.product.brand; getprop ro.build.version.release; getprop ro.build.version.sdk", timeout=12)
            vals = [x.strip() for x in (q.stdout or "").replace("\r", "").splitlines()]
            vals += [""] * (4 - len(vals))
            item.update(model=vals[0] or item["model"], brand=vals[1], android=vals[2], sdk=vals[3])
        out.append(item)
    return out


def device_packages(serial: str) -> list:
    p = adb(serial, "shell", "pm", "list", "packages", timeout=25)
    if p.returncode != 0:
        raise WorkbenchError("读取设备安装包列表失败：" + adb_text(p))
    return sorted({x[8:].strip() for x in (p.stdout or "").splitlines() if x.startswith("package:")})


def ensure_installed_result(serial, package, path, allow_uninstall=False, launch=False) -> dict:
    if not serial:
        raise WorkbenchError("请先选择一台在线设备。")
    with OP_LOCK:
        before = None
        try:
            installed = device_packages(serial)
            before = package in installed
            p = adb(serial, "install", "-r", "-d", str(path), timeout=240)
            first = adb_text(p)
            if p.returncode == 0 and "Success" in first:
                if launch:
                    adb(serial, "shell", "monkey", "-p", package, "-c", "android.intent.action.LAUNCHER", "1", timeout=20)
                return {"ok": True, "package": package, "message": "已覆盖安装" if before else "已安装", "detail": first}
            signature_conflict = any(k in first for k in ("UPDATE_INCOMPATIBLE", "INCONSISTENT_CERTIFICATES", "signatures do not match", "签名不一致"))
            if signature_conflict and allow_uninstall:
                u = adb(serial, "uninstall", package, timeout=45)
                if u.returncode != 0 or "Success" not in (u.stdout or ""):
                    return {"ok": False, "package": package, "message": "卸载旧版失败，未继续安装", "detail": adb_text(u) + "\n" + first}
                p2 = adb(serial, "install", str(path), timeout=240)
                second = adb_text(p2)
                if p2.returncode == 0 and "Success" in second:
                    if launch:
                        adb(serial, "shell", "monkey", "-p", package, "-c", "android.intent.action.LAUNCHER", "1", timeout=20)
                    return {"ok": True, "package": package, "message": "已替换为仓库签名版", "detail": second}
                return {"ok": False, "package": package, "message": "替换安装失败", "detail": second}
            hint = "。该 APK 的签名与设备现有版本不同；如确认替换，请勾选「允许替换旧签名应用」后使用扩展一键部署。" if signature_conflict else ""
            return {"ok": False, "package": package, "message": "安装失败" + hint, "detail": first}
        except subprocess.TimeoutExpired:
            raise WorkbenchError("安装超时，请检查 USB 连接后重试。")


# ------------------------------------------------------- repository -----
_CATALOG = {"data": None, "source": "", "loaded_at": 0}
_CATALOG_LOCK = threading.Lock()


def remote_candidates(path: str) -> list:
    cfg = load_config()
    repo, branch = cfg["repo"], cfg["branch"]
    direct = f"https://raw.githubusercontent.com/{repo}/{branch}/{urllib.parse.quote(path)}"
    urls = [direct]
    if cfg.get("mirror_enabled") and cfg.get("mirror_prefix"):
        urls.append(cfg["mirror_prefix"].rstrip("/") + "/" + direct)
    return urls


def fetch_bytes(url: str, timeout=12) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "NongbangshouWorkbench/" + VERSION, "Accept": "*/*"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def read_remote_text(path: str) -> str:
    errors = []
    for url in remote_candidates(path):
        try:
            return fetch_bytes(url, timeout=10).decode("utf-8")
        except Exception as e:
            errors.append(f"{url} → {e}")
    raise WorkbenchError("仓库文件读取失败：" + "；".join(errors))


def read_repo_text(path: str) -> str:
    local = ROOT / path
    if local.is_file():
        return local.read_text(encoding="utf-8")
    cached = CACHE_DIR / "repo" / path
    if cached.is_file():
        return cached.read_text(encoding="utf-8")
    text = read_remote_text(path)
    cached.parent.mkdir(parents=True, exist_ok=True)
    cached.write_text(text, encoding="utf-8")
    return text


def get_catalog(refresh=False) -> dict:
    with _CATALOG_LOCK:
        if _CATALOG["data"] is not None and not refresh:
            return _CATALOG["data"]
        remote_error = ""
        if refresh:
            try:
                data = json.loads(read_remote_text("catalog.json"))
                _CATALOG.update(data=data, source="remote", loaded_at=time.time())
                cached = CACHE_DIR / "catalog-remote.json"
                cached.parent.mkdir(parents=True, exist_ok=True)
                cached.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
                return data
            except Exception as e:
                remote_error = str(e)
        local = ROOT / "catalog.json"
        if local.is_file():
            data = json.loads(local.read_text(encoding="utf-8"))
            _CATALOG.update(data=data, source="local", loaded_at=time.time())
            return data
        cached = CACHE_DIR / "catalog-remote.json"
        if cached.is_file():
            data = json.loads(cached.read_text(encoding="utf-8"))
            _CATALOG.update(data=data, source="cache", loaded_at=time.time())
            return data
        raise WorkbenchError("找不到 catalog.json" + ("；远程刷新失败：" + remote_error if remote_error else ""))


def verify_file(path: Path, sha: str) -> None:
    if not path.is_file():
        raise WorkbenchError("文件不存在：" + str(path))
    actual = sha256_file(path)
    if actual.lower() != sha.lower():
        raise WorkbenchError(f"SHA-256 校验失败：{path.name}\n期望 {sha}\n实际 {actual}")


def ensure_artifact(entry: dict) -> Path:
    rel = entry.get("file", "")
    if not rel.startswith("artifacts/") or ".." in Path(rel).parts:
        raise WorkbenchError("清单里的产物路径不合法：" + rel)
    local = ROOT / rel
    if local.is_file():
        verify_file(local, entry["sha256"])
        return local
    cached = CACHE_DIR / rel
    cached.parent.mkdir(parents=True, exist_ok=True)
    if cached.is_file() and sha256_file(cached).lower() == entry["sha256"].lower():
        return cached
    parts = entry.get("parts") or []
    if parts:
        # 浏览器上传单文件有 25 MB 上限，大 APK 在仓库中分成若干片。
        # 每片先独立校验，再顺序拼接到缓存里的完整 APK；完整文件仍按清单总 SHA-256 校验。
        assembled = cached.with_suffix(cached.suffix + ".assembled")
        try:
            with assembled.open("wb") as out:
                for part in parts:
                    prel = part.get("file", "")
                    if not prel.startswith("artifacts/") or ".." in Path(prel).parts:
                        raise WorkbenchError("清单里的分片路径不合法：" + prel)
                    psha = str(part.get("sha256", "")).lower()
                    psize = int(part.get("size", 0) or 0)
                    if not psha:
                        raise WorkbenchError("清单里的分片缺少 SHA-256：" + prel)
                    plocal = ROOT / prel
                    pcached = CACHE_DIR / prel
                    pcached.parent.mkdir(parents=True, exist_ok=True)
                    psource = None
                    if plocal.is_file():
                        # 直接从仓库下载的工作台已带分片，校验后离线拼接，不再访问网络。
                        verify_file(plocal, psha)
                        if psize and plocal.stat().st_size != psize:
                            raise WorkbenchError(f"分片大小不符：期望 {psize}，实际 {plocal.stat().st_size}")
                        psource = plocal
                    elif pcached.is_file() and sha256_file(pcached).lower() == psha:
                        if not psize or pcached.stat().st_size == psize:
                            psource = pcached
                    if psource is None:
                        errors = []
                        for base in remote_candidates(prel):
                            tmp = pcached.with_suffix(pcached.suffix + ".part")
                            try:
                                req = urllib.request.Request(base, headers={"User-Agent": "NongbangshouWorkbench/" + VERSION})
                                with urllib.request.urlopen(req, timeout=30) as r, tmp.open("wb") as f:
                                    while True:
                                        chunk = r.read(1024 * 1024)
                                        if not chunk:
                                            break
                                        f.write(chunk)
                                verify_file(tmp, psha)
                                if psize and tmp.stat().st_size != psize:
                                    raise WorkbenchError(f"分片大小不符：期望 {psize}，实际 {tmp.stat().st_size}")
                                tmp.replace(pcached)
                                errors = []
                                break
                            except Exception as e:
                                errors.append(f"{base} → {e}")
                                try:
                                    tmp.unlink()
                                except OSError:
                                    pass
                        if errors:
                            raise WorkbenchError("分片下载失败：" + prel + "\n" + "\n".join(errors))
                        psource = pcached
                    with psource.open("rb") as src:
                        shutil.copyfileobj(src, out, 1024 * 1024)
            verify_file(assembled, entry["sha256"])
            if entry.get("size") and assembled.stat().st_size != int(entry["size"]):
                raise WorkbenchError("拼接后的 APK 大小不符，请重新下载分片")
            assembled.replace(cached)
            return cached
        finally:
            try:
                assembled.unlink()
            except OSError:
                pass
    errors = []
    for base in remote_candidates(rel):
        tmp = cached.with_suffix(cached.suffix + ".part")
        try:
            req = urllib.request.Request(base, headers={"User-Agent": "NongbangshouWorkbench/" + VERSION})
            with urllib.request.urlopen(req, timeout=30) as r, tmp.open("wb") as f:
                while True:
                    chunk = r.read(1024 * 1024)
                    if not chunk:
                        break
                    f.write(chunk)
            verify_file(tmp, entry["sha256"])
            tmp.replace(cached)
            return cached
        except Exception as e:
            errors.append(f"{base} → {e}")
            try:
                tmp.unlink()
            except OSError:
                pass
    raise WorkbenchError("产物下载失败：" + entry.get("name", rel) + "\n" + "\n".join(errors))


def find_package(package_id: str) -> dict:
    for p in get_catalog().get("packages", []):
        if p.get("id") == package_id:
            return p
    raise WorkbenchError("目录中不存在安装包：" + package_id)


# ----------------------------------------------------- mock service -----
class MockService:
    def __init__(self):
        self.proc = None
        self._log_handle = None

    def port(self) -> int:
        return int(load_config().get("mock_port", 18080))

    def healthy(self) -> bool:
        try:
            return json.loads(fetch_bytes(f"http://127.0.0.1:{self.port()}/health", timeout=1.2).decode("utf-8")).get("status") == "ok"
        except Exception:
            return False

    def start(self) -> dict:
        with OP_LOCK:
            if self.healthy():
                return {"ok": True, "message": "模拟接口已在运行", "port": self.port()}
            script = ROOT / "mock_api" / "server.py"
            if not script.is_file():
                raise WorkbenchError("找不到模拟接口脚本：mock_api/server.py")
            DATA_DIR.mkdir(parents=True, exist_ok=True)
            self._log_handle = LOG_FILE.open("ab")
            flags = getattr(subprocess, "CREATE_NO_WINDOW", 0) if os.name == "nt" else 0
            env = dict(os.environ, PYTHONIOENCODING="utf-8", PYTHONUTF8="1")
            self.proc = subprocess.Popen([sys.executable, "-u", str(script), str(self.port())], cwd=str(ROOT), stdout=self._log_handle, stderr=subprocess.STDOUT, creationflags=flags, env=env)
            for _ in range(25):
                time.sleep(0.2)
                if self.healthy():
                    return {"ok": True, "message": "模拟接口已启动", "port": self.port(), "pid": self.proc.pid}
                if self.proc.poll() is not None:
                    break
            raise WorkbenchError("模拟接口启动失败，请查看日志：" + str(LOG_FILE))

    def stop(self) -> dict:
        with OP_LOCK:
            if self.proc is not None and self.proc.poll() is None:
                self.proc.terminate()
                try:
                    self.proc.wait(timeout=4)
                except subprocess.TimeoutExpired:
                    self.proc.kill()
                self.proc = None
                return {"ok": True, "message": "模拟接口已停止"}
            return {"ok": True, "message": "没有由本工作台启动的模拟接口进程"}

    def status(self) -> dict:
        return {"running": self.healthy(), "managed": bool(self.proc is not None and self.proc.poll() is None), "port": self.port(), "log": str(LOG_FILE)}


MOCK = MockService()


def deploy_plugin(plugin_id: str, serial: str, options: dict) -> dict:
    catalog = get_catalog()
    summary = next((p for p in catalog.get("plugins", []) if p.get("id") == plugin_id), None)
    if not summary:
        raise WorkbenchError("目录中不存在扩展：" + plugin_id)
    manifest = json.loads(read_repo_text(summary["manifest"]))
    artifacts = manifest.get("artifacts", [])
    if any(a.get("uninstall_first") for a in artifacts) and not options.get("allow_replace"):
        raise WorkbenchError("该扩展包含可能需要卸载重装的安装包（如旧签名冲突）。若是首次从厂商原签名覆盖，请先确认已备份数据并勾选「允许替换旧签名应用」；若设备已是同签名扩展版，安装器会先尝试直接覆盖保留数据。请勾选后再部署。")
    if not serial:
        raise WorkbenchError("请先选择一台在线设备。")
    devices = list_devices()
    if not any(d["serial"] == serial and d["state"] == "device" for d in devices):
        raise WorkbenchError("设备不在线：" + serial)
    steps = []

    def step(name, fn):
        try:
            detail = fn()
            steps.append({"name": name, "ok": True, "detail": detail or "完成"})
            return True
        except Exception as e:
            steps.append({"name": name, "ok": False, "detail": str(e)})
            return False

    if options.get("start_mock", True):
        step("启动模拟第三方接口", lambda: MOCK.start()["message"] + f"（端口 {MOCK.port()}）")
    for a in artifacts:
        def install(a=a):
            path = ensure_artifact(a)
            r = ensure_installed_result(serial, a["package"], path, allow_uninstall=bool(options.get("allow_replace")), launch=False)
            if not r["ok"]:
                raise WorkbenchError(r["message"] + "\n" + r.get("detail", ""))
            return f"{r['message']}：{a['package']} {a.get('version', '')}"
        if not step("安装 " + a.get("name", a["package"]), install):
            return {"ok": False, "steps": steps, "message": "部署中断：请查看失败的步骤。"}
    if options.get("start_mock", True) and options.get("adb_reverse", True):
        def rev():
            p = adb(serial, "reverse", f"tcp:{MOCK.port()}", f"tcp:{MOCK.port()}", timeout=15)
            if p.returncode != 0:
                raise WorkbenchError(adb_text(p))
            return f"设备 tcp:{MOCK.port()} → 本机 tcp:{MOCK.port()}；App 默认接口地址可直接取数"
        step("建立 USB 反向代理", rev)
    for a in artifacts:
        if a.get("launch"):
            step("启动 " + a.get("name", a["package"]), lambda a=a: adb(serial, "shell", "monkey", "-p", a["package"], "-c", "android.intent.action.LAUNCHER", "1", timeout=20) and "已发送启动请求")
    ok = all(s["ok"] for s in steps)
    return {"ok": ok, "steps": steps, "message": "扩展部署完成" if ok else "应用已安装，但有收尾步骤失败，请查看日志。"}


# ------------------------------------------------------------ HTTP ------
class Handler(BaseHTTPRequestHandler):
    server_version = "NongbangshouWorkbench/" + VERSION

    def log_message(self, fmt, *args):
        if os.environ.get("NB_WORKBENCH_VERBOSE"):
            super().log_message(fmt, *args)

    def send_json(self, status, obj):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def read_json(self):
        n = int(self.headers.get("Content-Length", "0") or 0)
        if n > 1024 * 1024:
            raise WorkbenchError("请求体过大")
        if n == 0:
            return {}
        try:
            return json.loads(self.rfile.read(n).decode("utf-8"))
        except ValueError:
            raise WorkbenchError("请求 JSON 格式错误")

    def do_GET(self):
        try:
            u = urllib.parse.urlparse(self.path)
            q = urllib.parse.parse_qs(u.query)
            if u.path in ("/", "/index.html"):
                return self.serve_file(WEB / "index.html", "text/html; charset=utf-8")
            if u.path == "/app.js":
                return self.serve_file(WEB / "app.js", "application/javascript; charset=utf-8")
            if u.path == "/style.css":
                return self.serve_file(WEB / "style.css", "text/css; charset=utf-8")
            if u.path == "/api/status":
                try:
                    adb_path = find_adb()
                    adb_ok = True
                except WorkbenchError:
                    adb_path, adb_ok = "", False
                return self.send_json(200, {"ok": True, "version": VERSION, "adb": {"available": adb_ok, "path": adb_path}, "mock": MOCK.status(), "config": load_config(), "data_dir": str(DATA_DIR)})
            if u.path == "/api/catalog":
                refresh = q.get("refresh", ["0"])[0] == "1"
                try:
                    data = get_catalog(refresh)
                    return self.send_json(200, {"ok": True, "catalog": data, "source": _CATALOG["source"]})
                except Exception as first:
                    if refresh:
                        data = get_catalog(False)
                        return self.send_json(200, {"ok": True, "catalog": data, "source": _CATALOG["source"], "warning": str(first)})
                    raise first
            if u.path == "/api/devices":
                return self.send_json(200, {"ok": True, "devices": list_devices()})
            if u.path == "/api/device-packages":
                return self.send_json(200, {"ok": True, "packages": device_packages(q.get("serial", [""])[0])})
            if u.path.startswith("/api/plugins/") and u.path.endswith("/manifest"):
                pid = u.path.split("/")[3]
                plugin = next((x for x in get_catalog().get("plugins", []) if x.get("id") == pid), None)
                if not plugin:
                    raise WorkbenchError("未知扩展：" + pid)
                return self.send_json(200, {"ok": True, "manifest": json.loads(read_repo_text(plugin["manifest"]))})
            if u.path == "/api/mock/log":
                tail = LOG_FILE.read_text(encoding="utf-8", errors="replace")[-12000:] if LOG_FILE.is_file() else "暂无日志"
                return self.send_json(200, {"ok": True, "log": tail})
            return self.send_json(404, {"ok": False, "error": "接口不存在"})
        except Exception as e:
            return self.send_json(400, {"ok": False, "error": str(e)})

    def do_POST(self):
        try:
            u = urllib.parse.urlparse(self.path)
            b = self.read_json()
            if u.path == "/api/config":
                cfg = load_config()
                for k, v in b.items():
                    if k in ALLOWED_CONFIG:
                        if k == "mock_port":
                            v = int(v)
                            if not 1 <= v <= 65535:
                                raise WorkbenchError("端口号必须在 1–65535 之间")
                        if k in ("repo", "branch") and not str(v).strip():
                            raise WorkbenchError("仓库和分支不能为空")
                        cfg[k] = v.strip() if isinstance(v, str) and k in ("repo", "branch") else v
                save_config(cfg)
                return self.send_json(200, {"ok": True, "config": cfg, "message": "设置已保存"})
            if u.path == "/api/install":
                item = find_package(b.get("id", ""))
                if item.get("uninstall_first") and not b.get("allow_replace"):
                    raise WorkbenchError("该安装包可能替换旧签名应用，请勾选允许替换或使用插件一键部署。")
                path = ensure_artifact(item)
                return self.send_json(200, ensure_installed_result(b.get("serial", ""), item["package"], path, bool(b.get("allow_replace")), bool(b.get("launch"))))
            if u.path == "/api/uninstall":
                p = adb(b.get("serial", ""), "uninstall", b.get("package", ""), timeout=45)
                txt = adb_text(p)
                return self.send_json(200, {"ok": p.returncode == 0 and "Success" in txt, "message": txt})
            if u.path == "/api/launch":
                p = adb(b.get("serial", ""), "shell", "monkey", "-p", b.get("package", ""), "-c", "android.intent.action.LAUNCHER", "1", timeout=20)
                return self.send_json(200, {"ok": p.returncode == 0, "message": adb_text(p)})
            if u.path == "/api/mock/start":
                return self.send_json(200, MOCK.start())
            if u.path == "/api/mock/stop":
                return self.send_json(200, MOCK.stop())
            if u.path.startswith("/api/plugins/") and u.path.endswith("/deploy"):
                pid = u.path.split("/")[3]
                return self.send_json(200, deploy_plugin(pid, b.get("serial", ""), b))
            return self.send_json(404, {"ok": False, "error": "接口不存在"})
        except Exception as e:
            return self.send_json(400, {"ok": False, "error": str(e)})

    def serve_file(self, path: Path, ctype: str):
        if not path.is_file():
            return self.send_json(404, {"ok": False, "error": "缺少静态资源：" + path.name})
        data = path.read_bytes()
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-cache")
        self.end_headers()
        self.wfile.write(data)


def main():
    parser = argparse.ArgumentParser(description="农帮首安装包工作台")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--open", action="store_true", help="启动后打开默认浏览器")
    parser.add_argument("--version", action="store_true")
    args = parser.parse_args()
    if args.version:
        print(VERSION)
        return
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    url = f"http://{args.host}:{args.port}/"
    print("农帮首安装包工作台 v" + VERSION)
    print("打开：" + url)
    print("数据目录：" + str(DATA_DIR))
    if args.open:
        threading.Timer(0.6, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n收到退出信号")
    finally:
        server.server_close()
        MOCK.stop()


if __name__ == "__main__":
    main()
