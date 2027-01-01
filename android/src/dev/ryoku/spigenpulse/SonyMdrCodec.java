package dev.ryoku.spigenpulse;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Pure-Java Sony Tandem MDR v1/v2 protocol codec for Sound Connect headphones.
 * Supports WH-1000XM6/XM5/XM4/XM3/XM2, WF-1000XM5/XM4/XM3, LinkBuds, ULT WEAR,
 * WH-CH720N/CH520, WF-C700N/C510/C500, MDR-1000X, WI-1000XM2, etc.
 * Developed by Asmit Upadhyay.
 */
public final class SonyMdrCodec {
    public static final UUID MDR_V2_UUID = UUID.fromString("956c7b26-d49a-4ba8-b03f-b17d393cb6e2");
    public static final UUID MDR_V1_UUID = UUID.fromString("96cc203e-5068-46ad-b32d-e316f5e069ba");

    public static final int START_MARKER = 0x3E;
    public static final int END_MARKER = 0x3C;
    public static final int ESCAPE_MARKER = 0x3D;

    public static final int DT_ACK = 0x01;
    public static final int DT_DATA_MDR = 0x0C;
    public static final int DT_DATA_MDR_NO2 = 0x0E;

    public static final int CMD_CONNECT_GET_PROTOCOL_INFO = 0x00;
    public static final int CMD_CONNECT_GET_DEVICE_INFO = 0x04;
    public static final int CMD_CONNECT_RET_DEVICE_INFO = 0x05;

    public static final int CMD_COMMON_GET_STATUS = 0x12;
    public static final int CMD_COMMON_RET_STATUS = 0x13;
    public static final int CMD_COMMON_NTFY_STATUS = 0x15;

    public static final int CMD_POWER_GET_STATUS = 0x22;
    public static final int CMD_POWER_RET_STATUS = 0x23;
    public static final int CMD_POWER_SET_STATUS = 0x24;
    public static final int CMD_POWER_NTFY_STATUS = 0x25;
    public static final int CMD_POWER_GET_PARAM = 0x26;
    public static final int CMD_POWER_RET_PARAM = 0x27;
    public static final int CMD_POWER_SET_PARAM = 0x28;
    public static final int CMD_POWER_NTFY_PARAM = 0x29;

    public static final int CMD_V1_GET_BATTERY = 0x10;
    public static final int CMD_V1_RET_BATTERY = 0x11;
    public static final int CMD_V1_NTFY_BATTERY = 0x13;
    public static final int CMD_V1_POWER_OFF = 0x22;

    public static final int CMD_EQEBB_GET_PARAM = 0x56;
    public static final int CMD_EQEBB_RET_PARAM = 0x57;
    public static final int CMD_EQEBB_SET_PARAM = 0x58;
    public static final int CMD_EQEBB_NTFY_PARAM = 0x59;

    public static final int CMD_NCASM_GET_PARAM = 0x66;
    public static final int CMD_NCASM_RET_PARAM = 0x67;
    public static final int CMD_NCASM_SET_PARAM = 0x68;
    public static final int CMD_NCASM_NTFY_PARAM = 0x69;

    public static final int CMD_AUDIO_GET_PARAM = 0xE6;
    public static final int CMD_AUDIO_RET_PARAM = 0xE7;
    public static final int CMD_AUDIO_SET_PARAM = 0xE8;
    public static final int CMD_AUDIO_NTFY_PARAM = 0xE9;

    public static final int CMD_SYSTEM_GET_PARAM = 0xF6;
    public static final int CMD_SYSTEM_RET_PARAM = 0xF7;
    public static final int CMD_SYSTEM_SET_PARAM = 0xF8;
    public static final int CMD_SYSTEM_NTFY_PARAM = 0xF9;

    public static final int CMD_T2_VG_GET_PARAM = 0x46;
    public static final int CMD_T2_VG_RET_PARAM = 0x47;
    public static final int CMD_T2_VG_SET_PARAM = 0x48;
    public static final int CMD_T2_VG_NTFY_PARAM = 0x49;

    public static final int DEV_INFO_MODEL_NAME = 0x01;
    public static final int DEV_INFO_FW_VERSION = 0x02;

