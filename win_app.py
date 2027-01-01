#!/usr/bin/env python3
"""Spigen Pulse — Windows 10/11 desktop companion app for Spigen Audio SA-HP P10.

Uses a loopback-only HTTP API + sleek GPU-accelerated HTML5/Canvas UI rendered in
Edge WebView2 via `pywebview` (with automatic browser fallback). Shares the pure
Python RCSP protocol (`rcsp.py`) and theme system (`themes.py`) with Linux.

Developed by Asmit Upadhyay.
"""
from __future__ import annotations

import argparse
import json
import mimetypes
import os
import pathlib
import secrets
import sys
import threading
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any
from urllib.parse import urlparse

APP_DIR = pathlib.Path(getattr(sys, "_MEIPASS", pathlib.Path(__file__).resolve().parent))
if str(APP_DIR) not in sys.path:
    sys.path.insert(0, str(APP_DIR))

import deps
import rcsp
import sony_mdr
import themes
import win_audio
from ble_winrt import BleakSpigenController
from sony_ctrl import SonyRfcommController

WEB_DIR = APP_DIR / "web_ui"

STATIC_FILES: dict[str, tuple[pathlib.Path, str]] = {
    "/": (WEB_DIR / "index.html", "text/html; charset=utf-8"),
    "/index.html": (WEB_DIR / "index.html", "text/html; charset=utf-8"),
    "/style.css": (WEB_DIR / "style.css", "text/css; charset=utf-8"),
    "/app.js": (WEB_DIR / "app.js", "application/javascript; charset=utf-8"),
    "/hero.png": (APP_DIR / "hero.png", "image/png"),
    "/icon.png": (APP_DIR / "icon.png", "image/png"),
}

DEFAULT_SETTINGS: dict[str, Any] = {
    "simple_mode": False,
    "theme": "system",
    "legacy_mode": False,
    "fps_mode": "auto",
    "anim_intensity": "expressive",
    "pause_unfocused": True,
    "hero_float": True,
    "particles": True,
    "harman_overlay": True,
    "poll_rate": "balanced",
    "ble_mac_hint": "",
    "sony_mac_hint": "",
    "device_pref": "auto",
    "sony_preview_model": "auto",
}


def settings_path() -> pathlib.Path:
    if os.name == "nt" and os.environ.get("APPDATA"):
        return pathlib.Path(os.environ["APPDATA"]) / "spigen-pulse" / "settings.json"
    return pathlib.Path(os.environ.get("XDG_CONFIG_HOME") or (pathlib.Path.home() / ".config")) / "spigen-pulse" / "settings.json"


def load_settings() -> dict[str, Any]:
    path = settings_path()
    try:
        if path.is_file():
            data = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return {**DEFAULT_SETTINGS, **data}
    except Exception:
        pass
    return dict(DEFAULT_SETTINGS)


def save_settings(data: dict[str, Any]) -> None:
    path = settings_path()
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        tmp.replace(path)
    except Exception:
        pass


def theme_to_dict(th: themes.Theme) -> dict[str, Any]:
    return {
        "key": th.key,
        "name": th.name,
        "desc": th.desc,
        "bg": th.bg,
        "surface": th.surface,
        "block": th.block,
        "pill_bg": th.pill_bg,
        "pill_hover": th.pill_hover,
        "fg": th.fg,
        "fg_muted": th.fg_muted,
        "fg_dim": th.fg_dim,
        "accent": th.accent,
        "accent_fg": th.accent_fg,
        "border": th.border,
        "border_strong": th.border_strong,
        "track": th.track,
        "is_light": th.is_light,
        "frosted": th.frosted,
    }


