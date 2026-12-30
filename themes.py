"""Theme palette definitions and dynamic CSS generator for Spigen Pulse."""
from __future__ import annotations

import os
import pathlib
import re
import sys
from dataclasses import dataclass


def _rgb(hex_color: str) -> tuple[float, float, float]:
    h = hex_color.lstrip("#")
    return (int(h[0:2], 16) / 255.0, int(h[2:4], 16) / 255.0, int(h[4:6], 16) / 255.0)


def _to_hex(rgb: tuple[float, float, float]) -> str:
    r = max(0, min(255, int(round(rgb[0] * 255))))
    g = max(0, min(255, int(round(rgb[1] * 255))))
    b = max(0, min(255, int(round(rgb[2] * 255))))
    return f"#{r:02x}{g:02x}{b:02x}"


def _mix(c1: str, c2: str, t: float) -> str:
    a, b = _rgb(c1), _rgb(c2)
    return _to_hex((a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t))


def _lin(ch: float) -> float:
    return ch / 12.92 if ch <= 0.04045 else ((ch + 0.055) / 1.055) ** 2.4


def _luminance(hex_color: str) -> float:
    r, g, b = _rgb(hex_color)
    return 0.2126 * _lin(r) + 0.7152 * _lin(g) + 0.0722 * _lin(b)


def _contrast_ratio(c1: str, c2: str) -> float:
    l1, l2 = _luminance(c1), _luminance(c2)
    hi, lo = (l1, l2) if l1 >= l2 else (l2, l1)
    return (hi + 0.05) / (lo + 0.05)


def _best_fg(bg_hex: str, preferred: str | None = None) -> str:
    if preferred and _contrast_ratio(bg_hex, preferred) >= 3.5:
        return preferred
    dark, light = "#0a0a0a", "#ffffff"
    return dark if _contrast_ratio(bg_hex, dark) >= _contrast_ratio(bg_hex, light) else light


def _parse_css_color(val: str) -> str | None:
    s = val.strip().lower()
    m = re.fullmatch(r"#([0-9a-f]{6})", s)
    if m:
        return f"#{m.group(1)}"
    m = re.fullmatch(r"#([0-9a-f]{3})", s)
    if m:
        h = m.group(1)
        return f"#{h[0]*2}{h[1]*2}{h[2]*2}"
    m = re.fullmatch(r"rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)(?:\s*,\s*[\d.]+)?\s*\)", s)
    if m:
        return _to_hex((int(m.group(1)) / 255.0, int(m.group(2)) / 255.0, int(m.group(3)) / 255.0))
    return None


def gtk4_css_path() -> pathlib.Path:
    cfg = pathlib.Path(os.environ.get("XDG_CONFIG_HOME") or (pathlib.Path.home() / ".config"))
    return cfg / "gtk-4.0" / "gtk.css"


def _read_gtk4_palette() -> dict[str, str]:
    path = gtk4_css_path()
    out: dict[str, str] = {}
    if not path.is_file():
        return out
    try:
        text = path.read_text(encoding="utf-8", errors="ignore")
    except Exception:
        return out
    # Parse both Libadwaita 1.6+ CSS custom properties (--foo-bar: #hex;)
    # and legacy @define-color foo_bar #hex; syntax.
    for m in re.finditer(r"--([a-z0-9-]+)\s*:\s*([^;]+);", text, re.IGNORECASE):
        c = _parse_css_color(m.group(2))
        if c:
            out[m.group(1).lower().replace("-", "_")] = c
    for m in re.finditer(r"@define-color\s+([a-z0-9_]+)\s+([^;]+);", text, re.IGNORECASE):
        key = m.group(1).lower()
        if key not in out:
            c = _parse_css_color(m.group(2))
            if c:
                out[key] = c
    return out


