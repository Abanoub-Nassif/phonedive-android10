#!/usr/bin/env python3
"""PhoneDive user-agent tests.

Drives the real APK on an Android emulator the way a person would: it looks at what is on
screen (uiautomator + a screenshot), taps what a person taps, types into the command box,
and records screenshots, per-screen timings, logcat, crashes/ANRs and visual defects
(clipped text, overlap, targets under 48dp, weak contrast, empty screens).

No AI key is needed: this is a scripted explorer with perception, not a unit test.
A reviewer (human or model) reads the artifacts afterwards.

Subcommands
  prepare    configure the emulator to the device profile and install the APK
  run        prepare + walk one persona, write report.json + screenshots
  plan       build the GitHub Actions matrix from personas.json
  aggregate  merge every report.json into one report.md + report.json

Everything here is standard library + Pillow (for the pixel checks).
"""

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import time
from xml.etree import ElementTree as ET

PKG = "app.phonedive"
ACTIVITY = "%s/.MainActivity" % PKG
A11Y = "%s/%s.AgentService" % (PKG, PKG)

SEV_ORDER = {"critical": 0, "major": 1, "minor": 2, "info": 3}

# What counts as a real problem (a user would notice and it is wrong) and what is
# only a signal for a human to glance at. The final table keeps them apart so the
# report is not drowned in "element is 46dp" style notes.
REAL_KINDS = {"overlap", "ellipsis", "empty_screen", "offscreen", "process_died",
              "step_failed", "slow_screen", "crash"}
SIGNAL_KINDS = {"small_target", "possible_clip", "low_contrast"}

# The screens Abanoub actually looks at: setup wizard, header, command box, pill, settings.
PRIORITY_STEPS = {"open-app", "home-shown", "allow-mic-button", "mic-system-dialog",
                  "open-a11y-settings", "turn-on-phone-control", "back-to-app",
                  "focus-command-box", "type-a-command", "press-run", "answer-or-session-visible",
                  "open-settings", "close-settings", "scroll-settings", "scroll-settings-more",
                  "scroll-settings-up", "settings-in-landscape"}


def classify(f):
    kind = f.get("kind", "")
    if kind in REAL_KINDS:
        return "real"
    if kind in SIGNAL_KINDS:
        return "signal"
    return "signal"


# ---------------------------------------------------------------- shell helpers
def sh(args, timeout=180, binary=False):
    try:
        r = subprocess.run(args, capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return 124, (b"" if binary else ""), "timeout"
    if binary:
        return r.returncode, r.stdout, r.stderr.decode("utf-8", "replace")
    return r.returncode, r.stdout.decode("utf-8", "replace"), r.stderr.decode("utf-8", "replace")


def adb(*args, **kw):
    return sh(["adb"] + list(args), **kw)


def adb_shell(cmd, timeout=180):
    return adb("shell", cmd, timeout=timeout)


def log(msg):
    print("[agent] %s" % msg, flush=True)


def now_ms():
    return int(time.time() * 1000)


# ---------------------------------------------------------------- ui hierarchy
BOUNDS_RE = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def parse_bounds(s):
    m = BOUNDS_RE.match(s or "")
    if not m:
        return None
    x1, y1, x2, y2 = (int(v) for v in m.groups())
    return {"x1": x1, "y1": y1, "x2": x2, "y2": y2}


def parse_dump(xml_text):
    nodes = []
    try:
        root = ET.fromstring(xml_text)
    except Exception:
        return nodes
    for el in root.iter("node"):
        b = parse_bounds(el.get("bounds"))
        if not b:
            continue
        nodes.append({
            "text": (el.get("text") or "").strip(),
            "desc": (el.get("content-desc") or "").strip(),
            "rid": el.get("resource-id") or "",
            "cls": el.get("class") or "",
            "pkg": el.get("package") or "",
            "clickable": el.get("clickable") == "true",
            "scrollable": el.get("scrollable") == "true",
            "enabled": el.get("enabled") != "false",
            "b": b,
        })
    return nodes


def ui_dump(tries=3):
    """uiautomator dump fails while the screen animates; retry a few times."""
    for _ in range(tries):
        adb_shell("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1", timeout=90)
        code, out, _ = adb_shell("cat /sdcard/ui.xml", timeout=60)
        if code == 0 and out.strip().startswith("<?xml"):
            return parse_dump(out), out
        time.sleep(0.4)
    return [], ""


def signature(nodes):
    return "|".join("%s@%d,%d,%d,%d" % (n["text"] or n["desc"], n["b"]["x1"], n["b"]["y1"], n["b"]["x2"], n["b"]["y2"]) for n in nodes)


def screenshot(path):
    code, data, err = adb("exec-out", "screencap", "-p", timeout=120, binary=True)
    if code != 0 or not data:
        return False, err
    with open(path, "wb") as f:
        f.write(data)
    return True, ""


def settle(max_ms=12000, poll_s=0.35):
    """Wait until two consecutive dumps are identical. Returns (ms, nodes, xml)."""
    start = now_ms()
    prev = None
    nodes, xml = [], ""
    while now_ms() - start < max_ms:
        nodes, xml = ui_dump(tries=1)
        sig = signature(nodes)
        if prev is not None and sig == prev and nodes:
            return now_ms() - start, nodes, xml
        prev = sig
        time.sleep(poll_s)
    nodes, xml = ui_dump()
    return now_ms() - start, nodes, xml


# ---------------------------------------------------------------- matching
AR_DIACRITICS = re.compile(r"[\u064B-\u0652\u0640]")


def norm(s):
    s = AR_DIACRITICS.sub("", s or "")
    s = s.replace("\u0623", "\u0627").replace("\u0625", "\u0627").replace("\u0622", "\u0627")
    s = s.replace("\u0649", "\u064a").replace("\u0629", "\u0647")
    s = re.sub(r"\s+", " ", s)
    return s.strip().lower()


def find_node(nodes, want, exact=False, clickable_only=False):
    """want: string or list of strings (any language)."""
    wants = want if isinstance(want, list) else [want]
    wants = [norm(w) for w in wants if w]
    for w in wants:
        for n in nodes:
            if clickable_only and not n["clickable"]:
                continue
            for field in ("text", "desc"):
                val = norm(n[field])
                if not val:
                    continue
                if (val == w) if exact else (w in val):
                    return n
    return None


def center(n):
    b = n["b"]
    return (b["x1"] + b["x2"]) // 2, (b["y1"] + b["y2"]) // 2


# ---------------------------------------------------------------- visual checks
def _lum(px):
    r, g, b = px[0] / 255.0, px[1] / 255.0, px[2] / 255.0
    f = lambda c: c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b)


