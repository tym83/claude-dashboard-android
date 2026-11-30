#!/usr/bin/env python3
"""Replays recorded dashboard responses so the app can be photographed on an emulator.

The fixture was recorded from a demo dashboard (public projects, a demo aeman
board) through the phone listener. Only the endpoints the app touches are served.
"""
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = Path(__file__).parent / "fixture"
RESPONSES = json.loads((HERE / "responses.json").read_text())
INDEX = (HERE / "index.html").read_bytes()
EVENT = {"id": 2, "ts": 0, "project": "project_kuberoot", "title": "kuberoot и kubepkg",
         "session": "", "text": "Следующая статья серии посвящена edge. До публикации осталось четыре шага: "
                               "дособрать полевую матрицу, повторить проверку исправлений, закрыть пробел в тексте и опубликовать."}
state = {"events_calls": 0}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        sys.stderr.write("%s %s\n" % (self.command, self.path))

    def send(self, body, ctype="application/json; charset=utf-8", code=200):
        data = body if isinstance(body, bytes) else json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        path, _, query = self.path.partition("?")
        if path in ("/", "/index.html"):
            return self.send(INDEX, "text/html; charset=utf-8")
        if path == "/api/events":
            state["events_calls"] += 1
            # The first poll sets the app's baseline, the next one brings a fresh answer.
            return self.send({"events": [], "last": 1} if state["events_calls"] == 1 else {"events": [EVENT], "last": 2})
        m = re.fullmatch(r"/api/sessions/([0-9a-f-]+)/log", path)
        if m and path in RESPONSES:
            log = RESPONSES[path]
            return self.send(log if "after=-1" in query else dict(log, messages=[], truncated=False))
        if path in RESPONSES:
            return self.send(RESPONSES[path])
        self.send({"error": "not found"}, code=404)

    def do_POST(self):
        path = self.path.split("?")[0]
        self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if path == "/api/pair":
            return self.send({"token": "demo-token"})
        if path.startswith("/api/focus"):
            return self.send(RESPONSES["/api/focus"])
        m = re.fullmatch(r"/api/projects/([\w-]+)/\w+", path)
        if m and f"/api/projects/{m.group(1)}" in RESPONSES:
            return self.send(RESPONSES[f"/api/projects/{m.group(1)}"])
        self.send({"ok": True})


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 7761), Handler).serve_forever()
