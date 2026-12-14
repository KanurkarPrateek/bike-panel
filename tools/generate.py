#!/usr/bin/env python3
"""
Turn a rider's settings (from the studio) into the files that make their APK:

  app/src/main/assets/config.json        the design, cleaned, plus the phone features it needs
  app/src/main/assets/display/*          the shared display engine
  app/src/main/res/values/strings.xml    app name
  app/src/main/res/drawable/ic_launcher_fg.xml   app icon in the rider's colour
  app/src/main/AndroidManifest.xml       only the permissions the design needs

Settings come from strangers on the internet, so every value is checked against a fixed list
or range and rebuilt from scratch; nothing from the input is copied through unchecked.

Usage: generate.py settings.json      (or "-" for stdin; no argument = default design)
"""
import json
import re
import shutil
import sys
from pathlib import Path
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parent.parent
MAIN = ROOT / "app" / "src" / "main"

# Keep in step with display/display.js (TEMPLATES and WIDGETS[].needs).
SLOTS = {
    "split": ["a", "b", "c", "m", "e"],
    "hero": ["a", "m", "b", "c"],
    "focus": ["a", "b", "c", "d"],
    "duo": ["a", "b", "c"],
}
NEEDS = {
    "speed": ["gps"], "arc": ["gps"], "turn": ["nav"], "map": ["gps", "internet"], "eta": ["nav"],
    "lean": ["gps", "motion"], "music": ["media"], "trip": ["gps"], "grid4": ["gps"], "clock": [],
    "compass": ["gps"], "odo": ["gps"], "alt": ["gps"], "battery": [], "engine": ["obd"], "none": [],
}
ICONS = {
    # 64×64 artwork, drawn inside the 108×108 adaptive icon. FG = the rider's accent colour.
    "gauge": [("stroke", "FG", 5, "M14,34a18,18 0 1,1 36,0"), ("stroke", "#FFFFFF", 4, "M32,34l10,-12"),
              ("fill", "#FFFFFF", 0, "M28,34a4,4 0 1,0 8,0a4,4 0 1,0 -8,0")],
    "road": [("stroke", "FG", 5, "M24,54L30,12M40,54L34,12"), ("stroke", "#FFFFFF", 3, "M32,18v6M32,30v6M32,42v6")],
    "arrow": [("stroke", "FG", 6, "M20,50V32a8,8 0 0,1 8,-8h14"), ("fill", "#FFFFFF", 0, "M38,14l12,10l-12,10z")],
    "bolt": [("fill", "FG", 0, "M36,8L18,36h12l-4,20l20,-30H34z")],
}
DEFAULT = {
    "appName": "Bike Panel", "icon": "gauge", "layout": "split",
    "widgets": {"a": "turn", "b": "speed", "c": "eta", "m": "map", "e": "music"},
    "theme": "dark", "accent": "#FFB547", "numberFont": "cond", "cornerRadius": 22, "mapStyle": "dark",
    "units": "kmh", "speedWarningKmh": 60, "statusBar": False, "speedSign": True,
    "bike": {"id": "other", "make": "Other", "model": "Other bike", "name": "", "gaugeMaxKmh": 160, "gears": 5, "redlineRpm": 9000},
}


class Bad(ValueError):
    pass


def one_of(v, allowed, what):
    if v not in allowed:
        raise Bad(f"{what} must be one of {sorted(allowed)}")
    return v


def int_in(v, lo, hi, what):
    if isinstance(v, bool) or not isinstance(v, (int, float)) or not lo <= v <= hi:
        raise Bad(f"{what} must be a number from {lo} to {hi}")
    return int(v)


def text(v, maxlen, what, allow_empty=True):
    if v is None:
        v = ""
    if not isinstance(v, str):
        raise Bad(f"{what} must be text")
    v = re.sub(r"\s+", " ", v).strip()
    if any(ord(c) < 32 or 0x202A <= ord(c) <= 0x202E or 0x2066 <= ord(c) <= 0x2069 for c in v):
        raise Bad(f"{what} has characters that aren't allowed")
    if len(v) > maxlen or (not v and not allow_empty):
        raise Bad(f"{what} must be 1 to {maxlen} characters")
    return v


