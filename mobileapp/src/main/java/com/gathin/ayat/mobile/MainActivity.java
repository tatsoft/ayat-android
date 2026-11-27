package com.gathin.ayat.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Gesture-first Quran reader for phones: swipe to navigate, tap to play, long-press for search. */
public class MainActivity extends Activity {
    private static final String PREF = "m";
    private static final String AUDIO_BASE = "http://192.168.3.41:8100/ayatq/%04d/%03d.mp3";
    private static final String BASMALAH = "بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ";

    private QuranData data;
    private Map<String, String[]> translations = new HashMap<>();
    private SharedPreferences prefs;
    private final Handler handler = new Handler();
    private MediaPlayer mp;
    private List<QuranData.Ayah> pool = new ArrayList<>();
    private int index = 0;
    private boolean playing;

    private TextView arabic, ref, now, hint, counter;
    private final int[] sizes = {18, 22, 26, 30, 36, 44};

    // ---------- lifecycle ----------
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(PREF, MODE_PRIVATE);
        try {
            data = QuranData.load(this);
            translations = loadTranslations();
        } catch (Exception e) {
            Toast.makeText(this, "Quran data failed to load", Toast.LENGTH_LONG).show();
            finish(); return;
        }
        pool = new ArrayList<>(data.all);
        setContentView(buildUi());
        show(0);
    }

    @Override protected void onDestroy() { super.onDestroy(); stop(); }

    private Map<String, String[]> loadTranslations() throws Exception {
        InputStream in = getAssets().open("quran-en.json");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        JSONObject root = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        Map<String, String[]> map = new HashMap<>();
        for (int s = 1; s <= 114; s++) {
            org.json.JSONArray arr = root.getJSONArray(String.valueOf(s));
            String[] ayahs = new String[arr.length()];
            for (int i = 0; i < arr.length(); i++) ayahs[i] = arr.getString(i);
            map.put(String.valueOf(s), ayahs);
        }
        return map;
    }

    // ---------- UI ----------
    /** Intercepts every touch so gestures never get swallowed by child views. */
    private class GestureRoot extends FrameLayout {
        private final GestureDetector detector;
        GestureRoot(Context c, GestureDetector d) { super(c); detector = d; setBackgroundColor(Color.rgb(9, 27, 20)); }
        @Override public boolean onInterceptTouchEvent(MotionEvent ev) { return true; }
        @Override public boolean onTouchEvent(MotionEvent ev) {
            if (ev.getPointerCount() == 2 && ev.getAction() == MotionEvent.ACTION_DOWN) { MainActivity.this.settings(); return true; }
            return detector.onTouchEvent(ev);
        }
    }

    private View buildUi() {
        final int gold = Color.parseColor("#E8C87A");
        // Gestures: swipe left/right = next/previous, tap = play/pause, long press = search,
        // two-finger tap = settings, double tap = language toggle.
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { toggle(); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { toggleLang(); return true; }
            @Override public void onLongPress(MotionEvent e) { search(); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) > 80 && Math.abs(vx) > Math.abs(vy)) { step(vx < 0 ? 1 : -1); return true; }
                return false;
            }
        });

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        ref = new TextView(this);
        ref.setTextColor(gold); ref.setTextSize(14); ref.setGravity(Gravity.CENTER);
        ref.setPadding(0, 28, 0, 6);
        ref.setTypeface(Typeface.DEFAULT_BOLD);

        arabic = new TextView(this);
        arabic.setTextColor(Color.parseColor("#F5F0E1"));
        arabic.setGravity(Gravity.CENTER);
        arabic.setLineSpacing(12, 1.5f);
        arabic.setPadding(44, 32, 44, 32);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(arabic, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        now = new TextView(this);
        now.setTextColor(gold); now.setTextSize(13); now.setGravity(Gravity.CENTER);
        now.setPadding(0, 8, 0, 4);

        counter = new TextView(this);
        counter.setTextColor(Color.parseColor("#668B76")); counter.setTextSize(12); counter.setGravity(Gravity.CENTER);

        hint = new TextView(this);
        hint.setTextColor(Color.parseColor("#55705F")); hint.setTextSize(12);
        hint.setGravity(Gravity.CENTER); hint.setPadding(0, 30, 0, 16);
        updateHint();

        content.addView(ref, lp());
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        content.addView(now, lp()); content.addView(counter, lp()); content.addView(hint, lp());

        GestureRoot root = new GestureRoot(this, gd);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        return root;
    }

    private LinearLayout.LayoutParams lp() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private void updateHint() {
        boolean ar = "ar".equals(prefs.getString("lang", "ar"));
        hint.setText(ar
                ? "اسحب للتنقل · اضغط للتشغيل · ضغط مطول للبحث · نقرتان للغة · إصبعان للإعدادات"
                : "Swipe to navigate · Tap to play · Long-press to search · Double-tap for language · Two fingers for settings");
    }

    private String langName(QuranData.Surah s, boolean ar) {
        return ar ? s.name : s.english;
    }

    private void show(int i) {
        if (pool.isEmpty()) return;
        index = (i + pool.size()) % pool.size();
        QuranData.Ayah a = pool.get(index);
        QuranData.Surah s = data.surahs.get(a.surah - 1);
        boolean ar = "ar".equals(prefs.getString("lang", "ar"));
        String label = langName(s, ar) + "  " + a.surah + ":" + a.number;
        ref.setText(label);

        // ONE text block only: Arabic in Arabic mode; English translation in English mode.
        String text;
        if (ar) {
            text = a.text;
        } else {
            String[] t = translations.get(String.valueOf(a.surah));
            text = (t != null && a.number - 1 < t.length) ? t[a.number - 1] : a.text;
        }
        arabic.setText(text);
        arabic.setTextSize(prefs.getInt("size", 30));
        counter.setText((index + 1) + " / " + pool.size());
        now.setText("");
    }

    private void step(int d) { stop(); show(index + d); }

    private void toggleLang() {
        String next = "ar".equals(prefs.getString("lang", "ar")) ? "en" : "ar";
        prefs.edit().putString("lang", next).apply();
        updateHint(); show(index);
        Toast.makeText(this, next.equals("ar") ? "العربية" : "English", Toast.LENGTH_SHORT).show();
    }

    // ---------- AUDIO ----------
    private void toggle() { if (playing) stop(); else play(); }

    private void play() {
        if (pool.isEmpty()) return;
        QuranData.Ayah a = pool.get(index);
        playing = true;
        boolean bas = a.number == 1 && prefs.getBoolean("bas", true);
        playClip(a.surah, bas ? 1 : a.number + 1, bas ? BASMALAH : null);
    }

    private void playClip(int surah, int fileNum, String intro) {
        stop();
        String src = prefs.getString("src", "network");
        String url;
        if ("local".equals(src)) {
            String dir = prefs.getString("dir", "");
            String rel = String.format("%04d/%03d.mp3", surah, fileNum);
            url = dir.isEmpty() ? "" : (dir.startsWith("/") ? "file://" : "") + dir + (dir.endsWith("/") ? "" : "/") + rel;
        } else {
            url = String.format(prefs.getString("base", AUDIO_BASE), surah, fileNum);
        }
        if (url.isEmpty()) { Toast.makeText(this, "Set audio folder in settings", Toast.LENGTH_LONG).show(); playing = false; return; }
        now.setText("♪ " + (intro != null ? intro : url));
        mp = new MediaPlayer();
        mp.setOnPreparedListener(m -> { try { m.start(); } catch (Exception ignored) {} });
        mp.setOnCompletionListener(m -> {
            stop();
            if (intro != null && pool.get(index).number == 1) playClip(surah, pool.get(index).number + 1, null);
            else if (prefs.getBoolean("auto", false)) { show(index + 1); play(); }
        });
        mp.setOnErrorListener((m, w, e) -> { stop(); Toast.makeText(this, "Audio failed", Toast.LENGTH_SHORT).show(); return true; });
        try {
            mp.setDataSource(url);
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mp.prepareAsync();
        } catch (Exception e) { stop(); Toast.makeText(this, "Cannot play: " + e.getMessage(), Toast.LENGTH_SHORT).show(); }
    }

    private void stop() {
        if (mp != null) { try { mp.stop(); } catch (Exception ignored) {} mp.release(); mp = null; }
        playing = false;
        if (now != null) now.setText("");
        handler.removeCallbacksAndMessages(null);
    }

    // ---------- SEARCH ----------
    private void search() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 32, 40, 32);
        EditText field = new EditText(this);
        field.setHint("ابحث / Search…"); field.setTextSize(18);
        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout res = new LinearLayout(this); res.setOrientation(LinearLayout.VERTICAL);
        ScrollView sc = new ScrollView(this); sc.addView(res);
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                res.removeAllViews();
                String q = s.toString().trim();
                if (q.isEmpty()) return;
                List<QuranData.Ayah> hits = q.matches("[\\u0600-\\u06FF]+")
                        ? data.search(q) : searchEn(q);
                for (QuranData.Ayah a : hits.subList(0, Math.min(hits.size(), 100))) {
                    TextView row = new TextView(MainActivity.this);
                    row.setTextColor(Color.parseColor("#E8C87A")); row.setTextSize(15);
                    row.setPadding(8, 18, 8, 18);
                    row.setText(data.surahs.get(a.surah - 1).name + " " + a.surah + ":" + a.number);
                    row.setOnClickListener(v -> { pool = new ArrayList<>(hits); show(hits.indexOf(a)); holder[0].dismiss(); });
                    res.addView(row);
                }
                if (hits.isEmpty()) {
                    TextView t = new TextView(MainActivity.this);
                    t.setTextColor(Color.parseColor("#9FB5A8"));
                    t.setText("لا نتائج / No results");
                    res.addView(t);
                }
            }
        });
        box.addView(field, lp()); box.addView(sc, lp());
        holder[0] = new AlertDialog.Builder(this).setTitle("Search").setView(box)
                .setNegativeButton("Close", null).create();
        holder[0].show();
    }

    private List<QuranData.Ayah> searchEn(String query) {
        List<QuranData.Ayah> out = new ArrayList<>();
        String q = query.toLowerCase();
        for (QuranData.Ayah a : data.all) {
            String[] t = translations.get(String.valueOf(a.surah));
            if (t != null && a.number - 1 < t.length && t[a.number - 1].toLowerCase().contains(q)) out.add(a);
        }
        return out;
    }

    // ---------- SETTINGS ----------
    private void settings() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 32, 40, 32);
        boolean ar = "ar".equals(prefs.getString("lang", "ar"));

        EditText base = new EditText(this); base.setText(prefs.getString("base", AUDIO_BASE)); base.setTextSize(12);
        EditText dir = new EditText(this); dir.setText(prefs.getString("dir", "")); dir.setHint("/storage/usb/…"); dir.setTextSize(12);
        box.addView(label("Audio URL / رابط الصوت")); box.addView(base, lp());
        box.addView(label("Local folder / مجلد محلي")); box.addView(dir, lp());

        String[] langs = {"العربية", "English"};
        box.addView(menu("Language / اللغة: " + (ar ? "العربية" : "English"), v ->
                new AlertDialog.Builder(this).setTitle("Language").setItems(langs, (d, w) -> {
                    prefs.edit().putString("lang", w == 0 ? "ar" : "en").apply();
                    updateHint(); show(index); settings();
                }).show()));

        box.addView(menu("Text size / حجم النص: " + prefs.getInt("size", 30), v -> {
            String[] labels = new String[sizes.length];
            for (int i = 0; i < sizes.length; i++) labels[i] = String.valueOf(sizes[i]);
            new AlertDialog.Builder(this).setTitle("Text size").setItems(labels, (d, w) -> {
                prefs.edit().putInt("size", sizes[w]).apply(); show(index); settings();
            }).show();
        }));

        box.addView(toggle("Basmalah / البسملة", "bas", true));
        box.addView(toggle("Auto-play / تشغيل تلقائي", "auto", false));

        new AlertDialog.Builder(this).setTitle("Settings / الإعدادات").setView(box)
                .setPositiveButton("Save / حفظ", (d, w) -> prefs.edit()
                        .putString("base", base.getText().toString().trim())
                        .putString("dir", dir.getText().toString().trim()).apply())
                .setNegativeButton("Cancel / إلغاء", null).show();
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setTextColor(Color.parseColor("#9FB5A8")); t.setTextSize(13);
        t.setPadding(0, 16, 0, 4); t.setText(s); return t;
    }

    private TextView menu(String text, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setTextColor(Color.parseColor("#E8C87A")); t.setTextSize(15);
        t.setPadding(8, 20, 8, 20); t.setText(text); t.setOnClickListener(l); return t;
    }

    private TextView toggle(String text, String key, boolean def) {
        TextView t = new TextView(this);
        boolean on = prefs.getBoolean(key, def);
        t.setTextColor(Color.parseColor("#E8C87A")); t.setTextSize(15);
        t.setPadding(8, 20, 8, 20);
        t.setText((on ? "☑ " : "☐ ") + text);
        t.setOnClickListener(v -> {
            boolean nv = !prefs.getBoolean(key, def);
            prefs.edit().putBoolean(key, nv).apply();
            t.setText((nv ? "☑ " : "☐ ") + text);
        });
        return t;
    }
}