    public static final int COMMON_INQ_AUDIO_CODEC = 0x02;
    public static final int POWER_INQ_BATTERY = 0x00;
    public static final int POWER_INQ_LR_BATTERY = 0x01;
    public static final int POWER_INQ_CRADLE = 0x02;
    public static final int POWER_INQ_POWER_OFF = 0x03;
    public static final int POWER_INQ_AUTO_POWER_OFF = 0x04;
    public static final int POWER_INQ_BATTERY_THRESH = 0x08;
    public static final int POWER_INQ_LR_THRESH = 0x09;
    public static final int POWER_INQ_CRADLE_THRESH = 0x0A;

    public static final int EQ_INQ_PRESET = 0x00;
    public static final int EQ_INQ_EBB = 0x01;

    public static final int NCASM_INQ_NC_ON_OFF = 0x01;
    public static final int NCASM_INQ_NC_ASM_ON_OFF = 0x11;
    public static final int NCASM_INQ_NC_ON_OFF_ASM_SEAMLESS = 0x13;
    public static final int NCASM_INQ_NC_MODE_ASM_SEAMLESS = 0x14;
    public static final int NCASM_INQ_DUAL_ASM_SEAMLESS = 0x17;
    public static final int NCASM_INQ_ASM_ON_OFF = 0x21;

    public static final int AUDIO_INQ_CONNECTION_MODE = 0x00;
    public static final int AUDIO_INQ_UPSCALING = 0x01;
    public static final int AUDIO_INQ_CONN_MODE_LDAC = 0x02;

    public static final int SYS_INQ_SMART_TALKING_1 = 0x02;
    public static final int SYS_INQ_WEARING_DETECTION = 0x06;
    public static final int SYS_INQ_SMART_TALKING_2 = 0x0C;

    public static final int VG_INQ_ON_OFF = 0x03;

    public static final int[] EQ_PRESET_IDS = {0x00, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0xA0, 0xA1, 0xA2};
    public static final String[] EQ_PRESET_NAMES = {
            "Off", "Bright", "Excited", "Mellow", "Relaxed", "Vocal", "Treble", "Bass", "Speech", "Custom", "Manual 1", "Manual 2"
    };

    public static final int[] AUTO_OFF_MINS = {0, 5, 15, 30, 60, 180};
    public static final String[] AUTO_OFF_LABELS = {"Off", "5m", "15m", "30m", "60m", "180m"};

    public static final String[] HERO_KEYS = {
            "wh_1000xm6", "wh_1000xm5", "wh_1000xm4", "ult_wear",
            "wh_ch720n", "wh_ch520", "wh_xb910n",
            "wf_1000xm5", "wf_1000xm4", "wf_c700n",
            "linkbuds_open", "linkbuds_s", "wi_1000xm2",
            "inzone_h", "inzone_buds"
    };
    public static final String[] HERO_NAMES = {
            "WH-1000XM6", "WH-1000XM5", "WH-1000XM4", "ULT WEAR",
            "WH-CH720N", "WH-CH520", "WH-XB910N",
            "WF-1000XM5", "WF-1000XM4", "WF-C700N",
            "LinkBuds Open", "LinkBuds S", "WI-1000XM2",
            "INZONE H9", "INZONE Buds"
    };

    public static String heroDisplayName(String key) {
        if ("spigen_p10".equals(key)) return "SA-HP P10";
        for (int i = 0; i < HERO_KEYS.length; i++) {
            if (HERO_KEYS[i].equals(key)) return HERO_NAMES[i];
        }
        return "WH-1000XM5";
    }

