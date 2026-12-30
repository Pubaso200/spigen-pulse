package dev.ryoku.spigenpulse;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothCodecConfig;
import android.bluetooth.BluetoothCodecStatus;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.companion.AssociationInfo;
import android.companion.AssociationRequest;
import android.companion.BluetoothDeviceFilter;
import android.companion.CompanionDeviceManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * In-app Android A2DP codec switcher (AAC / SBC / aptX / LDAC ...).
 *
 * Uses the hidden-but-SDK-listed BluetoothA2dp.getCodecStatus() and
 * BluetoothA2dp.setCodecConfigPreference() against the active A2DP headset.
 * Android 12+ gates those calls behind CompanionDeviceManager association when
 * the caller lacks BLUETOOTH_PRIVILEGED, so the first tap runs the official CDM
 * association prompt for the headset; after approval every switch is in-app.
 *
 * Developed by Asmit Upadhyay.
 */
public final class A2dpCodecController {
    public interface Listener {
        void onCodecState(CodecState state);
    }

    public static final class CodecOption {
        public final int type;
        public final String name;
        public final String detail;
        public final boolean active;

        CodecOption(int type, String name, String detail, boolean active) {
            this.type = type;
            this.name = name;
            this.detail = detail;
            this.active = active;
        }
    }

    public static final class CodecState {
        public boolean permissionMissing;
        public boolean connected;
        public boolean needsAssociation;
        public boolean switching;
        public int activeType = -1;
        public int pendingType = -1;
        public String activeName = "";
        public String activeDetail = "";
        public String statusLine = "Reading A2DP codec…";
        public String hint = "";
        public String error = "";
        public final List<CodecOption> options = new ArrayList<>();
    }

    private static final int REQ_CDM_ASSOC = 1002;
    private static final int PRIORITY_HIGHEST = BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST; // 1_000_000
    private static final long SWITCH_TIMEOUT_MS = 4500L;

    private final Activity activity;
    private final Context appCtx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CodecState state = new CodecState();

    private BluetoothAdapter adapter;
    private BluetoothA2dp a2dp;
    private boolean started = false;
    private boolean binding = false;
    private boolean associating = false;
    private boolean pendingLaunched = false;
    private int switchGen = 0;

    private BluetoothDevice currentDevice;

