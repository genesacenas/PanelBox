#!/usr/bin/env python3
"""
PanelBox desktop agent (Windows, Linux, macOS).

Serves live PC stats to the PanelBox Android app and runs the buttons you press on the phone.
No cloud, no account. Plain HTTP on your LAN (or on USB with --usb), protected by a token.

    pip install psutil
    python panelbox_agent.py            # Wi-Fi: phone and PC on the same network
    python panelbox_agent.py --usb      # USB: binds to 127.0.0.1 and runs `adb reverse`

Config (created on first run): ~/.panelbox/config.json
The phone can only trigger shortcut IDs defined in that file, never arbitrary commands.
"""
import calendar
import hmac
import json
import os
import platform
import re
import secrets
import shutil
import socket
import subprocess
import sys
import threading
import time
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

try:
    import psutil
except ImportError:  # the agent still runs, but stats are limited
    psutil = None

OS = platform.system()  # "Windows", "Linux", "Darwin"
HOME = os.path.expanduser("~")
CFG_DIR = os.path.join(HOME, ".panelbox")
CFG_PATH = os.path.join(CFG_DIR, "config.json")
NOWIN = 0x08000000 if OS == "Windows" else 0  # CREATE_NO_WINDOW

DEFAULT_SHORTCUTS = [
    {"id": "calc", "label": "Calculator", "icon": "\U0001F9EE", "type": "cmd",
     "value": {"Windows": "calc", "Linux": "gnome-calculator", "Darwin": "open -a Calculator"}},
    {"id": "files", "label": "Files", "icon": "\U0001F4C1", "type": "cmd",
     "value": {"Windows": "explorer .", "Linux": "xdg-open .", "Darwin": "open ."}},
    {"id": "lock", "label": "Lock", "icon": "\U0001F512", "type": "cmd",
     "value": {"Windows": "rundll32.exe user32.dll,LockWorkStation",
               "Linux": "loginctl lock-session", "Darwin": "pmset displaysleepnow"}},
    {"id": "claude", "label": "Claude", "icon": "\u2733", "type": "url", "value": "https://claude.ai"},
    {"id": "chatgpt", "label": "ChatGPT", "icon": "\u25CE", "type": "url", "value": "https://chatgpt.com"},
    {"id": "gemini", "label": "Gemini", "icon": "\u2726", "type": "url", "value": "https://gemini.google.com"},
    # "keys" needs: pip install pyautogui   (use key names like ctrl, shift, alt, win, f5)
    {"id": "taskmgr", "label": "Task Mgr", "icon": "\U0001F4CA", "type": "keys", "value": "ctrl+shift+esc"},
]

CONFIG = {}
STATE = {"host": socket.gethostname(), "os": OS}
LOCK = threading.Lock()


# --------------------------------------------------------------------------- helpers

def run(cmd, timeout=3):
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, creationflags=NOWIN)
        return r.stdout.strip()
    except Exception:
        return ""


def load_config():
    os.makedirs(CFG_DIR, exist_ok=True)
    cfg = {}
    if os.path.exists(CFG_PATH):
        try:
            with open(CFG_PATH, "r", encoding="utf-8") as f:
                cfg = json.load(f)
        except ValueError:
            print("config.json is not valid JSON, using defaults for this run")
    changed = False
    if not cfg.get("token"):
        cfg["token"] = secrets.token_urlsafe(12)
        changed = True
    if "port" not in cfg:
        cfg["port"] = 8765
        changed = True
    if "shortcuts" not in cfg:
        cfg["shortcuts"] = DEFAULT_SHORTCUTS
        changed = True
    if changed:
        with open(CFG_PATH, "w", encoding="utf-8") as f:
            json.dump(cfg, f, indent=2, ensure_ascii=False)
    return cfg


def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


def put(key, value):
    with LOCK:
        STATE[key] = value


# --------------------------------------------------------------------------- system stats

def cpu_temp():
    try:
        temps = psutil.sensors_temperatures()
    except Exception:
        return 0
    for name in ("coretemp", "k10temp", "cpu_thermal", "cpu-thermal", "acpitz"):
        if temps.get(name):
            return round(temps[name][0].current)
    return 0


