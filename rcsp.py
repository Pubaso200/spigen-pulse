"""Pure-Python JieLi RCSP protocol & shared data models for Spigen Audio SA-HP P10.

Zero OS-specific dependencies — shared by Linux (BlueZ D-Bus) and Windows (WinRT/bleak).
Developed by Asmit Upadhyay.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from struct import pack, unpack_from

APP_NAME = "Spigen Pulse"
APP_ID = "dev.ryoku.spigenpulse"
APP_VERSION = "1.0.1"
APP_AUTHOR = "Asmit Upadhyay"

# Known SA-HP P10 BLE OUI prefix (auto-discovers any unit's BLE MAC/adapter)
P10_OUI = "84:AC:60"

# Onboard 10-band hardware DSP EQ specs (Hz, Q)
HW_EQ_FREQS = (60, 220, 500, 1000, 2000, 2500, 5000, 7500, 12000, 16000)
HW_EQ_Q = (0.4, 1.2, 1.5, 1.5, 1.2, 0.8, 1.2, 1.2, 1.2, 1.2)
HW_EQ_LABELS = ("60", "220", "500", "1k", "2k", "2.5k", "5k", "7.5k", "12k", "16k")

HW_EQ_PRESETS: dict[str, list[float]] = {
    "Flat":      [0.0] * 10,
    "Harman":    [4.0, 2.0, 0.0, 0.0, 1.0, 3.0, 4.0, 2.0, 1.0, 0.0],
    "Bass":      [6.0, 4.0, 2.0, 0.0, -1.0, -2.0, -1.0, 0.0, 2.0, 3.0],
    "Pop":       [-1.0, 1.0, 2.0, 3.0, 2.0, 0.0, 1.0, 2.0, 3.0, 2.0],
    "Rock":      [4.0, 2.0, -1.0, -2.0, 0.0, 1.0, 2.0, 3.0, 4.0, 4.0],
    "Classical": [3.0, 2.0, 1.0, 0.0, 0.0, 1.0, 2.0, 3.0, 2.0, 1.0],
    "Vocal":     [-2.0, -1.0, 0.0, 2.0, 4.0, 4.0, 3.0, 1.0, 0.0, -1.0],
    "Gaming":    [2.0, 0.0, -2.0, 1.0, 3.0, 4.0, 4.0, 3.0, 2.0, 3.0],
}

SLEEP_OFF = 0xFFFF


@dataclass(frozen=True, slots=True)
class AncModeDef:
    key: str
    title: str
    short: str
    desc: str
    mode: int
    scene: int
    has_levels: bool = False
    fixed_level: int = 0


ANC_MODES: tuple[AncModeDef, ...] = (
    AncModeDef("adaptive", "Adaptive", "Adaptive", "Auto-tunes cancellation to your surroundings.", 1, 5, False, 0),
    AncModeDef("deep", "Deep", "Deep", "Max isolation (-43 dB) for flights & loud streets.", 1, 1, True, 0),
    AncModeDef("commuting", "Commuting", "Transit", "Targets low engine & rail rumble.", 1, 2, True, 0),
    AncModeDef("indoor", "Indoor", "Indoor", "Gentle damping for cafés, rooms & office.", 1, 3, True, 0),
    AncModeDef("anti_wind", "Anti-Wind", "Wind", "Suppresses wind rush on outer mics.", 1, 4, False, 0),
    AncModeDef("transparency", "Transparency", "Ambient", "Lets voices and surroundings pass through.", 3, 1, False, 4),
    AncModeDef("off", "Off", "Off", "Passive seal only · longest battery life.", 2, 0, False, 0),
)
ANC_BY_KEY = {m.key: m for m in ANC_MODES}

KEY_FUNCTIONS: tuple[tuple[int, str], ...] = (
    (1, "Play / Pause"),
    (3, "Next Track"),
    (2, "Previous Track"),
    (5, "Volume Up"),
    (6, "Volume Down"),
    (4, "Voice Assistant"),
    (7, "Gaming Mode"),
    (8, "ANC Switch"),
    (0, "Disabled"),
)


@dataclass(frozen=True, slots=True)
class RemapRow:
    badge: str
    label: str
    gesture: str
    key_num: int
    action: int
    default_fn: int


REMAP_ROWS: tuple[RemapRow, ...] = (
    RemapRow("MFB", "Power / MFB", "Single Click", 7, 1, 1),
    RemapRow("MFB", "Power / MFB", "Double Click", 7, 2, 3),
    RemapRow("MFB", "Power / MFB", "Triple Click", 7, 3, 2),
    RemapRow("+", "Volume Up", "Single Click", 5, 1, 5),
    RemapRow("+", "Volume Up", "Long Press", 5, 5, 3),
    RemapRow("−", "Volume Down", "Single Click", 3, 1, 6),
    RemapRow("−", "Volume Down", "Long Press", 3, 5, 2),
)


@dataclass
class BleState:
    connected: bool = False
    connecting: bool = False
    status_text: str = "Searching…"
    ble_mac: str = ""
    ble_path: str = ""
    write_uuid: str = ""
    notify_uuid: str = ""
    firmware: str = ""
    name: str = ""
    battery: int | None = None
    charging: bool = False
    anc_key: str = "off"
    anc_level: int = 2
    anc_mode_raw: int = 2
    anc_scene_raw: int = 0
    gaming_mode: bool = False
    hw_balance: int = 50
    sleep_minutes: int = SLEEP_OFF
    sleep_remaining: int = 0
    eq_gains: list[float] = field(default_factory=lambda: [0.0] * 10)
    eq_master: float = 0.0
    eq_mode: int = 126
    key_map: dict[tuple[int, int], int] = field(default_factory=dict)
    tx_rx_log: list[str] = field(default_factory=list)

    def clone(self) -> BleState:
        return BleState(
            connected=self.connected,
            connecting=self.connecting,
            status_text=self.status_text,
            ble_mac=self.ble_mac,
            ble_path=self.ble_path,
            write_uuid=self.write_uuid,
            notify_uuid=self.notify_uuid,
            firmware=self.firmware,
            name=self.name,
            battery=self.battery,
            charging=self.charging,
            anc_key=self.anc_key,
            anc_level=self.anc_level,
            anc_mode_raw=self.anc_mode_raw,
            anc_scene_raw=self.anc_scene_raw,
            gaming_mode=self.gaming_mode,
            hw_balance=self.hw_balance,
            sleep_minutes=self.sleep_minutes,
            sleep_remaining=self.sleep_remaining,
            eq_gains=list(self.eq_gains),
            eq_master=self.eq_master,
            eq_mode=self.eq_mode,
            key_map=dict(self.key_map),
            tx_rx_log=list(self.tx_rx_log),
        )


def uuid_short(uuid: str, short: str) -> bool:
    u = uuid.lower()
    return u.startswith(f"0000{short}-") or u == short or u.split("-")[0] == short


# ── RCSP Frame Codec ─────────────────────────────────────────────────────────

def pack_rcsp(opcode: int, payload: bytes, sn: int = 1, expect_reply: bool = True) -> bytes:
    body = bytes((sn & 0xFF,)) + payload
    flag = 0xC0 if expect_reply else 0x80
    return b"\xfe\xdc\xba" + bytes((flag, opcode & 0xFF)) + len(body).to_bytes(2, "big") + body + b"\xef"


def encode_custom_read(ctype: int, sn: int) -> bytes:
    return pack_rcsp(0xFF, bytes((0xFE, 0x01, ctype & 0xFF)), sn)


def encode_anc(mode: int, scene: int, level: int, sn: int) -> bytes:
    if mode == 3 and scene == 1 and level == 0:
        scene = 2
    return pack_rcsp(0xFF, bytes((23, 3, mode & 0xFF, scene & 0xFF, level & 0xFF)), sn)


def encode_gaming(enabled: bool, sn: int) -> bytes:
    return pack_rcsp(0xC0, bytes((2, 5, 2 if enabled else 1)), sn)


def encode_hw_balance(value: int, sn: int) -> bytes:
    return pack_rcsp(0xC0, bytes((2, 12, max(0, min(100, int(value))))), sn)


def encode_sleep_timer(minutes: int, sn: int) -> bytes:
    m = max(1, min(SLEEP_OFF, int(minutes)))
    return pack_rcsp(0xFF, bytes((20, 4, m & 0xFF, (m >> 8) & 0xFF, 0, 0)), sn)


def encode_key_map(key_num: int, action: int, fn: int, sn: int) -> bytes:
    dev_fn = 127 if fn == 0 else fn
    return pack_rcsp(0xC0, bytes((4, 2, key_num & 0xFF, action & 0xFF, dev_fn & 0xFF)), sn)


def encode_hw_eq(gains: list[float], master: float = 0.0, mode: int = 126, sn: int = 1) -> bytes:
    if len(gains) != 10:
        raise ValueError("Need 10 EQ bands")
    buf = bytearray((32, 63, mode & 0xFF))
    buf.extend(pack("<h", round(max(-12.0, min(12.0, master)) * 100)))
    for freq, gain, q in zip(HW_EQ_FREQS, gains, HW_EQ_Q, strict=True):
        g = max(-8.0, min(8.0, float(gain)))
        buf.extend(pack("<Hhh", freq, round(g * 100), round(q * 100)))
    return pack_rcsp(0xFF, bytes(buf), sn)


def find_anc_key(mode: int, scene: int) -> str:
    if mode == 2:
        return "off"
    if mode == 3:
        return "transparency"
    for m in ANC_MODES:
        if m.mode == mode and m.scene == scene:
            return m.key
    return "adaptive" if mode == 1 else "off"


def parse_adv_payload(state: BleState, payload: bytes) -> bool:
    """Apply an RCSP 0xC1 ADV TLV payload into state; returns True if changed."""
    ptr = 0
    changed = False
    while ptr + 2 <= len(payload):
        ln = payload[ptr]
        if ln < 2 or ptr + 1 + ln > len(payload):
            break
        typ = payload[ptr + 1]
        val = payload[ptr + 2 : ptr + 1 + ln]
        ptr += ln + 1
        if typ == 0 and val:
            state.battery = val[0] & 0x7F
            state.charging = bool(val[0] & 0x80)
            changed = True
        elif typ == 1:
            state.name = val.rstrip(b"\0").decode("utf-8", "replace")
            changed = True
        elif typ == 2:
            km = {}
            for k in range(0, len(val) - 2, 3):
                fn = val[k + 2]
                if fn != 0x80:
                    km[(val[k], val[k + 1])] = 0 if fn == 127 else fn
            if km:
                state.key_map = km
                changed = True
        elif typ == 5 and val:
            state.gaming_mode = (val[0] == 2)
            changed = True
        elif typ == 9:
            state.firmware = val.rstrip(b"\0").decode("utf-8", "replace")
            changed = True
        elif typ == 12 and val:
            state.hw_balance = val[0]
            changed = True
    return changed


def apply_rcsp_frame(state: BleState, opcode: int, status: int | None, payload: bytes) -> bool:
    """Apply a decoded RCSP frame into state; returns True if state changed."""
    if status is not None and status != 0:
        return False
    if opcode == 0xC1:
        return parse_adv_payload(state, payload)
    if opcode == 0xFF and len(payload) >= 2:
        ctype, clen = payload[0], payload[1]
        data = payload[2 : 2 + clen]
        if ctype == 23 and len(data) >= 3:
            state.anc_mode_raw, state.anc_scene_raw = data[0], data[1]
            state.anc_key = find_anc_key(data[0], data[1])
            if ANC_BY_KEY[state.anc_key].has_levels:
                state.anc_level = max(0, min(2, data[2]))
            return True
        if ctype == 32 and len(data) >= 9 and (len(data) - 3) % 6 == 0:
            state.eq_mode = data[0]
            state.eq_master = unpack_from("<h", data, 1)[0] / 100.0
            gains = [unpack_from("<h", data, off + 2)[0] / 100.0 for off in range(3, len(data), 6)]
            if len(gains) == 10:
                state.eq_gains = [max(-8.0, min(8.0, g)) for g in gains]
                return True
        if ctype == 20 and len(data) >= 4:
            state.sleep_minutes = unpack_from("<H", data, 0)[0]
            state.sleep_remaining = unpack_from("<H", data, 2)[0]
            return True
    return False


class RcspStreamParser:
    """Reassembles split/coalesced BLE notifications into complete RCSP frames."""

    def __init__(self) -> None:
        self._buf = bytearray()

    def reset(self) -> None:
        self._buf.clear()

    def push(self, chunk: bytes) -> list[tuple[int, int, int | None, int, bytes]]:
        self._buf.extend(chunk)
        out = []
        while True:
            idx = self._buf.find(b"\xfe\xdc\xba")
            if idx < 0:
                if len(self._buf) > 2:
                    del self._buf[:-2]
                break
            if idx > 0:
                del self._buf[:idx]
            if len(self._buf) < 7:
                break
            length = (self._buf[5] << 8) | self._buf[6]
            if length > 4096:
                del self._buf[:1]
                continue
            total = 8 + length
            if len(self._buf) < total:
                break
            if self._buf[total - 1] != 0xEF:
                del self._buf[:1]
                continue
            pkt = bytes(self._buf[:total])
            del self._buf[:total]
            flags = pkt[3]
            opcode = pkt[4]
            is_cmd = bool(flags & 0x80)
            hdr = 1 if is_cmd else 2
            if length < hdr:
                continue
            status = None if is_cmd else pkt[7]
            sn = pkt[7] if is_cmd else pkt[8]
            payload = pkt[7 + hdr : total - 1]
            out.append((flags, opcode, status, sn, payload))
        return out