def _read_portal_settings() -> tuple[str | None, bool | None]:
    """Read (accent_hex, is_dark) from org.freedesktop.portal.Settings if exposed."""
    try:
        import dbus
    except Exception:
        return None, None
    accent: str | None = None
    is_dark: bool | None = None
    bus = None
    try:
        bus = dbus.SessionBus(private=True)
        portal = bus.get_object("org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop")
        iface = dbus.Interface(portal, "org.freedesktop.portal.Settings")
        try:
            res = iface.Read("org.freedesktop.appearance", "accent-color")
            if isinstance(res, (tuple, list)) and len(res) >= 3:
                r, g, b = float(res[0]), float(res[1]), float(res[2])
                if 0.0 <= r <= 1.0 and 0.0 <= g <= 1.0 and 0.0 <= b <= 1.0:
                    accent = _to_hex((r, g, b))
        except Exception:
            pass
        try:
            cs = int(iface.Read("org.freedesktop.appearance", "color-scheme"))
            if cs == 1:
                is_dark = True
            elif cs == 2:
                is_dark = False
        except Exception:
            pass
    except Exception:
        pass
    finally:
        if bus is not None:
            try:
                bus.close()
            except Exception:
                pass
    return accent, is_dark


def _read_adw_style() -> tuple[str | None, bool | None]:
    """Read (accent_hex, is_dark) from Adw.StyleManager if available."""
    try:
        import gi
        gi.require_version("Adw", "1")
        from gi.repository import Adw
        sm = Adw.StyleManager.get_default()
        is_dark = bool(sm.get_dark())
        accent = None
        if hasattr(sm, "get_accent_color_rgba"):
            rgba = sm.get_accent_color_rgba()
            if rgba is not None:
                accent = _to_hex((float(rgba.red), float(rgba.green), float(rgba.blue)))
        return accent, is_dark
    except Exception:
        return None, None


def _read_windows_style() -> tuple[str | None, bool | None]:
    """Read (accent_hex, is_dark) from Windows 10/11 registry via winreg."""
    if sys.platform != "win32":
        return None, None
    accent: str | None = None
    is_dark: bool | None = None
    try:
        import winreg

        try:
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Windows\DWM") as k:
                val, _t = winreg.QueryValueEx(k, "AccentColor")
                # DWORD stored as 0xAABBGGRR
                r = val & 0xFF
                g = (val >> 8) & 0xFF
                b = (val >> 16) & 0xFF
                accent = _to_hex((r / 255.0, g / 255.0, b / 255.0))
        except Exception:
            pass
        try:
            with winreg.OpenKey(
                winreg.HKEY_CURRENT_USER,
                r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize",
            ) as k:
                val, _t = winreg.QueryValueEx(k, "AppsUseLightTheme")
                is_dark = (int(val) == 0)
        except Exception:
            pass
    except Exception:
        pass
    return accent, is_dark


