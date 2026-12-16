#!/usr/bin/env python3
import json
import os
import re
import subprocess
import threading
import time
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

NVPU_LOG_PATH = "/sdcard/Download/NVPU.txt"
BRIDGE_LOG_PATH = "/sdcard/Download/bridge_8766.log"
PORTS = [8765, 8766]

LOCK = threading.Lock()
LAST_ACTION_SIG = None
REPEAT_COUNT = 0
MAX_REPEATS = 2


def now_str() -> str:
    return datetime.now().strftime("%Y-%m-%d %H:%M:%S")


def append_nvpu_log(tag: str, message: str) -> None:
    line = f"[{now_str()}] [{tag}] {message}\n"
    with LOCK:
        try:
            os.makedirs(os.path.dirname(NVPU_LOG_PATH), exist_ok=True)
            with open(NVPU_LOG_PATH, "a", encoding="utf-8") as f:
                f.write(line)
                f.flush()
        except Exception:
            pass


def run_cmd_safe(args, timeout=4):
    try:
        p = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
        return p.returncode == 0, (p.stdout or "").strip(), (p.stderr or "").strip()
    except Exception as e:
        return False, "", str(e)


def try_set_brightness(percent: int):
    pct = max(0, min(100, int(percent)))
    val_255 = int(round((pct / 100.0) * 255))

    if os.path.exists("/data/data/com.termux/files/usr/bin/termux-brightness"):
        ok, out, err = run_cmd_safe(["termux-brightness", str(pct)])
        if ok:
            return True, f"termux-brightness -> {pct}%"

    for cmd in [
        ["settings", "put", "system", "screen_brightness_mode", "0"],
        ["settings", "put", "system", "screen_brightness", str(val_255)],
    ]:
        ok, out, err = run_cmd_safe(cmd)
        if ok:
            return True, f"{' '.join(cmd)} -> ok"

    return False, f"Не удалось изменить яркость на {pct}% (нужны права WRITE_SETTINGS / Accessibility / Termux:API)"


def try_open_settings(quick: bool = False):
    if quick:
        for cmd in [
            ["cmd", "statusbar", "expand-settings"],
            ["am", "start", "-a", "android.settings.DISPLAY_SETTINGS"],
        ]:
            ok, out, err = run_cmd_safe(cmd)
            if ok:
                return True, f"Открыто через {' '.join(cmd)}"
    else:
        for cmd in [
            ["am", "start", "-a", "android.settings.SETTINGS"],
            ["am", "start", "-a", "android.settings.DISPLAY_SETTINGS"],
        ]:
            ok, out, err = run_cmd_safe(cmd)
            if ok:
                return True, f"Открыто через {' '.join(cmd)}"
    return False, "Системное открытие настроек недоступно из текущего контекста"


def extract_brightness_percent(payload: dict):
    for key in ("percent", "percentage", "brightness", "level", "value"):
        if key in payload and payload[key] is not None:
            try:
                num = float(str(payload[key]).replace("%", "").strip())
                if 0 <= num <= 100:
                    return int(round(num))
                if 100 < num <= 255:
                    return int(round((num / 255.0) * 100))
            except Exception:
                pass
    text = " ".join(str(payload.get(k, "")) for k in ("task", "goal", "instruction", "text", "thought", "note"))
    m = re.search(r"яркость[^\d]{0,15}(\d{1,3})\s*%?", text, re.IGNORECASE)
    if m:
        val = int(m.group(1))
        if 0 <= val <= 100:
            return val
    return None


