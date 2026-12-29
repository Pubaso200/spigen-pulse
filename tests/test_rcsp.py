"""Unit tests for the shared pure-Python JieLi RCSP codec & state engine."""
from __future__ import annotations

import pathlib
import struct
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))

import rcsp


class TestRcspCodec(unittest.TestCase):
    def test_pack_and_split_reassembly(self) -> None:
        pkt = rcsp.encode_anc(1, 2, 1, 7)
        parser = rcsp.RcspStreamParser()
        # Noise prefix + split across 3 chunks
        self.assertEqual(parser.push(b"\x00\x99" + pkt[:5]), [])
        self.assertEqual(parser.push(pkt[5:9]), [])
        frames = parser.push(pkt[9:])
        self.assertEqual(len(frames), 1)
        flags, opcode, status, sn, payload = frames[0]
        self.assertEqual(flags, 0xC0)
        self.assertEqual(opcode, 0xFF)
        self.assertIsNone(status)
        self.assertEqual(sn, 7)
        self.assertEqual(payload, bytes((23, 3, 1, 2, 1)))

    def test_reset_clears_partial_buffer(self) -> None:
        pkt = rcsp.encode_gaming(True, 3)
        parser = rcsp.RcspStreamParser()
        self.assertEqual(parser.push(pkt[:4]), [])
        parser.reset()
        self.assertEqual(parser.push(pkt[4:]), [])
        self.assertEqual(len(parser.push(pkt)), 1)

    def test_coalesced_frames(self) -> None:
        p1 = rcsp.encode_sleep_timer(30, 1)
        p2 = rcsp.encode_key_map(7, 1, 0, 2)  # 0 maps to 127 on wire
        parser = rcsp.RcspStreamParser()
        frames = parser.push(p1 + p2)
        self.assertEqual(len(frames), 2)
        self.assertEqual(frames[1][4][-1], 127)

    def test_transparency_zero_level_scene_fixup(self) -> None:
        pkt = rcsp.encode_anc(3, 1, 0, 4)
        self.assertEqual(pkt[8:13], bytes((23, 3, 3, 2, 0)))

    def test_eq_encoding_clamps_and_validates(self) -> None:
        with self.assertRaises(ValueError):
            rcsp.encode_hw_eq([0.0] * 9)
        pkt = rcsp.encode_hw_eq([20.0, -20.0] + [0.0] * 8, master=0.0, sn=5)
        payload = pkt[8:-1]
        self.assertEqual(payload[0], 32)
        self.assertEqual(payload[1], 63)
        g0 = struct.unpack_from("<h", payload, 5 + 2)[0]
        g1 = struct.unpack_from("<h", payload, 5 + 6 + 2)[0]
        self.assertEqual(g0, 800)
        self.assertEqual(g1, -800)

    def test_apply_adv_and_custom_frames(self) -> None:
        st = rcsp.BleState()
        # battery=82 | charging(0x80), firmware="JL00", gaming=on(2)
        adv = bytes((2, 0, 0x80 | 82, 5, 9)) + b"JL00" + bytes((2, 5, 2))
        self.assertTrue(rcsp.apply_rcsp_frame(st, 0xC1, 0, adv))
        self.assertEqual(st.battery, 82)
        self.assertTrue(st.charging)
        self.assertEqual(st.firmware, "JL00")
        self.assertTrue(st.gaming_mode)

        # ANC: deep (mode=1, scene=1, level=2)
        self.assertTrue(rcsp.apply_rcsp_frame(st, 0xFF, 0, bytes((23, 3, 1, 1, 2))))
        self.assertEqual(st.anc_key, "deep")
        self.assertEqual(st.anc_level, 2)

        # Sleep timer: 60m configured, 45m remaining
        slp = bytes((20, 4)) + struct.pack("<HH", 60, 45)
        self.assertTrue(rcsp.apply_rcsp_frame(st, 0xFF, 0, slp))
        self.assertEqual(st.sleep_minutes, 60)
        self.assertEqual(st.sleep_remaining, 45)

        # Clone isolation
        c = st.clone()
        c.eq_gains[0] = 5.0
        self.assertEqual(st.eq_gains[0], 0.0)


if __name__ == "__main__":
    unittest.main()