class PulseBridge:
    """Thread-safe controller backing the loopback HTTP API."""

    def __init__(self, hint_mac: str = "", force_simple: bool = False, force_legacy: bool = False) -> None:
        self._lock = threading.RLock()
        self.settings = load_settings()
        if force_simple:
            self.settings["simple_mode"] = True
        if force_legacy:
            self.settings["legacy_mode"] = True
        if hint_mac:
            self.settings["ble_mac_hint"] = hint_mac.strip().upper()
        self.token = secrets.token_urlsafe(24)
        self.ble_state = rcsp.BleState()
        self.sony_state = sony_mdr.SonyState()
        self.ble = BleakSpigenController(self._on_ble_change, hint_mac=str(self.settings.get("ble_mac_hint", "")))
        self.sony = SonyRfcommController(self._on_sony_change, hint_mac=str(self.settings.get("sony_mac_hint", "")))

    def _on_ble_change(self, snap: rcsp.BleState) -> None:
        with self._lock:
            self.ble_state = snap
            if snap.ble_mac and snap.ble_mac != self.settings.get("ble_mac_hint"):
                self.settings["ble_mac_hint"] = snap.ble_mac
                save_settings(self.settings)

    def _on_sony_change(self, snap: sony_mdr.SonyState) -> None:
        with self._lock:
            self.sony_state = snap
            if snap.mac and snap.mac != self.settings.get("sony_mac_hint"):
                self.settings["sony_mac_hint"] = snap.mac
                save_settings(self.settings)

    def start_ble(self) -> None:
        self.ble.start()
        self.sony.start()

    def get_state(self) -> dict[str, Any]:
        with self._lock:
            st = self.ble_state.clone()
            sy = self.sony_state.clone()
            cfg = dict(self.settings)
        audio = win_audio.get_audio_state()
        sys_theme = themes.build_system_theme()
        all_themes = [
            theme_to_dict(sys_theme if t.key == "system" else t)
            for t in themes.THEMES
        ]
        active_key = str(cfg.get("theme", "system"))
        pref = str(cfg.get("device_pref", "auto"))
        sink_name = str(audio.get("sink_name") or "")
        sink_is_sony = sony_mdr.is_sony_device_name(sink_name)
        if pref == "sony":
            active_brand = "sony"
        elif pref == "spigen":
            active_brand = "spigen"
        else:
            active_brand = "sony" if ((sy.connected or sink_is_sony) and not st.connected) else "spigen"
        active_theme = theme_to_dict(themes.resolve_theme(active_key))
        sony_preview = str(cfg.get("sony_preview_model", "auto"))
        if active_brand == "sony":
            if sony_preview != "auto" and sony_preview in sony_mdr.MODEL_HERO_BY_KEY:
                active_hero = sony_mdr.MODEL_HERO_BY_KEY[sony_preview]
            else:
                detected_name = sy.name or (sink_name if sink_is_sony else "")
                active_hero = sony_mdr.match_model_hero(detected_name, fallback_key="wh_1000xm5")
        else:
            active_hero = sony_mdr.MODEL_HERO_BY_KEY["spigen_p10"]
        hero_img_key = "wh_1000xm4" if active_hero.key == "wh_1000xm3" else active_hero.key
        hero_path = APP_DIR / "heroes" / f"{hero_img_key}.png"
        hero_url = f"/heroes/{hero_img_key}.png" if hero_path.is_file() else "/hero.png"
        return {
            "app": rcsp.APP_NAME,
            "version": rcsp.APP_VERSION,
            "author": rcsp.APP_AUTHOR,
            "platform": sys.platform,
            "token": self.token,
            "settings": cfg,
            "active_brand": active_brand,
            "active_hero": {
                "key": active_hero.key,
                "display_name": active_hero.display_name,
                "form_factor": active_hero.form_factor,
                "image_url": hero_url,
                "primary": active_hero.primary,
                "secondary": active_hero.secondary,
                "accent": active_hero.accent,
                "desc": active_hero.desc,
            },
            "model_heroes": [
                {
                    "key": m.key,
                    "display_name": m.display_name,
                    "form_factor": m.form_factor,
                    "primary": m.primary,
                    "secondary": m.secondary,
                    "accent": m.accent,
                    "desc": m.desc,
                }
                for m in sony_mdr.SONY_MODEL_HEROES
            ],
            "theme": active_theme,
            "themes": all_themes,
            "audio": audio,
            "sony": {
                "connected": sy.connected,
                "connecting": sy.connecting,
                "status_text": sy.status_text,
                "mac": sy.mac,
                "name": sy.name or "Sony Headphones",
                "firmware": sy.firmware,
                "protocol_version": sy.protocol_version,
                "battery": sy.battery,
                "battery_charging": sy.battery_charging,
                "battery_left": sy.battery_left,
                "left_charging": sy.left_charging,
                "battery_right": sy.battery_right,
                "right_charging": sy.right_charging,
                "battery_case": sy.battery_case,
                "case_charging": sy.case_charging,
                "anc_mode": sy.anc_mode,
                "asm_level": sy.asm_level,
                "asm_voice": sy.asm_voice,
                "eq_preset_id": sy.eq_preset_id,
                "eq_bands": sy.eq_bands,
                "clear_bass": sy.clear_bass,
                "has_clear_bass": sy.has_clear_bass,
                "audio_codec": sy.audio_codec,
                "connection_mode": sy.connection_mode,
                "dsee_enabled": sy.dsee_enabled,
                "speak_to_chat": sy.speak_to_chat,
                "wearing_detection": sy.wearing_detection,
                "auto_power_off": sy.auto_power_off,
                "voice_guidance": sy.voice_guidance,
                "capabilities": sy.capabilities,
                "tx_rx_log": sy.tx_rx_log[-12:],
            },
            "sony_meta": {
                "eq_presets": [
                    {"id": pid, "name": sony_mdr.EQ_PRESET_NAMES.get(pid, f"0x{pid:02X}")}
                    for pid in sony_mdr.EQ_PRESET_UI_ORDER
                ],
                "auto_power_off": [
                    {"minutes": m, "label": lbl}
                    for m, lbl in sony_mdr.AUTO_POWER_OFF_OPTIONS
                ],
                "connection_modes": [
                    {"id": k, "label": v}
                    for k, v in sony_mdr.PRIOR_MODE_NAMES.items()
                ],
            },
            "ble": {
                "connected": st.connected,
                "connecting": st.connecting,
                "status_text": st.status_text,
                "ble_mac": st.ble_mac,
                "write_uuid": st.write_uuid,
                "notify_uuid": st.notify_uuid,
                "firmware": st.firmware,
                "name": st.name or "SA-HP P10",
                "battery": st.battery,
                "charging": st.charging,
                "anc_key": st.anc_key,
                "anc_level": st.anc_level,
                "anc_mode_raw": st.anc_mode_raw,
                "anc_scene_raw": st.anc_scene_raw,
                "gaming_mode": st.gaming_mode,
                "sleep_minutes": st.sleep_minutes,
                "eq_gains": st.eq_gains,
                "key_map": {f"{k}:{a}": fn for (k, a), fn in st.key_map.items()},
                "tx_rx_log": st.tx_rx_log[-12:],
            },
            "meta": {
                "anc_modes": [
                    {
                        "key": m.key,
                        "title": m.title,
                        "short": m.short,
                        "desc": m.desc,
                        "has_levels": m.has_levels,
                    }
                    for m in rcsp.ANC_MODES
                ],
                "eq_labels": list(rcsp.HW_EQ_LABELS),
                "eq_presets": {k: list(v) for k, v in rcsp.HW_EQ_PRESETS.items()},
                "key_functions": [{"id": fid, "label": lbl} for fid, lbl in rcsp.KEY_FUNCTIONS],
                "remap_rows": [
                    {
                        "badge": r.badge,
                        "label": r.label,
                        "gesture": r.gesture,
                        "key_num": r.key_num,
                        "action": r.action,
                        "default_fn": r.default_fn,
                    }
                    for r in rcsp.REMAP_ROWS
                ],
                "sleep_off": rcsp.SLEEP_OFF,
            },
        }

    def handle_action(self, action: str, payload: dict[str, Any]) -> dict[str, Any]:
        if action == "anc":
            key = str(payload.get("key", "off"))
            lvl = payload.get("level")
            self.ble.set_anc(key, int(lvl) if lvl is not None else None)
        elif action == "gaming":
            self.ble.set_gaming(bool(payload.get("enabled", False)))
        elif action == "eq":
            gains = payload.get("gains")
            if isinstance(gains, list) and len(gains) == 10:
                self.ble.set_hw_eq([float(g) for g in gains])
        elif action == "sleep":
            self.ble.set_sleep_timer(int(payload.get("minutes", rcsp.SLEEP_OFF)))
        elif action == "remap":
            self.ble.set_key_mapping(
                int(payload["key_num"]),
                int(payload["action"]),
                int(payload["fn"]),
            )
        elif action == "refresh":
            self.ble.refresh_hardware()
        elif action == "connect":
            self.ble.reconnect_now()
        elif action == "disconnect":
            self.ble.disconnect()
        elif action == "volume":
            win_audio.set_volume(int(payload.get("pct", 50)))
        elif action == "mute":
            win_audio.set_mute(bool(payload.get("muted", False)))
        elif action == "media":
            win_audio.media_action(str(payload.get("verb", "")))
        elif action == "open_settings":
            win_audio.open_system_settings(str(payload.get("target", "sound")))
        elif action == "sony_connect":
            mac = str(payload.get("mac") or "").strip()
            if not mac:
                with self._lock:
                    mac = str(self.settings.get("sony_mac_hint") or self.sony_state.mac or "")
            self.sony.reconnect_now(mac)
        elif action == "sony_disconnect":
            self.sony.disconnect()
        elif action == "sony_refresh":
            self.sony.refresh_hardware()
        elif action == "sony_anc":
            self.sony.set_anc(
                str(payload.get("mode", "off")),
                int(payload["asm_level"]) if payload.get("asm_level") is not None else None,
                bool(payload["asm_voice"]) if payload.get("asm_voice") is not None else None,
            )
        elif action == "sony_eq_preset":
            bands = payload.get("bands")
            self.sony.set_eq_preset(
                int(payload.get("preset_id", 0)),
                [int(b) for b in bands] if isinstance(bands, list) else None,
            )
        elif action == "sony_clear_bass":
            self.sony.set_clear_bass(int(payload.get("level", 0)))
        elif action == "sony_dsee":
            self.sony.set_dsee(bool(payload.get("enabled", False)))
        elif action == "sony_speak_to_chat":
            self.sony.set_speak_to_chat(bool(payload.get("enabled", False)))
        elif action == "sony_wearing_detection":
            self.sony.set_wearing_detection(bool(payload.get("enabled", False)))
        elif action == "sony_auto_power_off":
            self.sony.set_auto_power_off(int(payload.get("minutes", 0)))
        elif action == "sony_connection_mode":
            self.sony.set_connection_mode(int(payload.get("mode", 0)))
        elif action == "sony_voice_guidance":
            self.sony.set_voice_guidance(bool(payload.get("enabled", True)))
        elif action == "sony_playback":
            self.sony.playback(str(payload.get("verb", "")))
        elif action == "sony_power_off":
            self.sony.power_off()
        elif action == "settings":
            updates = payload.get("updates", {})
            if isinstance(updates, dict):
                with self._lock:
                    for k, v in updates.items():
                        if k in DEFAULT_SETTINGS:
                            self.settings[k] = v
                    save_settings(self.settings)
        elif action == "reset_settings":
            with self._lock:
                keep_simple = self.settings.get("simple_mode", False)
                keep_hint = self.settings.get("ble_mac_hint", "")
                self.settings = {**DEFAULT_SETTINGS, "simple_mode": keep_simple, "ble_mac_hint": keep_hint}
                save_settings(self.settings)
        else:
            return {"ok": False, "error": f"Unknown action: {action}"}
        return {"ok": True}

    def close(self) -> None:
        self.ble.close()
        self.sony.close()


