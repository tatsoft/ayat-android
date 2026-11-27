package com.gathin.ayat.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Touch-first Quran reader for phones: search, surah list, audio, settings. */
public class MainActivity extends Activity {
    private static final String P = "m";
    private static final String AUDIO_BASE = "http://192.168.3.41:8100/ayatq/%04d/%03d.mp3";
    private static final String BASMALAH = "بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ";

    private QuranData data;
    private SharedPreferences prefs;
    private final Handler handler = new Handler();
    private MediaPlayer mp;
    private List<QuranData.Ayah> pool = new ArrayList<>();
    private int index = 0, textSize = 26;
    private boolean playing;

    private TextView arabic, plain, ref, now, counter;
    private Button playBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(P, MODE_PRIVATE);
        textSize = prefs.getInt("size", 26);
        try { data = QuranData.load(this); }
        catch (Exception e) { Toast.makeText(this, "Quran data failed to load", Toast.LENGTH_LONG).show(); finish(); return; }
        setContentView(root());
        pool = new ArrayList<>(data.all);
        show(0);
    }

    // ---------- UI ----------
    private View root() {
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setBackgroundColor(Color.rgb(12, 28, 22));

        LinearLayout top = bar();
        ref = tv("#E8C87A", 15); ref.setGravity(Gravity.CENTER);
        ref.setPadding(0, 18, 0, 4);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(32, 16, 32, 24);
        arabic = tv("#F2EEE2", textSize);
        arabic.setGravity(Gravity.CENTER);
        arabic.setLineSpacing(10, 1.35f);
        plain = tv("#9FB5A8", 17); plain.setGravity(Gravity.CENTER);
        plain.setPadding(0, 24, 0, 0);
        body.addView(arabic, lp()); body.addView(plain, lp());
        scroll.addView(body, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        counter = tv("#6F8C7C", 13); counter.setGravity(Gravity.CENTER);
        counter.setPadding(0, 6, 0, 6);

        LinearLayout nav = bar();
        nav.addView(btn("◀ Previous", v -> step(-1)));
        playBtn = btn("▶ Play", v -> toggle());
        nav.addView(playBtn);
        nav.addView(btn("Next ▶", v -> step(1)));

        LinearLayout tools = bar();
        tools.addView(btn("🔍 Search", v -> search()));
        tools.addView(btn("📖 Surahs", v -> surahs()));
        tools.addView(btn("⚙", v -> settings()));

        now = tv("#55705F", 12); now.setGravity(Gravity.CENTER);
        now.setPadding(0, 4, 0, 12);

        main.addView(top, lp()); main.addView(ref, lp());
        main.addView(scroll); main.addView(counter, lp());
        main.addView(nav, lp()); main.addView(tools, lp());
        main.addView(now, lp());
        return main;
    }

    private LinearLayout bar() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private LinearLayout.LayoutParams lp() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView tv(String color, int size) {
        TextView t = new TextView(this);
        t.setTextColor(Color.parseColor(color));
        t.setTextSize(size);
        return t;
    }

    private Button btn(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setTextColor(Color.parseColor("#E8C87A"));
        b.setBackgroundColor(Color.parseColor("#1C3A2C"));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(8, 4, 8, 4);
        b.setLayoutParams(p);
        b.setOnClickListener(l);
        return b;
    }

    private void show(int i) {
        if (pool.isEmpty()) return;
        index = (i + pool.size()) % pool.size();
        QuranData.Ayah a = pool.get(index);
        QuranData.Surah s = data.surahs.get(a.surah - 1);
        ref.setText(s.name + "  " + a.surah + ":" + a.number);
        arabic.setText(a.text);
        plain.setText(prefs.getBoolean("trans", false) ? s.english : QuranData.strip(a.text));
        counter.setText((index + 1) + " / " + pool.size());
    }

    private void step(int d) { stop(); show(index + d); }

    // ---------- AUDIO ----------
    private void toggle() { if (playing) stop(); else play(); }

    private void play() {
        if (pool.isEmpty()) return;
        QuranData.Ayah a = pool.get(index);
        playing = true;
        playBtn.setText("⏸ Pause");
        // basmalah at the start of a surah (file 001), then ayah N = file 00(N+1)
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
        if (url.isEmpty()) { Toast.makeText(this, "Set audio folder in settings", Toast.LENGTH_LONG).show(); playing = false; playBtn.setText("▶ Play"); return; }
        now.setText("♪ " + (intro != null ? intro : url));
        mp = new MediaPlayer();
        mp.setOnPreparedListener(m -> { try { m.start(); } catch (Exception ignored) {} });
        mp.setOnCompletionListener(m -> {
            stop();
            if (intro != null && pool.get(index).number == 1) playClip(surah, pool.get(index).number + 1, null);
            else if (prefs.getBoolean("auto", false)) { show(index + 1); play(); }
            else playBtn.setText("▶ Play");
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
        if (playBtn != null) playBtn.setText("▶ Play");
        now.setText("");
        handler.removeCallbacksAndMessages(null);
    }

    @Override protected void onDestroy() { super.onDestroy(); stop(); }

    // ---------- SEARCH ----------
    private void search() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 24, 32, 24);
        EditText field = new EditText(this); field.setHint("ابحث في القرآن…"); field.setTextSize(18);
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
                List<QuranData.Ayah> hits = data.search(q);
                for (int k = 0; k < Math.min(hits.size(), 100); k++) {
                    QuranData.Ayah a = hits.get(k);
                    TextView row = tv("#E8C87A", 15);
                    row.setText(data.surahs.get(a.surah - 1).name + " " + a.surah + ":" + a.number + "  —  " + QuranData.strip(a.text));
                    row.setPadding(8, 14, 8, 14);
                    row.setOnClickListener(v -> { pool = new ArrayList<>(hits); show(hits.indexOf(a)); holder[0].dismiss(); });
                    res.addView(row);
                }
                if (hits.isEmpty()) { TextView t = tv("#9FB5A8", 15); t.setText("لا نتائج"); res.addView(t); }
            }
        });
        box.addView(field, lp()); box.addView(sc, lp());
        holder[0] = new AlertDialog.Builder(this).setTitle("Search").setView(box).setNegativeButton("Close", null).create();
        holder[0].show();
    }

    // ---------- SURAHS ----------
    private void surahs() {
        String[] names = new String[data.surahs.size()];
        for (int i = 0; i < names.length; i++) {
            QuranData.Surah s = data.surahs.get(i);
            names[i] = (i + 1) + "  " + s.name + "  (" + s.english + ")";
        }
        new AlertDialog.Builder(this).setTitle("Surahs").setItems(names, (d, w) -> {
            pool = new ArrayList<>(data.surahs.get(w).ayahs);
            show(0);
        }).setNegativeButton("Close", null).show();
    }

    // ---------- SETTINGS ----------
    private void settings() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 24, 32, 24);
        EditText base = new EditText(this); base.setText(prefs.getString("base", AUDIO_BASE)); base.setTextSize(13);
        EditText dir = new EditText(this); dir.setText(prefs.getString("dir", "")); dir.setHint("/storage/usb/… or folder path"); dir.setTextSize(13);
        box.addView(label("Audio source (network / local)"));
        box.addView(base, lp());
        box.addView(label("Local folder (USB / SD / any path)"));
        box.addView(dir, lp());
        String[] sizes = {"20", "24", "28", "32", "38"};
        box.addView(check("Basmalah at surah start", "bas", true));
        box.addView(check("Auto-play next ayah", "auto", false));
        box.addView(check("English translation", "trans", false));
        final Button[] sizeHolder = new Button[1];
        sizeHolder[0] = btn("Text size: " + textSize, v -> {
            new AlertDialog.Builder(this).setTitle("Text size").setItems(sizes, (d, w) -> {
                textSize = Integer.parseInt(sizes[w]); prefs.edit().putInt("size", textSize).apply(); arabic.setTextSize(textSize); sizeHolder[0].setText("Text size: " + textSize);
            }).show();
        });
        box.addView(sizeHolder[0], lp());
        new AlertDialog.Builder(this).setTitle("Settings")
            .setView(box)
            .setPositiveButton("Save", (d, w) -> prefs.edit()
                .putString("base", base.getText().toString().trim())
                .putString("dir", dir.getText().toString().trim()).apply())
            .setNegativeButton("Cancel", null).show();
    }

    private TextView label(String s) { TextView t = tv("#9FB5A8", 13); t.setText(s); t.setPadding(0, 12, 0, 4); return t; }

    private Button check(String text, String key, boolean def) {
        final Button[] holder = new Button[1];
        holder[0] = btn((prefs.getBoolean(key, def) ? "☑ " : "☐ ") + text, v -> {
            boolean nv = !prefs.getBoolean(key, def);
            prefs.edit().putBoolean(key, nv).apply();
            holder[0].setText((nv ? "☑ " : "☐ ") + text);
        });
        return holder[0];
    }
}