def _contrast(a, b):
    la, lb = _lum(a), _lum(b)
    hi, lo = max(la, lb), min(la, lb)
    return (hi + 0.05) / (lo + 0.05)


def visual_checks(img_path, nodes, dpi, screen_w, screen_h, font_scale=1.0):
    """Heuristic visual defects. Every finding carries the node text and bounds so a
    reviewer can check the screenshot next to it."""
    out = []
    dp = float(dpi) / 160.0 if dpi else 2.0

    # 1. touch targets smaller than 48dp
    for n in nodes:
        if not n["clickable"] or not n["enabled"]:
            continue
        b = n["b"]
        w, h = (b["x2"] - b["x1"]) / dp, (b["y2"] - b["y1"]) / dp
        if w <= 0 or h <= 0:
            continue
        if w < 48 or h < 48:
            out.append({"kind": "small_target", "severity": "minor",
                        "text": n["text"] or n["desc"], "bounds": b,
                        "detail": "%.1f x %.1f dp (min 48dp)" % (w, h)})

    # 2. text outside the screen
    for n in nodes:
        if not n["text"]:
            continue
        b = n["b"]
        if b["x2"] > screen_w + 2 or b["y2"] > screen_h + 2 or b["x1"] < -2 or b["y1"] < -2:
            out.append({"kind": "offscreen", "severity": "major", "text": n["text"], "bounds": b,
                        "detail": "text bounds outside %dx%d" % (screen_w, screen_h)})

    # 3. ellipsis / truncation markers
    for n in nodes:
        t = n["text"]
        if t and (t.endswith("\u2026") or t.endswith("...")) and len(t) > 4:
            out.append({"kind": "ellipsis", "severity": "major", "text": t, "bounds": n["b"],
                        "detail": "text is truncated with an ellipsis"})

    # 4. overlapping text nodes
    texts = [n for n in nodes if n["text"] and (n["b"]["x2"] - n["b"]["x1"]) > 0]
    for i in range(len(texts)):
        for j in range(i + 1, len(texts)):
            a, b = texts[i]["b"], texts[j]["b"]
            ox = min(a["x2"], b["x2"]) - max(a["x1"], b["x1"])
            oy = min(a["y2"], b["y2"]) - max(a["y1"], b["y1"])
            if ox > 2 and oy > 2:
                area = ox * oy
                small = min((a["x2"] - a["x1"]) * (a["y2"] - a["y1"]), (b["x2"] - b["x1"]) * (b["y2"] - b["y1"]))
                if small > 0 and area / small > 0.35:
                    out.append({"kind": "overlap", "severity": "major",
                                "text": texts[i]["text"] + " / " + texts[j]["text"],
                                "bounds": a, "detail": "%d%% of the smaller node overlaps" % int(100 * area / small)})

    # pixel checks
    try:
        from PIL import Image
    except ImportError:
        out.append({"kind": "no_pillow", "severity": "info", "detail": "Pillow missing: pixel checks skipped"})
        return out

    try:
        img = Image.open(img_path).convert("RGB")
    except Exception as e:
        out.append({"kind": "no_screenshot", "severity": "info", "detail": str(e)})
        return out

    # 5. empty screen
    small = img.resize((40, 80))
    px = list(small.getdata())
    mean = sum(_lum(p) for p in px) / len(px)
    var = sum((_lum(p) - mean) ** 2 for p in px) / len(px)
    if var < 0.0004 and not any(n["text"] for n in nodes):
        out.append({"kind": "empty_screen", "severity": "critical", "detail": "no text and a flat image"})

    # 6. contrast + possible clipping per text node
    for n in nodes:
        if not n["text"] or len(n["text"]) < 2:
            continue
        b = n["b"]
        box = (max(0, b["x1"]), max(0, b["y1"]), min(img.width, b["x2"]), min(img.height, b["y2"]))
        if box[2] - box[0] < 6 or box[3] - box[1] < 6:
            continue
        crop = img.crop(box)
        cols = list(crop.getdata())
        hist = {}
        for p in cols:
            k = (p[0] // 32, p[1] // 32, p[2] // 32)
            hist.setdefault(k, []).append(p)
        if len(hist) < 2:
            continue
        ranked = sorted(hist.items(), key=lambda kv: -len(kv[1]))
        bg = ranked[0][1][0]
        fg = None
        best = 0
        for _, plist in ranked[1:]:
            c = _contrast(plist[0], bg)
            if c > best:
                best, fg = c, plist[0]
        if fg is None:
            continue
        if best < 3.0:
            out.append({"kind": "low_contrast", "severity": "minor", "text": n["text"], "bounds": b,
                        "detail": "contrast %.1f:1 (min 3:1 for large text)" % best})
        # edge saturation: text pixels touching the leading edge of a single-line node
        rtl = bool(re.match(r"^[\u0600-\u06FF]", n["text"]))
        w, h = crop.size
        edge_x = w - 1 if not rtl else 0
        hits = 0
        for y in range(h):
            p = crop.getpixel((edge_x, y))
            if _contrast(p, bg) > 2.5:
                hits += 1
        if hits >= max(3, h // 6) and not n["text"].endswith((" ", "\u060C", ".", "\u061F", "?")):
            out.append({"kind": "possible_clip", "severity": "minor", "text": n["text"], "bounds": b,
                        "detail": "glyphs reach the %s edge of the node" % ("left" if rtl else "right")})
    return out


# ---------------------------------------------------------------- device setup
def device_props():
    _, size, _ = adb_shell("wm size")
    _, density, _ = adb_shell("wm density")
    _, font, _ = adb_shell("settings get system font_scale")
    _, locale, _ = adb_shell("getprop persist.sys.locale")
    _, cfg, _ = adb_shell("am get-config")
    _, sdk, _ = adb_shell("getprop ro.build.version.sdk")
    return {
        "wm_size": size.strip(),
        "density": density.strip(),
        "font_scale": font.strip(),
        "locale": locale.strip(),
        "am_config": cfg.strip().splitlines()[0] if cfg.strip() else "",
        "sdk": sdk.strip(),
    }


def png_size(path):
    """Width and height straight out of the PNG header (no Pillow needed)."""
    try:
        with open(path, "rb") as f:
            head = f.read(33)
        if head[:8] != b"\x89PNG\r\n\x1a\n":
            return None
        w = int.from_bytes(head[16:20], "big")
        h = int.from_bytes(head[20:24], "big")
        return (w, h) if w and h else None
    except Exception:
        return None


def effective_density(wm_density_output):
    """The density the apps actually see: the override when one is set."""
    d = wm_density_output or ""
    m = re.search(r"Override density:\s*(\d+)", d)
    if m:
        return int(m.group(1))
    m = re.search(r"Physical density:\s*(\d+)", d)
    return int(m.group(1)) if m else 240


def wait_boot(timeout_s=180):
    start = time.time()
    while time.time() - start < timeout_s:
        _, out, _ = adb_shell("getprop sys.boot_completed")
        if out.strip() == "1":
            time.sleep(2)
            return True
        time.sleep(2)
    return False


def prepare(device, apk_path, fresh=True, notes=None):
    notes = notes if notes is not None else []
    adb("wait-for-device", timeout=300)
    wait_boot()

    # 1. locale (needs root on the emulator; a real device keeps its own)
    want_locale = device.get("locale") or "en-US"
    adb("root", timeout=60)
    time.sleep(2)
    adb("wait-for-device", timeout=120)
    if want_locale.lower().startswith("ar"):
        adb_shell("setprop persist.sys.locale %s" % want_locale)
        adb_shell("setprop persist.sys.language ar")
        adb_shell("setprop persist.sys.country EG")
    else:
        adb_shell("setprop persist.sys.locale %s" % want_locale)
        adb_shell("setprop persist.sys.language en")
        adb_shell("setprop persist.sys.country US")
    adb_shell("setprop ctl.restart zygote")
    time.sleep(6)
    adb("wait-for-device", timeout=180)
    wait_boot()
    got = device_props()
    if want_locale.split("-")[0] not in (got["am_config"] + got["locale"]):
        notes.append("locale %s did not take (device reports %s / %s)" % (want_locale, got["locale"], got["am_config"]))

    # 2. screen size and density
    if device.get("size"):
        adb_shell("wm size reset")
        time.sleep(0.5)
        adb_shell("wm size %s" % device["size"])
        time.sleep(1.5)
    if device.get("dpi"):
        adb_shell("wm density %s" % device["dpi"])
        time.sleep(0.5)

    # 3. system font scale
    fs = device.get("font_scale") or 1.0
    adb_shell("settings put system font_scale %s" % fs)

    # 4. calm the emulator down: no animations, screen stays on, unlocked
    for k in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        adb_shell("settings put global %s 0" % k)
    adb_shell("settings put system screen_off_timeout 1800000")
    adb_shell("svc power stayon true")
    adb_shell("input keyevent 82")
    adb_shell("input keyevent 3")

    # 5. install
    if apk_path:
        code, out, err = adb("install", "-r", "-d", apk_path, timeout=600)
        if "Success" not in out:
            raise SystemExit("install failed: %s %s" % (out.strip(), err.strip()))
    if fresh:
        adb_shell("pm clear %s" % PKG)
    got = device_props()
    want = device.get("size")
    if want and want not in (got.get("wm_size") or ""):
        notes.append("screen size %s did not stick; the device stayed at %s" % (want, got.get("wm_size")))
    return got


# ---------------------------------------------------------------- actions
SYSTEM_ALLOW = ["Allow", "ALLOW", "While using the app", "OK", "Got it", "Start now", "Continue",
                "\u0627\u0644\u0633\u0645\u0627\u062d", "\u0633\u0645\u0627\u062d",
                "\u0623\u062b\u0646\u0627\u0621 \u0627\u0633\u062a\u062e\u062f\u0627\u0645 \u0627\u0644\u062a\u0637\u0628\u064a\u0642",
                "\u0645\u0648\u0627\u0641\u0642", "\u062d\u0633\u0646\u064b\u0627", "\u0627\u0628\u062f\u0623 \u0627\u0644\u0622\u0646"]


def tap_node(n):
    x, y = center(n)
    adb_shell("input tap %d %d" % (x, y))
    return x, y


def allow_dialogs(rounds=3, notes=None):
    """Tap Allow/OK on whatever system dialog is in front (mic, projection, a11y)."""
    tapped = []
    for _ in range(rounds):
        nodes, _ = ui_dump(tries=1)
        target = find_node(nodes, SYSTEM_ALLOW, clickable_only=True)
        if not target:
            break
        tap_node(target)
        tapped.append(target["text"] or target["desc"])
        time.sleep(0.8)
    return tapped


def enable_accessibility_via_ui(notes):
    """The path a person takes: Settings > Accessibility > PhoneDive Controls > on > Allow."""
    adb_shell("am start -a android.settings.ACCESSIBILITY_SETTINGS")
    time.sleep(2)
    nodes, _ = ui_dump()
    names = ["PhoneDive Controls", "\u062a\u062d\u0643\u0645 PhoneDive", "PhoneDive"]
    hit = find_node(nodes, names, clickable_only=False)
    if hit:
        tap_node(hit)
        time.sleep(1.5)
        nodes, _ = ui_dump()
        switch = None
        for n in nodes:
            if n["cls"].endswith("Switch") or (n["clickable"] and (n["text"] or "").lower() in ("off", "\u0645\u062a\u0648\u0642\u0641")):
                switch = n
                break
        if switch:
            tap_node(switch)
            time.sleep(1.0)
            allow_dialogs(notes=notes)
            time.sleep(1.0)
            return True
        notes.append("accessibility detail screen opened but no switch was found")
    else:
        notes.append("PhoneDive Controls not listed in the accessibility settings screen")
    return False


def accessibility_on():
    _, out, _ = adb_shell("settings get secure enabled_accessibility_services")
    return PKG in (out or "")


def enable_accessibility_adb(notes):
    adb_shell("settings put secure enabled_accessibility_services %s" % A11Y)
    adb_shell("settings put secure accessibility_enabled 1")
    time.sleep(2)
    ok = accessibility_on()
    if ok:
        notes.append("FALLBACK: accessibility was switched on with adb, not by the persona")
    return ok


def rotate(orientation):
    adb_shell("settings put system accelerometer_rotation 0")
    adb_shell("settings put system user_rotation %s" % (1 if str(orientation) in ("1", "landscape") else 0))
    time.sleep(1.5)


def do_action(step, ctx):
    """ctx: dict with notes list. Returns (ok, detail)."""
    act = step["act"]
    notes = ctx["notes"]
    if act == "launch":
        adb_shell("am start -W -n %s" % ACTIVITY, timeout=90)
        return True, ""
    if act == "relaunch":
        adb_shell("am force-stop %s" % PKG)
        time.sleep(1)
        adb_shell("am start -W -n %s" % ACTIVITY, timeout=90)
        return True, ""
    if act == "force_stop":
        adb_shell("am force-stop %s" % PKG)
        return True, ""
    if act == "home":
        adb_shell("input keyevent 3")
        return True, ""
    if act == "back":
        adb_shell("input keyevent 4")
        return True, ""
    if act == "enter":
        adb_shell("input keyevent 66")
        return True, ""
    if act == "hide_keyboard":
        adb_shell("input keyevent 111")
        return True, ""
    if act == "wait":
        time.sleep(float(step.get("seconds", 1)))
        return True, ""
    if act == "rotate":
        rotate(step.get("to", 1))
        return True, ""
    if act == "swipe":
        x1, y1, x2, y2 = step.get("coords") or (360, 1200, 360, 400)
        adb_shell("input swipe %d %d %d %d %d" % (x1, y1, x2, y2, int(step.get("ms", 300))))
        return True, ""
    if act == "type":
        text = step.get("text", "")
        adb_shell("input text %s" % text.replace(" ", "%s"))
        return True, text
    if act == "tap":
        nodes, _ = ui_dump()
        want = step.get("any") or step.get("key")
        if step.get("cls"):
            target = None
            for n in nodes:
                if step["cls"].lower() in n["cls"].lower():
                    target = n
                    break
            if target:
                x, y = tap_node(target)
                return True, "class %s at %d,%d" % (step["cls"], x, y)
            return False, "no node of class %s" % step["cls"]
        if not want:
            x, y = step.get("point", (0, 0))
            adb_shell("input tap %d %d" % (int(x), int(y)))
            return True, "point %s,%s" % (x, y)
        target = find_node(nodes, want, exact=step.get("exact", False), clickable_only=step.get("clickable", False))
        if not target:
            return False, "not found: %s" % want
        x, y = tap_node(target)
        return True, "%s at %d,%d" % ((target["text"] or target["desc"])[:60], x, y)
    if act == "tap_repeat":
        nodes, _ = ui_dump()
        target = find_node(nodes, step.get("any") or [], clickable_only=step.get("clickable", True))
        if not target:
            return False, "not found: %s" % step.get("any")
        for _ in range(int(step.get("times", 3))):
            tap_node(target)
            time.sleep(float(step.get("gap", 0.15)))
        return True, "tapped %sx" % step.get("times", 3)
    if act == "allow_dialogs":
        tapped = allow_dialogs()
        return True, "tapped: %s" % (", ".join(tapped) if tapped else "nothing")
    if act == "accessibility":
        if enable_accessibility_via_ui(notes):
            return True, "enabled through the Settings app"
        if step.get("fallback_adb", True):
            return enable_accessibility_adb(notes), "adb fallback"
        return False, "could not enable"
    if act == "grant_mic":
        adb_shell("pm grant %s android.permission.RECORD_AUDIO" % PKG)
        notes.append("FALLBACK: microphone granted with adb")
        return True, ""
    if act == "assert_text":
        nodes, _ = ui_dump()
        hit = find_node(nodes, step.get("any") or [])
        return (hit is not None), ("seen" if hit else "not seen")
    if act == "assert_absent":
        nodes, _ = ui_dump()
        hit = find_node(nodes, step.get("any") or [])
        return (hit is None), ("absent" if hit is None else "still there")
    return False, "unknown action %s" % act


# ---------------------------------------------------------------- runner
def load_json_arg(value):
    if os.path.isfile(value):
        with open(value, encoding="utf-8") as f:
            return json.load(f)
    return json.loads(value)


def crashes_from_logcat(text):
    hits = []
    for line in text.splitlines():
        low = line
        if ("FATAL EXCEPTION" in low or "ANR in " in low or "am_crash" in low or "am_anr" in low
                or ("E ActivityManager" in low and PKG in low and "crash" in low.lower())):
            hits.append(line.strip()[:400])
    return hits


def run_persona(device, persona, cfg, out_dir, apk_path, fresh=True):
    os.makedirs(os.path.join(out_dir, "steps"), exist_ok=True)
    os.makedirs(os.path.join(out_dir, "ui"), exist_ok=True)
    notes = []
    env = prepare(device, apk_path, fresh=fresh, notes=notes)
    adb_shell("logcat -c")
    adb_shell("dumpsys meminfo %s | grep TOTAL" % PKG)

    # Trust what the device really is, not the profile we asked for: a size override
    # that silently does not apply would otherwise flag every wide node as offscreen.
    probe = os.path.join(out_dir, "steps", "00-baseline.png")
    shot_ok, _ = screenshot(probe)
    real = png_size(probe) if shot_ok else None
    w, h = (device.get("size") or "720x1600").split("x")
    screen_w, screen_h = (real if real else (int(w), int(h)))
    dpi = effective_density(env.get("density"))
    if real and real != (int(w), int(h)):
        notes.append("screenshots are %dx%d, not the requested %s" % (real[0], real[1], device.get("size")))

    steps_out = []
    ctx = {"notes": notes}
    started = now_ms()

    for i, step in enumerate(persona["steps"], start=1):
        label = step.get("label") or step["act"]
        slug = re.sub(r"[^A-Za-z0-9_.-]+", "-", label)[:60]
        shot_rel = "steps/%02d-%s.png" % (i, slug)
        ui_rel = "ui/%02d-%s.xml" % (i, slug)
        pid_before = (adb_shell("pidof %s" % PKG)[1] or "").strip()
        t0 = now_ms()
        ok, detail = do_action(step, ctx)
        settle_ms, nodes, xml = settle(max_ms=int(step.get("settle_max_ms", 12000)))
        took_ms = now_ms() - t0
        shot_ok, shot_err = screenshot(os.path.join(out_dir, shot_rel))
        with open(os.path.join(out_dir, ui_rel), "w", encoding="utf-8") as f:
            f.write(xml or "")
        pid_after = (adb_shell("pidof %s" % PKG)[1] or "").strip()

        step_w, step_h = screen_w, screen_h
        if shot_ok:
            real_size = png_size(os.path.join(out_dir, shot_rel))
            if real_size:
                step_w, step_h = real_size
        findings = visual_checks(os.path.join(out_dir, shot_rel), nodes, dpi, step_w, step_h,
                                 float(device.get("font_scale") or 1.0)) if shot_ok else []
        if not ok and not step.get("optional"):
            findings.append({"kind": "step_failed", "severity": "major",
                             "detail": "step %r could not be done: %s" % (label, detail)})
        if pid_before and not pid_after and step["act"] not in ("force_stop", "relaunch", "clear_data"):
            findings.append({"kind": "process_died", "severity": "critical",
                             "detail": "the app process was gone after this step"})
        if settle_ms > 3000:
            findings.append({"kind": "slow_screen", "severity": "minor",
                             "detail": "screen took %.1fs to settle (over 3s)" % (settle_ms / 1000.0)})

        # de-duplicate identical findings inside a step, then label real vs signal
        seen = set()
        uniq = []
        for f in findings:
            key = (f["kind"], f.get("text", ""), f.get("detail", ""))
            if key in seen:
                continue
            seen.add(key)
            f["class"] = classify(f)
            f["priority_screen"] = label in PRIORITY_STEPS
            uniq.append(f)

        steps_out.append({
            "n": i, "label": label, "act": step["act"], "ok": ok, "detail": detail,
            "settle_ms": settle_ms, "total_ms": took_ms, "screenshot": shot_rel,
            "ui": ui_rel, "screenshot_ok": shot_ok, "screenshot_error": shot_err,
            "findings": uniq,
        })
        log("step %02d %-28s ok=%s settle=%dms findings=%d" % (i, slug, ok, settle_ms, len(uniq)))

    # ---- logcat + crashes for the whole run
    _, logcat, _ = adb("logcat", "-d", "-v", "time", timeout=180)
    with open(os.path.join(out_dir, "logcat.txt"), "w", encoding="utf-8") as f:
        f.write(logcat or "")
    crash_lines = crashes_from_logcat(logcat or "")
    _, mem, _ = adb_shell("dumpsys meminfo %s | grep TOTAL" % PKG)

    all_findings = [f for s in steps_out for f in s["findings"]]
    real = [f for f in all_findings if f.get("class") == "real"]
    signals = [f for f in all_findings if f.get("class") == "signal"]
    counts = {}
    for f in all_findings:
        counts[f["severity"]] = counts.get(f["severity"], 0) + 1
    if crash_lines:
        counts["critical"] = counts.get("critical", 0) + 1
        real.append({"kind": "crash", "severity": "critical", "class": "real",
                     "detail": crash_lines[0][:200]})

    report = {
        "device": device,
        "persona": {"id": persona.get("id"), "name_ar": persona.get("name_ar"), "name_en": persona.get("name_en")},
        "env": env,
        "notes": notes,
        "started_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(started / 1000)),
        "duration_s": int((now_ms() - started) / 1000),
        "steps": steps_out,
        "crashes": crash_lines,
        "meminfo_total": (mem or "").strip()[:400],
        "summary": {
            "steps": len(steps_out),
            "failed_steps": len([s for s in steps_out if not s["ok"]]),
            "slow_steps": len([s for s in steps_out if s["settle_ms"] > 3000]),
            "findings": counts,
            "real": len(real),
            "signals": len(signals),
            "real_by_kind": {k: len([f for f in real if f["kind"] == k]) for k in sorted({f["kind"] for f in real})},
            "signal_by_kind": {k: len([f for f in signals if f["kind"] == k]) for k in sorted({f["kind"] for f in signals})},
            "worst": min((f["severity"] for f in real), key=lambda s: SEV_ORDER.get(s, 9), default="none"),
            "crash": bool(crash_lines),
        },
    }
    with open(os.path.join(out_dir, "report.json"), "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=1)

    with open(os.path.join(out_dir, "summary.txt"), "w", encoding="utf-8") as f:
        f.write("%s | %s | %s\n" % (device.get("label"), device.get("os"), persona.get("id")))
        for k, v in report["summary"]["findings"].items():
            f.write("  %s: %s\n" % (k, v))
        for n in notes:
            f.write("  note: %s\n" % n)
    return report


# ---------------------------------------------------------------- matrix plan
def cmd_plan(args):
    cfg = load_json_arg(args.config)
    devices = cfg["devices"]
    want_d = [d.strip() for d in (args.devices or "").split(",") if d.strip()]
    want_p = [p.strip() for p in (args.personas or "").split(",") if p.strip() and p.strip() != "auto"]
    if want_d and "all" not in want_d:
        devices = [d for d in devices if d["id"] in want_d]
    include = []
    for d in devices:
        pid = d.get("persona")
        if want_p:
            if pid not in want_p:
                continue
        include.append({
            "id": d["id"], "label": d.get("label"), "os": d.get("os"), "api": d.get("api"),
            "target": d.get("target", "default"), "profile": d.get("profile", "pixel_2"),
            "size": d.get("size"), "dpi": d.get("dpi"), "locale": d.get("locale"),
            "font_scale": d.get("font_scale", 1.0), "ram_mb": d.get("ram_mb", 2048), "persona": pid,
        })
    print(json.dumps({"include": include}))


# ---------------------------------------------------------------- aggregate
def _worst(report):
    s = report.get("summary", {})
    if s.get("crash"):
        return "crash"
    return s.get("worst", "none")


SEV_AR = {"critical": "حرج", "major": "مهم", "minor": "بسيط", "info": "ملاحظة"}


def cmd_aggregate(args):
    root = args.artifacts
    reports = []
    for dirpath, _, files in os.walk(root):
        if "report.json" in files and os.path.basename(dirpath) != "":
            try:
                with open(os.path.join(dirpath, "report.json"), encoding="utf-8") as f:
                    reports.append((dirpath, json.load(f)))
            except Exception as e:
                log("bad report in %s: %s" % (dirpath, e))
    reports.sort(key=lambda r: (str(r[1]["device"].get("id")), str(r[1]["persona"].get("id"))))

    L = []
    L.append("# PhoneDive user-agent tests\n")
    L.append("Run: %s  " % os.environ.get("GITHUB_RUN_URL", "(local run)"))
    L.append("APK: %s\n" % os.environ.get("TESTED_APK", "(see artifacts)"))
    L.append("> **ملاحظة مهمة:** الاختبار بيشتغل على نسخة مبنية من نفس الكود (نفس التاج ونفس R8) "
             "بمعمارية x86_64 عشان تشتغل على المحاكي. نسخة الـrelease المنشورة arm-only "
             "(arm64-v8a + armeabi-v7a)، فمفيش اختبار حرفي على نفس ملف الـAPK.\n")
    L.append("**مشكلة حقيقية** = تراكب، نص مقطوع، شاشة فاضية، عنصر خارج الشاشة، خطوة فشلت، "
             "crash/ANR، أو شاشة بطيئة (>3s).  ")
    L.append("**إشارة** = عنصر أصغر من 48dp، حروف لامسة حد الخانة، تباين ضعيف — محتاجة نظرة على الصورة مش بالضرورة خطأ.\n")

    L.append("| # | جهاز | أندرويد | المقاس | الشخصية | مشاكل حقيقية | إشارات | أخطر مشكلة | crash/ANR |")
    L.append("|---|---|---|---|---|---|---|---|---|")
    for i, (_, r) in enumerate(reports, start=1):
        d, p, s = r["device"], r["persona"], r["summary"]
        L.append("| %d | %s | %s | %s @%s | %s | **%d** | %d | %s | %s |" % (
            i, d.get("label") or d.get("id"), d.get("os"), d.get("size"), d.get("dpi"),
            p.get("name_ar") or p.get("id"), s.get("real", 0), s.get("signals", 0),
            SEV_AR.get(_worst(r), _worst(r)), "نعم" if s.get("crash") else "لا"))
    L.append("")

    known_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "known-issues.json")
    if os.path.isfile(known_path):
        try:
            known = json.load(open(known_path, encoding="utf-8"))
        except Exception:
            known = []
        if known:
            L.append("## مشاكل حقيقية مؤكدة (اتشافتش آليًا لوحدها — اتراجعت على الصور)\n")
            for k in known:
                L.append("### %s\n" % k["title_ar"])
                L.append("- %s" % k["detail_ar"])
                L.append("- الأجهزة: %s" % k.get("devices", "-"))
                if k.get("screenshot"):
                    L.append("- الصورة: [%s](%s)" % (k["screenshot"].split("/")[-1], k["screenshot"]))
                L.append("")

    # real problems, worst first, priority screens first inside the same severity
    for i, (dirpath, r) in enumerate(reports, start=1):
        d, p, s = r["device"], r["persona"], r["summary"]
        rel = os.path.relpath(dirpath, root)
        L.append("## %d. %s - %s" % (i, d.get("label") or d.get("id"), p.get("name_ar") or p.get("id")))
        L.append("")
        L.append("- أندرويد %s (API %s)، %s بكثافة %s، لغة %s، حجم خط %s، رام المحاكي %sMB" % (
            d.get("os"), d.get("api"), d.get("size"), d.get("dpi"), d.get("locale"),
            d.get("font_scale"), d.get("ram_mb", 2048)))
        L.append("- الجهاز قال: %s" % r["env"].get("am_config", ""))
        L.append("- المدة %ss، الخطوات %s، خطوات فشلت %s، شاشات بطيئة %s، حقيقي %s، إشارات %s" % (
            r["duration_s"], s["steps"], s["failed_steps"], s["slow_steps"],
            s.get("real", 0), s.get("signals", 0)))
        if r.get("notes"):
            L.append("- ملاحظات: " + "; ".join(r["notes"]))
        if r.get("crashes"):
            L.append("- **crash/ANR في اللوج: %d**" % len(r["crashes"]))
        L.append("")

        real = [(st, f) for st in r["steps"] for f in st["findings"] if f.get("class") == "real"]
        real.sort(key=lambda x: (SEV_ORDER.get(x[1]["severity"], 9), 0 if x[1].get("priority_screen") else 1))
        if real:
            L.append("**المشاكل الحقيقية:**")
            L.append("")
            L.append("| الخطوة | الشاشة | النوع | التفصيل | الصورة |")
            L.append("|---|---|---|---|---|")
            for st, f in real[:40]:
                mark = "⭐ " if f.get("priority_screen") else ""
                L.append("| %02d %s | %s | %s | %s | [صورة](%s/%s) |" % (
                    st["n"], mark + st["label"], SEV_AR.get(f["severity"], f["severity"]), f["kind"],
                    (f.get("text", "") + " " + f.get("detail", "")).strip()[:90].replace("|", "/"),
                    rel, st["screenshot"]))
            L.append("")
        else:
            L.append("مفيش مشاكل حقيقية على الجهاز ده.\n")

        sig = s.get("signal_by_kind") or {}
        if sig:
            L.append("**إشارات (مش أخطاء):** " + ", ".join("%s=%d" % (k, v) for k, v in sig.items()) + "\n")

        L.append("<details><summary>كل الخطوات والصور</summary>\n")
        L.append("| خطوة | فعل | إيه اللي حصل | وقت الشاشة | الصورة |")
        L.append("|---|---|---|---|---|")
        for st in r["steps"]:
            L.append("| %02d | %s | %s | %.1fs | [%s](%s/%s) |" % (
                st["n"], st["act"], (st["detail"] or "")[:60].replace("|", "/"),
                st["settle_ms"] / 1000.0, st["screenshot"].split("/")[-1], rel, st["screenshot"]))
        L.append("\n</details>\n")

    md = "\n".join(L)
    with open(args.out, "w", encoding="utf-8") as f:
        f.write(md)
    with open(args.json_out, "w", encoding="utf-8") as f:
        json.dump([{"dir": os.path.relpath(d, root), "report": r} for d, r in reports], f, ensure_ascii=False, indent=1)
    log("wrote %s (%d runs)" % (args.out, len(reports)))


# ---------------------------------------------------------------- cli
def main():
    ap = argparse.ArgumentParser(description=__doc__)
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("prepare")
    p.add_argument("--device", required=True)
    p.add_argument("--apk", default="")

    p = sub.add_parser("run")
    p.add_argument("--device", required=True)
    p.add_argument("--config", required=True)
    p.add_argument("--persona", default="")
    p.add_argument("--apk", default="")
    p.add_argument("--out", required=True)
    p.add_argument("--keep-data", action="store_true")

    p = sub.add_parser("plan")
    p.add_argument("--config", required=True)
    p.add_argument("--devices", default="")
    p.add_argument("--personas", default="")

    p = sub.add_parser("aggregate")
    p.add_argument("--artifacts", required=True)
    p.add_argument("--out", default="report.md")
    p.add_argument("--json-out", default="report.json")

    args = ap.parse_args()
    if args.cmd == "prepare":
        print(json.dumps(prepare(load_json_arg(args.device), args.apk), indent=1))
    elif args.cmd == "plan":
        cmd_plan(args)
    elif args.cmd == "aggregate":
        cmd_aggregate(args)
    elif args.cmd == "run":
        device = load_json_arg(args.device)
        cfg = load_json_arg(args.config)
        pid = args.persona or device.get("persona")
        persona = cfg["personas"][pid]
        persona.setdefault("id", pid)
        report = run_persona(device, persona, cfg, args.out, args.apk, fresh=not args.keep_data)
        print(json.dumps(report["summary"], ensure_ascii=False))


if __name__ == "__main__":
    main()
