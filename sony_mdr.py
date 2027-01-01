"""Pure-Python Sony Tandem MDR v1/v2 protocol codec for Sound Connect headphones.

Clean-room interoperability implementation supporting Sony Bluetooth headphones
that use the Tandem MDR RFCOMM protocol (v2 modern & v1 legacy):
  - WH-1000XM6 / XM5 / XM4 / XM3 / XM2, MDR-1000X, ULT WEAR
  - WF-1000XM5 / XM4 / XM3 / X, WF-C710N / C700N / C510 / C500
  - LinkBuds / LinkBuds S / LinkBuds Fit / LinkBuds Open
  - WH-CH720N / CH710N / CH700N / CH520 / CH510, WH-XB910N / XB900N / XB700
  - WI-1000XM2 / WI-1000X, INZONE Buds, and other MDR v1/v2 compatible devices.

Zero OS-specific dependencies — shared by Linux, Windows, and unit tests.
Developed by Asmit Upadhyay.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from struct import pack, unpack_from

# ── Verified RFCOMM Service UUIDs (Tandem MDR) ───────────────────────────────
MDR_V2_UUID = "956c7b26-d49a-4ba8-b03f-b17d393cb6e2"
MDR_V1_UUID = "96cc203e-5068-46ad-b32d-e316f5e069ba"
MDR_UUIDS: tuple[tuple[str, str], ...] = (
    ("v2", MDR_V2_UUID),
    ("v1", MDR_V1_UUID),
)

# ── Wire Framing Constants ───────────────────────────────────────────────────
START_MARKER = 0x3E
END_MARKER = 0x3C
ESCAPE_MARKER = 0x3D

DT_ACK = 0x01
DT_DATA_MDR = 0x0C       # Table 1 (v1 & v2)
DT_DATA_MDR_NO2 = 0x0E   # Table 2 (v1 & v2)
DT_SHOT_MDR = 0x1C
DT_SHOT_MDR_NO2 = 0x1E

# ── Table 1 Commands (shared v1/v2 core + v2 unified power/common) ──────────
CMD_CONNECT_GET_PROTOCOL_INFO = 0x00
CMD_CONNECT_RET_PROTOCOL_INFO = 0x01
CMD_CONNECT_GET_CAPABILITY_INFO = 0x02
CMD_CONNECT_RET_CAPABILITY_INFO = 0x03
CMD_CONNECT_GET_DEVICE_INFO = 0x04
CMD_CONNECT_RET_DEVICE_INFO = 0x05
CMD_CONNECT_GET_SUPPORT_FUNCTION = 0x06
CMD_CONNECT_RET_SUPPORT_FUNCTION = 0x07

# v2 Table 1 Common
CMD_COMMON_GET_CAPABILITY = 0x10
CMD_COMMON_RET_CAPABILITY = 0x11
CMD_COMMON_GET_STATUS = 0x12
CMD_COMMON_RET_STATUS = 0x13
CMD_COMMON_NTFY_STATUS = 0x15
CMD_COMMON_SET_PARAM = 0x18
CMD_COMMON_NTFY_PARAM = 0x19

# v2 Table 1 Power
CMD_POWER_GET_CAPABILITY = 0x20
CMD_POWER_RET_CAPABILITY = 0x21
CMD_POWER_GET_STATUS = 0x22
CMD_POWER_RET_STATUS = 0x23
CMD_POWER_SET_STATUS = 0x24
CMD_POWER_NTFY_STATUS = 0x25
CMD_POWER_GET_PARAM = 0x26
CMD_POWER_RET_PARAM = 0x27
CMD_POWER_SET_PARAM = 0x28
CMD_POWER_NTFY_PARAM = 0x29

# v1 Table 1 Common (battery / upscaling / codec / power off)
CMD_V1_COMMON_GET_BATTERY = 0x10
CMD_V1_COMMON_RET_BATTERY = 0x11
CMD_V1_COMMON_NTFY_BATTERY = 0x13
CMD_V1_COMMON_GET_UPSCALING = 0x14
CMD_V1_COMMON_RET_UPSCALING = 0x15
CMD_V1_COMMON_NTFY_UPSCALING = 0x17
CMD_V1_COMMON_GET_CODEC = 0x18
CMD_V1_COMMON_RET_CODEC = 0x19
CMD_V1_COMMON_NTFY_CODEC = 0x1B
CMD_V1_COMMON_SET_POWER_OFF = 0x22

# EQ / Clear Bass (v1 & v2)
CMD_EQEBB_GET_CAPABILITY = 0x50
CMD_EQEBB_RET_CAPABILITY = 0x51
CMD_EQEBB_GET_STATUS = 0x52
CMD_EQEBB_RET_STATUS = 0x53
CMD_EQEBB_NTFY_STATUS = 0x55
CMD_EQEBB_GET_PARAM = 0x56
CMD_EQEBB_RET_PARAM = 0x57
CMD_EQEBB_SET_PARAM = 0x58
CMD_EQEBB_NTFY_PARAM = 0x59

# NC / ASM (v1 & v2)
CMD_NCASM_GET_CAPABILITY = 0x60
CMD_NCASM_RET_CAPABILITY = 0x61
CMD_NCASM_GET_STATUS = 0x62
CMD_NCASM_RET_STATUS = 0x63
CMD_NCASM_SET_STATUS = 0x64
CMD_NCASM_NTFY_STATUS = 0x65
CMD_NCASM_GET_PARAM = 0x66
CMD_NCASM_RET_PARAM = 0x67
CMD_NCASM_SET_PARAM = 0x68
CMD_NCASM_NTFY_PARAM = 0x69

# Playback (v1 & v2)
CMD_PLAY_GET_STATUS = 0xA2
CMD_PLAY_RET_STATUS = 0xA3
CMD_PLAY_SET_STATUS = 0xA4
CMD_PLAY_NTFY_STATUS = 0xA5

# Audio (connection mode, upscaling / DSEE)
CMD_AUDIO_GET_CAPABILITY = 0xE0
CMD_AUDIO_RET_CAPABILITY = 0xE1
CMD_AUDIO_GET_STATUS = 0xE2
CMD_AUDIO_RET_STATUS = 0xE3
CMD_AUDIO_SET_STATUS = 0xE4
CMD_AUDIO_NTFY_STATUS = 0xE5
CMD_AUDIO_GET_PARAM = 0xE6
CMD_AUDIO_RET_PARAM = 0xE7
CMD_AUDIO_SET_PARAM = 0xE8
CMD_AUDIO_NTFY_PARAM = 0xE9

# System (Speak-to-Chat, Wearing Detection, Assignable Settings, etc.)
CMD_SYSTEM_GET_CAPABILITY = 0xF0
CMD_SYSTEM_RET_CAPABILITY = 0xF1
CMD_SYSTEM_GET_STATUS = 0xF2
CMD_SYSTEM_RET_STATUS = 0xF3
CMD_SYSTEM_SET_STATUS = 0xF4
CMD_SYSTEM_NTFY_STATUS = 0xF5
CMD_SYSTEM_GET_PARAM = 0xF6
CMD_SYSTEM_RET_PARAM = 0xF7
CMD_SYSTEM_SET_PARAM = 0xF8
CMD_SYSTEM_NTFY_PARAM = 0xF9

# Table 2 Voice Guidance (v2)
CMD_T2_VG_GET_PARAM = 0x46
CMD_T2_VG_RET_PARAM = 0x47
CMD_T2_VG_SET_PARAM = 0x48
CMD_T2_VG_NTFY_PARAM = 0x49

# ── Parameter Enums (from Tandem MDR v2) ─────────────────────────────────────
DEV_INFO_MODEL_NAME = 0x01
DEV_INFO_FW_VERSION = 0x02
DEV_INFO_SERIES_COLOR = 0x03

COMMON_INQ_AUDIO_CODEC = 0x02
COMMON_INQ_UPSCALING_EFFECT = 0x03

POWER_INQ_BATTERY = 0x00
POWER_INQ_LR_BATTERY = 0x01
POWER_INQ_CRADLE_BATTERY = 0x02
POWER_INQ_POWER_OFF = 0x03
POWER_INQ_AUTO_POWER_OFF = 0x04
POWER_INQ_BATTERY_WITH_THRESH = 0x08
POWER_INQ_LR_BATTERY_WITH_THRESH = 0x09
POWER_INQ_CRADLE_WITH_THRESH = 0x0A

AUTO_POWER_OFF_MAP: dict[int, int] = {
    0x00: 5,
    0x04: 15,
    0x01: 30,
    0x02: 60,
    0x03: 180,
    0x11: 0,  # Disabled
}
AUTO_POWER_OFF_REV: dict[int, int] = {v: k for k, v in AUTO_POWER_OFF_MAP.items()}
AUTO_POWER_OFF_OPTIONS: tuple[tuple[int, str], ...] = (
    (0, "Off"),
    (5, "5m"),
    (15, "15m"),
    (30, "30m"),
    (60, "60m"),
    (180, "180m"),
)

EQ_INQ_PRESET_EQ = 0x00
EQ_INQ_EBB = 0x01
EQ_INQ_CUSTOM_EQ = 0x31

EQ_PRESET_NAMES: dict[int, str] = {
    0x00: "Off",
    0x01: "Rock",
    0x02: "Pop",
    0x03: "Jazz",
    0x04: "Dance",
    0x05: "EDM",
    0x06: "R&B / Hip-Hop",
    0x07: "Acoustic",
    0x10: "Bright",
    0x11: "Excited",
    0x12: "Mellow",
    0x13: "Relaxed",
    0x14: "Vocal",
    0x15: "Treble Boost",
    0x16: "Bass Boost",
    0x17: "Speech",
    0x20: "Gaming",
    0x30: "Heavy",
    0x31: "Clear",
    0x32: "Hard",
    0x33: "Soft",
    0xA0: "Custom",
    0xA1: "Manual 1",
    0xA2: "Manual 2",
}
EQ_PRESET_UI_ORDER: tuple[int, ...] = (
    0x00, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0xA0, 0xA1, 0xA2,
)

NCASM_INQ_NC_ON_OFF = 0x01
NCASM_INQ_NC_ASM_ON_OFF = 0x11
NCASM_INQ_NC_MODE_ASM_ON_OFF = 0x12
NCASM_INQ_NC_ON_OFF_ASM_SEAMLESS = 0x13
NCASM_INQ_NC_MODE_ASM_SEAMLESS = 0x14
NCASM_INQ_MODE_AUTO_ASM_SEAMLESS = 0x15
NCASM_INQ_DUAL_SINGLE_ASM_SEAMLESS = 0x16
NCASM_INQ_DUAL_ASM_SEAMLESS = 0x17
NCASM_INQ_DUAL_ASM_SEAMLESS_NA = 0x19
NCASM_INQ_ASM_ON_OFF = 0x21
NCASM_INQ_ASM_SEAMLESS = 0x22

AUDIO_INQ_CONNECTION_MODE = 0x00
AUDIO_INQ_UPSCALING = 0x01
AUDIO_INQ_CONN_MODE_LDAC = 0x02

PRIOR_MODE_NAMES: dict[int, str] = {
    0x00: "Sound Quality (LDAC)",
    0x01: "Stable Connection",
    0x02: "Low Latency",
}

CODEC_NAMES: dict[int, str] = {
    0x00: "Unsettled",
    0x01: "SBC",
    0x02: "AAC",
    0x10: "LDAC",
    0x20: "aptX",
    0x21: "aptX HD",
    0x30: "LC3",
}

SYS_INQ_SMART_TALKING_1 = 0x02
SYS_INQ_ASSIGNABLE_SETTINGS = 0x03
SYS_INQ_WEARING_DETECTION = 0x06
SYS_INQ_SMART_TALKING_2 = 0x0C

PLAY_CTRL_PAUSE = 0x01
PLAY_CTRL_NEXT = 0x02
PLAY_CTRL_PREV = 0x03
PLAY_CTRL_STOP = 0x06
PLAY_CTRL_PLAY = 0x07

VG_INQ_MTK_SWITCH = 0x01
VG_INQ_SWITCH = 0x02
VG_INQ_ON_OFF = 0x03

# Known Sony headphone model prefixes for friendly identification
KNOWN_SONY_PREFIXES: tuple[str, ...] = (
    "WH-1000X", "WH-CH", "WH-XB", "WH-H", "WH-ULT", "ULT WEAR", "MDR-1000X", "MDR-XB",
    "WF-1000X", "WF-C", "WF-XB", "WF-SP", "WF-H", "WF-L",
    "LinkBuds", "WI-1000X", "WI-C", "WI-XB", "WI-SP",
    "INZONE Buds", "INZONE H", "LE_WH-", "LE_WF-", "LE_LinkBuds", "LE_ULT",
)


@dataclass(frozen=True, slots=True)
class ModelHeroDef:
    key: str
    display_name: str
    form_factor: str     # "over_ear" | "tws" | "open_ring" | "neckband" | "gaming"
    primary: str         # hex body color
    secondary: str       # hex cushion / inner color
    accent: str          # hex signature ring / badge color
    desc: str


# Every major Sony Sound Connect headphone family + Spigen SA-HP P10 with authentic 3D design metadata
MODEL_HERO_CATALOG: tuple[ModelHeroDef, ...] = (
    ModelHeroDef("spigen_p10", "SA-HP P10", "over_ear", "#1C1D21", "#121316", "#D9DCE2", "Matte obsidian over-ear · machined ring"),
    ModelHeroDef("wh_1000xm6", "WH-1000XM6", "over_ear", "#1E2026", "#14161A", "#A8B2C8", "Sculpted low-profile flagship over-ear"),
    ModelHeroDef("wh_1000xm5", "WH-1000XM5", "over_ear", "#25262B", "#16171A", "#C8C3B8", "Minimalist seamless stem · flat-oval cups"),
    ModelHeroDef("wh_1000xm4", "WH-1000XM4", "over_ear", "#1A1B1E", "#101114", "#C99A5B", "Classic folding yoke · copper mic ring"),
    ModelHeroDef("wh_1000xm3", "WH-1000XM3", "over_ear", "#212022", "#141315", "#C89D66", "Hinged arch · champagne gold accent"),
    ModelHeroDef("ult_wear", "ULT WEAR", "over_ear", "#22252A", "#14161A", "#6FD8D0", "Bold bass frame · iridescent ULT badge"),
    ModelHeroDef("wh_ch720n", "WH-CH720N", "over_ear", "#2D3340", "#1A1E26", "#8FA5CC", "Ultralight slim headband · compact cups"),
    ModelHeroDef("wh_ch520", "WH-CH520", "over_ear", "#CFC8BC", "#9E978B", "#6F6A62", "Compact on-ear · soft beige matte"),
    ModelHeroDef("wh_xb910n", "WH-XB910N", "over_ear", "#1F2430", "#131720", "#5F89D8", "Extra Bass deep cushions · wide yoke"),
    ModelHeroDef("wf_1000xm5", "WF-1000XM5", "tws", "#1A1C20", "#101114", "#D0A66C", "Glossy compact buds · gold mic mesh"),
    ModelHeroDef("wf_1000xm4", "WF-1000XM4", "tws", "#1F1F22", "#121214", "#C99A5B", "Sculpted pill buds · copper cylinder mic"),
    ModelHeroDef("wf_c700n", "WF-C700N", "tws", "#3B4A5E", "#26303D", "#A5B8D0", "Compact rounded pebble buds · pill case"),
    ModelHeroDef("linkbuds_open", "LinkBuds Open", "open_ring", "#E6E4DF", "#C9C6BF", "#85A2CE", "Iconic open donut-ring driver"),
    ModelHeroDef("linkbuds_s", "LinkBuds S", "tws", "#EAE6DE", "#CBC6BC", "#9E9A92", "Featherweight ergonomic matte TWS buds"),
    ModelHeroDef("wi_1000xm2", "WI-1000XM2", "neckband", "#202227", "#14161A", "#C99A5B", "Flexible silicone neckband · twin buds"),
    ModelHeroDef("inzone_h", "INZONE H9", "gaming", "#F1F3F6", "#1F232B", "#4F8EF7", "Pearl-white gaming headset · boom mic"),
    ModelHeroDef("inzone_buds", "INZONE Buds", "tws", "#EEF1F5", "#1E222A", "#4F8EF7", "Low-latency sculpted gaming earbuds"),
)

MODEL_HERO_BY_KEY: dict[str, ModelHeroDef] = {m.key: m for m in MODEL_HERO_CATALOG}
SONY_MODEL_HEROES: tuple[ModelHeroDef, ...] = tuple(m for m in MODEL_HERO_CATALOG if m.key != "spigen_p10")


def match_model_hero(name: str, fallback_key: str = "wh_1000xm5") -> ModelHeroDef:
    """Resolve a Bluetooth device name to its exact 3D ModelHeroDef."""
    raw = (name or "").strip().lower()
    if raw.startswith("le_"):
        raw = raw[3:]
    if "sa-hp" in raw or "spigen" in raw or "p10" in raw:
        return MODEL_HERO_BY_KEY["spigen_p10"]
    rules: tuple[tuple[tuple[str, ...], str], ...] = (
        (("wh-1000xm6", "xm6"), "wh_1000xm6"),
        (("wh-1000xm5",), "wh_1000xm5"),
        (("wh-1000xm4", "mdr-1000x"), "wh_1000xm4"),
        (("wh-1000xm3", "wh-1000xm2"), "wh_1000xm3"),
        (("ult wear", "wh-ult900", "ult900"), "ult_wear"),
        (("wh-ch520", "wh-ch510", "wh-ch500"), "wh_ch520"),
        (("wh-ch720", "wh-ch710", "wh-ch700", "wh-h910", "wh-h900"), "wh_ch720n"),
        (("wh-xb910", "wh-xb900", "wh-xb700"), "wh_xb910n"),
        (("wf-1000xm5",), "wf_1000xm5"),
        (("wf-1000xm4", "wf-1000xm3", "wf-1000x"), "wf_1000xm4"),
        (("wf-c710", "wf-c700", "wf-c510", "wf-c500", "wf-xb700"), "wf_c700n"),
        (("linkbuds open", "wf-l900", "wf-l910"), "linkbuds_open"),
        (("linkbuds s", "linkbuds fit", "wf-ls900", "wf-ls910"), "linkbuds_s"),
        (("linkbuds",), "linkbuds_open"),
        (("wi-1000xm2", "wi-1000x", "wi-c", "wi-xb", "wi-sp"), "wi_1000xm2"),
        (("inzone buds",), "inzone_buds"),
        (("inzone h", "inzone"), "inzone_h"),
    )
    for needles, key in rules:
        if any(n in raw for n in needles):
            return MODEL_HERO_BY_KEY[key]
    return MODEL_HERO_BY_KEY.get(fallback_key, MODEL_HERO_BY_KEY["wh_1000xm5"])


def is_sony_device_name(name: str) -> bool:
    """Return True if a Bluetooth device name matches a Sony audio product."""
    if not name:
        return False
    low = name.strip().lower()
    if low.startswith(("wh-", "wf-", "wi-", "mdr-", "ult wear", "linkbuds", "inzone", "sony ")):
        return True
    for pref in KNOWN_SONY_PREFIXES:
        if low.startswith(pref.lower()):
            return True
    return False


# ── Framing / Escaping ───────────────────────────────────────────────────────
def escape_bytes(data: bytes) -> bytes:
    """Escape Tandem framing marker bytes (0x3C/0x3D/0x3E -> 0x3D + b&0xEF)."""
    out = bytearray()
    for b in data:
        if b == START_MARKER:
            out.extend((ESCAPE_MARKER, 0x2E))
        elif b == END_MARKER:
            out.extend((ESCAPE_MARKER, 0x2C))
        elif b == ESCAPE_MARKER:
            out.extend((ESCAPE_MARKER, 0x2D))
        else:
            out.append(b)
    return bytes(out)


def unescape_bytes(data: bytes) -> bytes:
    """Reverse Tandem frame byte escaping. Raises ValueError on truncated escape."""
    out = bytearray()
    i = 0
    n = len(data)
    while i < n:
        b = data[i]
        if b == ESCAPE_MARKER:
            i += 1
            if i >= n:
                raise ValueError("Truncated escape sequence")
            esc = data[i]
            if esc == 0x2E:
                out.append(START_MARKER)
            elif esc == 0x2C:
                out.append(END_MARKER)
            elif esc == 0x2D:
                out.append(ESCAPE_MARKER)
            else:
                raise ValueError(f"Unknown escape byte: 0x{esc:02X}")
        else:
            out.append(b)
        i += 1
    return bytes(out)


def checksum(body: bytes) -> int:
    """8-bit modular sum checksum over [data_type, seq_no, len_be4, payload]."""
    return sum(body) & 0xFF


def pack_frame(data_type: int, seq_no: int, payload: bytes) -> bytes:
    """Encode a complete Tandem MDR wire frame wrapped with 0x3E ... 0x3C."""
    body = bytes((data_type & 0xFF, seq_no & 0xFF)) + pack(">I", len(payload)) + payload
    inner = body + bytes((checksum(body),))
    return bytes((START_MARKER,)) + escape_bytes(inner) + bytes((END_MARKER,))


def pack_ack(next_seq_no: int) -> bytes:
    """Build an ACK frame confirming reception; next_seq_no is (received_seq ^ 1)."""
    return pack_frame(DT_ACK, next_seq_no & 0x01, b"")


@dataclass(frozen=True, slots=True)
class MdrFrame:
    data_type: int
    seq_no: int
    payload: bytes


class MdrStreamDecoder:
    """Incremental byte-stream decoder for Sony Tandem MDR RFCOMM frames."""

    def __init__(self) -> None:
        self._buf = bytearray()
        self._in_frame = False

    def reset(self) -> None:
        self._buf.clear()
        self._in_frame = False

    def feed(self, chunk: bytes) -> list[MdrFrame]:
        frames: list[MdrFrame] = []
        for b in chunk:
            if b == START_MARKER:
                self._buf.clear()
                self._in_frame = True
                continue
            if not self._in_frame:
                continue
            if b == END_MARKER:
                self._in_frame = False
                raw = bytes(self._buf)
                self._buf.clear()
                frame = self._decode_inner(raw)
                if frame is not None:
                    frames.append(frame)
                continue
            self._buf.append(b)
            if len(self._buf) > 16384:
                self._buf.clear()
                self._in_frame = False
        return frames

    @staticmethod
    def _decode_inner(raw: bytes) -> MdrFrame | None:
        try:
            inner = unescape_bytes(raw)
        except ValueError:
            return None
        if len(inner) < 7:
            return None
        body = inner[:-1]
        if checksum(body) != inner[-1]:
            return None
        data_type = body[0]
        seq_no = body[1]
        plen = unpack_from(">I", body, 2)[0]
        if plen != len(body) - 6:
            return None
        return MdrFrame(data_type=data_type, seq_no=seq_no, payload=body[6:])


# ── Shared Device State ──────────────────────────────────────────────────────
@dataclass
class SonyState:
    connected: bool = False
    connecting: bool = False
    status_text: str = "No Sony headphones connected"
    mac: str = ""
    name: str = ""
    firmware: str = ""
    protocol_version: str = "v2"
    series_color: str = ""

    # Battery (single or TWS L/R/Case)
    battery: int = -1
    battery_charging: bool = False
    battery_left: int = -1
    left_charging: bool = False
    battery_right: int = -1
    right_charging: bool = False
    battery_case: int = -1
    case_charging: bool = False

    # Noise Cancel / Ambient Sound Control
    anc_mode: str = "off"        # "off" | "nc" | "asm"
    asm_level: int = 0           # 0..20
    asm_voice: bool = False
    nc_asm_type: int = NCASM_INQ_DUAL_ASM_SEAMLESS

    # Equalizer & Clear Bass
    eq_preset_id: int = 0x00
    eq_bands: list[int] = field(default_factory=lambda: [0, 0, 0, 0, 0])
    clear_bass: int = 0          # -10..+10
    has_clear_bass: bool = False

    # Audio & Smart Features
    audio_codec: str = ""
    connection_mode: int = 0     # 0=Sound Quality, 1=Stable, 2=Low Latency
    dsee_enabled: bool = False
    dsee_type: int = 0
    speak_to_chat: bool = False
    speak_to_chat_type: int = SYS_INQ_SMART_TALKING_1
    wearing_detection: bool = False
    auto_power_off: int = 0      # minutes (0=disabled)
    voice_guidance: bool = True

    # Discovered capabilities from GET_CAPABILITY / RET_PARAM
    capabilities: list[str] = field(default_factory=list)
    tx_rx_log: list[str] = field(default_factory=list)

    def add_cap(self, cap: str) -> None:
        if cap not in self.capabilities:
            self.capabilities.append(cap)

    def clone(self) -> "SonyState":
        return SonyState(
            connected=self.connected,
            connecting=self.connecting,
            status_text=self.status_text,
            mac=self.mac,
            name=self.name,
            firmware=self.firmware,
            protocol_version=self.protocol_version,
            series_color=self.series_color,
            battery=self.battery,
            battery_charging=self.battery_charging,
            battery_left=self.battery_left,
            left_charging=self.left_charging,
            battery_right=self.battery_right,
            right_charging=self.right_charging,
            battery_case=self.battery_case,
            case_charging=self.case_charging,
            anc_mode=self.anc_mode,
            asm_level=self.asm_level,
            asm_voice=self.asm_voice,
            nc_asm_type=self.nc_asm_type,
            eq_preset_id=self.eq_preset_id,
            eq_bands=list(self.eq_bands),
            clear_bass=self.clear_bass,
            has_clear_bass=self.has_clear_bass,
            audio_codec=self.audio_codec,
            connection_mode=self.connection_mode,
            dsee_enabled=self.dsee_enabled,
            dsee_type=self.dsee_type,
            speak_to_chat=self.speak_to_chat,
            speak_to_chat_type=self.speak_to_chat_type,
            wearing_detection=self.wearing_detection,
            auto_power_off=self.auto_power_off,
            voice_guidance=self.voice_guidance,
            capabilities=list(self.capabilities),
            tx_rx_log=list(self.tx_rx_log[-24:]),
        )


# ── Command Payload Builders ─────────────────────────────────────────────────
def cmd_get_protocol_info() -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_CONNECT_GET_PROTOCOL_INFO, 0x00))


def cmd_get_device_info(info_type: int) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_CONNECT_GET_DEVICE_INFO, info_type & 0xFF))


def cmd_get_support_function(table: int = 1) -> tuple[int, bytes]:
    dt = DT_DATA_MDR if table == 1 else DT_DATA_MDR_NO2
    return dt, bytes((CMD_CONNECT_GET_SUPPORT_FUNCTION, 0x00))


def cmd_get_power_status(inq_type: int, v1: bool = False) -> tuple[int, bytes]:
    if v1:
        return DT_DATA_MDR, bytes((CMD_V1_COMMON_GET_BATTERY, inq_type & 0xFF))
    return DT_DATA_MDR, bytes((CMD_POWER_GET_STATUS, inq_type & 0xFF))


def cmd_get_power_param(inq_type: int) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_POWER_GET_PARAM, inq_type & 0xFF))


def cmd_power_off(v1: bool = False) -> tuple[int, bytes]:
    if v1:
        return DT_DATA_MDR, bytes((CMD_V1_COMMON_SET_POWER_OFF, 0x00, 0x01))
    return DT_DATA_MDR, bytes((CMD_POWER_SET_STATUS, POWER_INQ_POWER_OFF, 0x01))


def cmd_set_auto_power_off(minutes: int) -> tuple[int, bytes]:
    code = AUTO_POWER_OFF_REV.get(minutes, 0x11)
    return DT_DATA_MDR, bytes((CMD_POWER_SET_PARAM, POWER_INQ_AUTO_POWER_OFF, code, 0x01))


def cmd_get_ncasm_param(inq_type: int = NCASM_INQ_DUAL_ASM_SEAMLESS) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_NCASM_GET_PARAM, inq_type & 0xFF))


def cmd_set_ncasm(
    mode: str,
    asm_level: int = 0,
    asm_voice: bool = False,
    inq_type: int = NCASM_INQ_DUAL_ASM_SEAMLESS,
) -> tuple[int, bytes]:
    """Encode Sony NC/ASM set command for modern v2 seamless and v1 variants."""
    lvl = max(0, min(20, int(asm_level)))
    voice_byte = 0x01 if asm_voice else 0x00
    change_status = 0x01  # CHANGED

    if inq_type in (NCASM_INQ_NC_ON_OFF, NCASM_INQ_NC_ASM_ON_OFF, NCASM_INQ_ASM_ON_OFF):
        # Simple on/off variant
        if mode == "nc":
            val = 0x01
            asm_on = 0x00
        elif mode == "asm":
            val = 0x00
            asm_on = 0x01
        else:
            val = 0x00
            asm_on = 0x00
        if inq_type == NCASM_INQ_NC_ASM_ON_OFF:
            return DT_DATA_MDR, bytes((CMD_NCASM_SET_PARAM, inq_type, change_status, 0x00 if mode != "asm" else 0x01, val if mode != "asm" else asm_on))
        return DT_DATA_MDR, bytes((CMD_NCASM_SET_PARAM, inq_type, change_status, asm_on if inq_type == NCASM_INQ_ASM_ON_OFF else val))

    # Seamless NC / ASM (WH-1000XM3/XM4/XM5/XM6, WF-1000XM4/XM5, LinkBuds S, ULT Wear, CH720N)
    if mode == "nc":
        # v2 Dual/Single/Auto seamless: nc_asm_total=ON(0x01), nc_asm_mode=NC(0x00), asm_mode=NORMAL, level=0
        return DT_DATA_MDR, bytes((
            CMD_NCASM_SET_PARAM,
            inq_type & 0xFF,
            change_status,
            0x01,         # NC/ASM ON
            0x00,         # NC mode
            0x00,         # Normal ambient
            0x00,         # Level 0
        ))
    if mode == "asm":
        eff_lvl = lvl if lvl > 0 else 10
        return DT_DATA_MDR, bytes((
            CMD_NCASM_SET_PARAM,
            inq_type & 0xFF,
            change_status,
            0x01,         # NC/ASM ON
            0x01,         # ASM mode
            voice_byte,   # 0=Normal, 1=Focus on Voice
            eff_lvl,      # 0..20
        ))
    # OFF
    return DT_DATA_MDR, bytes((
        CMD_NCASM_SET_PARAM,
        inq_type & 0xFF,
        change_status,
        0x00,             # NC/ASM OFF
        0x00,
        0x00,
        0x00,
    ))


def cmd_get_eq_param(inq_type: int = EQ_INQ_PRESET_EQ) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_EQEBB_GET_PARAM, inq_type & 0xFF))


def cmd_set_eq_preset(preset_id: int, bands: list[int] | None = None) -> tuple[int, bytes]:
    """Set Sony EQ preset (and optional signed band steps, e.g. 5-band -10..+10)."""
    pid = preset_id & 0xFF
    if bands:
        enc = bytes((max(-10, min(10, int(b))) + 10) & 0xFF for b in bands)
        return DT_DATA_MDR, bytes((CMD_EQEBB_SET_PARAM, EQ_INQ_PRESET_EQ, pid, len(enc))) + enc
    return DT_DATA_MDR, bytes((CMD_EQEBB_SET_PARAM, EQ_INQ_PRESET_EQ, pid, 0x00))


def cmd_set_clear_bass(level: int) -> tuple[int, bytes]:
    lv = max(-10, min(10, int(level)))
    return DT_DATA_MDR, bytes((CMD_EQEBB_SET_PARAM, EQ_INQ_EBB, lv & 0xFF))


def cmd_get_audio_param(inq_type: int) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_AUDIO_GET_PARAM, inq_type & 0xFF))


def cmd_set_connection_mode(mode: int) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_AUDIO_SET_PARAM, AUDIO_INQ_CONNECTION_MODE, max(0, min(2, int(mode)))))


def cmd_set_dsee(enabled: bool) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_AUDIO_SET_PARAM, AUDIO_INQ_UPSCALING, 0x01 if enabled else 0x00))


def cmd_get_common_status(inq_type: int) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_COMMON_GET_STATUS, inq_type & 0xFF))


def cmd_get_system_param(inq_type: int) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_SYSTEM_GET_PARAM, inq_type & 0xFF))


def cmd_set_speak_to_chat(enabled: bool, inq_type: int = SYS_INQ_SMART_TALKING_1) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_SYSTEM_SET_PARAM, inq_type & 0xFF, 0x01 if enabled else 0x00))


def cmd_set_wearing_detection(enabled: bool) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_SYSTEM_SET_PARAM, SYS_INQ_WEARING_DETECTION, 0x01 if enabled else 0x00))


def cmd_get_voice_guidance() -> tuple[int, bytes]:
    return DT_DATA_MDR_NO2, bytes((CMD_T2_VG_GET_PARAM, VG_INQ_ON_OFF))


def cmd_set_voice_guidance(enabled: bool) -> tuple[int, bytes]:
    return DT_DATA_MDR_NO2, bytes((CMD_T2_VG_SET_PARAM, VG_INQ_ON_OFF, 0x01 if enabled else 0x00))


def cmd_playback(ctrl: int) -> tuple[int, bytes]:
    return DT_DATA_MDR, bytes((CMD_PLAY_SET_STATUS, 0x01, ctrl & 0xFF))


# ── Response / Notification Parser ───────────────────────────────────────────
def _parse_signed_i8(b: int) -> int:
    return b - 256 if b >= 128 else b


def apply_frame(state: SonyState, frame: MdrFrame) -> bool:
    """Apply a decoded Sony MDR frame to SonyState. Returns True if state changed."""
    p = frame.payload
    if not p:
        return False
    cmd = p[0]
    changed = False

    if frame.data_type == DT_DATA_MDR_NO2:
        if cmd in (CMD_T2_VG_RET_PARAM, CMD_T2_VG_NTFY_PARAM) and len(p) >= 3:
            inq = p[1]
            if inq in (VG_INQ_ON_OFF, VG_INQ_SWITCH, VG_INQ_MTK_SWITCH):
                state.voice_guidance = p[2] == 0x01
                state.add_cap("voice_guidance")
                return True
        return False

    if frame.data_type != DT_DATA_MDR:
        return False

    # CONNECT_RET_DEVICE_INFO
    if cmd == CMD_CONNECT_RET_DEVICE_INFO and len(p) >= 3:
        info_type = p[1]
        slen = p[2]
        if len(p) >= 3 + slen:
            val = p[3:3 + slen].decode("utf-8", errors="ignore").strip()
            if info_type == DEV_INFO_MODEL_NAME and val:
                state.name = val
                changed = True
            elif info_type == DEV_INFO_FW_VERSION and val:
                state.firmware = val
                changed = True
        return changed

    # COMMON_RET_STATUS / NTFY_STATUS (v2 audio codec / upscaling)
    if cmd in (CMD_COMMON_RET_STATUS, CMD_COMMON_NTFY_STATUS) and len(p) >= 3:
        inq = p[1]
        if inq == COMMON_INQ_AUDIO_CODEC:
            state.audio_codec = CODEC_NAMES.get(p[2], f"0x{p[2]:02X}")
            return True
        return False

    # v1 Audio Codec response (overlaps v2 COMMON_SET_PARAM byte; safe check on v1 mode)
    if state.protocol_version == "v1" and cmd in (CMD_V1_COMMON_RET_CODEC, CMD_V1_COMMON_NTFY_CODEC) and len(p) >= 2:
        state.audio_codec = CODEC_NAMES.get(p[1], f"0x{p[1]:02X}")
        return True

    # v1 Battery response
    if state.protocol_version == "v1" and cmd in (CMD_V1_COMMON_RET_BATTERY, CMD_V1_COMMON_NTFY_BATTERY) and len(p) >= 3:
        inq = p[1]
        if inq == POWER_INQ_BATTERY and len(p) >= 4:
            state.battery = max(0, min(100, p[2]))
            state.battery_charging = p[3] == 0x01
            return True
        if inq == POWER_INQ_LR_BATTERY and len(p) >= 6:
            state.battery_left = max(0, min(100, p[2]))
            state.left_charging = p[3] == 0x01
            state.battery_right = max(0, min(100, p[4]))
            state.right_charging = p[5] == 0x01
            valid = [x for x in (state.battery_left, state.battery_right) if x >= 0]
            if valid:
                state.battery = min(valid)
            return True

    # v2 POWER_RET_STATUS / NTFY_STATUS
    if cmd in (CMD_POWER_RET_STATUS, CMD_POWER_NTFY_STATUS) and len(p) >= 4:
        inq = p[1]
        if inq in (POWER_INQ_BATTERY, POWER_INQ_BATTERY_WITH_THRESH):
            lvl = p[2]
            if 0 <= lvl <= 100:
                state.battery = lvl
                state.battery_charging = p[3] == 0x01
                state.add_cap("battery")
                changed = True
        elif inq in (POWER_INQ_LR_BATTERY, POWER_INQ_LR_BATTERY_WITH_THRESH) and len(p) >= 6:
            state.battery_left = max(0, min(100, p[2]))
            state.left_charging = p[3] == 0x01
            state.battery_right = max(0, min(100, p[4]))
            state.right_charging = p[5] == 0x01
            state.battery = min(state.battery_left, state.battery_right)
            state.battery_charging = state.left_charging or state.right_charging
            state.add_cap("lr_battery")
            changed = True
        elif inq in (POWER_INQ_CRADLE_BATTERY, POWER_INQ_CRADLE_WITH_THRESH):
            if 0 <= p[2] <= 100:
                state.battery_case = p[2]
                state.case_charging = p[3] == 0x01
                state.add_cap("case_battery")
                changed = True
        return changed

    # v2 POWER_RET_PARAM / NTFY_PARAM (Auto Power Off)
    if cmd in (CMD_POWER_RET_PARAM, CMD_POWER_NTFY_PARAM) and len(p) >= 3:
        if p[1] == POWER_INQ_AUTO_POWER_OFF:
            state.auto_power_off = AUTO_POWER_OFF_MAP.get(p[2], 0)
            state.add_cap("auto_power_off")
            return True
        return False

    # NCASM_RET_PARAM / NTFY_PARAM
    if cmd in (CMD_NCASM_RET_PARAM, CMD_NCASM_NTFY_PARAM) and len(p) >= 4:
        inq = p[1]
        state.nc_asm_type = inq
        state.add_cap("ncasm")
        if inq in (NCASM_INQ_NC_ON_OFF, NCASM_INQ_ASM_ON_OFF):
            on = p[3] == 0x01 if len(p) >= 4 else False
            if inq == NCASM_INQ_NC_ON_OFF:
                state.anc_mode = "nc" if on else "off"
            else:
                state.anc_mode = "asm" if on else "off"
            return True
        if inq == NCASM_INQ_NC_ASM_ON_OFF and len(p) >= 5:
            if p[3] == 0x00 and p[4] == 0x00:
                state.anc_mode = "off"
            elif p[3] == 0x01:
                state.anc_mode = "asm"
            else:
                state.anc_mode = "nc"
            return True
        if len(p) >= 6:
            # Seamless formats: [cmd, type, change_status, total_on, nc_or_asm, asm_voice, asm_level]
            total_on = p[2] if len(p) == 6 else p[3]
            mode_byte = p[3] if len(p) == 6 else p[4]
            voice_byte = p[4] if len(p) == 6 else p[5]
            lvl_byte = p[5] if len(p) == 6 else (p[6] if len(p) >= 7 else 0)
            if total_on == 0x00:
                state.anc_mode = "off"
            elif mode_byte == 0x00:
                state.anc_mode = "nc"
            else:
                state.anc_mode = "asm"
                state.asm_voice = voice_byte == 0x01
                state.asm_level = max(0, min(20, lvl_byte))
            return True
        return False

    # EQEBB_RET_PARAM / NTFY_PARAM
    if cmd in (CMD_EQEBB_RET_PARAM, CMD_EQEBB_NTFY_PARAM) and len(p) >= 3:
        inq = p[1]
        if inq == EQ_INQ_PRESET_EQ:
            state.eq_preset_id = p[2]
            state.add_cap("eq")
            if len(p) >= 4:
                nbands = p[3]
                if 1 <= nbands <= 12 and len(p) >= 4 + nbands:
                    state.eq_bands = [max(-10, min(10, p[4 + i] - 10)) for i in range(nbands)]
            return True
        if inq == EQ_INQ_EBB:
            state.clear_bass = max(-10, min(10, _parse_signed_i8(p[2])))
            state.has_clear_bass = True
            state.add_cap("clear_bass")
            return True
        return False

    # AUDIO_RET_PARAM / NTFY_PARAM (Connection mode & DSEE)
    if cmd in (CMD_AUDIO_RET_PARAM, CMD_AUDIO_NTFY_PARAM) and len(p) >= 3:
        inq = p[1]
        if inq in (AUDIO_INQ_CONNECTION_MODE, AUDIO_INQ_CONN_MODE_LDAC):
            state.connection_mode = max(0, min(2, p[2]))
            state.add_cap("connection_mode")
            return True
        if inq == AUDIO_INQ_UPSCALING:
            state.dsee_enabled = p[2] == 0x01
            state.dsee_type = p[2]
            state.add_cap("dsee")
            return True
        return False

    # SYSTEM_RET_PARAM / NTFY_PARAM (Speak-to-Chat, Wearing Detection)
    if cmd in (CMD_SYSTEM_RET_PARAM, CMD_SYSTEM_NTFY_PARAM) and len(p) >= 3:
        inq = p[1]
        if inq in (SYS_INQ_SMART_TALKING_1, SYS_INQ_SMART_TALKING_2):
            state.speak_to_chat_type = inq
            state.speak_to_chat = p[2] == 0x01
            state.add_cap("speak_to_chat")
            return True
        if inq == SYS_INQ_WEARING_DETECTION:
            state.wearing_detection = p[2] == 0x01
            state.add_cap("wearing_detection")
            return True
        return False

    return False
