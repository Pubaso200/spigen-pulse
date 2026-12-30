package dev.ryoku.spigenpulse;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

/**
 * Native Android BLE GATT + JieLi RCSP controller for Spigen Audio SA-HP P10.
 * Handles Android 7.0 (API 24) through Android 17 (API 37) safely.
 * Developed by Asmit Upadhyay.
 */
@SuppressLint("MissingPermission")
public final class BleController {
    private static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public interface Listener {
        void onStateChanged(RcspCodec.BleState state);
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final RcspCodec.BleState state = new RcspCodec.BleState();
    private final RcspCodec.StreamParser parser = new RcspCodec.StreamParser();
    private final Queue<WriteOp> writeQueue = new LinkedList<>();
    private final List<ScanMatch> scanHits = new ArrayList<>();

    private BluetoothAdapter adapter;
    private volatile BluetoothLeScanner scanner;
    private volatile BluetoothGatt gatt;
    private volatile BluetoothGattCharacteristic writeChar;
    private volatile BluetoothGattCharacteristic batteryChar;
    private volatile int writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
    private volatile boolean writeInFlight = false;
    private volatile boolean scanning = false;
    private volatile boolean manualDisconnect = false;
    private volatile boolean closing = false;
    private volatile boolean directAttemptFailed = false;
    private int sn = 1;
    private volatile String hintMac;
    private Runnable connectTimeoutTask = null;
    private Runnable scanTimeoutTask = null;
    private Runnable retryTask = null;

    private static final class WriteOp {
        final byte[] data;
        final String label;
        final Runnable done;

        WriteOp(byte[] data, String label, Runnable done) {
            this.data = data;
            this.label = label;
            this.done = done;
        }
    }

    private static final class ScanMatch {
        final BluetoothDevice device;
        final int rank;

        ScanMatch(BluetoothDevice device, int rank) {
            this.device = device;
            this.rank = rank;
        }
    }

    public BleController(Context ctx, Listener listener, String hintMac) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
        this.hintMac = hintMac == null ? "" : hintMac.trim().toUpperCase(Locale.ROOT);
        BluetoothManager bm = (BluetoothManager) this.ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        if (bm != null) adapter = bm.getAdapter();
    }

    public void setHintMac(String mac) {
        this.hintMac = mac == null ? "" : mac.trim().toUpperCase(Locale.ROOT);
    }

    private synchronized int nextSn() {
        sn = (sn + 1) % 255;
        if (sn == 0) sn = 1;
        return sn;
    }

    private void log(String tag, String msg) {
        synchronized (state) {
            state.log.add("[" + tag + "] " + msg);
            if (state.log.size() > 24) {
                state.log.remove(0);
            }
        }
    }

