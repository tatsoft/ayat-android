package com.gathin.ayat.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Html;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.ScaleGestureDetector;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Gesture-first Quran reader: RTL/LTR aware, single-language UI, Shia tafsir, full audio chain. */
public class MainActivity extends Activity {
    private static final String PREF = "m";
    private static final String BASE = "http://192.168.3.41:8100/ayatq/%03d/%03d%03d.mp3";
    private static final String TAFSIR_URL = "https://quran.inoor.ir/fa/ayah/%d/%d/commentary";
    private static final String AMTHAL = "الأمثل في تفسیر کتاب الله المنزل";
    private static final String TAFSIR_SRC = "tafsir_src";
    private static final String LOCAL_DATA = "amthal_full.jsonl";
    private static final String LOCAL_INDEX = "amthal_offsets.txt";
    private static final int GOLD = 0xFFE8C87A, CREAM = 0xFFF5F0E1, INK = 0xFF0A1A12;

    private QuranData data;
    private Map<String, String[]> en;
    private Map<String, String[]> tajweed;
    private Map<String, String[]> getEnMap() throws Exception {
        if (en == null) {
            en = readMap("quran-en.json");
        }
        return en;
    }

    private Map<String, String[]> getTajweedMap() throws Exception {
        if (tajweed == null) {
            tajweed = readMap("quran-tajweed.json");
        }
        return tajweed;
    }
    private SharedPreferences prefs;
    private final ExecutorService net = Executors.newFixedThreadPool(4);
    private MediaPlayer mp;
    private List<QuranData.Ayah> pool = new ArrayList<>();
    private int index = 0;
    private boolean playing;
    private TextView arabic, ref, now, counter, playBtn;
    private ProgressBar progress;
    private final int[] sizes = {18, 22, 26, 30, 36, 44, 56, 72};
    private final int[] tafsirSizes = {12, 14, 16, 18, 21, 24, 28, 32, 38};
    private final Queue<Integer> audioQueue = new ArrayDeque<>();
    // opt-in intro state (000 is a settings folder, not part of the recitation)
    private boolean introIstiDone;
    private int introBasSurah = -1;
    private final Set<String> warmed = new HashSet<>();
    private final Map<String, MediaPlayer> cache = new HashMap<>();
    private final Map<String, Integer> durations = new HashMap<>(); // "surah:ayah" -> ms
    private int shownSurah = -1; // basmalah plays only when a NEW surah begins
    private int gen = 0; // invalidates a chain when the user changes ayah manually
    private long lastNav = 0; // debounce: one ayah per gesture burst
    private int lastDir = 0;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private Runnable tick;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(PREF, MODE_PRIVATE);
        try {
            data = QuranData.load(this);
            en = readMap("quran-en.json");
            tajweed = readMap("quran-tajweed.json");
            loadDurations();
        } catch (Exception e) {
            Toast.makeText(this, tr("Data failed to load", "تعذّر تحميل البيانات"), Toast.LENGTH_LONG).show();
            finish(); return;
        }
        pool = new ArrayList<>(data.all);
        setContentView(buildUi());
        show(0);
    }
    @Override protected void onDestroy() { super.onDestroy(); stop(); net.shutdownNow(); }

    /** The UI is never bilingual: pick exactly one string by the chosen language. */
    private boolean ar() { return "ar".equals(prefs.getString("lang", "ar")); }
    private String tr(String english, String arabicText) { return ar() ? arabicText : english; }

    private Map<String, String[]> readMap(String file) throws Exception {
        InputStream in = getAssets().open(file);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        JSONObject root = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        Map<String, String[]> map = new HashMap<>();
        for (int s = 1; s <= 114; s++) {
            JSONArray a = root.getJSONArray(String.valueOf(s));
            String[] v = new String[a.length()];
            for (int i = 0; i < a.length(); i++) v[i] = a.getString(i);
            map.put(String.valueOf(s), v);
        }
        return map;
    }

    /** Audio timings from quran-index.json: file N = ayah N−1; duration per ayah. */
    private void loadDurations() throws Exception {
        InputStream in = getAssets().open("audio-timings.json");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        JSONObject root = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        for (Iterator<String> it = root.keys(); it.hasNext(); ) {
            String key = it.next();
            durations.put(key, root.getInt(key));
        }
    }

    // ---------- UI ----------
    private View buildUi() {
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { showTafsir(); return true; }
            @Override public void onLongPress(MotionEvent e) { search(); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) < 80 || Math.abs(vx) < Math.abs(vy)) return false;
                // RTL: swipe right = next. LTR: swipe left = next (as the TV app).
                step((vx > 0) == ar() ? 1 : -1);
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { toggle(); return true; }
        });
        final float[] pinch = {1f};
        ScaleGestureDetector scale = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                pinch[0] *= d.getScaleFactor();
                int cur = prefs.getInt("size", 30);
                if (pinch[0] > 1.18f) { setAyahSize(stepSize(cur, 1, sizes)); pinch[0] = 1f; return true; }
                if (pinch[0] < 0.84f) { setAyahSize(stepSize(cur, -1, sizes)); pinch[0] = 1f; return true; }
                return true;
            }
        });

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundResource(R.drawable.bg_app);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        // Gesture listener owns the root: swipes work everywhere except the bottom bar.
        final GestureDetector detector = gd;
        root.setOnTouchListener((v, e) -> {
            scale.onTouchEvent(e);
            if (scale.isInProgress()) return true;
            return detector.onTouchEvent(e);
        });

        ref = txt(GOLD, 20, true); ref.setGravity(Gravity.CENTER); ref.setPadding(0, 16, 0, 8);
        arabic = txt(CREAM, 30, false);
        arabic.setGravity(Gravity.CENTER); // ayah text centred in the remaining space
        arabic.setLineSpacing(14, 1.6f); arabic.setPadding(40, 24, 40, 24);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true); // center short ayahs, scroll long ones
        // Vertical drags scroll the ayah; horizontal swipes still change ayah.
        final float[] sx = new float[1], sy = new float[1];
        final boolean[] deciding = {false}, vertical = {false};
        scroll.setOnTouchListener((v, e) -> {
            scale.onTouchEvent(e);
            if (scale.isInProgress()) return true;
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                sx[0] = e.getX(); sy[0] = e.getY();
                deciding[0] = true; vertical[0] = false;
                detector.onTouchEvent(e);
                return false; // let ScrollView keep the option to scroll
            }
            boolean consume = false;
            if (deciding[0] && act == MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - sx[0], dy = e.getY() - sy[0];
                if (Math.abs(dx) > 12f && Math.abs(dx) > Math.abs(dy)) {
                    deciding[0] = false; consume = true; // horizontal page swipe
                } else if (Math.abs(dy) > 12f && Math.abs(dy) > Math.abs(dx)) {
                    deciding[0] = false; vertical[0] = true; // vertical text scroll
                    MotionEvent cancel = MotionEvent.obtain(e);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    detector.onTouchEvent(cancel); // abort tap/fling tracking
                    cancel.recycle();
                }
            }
            if (!vertical[0]) detector.onTouchEvent(e);
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) deciding[0] = false;
            return consume;
        });
        scroll.addView(arabic, new ScrollView.LayoutParams(-1, -2));
        now = txt(GOLD, 13, false); now.setGravity(Gravity.CENTER); now.setPadding(0, 6, 0, 2);
        counter = txt(0xFF9FB5A8, 12, false); counter.setGravity(Gravity.CENTER);
        content.addView(ref, lp());
        View titleRule = new View(this);
        titleRule.setBackgroundColor(GOLD);
        content.addView(titleRule, new LinearLayout.LayoutParams(-1, 2));
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000); progress.setProgress(0);
        progress.getProgressDrawable().setColorFilter(GOLD, android.graphics.PorterDuff.Mode.SRC_IN);
        content.addView(now, lp()); content.addView(progress,
                new LinearLayout.LayoutParams(-1, 6)); content.addView(counter, lp());
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        // BottomAppBar: icon + small caption, seven equal items, RTL aware.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(0xF20A1A12);
        bar.setLayoutDirection(ar() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        String prev = "‹", next = "›";
        LinearLayout settingsBtn = action("⚙", tr("Settings", "الإعدادات"), v -> settings());
        LinearLayout searchBtn = action("⌕", tr("Search", "البحث"), v -> search());
        LinearLayout surahsBtn = action("☰", tr("Surahs", "السور"), v -> surahs());
        LinearLayout tafsirBtn = action("❝", tr("Tafsir", "التفسير"), v -> showTafsir());
        LinearLayout prevBtn = action(prev, tr("Previous", "السابق"), v -> step(-1));
        LinearLayout playButton = action(ar() ? "◀" : "▶", tr("Play", "تشغيل"), v -> toggle());
        LinearLayout nextBtn = action(next, tr("Next", "التالي"), v -> step(1));
        playBtn = (TextView) playButton.getTag();
        LinearLayout[] items = ar()
                ? new LinearLayout[]{settingsBtn, searchBtn, prevBtn, playButton, nextBtn, surahsBtn, tafsirBtn}
                : new LinearLayout[]{tafsirBtn, surahsBtn, nextBtn, playButton, prevBtn, searchBtn, settingsBtn};
        for (LinearLayout b : items) {
            b.setLayoutParams(new LinearLayout.LayoutParams(0, 116, 1f));
            bar.addView(b);
        }
        // Thin gold divider separating the reading area from the bottom bar.
        View divider = new View(this);
        divider.setBackgroundColor(GOLD);
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.addView(divider, new LinearLayout.LayoutParams(-1, 3));
        bottom.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        return root;
    }

    private TextView txt(int color, float size, boolean bold) {
        TextView t = new TextView(this);
        t.setTextColor(color); t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private LinearLayout.LayoutParams lp() { return new LinearLayout.LayoutParams(-1, -2); }

    /** Display numbers with Arabic-Indic digits while the Arabic UI is active. */
    private String n(int value) {
        String s = String.valueOf(value);
        if (!ar()) return s;
        StringBuilder out = new StringBuilder(s.length());
        for (char c : s.toCharArray())
            out.append(c >= '0' && c <= '9' ? (char) ('٠' + (c - '0')) : c);
        return out.toString();
    }

    private TextView btn(String label, View.OnClickListener l) {
        TextView t = txt(GOLD, 26, true);
        t.setText(label); t.setGravity(Gravity.CENTER);
        t.setBackgroundResource(R.drawable.fab_bg);
        t.setOnClickListener(l);
        return t;
    }
    /** Small utility label for the second row of the wide bar. */
    private TextView tool(String label, View.OnClickListener l) {
        TextView t = txt(0xFFD8C9A0, 13, true);
        t.setText(label); t.setPadding(8, 4, 8, 4); t.setOnClickListener(l);
        return t;
    }

    private void show(int i) {
        if (pool.isEmpty()) return;
        index = (i + pool.size()) % pool.size();
        QuranData.Ayah a = pool.get(index);
        QuranData.Surah s = data.surahs.get(a.surah - 1);
        ref.setText((ar() ? s.name : s.english) + "  " + n(a.surah) + ":" + n(a.number));
        // Single source of truth: quran.json (plain text). Tajweed is an optional
        // display layer — never a second source for the ayah order/numbering.
        boolean useTajweed = ar() && prefs.getBoolean("tajweed", false);
        String[] t = useTajweed ? tajweed.get(String.valueOf(a.surah))
                                : en.get(String.valueOf(a.surah));
        arabic.setText(t != null && !ar() && a.number - 1 < t.length ? t[a.number - 1] : a.text);
        arabic.setTextSize(prefs.getInt("size", 30));
        counter.setText(n(index + 1) + " / " + n(pool.size()));
        now.setText("");
        updatePlayBtn();
    }
    /** Next/previous allowed text size, clamped to the array bounds. */
    private int stepSize(int cur, int dir, int[] arr) {
        int i = 0;
        for (int k = 0; k < arr.length; k++) if (Math.abs(arr[k] - cur) <= Math.abs(arr[i] - cur)) i = k;
        return arr[Math.max(0, Math.min(arr.length - 1, i + dir))];
    }

    private void setAyahSize(int sz) {
        prefs.edit().putInt("size", sz).apply();
        show(index);
    }

    private void setTafsirSize(int sz, TextView body) {
        prefs.edit().putInt("tafsir_size", sz).apply();
        body.setTextSize(sz);
    }

    /** BottomAppBar item: icon over a small caption, both in one clickable view. */
    private LinearLayout action(String icon, String caption, View.OnClickListener l) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        TextView a = txt(GOLD, 24, true);
        a.setText(icon); a.setGravity(Gravity.CENTER);
        TextView c = txt(0xFFD8C9A0, 11, false);
        c.setText(caption); c.setGravity(Gravity.CENTER);
        box.addView(a, new LinearLayout.LayoutParams(-1, -2));
        box.addView(c, new LinearLayout.LayoutParams(-1, -2));
        box.setOnClickListener(l);
        box.setTag(a); // keep the icon view for play/pause label updates
        return box;
    }
    private void updatePlayBtn() {
        if (playBtn != null) playBtn.setText(playing ? "❚❚" : (ar() ? "◀" : "▶"));
    }
    private void step(int d) {
        long now = System.currentTimeMillis();
        // Ignore duplicate flings from the same gesture burst (different direction
        // is always allowed, so two deliberate swipes never get swallowed).
        if (d == lastDir && now - lastNav < 250) return;
        lastNav = now; lastDir = d;
        // Capture before stop(): stop() clears `playing`, so checking it after
        // stop() would never resume. Keep the recitation running on the newly
        // selected ayah instead of silently stopping at the previous ayah.
        boolean wasPlaying = playing;
        stop(); show(index + d);
        if (wasPlaying) play();
    }
    private void toggle() { if (playing) stop(); else play(); }
    private void resize(int d) {
        int[] v = sizes; int cur = prefs.getInt("size", 30), best = 0;
        for (int i = 0; i < v.length; i++) if (Math.abs(v[i] - cur) < Math.abs(v[best] - cur)) best = i;
        int next = Math.max(0, Math.min(v.length - 1, best + d));
        prefs.edit().putInt("size", v[next]).apply(); show(index);
    }
    private void toggleLang() {
        prefs.edit().putString("lang", ar() ? "en" : "ar").apply();
        show(index); rebuildBar();
        Toast.makeText(this, ar() ? "العربية" : "English", Toast.LENGTH_SHORT).show();
    }
    /** Rebuild labels when language changes so no stale bilingual text remains. */
    private void rebuildBar() {
        setContentView(buildUi());
        show(index);
    }

    // ---------- audio: isti'adha (once) -> basmalah -> ayah, preloaded + synced ----------
    private String url(int surah, int fileNum) {
        String base = prefs.getString("base", BASE);
        if (base.contains("%04d/%03d.mp3")) base = BASE; // migrate old two-placeholder layout
        int prefix = surah == 0 ? 0 : surah; // 0000/000xxx.mp3 = shared intros
        if ("local".equals(prefs.getString("src", "network"))) {
            String dir = prefs.getString("dir", "");
            String rel = String.format("%03d/%03d%03d.mp3", prefix, prefix, fileNum);
            return dir.isEmpty() ? "" : (dir.startsWith("/") ? "file://" : "") + dir + (dir.endsWith("/") ? "" : "/") + rel;
        }
        return String.format(base, prefix, prefix, fileNum);
    }

    /** Prepare the ayah clip off the UI thread. Isti'adha/basmalah are bundled assets. */
    private void warm(int surah, int file, Runnable onReady) {
        net.execute(() -> {
            String u = url(surah, file);
            MediaPlayer p = new MediaPlayer();
            try {
                if (!u.isEmpty()) {
                    p.setDataSource(u); p.setAudioStreamType(AudioManager.STREAM_MUSIC);
                    p.prepare();
                    String key = surah + ":" + file;
                    synchronized (cache) { cache.put(key, p); warmed.add(key); }
                }
            } catch (Exception e) { try { p.release(); } catch (Exception ignored) {} }
            runOnUiThread(onReady);
        });
    }

    private void play() {
        if (pool.isEmpty()) return;
        gen++; // this chain is the only one allowed to auto-advance now
        final int myGen = gen;
        QuranData.Ayah a = pool.get(index);
        playing = true; updatePlayBtn(); syncText(null);
        // 000/000000.mp3 = isti'adha, 000/000001.mp3 = basmalah — opt-in only.
        // File numbering in 001..114: file N == ayah N for every surah.
        // -1/-2 are queue markers for the shared intro files (surah 0).
        List<Integer> chain = new ArrayList<>();
        if (prefs.getBoolean("isti", false) && !introIstiDone) chain.add(-1);
        if (prefs.getBoolean("bas", false) && a.surah != 9 && introBasSurah != a.surah) chain.add(-2);
        chain.add(a.number);
        audioQueue.clear(); audioQueue.addAll(chain);
        if (!warmed.contains(a.surah + ":" + a.number)) {
            warm(a.surah, a.number, () -> { if (playing && myGen == gen) nextClip(); });
        } else nextClip();
    }

    private void nextClip() {
        if (!playing) return;
        Integer item = audioQueue.poll();
        if (item == null) { finishChain(gen); return; }
        QuranData.Ayah a = pool.get(index);
        int surah = a.surah, file;
        String label;
        if (item == -1) { surah = 0; file = 0; introIstiDone = true; label = tr("Isti'adha", "الاستعاذة"); }
        else if (item == -2) { surah = 0; file = 1; label = tr("Basmalah", "البسملة"); introBasSurah = a.surah; }
        else { file = item; label = tr("Recitation", "التلاوة"); }
        playClip(surah, file, label, gen);
    }

    /** Keep the visible ayah in step with the recitation clip. */
    private void syncText(Integer file) {
        if (tick != null) { ticker.removeCallbacks(tick); tick = null; }
        arabic.setTextColor(file == null || file == 0 ? CREAM : GOLD);
        now.setText(file == null ? "" : "♪ " + (file == 0 ? tr("Isti'adha", "الاستعاذة") : tr("Recitation", "التلاوة")));
        if (file == null || file == 0) { progress.setProgress(0); return; } // 0000 intro
        // Audio set: file N == ayah N for every surah (including At-Tawbah).
        QuranData.Ayah a = pool.get(index);
        final int ayah = file;
        final int ms = durations.containsKey(a.surah + ":" + ayah)
                ? durations.get(a.surah + ":" + ayah) : 0;
        if (ms <= 0) return;
        final long end = System.currentTimeMillis() + ms;
        tick = new Runnable() {
            @Override public void run() {
                if (!playing) return;
                long left = end - System.currentTimeMillis();
                progress.setProgress((int) (1000L * (ms - Math.max(0, left)) / ms));
                if (left <= 0) { arabic.setTextColor(CREAM); return; }
                ticker.postDelayed(this, 100);
            }
        };
        ticker.postDelayed(tick, 100);
    }

    private void finishChain(int chainGen) {
        // A manual step invalidates the chain (gen++ in stop()). Never finish an
        // abandoned chain — that was forcing playback to "catch up" to the end.
        if (chainGen != gen || !playing) return;
        // Same as the TV app: the clip's completion is the only clock.
        boolean auto = prefs.getBoolean("auto", true);
        if (auto && index + 1 < pool.size()) {
            // Advance directly: step()->stop() would bump gen and cancel this chain.
            stopAudioOnly(); show(index + 1); play(); return;
        }
        stop();
    }

    private void playClip(int surah, int fileNum, String label, int chainGen) {
        stopAudioOnly();
        playing = true; updatePlayBtn();
        syncText(surah == 0 ? null : fileNum); // intro files must not move the ayah text/progress
        mp = new MediaPlayer();
        mp.setOnCompletionListener(m -> {
            if (chainGen != gen || !playing) return;
            nextClip();
        });
        mp.setOnErrorListener((m, w, e) -> {
            Toast.makeText(this, tr("Audio failed — check source", "تعذّر الصوت — تحقق من المصدر"), Toast.LENGTH_LONG).show();
            stop(); return true;
        });
        try {
            if (fileNum == 0) {
                // The only shared intro file lives in /0000/ (not per surah).
                String u = url(0, fileNum);
                if (u.isEmpty()) { Toast.makeText(this, tr("Set the audio source", "حدّد مصدر الصوت"), Toast.LENGTH_LONG).show(); stop(); return; }
                mp.setDataSource(u); mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                mp.setOnPreparedListener(m -> { try { m.start(); } catch (Exception ignored) {} });
                mp.prepareAsync();
            } else {
                MediaPlayer cached;
                synchronized (cache) { cached = cache.get(surah + ":" + fileNum); }
                if (cached != null) {
                    mp.release(); mp = cached;
                    mp.seekTo(0);
                    final int g = chainGen;
                    mp.setOnCompletionListener(m -> { if (g == gen && playing) nextClip(); });
                    mp.start();
                } else {
                    String u = url(surah, fileNum);
                    if (u.isEmpty()) { Toast.makeText(this, tr("Set the audio source", "حدّد مصدر الصوت"), Toast.LENGTH_LONG).show(); stop(); return; }
                    mp.setDataSource(u); mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                    mp.setOnPreparedListener(m -> { try { m.start(); } catch (Exception ignored) {} });
                    mp.prepareAsync();
                }
            }
        } catch (Exception e) { stop(); Toast.makeText(this, tr("Cannot play", "لا يمكن التشغيل"), Toast.LENGTH_LONG).show(); }
    }
    private void stopAudioOnly() {
        if (mp != null) {
            try { mp.setOnCompletionListener(null); if (mp.isPlaying()) mp.stop(); } catch (Exception ignored) {}
            synchronized (cache) { if (!cache.containsValue(mp)) mp.release(); }
            mp = null;
        }
        now.setText("");
    }
    private void stop() {
        gen++; // invalidate any in-flight chain (manual nav / pause)
        if (tick != null) { ticker.removeCallbacks(tick); tick = null; }
        stopAudioOnly(); playing = false; audioQueue.clear(); updatePlayBtn(); syncText(null);
    }

    // ---------- dialogs ----------
    private LinearLayout dialogBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(INK);
        box.setPadding(32, 24, 32, 24);
        return box;
    }
    /** Centred, gold title used by every popup in the app. */
    private TextView dialogTitle(String title) {
        TextView t = txt(GOLD, 18, true);
        t.setText(title);
        t.setGravity(Gravity.CENTER);
        t.setPadding(24, 18, 24, 14);
        return t;
    }

    /** Consistent size/background/dimming for every popup. */
    private AlertDialog styleDialog(AlertDialog d) {
        Window w = d.getWindow();
        if (w != null) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            w.setBackgroundDrawableResource(R.drawable.dialog_bg);
            w.setLayout((int) (dm.widthPixels * 0.92), (int) (dm.heightPixels * 0.78));
            w.setDimAmount(0.78f);
            // Recolour the Holo title divider from its default blue to the app gold.
            int id = getResources().getIdentifier("titleDivider", "id", "android");
            if (id == 0) id = getResources().getIdentifier("titleDivider", "id", "com.android.internal");
            if (id != 0) {
                View rule = w.getDecorView().findViewById(id);
                if (rule != null) rule.setBackgroundColor(GOLD);
            }
        }
        return d;
    }

    /** Gold outlined button used by popups, matching the Settings controls. */
    private TextView pill(String text, int size, View.OnClickListener click) {
        TextView t = txt(GOLD, size, true);
        t.setText(text); t.setGravity(Gravity.CENTER);
        t.setBackgroundResource(R.drawable.fab_bg);
        t.setPadding(16, 12, 16, 12);
        if (click != null) t.setOnClickListener(click);
        return t;
    }

    /** Shared popup shell: dark scroll area + gold action buttons pinned to the bottom. */
    private View dialogShell(View content, View actions) {
        content.setBackgroundColor(INK);
        int extra = (int) (50 * getResources().getDisplayMetrics().density);
        content.setPadding(content.getPaddingLeft(), content.getPaddingTop(),
                content.getPaddingRight(), content.getPaddingBottom() + extra);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(INK);
        sv.setPadding(0, 0, 0, extra);
        sv.addView(content);
        FrameLayout root = new FrameLayout(this);
        root.setMinimumHeight((int) (getResources().getDisplayMetrics().heightPixels * 0.70));
        sv.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        root.addView(sv);
        root.addView(actions, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        return root;
    }

    private LinearLayout closeActions(final AlertDialog[] holder) {
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER);
        actions.addView(pill(tr("Close", "إغلاق"), 15, v -> holder[0].dismiss()),
                new LinearLayout.LayoutParams(-2, -2));
        return actions;
    }

    private AlertDialog showDialog(String title, View view) {
        final AlertDialog[] holder = new AlertDialog[1];
        holder[0] = new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog)
                .setCustomTitle(dialogTitle(title))
                .setView(dialogShell(view, closeActions(holder))).create();
        holder[0].show();
        return styleDialog(holder[0]);
    }

    private void surahs() {
        LinearLayout box = dialogBox(), list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        final AlertDialog[] holder = new AlertDialog[1];
        EditText field = new EditText(this);
        field.setHint(tr("Search surah…", "ابحث عن سورة…"));
        field.setTextColor(CREAM); field.setHintTextColor(0xFF9FB5A8); field.setTextSize(16);
        field.setSingleLine(true);
        field.setGravity((ar() ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        box.addView(field, lp());

        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            String q = field.getText().toString().trim().toLowerCase(Locale.ROOT);
            for (final QuranData.Surah s : data.surahs) {
                String label = ar() ? s.name : s.english;
                String other = ar() ? s.english : s.name;
                String num = String.valueOf(s.number);
                if (!q.isEmpty() && !label.toLowerCase(Locale.ROOT).contains(q)
                        && !other.toLowerCase(Locale.ROOT).contains(q)
                        && !num.contains(q) && !n(s.number).contains(q)) continue;
                TextView row = txt(CREAM, 16, false);
                row.setText(n(s.number) + ". " + label);
                row.setPadding(12, 20, 12, 20);
                row.setOnClickListener(v -> {
                    for (QuranData.Ayah a : data.all) if (a.surah == s.number) {
                        pool = new ArrayList<>(data.all); show(pool.indexOf(a)); break;
                    }
                    holder[0].dismiss();
                });
                list.addView(row, lp());
            }
            if (list.getChildCount() == 0) {
                TextView empty = txt(0xFF9FB5A8, 14, false);
                empty.setText(tr("No surah found", "لا توجد سورة"));
                list.addView(empty, lp());
            }
        };
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { render[0].run(); }
        });
        ScrollView sc = new ScrollView(this); sc.addView(list);
        box.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));
        holder[0] = showDialog(tr("Surahs", "السور"), box);
        render[0].run();
    }

    private void search() {
        LinearLayout box = dialogBox();
        EditText field = new EditText(this);
        field.setHint(tr("Search…", "ابحث…"));
        field.setTextColor(CREAM); field.setHintTextColor(0xFF9FB5A8); field.setTextSize(18);
        field.setGravity((ar() ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        LinearLayout res = new LinearLayout(this); res.setOrientation(LinearLayout.VERTICAL);
        final AlertDialog[] holder = new AlertDialog[1];
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                res.removeAllViews();
                String q = s.toString().trim();
                if (q.isEmpty()) return;
                List<QuranData.Ayah> hits = q.matches("[\\u0600-\\u06FF]+") ? data.search(q) : searchEn(q);
                for (QuranData.Ayah a : hits.subList(0, Math.min(hits.size(), 100))) {
                    TextView row = txt(GOLD, 15, false);
                    row.setPadding(8, 18, 8, 18);
                    row.setText((ar() ? data.surahs.get(a.surah - 1).name : data.surahs.get(a.surah - 1).english)
                            + " " + n(a.surah) + ":" + n(a.number));
                    row.setOnClickListener(v -> { pool = new ArrayList<>(hits); show(hits.indexOf(a)); holder[0].dismiss(); });
                    res.addView(row, lp());
                }
                if (hits.isEmpty()) { TextView t = txt(0xFF9FB5A8, 14, false); t.setText(tr("No results", "لا نتائج")); res.addView(t, lp()); }
            }
        });
        box.addView(field, lp());
        ScrollView sc = new ScrollView(this); sc.addView(res); box.addView(sc, lp());
        holder[0] = showDialog(tr("Search", "البحث"), box);
    }

    private List<QuranData.Ayah> searchEn(String query) {
        List<QuranData.Ayah> out = new ArrayList<>();
        String q = query.toLowerCase(Locale.ROOT);
        for (QuranData.Ayah a : data.all) {
            String[] t = en.get(String.valueOf(a.surah));
            if (t != null && a.number - 1 < t.length && t[a.number - 1].toLowerCase(Locale.ROOT).contains(q)) out.add(a);
        }
        return out;
    }

    // ---------- Shia tafsir: full, uncropped Al-Amthal ----------
    private void showTafsir() {
        QuranData.Ayah a = pool.get(index);
        boolean localSource = "local".equals(prefs.getString(TAFSIR_SRC, "online"));
        JSONObject localRec = localSource ? fetchAmthalLocalRecord(a.surah, a.number) : null;
        LinearLayout box = dialogBox();
        TextView body = txt(CREAM, 15, false);
        body.setLineSpacing(8, 1.4f);
        ScrollView sc = new ScrollView(this);
        sc.setPadding(0, 0, 0, (int) (50 * getResources().getDisplayMetrics().density));
        sc.addView(body, lp());

        final StringBuilder fullText = new StringBuilder();
        final int[] verse = {0, 0}, matchNo = {0};
        final List<Integer> hits = new ArrayList<>();
        final TextView count = txt(GOLD, 13, true);
        count.setGravity(Gravity.CENTER);
        final EditText field = new EditText(this);
        field.setHint(tr("Search in tafsir…", "ابحث في التفسير…"));
        field.setHintTextColor(0xFF9FB5A8);
        field.setTextColor(CREAM);
        field.setTextSize(14);
        field.setSingleLine(true);
        field.setBackgroundResource(R.drawable.fab_bg);
        field.setPadding(16, 10, 16, 10);
        field.setGravity((ar() ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
                field.clearFocus();
                return true;
            }
            return false;
        });

        final float[] tPinch = {1f};
        ScaleGestureDetector tScale = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                tPinch[0] *= d.getScaleFactor();
                int cur = prefs.getInt("tafsir_size", 18);
                if (tPinch[0] > 1.18f) { setTafsirSize(stepSize(cur, 1, tafsirSizes), body); tPinch[0] = 1f; return true; }
                if (tPinch[0] < 0.84f) { setTafsirSize(stepSize(cur, -1, tafsirSizes), body); tPinch[0] = 1f; return true; }
                return true;
            }
        });
        sc.setOnTouchListener((v, e) -> {
            tScale.onTouchEvent(e);
            return tScale.isInProgress();
        });

        Runnable render = () -> {
            String text = fullText.toString();
            SpannableStringBuilder sp = new SpannableStringBuilder(text);
            int vs = verse[0], ve = verse[1];
            if (vs >= 0 && ve > vs && ve <= sp.length()) {
                sp.setSpan(new BackgroundColorSpan(0x66E8C87A), vs, ve, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sp.setSpan(new ForegroundColorSpan(INK), vs, ve, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            hits.clear();
            String q = field.getText().toString().trim();
            if (!q.isEmpty() && text.length() > 0) {
                Matcher m = Pattern.compile(Pattern.quote(q), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
                while (m.find()) {
                    hits.add(m.start());
                    sp.setSpan(new BackgroundColorSpan(0x99FFD54F), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sp.setSpan(new ForegroundColorSpan(INK), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                if (hits.isEmpty()) count.setText(tr("No results", "لا نتائج"));
                else {
                    if (matchNo[0] >= hits.size()) matchNo[0] = 0;
                    if (matchNo[0] < 0) matchNo[0] = hits.size() - 1;
                    count.setText(n(matchNo[0] + 1) + " / " + n(hits.size()));
                }
            } else count.setText("");
            body.setText(sp);
            body.setTextSize(prefs.getInt("tafsir_size", 18));
            final int focus = hits.isEmpty() ? vs : hits.get(matchNo[0]);
            body.post(() -> {
                Layout l = body.getLayout();
                if (l == null || focus < 0 || l.getText().length() == 0) return;
                int line = l.getLineForOffset(Math.min(focus, l.getText().length() - 1));
                sc.scrollTo(0, Math.max(0, l.getLineTop(line) - 80));
            });
        };
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { matchNo[0] = 0; render.run(); }
        });
        TextView prev = pill("‹", 16, v -> {
            if (hits.isEmpty()) return;
            matchNo[0]--; render.run();
            Toast.makeText(this, n(matchNo[0] + 1) + " / " + n(hits.size()), Toast.LENGTH_SHORT).show();
        });
        TextView next = pill("›", 16, v -> {
            if (hits.isEmpty()) return;
            matchNo[0]++; render.run();
            Toast.makeText(this, n(matchNo[0] + 1) + " / " + n(hits.size()), Toast.LENGTH_SHORT).show();
        });
        // Keep the two navigation keys square and exactly as tall as the search box.
        field.post(() -> {
            int side = field.getHeight();
            if (side <= 0) side = (int) (30 * getResources().getDisplayMetrics().density);
            LinearLayout.LayoutParams sq = new LinearLayout.LayoutParams(side, side);
            prev.setLayoutParams(sq);
            next.setLayoutParams(sq);
        });
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(0, 0, 0, (int) (8 * getResources().getDisplayMetrics().density));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (ar()) {
            searchRow.addView(prev); searchRow.addView(next);
            searchRow.addView(count); searchRow.addView(field, fp);
        } else {
            searchRow.addView(field, fp);
            searchRow.addView(count); searchRow.addView(prev); searchRow.addView(next);
        }
        box.addView(searchRow, new LinearLayout.LayoutParams(-1, -2));
        box.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));

        String title = tr("Tafsir: Al-Amthal — Shirazi", "التفسير: الأمثل — الشيرازي");
        if (localRec != null && localRec.optInt("groupEnd") > 0) {
            title = tr("Al-Amthal — ayahs ", "الأمثل — تفسير الآيات ")
                    + n(localRec.optInt("groupStart")) + "–" + n(localRec.optInt("groupEnd"));
        }
        showDialog(title, box);
        if (localSource) {
            if (localRec == null) {
                body.setText(tr("Could not read local tafsir — copy the Al-Amthal files to the app folder.", "تعذّر قراءة التفسير المحلي — انسخ ملفات الأمثل إلى مجلد التطبيق."));
                body.setTextSize(prefs.getInt("tafsir_size", 18));
            } else {
                fullText.setLength(0); fullText.append(localRec.optString("text", ""));
                verse[0] = localRec.optInt("verseStart", 0); verse[1] = localRec.optInt("verseEnd", 0);
                render.run();
            }
            return;
        }
        body.setText(tr("Loading Al-Amthal…", "جارٍ تحميل الأمثل…"));
        net.execute(() -> {
            String result = fetchAmthal(a.surah, a.number);
            runOnUiThread(() -> {
                fullText.setLength(0); fullText.append(result == null ? "" : result);
                verse[0] = 0; verse[1] = 0;
                render.run();
            });
        });
    }

    /** Reads the Nuxt payload to find the Al-Amthal commentary id, then fetches its FULL text. */
    private String fetchAmthal(int surah, int ayah) {
        String brief = null;
        String id = null;
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(String.format(TAFSIR_URL, surah, ayah)).openConnection();
            c.setConnectTimeout(12000); c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            String html = readAll(c);
            Matcher m = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(html);
            if (!m.find()) return null;
            JSONArray d = new JSONArray(m.group(1));
            for (int i = 0; i < d.length(); i++) {
                if (AMTHAL.equals(d.optString(i))) {
                    for (int j = i - 1; j >= Math.max(0, i - 20); j--) {
                        Object o = d.opt(j);
                        if (o instanceof JSONObject) {
                            JSONObject e = (JSONObject) o;
                            int t = e.optInt("Text", -1), idIdx = e.optInt("Id", -1);
                            if (t >= 0 && t < d.length() && d.optString(t).length() > 60) {
                                brief = d.getString(t);
                                if (idIdx >= 0 && idIdx < d.length()) id = d.optString(idIdx);
                                break;
                            }
                        }
                    }
                    if (id != null) break;
                }
            }
            if (id != null) {
                String full = fetchFullCommentary(id);
                if (full != null && full.length() > 60) return full;
            }
            return brief;
        } catch (Exception e) { return brief; }
    }

    /** Offline source: seek straight to this ayah's line using the byte-offset index. */
    private JSONObject fetchAmthalLocalRecord(int surah, int ayah) {
        File dir = getExternalFilesDir(null);
        if (dir == null) return null;
        File data = new File(dir, LOCAL_DATA), idx = new File(dir, LOCAL_INDEX);
        if (!data.exists() || !idx.exists()) return null;
        String key = String.format(Locale.ROOT, "%03d:%03d", surah, ayah);
        long offset = -1;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(idx), StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length == 2 && parts[0].equals(key)) { offset = Long.parseLong(parts[1]); break; }
            }
        } catch (Exception e) { return null; }
        finally { if (br != null) try { br.close(); } catch (Exception ignored) { } }
        if (offset < 0) return null;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(data, "r");
            raf.seek(offset);
            JSONObject record = new JSONObject(readUtf8Line(raf));
            String text = record.optString("text", "");
            return text.length() > 0 ? record : null;
        } catch (Exception e) { return null; }
        finally { if (raf != null) try { raf.close(); } catch (Exception ignored) { } }
    }

    private String readUtf8Line(RandomAccessFile raf) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int b;
        while ((b = raf.read()) != -1 && b != '\n') out.write(b);
        return new String(out.toByteArray(), StandardCharsets.UTF_8).replace("\r", "");
    }

    /** Full, uncropped commentary text from inoor's own API (the page payload only has a short brief). */
    private String fetchFullCommentary(String id) {
        try {
            String url = "https://apiquran.inoor.ir/api/commentary/GetCommentary"
                    + "?bySarAyah=true&checkAuth=false&id=" + id + "&language=fa&returnUrl=";
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(12000); c.setReadTimeout(25000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            JSONObject root = new JSONObject(readAll(c));
            JSONObject data = root.optJSONObject("Data");
            if (data == null) return null;
            String text = data.optString("Text", "");
            if (text.length() < 60) text = data.optString("Brief", "");
            if (text.isEmpty()) return null;
            return Html.fromHtml(text).toString().trim();
        } catch (Exception e) { return null; }
    }

    private String readAll(HttpURLConnection c) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        InputStream in = c.getInputStream();
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    // ---------- settings: language-pure labels ----------
    /** Shared font-size picker — used by the A± tool and by Settings. */
    private void fontSizeDialog() {
        LinearLayout box = dialogBox();
        final AlertDialog[] holder = new AlertDialog[1];
        int current = prefs.getInt("size", 30);
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < sizes.length; i++) {
            final int sz = sizes[i];
            LinearLayout opt = new LinearLayout(this);
            opt.setOrientation(LinearLayout.HORIZONTAL);
            opt.setGravity(Gravity.CENTER_VERTICAL);
            opt.setBackgroundResource(R.drawable.fab_bg);
            opt.setPadding(16, 12, 16, 12);
            TextView num = txt(GOLD, sz, true);
            num.setText(n(sz) + (sz == current ? "  ✓" : ""));
            num.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
            View space = new View(this);
            space.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
            TextView example = txt(GOLD, sz, true);
            example.setText("بسم الله");
            example.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            opt.addView(num, new LinearLayout.LayoutParams(-2, -2));
            opt.addView(space);
            opt.addView(example, new LinearLayout.LayoutParams(-2, -2));
            opt.setOnClickListener(v -> {
                prefs.edit().putInt("size", sz).apply();
                show(index);
                holder[0].dismiss();
            });
            LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(-1, -2);
            op.setMargins(0, 0, 0, (int) (8 * d));
            box.addView(opt, op);
        }
        holder[0] = new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog)
                .setCustomTitle(dialogTitle(tr("Text size", "حجم النص")))
                .setView(dialogShell(box, closeActions(holder))).create();
        holder[0].show();
        styleDialog(holder[0]);
    }

    private void languageDialog() {
        LinearLayout box = dialogBox();
        final AlertDialog[] holder = new AlertDialog[1];
        String cur = prefs.getString("lang", "ar");
        String[] names = {"العربية", "English"}, vals = {"ar", "en"};
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < names.length; i++) {
            final String val = vals[i];
            TextView opt = pill(names[i] + (val.equals(cur) ? "  ✓" : ""), 16, v -> {
                prefs.edit().putString("lang", val).apply();
                rebuildBar();
                holder[0].dismiss();
            });
            LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(-1, -2);
            op.setMargins(0, 0, 0, (int) (8 * d));
            box.addView(opt, op);
        }
        holder[0] = new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog)
                .setCustomTitle(dialogTitle(tr("Language", "اللغة")))
                .setView(dialogShell(box, closeActions(holder))).create();
        holder[0].show();
        styleDialog(holder[0]);
    }

    private void tafsirSourceDialog() {
        LinearLayout box = dialogBox();
        final AlertDialog[] holder = new AlertDialog[1];
        String cur = prefs.getString(TAFSIR_SRC, "online");
        String[] names = {tr("Online (inoor.ir)", "متصل (inoor.ir)"),
                          tr("Offline (local file)", "محلي (ملف محلي)")};
        String[] vals = {"online", "local"};
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < names.length; i++) {
            final String val = vals[i];
            TextView opt = pill(names[i] + (val.equals(cur) ? "  ✓" : ""), 16, v -> {
                prefs.edit().putString(TAFSIR_SRC, val).apply();
                holder[0].dismiss();
            });
            LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(-1, -2);
            op.setMargins(0, 0, 0, (int) (8 * d));
            box.addView(opt, op);
        }
        holder[0] = new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog)
                .setCustomTitle(dialogTitle(tr("Tafsir source", "مصدر التفسير")))
                .setView(dialogShell(box, closeActions(holder))).create();
        holder[0].show();
        styleDialog(holder[0]);
    }

    private void settings() {
        LinearLayout box = dialogBox();
        EditText base = new EditText(this);
        base.setText(prefs.getString("base", BASE)); base.setTextSize(12); base.setTextColor(CREAM);
        EditText dir = new EditText(this);
        dir.setText(prefs.getString("dir", "")); dir.setHint("/storage/usb/…");
        dir.setTextSize(12); dir.setTextColor(CREAM); dir.setHintTextColor(0xFF9FB5A8);
        box.addView(label(tr("Audio URL", "رابط الصوت"))); box.addView(base, lp());
        box.addView(label(tr("Local folder", "مجلد محلي"))); box.addView(dir, lp());
        box.addView(selector(tr("Language", "اللغة"), ar() ? "العربية" : "English", v -> languageDialog()));
        box.addView(selector(tr("Text size", "حجم النص"), n(prefs.getInt("size", 30)), v -> fontSizeDialog()));
        box.addView(selector(tr("Tafsir source", "مصدر التفسير"),
                "local".equals(prefs.getString(TAFSIR_SRC, "online")) ? tr("Offline", "محلي") : tr("Online", "متصل"),
                v -> tafsirSourceDialog()));
        box.addView(toggle(tr("Tajweed text", "نص التجويد"), "tajweed", false));
        box.addView(toggle(tr("Isti'adha", "الاستعاذة"), "isti", false));
        box.addView(toggle(tr("Basmalah (not in at-Tawbah)", "البسملة (إلا التوبة)"), "bas", false));
        box.addView(toggle(tr("Auto-play next ayah", "تشغيل الآية التالية"), "auto", true));
        // Push the actions to the bottom edge of the dialog.
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = txt(GOLD, 16, true);
        cancel.setText(tr("Cancel", "إلغاء")); cancel.setGravity(Gravity.CENTER);
        cancel.setBackgroundResource(R.drawable.fab_bg); cancel.setPadding(12, 14, 12, 14);
        cancel.setOnClickListener(v -> holder[0].dismiss());
        TextView save = txt(GOLD, 16, true);
        save.setText(tr("Save", "حفظ")); save.setGravity(Gravity.CENTER);
        save.setBackgroundResource(R.drawable.fab_bg); save.setPadding(12, 14, 12, 14);
        save.setOnClickListener(v -> {
            prefs.edit()
                    .putString("base", base.getText().toString().trim())
                    .putString("dir", dir.getText().toString().trim()).apply();
            holder[0].dismiss();
        });
        actions.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1f));
        actions.addView(save, new LinearLayout.LayoutParams(0, -2, 1f));
        ScrollView settingsScroll = new ScrollView(this);
        settingsScroll.setBackgroundColor(INK);
        settingsScroll.addView(box);
        box.setPadding(32, 24, 32, 130);
        FrameLayout settingsRoot = new FrameLayout(this);
        settingsRoot.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        settingsRoot.setMinimumHeight((int) (getResources().getDisplayMetrics().heightPixels * 0.70));
        settingsScroll.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        settingsRoot.addView(settingsScroll);
        settingsRoot.addView(actions, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        holder[0] = new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog)
                .setCustomTitle(dialogTitle(tr("Settings", "الإعدادات")))
                .setView(settingsRoot).show();
        styleDialog(holder[0]);
    }

    private TextView label(String s) { TextView t = txt(0xFF9FB5A8, 13, false); t.setPadding(0, 16, 0, 4); t.setText(s); return t; }
    private TextView menu(String text, View.OnClickListener l) {
        TextView t = txt(GOLD, 15, false); t.setPadding(8, 20, 8, 20); t.setText(text); t.setOnClickListener(l); return t;
    }
    /** Selector row matching the toggle rows: muted label right, gold value pill left. */
    private View selector(String labelText, String valueText, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(8, 10, 8, 10);
        TextView value = txt(GOLD, 15, true);
        value.setText(valueText + "  \u25be");
        value.setGravity(Gravity.CENTER);
        value.setBackgroundResource(R.drawable.fab_bg);
        value.setPadding(16, 10, 16, 10);
        TextView lab = txt(0xFF9FB5A8, 15, false);
        lab.setText(labelText);
        lab.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        lab.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        float d = getResources().getDisplayMetrics().density;
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams((int) (20 * d), -2));
        value.setOnClickListener(click);
        lab.setOnClickListener(click);
        row.addView(value, new LinearLayout.LayoutParams((int) (72 * getResources().getDisplayMetrics().density), -2));
        row.addView(gap);
        row.addView(lab);
        return row;
    }

    /** Custom toggle switch: clearer than a glyph checkbox, RTL aware, gold when on. */
    private View toggle(String text, String key, boolean def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(8, 10, 8, 10);

        TextView label = txt(CREAM, 15, false);
        label.setText(text);
        label.setGravity((ar() ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));

        float d = getResources().getDisplayMetrics().density;
        int trackW = (int) (62 * d), trackH = (int) (32 * d), knobSize = (int) (24 * d);
        FrameLayout sw = new FrameLayout(this);
        sw.setClickable(true);
        sw.setContentDescription(text);
        View track = new View(this);
        track.setLayoutParams(new FrameLayout.LayoutParams(trackW, trackH, Gravity.CENTER_VERTICAL));
        View knob = new View(this);
        FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(knobSize, knobSize, Gravity.CENTER_VERTICAL);
        knob.setLayoutParams(kp);
        sw.addView(track); sw.addView(knob);

        final Runnable[] paint = new Runnable[1];
        paint[0] = () -> {
            boolean on = prefs.getBoolean(key, def);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(trackH / 2f);
            bg.setColor(on ? GOLD : 0xFF3E4D45);
            track.setBackground(bg);
            GradientDrawable kg = new GradientDrawable();
            kg.setShape(GradientDrawable.OVAL);
            kg.setColor(on ? INK : 0xFFD8C9A0);
            knob.setBackground(kg);
            int onSide = ar() ? Gravity.LEFT : Gravity.RIGHT;
            int offSide = ar() ? Gravity.RIGHT : Gravity.LEFT;
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) knob.getLayoutParams();
            p.gravity = Gravity.CENTER_VERTICAL | (on ? onSide : offSide);
            int gap = (trackH - knobSize) / 2;
            p.setMargins(gap, 0, gap, 0);
            knob.setLayoutParams(p);
        };
        View.OnClickListener click = v -> {
            prefs.edit().putBoolean(key, !prefs.getBoolean(key, def)).apply();
            paint[0].run();
        };
        sw.setOnClickListener(click);
        label.setOnClickListener(click);
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams((int) (20 * d), -2));
        row.addView(sw, new LinearLayout.LayoutParams(trackW, -2));
        row.addView(gap);
        row.addView(label);
        paint[0].run();
        return row;
    }
}
