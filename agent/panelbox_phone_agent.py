#!/usr/bin/env python3
"""PanelBox phone agent — run in Termux on the same phone as the PanelBox app.

No psutil, no pip installs: Python standard library only, reading /proc and
/sys directly (Android is Linux underneath). Binds to 127.0.0.1 only, so the
panel talks to itself and nothing leaves the phone.

    python panelbox_phone_agent.py

It prints address, port and token. In PanelBox tap the gear and enter:
address 127.0.0.1, port 8765, and the token printed here.

Optional: install termux-api (pkg install termux-api + the Termux:API app)
for battery percentage. Without it, battery is simply omitted.

Shortcuts: ~/.panelbox-phone.json  {"shortcuts": [{"id": "x", "label": "X",
"icon": "▣", "cmd": "shell command"}]}  — the app can only trigger IDs
listed there, never arbitrary commands.
"""
import hmac
import json
import os
import secrets
import shutil
import socket
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = 8765
HOME = os.path.expanduser("~")
TOKEN_PATH = os.path.join(HOME, ".panelbox-phone-token")
CFG_PATH = os.path.join(HOME, ".panelbox-phone.json")
STATE = {}
LOCK = threading.Lock()


def put(key, value):
    with LOCK:
        STATE[key] = value


def load_token():
    try:
        with open(TOKEN_PATH) as f:
            t = f.read().strip()
            if len(t) >= 8:
                return t
    except Exception:
        pass
    t = secrets.token_hex(4)
    try:
        with open(TOKEN_PATH, "w") as f:
            f.write(t)
        os.chmod(TOKEN_PATH, 0o600)
    except Exception:
        pass
    return t


TOKEN = load_token()


def load_shortcuts():
    try:
        with open(CFG_PATH) as f:
            return json.load(f).get("shortcuts", [])
    except Exception:
        return []


# ----------------------------------------------------------------- /proc reads
def cpu_times():
    with open("/proc/stat") as f:
        parts = f.readline().split()[1:]
    vals = [int(x) for x in parts]
    idle = vals[3] + (vals[4] if len(vals) > 4 else 0)
    return idle, sum(vals)


def cpu_temp():
    best = 0
    base = "/sys/class/thermal"
    try:
        for name in os.listdir(base):
            if not name.startswith("thermal_zone"):
                continue
            try:
                with open(os.path.join(base, name, "temp")) as f:
                    v = int(f.read().strip())
                if v > 1000:
                    v //= 1000
                if 0 < v < 120:
                    best = max(best, v)
            except Exception:
                pass
    except Exception:
        pass
    return best


def mem_info():
    info = {}
    with open("/proc/meminfo") as f:
        for line in f:
            k, _, rest = line.partition(":")
            info[k] = int(rest.split()[0])  # kB
    total = info.get("MemTotal", 0)
    avail = info.get("MemAvailable", info.get("MemFree", 0))
    used = total - avail
    pct = round(used * 100 / total) if total else 0
    return {"pct": pct, "usedGb": round(used / 1048576, 1),
            "totalGb": round(total / 1048576, 1)}


def net_totals():
    rx = tx = 0
    with open("/proc/net/dev") as f:
        lines = f.readlines()[2:]
    for line in lines:
        iface, _, rest = line.partition(":")
        if iface.strip() == "lo":
            continue
        cols = rest.split()
        rx += int(cols[0])
        tx += int(cols[8])
    return rx, tx


def disk_info():
    for path in ("/sdcard", HOME, "/"):
        try:
            st = os.statvfs(path)
            total = st.f_blocks * st.f_frsize
            free = st.f_bavail * st.f_frsize
            if total > 0:
                return {"pct": round((total - free) * 100 / total)}
        except Exception:
            pass
    return {"pct": 0}


def battery():
    # Direct sysfs first (works on some phones), then termux-api.
    for base in ("/sys/class/power_supply/battery",):
        try:
            with open(os.path.join(base, "capacity")) as f:
                return int(f.read().strip())
        except Exception:
            pass
    if shutil.which("termux-battery-status"):
        try:
            out = subprocess.run(["termux-battery-status"], timeout=5,
                                 capture_output=True, text=True).stdout
            return int(json.loads(out)["percentage"])
        except Exception:
            pass
    return None


def cpu_freq_pct():
    """Android locks /proc/stat and loadavg; cpufreq sysfs stays open.
    Percent = current clock / max clock, averaged over cores."""
    import glob
    ratios = []
    for cur_path in sorted(glob.glob(
            "/sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq")):
        try:
            with open(cur_path) as f:
                cur = int(f.read().strip())
            with open(cur_path.replace("scaling_cur_freq",
                                       "scaling_max_freq")) as f:
                mx = int(f.read().strip())
            if mx > 0:
                ratios.append(cur * 100.0 / mx)
        except Exception:
            continue
    if not ratios:
        raise OSError("cpufreq unavailable")
    return round(sum(ratios) / len(ratios), 1)