def clean(raw):
    """Rebuild the settings from scratch, checking every field."""
    if not isinstance(raw, dict):
        raise Bad("settings must be a JSON object")
    d = {**DEFAULT, **raw}
    layout = one_of(d["layout"], SLOTS, "layout")
    widgets_in = d.get("widgets") or {}
    if not isinstance(widgets_in, dict):
        raise Bad("widgets must be an object")
    widgets = {s: one_of(widgets_in.get(s, "none"), NEEDS, f"widget {s}") for s in SLOTS[layout]}
    b = d.get("bike") or {}
    if not isinstance(b, dict):
        raise Bad("bike must be an object")
    bike = {
        "id": b.get("id", "other") if isinstance(b.get("id"), str) and re.fullmatch(r"[a-z0-9-]{1,40}", b.get("id", "")) else "other",
        "make": text(b.get("make"), 30, "bike make"),
        "model": text(b.get("model"), 30, "bike model"),
        "name": text(b.get("name"), 24, "bike name"),
        "gaugeMaxKmh": int_in(b.get("gaugeMaxKmh", 160), 80, 320, "speedometer range"),
        "gears": int_in(b.get("gears", 5), 1, 8, "gears"),
        "redlineRpm": int_in(b.get("redlineRpm", 9000), 3000, 18000, "redline"),
    }
    accent = d["accent"]
    if not isinstance(accent, str) or not re.fullmatch(r"#[0-9A-Fa-f]{6}", accent):
        raise Bad("accent must be a colour like #FFB547")
    out = {
        "app": "bike-panel", "version": 1,
        "appName": text(d["appName"], 20, "app name", allow_empty=False),
        "icon": one_of(d["icon"], ICONS, "icon"),
        "layout": layout, "widgets": widgets,
        "theme": one_of(d["theme"], {"dark", "oled", "day", "night"}, "theme"),
        "accent": accent.upper(),
        "numberFont": one_of(d["numberFont"], {"cond", "round", "mono"}, "number style"),
        "cornerRadius": int_in(d["cornerRadius"], 6, 30, "corner radius"),
        "mapStyle": one_of(d["mapStyle"], {"dark", "light"}, "map style"),
        "units": one_of(d["units"], {"kmh", "mph"}, "units"),
        "speedWarningKmh": int_in(d["speedWarningKmh"], 30, 150, "speed warning"),
        "statusBar": bool(d["statusBar"] is True),
        "speedSign": bool(d["speedSign"] is True),
        "bike": bike,
    }
    needs = {n for w in widgets.values() for n in NEEDS[w]}
    if out["statusBar"]:
        needs.add("gps")
    if needs & {"nav", "media"}:
        needs.add("listener")
    out["needs"] = sorted(needs)
    return out


def icon_xml(style, accent):
    paths = []
    for kind, color, width, data in ICONS[style]:
        c = accent if color == "FG" else color
        if kind == "fill":
            paths.append(f'        <path android:fillColor="{c}" android:pathData="{data}" />')
        else:
            paths.append(f'        <path android:strokeColor="{c}" android:strokeWidth="{width}" android:strokeLineCap="round"'
                         f' android:strokeLineJoin="round" android:fillColor="#00000000" android:pathData="{data}" />')
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
            '    <group android:translateX="22" android:translateY="22">\n' + "\n".join(paths) + "\n    </group>\n</vector>\n")


def manifest(needs):
    keep = []
    for line in (ROOT / "tools" / "AndroidManifest.template.xml").read_text().splitlines():
        m = re.search(r"need:(\w+)\s*-->\s*$", line)
        if m and m.group(1) not in needs:
            continue
        keep.append(line)
    return "\n".join(keep) + "\n"


def main():
    src = sys.argv[1] if len(sys.argv) > 1 else None
    raw = DEFAULT if src is None else json.loads(sys.stdin.read() if src == "-" else Path(src).read_text())
    cfg = clean(raw)

    assets = MAIN / "assets"
    if assets.exists():
        shutil.rmtree(assets)
    (assets / "display").mkdir(parents=True)
    for f in ("app.html", "display.css", "display.js"):
        shutil.copy(ROOT / "display" / f, assets / "display" / f)
    (assets / "config.json").write_text(json.dumps(cfg, indent=2, ensure_ascii=False))

    (MAIN / "res" / "values").mkdir(parents=True, exist_ok=True)
    name = escape(cfg["appName"]).replace("'", "\\'").replace('"', '\\"').replace("@", "\\@").replace("?", "\\?")
    (MAIN / "res" / "values" / "strings.xml").write_text(
        f'<resources>\n    <string name="app_name">{name}</string>\n</resources>\n', encoding="utf-8")
    (MAIN / "res" / "drawable").mkdir(parents=True, exist_ok=True)
    (MAIN / "res" / "drawable" / "ic_launcher_fg.xml").write_text(icon_xml(cfg["icon"], cfg["accent"]))
    (MAIN / "AndroidManifest.xml").write_text(manifest(set(cfg["needs"])))

    print(json.dumps({"appName": cfg["appName"], "needs": cfg["needs"], "layout": cfg["layout"]}))


if __name__ == "__main__":
    try:
        main()
    except (Bad, json.JSONDecodeError) as e:
        print(f"Invalid settings: {e}", file=sys.stderr)
        sys.exit(2)