def build_system_theme() -> Theme:
    """Resolve a live Theme matching the PC's accent color & light/dark scheme.

    Priority for accent color:
      - Windows 10/11: Registry DWM\\AccentColor + Personalize\\AppsUseLightTheme
      - Linux:
        1. ~/.config/gtk-4.0/gtk.css (Ryoku/matugen, KDE gtk-config, pywal, Stylix, etc.)
        2. XDG Desktop Portal org.freedesktop.appearance accent-color
        3. Adw.StyleManager.get_accent_color_rgba() (Libadwaita 1.6+ fallback)
      - Neutral blue fallback
    """
    if sys.platform == "win32":
        pal: dict[str, str] = {}
        portal_accent, portal_dark = _read_windows_style()
        adw_accent, adw_dark = None, None
    else:
        pal = _read_gtk4_palette()
        portal_accent, portal_dark = _read_portal_settings()
        adw_accent, adw_dark = _read_adw_style()

    gtk_bg = pal.get("window_bg_color") or pal.get("view_bg_color")
    if gtk_bg is not None:
        is_light = _luminance(gtk_bg) > 0.45
    elif portal_dark is not None:
        is_light = not portal_dark
    elif adw_dark is not None:
        is_light = not adw_dark
    else:
        is_light = False

    accent = (
        pal.get("accent_bg_color")
        or pal.get("accent_color")
        or portal_accent
        or adw_accent
        or ("#1c71d8" if is_light else "#3584e4")
    )
    accent_fg = _best_fg(accent, pal.get("accent_fg_color"))

    if gtk_bg:
        bg = gtk_bg
    else:
        bg = "#f4f4f1" if is_light else "#0c0c0c"

    fg = pal.get("window_fg_color") or pal.get("view_fg_color") or ("#141414" if is_light else "#efefef")
    card_bg = pal.get("card_bg_color") or pal.get("sidebar_bg_color")

    if is_light:
        surface = _mix(bg, "#000000", 0.04)
        block = card_bg if card_bg else "#ffffff"
        pill_bg = _mix(bg, "#000000", 0.065)
        pill_hover = _mix(bg, "#000000", 0.12)
        fg_muted = _mix(fg, bg, 0.36)
        fg_dim = _mix(fg, bg, 0.56)
        border = "rgba(0,0,0,0.09)"
        border_strong = "rgba(0,0,0,0.28)"
        track = _mix(bg, "#000000", 0.14)
    else:
        surface = _mix(bg, fg, 0.035)
        block = card_bg if (card_bg and _luminance(card_bg) >= _luminance(bg)) else _mix(bg, fg, 0.055)
        pill_bg = _mix(block, fg, 0.045)
        pill_hover = _mix(block, fg, 0.11)
        fg_muted = _mix(fg, bg, 0.38)
        fg_dim = _mix(fg, bg, 0.58)
        ar, ag, ab = _rgb(accent)
        border = f"rgba({int(ar*255)},{int(ag*255)},{int(ab*255)},0.12)"
        border_strong = f"rgba({int(ar*255)},{int(ag*255)},{int(ab*255)},0.38)"
        track = _mix(bg, fg, 0.14)

    return Theme(
        key="system",
        name="System",
        desc="Follows your PC accent & theme",
        bg=bg,
        surface=surface,
        block=block,
        pill_bg=pill_bg,
        pill_hover=pill_hover,
        fg=fg,
        fg_muted=fg_muted,
        fg_dim=fg_dim,
        accent=accent,
        accent_fg=accent_fg,
        border=border,
        border_strong=border_strong,
        track=track,
        is_light=is_light,
    )


@dataclass(frozen=True, slots=True)
class Theme:
    key: str
    name: str
    desc: str
    bg: str
    surface: str
    block: str
    pill_bg: str
    pill_hover: str
    fg: str
    fg_muted: str
    fg_dim: str
    accent: str
    accent_fg: str
    border: str
    border_strong: str
    track: str
    is_light: bool = False
    frosted: bool = False

    @property
    def accent_rgb(self) -> tuple[float, float, float]:
        return _rgb(self.accent)

    @property
    def fg_rgb(self) -> tuple[float, float, float]:
        return _rgb(self.fg)

    @property
    def bg_rgb(self) -> tuple[float, float, float]:
        return _rgb(self.bg)


