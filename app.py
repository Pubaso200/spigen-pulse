#!/usr/bin/env python3
"""Spigen Pulse — Flagship adaptive-FPS companion app for Spigen Audio SA-HP P10.

Features:
  - Real BLE GATT / RCSP control (ANC, 10-band DSP EQ, Gaming Mode, sleep timer, key remap)
  - Real PipeWire / BlueZ audio, codecs, volume/balance & AVRCP media
  - Native GTK4 VSync frame clock (60–120+ FPS adaptive to monitor refresh rate)
  - 7 hot-swappable studio themes + full Settings & Optimization panel
  - Legacy Compatibility Mode (zero animations, minimal CPU/GPU)
  - One-click Simple Mode toggle right beside Refresh
"""
from __future__ import annotations

import argparse
import json
import math
import os
import pathlib
import sys
import threading
import time

APP_DIR = pathlib.Path(__file__).resolve().parent
HERO_PATH = APP_DIR / "hero.png"
if str(APP_DIR) not in sys.path:
    sys.path.insert(0, str(APP_DIR))

import deps


def _parse_cli(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        prog="spigen-pulse",
        description="Native Linux companion app for Spigen Audio SA-HP P10 headphones.",
    )
    parser.add_argument(
        "--check", "--doctor",
        action="store_true",
        help="Check runtime dependencies and print the install command for this distro.",
    )
    parser.add_argument(
        "--mac",
        default="",
        help="Optional classic Bluetooth MAC override (otherwise auto-discovered).",
    )
    parser.add_argument(
        "--simple",
        action="store_true",
        help="Launch in Simple Mode for this session.",
    )
    parser.add_argument(
        "--legacy",
        action="store_true",
        help="Launch in Legacy Compatibility Mode (animations off) for this session.",
    )
    args, _unknown = parser.parse_known_args(argv)
    return args


_CLI_ARGS = _parse_cli(sys.argv[1:]) if __name__ == "__main__" else argparse.Namespace(
    check=False, mac="", simple=False, legacy=False
)

if __name__ == "__main__" and sys.platform == "win32":
    import win_app
    sys.exit(win_app.main(sys.argv[1:]))

if __name__ == "__main__":
    _missing_req, _missing_opt = deps.check_dependencies()
    if _CLI_ARGS.check:
        print(deps.format_report(_missing_req, _missing_opt))
        sys.exit(1 if _missing_req else 0)
    if _missing_req:
        print(deps.format_report(_missing_req, _missing_opt), file=sys.stderr)
        sys.exit(1)

import cairo
import dbus.mainloop.glib
import gi

dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)

gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
gi.require_version("GdkPixbuf", "2.0")
from gi.repository import Adw, Gdk, GdkPixbuf, Gio, GLib, Gtk, Pango
try:
    gi.require_version("Gst", "1.0")
    from gi.repository import Gst as _Gst
    _Gst.init(None)
except Exception:
    _Gst = None

import backend
import ble_ctrl
import themes

DEFAULT_SETTINGS: dict = {
    "simple_mode": False,
    "theme": "system",
    "legacy_mode": False,
    "fps_mode": "auto",          # "auto" | "60" | "120"
    "anim_intensity": "expressive",  # "subtle" | "balanced" | "expressive"
    "pause_unfocused": True,
    "hero_float": True,
    "particles": True,
    "harman_overlay": True,
    "poll_rate": "balanced",     # "fast" | "balanced" | "eco"
}

INTENSITY_MULT = {"subtle": 0.48, "balanced": 0.80, "expressive": 1.18}
POLL_MS = {"fast": 1000, "balanced": 1500, "eco": 3500}


def _lbl(text: str, css: str | list[str] = "", xalign: float = 0.0, wrap: bool = False) -> Gtk.Label:
    w = Gtk.Label(label=text, xalign=xalign)
    w.set_wrap(wrap)
    if isinstance(css, str) and css:
        w.add_css_class(css)
    elif isinstance(css, list):
        for c in css:
            w.add_css_class(c)
    return w


def _load_hero_surface(size: int) -> cairo.ImageSurface | None:
    if not HERO_PATH.is_file():
        return None
    try:
        pb = GdkPixbuf.Pixbuf.new_from_file_at_scale(str(HERO_PATH), size, size, True)
        if not pb.get_has_alpha():
            pb = pb.add_alpha(False, 0, 0, 0)
        pw, ph, rs = pb.get_width(), pb.get_height(), pb.get_rowstride()
        rgba = pb.get_pixels()
        buf = bytearray(pw * ph * 4)
        for y in range(ph):
            src_row = y * rs
            dst_row = y * pw * 4
            for x in range(pw):
                si = src_row + x * 4
                di = dst_row + x * 4
                a = rgba[si + 3]
                if a == 255:
                    buf[di] = rgba[si + 2]
                    buf[di + 1] = rgba[si + 1]
                    buf[di + 2] = rgba[si]
                    buf[di + 3] = 255
                elif a > 0:
                    buf[di] = (rgba[si + 2] * a + 127) // 255
                    buf[di + 1] = (rgba[si + 1] * a + 127) // 255
                    buf[di + 2] = (rgba[si] * a + 127) // 255
                    buf[di + 3] = a
        img = cairo.ImageSurface.create_for_data(buf, cairo.FORMAT_ARGB32, pw, ph, pw * 4)
        surf = cairo.ImageSurface(cairo.FORMAT_ARGB32, size, size)
        ctx = cairo.Context(surf)
        ctx.set_source_surface(img, (size - pw) / 2, (size - ph) / 2)
        ctx.paint()
        return surf
    except Exception:
        return None


def _lerp(cur: float, tgt: float, dt: float, rate: float = 9.0) -> float:
    return cur + (tgt - cur) * (1.0 - math.exp(-rate * dt))


def _fmt_db(val: float) -> str:
    if abs(val) < 0.05:
        return "0"
    if abs(val - round(val)) < 0.05:
        return f"{round(val):+d}"
    return f"{val:+.1f}"


class ThemeSwatch(Gtk.DrawingArea):
    """Tiny circular dual-tone theme preview dot."""

    def __init__(self, theme: themes.Theme) -> None:
        super().__init__()
        self.theme = theme
        self.set_content_width(24)
        self.set_content_height(24)
        self.set_draw_func(self._draw)

    def set_theme(self, theme: themes.Theme) -> None:
        self.theme = theme
        self.queue_draw()

    def _draw(self, _area, ctx: cairo.Context, w: int, h: int) -> None:
        cx, cy, r = w / 2, h / 2, min(w, h) / 2 - 1.5
        br, bg, bb = self.theme.bg_rgb
        ar, ag, ab = self.theme.accent_rgb
        ctx.set_source_rgb(br, bg, bb)
        ctx.arc(cx, cy, r, 0, 2 * math.pi)
        ctx.fill()
        ctx.set_source_rgb(ar, ag, ab)
        ctx.arc(cx, cy, r * 0.56, -math.pi * 0.75, math.pi * 0.25)
        ctx.fill()
        ctx.set_line_width(1.2)
        ctx.set_source_rgba(ar, ag, ab, 0.55)
        ctx.arc(cx, cy, r, 0, 2 * math.pi)
        ctx.stroke()
        if self.theme.frosted:
            ctx.set_line_width(1.4)
            ctx.set_source_rgba(1.0, 1.0, 1.0, 0.62)
            ctx.arc(cx, cy, r - 1.5, -math.pi * 0.9, -math.pi * 0.15)
            ctx.stroke()


class HeadphoneStage(Gtk.DrawingArea):
    """Liquid-smooth VSync-driven SA-HP P10 hero with reactive acoustic field rings."""

    def __init__(self, size: int = 198, theme: themes.Theme = themes.THEMES[0]) -> None:
        super().__init__()
        self._size = size
        self.set_content_width(size)
        self.set_content_height(size)
        self.theme = theme
        self.connected = False
        self.anc_key = "off"
        self.legacy = False
        self.intensity = 1.18
        self.hero_float = True
        self.show_particles = True

        # Smooth interpolated state
        self._phase = 0.0
        self._anc_blend = 0.0
        self._trans_blend = 0.0
        self._conn_blend = 0.0
        self._ripple = 1.0
        self._conn_burst = 1.0
        self._was_connected = False
        self._hero = _load_hero_surface(int(size * 0.85))
        self.set_draw_func(self._draw)

    def set_theme(self, theme: themes.Theme) -> None:
        self.theme = theme
        self.queue_draw()

    def set_stage_size(self, size: int) -> None:
        if size == self._size:
            return
        self._size = size
        self.set_content_width(size)
        self.set_content_height(size)
        self._hero = _load_hero_surface(int(size * 0.85))
        self.queue_resize()
        self.queue_draw()

    def set_options(self, legacy: bool, intensity_key: str, hero_float: bool, particles: bool) -> None:
        self.legacy = legacy
        self.intensity = INTENSITY_MULT.get(intensity_key, 1.0)
        self.hero_float = hero_float
        self.show_particles = particles
        if legacy:
            self._ripple = 1.0
            self._conn_burst = 1.0
            self._anc_blend = 1.0 if (self.connected and self.anc_key not in ("off", "transparency")) else 0.0
            self._trans_blend = 1.0 if (self.connected and self.anc_key == "transparency") else 0.0
            self._conn_blend = 1.0 if self.connected else 0.0
        self.queue_draw()

    def set_state(self, connected: bool, anc_key: str) -> None:
        changed = (anc_key != self.anc_key)
        just_connected = connected and not self._was_connected
        self.connected = connected
        self._was_connected = connected
        self.anc_key = anc_key
        if changed and not self.legacy:
            self._ripple = 0.0  # Trigger smooth expanding pulse burst!
        if just_connected and not self.legacy:
            self._conn_burst = 0.0  # Connection handshake echo burst
        if self.legacy:
            self._anc_blend = 1.0 if (connected and anc_key not in ("off", "transparency")) else 0.0
            self._trans_blend = 1.0 if (connected and anc_key == "transparency") else 0.0
            self._conn_blend = 1.0 if connected else 0.0
            self._ripple = 1.0
            self._conn_burst = 1.0
        self.queue_draw()

    def advance(self, dt: float) -> bool:
        """Advance smooth physics/wave phase by real VSync dt (seconds)."""
        if self.legacy:
            return False
        t_anc = 1.0 if (self.connected and self.anc_key not in ("off", "transparency")) else 0.0
        t_tr = 1.0 if (self.connected and self.anc_key == "transparency") else 0.0
        t_conn = 1.0 if self.connected else 0.0

        prev_anc, prev_tr, prev_conn = self._anc_blend, self._trans_blend, self._conn_blend
        self._anc_blend = t_anc if abs(t_anc - self._anc_blend) < 0.002 else _lerp(self._anc_blend, t_anc, dt, 6.5)
        self._trans_blend = t_tr if abs(t_tr - self._trans_blend) < 0.002 else _lerp(self._trans_blend, t_tr, dt, 6.5)
        self._conn_blend = t_conn if abs(t_conn - self._conn_blend) < 0.002 else _lerp(self._conn_blend, t_conn, dt, 5.5)

        blending = (
            self._anc_blend != prev_anc
            or self._trans_blend != prev_tr
            or self._conn_blend != prev_conn
        )
        rippling = self._ripple < 1.0
        bursting = self._conn_burst < 1.0
        continuously_animating = (
            self._anc_blend > 0.01
            or self._trans_blend > 0.01
            or (self.hero_float and self.connected)
            or not self.connected
            or (self.connected and self.show_particles)
        )

        if not (blending or rippling or bursting or continuously_animating):
            return False

        speed = 0.95 + 0.85 * self._anc_blend + 0.45 * self._trans_blend
        self._phase = (self._phase + dt * speed * (0.7 + 0.3 * self.intensity)) % (200 * math.pi)
        if rippling:
            self._ripple = min(1.0, self._ripple + dt * 1.45)
        if bursting:
            self._conn_burst = min(1.0, self._conn_burst + dt * 1.15)

        self.queue_draw()
        return True

    def _draw(self, _area, ctx: cairo.Context, w: int, h: int) -> None:
        cx, cy = w / 2, h / 2
        max_r = min(w, h) / 2 - 4
        ar, ag, ab = self.theme.accent_rgb
        fr, fg, fb = self.theme.fg_rgb

        # Ambient radial spotlight glow (scales smoothly with active ANC + connect flare)
        base_glow = (0.14 if not self.theme.is_light else 0.08) * (0.45 + 0.55 * self._conn_blend)
        burst_flare = 0.12 * (1.0 - self._conn_burst) if (not self.legacy and self._conn_burst < 1.0) else 0.0
        glow_a = min(0.55, base_glow + 0.14 * self._anc_blend + 0.09 * self._trans_blend + burst_flare)
        glow = cairo.RadialGradient(cx, cy, max_r * 0.08, cx, cy, max_r * 0.98)
        glow.add_color_stop_rgba(0.0, ar, ag, ab, glow_a)
        glow.add_color_stop_rgba(0.55, ar, ag, ab, glow_a * 0.32)
        glow.add_color_stop_rgba(1.0, ar, ag, ab, 0.0)
        ctx.set_source(glow)
        ctx.arc(cx, cy, max_r, 0, 2 * math.pi)
        ctx.fill()

        # Calm resting hairline ring
        ctx.set_line_width(1.0)
        ctx.set_source_rgba(fr, fg, fb, 0.10 + 0.06 * self._conn_blend)
        ctx.arc(cx, cy, max_r - 6, 0, 2 * math.pi)
        ctx.stroke()

        # Disconnected radar search sweep
        if not self.legacy and self._conn_blend < 0.85:
            scan_a = (1.0 - self._conn_blend) * 0.30 * self.intensity
            ctx.set_line_width(2.0)
            ctx.set_line_cap(cairo.LINE_CAP_ROUND)
            start = self._phase * 1.15 - math.pi / 2
            ctx.set_source_rgba(ar, ag, ab, min(0.45, scan_a))
            ctx.arc(cx, cy, max_r - 8, start, start + math.radians(76))
            ctx.stroke()
            ctx.set_line_width(1.1)
            ctx.set_source_rgba(ar, ag, ab, min(0.30, scan_a * 0.55))
            ctx.arc(cx, cy, max_r - 8, start - math.radians(110), start - math.radians(68))
            ctx.stroke()
            hx = cx + math.cos(start + math.radians(76)) * (max_r - 8)
            hy = cy + math.sin(start + math.radians(76)) * (max_r - 8)
            ctx.set_source_rgba(ar, ag, ab, min(0.9, scan_a * 2.1))
            ctx.arc(hx, hy, 3.0, 0, 2 * math.pi)
            ctx.fill()

        # Slow counter-rotating ambient highlight arc when connected
        if not self.legacy and self._conn_blend > 0.05:
            ctx.set_line_width(1.6)
            ctx.set_line_cap(cairo.LINE_CAP_ROUND)
            ctx.set_source_rgba(ar, ag, ab, 0.34 * self._conn_blend)
            ctx.arc(cx, cy, max_r - 6, -self._phase * 0.55, -self._phase * 0.55 + math.radians(96))
            ctx.stroke()

        # Connection handshake burst (double expanding echo)
        if not self.legacy and self._conn_burst < 1.0:
            t = self._conn_burst
            e = 1.0 - (1.0 - t) ** 3
            ctx.set_line_width(2.8 * (1.0 - 0.55 * t))
            ctx.set_source_rgba(ar, ag, ab, (1.0 - t) ** 1.7 * 0.78)
            ctx.arc(cx, cy, max_r * (0.52 + 0.48 * e), 0, 2 * math.pi)
            ctx.stroke()
            if t > 0.16:
                t2 = (t - 0.16) / 0.84
                e2 = 1.0 - (1.0 - t2) ** 3
                ctx.set_line_width(1.6 * (1.0 - 0.5 * t2))
                ctx.set_source_rgba(ar, ag, ab, (1.0 - t2) ** 1.8 * 0.48)
                ctx.arc(cx, cy, max_r * (0.46 + 0.48 * e2), 0, 2 * math.pi)
                ctx.stroke()

        # Orbital motes circling the stage while connected
        if not self.legacy and self.connected and self.show_particles and self._conn_blend > 0.1:
            for p in range(5):
                direction = 1.0 if p % 2 == 0 else -1.0
                ang = self._phase * (0.34 + 0.10 * p) * direction + p * 1.2566
                pr = max_r - 5 - (p % 3) * 6.5
                ping = 0.5 + 0.5 * math.sin(self._phase * 0.9 + p * 1.7)
                px = cx + math.cos(ang) * pr
                py = cy + math.sin(ang) * pr
                ctx.set_source_rgba(ar, ag, ab, self._conn_blend * (0.18 + 0.30 * ping))
                ctx.arc(px, py, 1.1 + 0.7 * ping, 0, 2 * math.pi)
                ctx.fill()

        # Mode-change double-wave expanding ripple burst
        if not self.legacy and self._ripple < 1.0:
            e = 1.0 - (1.0 - self._ripple) ** 3
            rr = max_r * (0.42 + 0.58 * e)
            ra = (1.0 - self._ripple) ** 1.6 * 0.65 * self.intensity
            ctx.set_line_width(2.2 * (1.0 - 0.6 * self._ripple))
            ctx.set_source_rgba(ar, ag, ab, min(0.85, ra))
            ctx.arc(cx, cy, rr, 0, 2 * math.pi)
            ctx.stroke()
            if self._ripple > 0.14:
                r2 = min(1.0, (self._ripple - 0.14) / 0.86)
                e2 = 1.0 - (1.0 - r2) ** 3
                rr2 = max_r * (0.36 + 0.54 * e2)
                ra2 = (1.0 - r2) ** 1.8 * 0.42 * self.intensity
                ctx.set_line_width(1.4 * (1.0 - 0.5 * r2))
                ctx.set_source_rgba(ar, ag, ab, min(0.65, ra2))
                ctx.arc(cx, cy, rr2, 0, 2 * math.pi)
                ctx.stroke()

        # Subtle breathing outer aura when connected (even with ANC Off)
        if not self.legacy and self._conn_blend > 0.05 and self._anc_blend < 0.2 and self._trans_blend < 0.2:
            breath = (math.sin(self._phase * 0.9) + 1.0) * 0.5
            ctx.set_line_width(1.2)
            ctx.set_source_rgba(ar, ag, ab, self._conn_blend * (0.06 + 0.12 * breath))
            ctx.arc(cx, cy, max_r - 3 + breath * 2.5 * self.intensity, 0, 2 * math.pi)
            ctx.stroke()

        # ── Noise Cancelling Harmonic Shield Rings ───────────────────────────
        if self._anc_blend > 0.01:
            amp = 2.6 * self.intensity
            for i in range(3):
                wave = math.sin(self._phase * 1.35 - i * 1.15)
                r = max_r - 2 - i * 9.5 + wave * (amp if not self.legacy else 0.0)
                a = self._anc_blend * (0.34 - i * 0.08) * (0.80 + 0.20 * wave)
                ctx.set_line_width(1.35 if i == 0 else 0.9)
                ctx.set_source_rgba(ar, ag, ab, max(0.0, a))
                ctx.arc(cx, cy, max(4.0, r), 0, 2 * math.pi)
                ctx.stroke()

            # Dual counter-rotating precision orbital arcs
            ctx.set_line_cap(cairo.LINE_CAP_ROUND)
            ang1 = self._phase * 0.95
            ctx.set_line_width(2.2)
            ctx.set_source_rgba(ar, ag, ab, 0.85 * self._anc_blend)
            ctx.arc(cx, cy, max_r, ang1, ang1 + math.pi * 0.58)
            ctx.stroke()

            ang2 = -self._phase * 0.62 + math.pi
            ctx.set_line_width(1.4)
            ctx.set_source_rgba(ar, ag, ab, 0.50 * self._anc_blend)
            ctx.arc(cx, cy, max_r - 5, ang2, ang2 + math.pi * 0.34)
            ctx.stroke()

            # Soft glowing comet tail dot on primary orbital arc
            if not self.legacy and self.show_particles:
                hx = cx + math.cos(ang1 + math.pi * 0.58) * max_r
                hy = cy + math.sin(ang1 + math.pi * 0.58) * max_r
                ctx.set_source_rgba(ar, ag, ab, 0.95 * self._anc_blend)
                ctx.arc(hx, hy, 3.0, 0, 2 * math.pi)
                ctx.fill()
                for p in range(4):
                    pa = self._phase * (0.45 + 0.14 * p) + p * (math.pi * 0.5)
                    pr = max_r - 12 - (p % 2) * 8
                    px = cx + math.cos(pa) * pr
                    py = cy + math.sin(pa) * pr
                    ctx.set_source_rgba(ar, ag, ab, 0.32 * self._anc_blend)
                    ctx.arc(px, py, 1.7, 0, 2 * math.pi)
                    ctx.fill()

        # ── Transparency Ambient Pass-Through Waves ──────────────────────────
        if self._trans_blend > 0.01:
            ctx.set_line_cap(cairo.LINE_CAP_ROUND)
            for i in range(3):
                wave = (math.sin(self._phase * 1.15 - i * 1.4) + 1.0) * 0.5
                r = max_r - 18 + i * 8.5 + wave * (3.5 * self.intensity if not self.legacy else 0.0)
                ctx.set_dash([5.0, 7.5], -self._phase * 12.0 if not self.legacy else 0.0)
                ctx.set_line_width(1.25)
                ctx.set_source_rgba(ar, ag, ab, self._trans_blend * (0.42 - i * 0.11))
                ctx.arc(cx, cy, r, 0, 2 * math.pi)
                ctx.stroke()
            ctx.set_dash([])

        # ── Real SA-HP P10 Product Photo with gentle floating motion ─────────
        if self._hero is not None:
            hw, hh = self._hero.get_width(), self._hero.get_height()
            bob = 0.0
            if not self.legacy and self.hero_float and self.connected:
                bob = math.sin(self._phase * 0.72) * 2.4 * self.intensity
            ctx.set_source_surface(self._hero, cx - hw / 2, cy - hh / 2 + bob)
            ctx.paint_with_alpha(0.46 + 0.52 * self._conn_blend)


