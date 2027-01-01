package dev.ryoku.spigenpulse;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Android Bluetooth RFCOMM SPP controller for Sony Tandem MDR v1/v2 headphones.
 * Auto-discovers bonded Sony Sound Connect headphones and manages state + commands.
 * Developed by Asmit Upadhyay.
 */
@SuppressLint("MissingPermission")
public final class SonyRfcommController {
    public interface Listener {
        void onSonyStateChanged(SonyMdrCodec.SonyState state);
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private final SonyMdrCodec.SonyState state = new SonyMdrCodec.SonyState();
    private final SonyMdrCodec.StreamDecoder decoder = new SonyMdrCodec.StreamDecoder();

    private BluetoothSocket socket;
    private volatile BluetoothSocket connectingSocket;
    private volatile boolean queryInFlight = false;
    private OutputStream out;
    private Thread worker;
    private volatile boolean running = false;
    private volatile boolean manualDisconnect = false;
    private int txSeq = 0;

    public SonyRfcommController(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    public SonyMdrCodec.SonyState getState() {
        synchronized (lock) {
            return state.copy();
        }
    }

    public void start() {
        synchronized (lock) {
            if (running) return;
            running = true;
            manualDisconnect = false;
        }
        worker = new Thread(this::runLoop, "sony-mdr-rfcomm");
        worker.setDaemon(true);
        worker.start();
    }

    public void reconnectNow() {
        synchronized (lock) {
            manualDisconnect = false;
        }
        closeSocket();
        if (!running) start();
    }

    public void disconnect() {
        synchronized (lock) {
            manualDisconnect = true;
            state.connected = false;
            state.connecting = false;
            state.statusText = "Disconnected";
        }
        closeSocket();
        emit();
    }

    public void close() {
        running = false;
        manualDisconnect = true;
        closeSocket();
    }

    public void refresh() {
        boolean conn;
        boolean isV1;
        synchronized (lock) {
            conn = state.connected;
            isV1 = "v1".equals(state.protocolVersion);
        }
        if (!conn) {
            reconnectNow();
            return;
        }
        startQuery(isV1);
    }

    private void startQuery(boolean isV1) {
        if (queryInFlight) return;
        queryInFlight = true;
        new Thread(() -> {
            try {
                queryAll(isV1);
            } finally {
                queryInFlight = false;
            }
        }, "sony-mdr-query").start();
    }

    public void setAnc(String mode, Integer asmLevel, Boolean asmVoice) {
        int lvl;
        boolean voice;
        int inq;
        synchronized (lock) {
            lvl = asmLevel != null ? asmLevel : state.asmLevel;
            voice = asmVoice != null ? asmVoice : state.asmVoice;
            inq = state.ncAsmType;
            state.ancMode = mode;
            state.asmLevel = Math.max(0, Math.min(20, lvl));
            state.asmVoice = voice;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR, SonyMdrCodec.buildSetNcAsm(mode, lvl, voice, inq));
        emit();
    }

    public void setEqPreset(int presetId) {
        synchronized (lock) {
            state.eqPresetId = presetId;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_EQEBB_SET_PARAM, (byte) SonyMdrCodec.EQ_INQ_PRESET, (byte) presetId, 0});
        emit();
    }

    public void setClearBass(int level) {
        int lv = Math.max(-10, Math.min(10, level));
        synchronized (lock) {
            state.clearBass = lv;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_EQEBB_SET_PARAM, (byte) SonyMdrCodec.EQ_INQ_EBB, (byte) lv});
        emit();
    }