THEMES: tuple[Theme, ...] = (
    Theme(
        key="system", name="System", desc="Follows your PC accent & theme",
        bg="#0c0c0c", surface="#131313", block="#141414",
        pill_bg="#1d1d1d", pill_hover="#282828",
        fg="#e2e2e2", fg_muted="#919191", fg_dim="#656565",
        accent="#c4c4c4", accent_fg="#2a2a2a",
        border="rgba(196,196,196,0.12)", border_strong="rgba(196,196,196,0.38)",
        track="#2a2a2a",
    ),
    Theme(
        key="obsidian", name="Obsidian", desc="Pure black monochrome",
        bg="#050505", surface="#0b0b0b", block="#101010",
        pill_bg="#121212", pill_hover="#1e1e1e",
        fg="#f4f4f4", fg_muted="#8e8e8e", fg_dim="#656565",
        accent="#f5f5f5", accent_fg="#050505",
        border="rgba(255,255,255,0.075)", border_strong="rgba(255,255,255,0.28)",
        track="#222222",
    ),
    Theme(
        key="graphite", name="Graphite", desc="Cool slate & frost silver",
        bg="#0b0e13", surface="#10141b", block="#161b24",
        pill_bg="#181e28", pill_hover="#232b38",
        fg="#e8eef7", fg_muted="#8b97aa", fg_dim="#5c6778",
        accent="#c8daf5", accent_fg="#0b0e13",
        border="rgba(200,218,245,0.09)", border_strong="rgba(200,218,245,0.34)",
        track="#232a36",
    ),
    Theme(
        key="midnight", name="Midnight", desc="Deep indigo & periwinkle",
        bg="#060714", surface="#0b0d1f", block="#11142c",
        pill_bg="#141833", pill_hover="#1e2447",
        fg="#eef0ff", fg_muted="#8c93be", fg_dim="#5b628c",
        accent="#9aa8ff", accent_fg="#060714",
        border="rgba(154,168,255,0.11)", border_strong="rgba(154,168,255,0.38)",
        track="#20254a",
    ),
    Theme(
        key="emerald", name="Emerald", desc="Dark forest & phosphor mint",
        bg="#050c09", surface="#09130f", block="#0e1b16",
        pill_bg="#11211b", pill_hover="#193027",
        fg="#e8f7f0", fg_muted="#7ea696", fg_dim="#507365",
        accent="#6ee7b7", accent_fg="#050c09",
        border="rgba(110,231,183,0.10)", border_strong="rgba(110,231,183,0.38)",
        track="#1a2f26",
    ),
    Theme(
        key="crimson", name="Crimson", desc="Velvet charcoal & ruby",
        bg="#0c0507", surface="#13090c", block="#1b0e12",
        pill_bg="#211116", pill_hover="#2e181f",
        fg="#faeef0", fg_muted="#a9858d", fg_dim="#75555d",
        accent="#ff6b7e", accent_fg="#0c0507",
        border="rgba(255,107,126,0.11)", border_strong="rgba(255,107,126,0.38)",
        track="#2f1a20",
    ),
    Theme(
        key="amber", name="Amber", desc="Warm studio & tube gold",
        bg="#0c0905", surface="#130f09", block="#1c160d",
        pill_bg="#221a0f", pill_hover="#302516",
        fg="#faf2e4", fg_muted="#a89578", fg_dim="#73634b",
        accent="#f5b864", accent_fg="#0c0905",
        border="rgba(245,184,100,0.11)", border_strong="rgba(245,184,100,0.38)",
        track="#2f2416",
    ),
    Theme(
        key="paper", name="Paper", desc="High-contrast light alabaster",
        bg="#f4f4f1", surface="#eaeae6", block="#ffffff",
        pill_bg="#e6e6e1", pill_hover="#dadad3",
        fg="#111111", fg_muted="#5f5f5a", fg_dim="#8c8c85",
        accent="#111111", accent_fg="#ffffff",
        border="rgba(0,0,0,0.08)", border_strong="rgba(0,0,0,0.28)",
        track="#d8d8d2",
        is_light=True,
    ),
    Theme(
        key="frosted", name="Frosted", desc="Translucent frosted glass (pairs best with compositor blur)",
        bg="#0c1018", surface="#121824", block="#182130",
        pill_bg="#1f2a3d", pill_hover="#2a3852",
        fg="#f2f6fc", fg_muted="#a2b0c8", fg_dim="#6f7e99",
        accent="#d8e8ff", accent_fg="#0b1019",
        border="rgba(255,255,255,0.15)", border_strong="rgba(255,255,255,0.40)",
        track="rgba(255,255,255,0.16)",
        frosted=True,
    ),
)

THEME_BY_KEY = {t.key: t for t in THEMES}


def resolve_theme(key: str) -> Theme:
    if key == "system":
        return build_system_theme()
    return THEME_BY_KEY.get(key, THEME_BY_KEY["obsidian"])