class BatteryRing(Gtk.DrawingArea):
    """Smooth arc-interpolated circular battery gauge with tick ring, arc head glow,
    charging comet sweep and low-battery tint."""

    def __init__(self, size: int = 56, theme: themes.Theme = themes.THEMES[0]) -> None:
        super().__init__()
        self.set_content_width(size)
        self.set_content_height(size)
        self.theme = theme
        self.pct: int | None = None
        self.charging = False
        self.legacy = False
        self._display_pct = 0.0
        self._pulse = 0.0
        self._comet = 0.0
        self.set_draw_func(self._draw)

    def set_theme(self, theme: themes.Theme) -> None:
        self.theme = theme
        self.queue_draw()

    def set_legacy(self, legacy: bool) -> None:
        self.legacy = legacy
        if legacy:
            if self.pct is not None:
                self._display_pct = float(self.pct)
            self._pulse = 0.0
            self._comet = 0.0
        self.queue_draw()

    def set_battery(self, pct: int | None, charging: bool = False, legacy: bool = False) -> None:
        self.pct = pct
        self.charging = charging
        self.legacy = legacy
        if legacy:
            if pct is not None:
                self._display_pct = float(pct)
            self._pulse = 0.0
            self._comet = 0.0
        self.queue_draw()

    def advance(self, dt: float) -> None:
        if self.legacy:
            return
        target = float(self.pct) if self.pct is not None else 0.0
        dirty = False
        if abs(self._display_pct - target) > 0.08:
            self._display_pct = _lerp(self._display_pct, target, dt, 7.0)
            dirty = True
        if self.charging:
            self._pulse = (self._pulse + dt * 3.0) % (2 * math.pi)
            self._comet = (self._comet + dt * 1.55) % (2 * math.pi)
            dirty = True
        if dirty:
            self.queue_draw()

    def _draw(self, _area, ctx: cairo.Context, w: int, h: int) -> None:
        cx, cy, r = w / 2, h / 2, min(w, h) / 2 - 4
        ar, ag, ab = self.theme.accent_rgb
        fr, fg, fb = self.theme.fg_rgb
        # Faint 24-tick outer ring (every 6th longer)
        for i in range(24):
            a = math.radians(i * 15.0 - 90.0)
            r1 = r + 1.6
            r0 = r1 - (3.0 if i % 6 == 0 else 1.5)
            ctx.set_line_width(0.9)
            ctx.set_source_rgba(fr, fg, fb, 0.17 if i % 6 == 0 else 0.09)
            ctx.move_to(cx + math.cos(a) * r0, cy + math.sin(a) * r0)
            ctx.line_to(cx + math.cos(a) * r1, cy + math.sin(a) * r1)
            ctx.stroke()
        ctx.set_line_width(2.6)
        ctx.set_line_cap(cairo.LINE_CAP_ROUND)
        ctx.set_source_rgba(fr, fg, fb, 0.11)
        ctx.arc(cx, cy, r, 0, 2 * math.pi)
        ctx.stroke()
        if self.pct is not None:
            arc_r, arc_g, arc_b = ar, ag, ab
            if not self.charging and self.pct <= 15:
                arc_r, arc_g, arc_b = 1.0, 0.35, 0.37
            elif not self.charging and self.pct <= 30:
                arc_r, arc_g, arc_b = 1.0, 0.69, 0.13
            frac = max(0.0, min(1.0, self._display_pct / 100.0))
            alpha = (0.72 + 0.28 * math.sin(self._pulse)) if (self.charging and not self.legacy) else 1.0
            ctx.set_source_rgba(arc_r, arc_g, arc_b, alpha)
            ctx.arc(cx, cy, r, -math.pi / 2, -math.pi / 2 + 2 * math.pi * frac)
            ctx.stroke()
            if not self.legacy and frac > 0.01:
                end = -math.pi / 2 + 2 * math.pi * frac
                hx = cx + math.cos(end) * r
                hy = cy + math.sin(end) * r
                halo = cairo.RadialGradient(hx, hy, 0, hx, hy, 5.5)
                halo.add_color_stop_rgba(0.0, arc_r, arc_g, arc_b, 0.66)
                halo.add_color_stop_rgba(0.5, arc_r, arc_g, arc_b, 0.22)
                halo.add_color_stop_rgba(1.0, arc_r, arc_g, arc_b, 0.0)
                ctx.set_source(halo)
                ctx.arc(hx, hy, 5.5, 0, 2 * math.pi)
                ctx.fill()
                ctx.set_source_rgba(arc_r, arc_g, arc_b, 1.0)
                ctx.arc(hx, hy, 1.9, 0, 2 * math.pi)
                ctx.fill()
            if not self.legacy and self.charging:
                deg = math.degrees(self._comet)
                ctx.set_line_width(2.6)
                ctx.set_source_rgba(fr, fg, fb, 0.58)
                ctx.arc(cx, cy, r, math.radians(deg), math.radians(deg + 46))
                ctx.stroke()
                ctx.set_line_width(1.6)
                ctx.set_source_rgba(ar, ag, ab, 0.82)
                ctx.arc(cx, cy, r, math.radians(deg + 22), math.radians(deg + 48))
                ctx.stroke()
        txt = f"⚡{self.pct}" if (self.charging and self.pct is not None) else (f"{self.pct}%" if self.pct is not None else "--")
        ctx.select_font_face("Maple Mono NF", cairo.FONT_SLANT_NORMAL, cairo.FONT_WEIGHT_BOLD)
        ctx.set_font_size(10.5)
        ext = ctx.text_extents(txt)
        ctx.set_source_rgba(fr, fg, fb, 0.96 if self.pct is not None else 0.42)
        ctx.move_to(cx - ext.width / 2 - ext.x_bearing, cy - ext.height / 2 - ext.y_bearing)
        ctx.show_text(txt)