def _make_handler(bridge: PulseBridge):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, _fmt: str, *_args: Any) -> None:
            return

        def _send_json(self, code: int, obj: dict[str, Any]) -> None:
            data = json.dumps(obj).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _valid_host(self) -> bool:
            host = (self.headers.get("Host") or "").strip().lower()
            hostname = host.rsplit(":", 1)[0] if ":" in host else host
            return hostname in {"127.0.0.1", "localhost"}

        def do_GET(self) -> None:
            if not self._valid_host():
                self.send_error(403)
                return
            path = urlparse(self.path).path
            if path == "/api/state":
                self._send_json(200, bridge.get_state())
                return
            entry = STATIC_FILES.get(path)
            if not entry and path.startswith("/heroes/") and path.endswith(".png"):
                fname = path.rsplit("/", 1)[-1]
                if fname.replace("_", "").replace(".png", "").isalnum():
                    cand = APP_DIR / "heroes" / fname
                    if cand.is_file():
                        entry = (cand, "image/png")
            if not entry:
                self.send_error(404)
                return
            file_path, ctype = entry
            if not file_path.is_file():
                self.send_error(404)
                return
            data = file_path.read_bytes()
            self.send_response(200)
            self.send_header("Content-Type", ctype or mimetypes.guess_type(str(file_path))[0] or "application/octet-stream")
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_POST(self) -> None:
            if not self._valid_host():
                self.send_error(403)
                return
            path = urlparse(self.path).path
            if path != "/api/action":
                self.send_error(404)
                return
            token = self.headers.get("X-Spigen-Token", "")
            if token != bridge.token:
                self._send_json(403, {"ok": False, "error": "Invalid session token"})
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if length < 0 or length > 65536:
                    self._send_json(400, {"ok": False, "error": "Invalid body size"})
                    return
                body = json.loads(self.rfile.read(length).decode("utf-8")) if length else {}
                res = bridge.handle_action(str(body.get("action", "")), body)
                self._send_json(200 if res.get("ok") else 400, res)
            except Exception as e:
                self._send_json(400, {"ok": False, "error": str(e)})

    return Handler