def loadavg_pct():
    with open("/proc/loadavg") as f:
        load1 = float(f.read().split()[0])
    cores = os.cpu_count() or 1
    return min(100, round(load1 * 100 / cores))


def stats_loop():
    last_cpu = None
    last_net = None
    tick = 0
    while True:
        # Each metric guarded alone: Android locks some /proc doors
        # (stat, net/dev) — one locked door must not blank the panel.
        try:
            idle, total = cpu_times()
            pct = 0
            if last_cpu:
                d_idle, d_total = idle - last_cpu[0], total - last_cpu[1]
                if d_total > 0:
                    pct = round((1 - d_idle / d_total) * 100)
            last_cpu = (idle, total)
            put("cpu", {"pct": pct, "temp": cpu_temp()})
        except Exception:
            try:
                put("cpu", {"pct": loadavg_pct(), "temp": cpu_temp()})
            except Exception:
                try:
                    put("cpu", {"pct": cpu_freq_pct(), "temp": cpu_temp()})
                except Exception:
                    pass
        try:
            put("ram", mem_info())
        except Exception:
            pass
        try:
            rx, tx = net_totals()
            now = time.time()
            down = up = 0.0
            if last_net:
                dt = max(now - last_net[0], 0.001)
                down = max(rx - last_net[1], 0) / dt / 1e6
                up = max(tx - last_net[2], 0) / dt / 1e6
            last_net = (now, rx, tx)
            put("net", {"downMBps": round(down, 2), "upMBps": round(up, 2)})
        except Exception:
            put("net", {"downMBps": 0, "upMBps": 0})
        if tick % 5 == 0:
            try:
                put("disk", disk_info())
            except Exception:
                pass
        if tick % 15 == 0:
            b = battery()
            if b is not None:
                put("battery", {"pct": b})
        tick += 1
        time.sleep(1)


# --------------------------------------------------------------------- actions
def run_shortcut(sid):
    for s in load_shortcuts():
        if s.get("id") == sid and s.get("cmd"):
            subprocess.Popen(s["cmd"], shell=True,
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            return
    raise ValueError("unknown shortcut")


def do_action(body):
    kind = body.get("type")
    if kind == "shortcut":
        run_shortcut(body.get("id"))
    elif kind == "media":
        cmd = body.get("cmd")
        if cmd in ("volup", "voldown", "mute") and shutil.which("termux-volume"):
            # Best-effort only; needs termux-api. Silent if unavailable.
            subprocess.Popen(["termux-volume", "music",
                              "up" if cmd == "volup" else "down"],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        # playpause/next/prev belong to the phone's own media session;
        # Perch already owns that door.
    elif kind == "openurl":
        url = body.get("url", "")
        if not url.startswith(("https://", "http://")):
            raise ValueError("only http(s) links")
        if shutil.which("termux-open-url"):
            subprocess.Popen(["termux-open-url", url],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    else:
        raise ValueError("unknown action")


# ------------------------------------------------------------------------ HTTP
class Handler(BaseHTTPRequestHandler):
    server_version = "PanelBoxPhone"

    def log_message(self, *args):
        pass

    def _json(self, code, obj):
        data = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _authed(self):
        got = self.headers.get("X-Token", "").encode("utf-8")
        return hmac.compare_digest(got, TOKEN.encode("utf-8"))

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/api/ping":
            return self._json(200, {"ok": True, "app": "panelbox-phone"})
        if not self._authed():
            return self._json(401, {"error": "token"})
        if path == "/api/state":
            with LOCK:
                state = dict(STATE)
            state["time"] = int(time.time())
            state["host"] = socket.gethostname()
            state["os"] = "Android (Termux)"
            state["shortcuts"] = [
                {"id": s["id"], "label": s.get("label", s["id"]),
                 "icon": s.get("icon", "▣")} for s in load_shortcuts()]
            return self._json(200, state)
        self._json(404, {"error": "not found"})

    def do_POST(self):
        if not self._authed():
            return self._json(401, {"error": "token"})
        if self.path.split("?")[0] != "/api/action":
            return self._json(404, {"error": "not found"})
        try:
            n = int(self.headers.get("Content-Length", "0") or 0)
            if n > 4096:
                return self._json(413, {"error": "too large"})
            do_action(json.loads(self.rfile.read(n) or b"{}"))
        except Exception as e:
            return self._json(400, {"error": str(e)})
        self._json(200, {"ok": True})


def main():
    threading.Thread(target=stats_loop, daemon=True).start()
    print("\nPanelBox phone agent running (this phone, Termux)")
    print("  Address : 127.0.0.1")
    print("  Port    : %d" % PORT)
    print("  Token   : %s" % TOKEN)
    print("  In PanelBox tap the gear and enter those three.\n")
    try:
        ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