def stats_loop():
    if psutil is None:
        put("cpu", {"pct": 0, "temp": 0})
        return
    psutil.cpu_percent(None)
    last = None
    root = os.path.abspath(os.sep)
    while True:
        time.sleep(1)
        try:
            vm = psutil.virtual_memory()
            nio = psutil.net_io_counters()
            now = time.time()
            down = up = 0.0
            if last:
                dt = max(now - last[0], 0.001)
                down = max(nio.bytes_recv - last[1], 0) / dt / 1e6
                up = max(nio.bytes_sent - last[2], 0) / dt / 1e6
            last = (now, nio.bytes_recv, nio.bytes_sent)
            put("cpu", {"pct": round(psutil.cpu_percent(None)), "temp": cpu_temp()})
            put("ram", {"pct": round(vm.percent), "usedGb": round(vm.used / 2**30, 1),
                        "totalGb": round(vm.total / 2**30, 1)})
            put("net", {"downMBps": round(down, 2), "upMBps": round(up, 2)})
            put("disk", {"pct": round(psutil.disk_usage(root).percent)})
        except Exception:
            pass


def gpu_loop():
    if not shutil.which("nvidia-smi"):
        return
    while True:
        out = run(["nvidia-smi", "--query-gpu=utilization.gpu,temperature.gpu,power.draw,name",
                   "--format=csv,noheader,nounits"])
        try:
            first = out.splitlines()[0].split(",")
            put("gpu", {"pct": int(float(first[0])), "temp": int(float(first[1])),
                        "watts": round(float(first[2]), 1), "name": first[3].strip()})
        except Exception:
            pass
        time.sleep(2)


# --------------------------------------------------------------------------- media

WIN_VK = {"playpause": 0xB3, "next": 0xB0, "prev": 0xB1, "mute": 0xAD, "voldown": 0xAE, "volup": 0xAF}
MEDIA_CMDS = set(WIN_VK) | {"vol"}


def win_key(vk, times=1):
    import ctypes
    for _ in range(times):
        ctypes.windll.user32.keybd_event(vk, 0, 0, 0)
        ctypes.windll.user32.keybd_event(vk, 0, 2, 0)


def mac_player():
    if run(["osascript", "-e", 'application "Spotify" is running']) == "true":
        return "Spotify"
    return "Music"


def get_volume():
    try:
        if OS == "Linux":
            m = re.search(r"(\d+)%", run(["pactl", "get-sink-volume", "@DEFAULT_SINK@"]))
            return int(m.group(1)) if m else -1
        if OS == "Darwin":
            return int(run(["osascript", "-e", "output volume of (get volume settings)"]))
    except Exception:
        pass
    return -1  # Windows: unknown without extra libraries


def set_volume(n):
    n = max(0, min(100, int(n)))
    if OS == "Linux":
        run(["pactl", "set-sink-volume", "@DEFAULT_SINK@", "%d%%" % n])
    elif OS == "Darwin":
        run(["osascript", "-e", "set volume output volume %d" % n])
    elif OS == "Windows":
        win_key(WIN_VK["voldown"], 50)      # each key press is 2%
        win_key(WIN_VK["volup"], round(n / 2))


def media_cmd(cmd, value=None):
    if cmd not in MEDIA_CMDS:
        raise ValueError("unknown media command")
    if cmd == "vol":
        return set_volume(value)
    if OS == "Windows":
        win_key(WIN_VK[cmd])
    elif OS == "Linux":
        table = {
            "playpause": ["playerctl", "play-pause"], "next": ["playerctl", "next"],
            "prev": ["playerctl", "previous"],
            "mute": ["pactl", "set-sink-mute", "@DEFAULT_SINK@", "toggle"],
            "volup": ["pactl", "set-sink-volume", "@DEFAULT_SINK@", "+5%"],
            "voldown": ["pactl", "set-sink-volume", "@DEFAULT_SINK@", "-5%"],
        }
        run(table[cmd])
    elif OS == "Darwin":
        if cmd in ("playpause", "next", "prev"):
            verb = {"playpause": "playpause", "next": "next track", "prev": "previous track"}[cmd]
            run(["osascript", "-e", 'tell application "%s" to %s' % (mac_player(), verb)])
        elif cmd == "mute":
            run(["osascript", "-e", "set volume output muted not (output muted of (get volume settings))"])
        else:
            cur = max(get_volume(), 0)
            set_volume(cur + (6 if cmd == "volup" else -6))