    public void setDsee(boolean enabled) {
        synchronized (lock) {
            state.dseeEnabled = enabled;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_AUDIO_SET_PARAM, (byte) SonyMdrCodec.AUDIO_INQ_UPSCALING, (byte) (enabled ? 1 : 0)});
        emit();
    }

    public void setSpeakToChat(boolean enabled) {
        int inq;
        synchronized (lock) {
            state.speakToChat = enabled;
            inq = state.speakToChatType;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_SYSTEM_SET_PARAM, (byte) inq, (byte) (enabled ? 1 : 0)});
        emit();
    }

    public void setWearingDetection(boolean enabled) {
        synchronized (lock) {
            state.wearingDetection = enabled;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_SYSTEM_SET_PARAM, (byte) SonyMdrCodec.SYS_INQ_WEARING_DETECTION, (byte) (enabled ? 1 : 0)});
        emit();
    }

    public void setAutoPowerOff(int minutes) {
        synchronized (lock) {
            state.autoPowerOff = minutes;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_POWER_SET_PARAM, (byte) SonyMdrCodec.POWER_INQ_AUTO_POWER_OFF, (byte) SonyMdrCodec.autoOffMinToCode(minutes), 1});
        emit();
    }

    public void setConnectionMode(int mode) {
        int m = Math.max(0, Math.min(2, mode));
        synchronized (lock) {
            state.connectionMode = m;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_AUDIO_SET_PARAM, (byte) SonyMdrCodec.AUDIO_INQ_CONNECTION_MODE, (byte) m});
        emit();
    }

    public void setVoiceGuidance(boolean enabled) {
        synchronized (lock) {
            state.voiceGuidance = enabled;
        }
        sendCmd(SonyMdrCodec.DT_DATA_MDR_NO2, new byte[]{(byte) SonyMdrCodec.CMD_T2_VG_SET_PARAM, (byte) SonyMdrCodec.VG_INQ_ON_OFF, (byte) (enabled ? 1 : 0)});
        emit();
    }

    public void powerOff() {
        boolean isV1;
        synchronized (lock) {
            isV1 = "v1".equals(state.protocolVersion);
        }
        if (isV1) sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_V1_POWER_OFF, 0, 1});
        else sendCmd(SonyMdrCodec.DT_DATA_MDR, new byte[]{(byte) SonyMdrCodec.CMD_POWER_SET_STATUS, (byte) SonyMdrCodec.POWER_INQ_POWER_OFF, 1});
    }

    private void emit() {
        final SonyMdrCodec.SonyState snap = getState();
        main.post(() -> listener.onSonyStateChanged(snap));
    }

    private void closeSocket() {
        BluetoothSocket s;
        BluetoothSocket cs;
        synchronized (lock) {
            s = socket;
            cs = connectingSocket;
            socket = null;
            connectingSocket = null;
            out = null;
        }
        if (cs != null) {
            try { cs.close(); } catch (Throwable ignored) {}
        }
        if (s != null) {
            try { s.close(); } catch (Throwable ignored) {}
        }
    }

    private boolean sendRaw(byte[] data) {
        synchronized (lock) {
            OutputStream os = out;
            if (os == null) return false;
            try {
                os.write(data);
                os.flush();
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private void sendCmd(int dataType, byte[] payload) {
        byte[] frame;
        synchronized (lock) {
            if (!state.connected || out == null) return;
            int seq = txSeq;
            txSeq ^= 1;
            frame = SonyMdrCodec.packFrame(dataType, seq, payload);
            OutputStream os = out;
            if (os == null) return;
            try {
                os.write(frame);
                os.flush();
            } catch (Throwable ignored) {
                return;
            }
        }
        log("TX", dataType, payload);
    }

    private void log(String dir, int dt, byte[] payload) {
        StringBuilder sb = new StringBuilder();
        sb.append(dir).append(" dt=0x").append(String.format("%02X", dt)).append(" [");
        int n = Math.min(payload.length, 10);
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02X", payload[i] & 0xFF));
        }
        if (payload.length > n) sb.append(" …");
        sb.append(']');
        synchronized (lock) {
            state.log.add(sb.toString());
            if (state.log.size() > 24) state.log.remove(0);
        }
    }

    private void queryAll(boolean isV1) {
        List<byte[]> cmds = new ArrayList<>();
        cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_CONNECT_GET_PROTOCOL_INFO, 0});
        cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_CONNECT_GET_DEVICE_INFO, (byte) SonyMdrCodec.DEV_INFO_MODEL_NAME});
        cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_CONNECT_GET_DEVICE_INFO, (byte) SonyMdrCodec.DEV_INFO_FW_VERSION});
        if (isV1) {
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_V1_GET_BATTERY, (byte) SonyMdrCodec.POWER_INQ_BATTERY});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_V1_GET_BATTERY, (byte) SonyMdrCodec.POWER_INQ_LR_BATTERY});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_NCASM_GET_PARAM, (byte) SonyMdrCodec.NCASM_INQ_NC_ON_OFF_ASM_SEAMLESS});
        } else {
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_POWER_GET_STATUS, (byte) SonyMdrCodec.POWER_INQ_BATTERY});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_POWER_GET_STATUS, (byte) SonyMdrCodec.POWER_INQ_LR_BATTERY});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_POWER_GET_STATUS, (byte) SonyMdrCodec.POWER_INQ_CRADLE});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_POWER_GET_PARAM, (byte) SonyMdrCodec.POWER_INQ_AUTO_POWER_OFF});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_COMMON_GET_STATUS, (byte) SonyMdrCodec.COMMON_INQ_AUDIO_CODEC});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_NCASM_GET_PARAM, (byte) SonyMdrCodec.NCASM_INQ_DUAL_ASM_SEAMLESS});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_AUDIO_GET_PARAM, (byte) SonyMdrCodec.AUDIO_INQ_CONNECTION_MODE});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_AUDIO_GET_PARAM, (byte) SonyMdrCodec.AUDIO_INQ_UPSCALING});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_SYSTEM_GET_PARAM, (byte) SonyMdrCodec.SYS_INQ_SMART_TALKING_1});
            cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_SYSTEM_GET_PARAM, (byte) SonyMdrCodec.SYS_INQ_WEARING_DETECTION});
        }
        cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_EQEBB_GET_PARAM, (byte) SonyMdrCodec.EQ_INQ_PRESET});
        cmds.add(new byte[]{(byte) SonyMdrCodec.CMD_EQEBB_GET_PARAM, (byte) SonyMdrCodec.EQ_INQ_EBB});
        for (byte[] p : cmds) {
            if (!running || manualDisconnect) return;
            sendCmd(SonyMdrCodec.DT_DATA_MDR, p);
            try {
                Thread.sleep(60);
            } catch (InterruptedException ignored) {
                return;
            }
        }
        if (!isV1) {
            sendCmd(SonyMdrCodec.DT_DATA_MDR_NO2, new byte[]{(byte) SonyMdrCodec.CMD_T2_VG_GET_PARAM, (byte) SonyMdrCodec.VG_INQ_ON_OFF});
        }
    }

    private void runLoop() {
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        while (running) {
            if (manualDisconnect || adapter == null || !adapter.isEnabled()) {
                sleep(2500);
                continue;
            }
            BluetoothDevice target = findSonyDevice(adapter);
            if (target == null) {
                synchronized (lock) {
                    if (!state.connected) state.statusText = "No paired Sony MDR headphones";
                }
                emit();
                sleep(5000);
                continue;
            }
            if (tryConnect(target)) {
                readLoop();
            } else {
                sleep(6000);
            }
        }
    }

    private BluetoothDevice findSonyDevice(BluetoothAdapter adapter) {
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null) return null;
            BluetoothDevice nameMatch = null;
            for (BluetoothDevice d : bonded) {
                if (hasMdrUuid(d)) return d;
                if (nameMatch == null && SonyMdrCodec.isSonyName(d.getName())) nameMatch = d;
            }
            return nameMatch;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean hasMdrUuid(BluetoothDevice d) {
        ParcelUuid[] uuids = d.getUuids();
        if (uuids == null) return false;
        for (ParcelUuid pu : uuids) {
            UUID u = pu.getUuid();
            if (SonyMdrCodec.MDR_V2_UUID.equals(u) || SonyMdrCodec.MDR_V1_UUID.equals(u)) return true;
        }
        return false;
    }

    private boolean tryConnect(BluetoothDevice dev) {
        UUID[] order = {SonyMdrCodec.MDR_V2_UUID, SonyMdrCodec.MDR_V1_UUID};
        String[] vers = {"v2", "v1"};
        for (int i = 0; i < order.length; i++) {
            if (!running || manualDisconnect) return false;
            BluetoothSocket s = null;
            try {
                s = dev.createRfcommSocketToServiceRecord(order[i]);
                connectingSocket = s;
                s.connect();
                connectingSocket = null;
                synchronized (lock) {
                    socket = s;
                    out = s.getOutputStream();
                    decoder.reset();
                    txSeq = 0;
                    state.connected = true;
                    state.connecting = false;
                    state.mac = dev.getAddress();
                    state.name = dev.getName() != null ? dev.getName() : "Sony Headphones";
                    state.protocolVersion = vers[i];
                    state.statusText = "Connected (" + vers[i].toUpperCase() + ")";
                }
                emit();
                startQuery("v1".equals(vers[i]));
                return true;
            } catch (Throwable ignored) {
                if (s != null) {
                    synchronized (lock) {
                        if (connectingSocket == s) connectingSocket = null;
                    }
                    try { s.close(); } catch (Throwable ignored2) {}
                }
            }
        }
        synchronized (lock) {
            // no successful connection; ensure stale connecting socket ref is cleared
            if (connectingSocket != null && socket == null) {
                BluetoothSocket stale = connectingSocket;
                connectingSocket = null;
                try { stale.close(); } catch (Throwable ignored2) {}
            }
        }
        return false;
    }

    private void readLoop() {
        byte[] buf = new byte[2048];
        while (running && !manualDisconnect) {
            BluetoothSocket s;
            synchronized (lock) {
                s = socket;
            }
            if (s == null) break;
            try {
                InputStream is = s.getInputStream();
                int n = is.read(buf);
                if (n <= 0) break;
                List<SonyMdrCodec.Frame> frames = decoder.feed(buf, n);
                boolean changed = false;
                for (SonyMdrCodec.Frame fr : frames) {
                    if (fr.dataType == SonyMdrCodec.DT_DATA_MDR || fr.dataType == SonyMdrCodec.DT_DATA_MDR_NO2) {
                        sendRaw(SonyMdrCodec.packAck(fr.seqNo ^ 1));
                        log("RX", fr.dataType, fr.payload);
                        synchronized (lock) {
                            if (SonyMdrCodec.applyFrame(state, fr)) changed = true;
                        }
                    }
                }
                if (changed) emit();
            } catch (Throwable ignored) {
                break;
            }
        }
        closeSocket();
        synchronized (lock) {
            state.connected = false;
            state.connecting = false;
            if (!manualDisconnect) state.statusText = "Sony disconnected";
        }
        emit();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