class EqCurveGraph(Gtk.DrawingArea):
    """Smooth spring-interpolated Cairo EQ response curve with optional Harman overlay,
    flowing signal pulse, breathing nodes and live transition halos."""

    def __init__(self, theme: themes.Theme = themes.THEMES[0]) -> None:
        super().__init__()
        self.set_content_height(104)
        self.set_hexpand(True)
        self.theme = theme
        self.harman_overlay = True
        self.legacy = False
        self._phase = 0.0
        self._target = [0.0] * 10
        self._display = [0.0] * 10
        self.set_draw_func(self._draw)

    def set_theme(self, theme: themes.Theme) -> None:
        self.theme = theme
        self.queue_draw()

    def set_harman(self, on: bool) -> None:
        self.harman_overlay = on
        self.queue_draw()

    def set_legacy(self, legacy: bool) -> None:
        self.legacy = legacy
        if legacy:
            self._display = list(self._target)
        self.queue_draw()

    def set_gains(self, gains: list[float], instant: bool = False) -> None:
        self._target = list(gains)
        if instant:
            self.legacy = True
            self._display = list(gains)
        elif self.legacy:
            self.legacy = False
        self.queue_draw()

    def advance(self, dt: float) -> bool:
        if self.legacy:
            return False
        self._phase = (self._phase + dt * 0.85) % (2 * math.pi)
        for i in range(10):
            diff = self._target[i] - self._display[i]
            if abs(diff) > 0.01:
                self._display[i] = _lerp(self._display[i], self._target[i], dt, 13.0)
            else:
                self._display[i] = self._target[i]
        self.queue_draw()
        return True

    def _point_on_curve(self, u: float, pad_x: float, gw: float, mid_y: float, gh: float) -> tuple[float, float]:
        seg = max(0.0, min(8.9999, u * 9.0))
        i = int(seg)
        t = seg - i
        x0 = pad_x + (i / 9.0) * gw
        x1 = pad_x + ((i + 1) / 9.0) * gw
        mx = (x0 + x1) / 2
        y0 = mid_y - (self._display[i] / 8.0) * (gh / 2)
        y1 = mid_y - (self._display[i + 1] / 8.0) * (gh / 2)
        u1 = 1.0 - t
        x = u1 * u1 * u1 * x0 + 3 * u1 * u1 * t * mx + 3 * u1 * t * t * mx + t * t * t * x1
        y = u1 * u1 * u1 * y0 + 3 * u1 * u1 * t * y0 + 3 * u1 * t * t * y1 + t * t * t * y1
        return x, y

    def _draw(self, _area, ctx: cairo.Context, w: int, h: int) -> None:
        pad_x, pad_y = 18.0, 14.0
        gw, gh = max(10.0, w - 2 * pad_x), max(10.0, h - 2 * pad_y)
        mid_y = pad_y + gh / 2
        ar, ag, ab = self.theme.accent_rgb
        fr, fg, fb = self.theme.fg_rgb
        br, bg, bb = self.theme.bg_rgb

        def pt(idx: int, db: float) -> tuple[float, float]:
            return pad_x + (idx / 9.0) * gw, mid_y - (max(-8.0, min(8.0, db)) / 8.0) * (gh / 2)

        # Vertical band guides
        for i in range(10):
            x = pad_x + (i / 9.0) * gw
            ctx.set_line_width(0.8)
            ctx.set_source_rgba(fr, fg, fb, 0.06 if 0 < i < 9 else 0.11)
            ctx.move_to(x, pad_y)
            ctx.line_to(x, h - pad_y)
            ctx.stroke()

        for db, alpha in [(8, 0.06), (0, 0.14), (-8, 0.06)]:
            _, y = pt(0, db)
            ctx.set_line_width(1.0)
            ctx.set_source_rgba(fr, fg, fb, alpha)
            ctx.move_to(pad_x, y)
            ctx.line_to(w - pad_x, y)
            ctx.stroke()

        if self.harman_overlay:
            harman = ble_ctrl.HW_EQ_PRESETS["Harman"]
            ctx.set_dash([3.0, 5.0], -self._phase * 3.0 if not self.legacy else 0.0)
            ctx.set_line_width(1.0)
            ctx.set_source_rgba(fr, fg, fb, 0.24)
            hp = [pt(i, harman[i]) for i in range(10)]
            ctx.move_to(*hp[0])
            for i in range(9):
                mx = (hp[i][0] + hp[i + 1][0]) / 2
                ctx.curve_to(mx, hp[i][1], mx, hp[i + 1][1], *hp[i + 1])
            ctx.stroke()
            ctx.set_dash([])

        pts = [pt(i, self._display[i]) for i in range(10)]
        ctx.move_to(pts[0][0], mid_y)
        ctx.line_to(*pts[0])
        for i in range(9):
            mx = (pts[i][0] + pts[i + 1][0]) / 2
            ctx.curve_to(mx, pts[i][1], mx, pts[i + 1][1], *pts[i + 1])
        ctx.line_to(pts[-1][0], mid_y)
        ctx.close_path()
        grad = cairo.LinearGradient(0, pad_y, 0, h - pad_y)
        grad.add_color_stop_rgba(0.0, ar, ag, ab, 0.20)
        grad.add_color_stop_rgba(0.5, ar, ag, ab, 0.02)
        grad.add_color_stop_rgba(1.0, ar, ag, ab, 0.14)
        ctx.set_source(grad)
        ctx.fill()

        # Soft glowing halo under the live EQ curve (breathes gently)
        glow_pulse = 1.0 if self.legacy else (0.82 + 0.18 * math.sin(self._phase * 2.0))
        ctx.set_line_width(6.0)
        ctx.set_source_rgba(ar, ag, ab, 0.16 * glow_pulse)
        ctx.move_to(*pts[0])
        for i in range(9):
            mx = (pts[i][0] + pts[i + 1][0]) / 2
            ctx.curve_to(mx, pts[i][1], mx, pts[i + 1][1], *pts[i + 1])
        ctx.stroke()

        ctx.set_line_width(2.2)
        ctx.set_source_rgba(ar, ag, ab, 0.96)
        ctx.move_to(*pts[0])
        for i in range(9):
            mx = (pts[i][0] + pts[i + 1][0]) / 2
            ctx.curve_to(mx, pts[i][1], mx, pts[i + 1][1], *pts[i + 1])
        ctx.stroke()

        # Flowing signal pulse travelling along the curve
        if not self.legacy:
            u = (self._phase / (2 * math.pi)) % 1.0
            px, py = self._point_on_curve(u, pad_x, gw, mid_y, gh)
            halo = cairo.RadialGradient(px, py, 0, px, py, 11.0)
            halo.add_color_stop_rgba(0.0, ar, ag, ab, 0.66)
            halo.add_color_stop_rgba(0.45, ar, ag, ab, 0.18)
            halo.add_color_stop_rgba(1.0, ar, ag, ab, 0.0)
            ctx.set_source(halo)
            ctx.arc(px, py, 11.0, 0, 2 * math.pi)
            ctx.fill()
            ctx.set_source_rgba(ar, ag, ab, 1.0)
            ctx.arc(px, py, 2.4, 0, 2 * math.pi)
            ctx.fill()
            ctx.set_source_rgba(fr, fg, fb, 0.92)
            ctx.arc(px, py, 1.1, 0, 2 * math.pi)
            ctx.fill()

        for i, (x, y) in enumerate(pts):
            if not self.legacy:
                breath = 0.5 + 0.5 * math.sin(self._phase * 1.6 + i * 0.55)
                ctx.set_source_rgba(ar, ag, ab, 0.10 + 0.12 * breath)
                ctx.arc(x, y, 4.4 + 1.4 * breath, 0, 2 * math.pi)
                ctx.fill()
                diff = abs(self._target[i] - self._display[i])
                if diff > 0.05:
                    ring = min(1.0, diff / 2.5)
                    ctx.set_line_width(1.2)
                    ctx.set_source_rgba(ar, ag, ab, 0.62 * ring)
                    ctx.arc(x, y, 6.0 + 5.0 * ring, 0, 2 * math.pi)
                    ctx.stroke()
            ctx.set_source_rgb(br, bg, bb)
            ctx.arc(x, y, 4.4, 0, 2 * math.pi)
            ctx.fill()
            ctx.set_source_rgba(ar, ag, ab, 0.98)
            ctx.arc(x, y, 2.8, 0, 2 * math.pi)
            ctx.fill()


