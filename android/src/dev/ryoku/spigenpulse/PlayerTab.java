package dev.ryoku.spigenpulse;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.PresetReverb;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Poweramp-style local music player module embedded in Spigen Pulse.
 */
public final class PlayerTab {
    interface Host {
        Context ctx();
        Activity act();
        ThemePalette theme();
        boolean legacy();
        int dp(int d);
        TextView label(String text, float size, int color, boolean bold, boolean mono);
        LinearLayout makeCard();
        Button makeChipButton(String text, View.OnClickListener onClick);
        Button makeGhostButton(String text, View.OnClickListener onClick);
        void styleChip(Button b, boolean active);
        void bounce(View v, float scale);
        void styleToggle(Button b, boolean on);
        void savePrefs();
        String pref(String key, String def);
        void putPref(String key, String val);
        void putPrefBool(String key, boolean val);
        boolean prefBool(String key, boolean def);
    }

    static final class Track {
        long id; String title; String artist; String album; String path; long duration; long albumId;
        String folder() {
            if (path == null) return "Unknown";
            int i = path.lastIndexOf('/');
            return i > 0 ? path.substring(0, i) : "Unknown";
        }
    }

    private final Host h;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Track> library = new ArrayList<>();
    private final List<Integer> queue = new ArrayList<>(); // indexes into library
    private int qi = -1;
    private boolean shuffle = false;
    private String repeat = "off"; // off/all/one
    private float speed = 1.0f;
    private MediaPlayer mp;
    private Equalizer eq;
    private BassBoost bass;
    private PresetReverb reverb;
    private boolean eqEnabled = true;
    private Runnable tick;
    private Runnable sleepRunnable;
    private long sleepAt = 0;

    private TextView titleLbl, artistLbl, albumLbl, timeLbl, durLbl, countLbl, statusLbl, lyricsLbl;
    private SeekBar seek;
    private Button playBtn, shuffleBtn, repeatBtn;
    private LinearLayout listHost;
    private EditText search;
    private String viewMode = "tracks"; // tracks/albums/artists/folders/queue
    private boolean seeking = false;

    public PlayerTab(Host host) { this.h = host; }