def start_server(bridge: PulseBridge, port: int = 0) -> ThreadingHTTPServer:
    server = ThreadingHTTPServer(("127.0.0.1", port), _make_handler(bridge))
    server.daemon_threads = True
    threading.Thread(target=server.serve_forever, name="spigen-http", daemon=True).start()
    return server


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="spigen-pulse",
        description="Spigen Pulse — companion app for Spigen Audio SA-HP P10. Developed by Asmit Upadhyay.",
    )
    parser.add_argument("--check", "--doctor", action="store_true", help="Check dependencies and exit.")
    parser.add_argument("--mac", default="", help="Optional BLE MAC address hint.")
    parser.add_argument("--simple", action="store_true", help="Start in Simple Mode.")
    parser.add_argument("--legacy", action="store_true", help="Start in Legacy Compatibility Mode.")
    parser.add_argument("--port", type=int, default=0, help="Localhost port (0 = ephemeral).")
    parser.add_argument("--no-browser", action="store_true", help="Run API/UI server without opening a window.")
    args, _ = parser.parse_known_args(argv if argv is not None else sys.argv[1:])

    if args.check:
        req, opt = deps.check_dependencies()
        print(deps.format_report(req, opt))
        return 1 if req else 0

    bridge = PulseBridge(hint_mac=args.mac, force_simple=args.simple, force_legacy=args.legacy)
    server = start_server(bridge, port=args.port)
    url = f"http://127.0.0.1:{server.server_address[1]}/"
    bridge.start_ble()

    try:
        if args.no_browser:
            print(f"Spigen Pulse listening on {url}")
            threading.Event().wait()
            return 0

        try:
            import webview

            webview.create_window(
                "Sound Pulse",
                url,
                width=840,
                height=780,
                min_size=(680, 580),
                background_color="#050505",
            )
            webview.start()
            return 0
        except Exception:
            webbrowser.open(url)
            print(f"Sound Pulse opened in browser: {url} (Press Ctrl+C to quit)")
            threading.Event().wait()
            return 0
    except KeyboardInterrupt:
        return 0
    finally:
        bridge.close()
        server.shutdown()
        server.server_close()


if __name__ == "__main__":
    sys.exit(main())
