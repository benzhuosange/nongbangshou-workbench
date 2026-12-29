#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Local stand-in for the third-party API, for end-to-end testing on the PC.

  POST /api/tag   {"epc": "6180000000010510", "device": "...", "timestamp": 1766...}
  -> 200 {"code":0,"message":"ok","data":{"title":...,"qr":...,"printTime":"YYYY-MM-DD HH:MM:SS",
                                         "fields":[{"label":...,"value":...}, ...]}}
  GET  /health -> {"status":"ok"}
  GET  /api/logs -> recent request log (for debugging)

Run:  python server.py [port]         (default 18080)
Env:  MOCK_TOKEN=...   require "Authorization: Bearer ..." when set.
"""
import json
import os
import sys
import threading
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else int(os.environ.get("MOCK_PORT", "18080"))
EXPECTED_TOKEN = os.environ.get("MOCK_TOKEN", "").strip()
LOG_PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "requests.log")
LOG_LOCK = threading.Lock()
MEM_LOG = []


def log(line):
    stamp = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    text = "[%s] %s" % (stamp, line)
    print(text, flush=True)
    try:
        with LOG_LOCK, open(LOG_PATH, "a", encoding="utf-8") as f:
            f.write(text + "\n")
    except Exception:
        pass
    with LOG_LOCK:
        MEM_LOG.append(text)
        del MEM_LOG[:-100]


def make_data(epc):
    tail = epc[-6:] if len(epc) > 6 else epc
    # Demo business rule: the title is selected by the field 标签类型 (红脏 / 白脏).
    # A deterministic rule is used here so different EPCs demonstrate both titles;
    # the real third-party API will supply the actual field value.
    label_type = "红脏" if int(epc[-1], 16) % 2 == 1 else "白脏"
    now = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    trace_url = "https://trace.example.com/tag/" + epc
    return {
        "title": label_type + "标签",
        "qr": trace_url,
        "printTime": now,
        "fields": [
            {"label": "标签类型", "value": label_type},
            {"label": "打印时间", "value": now},
            {"label": "客户名", "value": "示例客户（模拟）"},
            {"label": "耳标号", "value": epc},
            {"label": "溯源二维码", "value": trace_url},
            {"label": "电话号码", "value": "13800001234"},
        ],
    }


class Handler(BaseHTTPRequestHandler):
    server_version = "MockThirdParty/1.0"
    protocol_version = "HTTP/1.1"

    def _send(self, status, obj):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(body)
        return body

    def _read_body(self):
        try:
            n = int(self.headers.get("Content-Length") or "0")
        except ValueError:
            n = 0
        n = max(0, min(n, 1024 * 1024))
        return self.rfile.read(n)

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        if path == "/health":
            self._send(200, {"status": "ok", "time": datetime.now().isoformat(timespec="seconds")})
        elif path == "/api/logs":
            with LOG_LOCK:
                self._send(200, {"logs": list(MEM_LOG)})
        else:
            log("GET %s -> 404" % self.path)
            self._send(404, {"code": 404, "message": "not found"})

    def do_POST(self):
        path = self.path.split("?", 1)[0]
        raw = self._read_body()
        client = self.client_address[0]
        if path != "/api/tag":
            log("POST %s from %s -> 404" % (self.path, client))
            self._send(404, {"code": 404, "message": "not found"})
            return

        if EXPECTED_TOKEN:
            auth = self.headers.get("Authorization", "")
            if auth != "Bearer " + EXPECTED_TOKEN:
                log("POST /api/tag from %s -> 401 bad token (%s)" % (client, auth[:24]))
                self._send(401, {"code": 401, "message": "unauthorized"})
                return

        try:
            req = json.loads(raw.decode("utf-8"))
        except Exception:
            log("POST /api/tag from %s -> 400 bad json: %r" % (client, raw[:200]))
            self._send(400, {"code": 400, "message": "invalid json"})
            return
        if not isinstance(req, dict):
            self._send(400, {"code": 400, "message": "body must be an object"})
            return
        epc = str(req.get("epc") or "").strip().upper()
        if not epc:
            log("POST /api/tag from %s -> 400 missing epc: %r" % (client, req))
            self._send(400, {"code": 400, "message": "missing epc"})
            return

        data = make_data(epc)
        resp = {"code": 0, "message": "ok", "data": data}
        body = json.dumps(resp, ensure_ascii=False)
        log("POST /api/tag from %s epc=%s device=%s -> 200 %s" %
            (client, epc, req.get("device", ""), body))
        self._send(200, resp)

    def log_message(self, fmt, *args):
        pass


class Server(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True


if __name__ == "__main__":
    log("mock third-party API listening on http://0.0.0.0:%d  (POST /api/tag, GET /health)" % PORT)
    if EXPECTED_TOKEN:
        log("Bearer token required")
    try:
        Server(("0.0.0.0", PORT), Handler).serve_forever()
    except KeyboardInterrupt:
        log("stopped")
