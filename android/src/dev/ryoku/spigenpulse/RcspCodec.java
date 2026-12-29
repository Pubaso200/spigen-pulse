package dev.ryoku.spigenpulse;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure Java JieLi RCSP protocol codec & state models for Spigen Audio SA-HP P10.
 * Compatible with Android 7.0+ (API 24+) and matches the Linux/Windows rcsp.py core.
 * Developed by Asmit Upadhyay.
 */
public final class RcspCodec {
    public static final String APP_NAME = "Spigen Pulse";
    public static final String APP_VERSION = "1.0.0";
    public static final String APP_AUTHOR = "Asmit Upadhyay";
    public static final String P10_OUI = "84:AC:60";
    public static final int SLEEP_OFF = 0xFFFF;

    public static final int[] HW_EQ_FREQS = {60, 220, 500, 1000, 2000, 2500, 5000, 7500, 12000, 16000};
    public static final float[] HW_EQ_Q = {0.4f, 1.2f, 1.5f, 1.5f, 1.2f, 0.8f, 1.2f, 1.2f, 1.2f, 1.2f};
    public static final String[] HW_EQ_LABELS = {"60", "220", "500", "1k", "2k", "2.5k", "5k", "7.5k", "12k", "16k"};

    public static final String[] PRESET_NAMES = {
            "Flat", "Harman", "Bass", "Pop", "Rock", "Classical", "Vocal", "Gaming"
    };
    public static final float[][] PRESET_GAINS = {
            {0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
            {4, 2, 0, 0, 1, 3, 4, 2, 1, 0},
            {6, 4, 2, 0, -1, -2, -1, 0, 2, 3},
            {-1, 1, 2, 3, 2, 0, 1, 2, 3, 2},
            {4, 2, -1, -2, 0, 1, 2, 3, 4, 4},
            {3, 2, 1, 0, 0, 1, 2, 3, 2, 1},
            {-2, -1, 0, 2, 4, 4, 3, 1, 0, -1},
            {2, 0, -2, 1, 3, 4, 4, 3, 2, 3},
    };

    public static final class AncMode {
        public final String key;
        public final String title;
        public final String desc;
        public final int mode;
        public final int scene;
        public final boolean hasLevels;
        public final int fixedLevel;

        public AncMode(String key, String title, String desc, int mode, int scene, boolean hasLevels, int fixedLevel) {
            this.key = key;
            this.title = title;
            this.desc = desc;
            this.mode = mode;
            this.scene = scene;
            this.hasLevels = hasLevels;
            this.fixedLevel = fixedLevel;
        }
    }

    public static final AncMode[] ANC_MODES = {
            new AncMode("adaptive", "Adaptive", "Auto-tunes cancellation to your surroundings.", 1, 5, false, 0),
            new AncMode("deep", "Deep", "Max isolation (-43 dB) for flights & loud streets.", 1, 1, true, 0),
            new AncMode("commuting", "Commuting", "Targets low engine & rail rumble.", 1, 2, true, 0),
            new AncMode("indoor", "Indoor", "Gentle damping for cafés, rooms & office.", 1, 3, true, 0),
            new AncMode("anti_wind", "Anti-Wind", "Suppresses wind rush on outer mics.", 1, 4, false, 0),
            new AncMode("transparency", "Transparency", "Lets voices and surroundings pass through.", 3, 1, false, 4),
            new AncMode("off", "Off", "Passive seal only · longest battery life.", 2, 0, false, 0),
    };

    public static AncMode ancByKey(String key) {
        for (AncMode m : ANC_MODES) {
            if (m.key.equals(key)) return m;
        }
        return ANC_MODES[ANC_MODES.length - 1];
    }

    public static String findAncKey(int mode, int scene) {
        if (mode == 2) return "off";
        if (mode == 3) return "transparency";
        for (AncMode m : ANC_MODES) {
            if (m.mode == mode && m.scene == scene) return m.key;
        }
        return mode == 1 ? "adaptive" : "off";
    }

    public static final int[] KEY_FN_IDS = {1, 3, 2, 5, 6, 4, 7, 8, 0};
    public static final String[] KEY_FN_LABELS = {
            "Play / Pause", "Next Track", "Previous Track", "Volume Up",
            "Volume Down", "Voice Assistant", "Gaming Mode", "ANC Switch", "Disabled"
    };

    public static final class RemapRow {
        public final String badge;
        public final String label;
        public final String gesture;
        public final int keyNum;
        public final int action;
        public final int defaultFn;

        public RemapRow(String badge, String label, String gesture, int keyNum, int action, int defaultFn) {
            this.badge = badge;
            this.label = label;
            this.gesture = gesture;
            this.keyNum = keyNum;
            this.action = action;
            this.defaultFn = defaultFn;
        }
    }

    public static final RemapRow[] REMAP_ROWS = {
            new RemapRow("MFB", "Power / MFB", "Single Click", 7, 1, 1),
            new RemapRow("MFB", "Power / MFB", "Double Click", 7, 2, 3),
            new RemapRow("MFB", "Power / MFB", "Triple Click", 7, 3, 2),
            new RemapRow("+", "Volume Up", "Single Click", 5, 1, 5),
            new RemapRow("+", "Volume Up", "Long Press", 5, 5, 3),
            new RemapRow("−", "Volume Down", "Single Click", 3, 1, 6),
            new RemapRow("−", "Volume Down", "Long Press", 3, 5, 2),
    };

    public static final class BleState {
        public boolean connected = false;
        public boolean connecting = false;
        public String statusText = "Searching…";
        public String bleMac = "";
        public String writeUuid = "";
        public String notifyUuid = "";
        public String firmware = "";
        public String name = "SA-HP P10";
        public int battery = -1;
        public boolean charging = false;
        public String ancKey = "off";
        public int ancLevel = 2;
        public int ancModeRaw = 2;
        public int ancSceneRaw = 0;
        public boolean gamingMode = false;
        public int hwBalance = 50;
        public int sleepMinutes = SLEEP_OFF;
        public int sleepRemaining = 0;
        public float[] eqGains = new float[10];
        public float eqMaster = 0f;
        public int eqMode = 126;
        public Map<String, Integer> keyMap = new HashMap<>();
        public List<String> log = new ArrayList<>();

        public BleState cloneState() {
            BleState c = new BleState();
            c.connected = connected;
            c.connecting = connecting;
            c.statusText = statusText;
            c.bleMac = bleMac;
            c.writeUuid = writeUuid;
            c.notifyUuid = notifyUuid;
            c.firmware = firmware;
            c.name = name;
            c.battery = battery;
            c.charging = charging;
            c.ancKey = ancKey;
            c.ancLevel = ancLevel;
            c.ancModeRaw = ancModeRaw;
            c.ancSceneRaw = ancSceneRaw;
            c.gamingMode = gamingMode;
            c.hwBalance = hwBalance;
            c.sleepMinutes = sleepMinutes;
            c.sleepRemaining = sleepRemaining;
            c.eqGains = Arrays.copyOf(eqGains, eqGains.length);
            c.eqMaster = eqMaster;
            c.eqMode = eqMode;
            c.keyMap = new HashMap<>(keyMap);
            c.log = new ArrayList<>(log);
            return c;
        }
    }

    public static final class Frame {
        public final int flags;
        public final int opcode;
        public final int status; // -1 for command
        public final int sn;
        public final byte[] payload;

        public Frame(int flags, int opcode, int status, int sn, byte[] payload) {
            this.flags = flags;
            this.opcode = opcode;
            this.status = status;
            this.sn = sn;
            this.payload = payload;
        }
    }

    public static final class StreamParser {
        private byte[] buf = new byte[0];

        public void reset() {
            buf = new byte[0];
        }

        public List<Frame> push(byte[] chunk) {
            byte[] next = new byte[buf.length + chunk.length];
            System.arraycopy(buf, 0, next, 0, buf.length);
            System.arraycopy(chunk, 0, next, buf.length, chunk.length);
            buf = next;

            List<Frame> out = new ArrayList<>();
            while (true) {
                int idx = findHeader(buf);
                if (idx < 0) {
                    if (buf.length > 2) {
                        buf = Arrays.copyOfRange(buf, buf.length - 2, buf.length);
                    }
                    break;
                }
                if (idx > 0) {
                    buf = Arrays.copyOfRange(buf, idx, buf.length);
                }
                if (buf.length < 7) break;
                int len = ((buf[5] & 0xFF) << 8) | (buf[6] & 0xFF);
                if (len > 4096) {
                    buf = Arrays.copyOfRange(buf, 1, buf.length);
                    continue;
                }
                int total = 8 + len;
                if (buf.length < total) break;
                if ((buf[total - 1] & 0xFF) != 0xEF) {
                    buf = Arrays.copyOfRange(buf, 1, buf.length);
                    continue;
                }
                int flags = buf[3] & 0xFF;
                int opcode = buf[4] & 0xFF;
                boolean isCmd = (flags & 0x80) != 0;
                int hdr = isCmd ? 1 : 2;
                if (len >= hdr) {
                    int status = isCmd ? -1 : (buf[7] & 0xFF);
                    int sn = isCmd ? (buf[7] & 0xFF) : (buf[8] & 0xFF);
                    byte[] payload = Arrays.copyOfRange(buf, 7 + hdr, total - 1);
                    out.add(new Frame(flags, opcode, status, sn, payload));
                }
                buf = Arrays.copyOfRange(buf, total, buf.length);
            }
            return out;
        }

        private static int findHeader(byte[] a) {
            for (int i = 0; i <= a.length - 3; i++) {
                if ((a[i] & 0xFF) == 0xFE && (a[i + 1] & 0xFF) == 0xDC && (a[i + 2] & 0xFF) == 0xBA) {
                    return i;
                }
            }
            return -1;
        }
    }

    public static byte[] pack(int opcode, byte[] payload, int sn, boolean expectReply) {
        int bodyLen = 1 + payload.length;
        byte[] pkt = new byte[8 + bodyLen];
        pkt[0] = (byte) 0xFE;
        pkt[1] = (byte) 0xDC;
        pkt[2] = (byte) 0xBA;
        pkt[3] = (byte) (expectReply ? 0xC0 : 0x80);
        pkt[4] = (byte) (opcode & 0xFF);
        pkt[5] = (byte) ((bodyLen >> 8) & 0xFF);
        pkt[6] = (byte) (bodyLen & 0xFF);
        pkt[7] = (byte) (sn & 0xFF);
        System.arraycopy(payload, 0, pkt, 8, payload.length);
        pkt[pkt.length - 1] = (byte) 0xEF;
        return pkt;
    }

    public static byte[] encodeCustomRead(int ctype, int sn) {
        return pack(0xFF, new byte[]{(byte) 0xFE, 0x01, (byte) (ctype & 0xFF)}, sn, true);
    }

    public static byte[] encodeAnc(int mode, int scene, int level, int sn) {
        if (mode == 3 && scene == 1 && level == 0) scene = 2;
        return pack(0xFF, new byte[]{23, 3, (byte) mode, (byte) scene, (byte) level}, sn, true);
    }

    public static byte[] encodeGaming(boolean enabled, int sn) {
        return pack(0xC0, new byte[]{2, 5, (byte) (enabled ? 2 : 1)}, sn, true);
    }

    public static byte[] encodeSleepTimer(int minutes, int sn) {
        int m = Math.max(1, Math.min(SLEEP_OFF, minutes));
        return pack(0xFF, new byte[]{20, 4, (byte) (m & 0xFF), (byte) ((m >> 8) & 0xFF), 0, 0}, sn, true);
    }

    public static byte[] encodeKeyMap(int keyNum, int action, int fn, int sn) {
        int devFn = fn == 0 ? 127 : fn;
        return pack(0xC0, new byte[]{4, 2, (byte) keyNum, (byte) action, (byte) devFn}, sn, true);
    }

    public static byte[] encodeHwEq(float[] gains, float master, int mode, int sn) {
        ByteBuffer bb = ByteBuffer.allocate(3 + 2 + 10 * 6).order(ByteOrder.LITTLE_ENDIAN);
        bb.put((byte) 32);
        bb.put((byte) 63);
        bb.put((byte) (mode & 0xFF));
        float mClamped = Math.max(-12f, Math.min(12f, master));
        bb.putShort((short) Math.round(mClamped * 100f));
        for (int i = 0; i < 10; i++) {
            float g = Math.max(-8f, Math.min(8f, gains[i]));
            bb.putShort((short) HW_EQ_FREQS[i]);
            bb.putShort((short) Math.round(g * 100f));
            bb.putShort((short) Math.round(HW_EQ_Q[i] * 100f));
        }
        return pack(0xFF, bb.array(), sn, true);
    }

    public static boolean applyFrame(BleState state, Frame f) {
        if (f.status >= 0 && f.status != 0) return false;
        byte[] p = f.payload;
        if (f.opcode == 0xC1) {
            return parseAdv(state, p);
        }
        if (f.opcode == 0xFF && p.length >= 2) {
            int ctype = p[0] & 0xFF;
            int clen = p[1] & 0xFF;
            if (2 + clen > p.length) return false;
            byte[] data = Arrays.copyOfRange(p, 2, 2 + clen);
            if (ctype == 23 && data.length >= 3) {
                state.ancModeRaw = data[0] & 0xFF;
                state.ancSceneRaw = data[1] & 0xFF;
                state.ancKey = findAncKey(state.ancModeRaw, state.ancSceneRaw);
                if (ancByKey(state.ancKey).hasLevels) {
                    state.ancLevel = Math.max(0, Math.min(2, data[2] & 0xFF));
                }
                return true;
            }
            if (ctype == 32 && data.length >= 9 && (data.length - 3) % 6 == 0) {
                ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                state.eqMode = bb.get() & 0xFF;
                state.eqMaster = bb.getShort() / 100f;
                int count = (data.length - 3) / 6;
                if (count == 10) {
                    for (int i = 0; i < 10; i++) {
                        bb.getShort(); // freq
                        float g = bb.getShort() / 100f;
                        bb.getShort(); // q
                        state.eqGains[i] = Math.max(-8f, Math.min(8f, g));
                    }
                    return true;
                }
            }
            if (ctype == 20 && data.length >= 4) {
                ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                state.sleepMinutes = bb.getShort() & 0xFFFF;
                state.sleepRemaining = bb.getShort() & 0xFFFF;
                return true;
            }
        }
        return false;
    }

    private static boolean parseAdv(BleState state, byte[] payload) {
        int ptr = 0;
        boolean changed = false;
        while (ptr + 2 <= payload.length) {
            int ln = payload[ptr] & 0xFF;
            if (ln < 2 || ptr + 1 + ln > payload.length) break;
            int typ = payload[ptr + 1] & 0xFF;
            byte[] val = Arrays.copyOfRange(payload, ptr + 2, ptr + 1 + ln);
            ptr += ln + 1;
            if (typ == 0 && val.length >= 1) {
                int b = val[0] & 0xFF;
                state.battery = b & 0x7F;
                state.charging = (b & 0x80) != 0;
                changed = true;
            } else if (typ == 1) {
                int end = val.length;
                while (end > 0 && val[end - 1] == 0) end--;
                state.name = new String(val, 0, end, StandardCharsets.UTF_8);
                changed = true;
            } else if (typ == 2) {
                for (int k = 0; k + 2 < val.length; k += 3) {
                    int fn = val[k + 2] & 0xFF;
                    if (fn != 0x80) {
                        state.keyMap.put((val[k] & 0xFF) + ":" + (val[k + 1] & 0xFF), fn == 127 ? 0 : fn);
                        changed = true;
                    }
                }
            } else if (typ == 5 && val.length >= 1) {
                state.gamingMode = (val[0] & 0xFF) == 2;
                changed = true;
            } else if (typ == 9) {
                int end = val.length;
                while (end > 0 && val[end - 1] == 0) end--;
                state.firmware = new String(val, 0, end, StandardCharsets.UTF_8);
                changed = true;
            } else if (typ == 12 && val.length >= 1) {
                state.hwBalance = val[0] & 0xFF;
                changed = true;
            }
        }
        return changed;
    }

    public static boolean uuidShort(String uuid, String shortHex) {
        if (uuid == null) return false;
        String u = uuid.toLowerCase(Locale.ROOT);
        String s = shortHex.toLowerCase(Locale.ROOT);
        int dash = u.indexOf('-');
        String head = dash > 0 ? u.substring(0, dash) : u;
        return u.startsWith("0000" + s + "-") || u.equals(s) || head.equals(s);
    }

    public static String toHex(byte[] bytes) {
        char[] hex = "0123456789ABCDEF".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    public static String fmtDb(float v) {
        if (Math.abs(v) < 0.05f) return "0";
        if (Math.abs(v - Math.round(v)) < 0.05f) {
            int r = Math.round(v);
            return (r > 0 ? "+" : "") + r;
        }
        return String.format(Locale.US, "%+.1f", v);
    }
}