    private final BluetoothProfile.ServiceListener profileListener = new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile != BluetoothProfile.A2DP) return;
            binding = false;
            if (proxy instanceof BluetoothA2dp) {
                a2dp = (BluetoothA2dp) proxy;
                refresh();
            }
        }

        @Override
        public void onServiceDisconnected(int profile) {
            if (profile != BluetoothProfile.A2DP) return;
            a2dp = null;
            binding = false;
            state.connected = false;
            state.switching = false;
            state.pendingType = -1;
            state.options.clear();
            state.statusLine = "A2DP reconnecting…";
            state.hint = "";
            notifyListener();
        }
    };

    public A2dpCodecController(Activity activity, Listener listener) {
        this.activity = activity;
        this.appCtx = activity.getApplicationContext();
        this.listener = listener;
        BluetoothManager bm = (BluetoothManager) appCtx.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
    }

    public CodecState getState() {
        return state;
    }

    public void start() {
        if (started) return;
        started = true;
        if (adapter == null) {
            state.statusLine = "Bluetooth not available on this device";
            notifyListener();
            return;
        }
        if (!hasConnectPermission()) {
            state.permissionMissing = true;
            state.statusLine = "Bluetooth permission needed";
            notifyListener();
            return;
        }
        if (!adapter.isEnabled()) {
            state.statusLine = "Turn on Bluetooth to switch codec";
            notifyListener();
            postRefresh(700);
            return;
        }
        bindProxy();
    }

    private void bindProxy() {
        if (a2dp != null || binding || adapter == null) return;
        state.permissionMissing = false;
        binding = true;
        try {
            if (!adapter.getProfileProxy(appCtx, profileListener, BluetoothProfile.A2DP)) {
                binding = false;
                state.statusLine = "A2DP profile unavailable";
                notifyListener();
            }
        } catch (SecurityException se) {
            binding = false;
            state.permissionMissing = true;
            state.statusLine = "Bluetooth permission needed";
            notifyListener();
        } catch (Throwable t) {
            binding = false;
            state.statusLine = "A2DP profile unavailable";
            notifyListener();
        }
    }

    public void close() {
        main.removeCallbacksAndMessages(null);
        switchGen++;
        if (a2dp != null && adapter != null) {
            try {
                adapter.closeProfileProxy(BluetoothProfile.A2DP, a2dp);
            } catch (Throwable ignored) {
            }
        }
        a2dp = null;
        binding = false;
        started = false;
    }

    public void refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(new Runnable() {
                @Override public void run() { refresh(); }
            });
            return;
        }
        if (!started) {
            start();
            return;
        }
        if (adapter == null) return;
        if (!hasConnectPermission()) {
            state.permissionMissing = true;
            state.connected = false;
            state.options.clear();
            state.statusLine = "Bluetooth permission needed";
            state.hint = "Grant Nearby devices access to control codec";
            notifyListener();
            return;
        }
        state.permissionMissing = false;
        if (!adapter.isEnabled()) {
            state.connected = false;
            state.options.clear();
            state.statusLine = "Turn on Bluetooth to switch codec";
            state.hint = "";
            postRefresh(900);
            notifyListener();
            return;
        }
        if (a2dp == null) {
            bindProxy();
            return;
        }
        List<BluetoothDevice> devices;
        try {
            devices = a2dp.getConnectedDevices();
        } catch (SecurityException se) {
            state.permissionMissing = true;
            state.statusLine = "Bluetooth permission needed";
            notifyListener();
            return;
        } catch (Throwable t) {
            devices = null;
        }
        BluetoothDevice device = pickHeadset(devices);
        if (device == null) {
            state.connected = false;
            state.needsAssociation = false;
            state.activeType = -1;
            state.pendingType = -1;
            state.activeName = "";
            state.activeDetail = "";
            state.options.clear();
            state.statusLine = "Connect SA-HP P10 over Bluetooth";
            state.hint = "";
            notifyListener();
            postRefresh(1500);
            return;
        }
        currentDevice = device;
        state.connected = true;
        readStatus(device);
        notifyListener();
    }

    private void postRefresh(long delayMs) {
        main.removeCallbacks(refreshRunnable);
        main.postDelayed(refreshRunnable, delayMs);
    }

    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() { refresh(); }
    };

    private void readStatus(BluetoothDevice device) {
        BluetoothCodecStatus status = null;
        try {
            status = getCodecStatus(device);
        } catch (SecurityException se) {
            if (isCdmDenial(se)) {
                state.needsAssociation = true;
                state.options.clear();
                state.options.add(new CodecOption(0, "SBC", "Classic · stable", false));
                state.options.add(new CodecOption(1, "AAC", "High quality", false));
                state.statusLine = "Codec access needs one-time approval";
                if (!state.switching) state.hint = "Tap SBC or AAC to allow access to " + deviceLabel(device);
                state.error = "";
            } else {
                state.error = "Bluetooth permission denied";
                state.statusLine = "Codec status unavailable";
                state.hint = state.error;
            }
            return;
        } catch (Throwable t) {
            state.error = "Could not read codec status";
            state.statusLine = "Codec status unavailable";
            state.hint = state.error;
            return;
        }
        if (status == null) {
            state.statusLine = "Reading A2DP codec…";
            postRefresh(600);
            return;
        }
        state.needsAssociation = false;
        state.error = "";
        state.activeType = -1;
        state.activeName = "";
        state.activeDetail = "";
        state.options.clear();
        BluetoothCodecConfig active = status.getCodecConfig();
        if (active != null) {
            state.activeType = active.getCodecType();
            state.activeName = codecName(active.getCodecType());
            state.activeDetail = detail(active);
        }
        List<BluetoothCodecConfig> caps = status.getCodecsSelectableCapabilities();
        if (caps != null) {
            List<BluetoothCodecConfig> copy = new ArrayList<>(caps);
            Collections.sort(copy, new Comparator<BluetoothCodecConfig>() {
                @Override public int compare(BluetoothCodecConfig a, BluetoothCodecConfig b) {
                    return Integer.compare(a.getCodecType(), b.getCodecType());
                }
            });
            for (BluetoothCodecConfig c : copy) {
                if (c == null) continue;
                state.options.add(new CodecOption(
                        c.getCodecType(),
                        codecName(c.getCodecType()),
                        capDetail(c),
                        active != null && c.getCodecType() == active.getCodecType()
                ));
            }
        }
        if (active != null) {
            state.statusLine = state.activeName + " · " + state.activeDetail;
            if (!state.switching && state.hint.isEmpty()) {
                state.hint = "Tap a codec to switch live over A2DP";
            }
        } else {
            state.statusLine = "Connected · waiting for A2DP";
            postRefresh(700);
        }
    }

    public void selectCodec(final int type) {
        if (state.permissionMissing || !hasConnectPermission()) {
            state.permissionMissing = true;
            state.hint = "Grant Nearby devices access to switch codec";
            notifyListener();
            return;
        }
        if (!state.connected || currentDevice == null) {
            refresh();
            return;
        }
        if (state.switching) return;
        if (state.activeType == type && !state.needsAssociation) return;

        final int gen = ++switchGen;
        state.pendingType = type;
        state.error = "";
        state.switching = true;
        state.hint = "Switching to " + codecName(type) + "…";
        notifyListener();

        if (state.needsAssociation) {
            state.hint = "Allow Spigen Pulse to access " + deviceLabel(currentDevice) + "…";
            notifyListener();
            requestAssociation(gen);
            return;
        }
        applyPreference(type, gen);
    }

    private void applyPreference(final int type, final int gen) {
        final BluetoothDevice device = currentDevice;
        if (device == null) {
            failSwitch("Headphones disconnected");
            return;
        }
        state.needsAssociation = false;
        try {
            BluetoothCodecStatus status = getCodecStatus(device);
            if (status == null) {
                failSwitch("Codec status unavailable");
                return;
            }
            BluetoothCodecConfig cap = findCapability(status, type);
            if (cap == null) {
                failSwitch(codecName(type) + " is not supported by this headset");
                return;
            }
            BluetoothCodecConfig pref = buildPreference(cap, type);
            if (!status.isCodecConfigSelectable(pref)) {
                failSwitch(codecName(type) + " configuration is not selectable");
                return;
            }
            setCodecConfigPreference(device, pref);
            state.hint = "Switching to " + codecName(type) + "…";
            notifyListener();
            pollSwitch(device, type, gen, SystemClock.uptimeMillis() + SWITCH_TIMEOUT_MS);
        } catch (SecurityException se) {
            if (isCdmDenial(se)) {
                state.needsAssociation = true;
                state.hint = "Allow Spigen Pulse to access " + deviceLabel(device) + "…";
                notifyListener();
                requestAssociation(gen);
            } else {
                failSwitch("Bluetooth permission denied");
            }
        } catch (Throwable t) {
            failSwitch("Codec switch failed: " + shortMessage(t));
        }
    }

    private void pollSwitch(final BluetoothDevice device, final int type, final int gen, final long deadline) {
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (gen != switchGen || !state.switching) return;
                BluetoothCodecStatus status = null;
                try {
                    status = getCodecStatus(device);
                } catch (Throwable ignored) {
                }
                if (status != null) {
                    BluetoothCodecConfig active = status.getCodecConfig();
                    if (active != null && active.getCodecType() == type) {
                        readStatus(device);
                        state.switching = false;
                        state.pendingType = -1;
                        state.error = "";
                        state.hint = "Active: " + state.activeName + " · " + state.activeDetail;
                        notifyListener();
                        return;
                    }
                }
                if (SystemClock.uptimeMillis() >= deadline) {
                    if (status != null) readStatus(device);
                    state.switching = false;
                    state.pendingType = -1;
                    if (state.activeType == type) {
                        state.error = "";
                        state.hint = "Active: " + state.activeName + " · " + state.activeDetail;
                    } else {
                        state.error = codecName(type) + " did not activate — try again or use System settings";
                        state.hint = state.error;
                    }
                    notifyListener();
                    return;
                }
                main.postDelayed(this, 200);
            }
        }, 200);
    }

    private void failSwitch(String message) {
        switchGen++;
        state.switching = false;
        state.pendingType = -1;
        state.error = message;
        state.hint = message;
        notifyListener();
    }

    // ── CompanionDeviceManager association ───────────────────────────────────

    private void requestAssociation(final int gen) {
        final BluetoothDevice device = currentDevice;
        if (device == null) {
            failSwitch("Headphones disconnected");
            return;
        }
        String address = device.getAddress();
        if (address == null || address.isEmpty()) {
            failSwitch("Headset Bluetooth address unavailable");
            return;
        }
        if (Build.VERSION.SDK_INT < 26) {
            failSwitch("Codec switching needs Android 8+ — use System settings");
            return;
        }
        CompanionDeviceManager cdm = (CompanionDeviceManager) appCtx.getSystemService(Context.COMPANION_DEVICE_SERVICE);
        if (cdm == null) {
            failSwitch("Companion device service unavailable");
            return;
        }
        if (isAssociated(cdm, address)) {
            state.needsAssociation = false;
            int target = state.pendingType;
            if (target >= 0) {
                applyPreference(target, gen);
            } else {
                state.switching = false;
                notifyListener();
            }
            return;
        }
        if (associating) return;
        associating = true;
        pendingLaunched = false;
        final String label = deviceLabel(device);
        try {
            AssociationRequest request = new AssociationRequest.Builder()
                    .addDeviceFilter(new BluetoothDeviceFilter.Builder().setAddress(address).build())
                    .setSingleDevice(true)
                    .setDisplayName(label)
                    .build();

            CompanionDeviceManager.Callback cb = new CompanionDeviceManager.Callback() {
                @Override
                public void onDeviceFound(IntentSender chooserLauncher) {
                    associating = false;
                    launchChooser(chooserLauncher);
                }

                @Override
                public void onAssociationPending(IntentSender intentSender) {
                    associating = false;
                    launchChooser(intentSender);
                }

                @Override
                public void onAssociationCreated(AssociationInfo info) {
                    associating = false;
                    onAssociated(gen);
                }

                @Override
                public void onFailure(CharSequence error) {
                    associating = false;
                    failSwitch("Approval needed to switch codec" + (error != null && error.length() > 0 ? ": " + error : ""));
                }
            };

            if (Build.VERSION.SDK_INT >= 33) {
                cdm.associate(request, appCtx.getMainExecutor(), cb);
            } else {
                cdm.associate(request, cb, main);
            }
        } catch (Throwable t) {
            associating = false;
            failSwitch("Could not open approval prompt: " + shortMessage(t));
        }
    }

    private void launchChooser(IntentSender sender) {
        if (sender == null || pendingLaunched) return;
        pendingLaunched = true;
        try {
            activity.startIntentSenderForResult(sender, REQ_CDM_ASSOC, null, 0, 0, 0);
        } catch (Throwable t) {
            pendingLaunched = false;
            failSwitch("Could not open approval prompt");
        }
    }

    /** Forward Activity.onActivityResult(); returns true when consumed. */
    public boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_CDM_ASSOC) return false;
        pendingLaunched = false;
        if (resultCode == Activity.RESULT_OK) {
            onAssociated(switchGen);
        } else {
            failSwitch("Approval cancelled — codec unchanged");
        }
        return true;
    }

    private void onAssociated(final int gen) {
        state.needsAssociation = false;
        refreshImmediate();
        int target = state.pendingType;
        if (target < 0) {
            target = state.activeType;
        }
        if (target >= 0 && state.switching) {
            main.postDelayed(new Runnable() {
                @Override public void run() {
                    if (gen != switchGen) return;
                    int t = state.pendingType;
                    if (t >= 0) applyPreference(t, gen);
                    else {
                        state.switching = false;
                        notifyListener();
                    }
                }
            }, 220);
        } else if (target >= 0) {
            // Association completed without a pending switch; just show status.
            state.switching = false;
            notifyListener();
        }
    }

    private void refreshImmediate() {
        refresh();
    }

    private boolean isAssociated(CompanionDeviceManager cdm, String address) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                List<AssociationInfo> infos = cdm.getMyAssociations();
                if (infos != null) {
                    for (AssociationInfo info : infos) {
                        if (info == null || info.getDeviceMacAddress() == null) continue;
                        if (address.equalsIgnoreCase(info.getDeviceMacAddress().toString())) return true;
                    }
                }
            } else {
                List<String> macs = cdm.getAssociations();
                if (macs != null) {
                    for (String mac : macs) {
                        if (mac != null && address.equalsIgnoreCase(mac)) return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ── Hidden A2DP API bridge ───────────────────────────────────────────────

    private BluetoothCodecStatus getCodecStatus(BluetoothDevice device) throws Exception {
        BluetoothA2dp proxy = a2dp;
        if (proxy == null) throw new IllegalStateException("A2DP not connected");
        Method m = BluetoothA2dp.class.getMethod("getCodecStatus", BluetoothDevice.class);
        try {
            return (BluetoothCodecStatus) m.invoke(proxy, device);
        } catch (java.lang.reflect.InvocationTargetException ite) {
            throw asException(ite.getCause());
        }
    }

    private void setCodecConfigPreference(BluetoothDevice device, BluetoothCodecConfig config) throws Exception {
        BluetoothA2dp proxy = a2dp;
        if (proxy == null) throw new IllegalStateException("A2DP not connected");
        Method m = BluetoothA2dp.class.getMethod("setCodecConfigPreference", BluetoothDevice.class, BluetoothCodecConfig.class);
        try {
            m.invoke(proxy, device, config);
        } catch (java.lang.reflect.InvocationTargetException ite) {
            throw asException(ite.getCause());
        }
    }

    private static Exception asException(Throwable t) {
        if (t instanceof SecurityException) return (SecurityException) t;
        if (t instanceof Exception) return (Exception) t;
        return new RuntimeException(t);
    }

    private static BluetoothCodecConfig buildPreference(BluetoothCodecConfig cap, int codecType) throws Exception {
        int sampleRate = pickRate(cap.getSampleRate());
        int bits = pickBits(cap.getBitsPerSample());
        int channel = pickChannel(cap.getChannelMode());
        Constructor<BluetoothCodecConfig> ctor = BluetoothCodecConfig.class.getDeclaredConstructor(
                int.class, int.class, int.class, int.class, int.class,
                long.class, long.class, long.class, long.class);
        ctor.setAccessible(true);
        return ctor.newInstance(
                codecType, PRIORITY_HIGHEST, sampleRate, bits, channel,
                cap.getCodecSpecific1(), cap.getCodecSpecific2(),
                cap.getCodecSpecific3(), cap.getCodecSpecific4());
    }

    private static int pickRate(int mask) {
        if ((mask & 0x2) != 0) return 0x2;   // 48 kHz
        if ((mask & 0x1) != 0) return 0x1;   // 44.1 kHz
        if ((mask & 0x8) != 0) return 0x8;   // 96 kHz
        if ((mask & 0x4) != 0) return 0x4;   // 88.2 kHz
        if ((mask & 0x20) != 0) return 0x20; // 192 kHz
        if ((mask & 0x10) != 0) return 0x10; // 176.4 kHz
        return mask & -mask;
    }

    private static int pickBits(int mask) {
        if ((mask & 0x1) != 0) return 0x1;   // 16-bit
        if ((mask & 0x2) != 0) return 0x2;   // 24-bit
        if ((mask & 0x4) != 0) return 0x4;   // 32-bit
        return mask & -mask;
    }

    private static int pickChannel(int mask) {
        if ((mask & 0x2) != 0) return 0x2;   // Stereo
        if ((mask & 0x1) != 0) return 0x1;   // Mono
        return mask & -mask;
    }

    private static BluetoothCodecConfig findCapability(BluetoothCodecStatus status, int type) {
        List<BluetoothCodecConfig> caps = status.getCodecsSelectableCapabilities();
        if (caps == null) return null;
        for (BluetoothCodecConfig c : caps) {
            if (c != null && c.getCodecType() == type) return c;
        }
        return null;
    }

    private static boolean isCdmDenial(SecurityException se) {
        String msg = se.getMessage();
        return msg != null && (msg.contains("CDM") || msg.contains("does not have a CDM association"));
    }

    private BluetoothDevice pickHeadset(List<BluetoothDevice> devices) {
        if (devices == null || devices.isEmpty()) return null;
        for (BluetoothDevice d : devices) {
            if (d == null) continue;
            String n = safeName(d);
            if (n != null && n.toUpperCase().contains("P10")) return d;
        }
        for (BluetoothDevice d : devices) {
            if (d != null) return d;
        }
        return null;
    }

    private boolean hasConnectPermission() {
        if (Build.VERSION.SDK_INT < 31) return true;
        try {
            return appCtx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String safeName(BluetoothDevice d) {
        try {
            return d.getName();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String deviceLabel(BluetoothDevice d) {
        String n = safeName(d);
        if (n != null && !n.isEmpty()) return n;
        try {
            return d.getAddress();
        } catch (Throwable t) {
            return "SA-HP P10";
        }
    }

    public static String codecName(int type) {
        switch (type) {
            case 0: return "SBC";
            case 1: return "AAC";
            case 2: return "aptX";
            case 3: return "aptX HD";
            case 4: return "LDAC";
            case 5: return "LC3";
            case 6: return "Opus";
            case 7: return "LHDC";
            case 8: return "aptX Adaptive";
            default: return "Codec " + type;
        }
    }

    private static String capDetail(BluetoothCodecConfig c) {
        boolean multi = (c.getSampleRate() & (c.getSampleRate() - 1)) != 0
                || (c.getBitsPerSample() & (c.getBitsPerSample() - 1)) != 0
                || (c.getChannelMode() & (c.getChannelMode() - 1)) != 0;
        if (multi) return "Supported by headset";
        return rateName(c.getSampleRate()) + " · " + bitsName(c.getBitsPerSample()) + " · " + channelName(c.getChannelMode());
    }

    private static String detail(BluetoothCodecConfig c) {
        return rateName(c.getSampleRate()) + " · " + bitsName(c.getBitsPerSample()) + " · " + channelName(c.getChannelMode());
    }

    private static String rateName(int v) {
        switch (v) {
            case 0x1: return "44.1 kHz";
            case 0x2: return "48 kHz";
            case 0x4: return "88.2 kHz";
            case 0x8: return "96 kHz";
            case 0x10: return "176.4 kHz";
            case 0x20: return "192 kHz";
            default: return "Auto";
        }
    }

    private static String bitsName(int v) {
        switch (v) {
            case 0x1: return "16-bit";
            case 0x2: return "24-bit";
            case 0x4: return "32-bit";
            default: return "Auto";
        }
    }

    private static String channelName(int v) {
        switch (v) {
            case 0x1: return "Mono";
            case 0x2: return "Stereo";
            default: return "Auto";
        }
    }

    private static String shortMessage(Throwable t) {
        String m = t.getMessage();
        if (m == null || m.isEmpty()) return t.getClass().getSimpleName();
        int nl = m.indexOf('\n');
        return nl > 0 ? m.substring(0, nl) : m;
    }

    private void notifyListener() {
        if (listener == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(new Runnable() {
                @Override public void run() {
                    if (listener != null) listener.onCodecState(state);
                }
            });
            return;
        }
        listener.onCodecState(state);
    }

}
