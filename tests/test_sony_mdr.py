"""Unit tests for the Sony Tandem MDR v1/v2 protocol codec (`sony_mdr.py`)."""
from __future__ import annotations

import unittest

import sony_mdr


class TestSonyMdrCodec(unittest.TestCase):
    def test_escape_roundtrip_all_markers(self) -> None:
        raw = bytes([0x00, 0x3C, 0x3D, 0x3E, 0x2C, 0x2D, 0x2E, 0xFF])
        esc = sony_mdr.escape_bytes(raw)
        self.assertNotIn(0x3C, esc)
        self.assertNotIn(0x3E, esc)
        self.assertEqual(sony_mdr.unescape_bytes(esc), raw)

    def test_pack_ack_matches_apk_constant(self) -> None:
        # Verified directly from Sony Sound Connect rm0/b.smali static ACK frame
        expected_seq0 = bytes([0x3E, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x3C])
        expected_seq1 = bytes([0x3E, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00, 0x02, 0x3C])
        self.assertEqual(sony_mdr.pack_ack(0), expected_seq0)
        self.assertEqual(sony_mdr.pack_ack(1), expected_seq1)

    def test_stream_decoder_split_and_coalesced(self) -> None:
        p1 = bytes([sony_mdr.CMD_CONNECT_RET_DEVICE_INFO, sony_mdr.DEV_INFO_MODEL_NAME, 8]) + b"WH-1000X"
        p2 = bytes([0x3E, 0x3C, 0x3D, 0xAA, 0x55])  # includes escaped framing bytes
        f1 = sony_mdr.pack_frame(sony_mdr.DT_DATA_MDR, 0, p1)
        f2 = sony_mdr.pack_frame(sony_mdr.DT_DATA_MDR_NO2, 1, p2)
        blob = b"\x00\xFF" + f1 + f2

        dec = sony_mdr.MdrStreamDecoder()
        got = []
        for i in range(0, len(blob), 3):
            got.extend(dec.feed(blob[i:i + 3]))
        self.assertEqual(len(got), 2)
        self.assertEqual(got[0].data_type, sony_mdr.DT_DATA_MDR)
        self.assertEqual(got[0].seq_no, 0)
        self.assertEqual(got[0].payload, p1)
        self.assertEqual(got[1].data_type, sony_mdr.DT_DATA_MDR_NO2)
        self.assertEqual(got[1].seq_no, 1)
        self.assertEqual(got[1].payload, p2)

    def test_apply_device_info_and_batteries(self) -> None:
        st = sony_mdr.SonyState()
        name_bytes = b"WH-1000XM5"
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 0,
            bytes([sony_mdr.CMD_CONNECT_RET_DEVICE_INFO, sony_mdr.DEV_INFO_MODEL_NAME, len(name_bytes)]) + name_bytes,
        ))
        fw_bytes = b"2.3.1"
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 1,
            bytes([sony_mdr.CMD_CONNECT_RET_DEVICE_INFO, sony_mdr.DEV_INFO_FW_VERSION, len(fw_bytes)]) + fw_bytes,
        ))
        self.assertEqual(st.name, "WH-1000XM5")
        self.assertEqual(st.firmware, "2.3.1")

        # TWS L/R/Case batteries
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 0,
            bytes([sony_mdr.CMD_POWER_RET_STATUS, sony_mdr.POWER_INQ_LR_BATTERY, 82, 0, 74, 1]),
        ))
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 1,
            bytes([sony_mdr.CMD_POWER_RET_STATUS, sony_mdr.POWER_INQ_CRADLE_BATTERY, 60, 0]),
        ))
        self.assertEqual(st.battery_left, 82)
        self.assertFalse(st.left_charging)
        self.assertEqual(st.battery_right, 74)
        self.assertTrue(st.right_charging)
        self.assertEqual(st.battery_case, 60)
        self.assertEqual(st.battery, 74)

    def test_apply_ncasm_eq_audio_system_and_vg(self) -> None:
        st = sony_mdr.SonyState()
        # Seamless ASM with Focus on Voice, level 14
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 0,
            bytes([sony_mdr.CMD_NCASM_RET_PARAM, sony_mdr.NCASM_INQ_DUAL_ASM_SEAMLESS, 0x01, 0x01, 0x01, 0x01, 14]),
        ))
        self.assertEqual(st.anc_mode, "asm")
        self.assertTrue(st.asm_voice)
        self.assertEqual(st.asm_level, 14)

        # EQ preset + 5 bands (encoded as gain + 10)
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 1,
            bytes([sony_mdr.CMD_EQEBB_RET_PARAM, sony_mdr.EQ_INQ_PRESET_EQ, 0xA0, 5, 13, 11, 10, 9, 12]),
        ))
        self.assertEqual(st.eq_preset_id, 0xA0)
        self.assertEqual(st.eq_bands, [3, 1, 0, -1, 2])

        # Clear Bass -4 (signed byte 0xFC)
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 0,
            bytes([sony_mdr.CMD_EQEBB_RET_PARAM, sony_mdr.EQ_INQ_EBB, 0xFC]),
        ))
        self.assertEqual(st.clear_bass, -4)
        self.assertTrue(st.has_clear_bass)

        # DSEE, Speak-to-Chat, Wearing Detection, Auto Power Off, Voice Guidance
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 0,
            bytes([sony_mdr.CMD_AUDIO_RET_PARAM, sony_mdr.AUDIO_INQ_UPSCALING, 0x01]),
        ))
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 0,
            bytes([sony_mdr.CMD_SYSTEM_RET_PARAM, sony_mdr.SYS_INQ_SMART_TALKING_1, 0x01]),
        ))
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 0,
            bytes([sony_mdr.CMD_SYSTEM_RET_PARAM, sony_mdr.SYS_INQ_WEARING_DETECTION, 0x01]),
        ))
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR, 0,
            bytes([sony_mdr.CMD_POWER_RET_PARAM, sony_mdr.POWER_INQ_AUTO_POWER_OFF, 0x02]),
        ))
        sony_mdr.apply_frame(st, sony_mdr.MdrFrame(
            sony_mdr.DT_DATA_MDR_NO2, 0,
            bytes([sony_mdr.CMD_T2_VG_RET_PARAM, sony_mdr.VG_INQ_ON_OFF, 0x00]),
        ))
        self.assertTrue(st.dsee_enabled)
        self.assertTrue(st.speak_to_chat)
        self.assertTrue(st.wearing_detection)
        self.assertEqual(st.auto_power_off, 60)
        self.assertFalse(st.voice_guidance)

    def test_sony_device_name_matching(self) -> None:
        for name in ("WH-1000XM5", "WH-1000XM4", "WF-1000XM5", "WF-C700N", "LinkBuds S", "ULT WEAR", "WH-CH720N", "MDR-1000X", "WI-1000XM2"):
            self.assertTrue(sony_mdr.is_sony_device_name(name), name)
        for name in ("SA-HP P10", "AirPods Pro", "Pixel Buds", ""):
            self.assertFalse(sony_mdr.is_sony_device_name(name), name)

    def test_model_hero_catalog_matching(self) -> None:
        self.assertEqual(sony_mdr.match_model_hero("WH-1000XM5").key, "wh_1000xm5")
        self.assertEqual(sony_mdr.match_model_hero("WH-1000XM6").key, "wh_1000xm6")
        self.assertEqual(sony_mdr.match_model_hero("LE_WF-1000XM4").key, "wf_1000xm4")
        self.assertEqual(sony_mdr.match_model_hero("WF-1000XM5").form_factor, "tws")
        self.assertEqual(sony_mdr.match_model_hero("LinkBuds Open").form_factor, "open_ring")
        self.assertEqual(sony_mdr.match_model_hero("LinkBuds S").key, "linkbuds_s")
        self.assertEqual(sony_mdr.match_model_hero("WI-1000XM2").form_factor, "neckband")
        self.assertEqual(sony_mdr.match_model_hero("INZONE H9").form_factor, "gaming")
        self.assertEqual(sony_mdr.match_model_hero("SA-HP P10").key, "spigen_p10")
        self.assertGreaterEqual(len(sony_mdr.SONY_MODEL_HEROES), 15)


if __name__ == "__main__":
    unittest.main()