    public static String matchHeroKey(String name, String fallback) {
        String raw = name == null ? "" : name.trim().toLowerCase(Locale.US);
        if (raw.startsWith("le_")) raw = raw.substring(3);
        if (raw.contains("sa-hp") || raw.contains("spigen") || raw.contains("p10")) return "spigen_p10";
        if (raw.contains("wh-1000xm6") || raw.contains("xm6")) return "wh_1000xm6";
        if (raw.contains("wh-1000xm5")) return "wh_1000xm5";
        if (raw.contains("wh-1000xm4") || raw.contains("wh-1000xm3") || raw.contains("wh-1000xm2") || raw.contains("mdr-1000x")) return "wh_1000xm4";
        if (raw.contains("ult wear") || raw.contains("ult900")) return "ult_wear";
        if (raw.contains("wh-ch520") || raw.contains("wh-ch510") || raw.contains("wh-ch500")) return "wh_ch520";
        if (raw.contains("wh-ch720") || raw.contains("wh-ch710") || raw.contains("wh-ch700")) return "wh_ch720n";
        if (raw.contains("wh-xb")) return "wh_xb910n";
        if (raw.contains("wf-1000xm5")) return "wf_1000xm5";
        if (raw.contains("wf-1000xm4") || raw.contains("wf-1000xm3") || raw.contains("wf-1000x")) return "wf_1000xm4";
        if (raw.contains("wf-c")) return "wf_c700n";
        if (raw.contains("linkbuds open") || raw.contains("wf-l9")) return "linkbuds_open";
        if (raw.contains("linkbuds s") || raw.contains("linkbuds fit") || raw.contains("wf-ls")) return "linkbuds_s";
        if (raw.contains("linkbuds")) return "linkbuds_open";
        if (raw.contains("wi-")) return "wi_1000xm2";
        if (raw.contains("inzone buds")) return "inzone_buds";
        if (raw.contains("inzone")) return "inzone_h";
        return fallback != null && !fallback.isEmpty() ? fallback : "wh_1000xm5";
    }

    public static boolean isSonyName(String name) {
        if (name == null || name.isEmpty()) return false;
        String low = name.trim().toLowerCase(Locale.US);
        return low.startsWith("wh-") || low.startsWith("wf-") || low.startsWith("wi-")
                || low.startsWith("mdr-") || low.startsWith("ult wear")
                || low.startsWith("linkbuds") || low.startsWith("inzone")
                || low.startsWith("sony ") || low.startsWith("le_wh-") || low.startsWith("le_wf-");
    }

    public static final class SonyState {
        public boolean connected = false;
        public boolean connecting = false;
        public String statusText = "No Sony headphones connected";
        public String mac = "";
        public String name = "";
        public String firmware = "";
        public String protocolVersion = "v2";
        public int battery = -1;
        public boolean batteryCharging = false;
        public int batteryLeft = -1;
        public boolean leftCharging = false;
        public int batteryRight = -1;
        public boolean rightCharging = false;
        public int batteryCase = -1;
        public boolean caseCharging = false;
        public String ancMode = "off"; // off | nc | asm
        public int asmLevel = 10;
        public boolean asmVoice = false;
        public int ncAsmType = NCASM_INQ_DUAL_ASM_SEAMLESS;
        public int eqPresetId = 0x00;
        public int clearBass = 0;
        public int connectionMode = 0;
        public String audioCodec = "";
        public boolean dseeEnabled = false;
        public boolean speakToChat = false;
        public int speakToChatType = SYS_INQ_SMART_TALKING_1;
        public boolean wearingDetection = false;
        public int autoPowerOff = 0;
        public boolean voiceGuidance = true;
        public List<String> log = new ArrayList<>();

        public SonyState copy() {
            SonyState s = new SonyState();
            s.connected = connected;
            s.connecting = connecting;
            s.statusText = statusText;
            s.mac = mac;
            s.name = name;
            s.firmware = firmware;
            s.protocolVersion = protocolVersion;
            s.battery = battery;
            s.batteryCharging = batteryCharging;
            s.batteryLeft = batteryLeft;
            s.leftCharging = leftCharging;
            s.batteryRight = batteryRight;
            s.rightCharging = rightCharging;
            s.batteryCase = batteryCase;
            s.caseCharging = caseCharging;
            s.ancMode = ancMode;
            s.asmLevel = asmLevel;
            s.asmVoice = asmVoice;
            s.ncAsmType = ncAsmType;
            s.eqPresetId = eqPresetId;
            s.clearBass = clearBass;
            s.connectionMode = connectionMode;
            s.audioCodec = audioCodec;
            s.dseeEnabled = dseeEnabled;
            s.speakToChat = speakToChat;
            s.speakToChatType = speakToChatType;
            s.wearingDetection = wearingDetection;
            s.autoPowerOff = autoPowerOff;
            s.voiceGuidance = voiceGuidance;
            s.log = new ArrayList<>(log);
            return s;
        }
    }

    public static final class Frame {
        public final int dataType;
        public final int seqNo;
        public final byte[] payload;

