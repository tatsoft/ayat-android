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
import android.text.Editable;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gesture-first Quran reader with a horizontal control bar, Shia tafsir (Al-Amthal),
 * dual language, and a unified Islamic theme.
 */
public class MainActivity extends Activity {
    private static final String PREF = "m";
    private static final String BASE = "http://192.168.3.41:8100/ayatq/%04d/%03d.mp3";
    private static final String BASMALAH = "بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ";
    private static final String AMTHAL = "الأمثل في تفسیر کتاب الله المنزل";
    private static final String TAFSIR_URL = "https://quran.inoor.ir/fa/ayah/%d/%d/commentary";
    private static final int GOLD = 0xFFE8C87A, CREAM = 0xFFF5F0E1, INK = 0xFF0A1A12;

    private QuranData data;
    private Map<String, String[]> en = new HashMap<>(), tajweed = new HashMap<>();
    private SharedPreferences prefs;
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private MediaPlayer mp;
    private List<QuranData.Ayah> pool = new ArrayList<>();
    private int index = 0;
    private boolean playing;
    private TextView arabic, ref, now, hint, counter;
    private TextView playBtn;
    private final int[] sizes = {18, 22, 26, 30, 36, 44};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(PREF, MODE_PRIVATE);
        try {
            data = QuranData.load(this);
            en = readMap("quran-en.json");
            tajweed = readMap("quran-tajweed.json");
        } catch (Exception e) {
            Toast.makeText(this, "Quran data failed to load", Toast.LENGTH_LONG).show();
            finish(); return;
        }
        pool = new ArrayList<>(data.all);
        setContentView(buildUi());
        show(0);
    }

    @Override protected void onDestroy() { super.onDestroy(); stop(); net.shutdownNow(); }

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

    // ---------- touch ----------
    /** Simple frame: gesture listener lives on the text area; bar gets normal clicks. */
    private static class GestureRoot extends FrameLayout {
        GestureRoot(Context c) { super(c); }
    }

    private View buildUi() {
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { toggle(); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { toggleLang(); return true; }
            @Override public void onLongPress(MotionEvent e) { search(); }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) > 80 && Math.abs(vx) > Math.abs(vy)) { step(vx < 0 ? 1 : -1); return true; }
                return false;
            }
        });

        GestureRoot root = new GestureRoot(this);
        root.setBackgroundResource(R.drawable.bg_app);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        // Gestures live on the text surface only — the control bar keeps its own clicks.
        content.setOnTouchListener((v, e) -> {
            if (e.getPointerCount() == 2 && e.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                settings(); return true;
            }
            return gd.onTouchEvent(e);
        });
        ref = txt(GOLD, 14, true); ref.setGravity(Gravity.CENTER); ref.setPadding(0, 20, 0, 4);
        arabic = txt(CREAM, 30, false); arabic.setGravity(Gravity.CENTER);
        arabic.setLineSpacing(14, 1.6f); arabic.setPadding(40, 24, 40, 24);

        ScrollView scroll = new ScrollView(this);
        LinearLayout middle = new LinearLayout(this);
        middle.setOrientation(LinearLayout.VERTICAL);
        middle.addView(arabic, lp());
        scroll.addView(middle, new ScrollView.LayoutParams(-1, -2));

        now = txt(GOLD, 13, false); now.setGravity(Gravity.CENTER); now.setPadding(0, 6, 0, 2);
        counter = txt(0xFF9FB5A8, 12, false); counter.setGravity(Gravity.CENTER);
        hint = txt(0xFF80988A, 11, false); hint.setGravity(Gravity.CENTER); hint.setPadding(0, 8, 0, 4);
        updateHint();

        content.addView(ref, lp());
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        content.addView(now, lp()); content.addView(counter, lp()); content.addView(hint, lp());
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        // Horizontal control bar at the very bottom — never covers the text.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(0xE60A1A12);
        bar.setTag("bar");
        bar.setPadding(8, 10, 8, 10);
        for (TextView b : new TextView[]{
                btn("⏮", v -> step(-1)),
                playBtn = btn("▶", v -> toggle()),
                btn("⏭", v -> step(1)),
                btn("⌕", v -> search()),
                btn("☰", v -> surahs()),
                btn("❔", v -> showTafsir()),
                btn("ع", v -> toggleLang()),
                btn("⚙", v -> settings())}) {
            bar.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        bar.setTranslationY(-70);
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
        TextView t = txt(GOLD, 20, true);
        t.setText(label); t.setGravity(Gravity.CENTER); t.setPadding(0, 10, 0, 10);
        t.setBackgroundResource(R.drawable.fab_bg);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
        p.setMargins(3, 0, 3, 0); t.setLayoutParams(p);
        t.setOnClickListener(l);
        return t;
    }

    private void updateHint() {
        boolean ar = "ar".equals(prefs.getString("lang", "ar"));
        hint.setText(ar ? "اسحب للتنقل · اضغط للتشغيل · نقرتان للغة"
                : "Swipe to navigate · Tap to play · Double-tap language");
    }

    private void show(int i) {
        if (pool.isEmpty()) return;
        index = (i + pool.size()) % pool.size();
        QuranData.Ayah a = pool.get(index);
        QuranData.Surah s = data.surahs.get(a.surah - 1);
        boolean ar = "ar".equals(prefs.getString("lang", "ar"));
        ref.setText((ar ? s.name : s.english) + "  " + a.surah + ":" + a.number);
        String[] t = (ar ? tajweed : en).get(String.valueOf(a.surah));
        arabic.setText(t != null && a.number - 1 < t.length ? t[a.number - 1] : a.text);
        arabic.setTextSize(prefs.getInt("size", 30));
        counter.setText((index + 1) + " / " + pool.size());
        now.setText("");
        updatePlayBtn();
    }

    private void updatePlayBtn() { if (playBtn != null) playBtn.setText(playing ? "⏸" : "▶"); }

    private void step(int d) { stop(); show(index + d); }
    private void toggle() { if (playing) stop(); else play(); }

    private void toggleLang() {
        String next = "ar".equals(prefs.getString("lang", "ar")) ? "en" : "ar";
        prefs.edit().putString("lang", next).apply();
        updateHint(); show(index);
        Toast.makeText(this, next.equals("ar") ? "العربية" : "English", Toast.LENGTH_SHORT).show();
    }

    // ---------- audio ----------
    private void play() {
        if (pool.isEmpty()) return;
        QuranData.Ayah a = pool.get(index);
        playing = true; updatePlayBtn();
        boolean bas = a.number == 1 && prefs.getBoolean("bas", true);
        playClip(a.surah, bas ? 1 : a.number + 1, bas ? BASMALAH : null);
    }

    private void playClip(int surah, int fileNum, String intro) {
        stop();
        playing = true; updatePlayBtn();
        String src = prefs.getString("src", "network"), url;
        if ("local".equals(src)) {
            String dir = prefs.getString("dir", "");
            String rel = String.format("%04d/%03d.mp3", surah, fileNum);
            url = dir.isEmpty() ? "" : (dir.startsWith("/") ? "file://" : "") + dir + (dir.endsWith("/") ? "" : "/") + rel;
        } else url = String.format(prefs.getString("base", BASE), surah, fileNum);
        if (url.isEmpty()) { Toast.makeText(this, "Set audio folder in settings", Toast.LENGTH_LONG).show(); stop(); return; }
        now.setText("♪ " + (intro != null ? intro : "playing…"));
        mp = new MediaPlayer();
        mp.setOnPreparedListener(m -> { try { m.start(); } catch (Exception ignored) {} });
        mp.setOnCompletionListener(m -> {
            stop();
            if (intro != null && !pool.isEmpty() && pool.get(index).number == 1)
                playClip(surah, pool.get(index).number + 1, null);
            else if (prefs.getBoolean("auto", false)) { show(index + 1); play(); }
        });
        mp.setOnErrorListener((m, w, e) -> {
            stop(); Toast.makeText(this, "Audio failed — check source in ⚙", Toast.LENGTH_LONG).show();
            return true;
        });
        try {
            mp.setDataSource(url); mp.setAudioStreamType(AudioManager.STREAM_MUSIC); mp.prepareAsync();
        } catch (Exception e) { stop(); Toast.makeText(this, "Cannot play: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    private void stop() {
        if (mp != null) { try { mp.stop(); } catch (Exception ignored) {} mp.release(); mp = null; }
        playing = false;
        if (now != null) now.setText("");
        updatePlayBtn();
    }

    // ---------- dialogs (high contrast) ----------
    private LinearLayout dialogBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(INK);
        box.setPadding(32, 24, 32, 24);
        return box;
    }
    private AlertDialog showDialog(String title, View view) {
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog)
                .setTitle(title).setView(view).setNegativeButton("✕", null).create();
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
            row.setText(s.number + ". " + s.name + " — " + s.english);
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
        holder[0] = showDialog("📖 Surahs / السور", box);
    }

    private void search() {
        LinearLayout box = dialogBox();
        EditText field = new EditText(this);
        field.setHint("ابحث / Search…"); field.setTextColor(CREAM); field.setHintTextColor(0xFF9FB5A8);
        field.setTextSize(18);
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
                    row.setText(data.surahs.get(a.surah - 1).name + " " + a.surah + ":" + a.number);
                    row.setOnClickListener(v -> { pool = new ArrayList<>(hits); show(hits.indexOf(a)); holder[0].dismiss(); });
                    res.addView(row, lp());
                }
                if (hits.isEmpty()) { TextView t = txt(0xFF9FB5A8, 14, false); t.setText("لا نتائج / No results"); res.addView(t, lp()); }
            }
        });
        box.addView(field, lp());
        ScrollView sc = new ScrollView(this); sc.addView(res); box.addView(sc, lp());
        holder[0] = showDialog("Search / البحث", box);
    }

    private List<QuranData.Ayah> searchEn(String query) {
        List<QuranData.Ayah> out = new ArrayList<>();
        String q = query.toLowerCase();
        for (QuranData.Ayah a : data.all) {
            String[] t = en.get(String.valueOf(a.surah));
            if (t != null && a.number - 1 < t.length && t[a.number - 1].toLowerCase().contains(q)) out.add(a);
        }
        return out;
    }

    // ---------- Shia tafsir: Al-Amthal by Nasir Makarim Shirazi ----------
    private void showTafsir() {
        QuranData.Ayah a = pool.get(index);
        LinearLayout box = dialogBox();
        TextView body = txt(CREAM, 15, false);
        body.setLineSpacing(8, 1.4f);
        body.setText("…جارٍ تحميل تفسير الأمثل");
        ScrollView sc = new ScrollView(this); sc.addView(body, lp());
        box.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));
        showDialog("📖 الأمثل — الشيرازي", box);
        net.execute(() -> {
            String result = fetchAmthal(a.surah, a.number);
            runOnUiThread(() -> body.setText(result == null
                    ? "تعذّر تحميل التفسير — تحقق من الاتصال بالإنترنت."
                    : result));
        });
    }

    /** Scrapes the inoor.ir Nuxt payload for the Al-Amthal tafsir entry. */
    private String fetchAmthal(int surah, int ayah) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(String.format(TAFSIR_URL, surah, ayah)).openConnection();
            c.setConnectTimeout(12000); c.setReadTimeout(15000);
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
                            if (t >= 0 && t < d.length() && d.optString(t).length() > 60) {
                                String text = d.getString(t);
                                return text.length() > 1400 ? text.substring(0, 1400) + "…" : text;
                            }
                        }
                    }
                }
            }
            return null;
        } catch (Exception e) { return null; }
    }

    // ---------- settings ----------
    private void settings() {
        LinearLayout box = dialogBox();
        EditText base = new EditText(this); base.setText(prefs.getString("base", BASE)); base.setTextSize(12);
        base.setTextColor(CREAM);
        EditText dir = new EditText(this); dir.setText(prefs.getString("dir", "")); dir.setHint("/storage/usb/…");
        dir.setTextSize(12); dir.setTextColor(CREAM); dir.setHintTextColor(0xFF9FB5A8);
        box.addView(label("Audio URL / رابط الصوت")); box.addView(base, lp());
        box.addView(label("Local folder / مجلد محلي")); box.addView(dir, lp());
        box.addView(menu("Language / اللغة: " + ("ar".equals(prefs.getString("lang", "ar")) ? "العربية" : "English"), v -> {
            new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog).setTitle("Language")
                    .setItems(new String[]{"العربية", "English"}, (d, w) -> {
                        prefs.edit().putString("lang", w == 0 ? "ar" : "en").apply(); updateHint(); show(index);
                    }).show();
        }));
        box.addView(menu("Text size / حجم النص: " + prefs.getInt("size", 30), v -> {
            String[] labels = new String[sizes.length];
            for (int i = 0; i < sizes.length; i++) labels[i] = String.valueOf(sizes[i]);
            new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog).setTitle("Text size")
                    .setItems(labels, (d, w) -> { prefs.edit().putInt("size", sizes[w]).apply(); show(index); }).show();
        }));
        box.addView(toggle("Basmalah / البسملة", "bas", true));
        box.addView(toggle("Auto-play / تشغيل تلقائي", "auto", false));
        new AlertDialog.Builder(this, android.R.style.Theme_Holo_Dialog).setTitle("Settings / الإعدادات")
                .setView(box)
                .setPositiveButton("Save / حفظ", (d, w) -> prefs.edit()
                        .putString("base", base.getText().toString().trim())
                        .putString("dir", dir.getText().toString().trim()).apply())
                .setNegativeButton("Cancel / إلغاء", null).show();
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