    private void emit() {
        if (closing) return;
        final RcspCodec.BleState snap;
        synchronized (state) {
            snap = state.cloneState();
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                if (!closing) listener.onStateChanged(snap);
            }
        });
    }

    private void cancelTimers() {
        if (connectTimeoutTask != null) {
            main.removeCallbacks(connectTimeoutTask);
            connectTimeoutTask = null;
        }
        if (scanTimeoutTask != null) {
            main.removeCallbacks(scanTimeoutTask);
            scanTimeoutTask = null;
        }
        if (retryTask != null) {
            main.removeCallbacks(retryTask);
            retryTask = null;
        }
    }

    private void closeGattQuietly() {
        BluetoothGatt g = gatt;
        gatt = null;
        writeChar = null;
        batteryChar = null;
        writeQueue.clear();
        writeInFlight = false;
        parser.reset();
        if (g != null) {
            try {
                g.disconnect();
            } catch (Throwable ignored) {
            }
            try {
                g.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void scheduleRetry(long delayMs) {
        if (retryTask != null) main.removeCallbacks(retryTask);
        retryTask = new Runnable() {
            @Override
            public void run() {
                retryTask = null;
                boolean idle;
                synchronized (state) {
                    idle = !state.connected && !state.connecting;
                }
                if (!manualDisconnect && !closing && idle) {
                    start();
                }
            }
        };
        main.postDelayed(retryTask, delayMs);
    }

    public void start() {
        manualDisconnect = false;
        if (adapter == null || !adapter.isEnabled()) {
            cancelTimers();
            stopScan();
            closeGattQuietly();
            synchronized (state) {
                state.connected = false;
                state.connecting = false;
                state.statusText = "Turn on Bluetooth";
            }
            emit();
            return;
        }
        synchronized (state) {
            if (state.connected || state.connecting) return;
            state.connecting = true;
            state.statusText = "Searching BLE…";
        }
        emit();
        tryDirectOrScan();
    }

    public void reconnectNow() {
        manualDisconnect = false;
        synchronized (state) {
            if (state.connected) return;
        }
        // Always cancel any hung GATT connect / scan so tapping Connect or Refresh recovers immediately!
        cancelTimers();
        stopScan();
        closeGattQuietly();
        directAttemptFailed = true; // prefer fresh LE scan on manual retry
        synchronized (state) {
            state.connecting = false;
        }
        start();
    }

    public void disconnect() {
        manualDisconnect = true;
        cancelTimers();
        stopScan();
        closeGattQuietly();
        synchronized (state) {
            state.connected = false;
            state.connecting = false;
            state.statusText = "BLE Disconnected";
        }
        log("BLE", "Disconnected by user");
        emit();
    }

    public void refreshHardware() {
        boolean conn;
        synchronized (state) {
            conn = state.connected;
        }
        if (!conn) reconnectNow();
        else queryAll();
    }

    private boolean isCandidate(String addr, String name) {
        String a = addr == null ? "" : addr.toUpperCase(Locale.ROOT);
        String n = name == null ? "" : name.toUpperCase(Locale.ROOT);
        return (!hintMac.isEmpty() && a.equals(hintMac))
                || n.contains("SA-HP")
                || n.contains("SPIGEN")
                || n.contains("P10")
                || a.startsWith(RcspCodec.P10_OUI);
    }

    private int rankCandidate(String addr, String name) {
        String a = addr == null ? "" : addr.toUpperCase(Locale.ROOT);
        String n = name == null ? "" : name.toUpperCase(Locale.ROOT);
        int r = 0;
        if (!hintMac.isEmpty() && a.equals(hintMac)) r += 10;
        if (n.endsWith("-APP")) r += 5;
        if (n.contains("SA-HP") || n.contains("SPIGEN")) r += 2;
        if (a.startsWith(RcspCodec.P10_OUI)) r += 1;
        return r;
    }

    private void tryDirectOrScan() {
        // Try cached BLE MAC once quickly; on timeout/failure fall straight back to LE scan.
        if (!directAttemptFailed && !hintMac.isEmpty() && BluetoothAdapter.checkBluetoothAddress(hintMac)) {
            try {
                BluetoothDevice cached = adapter.getRemoteDevice(hintMac);
                log("BLE", "Connecting " + hintMac + "…");
                connectDevice(cached, true);
                return;
            } catch (Throwable ignored) {
            }
        }
        directAttemptFailed = false;
        startScan();
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (closing || manualDisconnect || !scanning) return;
            BluetoothDevice dev = result.getDevice();
            if (dev == null) return;
            String addr = dev.getAddress();
            String name = dev.getName();
            if (name == null && result.getScanRecord() != null) {
                name = result.getScanRecord().getDeviceName();
            }
            if (!isCandidate(addr, name)) return;
            int rank = rankCandidate(addr, name);
            synchronized (scanHits) {
                for (ScanMatch m : scanHits) {
                    if (m.device.getAddress().equalsIgnoreCase(addr)) return;
                }
                scanHits.add(new ScanMatch(dev, rank));
            }
            log("SCAN", (name != null ? name : "?") + " " + addr);
            if (rank >= 5) {
                stopScan();
                connectDevice(dev, false);
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            stopScan();
            log("ERR", "BLE scan failed: " + errorCode);
            synchronized (state) {
                state.connecting = false;
                state.statusText = "Scan failed (" + errorCode + ")";
            }
            emit();
            if (!manualDisconnect && !closing) scheduleRetry(4000);
        }
    };

    private void startScan() {
        if (adapter == null) return;
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            synchronized (state) {
                state.connecting = false;
                state.statusText = "BLE scanner unavailable";
            }
            emit();
            return;
        }
        synchronized (scanHits) {
            scanHits.clear();
        }
        scanning = true;
        synchronized (state) {
            state.statusText = "Scanning for P10…";
        }
        emit();
        try {
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            scanner.startScan(null, settings, scanCallback);
        } catch (Throwable e) {
            scanning = false;
            log("ERR", "Scan start err: " + e.getMessage());
            synchronized (state) {
                state.connecting = false;
                state.statusText = "Grant Bluetooth permission";
            }
            emit();
            return;
        }

        if (scanTimeoutTask != null) main.removeCallbacks(scanTimeoutTask);
        scanTimeoutTask = new Runnable() {
            @Override
            public void run() {
                scanTimeoutTask = null;
                if (!scanning || closing || manualDisconnect) return;
                stopScan();
                BluetoothDevice best = null;
                int bestRank = -1;
                synchronized (scanHits) {
                    for (ScanMatch m : scanHits) {
                        if (m.rank > bestRank) {
                            bestRank = m.rank;
                            best = m.device;
                        }
                    }
                }
                if (best == null) {
                    // Fallback: check bonded LE/Dual devices only (skip Classic-only A2DP endpoints)
                    try {
                        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                        if (bonded != null) {
                            for (BluetoothDevice d : bonded) {
                                int dtype = d.getType();
                                if (dtype == BluetoothDevice.DEVICE_TYPE_CLASSIC) continue;
                                if (isCandidate(d.getAddress(), d.getName())) {
                                    int r = rankCandidate(d.getAddress(), d.getName());
                                    if (r > bestRank) {
                                        bestRank = r;
                                        best = d;
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (best != null) {
                    connectDevice(best, false);
                } else {
                    synchronized (state) {
                        state.connected = false;
                        state.connecting = false;
                        state.statusText = "P10 not advertising (retrying…)";
                    }
                    emit();
                    scheduleRetry(5000);
                }
            }
        };
        main.postDelayed(scanTimeoutTask, 6500);
    }

    private void stopScan() {
        if (scanTimeoutTask != null) {
            main.removeCallbacks(scanTimeoutTask);
            scanTimeoutTask = null;
        }
        if (!scanning) return;
        scanning = false;
        try {
            if (scanner != null) scanner.stopScan(scanCallback);
        } catch (Throwable ignored) {
        }
    }

    private void connectDevice(BluetoothDevice device, final boolean fromCachedHint) {
        if (closing || manualDisconnect) return;
        if (connectTimeoutTask != null) {
            main.removeCallbacks(connectTimeoutTask);
            connectTimeoutTask = null;
        }
        closeGattQuietly();
        synchronized (state) {
            state.connecting = true;
            state.bleMac = device.getAddress().toUpperCase(Locale.ROOT);
            state.statusText = "Connecting GATT…";
        }
        emit();
        BluetoothGatt newGatt = null;
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                newGatt = device.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            } else {
                newGatt = device.connectGatt(ctx, false, gattCallback);
            }
        } catch (Throwable e) {
            log("ERR", "connectGatt: " + e.getMessage());
        }
        if (newGatt == null) {
            log("ERR", "connectGatt returned null");
            synchronized (state) {
                state.connecting = false;
                state.statusText = "Connect error (retrying…)";
            }
            emit();
            scheduleRetry(4000);
            return;
        }
        gatt = newGatt;

        // Prevent Android BLE stack from hanging 30s on stale/unavailable GATT peer
        connectTimeoutTask = new Runnable() {
            @Override
            public void run() {
                connectTimeoutTask = null;
                boolean connected;
                synchronized (state) {
                    connected = state.connected;
                }
                if (closing || manualDisconnect || connected) return;
                log("BLE", "GATT connect timed out; switching to fresh scan");
                closeGattQuietly();
                if (fromCachedHint) {
                    directAttemptFailed = true;
                    startScan();
                } else {
                    synchronized (state) {
                        state.connecting = false;
                        state.statusText = "P10 not advertising (retrying…)";
                    }
                    emit();
                    scheduleRetry(4500);
                }
            }
        };
        main.postDelayed(connectTimeoutTask, fromCachedHint ? 5500 : 8000);
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (closing) return;
            if (g != gatt) {
                // Callback from a GATT instance we already cancelled/replaced.
                try {
                    g.close();
                } catch (Throwable ignored) {
                }
                return;
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (connectTimeoutTask != null) {
                    main.removeCallbacks(connectTimeoutTask);
                    connectTimeoutTask = null;
                }
                directAttemptFailed = false;
                log("OK", "GATT connected " + g.getDevice().getAddress());
                parser.reset();
                writeQueue.clear();
                writeInFlight = false;
                try {
                    g.discoverServices();
                } catch (Throwable e) {
                    log("ERR", "discoverServices: " + e.getMessage());
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (connectTimeoutTask != null) {
                    main.removeCallbacks(connectTimeoutTask);
                    connectTimeoutTask = null;
                }
                log("BLE", "Disconnected (status=" + status + ")");
                if (gatt == g) {
                    writeChar = null;
                    batteryChar = null;
                    writeQueue.clear();
                    writeInFlight = false;
                    parser.reset();
                    gatt = null;
                }
                try {
                    g.close();
                } catch (Throwable ignored) {
                }
                synchronized (state) {
                    state.connected = false;
                    state.connecting = false;
                    state.statusText = manualDisconnect ? "BLE Disconnected" : "Reconnecting…";
                }
                emit();
                if (!manualDisconnect && !closing) {
                    if (status != 0) directAttemptFailed = true;
                    scheduleRetry(3500);
                }
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (closing || g != gatt) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("ERR", "Services failed: " + status);
                g.disconnect();
                return;
            }
            BluetoothGattCharacteristic foundWrite = null;
            BluetoothGattCharacteristic foundNotify = null;
            BluetoothGattCharacteristic foundBat = null;
            int foundWriteType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;

            for (BluetoothGattService svc : g.getServices()) {
                for (BluetoothGattCharacteristic ch : svc.getCharacteristics()) {
                    String u = ch.getUuid().toString().toLowerCase(Locale.ROOT);
                    int props = ch.getProperties();
                    boolean canWriteNoResp = (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
                    boolean canWrite = (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
                    boolean canNotify = (props & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
                    if ((RcspCodec.uuidShort(u, "ae01") || RcspCodec.uuidShort(u, "0001")) && (canWriteNoResp || canWrite)) {
                        foundWrite = ch;
                        foundWriteType = canWriteNoResp
                                ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                                : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                    }
                    if ((RcspCodec.uuidShort(u, "ae02") || RcspCodec.uuidShort(u, "0002")) && canNotify) {
                        foundNotify = ch;
                    }
                    if (RcspCodec.uuidShort(u, "2a19")) {
                        foundBat = ch;
                    }
                }
            }

            if (foundWrite == null) {
                log("BLE", "No RCSP write char on " + g.getDevice().getAddress());
                hintMac = "";
                g.disconnect();
                return;
            }

            final String mac = g.getDevice().getAddress().toUpperCase(Locale.ROOT);
            writeChar = foundWrite;
            writeType = foundWriteType;
            batteryChar = foundBat;
            hintMac = mac;
            synchronized (state) {
                state.bleMac = mac;
                state.writeUuid = foundWrite.getUuid().toString().toLowerCase(Locale.ROOT);
                state.notifyUuid = foundNotify != null ? foundNotify.getUuid().toString().toLowerCase(Locale.ROOT) : "";
                state.connected = true;
                state.connecting = false;
                state.statusText = "BLE Ready";
            }
            emit();

            if (foundNotify != null) {
                g.setCharacteristicNotification(foundNotify, true);
                BluetoothGattDescriptor cccd = foundNotify.getDescriptor(CCCD_UUID);
                if (cccd != null) {
                    writeDescriptorCompat(g, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    return; // battery read + queryAll trigger in onDescriptorWrite
                }
            }
            readBatteryAndQueryAll(g);
        }

        private void readBatteryAndQueryAll(BluetoothGatt g) {
            if (g != gatt || closing) return;
            if (batteryChar != null) {
                try {
                    g.readCharacteristic(batteryChar);
                } catch (Throwable ignored) {
                }
            }
            queryAll();
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            if (closing || g != gatt) return;
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!closing && g == gatt) readBatteryAndQueryAll(g);
                }
            }, 140);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            if (closing || g != gatt) return;
            if (status == BluetoothGatt.GATT_SUCCESS && ch.getValue() != null) {
                handleRead(ch, ch.getValue());
            }
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] value, int status) {
            if (closing || g != gatt) return;
            if (status == BluetoothGatt.GATT_SUCCESS && value != null) {
                handleRead(ch, value);
            }
        }

        private void handleRead(BluetoothGattCharacteristic ch, byte[] val) {
            if (val.length > 0 && RcspCodec.uuidShort(ch.getUuid().toString(), "2a19")) {
                synchronized (state) {
                    state.battery = val[0] & 0xFF;
                }
                emit();
            }
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            if (closing || g != gatt) return;
            writeInFlight = false;
            pumpWrites();
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            if (closing || g != gatt) return;
            if (ch.getValue() != null) handleNotify(ch.getValue());
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] value) {
            if (closing || g != gatt) return;
            if (value != null) handleNotify(value);
        }

        private void handleNotify(byte[] raw) {
            log("RX", RcspCodec.toHex(raw));
            boolean dirty = false;
            synchronized (state) {
                for (RcspCodec.Frame f : parser.push(raw)) {
                    dirty |= RcspCodec.applyFrame(state, f);
                }
            }
            if (dirty) emit();
        }
    };

    @SuppressWarnings("deprecation")
    private void writeDescriptorCompat(BluetoothGatt g, BluetoothGattDescriptor d, byte[] value) {
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, value);
        } else {
            d.setValue(value);
            g.writeDescriptor(d);
        }
    }

    @SuppressWarnings("deprecation")
    private boolean writeCharCompat(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
        if (Build.VERSION.SDK_INT >= 33) {
            return g.writeCharacteristic(c, value, writeType) == 0;
        } else {
            c.setWriteType(writeType);
            c.setValue(value);
            return g.writeCharacteristic(c);
        }
    }

    private void enqueue(byte[] pkt, String label) {
        synchronized (writeQueue) {
            writeQueue.add(new WriteOp(pkt, label, null));
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                pumpWrites();
            }
        });
    }

    private void pumpWrites() {
        if (writeInFlight || gatt == null || writeChar == null) return;
        WriteOp op;
        synchronized (writeQueue) {
            op = writeQueue.poll();
        }
        if (op == null) return;
        writeInFlight = true;
        boolean ok = false;
        try {
            ok = writeCharCompat(gatt, writeChar, op.data);
            log("TX", op.label + " " + RcspCodec.toHex(op.data));
        } catch (Throwable e) {
            log("ERR", "Write err: " + e.getMessage());
        }
        if (!ok) {
            writeInFlight = false;
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    pumpWrites();
                }
            }, 60);
        } else if (writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
            // Ensure snappy pacing across Android BLE stacks even if callback is slow
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (writeInFlight) {
                        writeInFlight = false;
                        pumpWrites();
                    }
                }
            }, 110);
        }
    }

    private void queryAll() {
        enqueue(RcspCodec.pack(0xC1, new byte[]{-1, -1, -1, -1}, nextSn(), true), "ADV");
        enqueue(RcspCodec.encodeCustomRead(23, nextSn()), "ANC?");
        enqueue(RcspCodec.encodeCustomRead(32, nextSn()), "EQ?");
        enqueue(RcspCodec.encodeCustomRead(20, nextSn()), "SLP?");
    }

    // ── Public Hardware Commands ─────────────────────────────────────────────

    public void setAnc(String key, int levelOverride) {
        RcspCodec.AncMode m = RcspCodec.ancByKey(key);
        int lvl;
        synchronized (state) {
            lvl = levelOverride < 0 ? state.ancLevel : Math.max(0, Math.min(2, levelOverride));
            state.ancKey = m.key;
            state.ancModeRaw = m.mode;
            state.ancSceneRaw = m.scene;
            if (m.hasLevels) state.ancLevel = lvl;
        }
        int sendLvl = m.hasLevels ? lvl : m.fixedLevel;
        emit();
        enqueue(RcspCodec.encodeAnc(m.mode, m.scene, sendLvl, nextSn()), "ANC:" + m.key + "/" + sendLvl);
    }

    public void setGaming(boolean enabled) {
        synchronized (state) {
            state.gamingMode = enabled;
        }
        emit();
        enqueue(RcspCodec.encodeGaming(enabled, nextSn()), "GAME:" + (enabled ? 1 : 0));
    }

    public void setHwEq(float[] gains) {
        if (gains == null || gains.length != 10) return;
        float[] clean = new float[10];
        for (int i = 0; i < 10; i++) clean[i] = Math.max(-8f, Math.min(8f, gains[i]));
        synchronized (state) {
            state.eqGains = clean;
            state.eqMaster = 0f;
        }
        emit();
        enqueue(RcspCodec.encodeHwEq(clean, 0f, 126, nextSn()), "EQ");
    }

    public void setSleepTimer(int minutes) {
        synchronized (state) {
            state.sleepMinutes = minutes;
        }
        emit();
        enqueue(RcspCodec.encodeSleepTimer(minutes, nextSn()), "SLP:" + minutes);
    }

    public void setKeyMapping(int keyNum, int action, int fn) {
        synchronized (state) {
            state.keyMap.put(keyNum + ":" + action, fn);
        }
        emit();
        enqueue(RcspCodec.encodeKeyMap(keyNum, action, fn, nextSn()), "KEY:" + keyNum + "/" + action + "->" + fn);
    }

    public void close() {
        closing = true;
        manualDisconnect = true;
        stopScan();
        main.removeCallbacksAndMessages(null);
        BluetoothGatt g = gatt;
        gatt = null;
        if (g != null) {
            try {
                g.disconnect();
                g.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