        public Frame(int dataType, int seqNo, byte[] payload) {
            this.dataType = dataType;
            this.seqNo = seqNo;
            this.payload = payload;
        }
    }

    public static byte[] packFrame(int dataType, int seqNo, byte[] payload) {
        int plen = payload.length;
        byte[] body = new byte[6 + plen];
        body[0] = (byte) (dataType & 0xFF);
        body[1] = (byte) (seqNo & 0xFF);
        body[2] = (byte) ((plen >>> 24) & 0xFF);
        body[3] = (byte) ((plen >>> 16) & 0xFF);
        body[4] = (byte) ((plen >>> 8) & 0xFF);
        body[5] = (byte) (plen & 0xFF);
        System.arraycopy(payload, 0, body, 6, plen);
        int sum = 0;
        for (byte b : body) sum = (sum + (b & 0xFF)) & 0xFF;

        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 8);
        out.write(START_MARKER);
        for (byte b : body) writeEscaped(out, b & 0xFF);
        writeEscaped(out, sum);
        out.write(END_MARKER);
        return out.toByteArray();
    }

    private static void writeEscaped(ByteArrayOutputStream out, int v) {
        if (v == START_MARKER) {
            out.write(ESCAPE_MARKER);
            out.write(0x2E);
        } else if (v == END_MARKER) {
            out.write(ESCAPE_MARKER);
            out.write(0x2C);
        } else if (v == ESCAPE_MARKER) {
            out.write(ESCAPE_MARKER);
            out.write(0x2D);
        } else {
            out.write(v);
        }
    }

    public static byte[] packAck(int nextSeq) {
        return packFrame(DT_ACK, nextSeq & 1, new byte[0]);
    }

    public static final class StreamDecoder {
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private boolean inFrame = false;

        public void reset() {
            buf.reset();
            inFrame = false;
        }

        public List<Frame> feed(byte[] chunk, int len) {
            List<Frame> out = new ArrayList<>();
            for (int i = 0; i < len; i++) {
                int b = chunk[i] & 0xFF;
                if (b == START_MARKER) {
                    buf.reset();
                    inFrame = true;
                    continue;
                }
                if (!inFrame) continue;
                if (b == END_MARKER) {
                    inFrame = false;
                    Frame f = decodeInner(buf.toByteArray());
                    buf.reset();
                    if (f != null) out.add(f);
                    continue;
                }
                buf.write(b);
                if (buf.size() > 16384) {
                    buf.reset();
                    inFrame = false;
                }
            }
            return out;
        }

        private static Frame decodeInner(byte[] raw) {
            ByteArrayOutputStream innerOut = new ByteArrayOutputStream(raw.length);
            for (int i = 0; i < raw.length; i++) {
                int b = raw[i] & 0xFF;
                if (b == ESCAPE_MARKER) {
                    if (++i >= raw.length) return null;
                    int e = raw[i] & 0xFF;
                    if (e == 0x2E) innerOut.write(START_MARKER);
                    else if (e == 0x2C) innerOut.write(END_MARKER);
                    else if (e == 0x2D) innerOut.write(ESCAPE_MARKER);
                    else return null;
                } else {
                    innerOut.write(b);
                }
            }
            byte[] inner = innerOut.toByteArray();
            if (inner.length < 7) return null;
            int sum = 0;
            for (int i = 0; i < inner.length - 1; i++) sum = (sum + (inner[i] & 0xFF)) & 0xFF;
            if (sum != (inner[inner.length - 1] & 0xFF)) return null;
            int dt = inner[0] & 0xFF;
            int seq = inner[1] & 0xFF;
            int plen = ((inner[2] & 0xFF) << 24) | ((inner[3] & 0xFF) << 16)
                    | ((inner[4] & 0xFF) << 8) | (inner[5] & 0xFF);
            if (plen != inner.length - 7) return null;
            return new Frame(dt, seq, Arrays.copyOfRange(inner, 6, 6 + plen));
        }
    }

    public static boolean applyFrame(SonyState st, Frame f) {
        byte[] p = f.payload;
        if (p == null || p.length == 0) return false;
        int cmd = p[0] & 0xFF;

        if (f.dataType == DT_DATA_MDR_NO2) {
            if ((cmd == CMD_T2_VG_RET_PARAM || cmd == CMD_T2_VG_NTFY_PARAM) && p.length >= 3) {
                int inq = p[1] & 0xFF;
                if (inq == VG_INQ_ON_OFF || inq == 0x02 || inq == 0x01) {
                    st.voiceGuidance = (p[2] & 0xFF) == 0x01;
                    return true;
                }
            }
            return false;
        }
        if (f.dataType != DT_DATA_MDR) return false;

        if (cmd == CMD_CONNECT_RET_DEVICE_INFO && p.length >= 3) {
            int infoType = p[1] & 0xFF;
            int slen = p[2] & 0xFF;
            if (p.length >= 3 + slen) {
                String val = new String(p, 3, slen, StandardCharsets.UTF_8).trim();
                if (infoType == DEV_INFO_MODEL_NAME && !val.isEmpty()) {
                    st.name = val;
                    return true;
                }
                if (infoType == DEV_INFO_FW_VERSION && !val.isEmpty()) {
                    st.firmware = val;
                    return true;
                }
            }
            return false;
        }
        if ((cmd == CMD_COMMON_RET_STATUS || cmd == CMD_COMMON_NTFY_STATUS) && p.length >= 3) {
            if ((p[1] & 0xFF) == COMMON_INQ_AUDIO_CODEC) {
                st.audioCodec = codecName(p[2] & 0xFF);
                return true;
            }
            return false;
        }
        if ("v1".equals(st.protocolVersion) && (cmd == CMD_V1_RET_BATTERY || cmd == CMD_V1_NTFY_BATTERY) && p.length >= 3) {
            int inq = p[1] & 0xFF;
            if (inq == POWER_INQ_BATTERY && p.length >= 4) {
                st.battery = clamp(p[2] & 0xFF, 0, 100);
                st.batteryCharging = (p[3] & 0xFF) == 0x01;
                return true;
            }
            if (inq == POWER_INQ_LR_BATTERY && p.length >= 6) {
                st.batteryLeft = clamp(p[2] & 0xFF, 0, 100);
                st.leftCharging = (p[3] & 0xFF) == 0x01;
                st.batteryRight = clamp(p[4] & 0xFF, 0, 100);
                st.rightCharging = (p[5] & 0xFF) == 0x01;
                st.battery = Math.min(st.batteryLeft, st.batteryRight);
                return true;
            }
        }
        if ((cmd == CMD_POWER_RET_STATUS || cmd == CMD_POWER_NTFY_STATUS) && p.length >= 4) {
            int inq = p[1] & 0xFF;
            if (inq == POWER_INQ_BATTERY || inq == POWER_INQ_BATTERY_THRESH) {
                st.battery = clamp(p[2] & 0xFF, 0, 100);
                st.batteryCharging = (p[3] & 0xFF) == 0x01;
                return true;
            }
            if ((inq == POWER_INQ_LR_BATTERY || inq == POWER_INQ_LR_THRESH) && p.length >= 6) {
                st.batteryLeft = clamp(p[2] & 0xFF, 0, 100);
                st.leftCharging = (p[3] & 0xFF) == 0x01;
                st.batteryRight = clamp(p[4] & 0xFF, 0, 100);
                st.rightCharging = (p[5] & 0xFF) == 0x01;
                st.battery = Math.min(st.batteryLeft, st.batteryRight);
                st.batteryCharging = st.leftCharging || st.rightCharging;
                return true;
            }
            if (inq == POWER_INQ_CRADLE || inq == POWER_INQ_CRADLE_THRESH) {
                st.batteryCase = clamp(p[2] & 0xFF, 0, 100);
                st.caseCharging = (p[3] & 0xFF) == 0x01;
                return true;
            }
        }
        if ((cmd == CMD_POWER_RET_PARAM || cmd == CMD_POWER_NTFY_PARAM) && p.length >= 3) {
            if ((p[1] & 0xFF) == POWER_INQ_AUTO_POWER_OFF) {
                st.autoPowerOff = autoOffCodeToMin(p[2] & 0xFF);
                return true;
            }
        }
        if ((cmd == CMD_NCASM_RET_PARAM || cmd == CMD_NCASM_NTFY_PARAM) && p.length >= 4) {
            int inq = p[1] & 0xFF;
            st.ncAsmType = inq;
            if (p.length >= 6) {
                int totalOn = (p.length == 6 ? p[2] : p[3]) & 0xFF;
                int modeB = (p.length == 6 ? p[3] : p[4]) & 0xFF;
                int voiceB = (p.length == 6 ? p[4] : p[5]) & 0xFF;
                int lvlB = (p.length == 6 ? p[5] : (p.length >= 7 ? p[6] : 0)) & 0xFF;
                if (totalOn == 0) st.ancMode = "off";
                else if (modeB == 0) st.ancMode = "nc";
                else {
                    st.ancMode = "asm";
                    st.asmVoice = voiceB == 1;
                    st.asmLevel = clamp(lvlB, 0, 20);
                }
                return true;
            }
            st.ancMode = (p[3] & 0xFF) == 1 ? (inq == NCASM_INQ_ASM_ON_OFF ? "asm" : "nc") : "off";
            return true;
        }
        if ((cmd == CMD_EQEBB_RET_PARAM || cmd == CMD_EQEBB_NTFY_PARAM) && p.length >= 3) {
            int inq = p[1] & 0xFF;
            if (inq == EQ_INQ_PRESET) {
                st.eqPresetId = p[2] & 0xFF;
                return true;
            }
            if (inq == EQ_INQ_EBB) {
                st.clearBass = clamp(p[2], -10, 10);
                return true;
            }
        }
        if ((cmd == CMD_AUDIO_RET_PARAM || cmd == CMD_AUDIO_NTFY_PARAM) && p.length >= 3) {
            int inq = p[1] & 0xFF;
            if (inq == AUDIO_INQ_CONNECTION_MODE || inq == AUDIO_INQ_CONN_MODE_LDAC) {
                st.connectionMode = clamp(p[2] & 0xFF, 0, 2);
                return true;
            }
            if (inq == AUDIO_INQ_UPSCALING) {
                st.dseeEnabled = (p[2] & 0xFF) == 1;
                return true;
            }
        }
        if ((cmd == CMD_SYSTEM_RET_PARAM || cmd == CMD_SYSTEM_NTFY_PARAM) && p.length >= 3) {
            int inq = p[1] & 0xFF;
            if (inq == SYS_INQ_SMART_TALKING_1 || inq == SYS_INQ_SMART_TALKING_2) {
                st.speakToChatType = inq;
                st.speakToChat = (p[2] & 0xFF) == 1;
                return true;
            }
            if (inq == SYS_INQ_WEARING_DETECTION) {
                st.wearingDetection = (p[2] & 0xFF) == 1;
                return true;
            }
        }
        return false;
    }

    public static byte[] buildSetNcAsm(String mode, int asmLevel, boolean asmVoice, int inqType) {
        int lvl = clamp(asmLevel, 0, 20);
        if ("nc".equals(mode)) {
            return new byte[]{(byte) CMD_NCASM_SET_PARAM, (byte) inqType, 1, 1, 0, 0, 0};
        }
        if ("asm".equals(mode)) {
            int eff = lvl > 0 ? lvl : 10;
            return new byte[]{(byte) CMD_NCASM_SET_PARAM, (byte) inqType, 1, 1, 1, (byte) (asmVoice ? 1 : 0), (byte) eff};
        }
        return new byte[]{(byte) CMD_NCASM_SET_PARAM, (byte) inqType, 1, 0, 0, 0, 0};
    }

    public static int autoOffMinToCode(int minutes) {
        switch (minutes) {
            case 5: return 0x00;
            case 15: return 0x04;
            case 30: return 0x01;
            case 60: return 0x02;
            case 180: return 0x03;
            default: return 0x11;
        }
    }

    public static int autoOffCodeToMin(int code) {
        switch (code) {
            case 0x00: return 5;
            case 0x04: return 15;
            case 0x01: return 30;
            case 0x02: return 60;
            case 0x03: return 180;
            default: return 0;
        }
    }

    private static String codecName(int code) {
        switch (code) {
            case 0x01: return "SBC";
            case 0x02: return "AAC";
            case 0x10: return "LDAC";
            case 0x20: return "aptX";
            case 0x21: return "aptX HD";
            case 0x30: return "LC3";
            default: return "";
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private SonyMdrCodec() {}
}