def win_spotify():
    """Now-playing on Windows: read the Spotify window title ("Artist - Title")."""
    import ctypes
    from ctypes import wintypes
    user32 = ctypes.windll.user32
    titles = []
    enum_proc = ctypes.WINFUNCTYPE(ctypes.c_bool, wintypes.HWND, wintypes.LPARAM)

    def cb(hwnd, _):
        if not user32.IsWindowVisible(hwnd):
            return True
        n = user32.GetWindowTextLengthW(hwnd)
        if n <= 0:
            return True
        buf = ctypes.create_unicode_buffer(n + 1)
        user32.GetWindowTextW(hwnd, buf, n + 1)
        pid = wintypes.DWORD()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
        try:
            if psutil.Process(pid.value).name().lower() == "spotify.exe":
                titles.append(buf.value)
        except Exception:
            pass
        return True

    user32.EnumWindows(enum_proc(cb), 0)
    for t in titles:
        if " - " in t:
            artist, _, title = t.partition(" - ")
            return {"title": title, "artist": artist, "playing": True}
    return {"title": "", "artist": "", "playing": False} if titles else None


MAC_SCRIPT = '''
set out to ""
if application "Spotify" is running then
  tell application "Spotify" to set out to (name of current track) & tab & (artist of current track) & tab & (player state as string)
else if application "Music" is running then
  tell application "Music" to set out to (name of current track) & tab & (artist of current track) & tab & (player state as string)
end if
return out
'''


def read_media():
    m = None
    try:
        if OS == "Linux" and shutil.which("playerctl"):
            out = run(["playerctl", "metadata", "--format", "{{title}}\t{{artist}}\t{{status}}"])
            if out:
                title, artist, status = (out.split("\t") + ["", "", ""])[:3]
                m = {"title": title, "artist": artist, "playing": status == "Playing"}
        elif OS == "Darwin":
            out = run(["osascript", "-e", MAC_SCRIPT])
            if out:
                title, artist, state = (out.split("\t") + ["", "", ""])[:3]
                m = {"title": title, "artist": artist, "playing": "play" in state.lower()}
        elif OS == "Windows" and psutil:
            m = win_spotify()
    except Exception:
        m = None
    m = m or {"title": "", "artist": "", "playing": False}
    m["volume"] = get_volume()
    return m


def media_loop():
    while True:
        put("media", read_media())
        time.sleep(2)


# --------------------------------------------------------------------------- AI tools on this PC

# Best-effort: matches running processes and looks at the tools' local session folders.
AI_TOOLS = [
    {"id": "claude", "name": "Claude Code", "procs": ["claude"], "dir": "~/.claude/projects", "tokens": True},
    {"id": "codex", "name": "Codex CLI", "procs": ["codex"], "dir": "~/.codex/sessions"},
    {"id": "gemini", "name": "Gemini CLI", "procs": ["gemini"], "dir": "~/.gemini/tmp"},
    {"id": "copilot", "name": "GitHub Copilot CLI", "procs": ["copilot", "gh-copilot"]},
    {"id": "aider", "name": "Aider", "procs": ["aider"]},
    {"id": "cursor", "name": "Cursor", "procs": ["cursor"]},
    {"id": "ollama", "name": "Ollama", "procs": ["ollama"]},
    {"id": "lmstudio", "name": "LM Studio", "procs": ["lm studio", "lm-studio"]},
]
RUNTIMES = ("node", "python", "python3", "bun", "deno", "npx")
_tok_cache = {}


def process_list():
    out = []
    if psutil is None:
        return out
    for p in psutil.process_iter(["name", "cmdline"]):
        try:
            name = (p.info["name"] or "").lower()
            if name.endswith(".exe"):
                name = name[:-4]
            cmd = " ".join((p.info["cmdline"] or [])[:2]).lower()
            out.append((name, cmd))
        except Exception:
            pass
    return out


def is_running(tool, procs):
    for name, cmd in procs:
        for want in tool["procs"]:
            if name == want or (name in RUNTIMES and want in cmd):
                return True
    return False


def scan_sessions(root):
    """Returns (last_modified, [(path, mtime, size)] modified in the last 24 h)."""
    root = os.path.expanduser(root)
    cutoff = time.time() - 86400
    last, recent = 0.0, []
    if not os.path.isdir(root):
        return last, recent
    for dp, _dirs, files in os.walk(root):
        for f in files:
            if not f.endswith((".jsonl", ".json")):
                continue
            p = os.path.join(dp, f)
            try:
                st = os.stat(p)
            except OSError:
                continue
            last = max(last, st.st_mtime)
            if st.st_mtime >= cutoff:
                recent.append((p, st.st_mtime, st.st_size))
    return last, recent