def build_css(theme: Theme, legacy: bool = False) -> str:
    ms = "0ms" if legacy else "160ms"
    ms_fast = "0ms" if legacy else "120ms"
    knob_border = theme.bg
    pill_active_bg = f"rgba({int(theme.accent_rgb[0]*255)}, {int(theme.accent_rgb[1]*255)}, {int(theme.accent_rgb[2]*255)}, 0.16)"
    pill_active_fg = theme.accent
    hover_subtle = "rgba(0,0,0,0.05)" if theme.is_light else "rgba(255,255,255,0.06)"
    accent_glow = f"rgba({int(theme.accent_rgb[0]*255)}, {int(theme.accent_rgb[1]*255)}, {int(theme.accent_rgb[2]*255)}, {'0' if legacy else '0.24'})"
    accent_wash = f"rgba({int(theme.accent_rgb[0]*255)}, {int(theme.accent_rgb[1]*255)}, {int(theme.accent_rgb[2]*255)}, 0.075)"

    if theme.frosted:
        win_bg = "rgba(12, 16, 24, 0.86)" if legacy else "rgba(12, 16, 24, 0.56)"
        header_bg = "rgba(12, 16, 24, 0.42)" if legacy else "rgba(12, 16, 24, 0.24)"
        surface_bg = "rgba(16, 22, 34, 0.72)" if legacy else "rgba(16, 22, 34, 0.46)"
        block_bg = "rgba(255, 255, 255, 0.08)"
        block_img = "linear-gradient(180deg, rgba(255,255,255,0.11), rgba(255,255,255,0.035))"
        block_shadow = "inset 0 1px 0 rgba(255,255,255,0.16)"
        pill_bg = "rgba(255, 255, 255, 0.085)"
        pill_hover = "rgba(255, 255, 255, 0.17)"
        header_border = "1px solid rgba(255, 255, 255, 0.08)"
        knob_border = "rgba(12, 16, 24, 0.85)"
    else:
        win_bg = theme.bg
        header_bg = theme.bg
        surface_bg = theme.surface
        block_bg = theme.block
        block_img = "none"
        block_shadow = "none"
        pill_bg = theme.pill_bg
        pill_hover = theme.pill_hover
        header_border = "none"

    return f"""
window, .sp-ground {{
    background-color: {win_bg};
    color: {theme.fg};
    font-family: "Geologica", "Space Grotesk", "Inter", "Adwaita Sans", "Cantarell", "Noto Sans", "DejaVu Sans", system-ui, sans-serif;
}}
.sp-header {{
    background-color: {header_bg};
    border-bottom: {header_border};
    padding: 6px 14px 2px 14px;
}}
windowcontrols button {{
    color: {theme.fg};
    background-color: {pill_bg};
    border-radius: 999px;
    min-width: 26px;
    min-height: 26px;
}}
windowcontrols button:hover {{
    background-color: {pill_hover};
}}
.sp-brand {{
    font-family: "Maple Mono NF", "JetBrains Mono", "Adwaita Mono", "Fira Code", "Noto Sans Mono", "DejaVu Sans Mono", monospace;
    font-size: 12px;
    font-weight: 700;
    letter-spacing: 0.22em;
    color: {theme.fg};
}}
.sp-brand-sub {{
    font-family: "Maple Mono NF", "JetBrains Mono", "Adwaita Mono", "Fira Code", "Noto Sans Mono", "DejaVu Sans Mono", monospace;
    font-size: 10px;
    letter-spacing: 0.14em;
    color: {theme.fg_dim};
}}
.sp-display {{
    font-size: 27px;
    font-weight: 700;
    letter-spacing: -0.03em;
    color: {theme.fg};
}}
.sp-eyebrow {{
    font-family: "Maple Mono NF", "JetBrains Mono", "Adwaita Mono", "Fira Code", "Noto Sans Mono", "DejaVu Sans Mono", monospace;
    font-size: 10px;
    font-weight: 700;
    letter-spacing: 0.17em;
    color: {theme.fg_dim};
}}
.sp-sub {{
    font-size: 12px;
    color: {theme.fg_muted};
}}
.sp-mono {{
    font-family: "Maple Mono NF", "JetBrains Mono", "Adwaita Mono", "Fira Code", "Noto Sans Mono", "DejaVu Sans Mono", monospace;
    font-size: 11.5px;
    color: {theme.fg};
}}
.sp-mono-dim {{
    font-family: "Maple Mono NF", "JetBrains Mono", "Adwaita Mono", "Fira Code", "Noto Sans Mono", "DejaVu Sans Mono", monospace;
    font-size: 10.5px;
    color: {theme.fg_dim};
}}
.sp-status-dot {{
    font-family: "Maple Mono NF", "JetBrains Mono", "Adwaita Mono", "Fira Code", "Noto Sans Mono", "DejaVu Sans Mono", monospace;
    font-size: 10px;
    font-weight: 700;
    letter-spacing: 0.1em;
    padding: 3px 9px;
    border-radius: 999px;
    background-color: {pill_bg};
    border: 1px solid {theme.border};
    color: {theme.fg_muted};
    transition: background-color {ms} ease, border-color {ms} ease, color {ms} ease;
}}
.sp-status-live {{
    background-color: {pill_active_bg};
    border-color: {theme.border_strong};
    color: {pill_active_fg};
}}
.sp-ghost-btn {{
    background-image: none;
    background-color: {pill_bg};
    border: 1px solid {theme.border};
    border-radius: 999px;
    color: {theme.fg};
    padding: 5px 14px;
    font-size: 11.5px;
    font-weight: 600;
    box-shadow: {block_shadow};
    transition: background-color {ms_fast} ease, border-color {ms_fast} ease, color {ms_fast} ease, box-shadow {ms_fast} ease;
}}
.sp-ghost-btn:hover {{
    background-color: {pill_hover};
    border-color: {theme.border_strong};
    box-shadow: 0 0 0 3px {accent_glow};
}}
.sp-ghost-btn:active {{
    opacity: 0.82;
    box-shadow: 0 0 0 1px {accent_glow};
}}
.sp-ghost-btn:disabled {{
    opacity: 0.42;
}}
.sp-solid-btn {{
    background-image: none;
    background-color: {theme.accent};
    border: 1px solid {theme.accent};
    border-radius: 999px;
    color: {theme.accent_fg};
    padding: 5px 15px;
    font-size: 11.5px;
    font-weight: 700;
    box-shadow: none;
    transition: opacity {ms_fast} ease, background-color {ms_fast} ease;
}}
.sp-solid-btn:hover {{
    opacity: 0.88;
}}
.sp-simple-toggle {{
    background-image: none;
    background-color: {pill_bg};
    border: 1px solid {theme.border};
    border-radius: 999px;
    color: {theme.fg_muted};
    padding: 5px 14px;
    font-size: 11.5px;
    font-weight: 600;
    box-shadow: {block_shadow};
    transition: all {ms_fast} ease;
}}
.sp-simple-toggle:hover {{
    background-color: {pill_hover};
    color: {theme.fg};
}}
.sp-simple-toggle:checked {{
    background-color: {theme.accent};
    border-color: {theme.accent};
    color: {theme.accent_fg};
}}
.sp-anc-dock {{
    background-image: {block_img};
    background-color: {block_bg};
    border: 1px solid {theme.border};
    border-radius: 999px;
    padding: 4px;
    box-shadow: {block_shadow};
}}
.sp-anc-pill {{
    background-image: none;
    background-color: transparent;
    border: none;
    border-radius: 999px;
    color: {theme.fg_muted};
    padding: 8px 22px;
    font-size: 13px;
    font-weight: 600;
    box-shadow: none;
    transition: background-color {ms} ease, color {ms} ease;
}}
.sp-anc-pill:hover {{
    background-color: {hover_subtle};
    color: {theme.fg};
}}
.sp-anc-pill-on {{
    background-color: {theme.accent};
    color: {theme.accent_fg};
    font-weight: 700;
}}
.sp-anc-pill:active {{
    opacity: 0.82;
}}
.sp-anc-pill-on:hover {{
    background-color: {theme.accent};
    opacity: 0.92;
    color: {theme.accent_fg};
}}
.sp-chip {{
    background-image: none;
    background-color: {pill_bg};
    border: 1px solid {theme.border};
    border-radius: 999px;
    color: {theme.fg_muted};
    padding: 5px 13px;
    font-size: 11.5px;
    font-weight: 600;
    box-shadow: {block_shadow};
    transition: all {ms_fast} ease;
}}
.sp-chip:hover {{
    background-color: {pill_hover};
    color: {theme.fg};
    border-color: {theme.border_strong};
    box-shadow: 0 0 0 3px {accent_glow};
}}
.sp-chip:active {{
    opacity: 0.82;
    box-shadow: 0 0 0 1px {accent_glow};
}}
.sp-chip-on {{
    background-color: {pill_active_bg};
    border-color: {theme.accent};
    color: {theme.accent};
}}
.sp-surface {{
    background-color: {surface_bg};
    border-top: 1px solid {theme.border};
    padding: 12px 22px 14px 22px;
}}
.sp-row-block {{
    background-image: {block_img};
    background-color: {block_bg};
    border: 1px solid {theme.border};
    border-radius: 14px;
    padding: 12px 16px;
    box-shadow: {block_shadow};
}}
.sp-tab-bar {{
    border-bottom: 1px solid {theme.border};
}}
.sp-tab {{
    background-image: none;
    background-color: transparent;
    border: none;
    border-bottom: 2px solid transparent;
    border-radius: 0;
    color: {theme.fg_dim};
    padding: 7px 14px 9px 14px;
    font-size: 12px;
    font-weight: 600;
    box-shadow: none;
    transition: color {ms_fast} ease, border-color {ms} ease;
}}
.sp-tab:hover {{
    color: {theme.fg};
    background-color: {hover_subtle};
}}
.sp-tab:active {{
    opacity: 0.78;
}}
.sp-tab-on {{
    color: {theme.fg};
    border-bottom-color: {theme.accent};
}}
.sp-codec-btn {{
    background-image: none;
    background-color: {pill_bg};
    border: 1px solid {theme.border};
    border-radius: 10px;
    color: {theme.fg_muted};
    padding: 8px 10px;
    font-size: 12px;
    font-weight: 600;
    box-shadow: {block_shadow};
    transition: all {ms_fast} ease;
}}
.sp-codec-btn:hover {{
    background-color: {pill_hover};
    border-color: {theme.border_strong};
    color: {theme.fg};
    box-shadow: 0 0 0 3px {accent_glow};
}}
.sp-codec-btn:active {{
    opacity: 0.85;
    box-shadow: 0 0 0 1px {accent_glow};
}}
.sp-codec-btn-on {{
    background-color: {theme.accent};
    border-color: {theme.accent};
    color: {theme.accent_fg};
}}
.sp-codec-btn-on label {{
    color: {theme.accent_fg};
}}
.sp-codec-btn-on .sp-mono-dim {{
    color: {theme.accent_fg};
    opacity: 0.72;
}}
.sp-theme-card {{
    background-image: {block_img};
    background-color: {pill_bg};
    border: 1px solid {theme.border};
    border-radius: 12px;
    padding: 9px 11px;
    box-shadow: {block_shadow};
    transition: all {ms_fast} ease;
}}
.sp-theme-card:hover {{
    background-color: {pill_hover};
    border-color: {theme.border_strong};
    box-shadow: 0 0 0 3px {accent_glow};
}}
.sp-theme-card:active {{
    opacity: 0.84;
}}
.sp-theme-card-on {{
    border-color: {theme.accent};
    background-color: {pill_active_bg};
}}
scale trough {{
    background-color: {theme.track};
    border-radius: 999px;
    min-height: 4px;
    border: none;
}}
scale highlight {{
    background-color: {theme.accent};
    border-radius: 999px;
    border: none;
}}
scale slider {{
    background-image: none;
    background-color: {theme.accent};
    border: 2px solid {knob_border};
    border-radius: 999px;
    min-width: 14px;
    min-height: 14px;
    box-shadow: none;
}}
scale.sp-bal highlight {{
    background-color: transparent;
}}
scale.vertical trough {{
    min-width: 4px;
}}
switch {{
    background-color: {theme.track};
    border: 1px solid {theme.border_strong};
    border-radius: 999px;
    min-width: 44px;
    min-height: 24px;
    transition: background-color {ms_fast} ease;
}}
switch:checked {{
    background-color: {theme.accent};
    border-color: {theme.accent};
}}
switch slider {{
    background-color: {theme.fg};
    border-radius: 999px;
    min-width: 18px;
    min-height: 18px;
    margin: 2px;
    transition: background-color {ms_fast} ease;
}}
switch:checked slider {{
    background-color: {theme.accent_fg};
}}
.sp-kv {{
    border-bottom: 1px solid {theme.border};
    padding: 7px 0;
}}
.sp-big-num {{
    font-family: "Maple Mono NF", "JetBrains Mono", "Adwaita Mono", "Fira Code", "Noto Sans Mono", "DejaVu Sans Mono", monospace;
    font-size: 38px;
    font-weight: 700;
    color: {theme.fg};
}}
.sp-big-btn {{
    background-image: {block_img};
    background-color: {block_bg};
    border: 1px solid {theme.border};
    border-radius: 16px;
    color: {theme.fg};
    padding: 15px 18px;
    font-size: 16px;
    font-weight: 700;
    box-shadow: {block_shadow};
    transition: all {ms_fast} ease;
}}
.sp-big-btn:hover {{
    background-color: {pill_hover};
    border-color: {theme.border_strong};
    box-shadow: 0 0 0 3px {accent_glow};
}}
.sp-big-btn:active {{
    opacity: 0.84;
    box-shadow: 0 0 0 1px {accent_glow};
}}
.sp-big-btn-on {{
    background-color: {theme.accent};
    border-color: {theme.accent};
    color: {theme.accent_fg};
}}
dropdown button {{
    background-image: none;
    background-color: {pill_bg};
    border: 1px solid {theme.border};
    border-radius: 10px;
    color: {theme.fg};
    padding: 5px 12px;
    font-size: 12px;
    box-shadow: {block_shadow};
    transition: background-color {ms_fast} ease, border-color {ms_fast} ease, box-shadow {ms_fast} ease;
}}
dropdown button:hover {{
    background-color: {pill_hover};
    border-color: {theme.border_strong};
    box-shadow: 0 0 0 3px {accent_glow};
}}
dropdown button:active {{
    opacity: 0.84;
}}
.sp-console {{
    font-family: "Maple Mono NF", "JetBrains Mono", "Adwaita Mono", "Fira Code", "Noto Sans Mono", "DejaVu Sans Mono", monospace;
    font-size: 10.5px;
    color: {theme.fg_muted};
}}

/* ── Responsive wide-window desktop layout ─────────────────────────────── */
.sp-pro-wide {{
    background-image: radial-gradient(circle at 12% 0%, {accent_wash}, transparent 46%);
}}
.sp-hero-card {{
    background-image: {block_img};
    background-color: {block_bg};
    border: 1px solid {theme.border};
    border-radius: 22px;
    padding: 16px 16px 18px 16px;
    box-shadow: {block_shadow};
}}
.sp-pro-wide .sp-hero-card {{
    background-image: radial-gradient(circle at 50% 40%, {pill_active_bg}, transparent 62%), {block_img};
}}
.sp-pro-wide .sp-display {{
    font-size: 30px;
}}
.sp-pro-wide .sp-anc-pill {{
    padding: 8px 12px 8px 12px;
    font-size: 12.5px;
}}
.sp-pro-wide .sp-tab {{
    padding: 9px 16px 11px 16px;
    font-size: 12.5px;
}}
.sp-pro-wide .sp-row-block {{
    padding: 14px 18px 14px 18px;
}}
.sp-surface-pane {{
    background-color: {surface_bg};
    border: 1px solid {theme.border};
    border-top: 1px solid {theme.border};
    border-radius: 22px;
    padding: 14px 18px 16px 18px;
    box-shadow: {block_shadow};
}}
.sp-simple-wide {{
    background-image: radial-gradient(circle at 50% 48%, {accent_wash}, transparent 52%);
}}
.sp-simple-hero-card {{
    background-image: radial-gradient(circle at 50% 38%, {pill_active_bg}, transparent 62%), {block_img};
    background-color: {block_bg};
    border: 1px solid {theme.border};
    border-radius: 22px;
    padding: 20px 18px 22px 18px;
    box-shadow: {block_shadow};
}}
"""