    public View build() {
        Context c = h.ctx();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(h.dp(16), h.dp(6), h.dp(16), h.dp(20));

        col.addView(h.label("POWERAMP PLAYER", 12, h.theme().fgDim, true, false));
        col.addView(space(6));

        LinearLayout now = h.makeCard();
        titleLbl = h.label("No track loaded", 22, h.theme().fg, true, false);
        artistLbl = h.label("Import/scan local music to start.", 13, h.theme().fgMuted, false, false);
        albumLbl = h.label("—", 12, h.theme().fgDim, false, true);
        now.addView(titleLbl);
        now.addView(artistLbl);
        now.addView(albumLbl);

        seek = new SeekBar(c);
        seek.setMax(1000);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = h.dp(10);
        now.addView(seek, slp);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && mp != null) timeLbl.setText(fmt((long)(progress/1000f*safeDur())));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                seeking = false;
                if (mp != null && safeDur() > 0) { try { mp.seekTo((int)(sb.getProgress()/1000f*safeDur())); } catch (Exception ignored) {} }
            }
        });

        LinearLayout tr = row();
        timeLbl = h.label("0:00", 12, h.theme().fgMuted, false, true);
        durLbl = h.label("0:00", 12, h.theme().fgMuted, false, true);
        durLbl.setGravity(Gravity.END);
        tr.addView(timeLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tr.addView(durLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        now.addView(tr);

        LinearLayout controls = row();
        controls.setGravity(Gravity.CENTER);
        shuffleBtn = h.makeGhostButton("Shuf", v -> { h.bounce(v,.9f); shuffle=!shuffle; syncButtons(); h.putPrefBool("pl_shuffle", shuffle); });
        Button prev = h.makeGhostButton("Prev", v -> { h.bounce(v,.9f); prev(); });
        playBtn = h.makeGhostButton("Play", v -> { h.bounce(v,.9f); playPause(); });
        Button next = h.makeGhostButton("Next", v -> { h.bounce(v,.9f); next(false); });
        repeatBtn = h.makeGhostButton("Rep", v -> { h.bounce(v,.9f); repeat = "off".equals(repeat)?"all":"all".equals(repeat)?"one":"off"; syncButtons(); h.putPref("pl_repeat", repeat); });
        for (Button b : new Button[]{shuffleBtn, prev, playBtn, next, repeatBtn}) {
            b.setTextSize(11f); b.setPadding(h.dp(10), h.dp(8), h.dp(10), h.dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(h.dp(2),h.dp(6),h.dp(2),0); controls.addView(b, lp);
        }
        now.addView(controls);

        LinearLayout speedRow = row();
        speedRow.setGravity(Gravity.CENTER_VERTICAL);
        speedRow.addView(h.label("Speed", 12, h.theme().fgMuted, false, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        for (final float sp : new float[]{0.75f,1.0f,1.25f,1.5f,2.0f}) {
            Button b = h.makeChipButton((sp==1.0f?"1.0":(sp==0.75f?"0.75":(sp==1.25f?"1.25":(sp==1.5f?"1.5":"2.0"))))+"x", v -> { h.bounce(v,.9f); setSpeed(sp); });
            b.setTag("speed_"+sp);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(h.dp(3),h.dp(6),h.dp(3),0); speedRow.addView(b, lp);
        }
        now.addView(speedRow);

        LinearLayout volRow = row();
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.addView(h.label("Volume", 12, h.theme().fgMuted, false, false));
        SeekBar vol = new SeekBar(c); vol.setMax(100); vol.setProgress(100);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); vlp.leftMargin=h.dp(8);
        volRow.addView(vol, vlp);
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) { if (fromUser && mp!=null) try{ float v=progress/100f; mp.setVolume(v,v);}catch(Exception ignored){} }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        now.addView(volRow);
        col.addView(now);

        LinearLayout tools = h.makeCard();
        tools.addView(h.label("LIBRARY", 12, h.theme().fgDim, true, false));
        LinearLayout toolRow = row();
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        Button scanBtn = h.makeGhostButton("Scan Device Music", v -> { h.bounce(v,.9f); scan(); });
        Button qAll = h.makeGhostButton("Queue All", v -> { h.bounce(v,.9f); queueAll(); });
        LinearLayout.LayoutParams t1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); t1.rightMargin=h.dp(8);
        toolRow.addView(scanBtn, t1); toolRow.addView(qAll);
        tools.addView(toolRow);
        statusLbl = h.label("No library loaded yet.", 12, h.theme().fgDim, false, true);
        statusLbl.setPadding(0,h.dp(8),0,0);
        tools.addView(statusLbl);

        search = new EditText(c);
        search.setHint("Search tracks / artists / albums / folders...");
        search.setTextColor(h.theme().fg); search.setHintTextColor(h.theme().fgDim);
        search.setSingleLine(true); search.setBackgroundColor(h.theme().block);
        search.setPadding(h.dp(12),h.dp(10),h.dp(12),h.dp(10));
        LinearLayout.LayoutParams se = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); se.topMargin=h.dp(10);
        tools.addView(search, se);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderList(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        LinearLayout modes = row();
        modes.setGravity(Gravity.CENTER_VERTICAL);
        String[][] ms = {{"tracks","Tracks"},{"albums","Albums"},{"artists","Artists"},{"folders","Folders"},{"queue","Queue"}};
        for (final String[] m : ms) {
            Button b = h.makeChipButton(m[1], v -> { h.bounce(v,.9f); viewMode=m[0]; renderList(); });
            b.setTag("vm_"+m[0]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0,h.dp(8),h.dp(6),0); modes.addView(b, lp);
        }
        tools.addView(modes);
        countLbl = h.label("0 tracks", 12, h.theme().fgDim, false, true);
        countLbl.setPadding(0,h.dp(8),0,h.dp(6));
        tools.addView(countLbl);
        listHost = new LinearLayout(c); listHost.setOrientation(LinearLayout.VERTICAL);
        tools.addView(listHost);
        col.addView(tools);

        LinearLayout fx = h.makeCard();
        fx.addView(h.label("POWERAMP FX / TIMER", 12, h.theme().fgDim, true, false));
        fx.addView(h.label("Playback uses Android MediaPlayer. Equalizer controls use system audiofx when available on this device.", 12, h.theme().fgMuted, false, false));
        LinearLayout trow = row();
        trow.addView(h.label("Sleep timer", 12, h.theme().fgMuted, false, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        for (final int mins : new int[]{0,15,30,45,60}) {
            Button b = h.makeChipButton(mins==0?"Off":mins+"m", v -> { h.bounce(v,.9f); setSleep(mins); });
            b.setTag("sleep_"+mins);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(h.dp(4),h.dp(8),0,0); trow.addView(b, lp);
        }
        fx.addView(trow);
        col.addView(fx);

        LinearLayout lyr = h.makeCard();
        lyr.addView(h.label("LYRICS / TRACK INFO", 12, h.theme().fgDim, true, false));
        lyricsLbl = h.label("No lyrics loaded. Put a .lrc file next to the track with same name.", 12, h.theme().fgMuted, false, true);
        lyricsLbl.setPadding(0,h.dp(8),0,0);
        lyr.addView(lyricsLbl);
        col.addView(lyr);

        restore();
        syncButtons();
        renderList();
        startTick();
        return col;
    }

    private void restore() {
        shuffle = h.prefBool("pl_shuffle", false);
        repeat = h.pref("pl_repeat", "off");
        try { speed = Float.parseFloat(h.pref("pl_speed", "1.0")); } catch (Exception ignored) { speed=1.0f; }
    }

    private void syncButtons() {
        h.styleChip(shuffleBtn, shuffle);
        h.styleChip(repeatBtn, !"off".equals(repeat));
        shuffleBtn.setText(shuffle ? "Shuf On" : "Shuf");
        repeatBtn.setText("one".equals(repeat) ? "Rep 1" : "all".equals(repeat) ? "Rep All" : "Rep");
        playBtn.setText(mp != null && mp.isPlaying() ? "Pause" : "Play");
    }

    private void setSpeed(float sp) {
        speed = sp;
        h.putPref("pl_speed", String.valueOf(sp));
        if (mp != null && Build.VERSION.SDK_INT >= 23) {
            try { PlaybackParams pp = mp.getPlaybackParams(); pp.setSpeed(sp); mp.setPlaybackParams(pp); } catch (Exception ignored) {}
        }
        syncButtons();
    }

    private void scan() {
        if (!hasAudioPerm()) { requestAudioPerm(); return; }
        library.clear();
        ContentResolver cr = h.ctx().getContentResolver();
        Uri uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] proj = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.ALBUM_ID};
        String sel = MediaStore.Audio.Media.IS_MUSIC + "!=0";
        try (Cursor cur = cr.query(uri, proj, sel, null, MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC")) {
            if (cur != null) {
                while (cur.moveToNext()) {
                    Track t = new Track();
                    t.id = cur.getLong(0);
                    t.title = nz(cur.getString(1), "Unknown Title");
                    t.artist = nz(cur.getString(2), "Unknown Artist");
                    t.album = nz(cur.getString(3), "Unknown Album");
                    t.path = cur.getString(4);
                    t.duration = cur.getLong(5);
                    t.albumId = cur.getLong(6);
                    library.add(t);
                }
            }
        } catch (Exception e) {
            statusLbl.setText("Scan failed: " + e.getMessage());
            return;
        }
        statusLbl.setText("Scanned " + library.size() + " tracks from device.");
        if (queue.isEmpty()) queueAll(); else renderList();
    }

    private void queueAll() {
        queue.clear();
        for (int i=0;i<library.size();i++) queue.add(i);
        if (qi < 0 && !queue.isEmpty()) qi = 0;
        renderList();
        if (current() != null && mp == null) loadCurrent(false);
    }

    private Track current() {
        if (qi < 0 || qi >= queue.size()) return null;
        int li = queue.get(qi);
        if (li < 0 || li >= library.size()) return null;
        return library.get(li);
    }

    private void playIndexInQueue(int newQi, boolean autoplay) {
        if (newQi < 0 || newQi >= queue.size()) return;
        qi = newQi;
        loadCurrent(autoplay);
        renderList();
    }

    private void loadCurrent(boolean autoplay) {
        Track t = current(); if (t == null) return;
        releasePlayer();
        mp = new MediaPlayer();
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setUsage(AudioAttributes.USAGE_MEDIA).build());
            Uri u = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, t.id);
            mp.setDataSource(h.ctx(), u);
            mp.setOnPreparedListener(p -> {
                attachFx();
                setSpeed(speed);
                if (autoplay) { try { p.start(); } catch (Exception ignored) {} }
                updateNow();
                syncButtons();
            });
            mp.setOnCompletionListener(p -> next(true));
            mp.prepareAsync();
            titleLbl.setText(t.title); artistLbl.setText(t.artist); albumLbl.setText(t.album + " · " + t.folder());
            loadLyrics(t);
        } catch (Exception e) {
            statusLbl.setText("Play failed: " + e.getMessage());
        }
    }

    private void attachFx() {
        if (mp == null) return;
        try { if (eq != null) eq.release(); } catch (Exception ignored) {}
        try { eq = new Equalizer(0, mp.getAudioSessionId()); eq.setEnabled(eqEnabled); } catch (Exception ignored) { eq = null; }
        try { if (bass != null) bass.release(); bass = new BassBoost(0, mp.getAudioSessionId()); bass.setEnabled(false);} catch (Exception ignored) { bass=null; }
        try { if (reverb != null) reverb.release(); reverb = new PresetReverb(0, mp.getAudioSessionId()); reverb.setEnabled(false);} catch (Exception ignored) { reverb=null; }
    }

    private void playPause() {
        Track t = current();
        if (t == null) { if (!queue.isEmpty()) playIndexInQueue(0,true); else scan(); return; }
        if (mp == null) { loadCurrent(true); return; }
        try {
            if (mp.isPlaying()) mp.pause(); else mp.start();
        } catch (Exception ignored) {}
        syncButtons(); updateNow();
    }

    private void next(boolean auto) {
        if (queue.isEmpty()) return;
        if (auto && "one".equals(repeat)) { if (mp!=null){ try{mp.seekTo(0); mp.start();}catch(Exception ignored){} } return; }
        if (shuffle) { qi = new Random().nextInt(queue.size()); playIndexInQueue(qi,true); return; }
        int n = qi + 1;
        if (n >= queue.size()) { if ("all".equals(repeat)) n=0; else { if(mp!=null){try{mp.pause(); mp.seekTo(0);}catch(Exception ignored){}} syncButtons(); return; } }
        playIndexInQueue(n,true);
    }

    private void prev() {
        if (mp != null && mp.getCurrentPosition() > 3000) { try{mp.seekTo(0);}catch(Exception ignored){} return; }
        if (queue.isEmpty()) return;
        int n = qi - 1; if (n < 0) n = "all".equals(repeat)?queue.size()-1:0;
        playIndexInQueue(n,true);
    }

    private void updateNow() {
        if (mp == null) return;
        try {
            int pos = mp.getCurrentPosition(); int dur = mp.getDuration();
            if (!seeking && dur > 0) seek.setProgress((int)(pos*1000f/dur));
            timeLbl.setText(fmt(pos)); durLbl.setText(fmt(dur));
        } catch (Exception ignored) {}
    }

    private void startTick() {
        tick = new Runnable() { @Override public void run() { updateNow(); main.postDelayed(this, 500); } };
        main.postDelayed(tick, 500);
    }

    private void renderList() {
        if (listHost == null) return;
        listHost.removeAllViews();
        String q = search != null && search.getText()!=null ? search.getText().toString().toLowerCase(Locale.ROOT).trim() : "";
        List<Track> show = new ArrayList<>();
        if ("queue".equals(viewMode)) {
            for (int idx : queue) if (idx>=0 && idx<library.size()) show.add(library.get(idx));
        } else if ("albums".equals(viewMode) || "artists".equals(viewMode) || "folders".equals(viewMode)) {
            Map<String,Integer> groups = new HashMap<>();
            for (Track t : library) {
                String k = "albums".equals(viewMode)?t.album:"artists".equals(viewMode)?t.artist:t.folder();
                groups.put(k, groups.getOrDefault(k,0)+1);
            }
            List<String> keys = new ArrayList<>(groups.keySet());
            Collections.sort(keys, String.CASE_INSENSITIVE_ORDER);
            int shown=0;
            for (final String k : keys) {
                if (!q.isEmpty() && !k.toLowerCase(Locale.ROOT).contains(q)) continue;
                Button b = h.makeGhostButton(k + " (" + groups.get(k) + ")", v -> {
                    queue.clear();
                    for (int i=0;i<library.size();i++) {
                        Track t=library.get(i); String kk="albums".equals(viewMode)?t.album:"artists".equals(viewMode)?t.artist:t.folder();
                        if (k.equals(kk)) queue.add(i);
                    }
                    qi=0; viewMode="queue"; loadCurrent(true); renderList();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin=h.dp(6); listHost.addView(b, lp);
                if (++shown >= 200) break;
            }
            countLbl.setText(keys.size() + " groups · " + library.size() + " tracks");
            return;
        } else {
            show.addAll(library);
        }
        if (!q.isEmpty()) {
            List<Track> f = new ArrayList<>();
            for (Track t : show) {
                String hay = (t.title+" "+t.artist+" "+t.album+" "+t.folder()).toLowerCase(Locale.ROOT);
                if (hay.contains(q)) f.add(t);
            }
            show = f;
        }
        int limit = Math.min(show.size(), 300);
        for (int i=0;i<limit;i++) {
            final Track t = show.get(i);
            final int libIndex = library.indexOf(t);
            Button b = h.makeGhostButton(t.title + " — " + t.artist, v -> {
                queue.clear(); for(int j=0;j<library.size();j++) queue.add(j);
                qi = queue.indexOf(libIndex);
                if (qi < 0) qi = 0;
                viewMode="queue";
                loadCurrent(true); renderList();
            });
            b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            b.setAllCaps(false);
            b.setMaxLines(2);
            b.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin=h.dp(6); listHost.addView(b, lp);
        }
        countLbl.setText(show.size() + " tracks" + (library.isEmpty()?"":" · " + library.size()+" in library"));
    }

    private void loadLyrics(Track t) {
        if (lyricsLbl == null || t == null || t.path == null) return;
        try {
            File f = new File(t.path);
            String base = f.getName().replaceFirst("\\.[^.]+$", "");
            File lrc = new File(f.getParentFile(), base + ".lrc");
            if (!lrc.exists()) { lyricsLbl.setText("No .lrc lyrics for this track.\n" + t.path); return; }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new FileReader(lrc))) {
                String line; int n=0; while ((line=br.readLine())!=null && n<120) { sb.append(line.replaceAll("\\[[^\\]]+\\]", "").trim()).append('\n'); n++; }
            }
            String out = sb.toString().trim();
            lyricsLbl.setText(out.isEmpty()?"(Empty lyrics file)":out);
        } catch (Exception e) {
            lyricsLbl.setText("Lyrics read failed: " + e.getMessage());
        }
    }

    private void setSleep(int mins) {
        if (sleepRunnable != null) main.removeCallbacks(sleepRunnable);
        sleepAt = 0;
        if (mins <= 0) { statusLbl.setText("Sleep timer off."); return; }
        sleepAt = System.currentTimeMillis() + mins*60L*1000L;
        statusLbl.setText("Sleep timer: " + mins + " min.");
        sleepRunnable = () -> { if (mp!=null) try{mp.pause();}catch(Exception ignored){} syncButtons(); statusLbl.setText("Sleep timer stopped playback."); };
        main.postDelayed(sleepRunnable, mins*60L*1000L);
    }

    private boolean hasAudioPerm() {
        if (Build.VERSION.SDK_INT >= 33) return h.ctx().checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED;
        return h.ctx().checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }
    private void requestAudioPerm() {
        if (Build.VERSION.SDK_INT >= 33) h.act().requestPermissions(new String[]{Manifest.permission.READ_MEDIA_AUDIO}, 2002);
        else h.act().requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 2002);
    }

    public void onRequestPermissionsResult(int requestCode, int[] grantResults) {
        if (requestCode == 2002) {
            if (grantResults.length>0 && grantResults[0]==PackageManager.PERMISSION_GRANTED) scan();
            else Toast.makeText(h.ctx(), "Audio permission needed to scan local music", Toast.LENGTH_LONG).show();
        }
    }

    public void onDestroy() {
        if (tick != null) main.removeCallbacks(tick);
        if (sleepRunnable != null) main.removeCallbacks(sleepRunnable);
        releasePlayer();
    }
    private void releasePlayer() {
        if (mp != null) { try{mp.stop();}catch(Exception ignored){} try{mp.release();}catch(Exception ignored){} mp=null; }
        try{ if (eq!=null) eq.release(); }catch(Exception ignored){} eq=null;
        try{ if (bass!=null) bass.release(); }catch(Exception ignored){} bass=null;
        try{ if (reverb!=null) reverb.release(); }catch(Exception ignored){} reverb=null;
    }
    private int safeDur() { try { return mp!=null?mp.getDuration():0; } catch(Exception e){ return 0; } }
    private static String fmt(long ms) { if (ms<0) ms=0; long s=ms/1000; return String.format(Locale.US, "%d:%02d", s/60, s%60); }
    private static String nz(String s, String d) { return (s==null||s.trim().isEmpty())?d:s; }
    private LinearLayout row() { LinearLayout l=new LinearLayout(h.ctx()); l.setOrientation(LinearLayout.HORIZONTAL); return l; }
    private View space(int dp) { View v=new View(h.ctx()); v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h.dp(dp))); return v; }
}
