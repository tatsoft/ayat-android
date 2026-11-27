package com.gathin.ayat.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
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
    private static final String BASE = "http://192.168.3.41:8100/ayatq/%04d/%03d.mp3";
    private static final String TAFSIR_URL = "https://quran.inoor.ir/fa/ayah/%d/%d/commentary";
    private static final String AMTHAL = "الأمثل في تفسیر کتاب الله المنزل";
    private static final int GOLD = 0xFFE8C87A, CREAM = 0xFFF5F0E1, INK = 0xFF0A1A12;

    private QuranData data;
    private Map<String, String[]> en = new HashMap<>(), tajweed = new HashMap<>();
    private SharedPreferences prefs;
    private final ExecutorService net = Executors.newFixedThreadPool(4);
    private MediaPlayer mp;
    private List<QuranData.Ayah> pool = new ArrayList<>();
    private int index = 0;
    private boolean playing;
    private TextView arabic, ref, now, counter, playBtn;
    private ProgressBar progress;
    private SeekBar scrub;
    private LinearLayout drawer, handle;
    private boolean drawerOpen = false;
    private static final int HANDLE_H = 44, DRAWER_H = 160;
    private final int[] sizes = {18, 22, 26, 30, 36, 44};
    private final Queue<Integer> audioQueue = new ArrayDeque<>();
    private final Set<Integer> warmed = new HashSet<>();
    private final Map<Integer, MediaPlayer> cache = new HashMap<>();
    private final Map<String, Integer> durations = new HashMap<>(); // "surah:ayah" -> ms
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
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { toggle(); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { toggleLang(); return true; }
            @Override public void onLongPress(MotionEvent e) { search(); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) < 80 || Math.abs(vx) < Math.abs(vy)) return false;
                // RTL: swipe right = next. LTR: swipe left = next.
                step((vx > 0) == ar() ? 1 : -1);
                return true;
            }
        });

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundResource(R.drawable.bg_app);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        // Gesture listener owns the root: swipes work everywhere except the control bar.
        final GestureDetector detector = gd;
        final LinearLayout[] barRef = new LinearLayout[1];
        root.setOnTouchListener((v, e) -> {
            if (e.getPointerCount() == 2 && e.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                settings(); return true;
            }
            LinearLayout bar = barRef[0];
            if (bar != null) {
                int[] loc = new int[2]; bar.getLocationOnScreen(loc);
                float y = e.getRawY();
                // Scrubber lives just above the drawer — ignore gestures in that whole band.
                if (y >= loc[1] - HANDLE_H - 60) return false;
            }
            return detector.onTouchEvent(e);
        });

        ref = txt(GOLD, 14, true); ref.setGravity(Gravity.CENTER); ref.setPadding(0, 20, 0, 4);
        arabic = txt(CREAM, 30, false);
        arabic.setGravity(Gravity.CENTER); // ayah text centred in the remaining space
        arabic.setLineSpacing(14, 1.6f); arabic.setPadding(40, 24, 40, 24);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true); // centre short ayahs, scroll long ones
        scroll.setOnTouchListener((v, e) -> detector.onTouchEvent(e));
        scroll.addView(arabic, new ScrollView.LayoutParams(-1, -1));
        now = txt(GOLD, 13, false); now.setGravity(Gravity.CENTER); now.setPadding(0, 6, 0, 2);
        counter = txt(0xFF9FB5A8, 12, false); counter.setGravity(Gravity.CENTER);
        content.addView(ref, lp());
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000); progress.setProgress(0);
        progress.getProgressDrawable().setColorFilter(GOLD, android.graphics.PorterDuff.Mode.SRC_IN);
        content.addView(now, lp()); content.addView(progress,
                new LinearLayout.LayoutParams(-1, 6)); content.addView(counter, lp());
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        // Scrubber sits ABOVE the drawer (bottom margin = handle + drawer height).
        scrub = new SeekBar(this);
        // Fixed LTR so the thumb follows the same direction as flings and the » button:
        // right/next = larger index, left/previous = smaller index (regardless of UI language).
        scrub.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        scrub.setMax(pool.size() - 1); scrub.setProgress(index);
        scrub.getProgressDrawable().setColorFilter(0xFF5C7566, android.graphics.PorterDuff.Mode.SRC_IN);
        scrub.getThumb().setColorFilter(GOLD, android.graphics.PorterDuff.Mode.SRC_IN);
        if (scrub.getThumb() != null) scrub.getThumb().setBounds(0, 0, 36, 36);
        scrub.setPadding(24, 0, 24, 0);
        scrub.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) show(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { stop(); }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        sp.bottomMargin = HANDLE_H + DRAWER_H + 4;
        sp.leftMargin = 40; sp.rightMargin = 40;
        root.addView(scrub, sp);

        // Slide-up drawer: drag the handle to reveal/hide the controls.
        drawer = new LinearLayout(this);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setBackgroundColor(0xF20A1A12);
        handle = new LinearLayout(this);
        handle.setOrientation(LinearLayout.HORIZONTAL);
        handle.setGravity(Gravity.CENTER);
        TextView grip = txt(GOLD, 26, true); grip.setText("━━━━  ⌃  ━━━━");
        grip.setGravity(Gravity.CENTER); grip.setPadding(0, 2, 0, 2);
        handle.addView(grip, new LinearLayout.LayoutParams(-1, HANDLE_H));
        drawer.addView(handle);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (TextView b : new TextView[]{
                btn("«", v -> step(-1)),
                playBtn = btn("▶", v -> toggle()),
                btn("»", v -> step(1))}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, 52, 1f);
            p.setMargins(3, 0, 3, 0); b.setLayoutParams(p); row.addView(b);
        }
        drawer.addView(row, lp());
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER);
        for (TextView b : new TextView[]{
                tool("⌕", v -> search()), tool("☰", v -> surahs()),
                tool("❝", v -> showTafsir()), tool("A±", v -> fontSizeDialog()),
                tool(ar() ? "EN" : "ع", v -> toggleLang()), tool("⚙", v -> settings())}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.setMargins(10, 8, 10, 0); b.setLayoutParams(p); tools.addView(b);
        }
        drawer.addView(tools, lp());
        final FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        dp.bottomMargin = 0; // open by default; drag handle up to fold
        root.addView(drawer, dp);
        final float[] startY = {0}; final int[] startMargin = {0};
        handle.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startY[0] = e.getRawY(); startMargin[0] = dp.bottomMargin; return true;
                case MotionEvent.ACTION_MOVE: {
                    int m = startMargin[0] + (int) (e.getRawY() - startY[0]);
                    dp.bottomMargin = Math.max(-DRAWER_H, Math.min(0, m));
                    drawer.setLayoutParams(dp); return true;
                }
                case MotionEvent.ACTION_UP:
                    drawerOpen = dp.bottomMargin > -DRAWER_H / 2;
                    dp.bottomMargin = drawerOpen ? 0 : -DRAWER_H;
                    drawer.setLayoutParams(dp); return true;
            }
            return false;
        });
        barRef[0] = drawer;
        return root;
    }

    private TextView txt(int color, float size, boolean bold) {
        TextView t = new TextView(this);
        t.setTextColor(color); t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private LinearLayout.LayoutParams lp() { return new LinearLayout.LayoutParams(-1, -2); }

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
        ref.setText((ar() ? s.name : s.english) + "  " + a.surah + ":" + a.number);
        String[] t = (ar() ? tajweed : en).get(String.valueOf(a.surah));
        arabic.setText(t != null && a.number - 1 < t.length ? t[a.number - 1] : a.text);
        arabic.setTextSize(prefs.getInt("size", 30));
        counter.setText((index + 1) + " / " + pool.size());
        now.setText("");
        updatePlayBtn();
        if (scrub != null && scrub.getProgress() != index) scrub.setProgress(index);
    }
    private void updatePlayBtn() { if (playBtn != null) playBtn.setText(playing ? "❚❚" : "▶"); }
    private void step(int d) { stop(); show(index + d); }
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
        if ("local".equals(prefs.getString("src", "network"))) {
            String dir = prefs.getString("dir", "");
            String rel = String.format("%04d/%03d.mp3", surah, fileNum);
            return dir.isEmpty() ? "" : (dir.startsWith("/") ? "file://" : "") + dir + (dir.endsWith("/") ? "" : "/") + rel;
        }
        return String.format(prefs.getString("base", BASE), surah, fileNum);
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
                    synchronized (cache) { cache.put(file, p); warmed.add(file); }
                }
            } catch (Exception e) { try { p.release(); } catch (Exception ignored) {} }
            runOnUiThread(onReady);
        });
    }

    private void play() {
        if (pool.isEmpty()) return;
        QuranData.Ayah a = pool.get(index);
        playing = true; updatePlayBtn(); syncText(null);
        // 0 = isti'adha asset, 1 = basmalah asset, N>1 = ayah file N (N = ayah+1).
        // At-Tawbah (9) is the only surah without a basmalah — never say/play it there.
        List<Integer> chain = new ArrayList<>();
        // Fatiha ayah 1 IS the basmalah — never double it. Tawbah has none.
        if (a.surah != 9 && !(a.surah == 1 && a.number == 1)
                && prefs.getBoolean("bas", true)) chain.add(1);
        chain.add(a.number + 1);  // file N = ayah N−1 (verified: quran-index.json 0001:002 -> 002.mp3)
        if (prefs.getBoolean("isti", true) && !prefs.getBoolean("istiDone", false)) chain.add(0, 0);
        audioQueue.clear(); audioQueue.addAll(chain);
        int ayahFile = a.number + 1;
        if (!warmed.contains(ayahFile)) {
            warm(a.surah, ayahFile, () -> { if (playing) nextClip(); });
        } else nextClip();
    }

    private void nextClip() {
        if (!playing) return;
        Integer file = audioQueue.poll();
        if (file == null) { finishChain(); return; }
        QuranData.Ayah a = pool.get(index);
        String label = file == 0 ? tr("Isti'adha", "الاستعاذة")
                : file == 1 ? tr("Basmalah", "البسملة") : tr("Recitation", "التلاوة");
        playClip(a.surah, file, label);
    }

    /** Keep the visible ayah in step with the recitation clip. */
    private void syncText(Integer file) {
        if (tick != null) { ticker.removeCallbacks(tick); tick = null; }
        arabic.setTextColor(file == null || file < 2 ? CREAM : GOLD);
        now.setText(file == null ? "" : "♪ " + (file == 0 ? tr("Isti'adha", "الاستعاذة")
                : file == 1 ? tr("Basmalah", "البسملة") : tr("Recitation", "التلاوة")));
        if (file == null || file < 2) { progress.setProgress(0); return; }
        // file N = ayah N−1 (per quran-index.json). Advance the highlight at the
        // recorded duration, not at MediaPlayer completion, so text and voice agree.
        final int ayah = file - 1;
        QuranData.Ayah a = pool.get(index);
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

    private void finishChain() {
        prefs.edit().putBoolean("istiDone", true).apply();
        boolean auto = prefs.getBoolean("auto", false);
        if (auto && index + 1 < pool.size()) { step(1); play(); return; }
        stop();
    }

    private void playClip(int surah, int fileNum, String label) {
        stopAudioOnly();
        playing = true; updatePlayBtn();
        syncText(fileNum); // after stopAudioOnly so the ♪ label survives
        mp = new MediaPlayer();
        mp.setOnCompletionListener(m -> nextClip());
        mp.setOnErrorListener((m, w, e) -> {
            Toast.makeText(this, tr("Audio failed — check source", "تعذّر الصوت — تحقق من المصدر"), Toast.LENGTH_LONG).show();
            stop(); return true;
        });
        try {
            if (fileNum == 0 || fileNum == 1) {
                // Bundled once — no network, no repeated download.
                int raw = fileNum == 0 ? R.raw.istiadha : R.raw.basmalah;
                mp.setDataSource(this, Uri.parse("android.resource://" + getPackageName() + "/" + raw));
                mp.prepare(); mp.start();
            } else {
                MediaPlayer cached;
                synchronized (cache) { cached = cache.get(fileNum); }
                if (cached != null) {
                    mp.release(); mp = cached;
                    mp.seekTo(0); mp.setOnCompletionListener(m -> nextClip()); mp.start();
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
    private AlertDialog showDialog(String title, View view) {
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog)
                .setTitle(title).setView(view)
                .setNegativeButton(tr("Close", "إغلاق"), null).create();
        d.getWindow().setBackgroundDrawableResource(R.drawable.dialog_bg);
        d.show();
        return d;
    }

    private void surahs() {
        LinearLayout box = dialogBox(), list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        final AlertDialog[] holder = new AlertDialog[1];
        for (final QuranData.Surah s : data.surahs) {
            TextView row = txt(CREAM, 16, false);
            row.setText(s.number + ". " + (ar() ? s.name : s.english));
            row.setPadding(12, 20, 12, 20);
            row.setOnClickListener(v -> {
                for (QuranData.Ayah a : data.all) if (a.surah == s.number) {
                    pool = new ArrayList<>(data.all); show(pool.indexOf(a)); break;
                }
                holder[0].dismiss();
            });
            list.addView(row, lp());
        }
        ScrollView sc = new ScrollView(this); sc.addView(list);
        box.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));
        holder[0] = showDialog(tr("Surahs", "السور"), box);
    }

    private void search() {
        LinearLayout box = dialogBox();
        EditText field = new EditText(this);
        field.setHint(tr("Search…", "ابحث…"));
        field.setTextColor(CREAM); field.setHintTextColor(0xFF9FB5A8); field.setTextSize(18);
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
                            + " " + a.surah + ":" + a.number);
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
        LinearLayout box = dialogBox();
        TextView body = txt(CREAM, 15, false);
        body.setLineSpacing(8, 1.4f);
        body.setText(tr("Loading Al-Amthal…", "جارٍ تحميل الأمثل…"));
        ScrollView sc = new ScrollView(this); sc.addView(body, lp());
        box.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));
        showDialog(tr("Tafsir: Al-Amthal — Shirazi", "التفسير: الأمثل — الشيرازي"), box);
        net.execute(() -> {
            String result = fetchAmthal(a.surah, a.number);
            runOnUiThread(() -> body.setText(result == null
                    ? tr("Could not load tafsir — check internet.", "تعذّر تحميل التفسير — تحقق من الإنترنت.")
                    : result));
        });
    }

    /** Scrapes the complete Al-Amthal entry from the inoor.ir Nuxt payload (no truncation). */
    private String fetchAmthal(int surah, int ayah) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(String.format(TAFSIR_URL, surah, ayah)).openConnection();
            c.setConnectTimeout(12000); c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            InputStream in = c.getInputStream();
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            String html = new String(out.toByteArray(), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("<script[^>]*type=\"application/json\"[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(html);
            if (!m.find()) return null;
            JSONArray d = new JSONArray(m.group(1));
            for (int i = 0; i < d.length(); i++) {
                if (AMTHAL.equals(d.optString(i))) {
                    for (int j = i - 1; j >= Math.max(0, i - 20); j--) {
                        Object o = d.opt(j);
                        if (o instanceof JSONObject) {
                            int t = ((JSONObject) o).optInt("Text", -1);
                            if (t >= 0 && t < d.length() && d.optString(t).length() > 60) return d.getString(t);
                        }
                    }
                }
            }
            return null;
        } catch (Exception e) { return null; }
    }

    // ---------- settings: language-pure labels ----------
    /** Shared font-size picker — used by the A± tool and by Settings. */
    private void fontSizeDialog() {
        String[] labels = new String[sizes.length];
        for (int i = 0; i < sizes.length; i++) labels[i] = String.valueOf(sizes[i]);
        new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog).setTitle(tr("Text size", "حجم النص"))
                .setItems(labels, (d, w) -> { prefs.edit().putInt("size", sizes[w]).apply(); show(index); }).show();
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
        box.addView(menu(tr("Language", "اللغة") + ": " + (ar() ? "العربية" : "English"), v -> {
            new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog).setTitle(tr("Language", "اللغة"))
                    .setItems(new String[]{"العربية", "English"}, (d, w) -> {
                        prefs.edit().putString("lang", w == 0 ? "ar" : "en").apply();
                        rebuildBar();
                    }).show();
        }));
        box.addView(menu(tr("Text size", "حجم النص") + ": " + prefs.getInt("size", 30), v -> fontSizeDialog()));
        box.addView(toggle(tr("Isti'adha", "الاستعاذة"), "isti", true));
        box.addView(toggle(tr("Basmalah", "البسملة"), "bas", true));
        box.addView(toggle(tr("Auto-play next ayah", "تشغيل الآية التالية"), "auto", false));
        new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog).setTitle(tr("Settings", "الإعدادات"))
                .setView(box)
                .setPositiveButton(tr("Save", "حفظ"), (d, w) -> prefs.edit()
                        .putString("base", base.getText().toString().trim())
                        .putString("dir", dir.getText().toString().trim()).apply())
                .setNegativeButton(tr("Cancel", "إلغاء"), null).show();
    }

    private TextView label(String s) { TextView t = txt(0xFF9FB5A8, 13, false); t.setPadding(0, 16, 0, 4); t.setText(s); return t; }
    private TextView menu(String text, View.OnClickListener l) {
        TextView t = txt(GOLD, 15, false); t.setPadding(8, 20, 8, 20); t.setText(text); t.setOnClickListener(l); return t;
    }
    private TextView toggle(String text, String key, boolean def) {
        TextView t = txt(GOLD, 15, false); t.setPadding(8, 20, 8, 20);
        boolean on = prefs.getBoolean(key, def);
        t.setText((on ? "☑ " : "☐ ") + text);
        t.setOnClickListener(v -> {
            boolean nv = !prefs.getBoolean(key, def);
            prefs.edit().putBoolean(key, nv).apply();
            t.setText((nv ? "☑ " : "☐ ") + text);
        });
        return t;
    }
}