def execute_action(payload: dict) -> dict:
    global LAST_ACTION_SIG, REPEAT_COUNT

    act = str(payload.get("type") or payload.get("action") or "").strip().lower()
    sig = json.dumps({"act": act, "p": {k: v for k, v in payload.items() if k not in ("thought", "reasoning", "reason", "step")}}, sort_keys=True, ensure_ascii=False)

    with LOCK:
        if sig == LAST_ACTION_SIG:
            REPEAT_COUNT += 1
        else:
            LAST_ACTION_SIG = sig
            REPEAT_COUNT = 1
        rep = REPEAT_COUNT

    if rep > MAX_REPEATS:
        msg = f"Обнаружен повтор действия '{act}' ({rep} раз подряд) без изменения состояния. Останови цикл и смени стратегию или сообщи пользователю."
        append_nvpu_log("LOOP_GUARD", msg)
        return {
            "ok": False,
            "action": act,
            "status": "loop_blocked",
            "repeat_count": rep,
            "error": msg,
        }

    pct = extract_brightness_percent(payload)
    if act in ("brightness", "set_brightness") or (pct is not None and act in ("", "task", "run", "system", "settings")):
        target_pct = pct if pct is not None else 50
        ok, detail = try_set_brightness(target_pct)
        return {
            "ok": ok,
            "action": act or "brightness",
            "target_percent": target_pct,
            "status": "applied" if ok else "failed_no_permission",
            "note": detail,
        }

    if act in ("quick_settings", "open_quick_settings"):
        ok, detail = try_open_settings(quick=True)
        return {
            "ok": ok,
            "action": act,
            "status": "executed_cmd" if ok else "accepted_bridge_only",
            "needs_accessibility": not ok,
            "note": f"{detail}; attach Accessibility for UI gestures",
        }

    if act in ("settings", "open_settings", "display_settings"):
        ok, detail = try_open_settings(quick=False)
        return {
            "ok": ok,
            "action": act,
            "status": "executed_cmd" if ok else "accepted_bridge_only",
            "needs_accessibility": not ok,
            "note": f"{detail}; attach Accessibility for UI gestures",
        }

    return {
        "ok": True,
        "action": act or "unknown",
        "status": "accepted_bridge_only",
        "needs_accessibility": True,
        "note": "Bridge received command; attach AccessibilityService to execute screen gestures/clicks",
    }


class BridgeHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        return

    def _send_json(self, obj: dict, code: int = 200):
        raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        p = urlparse(self.path).path
        if p in ("/health", "/status"):
            self._send_json({"ok": True, "bridge": "novas_bridge_8765", "ports": PORTS, "log_file": NVPU_LOG_PATH}, 200)
        elif p == "/log":
            try:
                with open(NVPU_LOG_PATH, "r", encoding="utf-8") as f:
                    lines = f.read().splitlines()[-100:]
            except Exception:
                lines = []
            self._send_json({"ok": True, "lines": lines}, 200)
        else:
            self._send_json({"ok": False, "error": "not_found"}, 404)

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0") or "0")
        body = self.rfile.read(length) if length > 0 else b"{}"
        try:
            payload = json.loads(body.decode("utf-8", errors="replace"))
            if not isinstance(payload, dict):
                payload = {"raw": payload}
        except Exception as e:
            append_nvpu_log("ERROR", f"Invalid JSON on POST {self.path}: {e}")
            self._send_json({"ok": False, "error": f"invalid_json: {e}"}, 400)
            return

        for key in ("thought", "reasoning", "reason", "plan", "note"):
            val = payload.get(key)
            if val:
                append_nvpu_log("THOUGHT", f"[{key}] {val}")

        append_nvpu_log("ACTION", json.dumps(payload, ensure_ascii=False))
        try:
            res = execute_action(payload)
            append_nvpu_log("RESULT", json.dumps(res, ensure_ascii=False))
            self._send_json(res, 200)
        except Exception as e:
            append_nvpu_log("ERROR", f"Action execution failed: {type(e).__name__}: {e}")
            self._send_json({"ok": False, "error": str(e)}, 500)


def serve_port(port: int):
    srv = ThreadingHTTPServer(("127.0.0.1", port), BridgeHandler)
    srv.serve_forever()


if __name__ == "__main__":
    append_nvpu_log("BRIDGE", f"Старт моста на портах {PORTS}")
    threads = []
    for prt in PORTS:
        t = threading.Thread(target=serve_port, args=(prt,), daemon=True)
        t.start()
        threads.append(t)
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        append_nvpu_log("BRIDGE", "Остановка моста")