def claude_tokens(files):
    """Approximate input+output tokens in the last 24 h from Claude Code session logs."""
    cutoff = time.time() - 86400
    total = 0
    live = set()
    for path, mtime, size in files:
        live.add(path)
        cached = _tok_cache.get(path)
        if not cached or cached[0] != (mtime, size):
            entries = []
            try:
                with open(path, "r", encoding="utf-8", errors="ignore") as f:
                    for line in f:
                        if '"usage"' not in line:
                            continue
                        try:
                            o = json.loads(line)
                        except ValueError:
                            continue
                        msg = o.get("message")
                        usage = msg.get("usage") if isinstance(msg, dict) else None
                        if not isinstance(usage, dict):
                            continue
                        try:
                            when = calendar.timegm(time.strptime(str(o.get("timestamp", ""))[:19],
                                                                 "%Y-%m-%dT%H:%M:%S"))
                        except ValueError:
                            when = mtime
                        entries.append((when, int(usage.get("input_tokens") or 0)
                                        + int(usage.get("output_tokens") or 0)))
            except OSError:
                pass
            cached = ((mtime, size), entries)
            _tok_cache[path] = cached
        total += sum(t for when, t in cached[1] if when >= cutoff)
    for p in list(_tok_cache):
        if p not in live:
            del _tok_cache[p]
    return total


def ai_loop():
    while True:
        procs = process_list()
        now = time.time()
        result = []
        for tool in AI_TOOLS:
            last, recent = (0.0, [])
            if tool.get("dir"):
                last, recent = scan_sessions(tool["dir"])
            item = {
                "id": tool["id"], "name": tool["name"],
                "running": is_running(tool, procs),
                "activeAgo": int(now - last) if last else -1,
                "sessions24h": len(recent),
                "tokens24h": claude_tokens(recent) if tool.get("tokens") else 0,
            }
            result.append(item)
        put("ai", result)
        time.sleep(10)


# --------------------------------------------------------------------------- actions

def run_shortcut(sid):
    sc = next((x for x in CONFIG.get("shortcuts", []) if x.get("id") == sid), None)
    if sc is None:
        raise ValueError("unknown shortcut")
    value = sc.get("value")
    if isinstance(value, dict):
        value = value.get(OS)
    if not value:
        raise ValueError("nothing configured for " + OS)
    kind = sc.get("type", "cmd")
    if kind == "url":
        open_url(value)
    elif kind == "cmd":
        subprocess.Popen(value, shell=True, cwd=HOME, creationflags=NOWIN,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    elif kind == "keys":
        import pyautogui  # optional dependency
        pyautogui.hotkey(*[k.strip() for k in value.split("+")])
    else:
        raise ValueError("unknown shortcut type")


def open_url(url):
    if not isinstance(url, str) or not url.startswith(("https://", "http://")):
        raise ValueError("only http(s) links")
    webbrowser.open(url)


def do_action(body):
    kind = body.get("type")
    if kind == "media":
        media_cmd(body.get("cmd"), body.get("value"))
    elif kind == "shortcut":
        run_shortcut(body.get("id"))
    elif kind == "openurl":
        open_url(body.get("url"))
    else:
        raise ValueError("unknown action")


# --------------------------------------------------------------------------- HTTP

class Handler(BaseHTTPRequestHandler):
    server_version = "PanelBox"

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
        return hmac.compare_digest(got, CONFIG["token"].encode("utf-8"))

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/api/ping":
            return self._json(200, {"ok": True, "app": "panelbox"})
        if not self._authed():
            return self._json(401, {"error": "token"})
        if path == "/api/state":
            with LOCK:
                state = dict(STATE)
            state["time"] = int(time.time())
            state["shortcuts"] = [{"id": s["id"], "label": s.get("label", s["id"]),
                                   "icon": s.get("icon", "\u25A3")} for s in CONFIG.get("shortcuts", [])]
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
    global CONFIG
    CONFIG = load_config()
    usb = "--usb" in sys.argv
    port = int(CONFIG["port"])
    bind = "127.0.0.1" if usb else "0.0.0.0"

    if psutil is None:
        print("! psutil is not installed, so stats are off.  Run: pip install psutil")
    for fn in (stats_loop, gpu_loop, media_loop, ai_loop):
        threading.Thread(target=fn, daemon=True).start()

    if usb:
        if shutil.which("adb"):
            run(["adb", "reverse", "tcp:%d" % port, "tcp:%d" % port], timeout=10)
            print("adb reverse set up. In the app use address 127.0.0.1")
        else:
            print("! adb not found. Install Android platform-tools, then run: adb reverse tcp:%d tcp:%d" % (port, port))
        address = "127.0.0.1"
    else:
        address = lan_ip()

    print("\nPanelBox agent running")
    print("  Address : %s" % address)
    print("  Port    : %d" % port)
    print("  Token   : %s" % CONFIG["token"])
    print("  Config  : %s\n" % CFG_PATH)
    try:
        ThreadingHTTPServer((bind, port), Handler).serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