class SpigenPulseWindow(Adw.ApplicationWindow):
    def __init__(self, app: Adw.Application, css_provider: Gtk.CssProvider) -> None:
        super().__init__(application=app, title="Spigen Pulse")
        Gtk.Window.set_default_icon_name("spigen-pulse")
        self.set_icon_name("spigen-pulse")
        self.set_default_size(820, 760)
        self.set_size_request(680, 580)
        self._css_provider = css_provider

        saved = backend.load_settings()
        self.settings = {**DEFAULT_SETTINGS, **(saved if isinstance(saved, dict) else {})}
        if _CLI_ARGS.simple:
            self.settings["simple_mode"] = True
        if _CLI_ARGS.legacy:
            self.settings["legacy_mode"] = True
        self.theme = themes.resolve_theme(str(self.settings["theme"]))
        self.simple_mode = bool(self.settings["simple_mode"])

        hint_mac = (
            _CLI_ARGS.mac
            or os.environ.get("SPIGEN_MAC", "")
            or str(self.settings.get("target_mac", ""))
        ).strip().upper()
        ble_hint = str(self.settings.get("ble_mac_hint", "")).strip().upper() or hint_mac

        self.cache = backend.HardwareCache(hint_mac=hint_mac)
        self.snap = backend.DeviceSnapshot()
        self.ble_state = ble_ctrl.BleState()
        self.ble = ble_ctrl.SpigenBleController(self._on_ble_state, hint_mac=ble_hint)

        self._polling = False
        self._syncing = False
        self._closed = False
        self._deep_next = True
        self._tick_n = 0
        self._last_profile_sig: tuple = ()
        self._last_info_sig: tuple = ()
        self._vol_timer: int | None = None
        self._eq_timer: int | None = None
        self._eq_touch_until: float = 0.0
        self._eq_touch_ms: float = 1.8
        self._copy_timer: int | None = None
        self._poll_source_id: int | None = None
        self._last_anc_group = "off"
        self._last_balance = 0.0
        self._vol_optimistic: int | None = None
        self._vol_optimistic_until = 0.0

        # VSync frame-clock state
        self._tick_cb_id: int | None = None
        self._last_frame_us: int = 0
        self._next_draw_us: float = 0.0
        self._fps_frames = 0
        self._fps_window_start = time.monotonic()
        self._measured_fps = 0.0
        self._monitor_hz = 60.0

        self._tab_btns: dict[str, Gtk.Button] = {}
        self._anc_top_btns: dict[str, Gtk.Button] = {}
        self._scene_btns: dict[str, Gtk.Button] = {}
        self._level_btns: dict[int, Gtk.Button] = {}
        self._simple_anc_btns: dict[str, Gtk.Button] = {}
        self._codec_btns: dict[str, Gtk.Button] = {}
        self._sleep_btns: dict[int, Gtk.Button] = {}
        self._theme_btns: dict[str, Gtk.Button] = {}
        self._theme_swatches: dict[str, ThemeSwatch] = {}
        self._system_theme_sub: Gtk.Label | None = None
        self._gtk_css_monitor: Gio.FileMonitor | None = None
        self._style_sig_ids: list[int] = []
        self._system_reload_timer: int | None = None
        self._fps_btns: dict[str, Gtk.Button] = {}
        self._intensity_btns: dict[str, Gtk.Button] = {}
        self._poll_btns: dict[str, Gtk.Button] = {}
        self._eq_scales: list[Gtk.Scale] = []
        self._eq_val_lbls: list[Gtk.Label] = []
        self._remap_drops: dict[tuple[int, int], Gtk.DropDown] = {}
        self._pro_wide: bool | None = None
        self._hero_wide_structure: bool | None = None
        self._scene_wide: bool | None = None
        self._simple_wide: bool | None = None
        self._wide_threshold = 1040

        root = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        root.add_css_class("sp-ground")
        self.set_content(root)

        # Header bar with Simple toggle right beside Refresh
        header = Adw.HeaderBar()
        header.add_css_class("sp-header")
        header.set_show_title(False)

        brand = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        brand.append(_lbl("SPIGEN PULSE", "sp-brand"))
        brand.append(_lbl("SA-HP P10", "sp-brand-sub"))
        brand.set_tooltip_text("Spigen Pulse — Developed by Asmit Upadhyay")
        header.pack_start(brand)

        self.simple_toggle = Gtk.ToggleButton(label="Simple")
        self.simple_toggle.add_css_class("sp-simple-toggle")
        self.simple_toggle.set_active(self.simple_mode)
        self.simple_toggle.set_tooltip_text("Toggle easy big-button mode")
        self.simple_toggle.connect("toggled", self._on_simple_toggled)

        self.refresh_btn = Gtk.Button(label="Refresh")
        self.refresh_btn.add_css_class("sp-ghost-btn")
        self.refresh_btn.connect("clicked", self._on_refresh)

        right = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        right.append(self.simple_toggle)
        right.append(self.refresh_btn)
        header.pack_end(right)
        root.append(header)

        self.view_stack = Gtk.Stack()
        self.view_stack.set_vexpand(True)
        self.view_stack.add_named(self._build_pro_view(), "pro")
        self.view_stack.add_named(self._build_simple_view(), "simple")
        self.view_stack.set_visible_child_name("simple" if self.simple_mode else "pro")
        root.append(self.view_stack)

        self._apply_theme_and_perf(initial=True)
        self._setup_system_theme_watchers()
        self.connect("close-request", self._on_close)
        self.connect("map", self._on_window_mapped)

        self.ble.start()
        self._request_poll(deep=True)
        self._restart_poll_timer()
        self._sync_tick_callback()

    # ── Theme & Adaptive VSync Engine ────────────────────────────────────────

    def _on_window_mapped(self, *_args) -> None:
        self._detect_monitor_hz()
        try:
            surf = self.get_surface()
            if surf:
                surf.connect("enter-monitor", lambda _s, mon: self._set_monitor_hz(mon))
                surf.connect("notify::width", self._on_surface_resized)
                surf.connect("notify::height", self._on_surface_resized)
                self._on_surface_resized(surf)
        except Exception:
            pass

    def _on_surface_resized(self, surf, *_args) -> None:
        try:
            w = int(surf.get_width())
            h = int(surf.get_height())
        except Exception:
            return
        if w <= 1 or h <= 1:
            return
        wide = w >= self._wide_threshold
        self._apply_pro_layout(wide, w, h)
        self._apply_simple_layout(wide)

    def _set_margins(self, w: Gtk.Widget, top: int, bottom: int, start: int, end: int) -> None:
        w.set_margin_top(top)
        w.set_margin_bottom(bottom)
        w.set_margin_start(start)
        w.set_margin_end(end)

    def _set_hero_structure(self, wide: bool) -> None:
        if self._hero_wide_structure == wide:
            return
        self._hero_wide_structure = wide
        for w in (self.hero_left, self.stage_box, self.hero_right):
            parent = w.get_parent()
            if isinstance(parent, Gtk.CenterBox):
                if parent.get_start_widget() is w:
                    parent.set_start_widget(None)
                elif parent.get_center_widget() is w:
                    parent.set_center_widget(None)
                elif parent.get_end_widget() is w:
                    parent.set_end_widget(None)
            elif isinstance(parent, Gtk.Box):
                parent.remove(w)
        while (child := self.hero_panel.get_first_child()) is not None:
            self.hero_panel.remove(child)
        if wide:
            self.hero_left.set_hexpand(True)
            self.stage_box.set_vexpand(True)
            self.stage_box.set_valign(Gtk.Align.CENTER)
            self.wide_header.append(self.hero_left)
            self.wide_header.append(self.hero_right)
            self.hero_panel.append(self.wide_header)
            self.hero_panel.append(self.stage_box)
            self.hero_panel.append(self.anc_wrap)
        else:
            self.hero_left.set_hexpand(False)
            self.stage_box.set_vexpand(False)
            self.stage_box.set_valign(Gtk.Align.CENTER)
            self.hero_centerbox.set_start_widget(self.hero_left)
            self.hero_centerbox.set_center_widget(self.stage_box)
            self.hero_centerbox.set_end_widget(self.hero_right)
            self.hero_panel.append(self.hero_centerbox)
            self.hero_panel.append(self.anc_wrap)
        self.hero_panel.queue_resize()

    def _build_scene_layout(self, wide: bool) -> None:
        if self._scene_wide == wide:
            return
        self._scene_wide = wide
        for b in self.scene_buttons:
            parent = b.get_parent()
            if parent is not None:
                parent.remove(b)
        while (child := self.scene_slot.get_first_child()) is not None:
            self.scene_slot.remove(child)
        if wide:
            for b in self.scene_buttons[:3]:
                self.scene_dual_top.append(b)
            for b in self.scene_buttons[3:]:
                self.scene_dual_bottom.append(b)
            self.scene_slot.append(self.scene_dual)
        else:
            for b in self.scene_buttons:
                self.scene_single.append(b)
            self.scene_slot.append(self.scene_single)

    def _apply_pro_layout(self, wide: bool, w: int, h: int) -> None:
        if not hasattr(self, "pro_root"):
            return
        self._set_hero_structure(wide)
        self._build_scene_layout(wide)
        if wide:
            hero_w = int(max(340, min(520, round(w * 0.32))))
            stage_size = int(max(200, min(350, round(h * 0.36), hero_w - 36)))
            self.pro_root.set_orientation(Gtk.Orientation.HORIZONTAL)
            self.pro_root.set_spacing(14)
            self.pro_root.add_css_class("sp-pro-wide")
            self.hero_panel.add_css_class("sp-hero-card")
            self.hero_panel.set_size_request(hero_w, -1)
            self.hero_panel.set_vexpand(True)
            self._set_margins(self.hero_panel, 12, 16, 16, 0)
            self.surface_panel.add_css_class("sp-surface-pane")
            self._set_margins(self.surface_panel, 12, 16, 0, 16)
            self.stage.set_stage_size(stage_size)
        else:
            self.pro_root.set_orientation(Gtk.Orientation.VERTICAL)
            self.pro_root.set_spacing(0)
            self.pro_root.remove_css_class("sp-pro-wide")
            self.hero_panel.remove_css_class("sp-hero-card")
            self.hero_panel.set_size_request(-1, -1)
            self.hero_panel.set_vexpand(False)
            self._set_margins(self.hero_panel, 2, 10, 22, 22)
            self.surface_panel.remove_css_class("sp-surface-pane")
            self._set_margins(self.surface_panel, 0, 0, 0, 0)
            self.stage.set_stage_size(192)
        self._pro_wide = wide

    def _apply_simple_layout(self, wide: bool) -> None:
        if not hasattr(self, "simple_root") or self._simple_wide == wide:
            return
        self._simple_wide = wide
        for child in self._simple_children:
            if child.get_parent() is self.simple_root:
                self.simple_root.remove(child)
        if wide:
            self.simple_root.add_css_class("sp-simple-wide")
            self._set_margins(self.simple_root, 16, 16, 18, 18)
            self.simple_hero.add_css_class("sp-simple-hero-card")
            self.simple_hero.set_orientation(Gtk.Orientation.VERTICAL)
            self.simple_hero.set_spacing(20)
            self.simple_hero.set_halign(Gtk.Align.FILL)
            self.simple_hero.set_valign(Gtk.Align.CENTER)
            self.simple_hero.set_size_request(340, -1)
            self.simple_hero.set_hexpand(True)
            self.simple_info.set_halign(Gtk.Align.CENTER)
            self.s_title.set_xalign(0.5)
            self.s_sub.set_xalign(0.5)
            self.s_conn_btn.set_halign(Gtk.Align.CENTER)
            for c in (self.simple_anc_row, self.s_output_btn, self.s_volume_card, self.simple_media_row):
                c.set_hexpand(True)
            self.s_stage.set_stage_size(190)
            self.simple_root.attach(self.simple_hero, 0, 0, 1, 4)
            self.simple_root.attach(self.simple_anc_row, 1, 0, 1, 1)
            self.simple_root.attach(self.s_output_btn, 1, 1, 1, 1)
            self.simple_root.attach(self.s_volume_card, 1, 2, 1, 1)
            self.simple_root.attach(self.simple_media_row, 1, 3, 1, 1)
        else:
            self.simple_root.remove_css_class("sp-simple-wide")
            self._set_margins(self.simple_root, 12, 18, 28, 28)
            self.simple_hero.remove_css_class("sp-simple-hero-card")
            self.simple_hero.set_orientation(Gtk.Orientation.HORIZONTAL)
            self.simple_hero.set_spacing(18)
            self.simple_hero.set_halign(Gtk.Align.CENTER)
            self.simple_hero.set_valign(Gtk.Align.CENTER)
            self.simple_hero.set_size_request(-1, -1)
            self.simple_hero.set_hexpand(False)
            self.simple_info.set_halign(Gtk.Align.FILL)
            self.s_title.set_xalign(0.0)
            self.s_sub.set_xalign(0.0)
            self.s_conn_btn.set_halign(Gtk.Align.START)
            for c in (self.simple_anc_row, self.s_output_btn, self.s_volume_card, self.simple_media_row):
                c.set_hexpand(False)
            self.s_stage.set_stage_size(152)
            for idx, c in enumerate(self._simple_children):
                self.simple_root.attach(c, 0, idx, 1, 1)

    def _set_monitor_hz(self, mon: Gdk.Monitor | None) -> None:
        if mon and mon.get_refresh_rate() > 0:
            self._monitor_hz = mon.get_refresh_rate() / 1000.0
            self._update_perf_readout()

    def _detect_monitor_hz(self) -> None:
        try:
            disp = Gdk.Display.get_default()
            surf = self.get_surface()
            if disp and surf:
                self._set_monitor_hz(disp.get_monitor_at_surface(surf))
        except Exception:
            pass

    def _setup_system_theme_watchers(self) -> None:
        # Watch ~/.config/gtk-4.0/gtk.css (Ryoku/matugen, KDE gtk-config, pywal, etc.)
        try:
            css_file = Gio.File.new_for_path(str(themes.gtk4_css_path()))
            self._gtk_css_monitor = css_file.monitor_file(Gio.FileMonitorFlags.NONE, None)
            self._gtk_css_monitor.connect("changed", self._on_system_theme_event)
        except Exception:
            self._gtk_css_monitor = None

        # Watch Libadwaita StyleManager dark/light & portal accent-color changes
        try:
            sm = Adw.StyleManager.get_default()
            for prop in ("notify::dark", "notify::accent-color-rgba", "notify::accent-color"):
                name = prop.split("::", 1)[1]
                if sm.find_property(name) is not None:
                    self._style_sig_ids.append(sm.connect(prop, self._on_system_theme_event))
        except Exception:
            pass

    def _on_system_theme_event(self, *_args) -> None:
        if self._closed:
            return
        # Debounce rapid file rewrites (e.g. matugen writing gtk.css)
        if self._system_reload_timer is not None:
            GLib.source_remove(self._system_reload_timer)

        def reload() -> bool:
            self._system_reload_timer = None
            if self._closed:
                return False
            sys_theme = themes.build_system_theme()
            if "system" in self._theme_swatches:
                self._theme_swatches["system"].set_theme(sys_theme)
            if self._system_theme_sub is not None:
                self._system_theme_sub.set_label(sys_theme.accent.upper())
            if self.settings.get("theme") == "system":
                self._apply_theme_and_perf(initial=True)
            return False

        self._system_reload_timer = GLib.timeout_add(120, reload)

    def _apply_theme_and_perf(self, initial: bool = False) -> None:
        legacy = bool(self.settings["legacy_mode"])
        self.theme = themes.resolve_theme(str(self.settings["theme"]))
        sys_preview = self.theme if self.theme.key == "system" else themes.build_system_theme()
        if "system" in self._theme_swatches:
            self._theme_swatches["system"].set_theme(sys_preview)
        if self._system_theme_sub is not None:
            self._system_theme_sub.set_label(sys_preview.accent.upper())
        css = themes.build_css(self.theme, legacy=legacy)
        self._css_provider.load_from_data(css.encode("utf-8"))

        # Sync Cairo widget themes & options
        for stg in (self.stage, self.s_stage):
            stg.set_theme(self.theme)
            stg.set_options(
                legacy=legacy,
                intensity_key=str(self.settings["anim_intensity"]),
                hero_float=bool(self.settings["hero_float"]),
                particles=bool(self.settings["particles"]),
            )
        self.bat_ring.set_theme(self.theme)
        self.bat_ring.set_legacy(legacy)
        self.eq_graph.set_theme(self.theme)
        self.eq_graph.set_legacy(legacy)
        self.eq_graph.set_harman(bool(self.settings["harman_overlay"]))
        if legacy:
            bat = self.ble_state.battery if self.ble_state.battery is not None else self.snap.battery
            self.bat_ring.set_battery(bat, self.ble_state.charging, legacy=True)
            self.eq_graph.set_gains(self.ble_state.eq_gains, instant=True)

        # Stack transition mode (instant in Legacy mode; crisp crossfade otherwise
        # so rapid tab switching never tears, clips, or overlaps controls.)
        if legacy:
            self.view_stack.set_transition_type(Gtk.StackTransitionType.NONE)
            self.pro_stack.set_transition_type(Gtk.StackTransitionType.NONE)
        else:
            self.view_stack.set_transition_type(Gtk.StackTransitionType.CROSSFADE)
            self.view_stack.set_transition_duration(150)
            self.pro_stack.set_transition_type(Gtk.StackTransitionType.CROSSFADE)
            self.pro_stack.set_transition_duration(120)

        # Highlight settings selector chips
        for k, b in self._theme_btns.items():
            (b.add_css_class if k == self.theme.key else b.remove_css_class)("sp-theme-card-on")
        for k, b in self._fps_btns.items():
            (b.add_css_class if k == self.settings["fps_mode"] else b.remove_css_class)("sp-chip-on")
        for k, b in self._intensity_btns.items():
            (b.add_css_class if k == self.settings["anim_intensity"] else b.remove_css_class)("sp-chip-on")
        for k, b in self._poll_btns.items():
            (b.add_css_class if k == self.settings["poll_rate"] else b.remove_css_class)("sp-chip-on")

        # Disable animation sub-controls visually when Legacy mode is ON
        for w in (self.sw_pause, self.sw_float, self.sw_particles):
            w.set_sensitive(not legacy)

        self._sync_tick_callback()
        if not initial:
            self._restart_poll_timer()
            backend.save_settings(self.settings)
        self._update_perf_readout()

    def _sync_tick_callback(self) -> None:
        legacy = bool(self.settings["legacy_mode"])
        if legacy and self._tick_cb_id is not None:
            self.remove_tick_callback(self._tick_cb_id)
            self._tick_cb_id = None
            self._measured_fps = 0.0
        elif not legacy and self._tick_cb_id is None:
            self._last_frame_us = 0
            self._next_draw_us = 0.0
            self._fps_window_start = time.monotonic()
            self._fps_frames = 0
            self._tick_cb_id = self.add_tick_callback(self._on_frame_tick)

    def _on_frame_tick(self, widget: Gtk.Widget, frame_clock: Gdk.FrameClock) -> bool:
        if self._closed or self.settings["legacy_mode"]:
            self._tick_cb_id = None
            return False
        if self.settings["pause_unfocused"] and not self.is_active():
            self._last_frame_us = 0
            self._next_draw_us = 0.0
            self._measured_fps = 0.0
            return True

        now_us = frame_clock.get_frame_time()
        fps_mode = self.settings["fps_mode"]
        if fps_mode in ("60", "120"):
            period_us = 1_000_000.0 / float(fps_mode)
            half_vsync_us = 500_000.0 / max(30.0, self._monitor_hz)
            if self._next_draw_us == 0.0 or (now_us - self._next_draw_us) > 2.0 * period_us:
                self._next_draw_us = float(now_us)
            elif (now_us + half_vsync_us) < self._next_draw_us:
                return True
            self._next_draw_us += period_us
        else:
            self._next_draw_us = 0.0

        if self._last_frame_us == 0:
            dt = 1.0 / max(60.0, self._monitor_hz)
        else:
            dt = max(0.001, min(0.05, (now_us - self._last_frame_us) / 1_000_000.0))
        self._last_frame_us = now_us

        # Advance only the active visible stage + live battery + EQ spline
        if self.simple_mode:
            self.s_stage.advance(dt)
        else:
            self.stage.advance(dt)
            if self.pro_stack.get_visible_child_name() == "eq":
                self.eq_graph.advance(dt)
        self.bat_ring.advance(dt)

        # Rolling FPS counter updated once per second
        self._fps_frames += 1
        now_m = time.monotonic()
        elapsed = now_m - self._fps_window_start
        if elapsed >= 0.85:
            self._measured_fps = self._fps_frames / elapsed
            self._fps_frames = 0
            self._fps_window_start = now_m
            if not self.simple_mode and self.pro_stack.get_visible_child_name() == "settings":
                self._update_perf_readout()
        return True

    def _update_perf_readout(self) -> None:
        if not hasattr(self, "perf_lbl"):
            return
        if self.settings["legacy_mode"]:
            self.perf_lbl.set_label(f"Legacy Mode ON  ·  0 FPS (animations disabled)  ·  Monitor: {self._monitor_hz:.0f} Hz")
        else:
            cap = f"Auto ({self._monitor_hz:.0f} Hz)" if self.settings["fps_mode"] == "auto" else f"Cap {self.settings['fps_mode']} FPS"
            self.perf_lbl.set_label(f"VSync active  ·  {self._measured_fps:.0f} FPS  ·  {cap}")

    def _restart_poll_timer(self) -> None:
        if self._poll_source_id is not None:
            GLib.source_remove(self._poll_source_id)
        interval = POLL_MS.get(str(self.settings["poll_rate"]), 1500)
        self._poll_source_id = GLib.timeout_add(interval, self._poll_tick)

    # ── Pro View ─────────────────────────────────────────────────────────────

    def _build_pro_view(self) -> Gtk.Widget:
        self.pro_root = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)

        self.hero_panel = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        self.hero_panel.set_margin_top(2)
        self.hero_panel.set_margin_bottom(10)
        self.hero_panel.set_margin_start(22)
        self.hero_panel.set_margin_end(22)

        # Hero identity + metadata cluster (left in narrow, header-left in wide)
        self.hero_left = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=5)
        self.hero_left.set_valign(Gtk.Align.CENTER)
        self.hero_left.append(_lbl("ACTIVE NOISE CONTROL", "sp-eyebrow"))
        self.hero_name = _lbl("SA-HP P10", "sp-display")
        self.hero_left.append(self.hero_name)
        pills = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.a2dp_pill = _lbl("A2DP", "sp-status-dot")
        self.ble_pill = _lbl("BLE", "sp-status-dot")
        pills.append(self.a2dp_pill)
        pills.append(self.ble_pill)
        self.hero_left.append(pills)
        self.hero_meta = _lbl("Searching for Bluetooth…", "sp-mono-dim")
        self.hero_meta.set_ellipsize(Pango.EllipsizeMode.END)
        self.hero_meta.set_max_width_chars(34)
        self.hero_left.append(self.hero_meta)

        # Battery + connection cluster
        self.hero_right = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=9)
        self.hero_right.set_halign(Gtk.Align.END)
        self.hero_right.set_valign(Gtk.Align.CENTER)
        self.bat_ring = BatteryRing(56, self.theme)
        self.bat_ring.set_halign(Gtk.Align.END)
        self.hero_right.append(self.bat_ring)
        self.conn_btn = Gtk.Button(label="Connect")
        self.conn_btn.add_css_class("sp-solid-btn")
        self.conn_btn.set_halign(Gtk.Align.END)
        self.conn_btn.connect("clicked", self._on_toggle_connect)
        self.hero_right.append(self.conn_btn)
        self.ble_hint_lbl = _lbl("", "sp-mono-dim", xalign=1.0)
        self.ble_hint_lbl.set_ellipsize(Pango.EllipsizeMode.END)
        self.ble_hint_lbl.set_max_width_chars(18)
        self.hero_right.append(self.ble_hint_lbl)

        self.stage = HeadphoneStage(192, self.theme)
        self.stage_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        self.stage_box.set_halign(Gtk.Align.CENTER)
        self.stage_box.set_valign(Gtk.Align.CENTER)
        self.stage_box.append(self.stage)

        self.hero_centerbox = Gtk.CenterBox()
        self.hero_centerbox.set_valign(Gtk.Align.CENTER)
        self.wide_header = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        self.wide_header.set_valign(Gtk.Align.CENTER)
        self._hero_wide_structure = None

        anc_wrap = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=7)
        anc_wrap.set_halign(Gtk.Align.FILL)
        self.anc_wrap = anc_wrap

        dock = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=4)
        dock.add_css_class("sp-anc-dock")
        dock.set_halign(Gtk.Align.CENTER)
        for key, title in [("anc", "Noise Cancel"), ("off", "Off"), ("transparency", "Transparency")]:
            b = Gtk.Button(label=title)
            b.add_css_class("sp-anc-pill")
            b.connect("clicked", self._on_top_anc, key)
            self._anc_top_btns[key] = b
            dock.append(b)
        anc_wrap.append(dock)

        # Scene chips: one row when narrow, 3+2 compact stack in the side hero card
        self.scene_slot = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        self.scene_slot.set_halign(Gtk.Align.CENTER)
        self.scene_single = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.scene_single.set_halign(Gtk.Align.CENTER)
        self.scene_dual = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        self.scene_dual.set_halign(Gtk.Align.CENTER)
        self.scene_dual_top = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.scene_dual_top.set_halign(Gtk.Align.CENTER)
        self.scene_dual_bottom = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.scene_dual_bottom.set_halign(Gtk.Align.CENTER)
        self.scene_dual.append(self.scene_dual_top)
        self.scene_dual.append(self.scene_dual_bottom)
        self.scene_buttons: list[Gtk.Button] = []
        self._scene_wide = None
        for key in ("adaptive", "deep", "commuting", "indoor", "anti_wind"):
            b = Gtk.Button(label=ble_ctrl.ANC_BY_KEY[key].title)
            b.add_css_class("sp-chip")
            b.connect("clicked", lambda *_, mk=key: self.ble.set_anc(mk))
            self._scene_btns[key] = b
            self.scene_buttons.append(b)
        self._build_scene_layout(False)
        anc_wrap.append(self.scene_slot)

        self.level_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.level_row.set_halign(Gtk.Align.CENTER)
        self.level_row.append(_lbl("STRENGTH", "sp-eyebrow"))
        for lvl, label in [(0, "Gentle"), (1, "Balanced"), (2, "Max")]:
            b = Gtk.Button(label=label)
            b.add_css_class("sp-chip")
            b.connect("clicked", lambda *_, lv=lvl: self.ble.set_anc(self.ble_state.anc_key, lv))
            self._level_btns[lvl] = b
            self.level_row.append(b)
        anc_wrap.append(self.level_row)

        self.anc_desc_lbl = _lbl("Connecting to SA-HP P10 hardware controls…", "sp-sub", xalign=0.5, wrap=True)
        self.anc_desc_lbl.set_justify(Gtk.Justification.CENTER)
        self.anc_desc_lbl.set_max_width_chars(42)
        anc_wrap.append(self.anc_desc_lbl)

        self._set_hero_structure(False)
        self.pro_root.append(self.hero_panel)

        self.surface_panel = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=11)
        self.surface_panel.add_css_class("sp-surface")
        self.surface_panel.set_vexpand(True)
        self.surface_panel.set_hexpand(True)
        self.pro_root.append(self.surface_panel)

        tab_bar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=2)
        tab_bar.add_css_class("sp-tab-bar")
        for key, label in [
            ("control", "Control"),
            ("player", "Player"),
            ("eq", "Hardware EQ"),
            ("buttons", "Buttons"),
            ("settings", "Settings"),
            ("system", "System"),
        ]:
            b = Gtk.Button(label=label)
            b.add_css_class("sp-tab")
            b.connect("clicked", self._switch_tab, key)
            self._tab_btns[key] = b
            tab_bar.append(b)
        self.surface_panel.append(tab_bar)

        self.pro_stack = Gtk.Stack()
        self.pro_stack.set_vexpand(True)
        self.pro_stack.set_hexpand(True)
        self.pro_stack.set_hhomogeneous(True)
        self.pro_stack.set_vhomogeneous(True)
        self.pro_stack.set_interpolate_size(False)
        self.pro_stack.set_overflow(Gtk.Overflow.HIDDEN)
        self.pro_stack.add_named(self._build_control_tab(), "control")
        self.pro_stack.add_named(self._build_player_tab(), "player")
        self.pro_stack.add_named(self._build_eq_tab(), "eq")
        self.pro_stack.add_named(self._build_buttons_tab(), "buttons")
        self.pro_stack.add_named(self._build_settings_tab(), "settings")
        self.pro_stack.add_named(self._build_system_tab(), "system")
        self.surface_panel.append(self.pro_stack)

        self._switch_tab(None, "control")
        return self.pro_root

    def _build_player_tab(self) -> Gtk.Widget:
        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=9)
        box.set_margin_end(4); box.set_margin_bottom(6)

        now = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        now.add_css_class("sp-row-block")
        now.append(_lbl("POWERAMP PLAYER (LOCAL MUSIC)", "sp-eyebrow"))
        self.pl_title = _lbl("No track loaded", "sp-title")
        self.pl_artist = _lbl("Import files or a folder to start.", "sp-sub", wrap=True)
        self.pl_album = _lbl("—", "sp-mono-dim", wrap=True)
        now.append(self.pl_title); now.append(self.pl_artist); now.append(self.pl_album)

        self.pl_seek = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, 0, 1000, 1)
        self.pl_seek.set_draw_value(False)
        self.pl_seek.connect("change-value", self._on_pl_seek)
        now.append(self.pl_seek)
        tr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        self.pl_pos = _lbl("0:00", "sp-mono"); self.pl_dur = _lbl("0:00", "sp-mono", xalign=1.0)
        sp = Gtk.Box(); sp.set_hexpand(True); tr.append(self.pl_pos); tr.append(sp); tr.append(self.pl_dur)
        now.append(tr)

        ctr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8); ctr.set_halign(Gtk.Align.CENTER)
        self.pl_shuffle_btn = Gtk.Button(label="Shuffle Off"); self.pl_shuffle_btn.add_css_class("sp-ghost-btn")
        self.pl_shuffle_btn.connect("clicked", lambda *_: self._pl_toggle_shuffle())
        for label, cb in [("Prev", self._pl_prev), ("Play", self._pl_play_pause), ("Next", self._pl_next)]:
            b = Gtk.Button(label=label); b.add_css_class("sp-ghost-btn" if label!="Play" else "sp-solid-btn")
            b.connect("clicked", lambda *_, fn=cb: fn())
            if label=="Play": self.pl_play_btn = b
            ctr.append(b)
        self.pl_repeat_btn = Gtk.Button(label="Repeat Off"); self.pl_repeat_btn.add_css_class("sp-ghost-btn")
        self.pl_repeat_btn.connect("clicked", lambda *_: self._pl_toggle_repeat())
        ctr.prepend(self.pl_shuffle_btn); ctr.append(self.pl_repeat_btn)
        now.append(ctr)

        row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        row.append(_lbl("Speed", "sp-mono"))
        self.pl_speed_dd = Gtk.DropDown.new_from_strings(["0.75x","1.0x","1.25x","1.5x","2.0x"])
        self.pl_speed_dd.set_selected(1)
        self.pl_speed_dd.connect("notify::selected", lambda *_: self._pl_apply_speed())
        row.append(self.pl_speed_dd)
        row.append(_lbl("Volume", "sp-mono"))
        self.pl_vol = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, 0, 100, 1)
        self.pl_vol.set_value(100); self.pl_vol.set_draw_value(False); self.pl_vol.set_hexpand(True)
        self.pl_vol.connect("value-changed", lambda *_: self._pl_apply_volume())
        row.append(self.pl_vol)
        now.append(row)
        box.append(now)

        lib = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8); lib.add_css_class("sp-row-block")
        hr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        hr.append(_lbl("LIBRARY / QUEUE", "sp-eyebrow")); sp2=Gtk.Box(); sp2.set_hexpand(True); hr.append(sp2)
        add_files = Gtk.Button(label="Import Files"); add_files.add_css_class("sp-ghost-btn")
        add_files.connect("clicked", self._pl_import_files)
        add_folder = Gtk.Button(label="Import Folder"); add_folder.add_css_class("sp-ghost-btn")
        add_folder.connect("clicked", self._pl_import_folder)
        clear_btn = Gtk.Button(label="Clear"); clear_btn.add_css_class("sp-ghost-btn")
        clear_btn.connect("clicked", lambda *_: self._pl_clear())
        hr.append(add_files); hr.append(add_folder); hr.append(clear_btn)
        lib.append(hr)
        self.pl_search = Gtk.SearchEntry(); self.pl_search.set_placeholder_text("Search tracks, artists, albums...")
        self.pl_search.connect("search-changed", lambda *_: self._pl_render_list())
        lib.append(self.pl_search)
        self.pl_count = _lbl("0 tracks", "sp-mono-dim")
        lib.append(self.pl_count)
        self.pl_list = Gtk.ListBox(); self.pl_list.set_selection_mode(Gtk.SelectionMode.SINGLE)
        self.pl_list.connect("row-activated", self._on_pl_row_activated)
        list_scroll = Gtk.ScrolledWindow(); list_scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        list_scroll.set_min_content_height(260); list_scroll.set_child(self.pl_list)
        lib.append(list_scroll)
        box.append(lib)

        fx = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8); fx.add_css_class("sp-row-block")
        fx.append(_lbl("PLAYER EQ / FX (GStreamer 10-band)", "sp-eyebrow"))
        self.pl_eq_scales = []
        eq_grid = Gtk.Grid(); eq_grid.set_column_spacing(6); eq_grid.set_row_spacing(4)
        bands = ["60","170","310","600","1K","3K","6K","12K","14K","16K"]
        for i, band in enumerate(bands):
            sc = Gtk.Scale.new_with_range(Gtk.Orientation.VERTICAL, -12, 12, 0.5)
            sc.set_value(0); sc.set_draw_value(False); sc.set_vexpand(True); sc.set_size_request(28, 140)
            sc.set_inverted(True)
            sc.connect("value-changed", lambda *_: self._pl_apply_eq())
            self.pl_eq_scales.append(sc)
            eq_grid.attach(sc, i, 0, 1, 1)
            eq_grid.attach(_lbl(band, "sp-mono-dim", xalign=0.5), i, 1, 1, 1)
        fx.append(eq_grid)
        eq_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        for name, preset in [("Flat",[0]*10),("Bass",[5,4,3,1,0,0,0,0,0,0]),("Rock",[4,3,1,0,-1,1,3,4,4,4]),("Vocal",[-2,-1,1,3,4,3,1,0,-1,-2])]:
            b=Gtk.Button(label=name); b.add_css_class("sp-chip")
            b.connect("clicked", lambda *_,p=preset: self._pl_set_eq(preset))
            eq_row.append(b)
        fx.append(eq_row)
        box.append(fx)

        self._pl_tracks = []  # list of dict path/title/artist/album/folder
        self._pl_queue = []
        self._pl_qi = -1
        self._pl_shuffle = False
        self._pl_repeat = 'off'
        self._pl_player = None
        self._pl_eq = None
        self._pl_bus_id = None
        self._pl_tick_id = None
        self._pl_seeking = False
        self._pl_build_pipeline()

        scroll.set_child(box)
        return scroll

    def _pl_build_pipeline(self):
        if _Gst is None:
            self.pl_artist.set_text("GStreamer not available. Install gstreamer + gst-plugins-base/good.")
            return
        try:
            self._pl_player = _Gst.ElementFactory.make("playbin", "player")
            self._pl_eq = _Gst.ElementFactory.make("equalizer-10bands", "eq")
            sink = _Gst.ElementFactory.make("autoaudiosink", "sink")
            if self._pl_player and self._pl_eq and sink:
                bin_ = _Gst.Bin.new("audio-sink-bin")
                convert = _Gst.ElementFactory.make("audioconvert", "conv")
                resample = _Gst.ElementFactory.make("audioresample", "res")
                for el in (self._pl_eq, convert, resample, sink):
                    bin_.add(el)
                self._pl_eq.link(convert); convert.link(resample); resample.link(sink)
                pad = self._pl_eq.get_static_pad("sink")
                ghost = _Gst.GhostPad.new("sink", pad)
                bin_.add_pad(ghost)
                self._pl_player.set_property("audio-sink", bin_)
            bus = self._pl_player.get_bus()
            bus.add_signal_watch()
            bus.connect("message::eos", lambda *a: GLib.idle_add(self._pl_next, True))
            bus.connect("message::error", lambda b, m: GLib.idle_add(self._pl_on_error, m))
            self._pl_tick_id = GLib.timeout_add(500, self._pl_tick)
        except Exception as e:
            self.pl_artist.set_text(f"Player init failed: {e}")

    def _pl_on_error(self, msg):
        try:
            err, _dbg = msg.parse_error()
            self.pl_artist.set_text(f"Playback error: {err}")
        except Exception:
            self.pl_artist.set_text("Playback error")
        return False

    def _pl_import_files(self, *_):
        dialog = Gtk.FileDialog()
        dialog.set_title("Import Audio Files")
        f = Gtk.FileFilter(); f.set_name("Audio")
        for m in ["audio/mpeg", "audio/flac", "audio/ogg", "audio/mp4", "audio/aac", "audio/x-wav", "audio/opus", "audio/x-vorbis+ogg"]:
            f.add_mime_type(m)
        filters = Gio.ListStore.new(Gtk.FileFilter); filters.append(f); dialog.set_filters(filters)
        dialog.open_multiple(self, None, self._pl_on_files_opened)

    def _pl_on_files_opened(self, dialog, res):
        try:
            files = dialog.open_multiple_finish(res)
        except Exception:
            return
        paths = []
        for i in range(files.get_n_items()):
            gfile = files.get_item(i)
            p = gfile.get_path()
            if p:
                paths.append(p)
        self._pl_add_paths(paths)

    def _pl_import_folder(self, *_):
        dialog = Gtk.FileDialog()
        dialog.set_title("Import Music Folder")
        dialog.select_folder(self, None, self._pl_on_folder_opened)

    def _pl_on_folder_opened(self, dialog, res):
        try:
            folder = dialog.select_folder_finish(res)
        except Exception:
            return
        root = folder.get_path()
        if not root:
            return
        paths = []
        for dp, _, files in os.walk(root):
            for fn in sorted(files):
                if os.path.splitext(fn)[1].lower() in {'.mp3', '.flac', '.wav', '.ogg', '.m4a', '.aac', '.opus', '.oga', '.mp4', '.aiff', '.wma'}:
                    paths.append(os.path.join(dp, fn))
        self._pl_add_paths(paths)

    def _pl_add_paths(self, paths):
        added = 0
        seen = {t['path'] for t in self._pl_tracks}
        for p in paths:
            if p in seen:
                continue
            name = os.path.splitext(os.path.basename(p))[0]
            artist, title, album = "Unknown Artist", name, os.path.basename(os.path.dirname(p))
            parts = [x.strip() for x in name.split(' - ') if x.strip()]
            if len(parts) >= 3:
                artist, album, title = parts[0], parts[1], ' - '.join(parts[2:])
            elif len(parts) == 2:
                artist, title = parts[0], parts[1]
            self._pl_tracks.append({'path': p, 'title': title, 'artist': artist, 'album': album, 'folder': os.path.dirname(p)})
            seen.add(p)
            added += 1
        if not self._pl_queue:
            self._pl_queue = list(range(len(self._pl_tracks)))
        self.pl_artist.set_text(f"Imported {added} tracks. Library: {len(self._pl_tracks)}")
        self._pl_render_list()

    def _pl_clear(self):
        self._pl_stop()
        self._pl_tracks = []; self._pl_queue = []; self._pl_qi = -1
        self.pl_title.set_text("No track loaded"); self.pl_artist.set_text("Library cleared."); self.pl_album.set_text("—")
        self._pl_render_list()

    def _pl_render_list(self):
        while True:
            row = self.pl_list.get_row_at_index(0)
            if row is None:
                break
            self.pl_list.remove(row)
        q = (self.pl_search.get_text() or '').lower().strip()
        items = list(range(len(self._pl_tracks))) if not self._pl_queue else list(self._pl_queue)
        shown = 0
        for i in items:
            t = self._pl_tracks[i]
            hay = f"{t['title']} {t['artist']} {t['album']} {t['folder']}".lower()
            if q and q not in hay:
                continue
            row = Gtk.ListBoxRow()
            lbl = Gtk.Label(label=f"{t['title']}  —  {t['artist']}  [{t['album']}]", xalign=0)
            lbl.set_ellipsize(Pango.EllipsizeMode.END)
            lbl.set_margin_top(6); lbl.set_margin_bottom(6); lbl.set_margin_start(6); lbl.set_margin_end(6)
            row.set_child(lbl)
            row._pl_index = i
            self.pl_list.append(row)
            shown += 1
            if shown >= 400:
                break
        self.pl_count.set_text(f"{shown} shown · {len(self._pl_tracks)} tracks · {len(self._pl_queue)} queued")

    def _on_pl_row_activated(self, _lb, row):
        idx = getattr(row, '_pl_index', None)
        if idx is None:
            return
        if idx not in self._pl_queue:
            self._pl_queue = list(range(len(self._pl_tracks)))
        self._pl_qi = self._pl_queue.index(idx) if idx in self._pl_queue else 0
        self._pl_play_current()

    def _pl_current_track(self):
        if self._pl_qi < 0 or self._pl_qi >= len(self._pl_queue):
            return None
        idx = self._pl_queue[self._pl_qi]
        if idx < 0 or idx >= len(self._pl_tracks):
            return None
        return self._pl_tracks[idx]

    def _pl_play_current(self):
        t = self._pl_current_track()
        if not t or not self._pl_player:
            return
        self._pl_player.set_state(_Gst.State.READY)
        self._pl_player.set_property('uri', GLib.filename_to_uri(t['path'], None))
        self._pl_apply_volume(); self._pl_apply_eq(); self._pl_apply_speed()
        self._pl_player.set_state(_Gst.State.PLAYING)
        self.pl_title.set_text(t['title']); self.pl_artist.set_text(t['artist']); self.pl_album.set_text(f"{t['album']} · {t['folder']}")
        self.pl_play_btn.set_label('Pause')

    def _pl_play_pause(self):
        if not self._pl_player:
            return
        t = self._pl_current_track()
        if not t:
            if self._pl_queue:
                self._pl_qi = 0; self._pl_play_current()
            return
        state = self._pl_player.get_state(0).state
        if state == _Gst.State.PLAYING:
            self._pl_player.set_state(_Gst.State.PAUSED); self.pl_play_btn.set_label('Play')
        else:
            self._pl_player.set_state(_Gst.State.PLAYING); self.pl_play_btn.set_label('Pause')

    def _pl_stop(self):
        if self._pl_player:
            self._pl_player.set_state(_Gst.State.NULL)
        if hasattr(self, 'pl_play_btn'):
            self.pl_play_btn.set_label('Play')

    def _pl_next(self, auto=False):
        if not self._pl_queue:
            return False
        if auto and self._pl_repeat == 'one':
            self._pl_play_current(); return False
        if self._pl_shuffle:
            import random
            self._pl_qi = random.randrange(len(self._pl_queue))
        else:
            self._pl_qi += 1
            if self._pl_qi >= len(self._pl_queue):
                if self._pl_repeat == 'all':
                    self._pl_qi = 0
                else:
                    self._pl_stop(); return False
        self._pl_play_current(); return False

    def _pl_prev(self):
        if not self._pl_player or not self._pl_queue:
            return
        ok, pos = self._pl_player.query_position(_Gst.Format.TIME)
        if ok and pos > 3 * _Gst.SECOND:
            self._pl_player.seek_simple(_Gst.Format.TIME, _Gst.SeekFlags.FLUSH | _Gst.SeekFlags.KEY_UNIT, 0); return
        self._pl_qi = max(0, self._pl_qi - 1)
        self._pl_play_current()

    def _pl_toggle_shuffle(self):
        self._pl_shuffle = not self._pl_shuffle
        self.pl_shuffle_btn.set_label(f"Shuffle {'On' if self._pl_shuffle else 'Off'}")

    def _pl_toggle_repeat(self):
        self._pl_repeat = 'all' if self._pl_repeat == 'off' else 'one' if self._pl_repeat == 'all' else 'off'
        self.pl_repeat_btn.set_label(f"Repeat {self._pl_repeat.title()}")

    def _pl_apply_volume(self):
        if self._pl_player:
            self._pl_player.set_property('volume', self.pl_vol.get_value() / 100.0)

    def _pl_apply_speed(self):
        if not self._pl_player:
            return
        rates = [0.75, 1.0, 1.25, 1.5, 2.0]
        rate = rates[self.pl_speed_dd.get_selected()]
        ok, pos = self._pl_player.query_position(_Gst.Format.TIME)
        if not ok:
            pos = 0
        self._pl_player.seek(rate, _Gst.Format.TIME, _Gst.SeekFlags.FLUSH | _Gst.SeekFlags.ACCURATE, _Gst.SeekType.SET, pos, _Gst.SeekType.NONE, 0)

    def _on_pl_seek(self, scale, scroll, value):
        if not self._pl_player:
            return False
        ok, dur = self._pl_player.query_duration(_Gst.Format.TIME)
        if ok and dur > 0:
            pos = int(max(0, min(1000, value)) / 1000.0 * dur)
            self._pl_player.seek_simple(_Gst.Format.TIME, _Gst.SeekFlags.FLUSH | _Gst.SeekFlags.KEY_UNIT, pos)
        return False

    def _pl_tick(self):
        if not self._pl_player or not hasattr(self, 'pl_seek'):
            return True
        try:
            ok_d, dur = self._pl_player.query_duration(_Gst.Format.TIME)
            ok_p, pos = self._pl_player.query_position(_Gst.Format.TIME)
            if ok_d and dur > 0:
                self.pl_seek.set_range(0, 1000)
                self.pl_seek.set_value(pos / dur * 1000)
                self.pl_dur.set_text(self._pl_fmt(dur / _Gst.SECOND))
                self.pl_pos.set_text(self._pl_fmt(pos / _Gst.SECOND))
        except Exception:
            pass
        return True

    def _pl_fmt(self, sec):
        sec = max(0, int(sec)); return f"{sec//60}:{sec%60:02d}"

    def _pl_apply_eq(self):
        if not self._pl_eq:
            return
        props = ['band0', 'band1', 'band2', 'band3', 'band4', 'band5', 'band6', 'band7', 'band8', 'band9']
        for i, p in enumerate(props):
            try:
                self._pl_eq.set_property(p, float(self.pl_eq_scales[i].get_value()))
            except Exception:
                pass

    def _pl_set_eq(self, preset):
        for i, v in enumerate(preset):
            if i < len(self.pl_eq_scales):
                self.pl_eq_scales[i].set_value(v)
        self._pl_apply_eq()

    def _build_control_tab(self) -> Gtk.Widget:
        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_propagate_natural_width(False)
        scroll.set_propagate_natural_height(False)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=9)
        box.set_margin_end(4)
        box.set_margin_bottom(6)

        vc = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=9)
        vc.add_css_class("sp-row-block")
        vh = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        vh.append(_lbl("OUTPUT & VOLUME", "sp-eyebrow"))
        sp = Gtk.Box(); sp.set_hexpand(True); vh.append(sp)
        self.default_btn = Gtk.Button(label="Use as Default Output")
        self.default_btn.add_css_class("sp-ghost-btn")
        self.default_btn.connect("clicked", self._on_set_default)
        vh.append(self.default_btn)
        vc.append(vh)

        vr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        self.mute_btn = Gtk.Button(label="Mute")
        self.mute_btn.add_css_class("sp-ghost-btn")
        self.mute_btn.connect("clicked", self._on_toggle_mute)
        self.vol_scale = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, 0, 150, 1)
        self.vol_scale.set_hexpand(True); self.vol_scale.set_draw_value(False)
        self.vol_scale.connect("value-changed", self._on_vol_changed)
        self.vol_lbl = _lbl("--%", "sp-mono", xalign=1.0); self.vol_lbl.set_size_request(44, -1)
        vr.append(self.mute_btn); vr.append(self.vol_scale); vr.append(self.vol_lbl)
        vc.append(vr)

        br = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        br.append(_lbl("Balance", "sp-sub"))
        self.bal_scale = Gtk.Scale.new_with_range(Gtk.Orientation.HORIZONTAL, -100, 100, 2)
        self.bal_scale.add_css_class("sp-bal"); self.bal_scale.set_hexpand(True)
        self.bal_scale.set_draw_value(False)
        self.bal_scale.add_mark(0, Gtk.PositionType.BOTTOM, None)
        self.bal_scale.connect("value-changed", self._on_vol_changed)
        self.bal_lbl = _lbl("Center", "sp-mono-dim", xalign=1.0); self.bal_lbl.set_size_request(54, -1)
        cb = Gtk.Button(label="Reset"); cb.add_css_class("sp-ghost-btn")
        cb.connect("clicked", lambda *_: self.bal_scale.set_value(0))
        br.append(self.bal_scale); br.append(self.bal_lbl); br.append(cb)
        vc.append(br)
        box.append(vc)

        gc = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        gc.add_css_class("sp-row-block")
        gi = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2); gi.set_hexpand(True)
        gi.append(_lbl("LOW-LATENCY GAMING MODE", "sp-eyebrow"))
        gi.append(_lbl("Hardware flag stored on your SA-HP P10 for tighter audio sync", "sp-sub"))
        gc.append(gi)
        self.gaming_switch = Gtk.Switch(); self.gaming_switch.set_valign(Gtk.Align.CENTER)
        self.gaming_switch.connect("state-set", self._on_gaming_toggled)
        gc.append(self.gaming_switch)
        box.append(gc)

        cc = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        cc.add_css_class("sp-row-block")
        cc.append(_lbl("BLUETOOTH CODEC", "sp-eyebrow"))
        self.codec_flow = Gtk.FlowBox()
        self.codec_flow.set_selection_mode(Gtk.SelectionMode.NONE)
        self.codec_flow.set_row_spacing(7); self.codec_flow.set_column_spacing(7)
        self.codec_flow.set_max_children_per_line(4); self.codec_flow.set_min_children_per_line(2)
        self.codec_flow.set_homogeneous(True)
        cc.append(self.codec_flow)
        box.append(cc)

        mc = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        mc.add_css_class("sp-row-block")
        mi = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2); mi.set_hexpand(True)
        mi.append(_lbl("NOW PLAYING · AVRCP", "sp-eyebrow"))
        self.media_title = _lbl("Nothing playing", "sp-mono")
        self.media_title.set_ellipsize(Pango.EllipsizeMode.END)
        self.media_title.set_max_width_chars(42)
        self.media_sub = _lbl("", "sp-mono-dim")
        self.media_sub.set_ellipsize(Pango.EllipsizeMode.END)
        self.media_sub.set_max_width_chars(48)
        mi.append(self.media_title); mi.append(self.media_sub)
        mc.append(mi)
        mb = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6); mb.set_valign(Gtk.Align.CENTER)
        for text, verb in [("Prev", "previous"), ("Play / Pause", "play-pause"), ("Next", "next")]:
            b = Gtk.Button(label=text); b.add_css_class("sp-ghost-btn")
            b.connect("clicked", lambda *_, v=verb: self._bg(lambda: backend.media_action(v)))
            mb.append(b)
        mc.append(mb)
        box.append(mc)

        scroll.set_child(box)
        return scroll

    def _build_eq_tab(self) -> Gtk.Widget:
        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_propagate_natural_width(False)
        scroll.set_propagate_natural_height(False)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        box.set_margin_end(4)
        box.set_margin_bottom(6)
        top = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        top.append(_lbl("ONBOARD 10-BAND DSP EQUALIZER  (±8 dB · STORED ON P10)", "sp-eyebrow"))
        sp = Gtk.Box(); sp.set_hexpand(True); top.append(sp)
        rb = Gtk.Button(label="Read from P10"); rb.add_css_class("sp-ghost-btn")
        rb.connect("clicked", lambda *_: self.ble.refresh_hardware())
        top.append(rb)
        box.append(top)

        prow = Gtk.FlowBox()
        prow.set_selection_mode(Gtk.SelectionMode.NONE)
        prow.set_row_spacing(6); prow.set_column_spacing(6); prow.set_max_children_per_line(8)
        for pname, gains in ble_ctrl.HW_EQ_PRESETS.items():
            b = Gtk.Button(label=pname); b.add_css_class("sp-chip")
            b.connect("clicked", self._on_hw_eq_preset, list(gains))
            prow.append(b)
        box.append(prow)

        card = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        card.add_css_class("sp-row-block"); card.set_vexpand(True)
        self.eq_graph = EqCurveGraph(self.theme)
        self.eq_graph.set_content_height(96)
        card.append(self.eq_graph)

        faders = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=4)
        faders.set_homogeneous(True); faders.set_vexpand(True)
        for idx, freq in enumerate(ble_ctrl.HW_EQ_LABELS):
            col = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
            col.set_halign(Gtk.Align.CENTER)
            vl = _lbl("0", "sp-mono-dim", xalign=0.5)
            sc = Gtk.Scale.new_with_range(Gtk.Orientation.VERTICAL, -8, 8, 0.5)
            sc.set_inverted(True); sc.set_draw_value(False); sc.set_vexpand(True)
            sc.set_size_request(-1, 106); sc.add_mark(0, Gtk.PositionType.RIGHT, None)
            sc.connect("value-changed", self._on_hw_eq_band, idx)
            col.append(vl); col.append(sc); col.append(_lbl(freq, "sp-mono-dim", xalign=0.5))
            faders.append(col)
            self._eq_scales.append(sc); self._eq_val_lbls.append(vl)
        card.append(faders)
        card.append(_lbl("Smooth live DSP curve · flashes straight to headset memory.", "sp-mono-dim", xalign=0.5))
        box.append(card)
        scroll.set_child(box)
        return scroll

    def _build_buttons_tab(self) -> Gtk.Widget:
        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_propagate_natural_width(False)
        scroll.set_propagate_natural_height(False)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        box.set_margin_end(4); box.set_margin_bottom(6)
        box.append(_lbl("HARDWARE BUTTON REMAPPING  (STORED ON P10)", "sp-eyebrow"))
        card = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        card.add_css_class("sp-row-block")
        fn_labels = [label for _id, label in ble_ctrl.KEY_FUNCTIONS]
        for row in ble_ctrl.REMAP_ROWS:
            r = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
            r.add_css_class("sp-kv")
            badge = _lbl(row.badge, "sp-status-dot", xalign=0.5); badge.set_size_request(52, -1)
            info = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=1); info.set_hexpand(True)
            info.append(_lbl(row.label, "sp-mono")); info.append(_lbl(row.gesture, "sp-mono-dim"))
            dd = Gtk.DropDown.new_from_strings(fn_labels); dd.set_valign(Gtk.Align.CENTER)
            default_idx = next((i for i, (fid, _) in enumerate(ble_ctrl.KEY_FUNCTIONS) if fid == row.default_fn), 0)
            dd.set_selected(default_idx)
            dd.connect("notify::selected", self._on_remap_changed, row.key_num, row.action)
            self._remap_drops[(row.key_num, row.action)] = dd
            r.append(badge); r.append(info); r.append(dd)
            card.append(r)
        box.append(card)
        scroll.set_child(box)
        return scroll

    def _setting_switch_row(self, title: str, sub: str, key: str) -> tuple[Gtk.Box, Gtk.Switch]:
        r = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        r.add_css_class("sp-kv")
        info = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=1); info.set_hexpand(True)
        info.append(_lbl(title, "sp-mono"))
        info.append(_lbl(sub, "sp-mono-dim"))
        sw = Gtk.Switch(); sw.set_valign(Gtk.Align.CENTER)
        sw.set_active(bool(self.settings.get(key, False)))
        sw.connect("state-set", self._on_setting_switch, key)
        r.append(info); r.append(sw)
        return r, sw

    def _build_settings_tab(self) -> Gtk.Widget:
        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_propagate_natural_width(False)
        scroll.set_propagate_natural_height(False)
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        box.set_margin_end(6); box.set_margin_bottom(8)

        # ── Theme picker ─────────────────────────────────────────────────────
        tc = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        tc.add_css_class("sp-row-block")
        tc.append(_lbl("APP THEME  (LIVE HOT-SWAP)", "sp-eyebrow"))
        tflow = Gtk.FlowBox()
        tflow.set_selection_mode(Gtk.SelectionMode.NONE)
        tflow.set_row_spacing(6); tflow.set_column_spacing(6)
        tflow.set_max_children_per_line(3); tflow.set_min_children_per_line(3)
        tflow.set_homogeneous(True)
        for th in themes.THEMES:
            display_th = themes.build_system_theme() if th.key == "system" else th
            b = Gtk.Button()
            b.add_css_class("sp-theme-card")
            b.set_tooltip_text(th.desc)
            inner = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
            sw = ThemeSwatch(display_th)
            self._theme_swatches[th.key] = sw
            inner.append(sw)
            txt = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
            txt.append(_lbl(th.name, "sp-mono"))
            sub_text = (
                display_th.accent.upper() if th.key == "system"
                else ("Glass" if th.frosted else ("Light" if th.is_light else "Dark"))
            )
            sub_lbl = _lbl(sub_text, "sp-mono-dim")
            if th.key == "system":
                self._system_theme_sub = sub_lbl
            txt.append(sub_lbl)
            inner.append(txt)
            b.set_child(inner)
            b.connect("clicked", self._on_pick_theme, th.key)
            self._theme_btns[th.key] = b
            tflow.append(b)
        tc.append(tflow)
        box.append(tc)

        # ── Performance & Frame Rate ─────────────────────────────────────────
        pc = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        pc.add_css_class("sp-row-block")
        ph = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        ph.append(_lbl("ANIMATIONS & OPTIMIZATION", "sp-eyebrow"))
        sp = Gtk.Box(); sp.set_hexpand(True); ph.append(sp)
        self.perf_lbl = _lbl("VSync active", "sp-mono-dim")
        ph.append(self.perf_lbl)
        pc.append(ph)

        legacy_row, self.sw_legacy = self._setting_switch_row(
            "Legacy Compatibility Mode",
            "Disables all animations, tick clocks & transitions for older hardware",
            "legacy_mode",
        )
        pc.append(legacy_row)

        # Target FPS selector
        fr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        fr.add_css_class("sp-kv")
        fl = _lbl("Frame Rate Target", "sp-mono"); fl.set_hexpand(True); fr.append(fl)
        for k, label in [("auto", "Auto (Monitor Hz)"), ("60", "60 FPS"), ("120", "120 FPS")]:
            b = Gtk.Button(label=label); b.add_css_class("sp-chip")
            b.connect("clicked", self._on_pick_setting, "fps_mode", k)
            self._fps_btns[k] = b
            fr.append(b)
        pc.append(fr)

        # Animation intensity selector
        ir = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        ir.add_css_class("sp-kv")
        il = _lbl("Animation Intensity", "sp-mono"); il.set_hexpand(True); ir.append(il)
        for k, label in [("subtle", "Subtle"), ("balanced", "Balanced"), ("expressive", "Expressive")]:
            b = Gtk.Button(label=label); b.add_css_class("sp-chip")
            b.connect("clicked", self._on_pick_setting, "anim_intensity", k)
            self._intensity_btns[k] = b
            ir.append(b)
        pc.append(ir)

        # Poll rate selector
        pr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        pr.add_css_class("sp-kv")
        pl = _lbl("Audio Poll Rate", "sp-mono"); pl.set_hexpand(True); pr.append(pl)
        for k, label in [("fast", "Fast 1s"), ("balanced", "Balanced 1.5s"), ("eco", "Eco 3.5s")]:
            b = Gtk.Button(label=label); b.add_css_class("sp-chip")
            b.connect("clicked", self._on_pick_setting, "poll_rate", k)
            self._poll_btns[k] = b
            pr.append(b)
        pc.append(pr)

        r_pause, self.sw_pause = self._setting_switch_row(
            "Pause Animations When Unfocused",
            "Drops animation CPU to 0% whenever another window is active",
            "pause_unfocused",
        )
        r_float, self.sw_float = self._setting_switch_row(
            "Headphone Floating Motion",
            "Gentle breathing hover motion on the SA-HP P10 hero image",
            "hero_float",
        )
        r_part, self.sw_particles = self._setting_switch_row(
            "Acoustic Orbit Particles",
            "Orbiting micro-dots & comet highlight on the ANC halo ring",
            "particles",
        )
        r_harm, self.sw_harman = self._setting_switch_row(
            "Harman Target Curve Overlay",
            "Show dashed reference line inside the Hardware EQ graph",
            "harman_overlay",
        )
        pc.append(r_pause); pc.append(r_float); pc.append(r_part); pc.append(r_harm)
        box.append(pc)

        # Reset button
        rb = Gtk.Button(label="Reset All App Settings to Defaults")
        rb.add_css_class("sp-ghost-btn"); rb.set_halign(Gtk.Align.START)
        rb.connect("clicked", self._on_reset_settings)
        box.append(rb)

        scroll.set_child(box)
        return scroll

    def _build_system_tab(self) -> Gtk.Widget:
        outer = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        hdr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        hdr.append(_lbl("SLEEP TIMER & PROTOCOL INSPECTOR", "sp-eyebrow"))
        sp = Gtk.Box(); sp.set_hexpand(True); hdr.append(sp)
        copy_btn = Gtk.Button(label="Copy JSON"); copy_btn.add_css_class("sp-ghost-btn")
        copy_btn.connect("clicked", self._on_copy_json)
        hdr.append(copy_btn)
        outer.append(hdr)

        sc = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        sc.add_css_class("sp-row-block")
        sc.append(_lbl("AUTO POWER-OFF TIMER (HARDWARE)", "sp-eyebrow"))
        sr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        for mins, label in [(ble_ctrl.SLEEP_OFF, "Off"), (15, "15m"), (30, "30m"), (60, "60m"), (90, "90m"), (120, "120m")]:
            b = Gtk.Button(label=label); b.add_css_class("sp-chip")
            b.connect("clicked", lambda *_, mm=mins: self.ble.set_sleep_timer(mm))
            self._sleep_btns[mins] = b
            sr.append(b)
        sc.append(sr)
        outer.append(sc)

        scroll = Gtk.ScrolledWindow()
        scroll.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroll.set_propagate_natural_width(False)
        scroll.set_propagate_natural_height(False)
        scroll.set_vexpand(True)
        self.sys_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        self.sys_box.set_margin_end(6)
        scroll.set_child(self.sys_box)
        outer.append(scroll)
        return outer

    # ── Simple Mode ──────────────────────────────────────────────────────────

    def _build_simple_view(self) -> Gtk.Widget:
        self._simple_wide = None
        self.simple_root = Gtk.Grid()
        self.simple_root.set_row_spacing(14)
        self.simple_root.set_column_spacing(14)
        self.simple_root.set_halign(Gtk.Align.FILL)
        self.simple_root.set_valign(Gtk.Align.CENTER)
        self.simple_root.set_vexpand(True)
        self._set_margins(self.simple_root, 12, 18, 28, 28)

        self.simple_hero = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=18)
        self.simple_hero.set_halign(Gtk.Align.CENTER)
        self.s_stage = HeadphoneStage(152, self.theme)
        self.s_stage.set_halign(Gtk.Align.CENTER)
        self.s_stage.set_valign(Gtk.Align.CENTER)
        self.simple_hero.append(self.s_stage)
        self.simple_info = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        self.simple_info.set_valign(Gtk.Align.CENTER)
        self.s_title = _lbl("Headphones Ready", "sp-display")
        self.s_sub = _lbl("Battery: --", "sp-sub")
        self.s_conn_btn = Gtk.Button(label="Disconnect")
        self.s_conn_btn.add_css_class("sp-ghost-btn")
        self.s_conn_btn.set_halign(Gtk.Align.START)
        self.s_conn_btn.connect("clicked", self._on_toggle_connect)
        self.simple_info.append(self.s_title)
        self.simple_info.append(self.s_sub)
        self.simple_info.append(self.s_conn_btn)
        self.simple_hero.append(self.simple_info)

        self.simple_anc_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        self.simple_anc_row.set_homogeneous(True)
        for key, label in [("anc", "Block Noise"), ("transparency", "Hear Around"), ("off", "Normal")]:
            b = Gtk.Button(label=label)
            b.add_css_class("sp-big-btn")
            b.connect("clicked", self._on_top_anc, key)
            self._simple_anc_btns[key] = b
            self.simple_anc_row.append(b)

        self.s_output_btn = Gtk.Button(label="Use Headphones for Sound")
        self.s_output_btn.add_css_class("sp-big-btn")
        self.s_output_btn.connect("clicked", self._on_set_default)

        self.s_volume_card = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10)
        self.s_volume_card.add_css_class("sp-row-block")
        vr = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
        vr.set_homogeneous(True)
        bd = Gtk.Button(label="−  Quieter"); bd.add_css_class("sp-big-btn")
        bd.connect("clicked", lambda *_: self._nudge_vol(-10))
        self.s_vol_lbl = _lbl("--%", "sp-big-num", xalign=0.5)
        bu = Gtk.Button(label="+  Louder"); bu.add_css_class("sp-big-btn")
        bu.connect("clicked", lambda *_: self._nudge_vol(10))
        vr.append(bd); vr.append(self.s_vol_lbl); vr.append(bu)
        self.s_volume_card.append(vr)
        self.s_mute_btn = Gtk.Button(label="Mute Sound"); self.s_mute_btn.add_css_class("sp-big-btn")
        self.s_mute_btn.connect("clicked", self._on_toggle_mute)
        self.s_volume_card.append(self.s_mute_btn)

        self.simple_media_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        self.simple_media_row.set_homogeneous(True)
        for text, verb in [("◀  Back", "previous"), ("⏯  Play / Pause", "play-pause"), ("Next  ▶", "next")]:
            b = Gtk.Button(label=text); b.add_css_class("sp-big-btn")
            b.connect("clicked", lambda *_, v=verb: self._bg(lambda: backend.media_action(v)))
            self.simple_media_row.append(b)

        self._simple_children = [
            self.simple_hero,
            self.simple_anc_row,
            self.s_output_btn,
            self.s_volume_card,
            self.simple_media_row,
        ]
        for idx, c in enumerate(self._simple_children):
            self.simple_root.attach(c, 0, idx, 1, 1)

        self.simple_clamp = Adw.Clamp()
        self.simple_clamp.set_maximum_size(1120)
        self.simple_clamp.set_tightening_threshold(760)
        self.simple_clamp.set_vexpand(True)
        self.simple_clamp.set_child(self.simple_root)
        return self.simple_clamp

    # ── Settings Handlers ────────────────────────────────────────────────────

    def _on_pick_theme(self, _btn, key: str) -> None:
        self.settings["theme"] = key
        self._apply_theme_and_perf()

    def _on_pick_setting(self, _btn, key: str, value: str) -> None:
        self.settings[key] = value
        self._apply_theme_and_perf()

    def _on_setting_switch(self, _sw, state: bool, key: str) -> bool:
        if self._syncing:
            return False
        self.settings[key] = bool(state)
        self._apply_theme_and_perf()
        return False

    def _on_reset_settings(self, _btn) -> None:
        keep_simple = self.simple_mode
        self.settings = {**DEFAULT_SETTINGS, "simple_mode": keep_simple}
        self._syncing = True
        try:
            self.sw_legacy.set_active(False)
            self.sw_pause.set_active(True)
            self.sw_float.set_active(True)
            self.sw_particles.set_active(True)
            self.sw_harman.set_active(True)
        finally:
            self._syncing = False
        self._apply_theme_and_perf()

    # ── Polling & Sync ───────────────────────────────────────────────────────

    def _poll_tick(self) -> bool:
        self._tick_n += 1
        if not self.is_active() and (self._tick_n % 3 != 0):
            return True
        if not self._polling:
            self._request_poll(deep=False)
        return True

    def _request_poll(self, deep: bool = False) -> None:
        if self._closed:
            return
        if deep:
            self._deep_next = True
        if self._polling:
            return
        self._polling = True
        want_deep = self._deep_next
        self._deep_next = False

        def work() -> None:
            s = self.cache.fetch(deep=want_deep)
            GLib.idle_add(self._apply_audio, s)

        threading.Thread(target=work, daemon=True).start()

    def _bg(self, fn, deep_after: bool = False) -> None:
        def work() -> None:
            try:
                fn()
            finally:
                GLib.idle_add(lambda: (self._request_poll(deep=deep_after), False)[1])

        threading.Thread(target=work, daemon=True).start()

    def _on_refresh(self, _btn) -> None:
        self._request_poll(deep=True)
        self.ble.refresh_hardware()

    def _on_simple_toggled(self, btn: Gtk.ToggleButton) -> None:
        self.simple_mode = btn.get_active()
        self.view_stack.set_visible_child_name("simple" if self.simple_mode else "pro")
        self.settings["simple_mode"] = self.simple_mode
        try:
            surf = self.get_surface()
            if surf:
                self._apply_simple_layout(int(surf.get_width()) >= self._wide_threshold)
        except Exception:
            pass
        backend.save_settings(self.settings)

    def _switch_tab(self, _btn, key: str) -> None:
        if _btn is not None and self.pro_stack.get_visible_child_name() == key:
            return
        self.pro_stack.set_visible_child_name(key)
        for k, b in self._tab_btns.items():
            (b.add_css_class if k == key else b.remove_css_class)("sp-tab-on")
        if key == "system":
            self._rebuild_system()
        elif key == "settings":
            self._update_perf_readout()

    def _on_ble_state(self, st: ble_ctrl.BleState) -> None:
        if self._closed:
            return
        self.ble_state = st
        if st.ble_mac and st.ble_mac != self.settings.get("ble_mac_hint"):
            self.settings["ble_mac_hint"] = st.ble_mac
            backend.save_settings(self.settings)
        self._syncing = True
        legacy = bool(self.settings["legacy_mode"])
        try:
            if st.connected:
                self.ble_pill.set_label("BLE LIVE")
                self.ble_pill.add_css_class("sp-status-live")
                self.ble_hint_lbl.set_label(f"FW {st.firmware}" if st.firmware else "Hardware synced")
            else:
                self.ble_pill.set_label("BLE WAIT")
                self.ble_pill.remove_css_class("sp-status-live")
                self.ble_hint_lbl.set_label(st.status_text)

            bat = st.battery if st.battery is not None else self.snap.battery
            self.bat_ring.set_battery(bat, st.charging, legacy=legacy)
            self.stage.set_state(st.connected or self.snap.connected, st.anc_key)
            self.s_stage.set_state(st.connected or self.snap.connected, st.anc_key)

            anc_def = ble_ctrl.ANC_BY_KEY.get(st.anc_key, ble_ctrl.ANC_BY_KEY["off"])
            top_group = "off" if st.anc_key == "off" else ("transparency" if st.anc_key == "transparency" else "anc")
            if top_group == "anc":
                self._last_anc_group = st.anc_key
            for k, b in self._anc_top_btns.items():
                (b.add_css_class if k == top_group else b.remove_css_class)("sp-anc-pill-on")
                b.set_sensitive(st.connected)
            for k, b in self._simple_anc_btns.items():
                (b.add_css_class if k == top_group else b.remove_css_class)("sp-big-btn-on")
                b.set_sensitive(st.connected)

            self.scene_row.set_visible(top_group == "anc")
            self.level_row.set_visible(top_group == "anc" and anc_def.has_levels)
            for k, b in self._scene_btns.items():
                (b.add_css_class if k == st.anc_key else b.remove_css_class)("sp-chip-on")
            for lv, b in self._level_btns.items():
                (b.add_css_class if lv == st.anc_level else b.remove_css_class)("sp-chip-on")

            self.anc_desc_lbl.set_label(anc_def.desc if st.connected else f"{st.status_text} · click Refresh to re-attach")
            self.gaming_switch.set_active(st.gaming_mode)
            self.gaming_switch.set_sensitive(st.connected)

            for mins, b in self._sleep_btns.items():
                (b.add_css_class if mins == st.sleep_minutes else b.remove_css_class)("sp-chip-on")
                b.set_sensitive(st.connected)

            eq_editing = time.monotonic() < self._eq_touch_until
            self.eq_graph.set_gains(self.ble_state.eq_gains if eq_editing else st.eq_gains, instant=legacy)
            for i in range(10):
                val = st.eq_gains[i]
                self._eq_scales[i].set_sensitive(st.connected)
                if eq_editing:
                    continue
                if abs(self._eq_scales[i].get_value() - val) > 0.01:
                    self._eq_scales[i].set_value(val)
                self._eq_val_lbls[i].set_label(_fmt_db(val))

            for (kn, act), dd in self._remap_drops.items():
                dd.set_sensitive(st.connected)
                if (kn, act) in st.key_map:
                    fn = st.key_map[(kn, act)]
                    dd.set_selected(next((i for i, (fid, _) in enumerate(ble_ctrl.KEY_FUNCTIONS) if fid == fn), 0))

            if self.pro_stack.get_visible_child_name() == "system":
                self._rebuild_system()
        finally:
            self._syncing = False

    def _apply_audio(self, snap: backend.DeviceSnapshot) -> bool:
        if self._closed:
            return False
        self._polling = False
        self.snap = snap
        if snap.mac and snap.mac != self.settings.get("target_mac") and not _CLI_ARGS.mac:
            self.settings["target_mac"] = snap.mac
            self.cache.set_hint_mac(snap.mac)
            backend.save_settings(self.settings)
        self._syncing = True
        legacy = bool(self.settings["legacy_mode"])
        try:
            self.hero_name.set_label(snap.alias or snap.name)
            bat = self.ble_state.battery if self.ble_state.battery is not None else snap.battery
            self.bat_ring.set_battery(bat, self.ble_state.charging, legacy=legacy)
            self.stage.set_state(self.ble_state.connected or snap.connected, self.ble_state.anc_key)
            self.s_stage.set_state(self.ble_state.connected or snap.connected, self.ble_state.anc_key)

            codec_short = backend.PROFILE_LABELS.get(snap.active_profile, (snap.active_profile or "—", ""))[0]
            meta = []
            if snap.connected and snap.active_profile:
                meta.append(codec_short)
            if snap.codec_decoded.get("Max Bitrate"):
                meta.append(snap.codec_decoded["Max Bitrate"].split("(~")[-1].rstrip(")"))
            if snap.sink_format:
                meta.append(snap.sink_format)
            if not snap.audio_available:
                meta.append("Install pactl for audio control")
            self.hero_meta.set_label("  ·  ".join(meta) if meta else (snap.mac or "Pair SA-HP P10 in Bluetooth"))

            if snap.connected:
                self.a2dp_pill.set_label("AUDIO ON")
                self.a2dp_pill.add_css_class("sp-status-live")
                self.conn_btn.set_label("Disconnect")
                self.s_title.set_label("Headphones Connected")
                self.s_sub.set_label(f"Battery: {bat}%" if bat is not None else "Connected")
                self.s_conn_btn.set_label("Disconnect")
            else:
                self.a2dp_pill.set_label("OFFLINE")
                self.a2dp_pill.remove_css_class("sp-status-live")
                self.conn_btn.set_label("Connect")
                self.s_title.set_label("Headphones Off")
                self.s_sub.set_label("Tap Connect to link")
                self.s_conn_btn.set_label("Connect")

            can_audio = bool(snap.connected and snap.sink_name)
            for w in (self.vol_scale, self.bal_scale, self.mute_btn, self.s_mute_btn):
                w.set_sensitive(can_audio)
            self.default_btn.set_sensitive(can_audio and not snap.is_default_sink)
            self.s_output_btn.set_sensitive(can_audio and not snap.is_default_sink)
            if snap.is_default_sink:
                self.default_btn.set_label("Default Output ✓")
                self.s_output_btn.set_label("Sound is Playing on Headphones  ✓")
                self.s_output_btn.add_css_class("sp-big-btn-on")
            else:
                self.default_btn.set_label("Use as Default Output")
                self.s_output_btn.set_label("Use Headphones for Sound")
                self.s_output_btn.remove_css_class("sp-big-btn-on")

            now_m = time.monotonic()
            if self._vol_optimistic is not None and (now_m >= self._vol_optimistic_until or snap.volume_pct == self._vol_optimistic):
                self._vol_optimistic = None
            disp_vol = self._vol_optimistic if self._vol_optimistic is not None else snap.volume_pct
            self.vol_scale.set_value(disp_vol)
            self.vol_lbl.set_label(f"{disp_vol}%")
            self.s_vol_lbl.set_label("MUTED" if snap.muted else f"{disp_vol}%")
            self.mute_btn.set_label("Unmute" if snap.muted else "Mute")
            self.s_mute_btn.set_label("Unmute Sound" if snap.muted else "Mute Sound")

            if snap.volume_pct > 0:
                self._last_balance = snap.balance
            bal_pct = int(round(self._last_balance * 100))
            self.bal_scale.set_value(bal_pct)
            self.bal_lbl.set_label("Center" if abs(bal_pct) <= 2 else (f"{-bal_pct}% L" if bal_pct < 0 else f"{bal_pct}% R"))

            psig = tuple((p.name, p.available) for p in snap.profiles)
            if psig != self._last_profile_sig:
                self._rebuild_codecs(snap)
                self._last_profile_sig = psig
            for pn, btn in self._codec_btns.items():
                (btn.add_css_class if pn == snap.active_profile else btn.remove_css_class)("sp-codec-btn-on")

            if snap.media_title:
                self.media_title.set_label(snap.media_title)
                self.media_sub.set_label(" · ".join(x for x in [snap.media_artist, snap.media_player, snap.media_status] if x))
            else:
                self.media_title.set_label("Nothing playing")
                self.media_sub.set_label(snap.media_status)
        finally:
            self._syncing = False
        return False

    def _rebuild_codecs(self, snap: backend.DeviceSnapshot) -> None:
        ch = self.codec_flow.get_first_child()
        while ch is not None:
            nx = ch.get_next_sibling(); self.codec_flow.remove(ch); ch = nx
        self._codec_btns.clear()
        usable = [x for x in snap.profiles if x.name != "off"]
        if not usable:
            self.codec_flow.append(_lbl(
                "Connect headphones over Bluetooth to switch codecs (AAC / SBC-XQ / SBC / Handsfree)."
                if snap.audio_available else "Install pactl (pipewire-pulse / pulseaudio-utils) to switch codecs.",
                "sp-mono-dim",
                wrap=True,
            ))
            return
        order = ["a2dp-sink", "a2dp-sink-sbc_xq", "a2dp-sink-sbc", "headset-head-unit"]
        for p in sorted(usable, key=lambda x: order.index(x.name) if x.name in order else 99):
            b = Gtk.Button(); b.add_css_class("sp-codec-btn")
            inner = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=2)
            inner.append(_lbl(p.title, "", xalign=0.0))
            inner.append(_lbl(p.subtitle.split("·")[0].strip(), "sp-mono-dim", xalign=0.0))
            b.set_child(inner)
            b.set_sensitive(p.available and snap.audio_available)
            card = snap.card_name
            b.connect("clicked", lambda *_, cn=card, pn=p.name: self._bg(lambda: backend.set_profile(cn, pn), deep_after=True))
            self._codec_btns[p.name] = b
            self.codec_flow.append(b)

    def _kv_block(self, title: str, rows: list[tuple[str, str]]) -> Gtk.Widget:
        card = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
        card.add_css_class("sp-row-block")
        card.append(_lbl(title, "sp-eyebrow"))
        for k, v in rows:
            r = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=12)
            r.add_css_class("sp-kv")
            kl = _lbl(k, "sp-sub"); kl.set_size_request(145, -1)
            vl = _lbl(v, "sp-mono", wrap=True)
            vl.set_wrap_mode(Pango.WrapMode.WORD_CHAR)
            vl.set_width_chars(1)
            vl.set_max_width_chars(56)
            vl.set_selectable(True); vl.set_hexpand(True)
            r.append(kl); r.append(vl)
            card.append(r)
        return card

    def _rebuild_system(self) -> None:
        st = self.ble_state
        sig = (
            st.connected, st.ble_mac, st.firmware, st.anc_mode_raw, st.anc_scene_raw,
            st.anc_level, st.sleep_minutes, tuple(st.tx_rx_log[-8:]),
            self.snap.connected, self.snap.sink_format, tuple(sorted(self.snap.codec_decoded.items())),
        )
        if sig == self._last_info_sig:
            return
        self._last_info_sig = sig
        ch = self.sys_box.get_first_child()
        while ch is not None:
            nx = ch.get_next_sibling(); self.sys_box.remove(ch); ch = nx

        self.sys_box.append(self._kv_block("HARDWARE & BLE GATT", [
            ("Classic MAC", self.snap.mac),
            ("BLE Control MAC", st.ble_mac or "Searching…"),
            ("Firmware", st.firmware or "—"),
            ("Chipset", self.snap.chipset_label),
            ("ANC Raw State", f"mode={st.anc_mode_raw} scene={st.anc_scene_raw} level={st.anc_level}"),
            ("GATT Write UUID", st.write_uuid or "—"),
            ("GATT Notify UUID", st.notify_uuid or "—"),
        ]))
        tp = [("PipeWire Format", self.snap.sink_format or "—")]
        tp.extend(self.snap.codec_decoded.items())
        self.sys_box.append(self._kv_block("A2DP TRANSPORT", tp))

        log_card = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
        log_card.add_css_class("sp-row-block")
        log_card.append(_lbl("LIVE RCSP PACKET LOG", "sp-eyebrow"))
        ll = _lbl("\n".join(st.tx_rx_log[-10:]) if st.tx_rx_log else "No BLE packets yet.", "sp-console", wrap=True)
        ll.set_wrap_mode(Pango.WrapMode.CHAR)
        ll.set_width_chars(1)
        ll.set_max_width_chars(72)
        ll.set_selectable(True)
        ll.set_hexpand(True)
        log_card.append(ll)
        self.sys_box.append(log_card)

        credit = _lbl("Spigen Pulse · Developed by Asmit Upadhyay", "sp-mono-dim", xalign=0.5)
        credit.set_margin_top(4)
        credit.set_margin_bottom(4)
        self.sys_box.append(credit)

    # ── Actions ──────────────────────────────────────────────────────────────

    def _on_top_anc(self, _btn, group: str) -> None:
        if not self.ble_state.connected:
            return
        if group == "off":
            self.ble.set_anc("off")
        elif group == "transparency":
            self.ble.set_anc("transparency")
        else:
            target = self._last_anc_group if self._last_anc_group in ("adaptive", "deep", "commuting", "indoor", "anti_wind") else "adaptive"
            self.ble.set_anc(target)

    def _on_gaming_toggled(self, _sw, state: bool) -> bool:
        if not self._syncing and self.ble_state.connected:
            self.ble.set_gaming(state)
        return False

    def _on_hw_eq_preset(self, _btn, gains: list[float]) -> None:
        if self._eq_timer is not None:
            GLib.source_remove(self._eq_timer)
            self._eq_timer = None
        self._eq_touch_until = time.monotonic() + self._eq_touch_ms
        gains = [max(-8.0, min(8.0, float(g))) for g in gains[:10]]
        if len(gains) != 10:
            return
        self.ble_state.eq_gains = list(gains)
        self.eq_graph.set_gains(gains, instant=bool(self.settings["legacy_mode"]))
        was_syncing = self._syncing
        self._syncing = True
        try:
            for i, sc in enumerate(self._eq_scales):
                sc.set_value(gains[i])
                self._eq_val_lbls[i].set_label(_fmt_db(gains[i]))
        finally:
            self._syncing = was_syncing
        if self.ble_state.connected:
            self.ble.set_hw_eq(gains)

    def _on_hw_eq_band(self, scale: Gtk.Scale, idx: int) -> None:
        if self._syncing:
            return
        self._eq_touch_until = time.monotonic() + self._eq_touch_ms
        val = scale.get_value()
        self._eq_val_lbls[idx].set_label(_fmt_db(val))
        gains = [s.get_value() for s in self._eq_scales]
        self.ble_state.eq_gains = list(gains)
        self.eq_graph.set_gains(gains, instant=bool(self.settings["legacy_mode"]))
        if not self.ble_state.connected:
            return
        if self._eq_timer is not None:
            GLib.source_remove(self._eq_timer)

        def commit() -> bool:
            self._eq_timer = None
            if not self._closed and self.ble_state.connected:
                self.ble.set_hw_eq(gains)
            return False

        self._eq_timer = GLib.timeout_add(70, commit)

    def _on_remap_changed(self, dd: Gtk.DropDown, _pspec, key_num: int, action: int) -> None:
        if self._syncing or not self.ble_state.connected:
            return
        idx = dd.get_selected()
        if 0 <= idx < len(ble_ctrl.KEY_FUNCTIONS):
            self.ble.set_key_mapping(key_num, action, ble_ctrl.KEY_FUNCTIONS[idx][0])

    def _on_toggle_connect(self, _btn) -> None:
        self.conn_btn.set_sensitive(False)
        self.s_conn_btn.set_sensitive(False)
        was_connected = self.snap.connected
        mac = self.snap.mac
        dev_path = self.snap.device_path
        if was_connected:
            self.ble.disconnect()
            fn = lambda: backend.bt_disconnect(mac, dev_path)
        else:
            fn = lambda: backend.bt_connect(mac, dev_path)

        def work() -> None:
            fn()

            def done() -> bool:
                if self._closed:
                    return False
                self.conn_btn.set_sensitive(True)
                self.s_conn_btn.set_sensitive(True)
                self._request_poll(deep=True)
                if not was_connected:
                    self.ble.reconnect_now()
                return False

            GLib.idle_add(done)

        threading.Thread(target=work, daemon=True).start()

    def _on_set_default(self, _btn) -> None:
        if self.snap.sink_name:
            self._bg(lambda: backend.set_default_sink(self.snap.sink_name))

    def _on_toggle_mute(self, _btn) -> None:
        if self.snap.sink_name:
            want = not self.snap.muted
            self._bg(lambda: backend.set_mute(self.snap.sink_name, want))

    def _nudge_vol(self, delta: int) -> None:
        if not self.snap.sink_name:
            return
        now_m = time.monotonic()
        base = self._vol_optimistic if (self._vol_optimistic is not None and now_m < self._vol_optimistic_until) else self.snap.volume_pct
        nv = max(0, min(150, base + delta))
        self._vol_optimistic = nv
        self._vol_optimistic_until = now_m + 2.0
        self._syncing = True
        try:
            self.vol_scale.set_value(nv)
        finally:
            self._syncing = False
        self.vol_lbl.set_label(f"{nv}%")
        self.s_vol_lbl.set_label("MUTED" if self.snap.muted else f"{nv}%")
        bal = self._last_balance if base == 0 else self.snap.balance
        self._bg(lambda: backend.set_volume_balance(self.snap.sink_name, nv, bal))

    def _on_vol_changed(self, _sc) -> None:
        if self._syncing or not self.snap.sink_name:
            return
        v = int(round(self.vol_scale.get_value()))
        b = self.bal_scale.get_value() / 100.0
        self._vol_optimistic = v
        self._vol_optimistic_until = time.monotonic() + 2.0
        self._last_balance = b
        self.vol_lbl.set_label(f"{v}%")
        self.s_vol_lbl.set_label("MUTED" if self.snap.muted else f"{v}%")
        self.bal_lbl.set_label("Center" if abs(b) <= 0.02 else (f"{int(round(-b * 100))}% L" if b < 0 else f"{int(round(b * 100))}% R"))
        if self._vol_timer is not None:
            GLib.source_remove(self._vol_timer)
        sink = self.snap.sink_name

        def commit() -> bool:
            self._vol_timer = None
            if not self._closed:
                threading.Thread(target=lambda: backend.set_volume_balance(sink, v, b), daemon=True).start()
            return False

        self._vol_timer = GLib.timeout_add(40, commit)

    def _on_copy_json(self, btn: Gtk.Button) -> None:
        data = backend.build_report_dict(self.snap)
        data["ble"] = {
            "mac": self.ble_state.ble_mac,
            "firmware": self.ble_state.firmware,
            "anc_mode": self.ble_state.anc_key,
            "anc_level": self.ble_state.anc_level,
            "gaming_mode": self.ble_state.gaming_mode,
            "eq_gains": self.ble_state.eq_gains,
        }
        Gdk.Display.get_default().get_clipboard().set(json.dumps(data, indent=2))
        btn.set_label("Copied ✓")
        if self._copy_timer is not None:
            GLib.source_remove(self._copy_timer)

        def restore_label() -> bool:
            self._copy_timer = None
            if not self._closed:
                btn.set_label("Copy JSON")
            return False

        self._copy_timer = GLib.timeout_add_seconds(2, restore_label)

    def _on_close(self, _win) -> bool:
        self._closed = True
        if self._tick_cb_id is not None:
            self.remove_tick_callback(self._tick_cb_id)
            self._tick_cb_id = None
        for attr in ("_poll_source_id", "_vol_timer", "_eq_timer", "_copy_timer", "_system_reload_timer"):
            sid = getattr(self, attr, None)
            if sid is not None:
                GLib.source_remove(sid)
                setattr(self, attr, None)
        if self._gtk_css_monitor is not None:
            try:
                self._gtk_css_monitor.cancel()
            except Exception:
                pass
            self._gtk_css_monitor = None
        try:
            sm = Adw.StyleManager.get_default()
            for sid in self._style_sig_ids:
                sm.disconnect(sid)
        except Exception:
            pass
        self._style_sig_ids.clear()
        self.ble.close()
        self.cache.close()
        return False


class SpigenPulseApp(Adw.Application):
    def __init__(self) -> None:
        super().__init__(application_id="dev.ryoku.spigenpulse")
        self._css_provider: Gtk.CssProvider | None = None

    def do_activate(self) -> None:
        if self._css_provider is None:
            self._css_provider = Gtk.CssProvider()
            Gtk.StyleContext.add_provider_for_display(
                Gdk.Display.get_default(),
                self._css_provider,
                Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION,
            )
        win = self.props.active_window
        if not win:
            win = SpigenPulseWindow(self, self._css_provider)
        win.present()


if __name__ == "__main__":
    app = SpigenPulseApp()
    # Let our argparse handle --check/--mac/--simple/--legacy cleanly
    sys.exit(app.run([sys.argv[0]]))
