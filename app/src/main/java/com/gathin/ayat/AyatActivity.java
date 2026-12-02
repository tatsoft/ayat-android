package com.gathin.ayat;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Full-Quran TV reader: configurable pool, rotation, Arabic display and online audio. */
public class AyatActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int index, position;
    private boolean paused;

    private final Runnable advance = new Runnable() {
        @Override public void run() { moveTo(index + 1); }
    };

    private TextView arabic, english, reference, counter, meta, hint, hintAr;
    private View englishRule;
    private ScrollView arabicScroll;
    private TextView audioBtn;
    private int rotationMs = 15_000;

    // ---- AUDIO (network or local folder) ----
    private android.media.MediaPlayer mp;
    private boolean audioLoading;
    private String audioBase;
    /** True while the special isti'adha / basmalah intro is playing (not a real ayah). */
    private boolean introPlaying;
    /** Set by show() when a new surah begins; the audio path plays its basmalah first. */
    private boolean pendingBasmalah;
    /** Tracks the surah of the last shown ayah, to detect a surah change. */
    private int lastSurah = -1;
    /** Whether the app has already run its first-launch isti'adha this process. */
    private boolean firstLaunchDone;
    // ---- END AUDIO ----

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#04120C"));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(72), dp(32), dp(72), dp(24));
        root.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));

        // HEADER — one row: left = ayah counter; middle = surah reference; right = app name.
        LinearLayout rowHeader = new LinearLayout(this);
        rowHeader.setOrientation(LinearLayout.HORIZONTAL);
        rowHeader.setGravity(Gravity.CENTER_VERTICAL);

        counter = label(14, "#E8C87A", Gravity.START);
        counter.setText("AYAT  ·  1 / 10");
        rowHeader.addView(counter, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        reference = label(18, "#F6F1E3", Gravity.CENTER);
        reference.setText("Al-Fatiha  1:1");
        rowHeader.addView(reference, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        meta = label(13, "#6F8C7C", Gravity.END);
        meta.setText("Juz 1  ·  Al-Fatiha  ·  10 ayat in rotation");
        rowHeader.addView(meta, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = label(16, "#7FBF9F", Gravity.END);
        title.setText("Ayat  ·  القرآن الكريم");
        rowHeader.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        box.addView(rowHeader, row());

        View headerRule = new View(this);
        headerRule.setBackgroundColor(Color.parseColor("#1FA97A"));
        LinearLayout.LayoutParams hr = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 2);
        hr.topMargin = dp(20);
        hr.bottomMargin = dp(12);
        box.addView(headerRule, hr);

        // BODY — the only scrolling region: Arabic then English, or one of them.
        arabic = label(42, "#F6F1E3", Gravity.CENTER);
        arabic.setTextDirection(View.TEXT_DIRECTION_RTL);
        arabic.setLineSpacing(dp(10), 1f);
        english = label(24, "#D9E6DC", Gravity.CENTER);
        english.setTextDirection(View.TEXT_DIRECTION_LTR);
        english.setLineSpacing(dp(6), 1f);
        LinearLayout bodyContent = new LinearLayout(this);
        bodyContent.setOrientation(LinearLayout.VERTICAL);
        bodyContent.setGravity(Gravity.CENTER);
        bodyContent.addView(arabic, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View rule = new View(this);
        rule.setBackgroundColor(Color.parseColor("#1FA97A"));
        englishRule = rule;
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(dp(160), 2);
        rl.gravity = Gravity.CENTER;
        rl.topMargin = dp(28);
        rl.bottomMargin = dp(20);
        bodyContent.addView(rule, rl);
        bodyContent.addView(english, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        arabicScroll = new ScrollView(this);
        arabicScroll.setScrollbarFadingEnabled(false);
        arabicScroll.setVerticalScrollBarEnabled(true);
        arabicScroll.addView(bodyContent, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        box.addView(arabicScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // FOOTER — mobile-style fixed bar: ⚙ | ⇦ ▶ ⇨, evenly distributed.
        LinearLayout footerBar = new LinearLayout(this);
        footerBar.setOrientation(LinearLayout.HORIZONTAL);
        footerBar.setGravity(Gravity.CENTER);
        footerBar.setPadding(dp(16), dp(14), dp(16), dp(20));

        // 1) Settings button — green rectangle with hint.
        TextView settingsBtn = new TextView(this);
        settingsBtn.setText("⚙ SETTINGS");
        settingsBtn.setTextColor(Color.parseColor("#FFFFFF"));
        settingsBtn.setTextSize(16);
        settingsBtn.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        settingsBtn.setGravity(Gravity.CENTER);
        settingsBtn.setBackgroundColor(Color.parseColor("#1FA97A"));
        settingsBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        settingsBtn.setMinWidth(dp(90));
        settingsBtn.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        footerBar.addView(settingsBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 2) Play button — blue rectangle with hint.
        audioBtn = new TextView(this);
        audioBtn.setText("\u25B6");                    // ▶ play
        audioBtn.setTextColor(Color.parseColor("#FFFFFF"));
        audioBtn.setTextSize(24);
        audioBtn.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        audioBtn.setGravity(Gravity.CENTER);
        audioBtn.setBackgroundColor(Color.parseColor("#2196F3"));
        audioBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        audioBtn.setOnClickListener(v -> {
            if (mp != null && mp.isPlaying()) {
                mp.pause();
                audioBtn.setText("\u25B6");            // ▶ play
                updateHints(false);
            } else {
                loadAudio();
                audioBtn.setText("\u23F8");            // ⏸ pause
            }
        });
        footerBar.addView(audioBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 3) Next button — green rectangle with hint (RTL: next = LEFT).
        TextView nextBtn = new TextView(this);
        nextBtn.setText("\u27A4");                     // ⇨
        nextBtn.setTextColor(Color.parseColor("#FFFFFF"));
        nextBtn.setTextSize(20);
        nextBtn.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        nextBtn.setGravity(Gravity.CENTER);
        nextBtn.setBackgroundColor(Color.parseColor("#1FA97A"));
        nextBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        nextBtn.setOnClickListener(v -> step(1));
        footerBar.addView(nextBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 4) Prev button — green rectangle with hint (RTL: prev = RIGHT).
        TextView prevBtn = new TextView(this);
        prevBtn.setText("\u27A5");                     // ⇦
        prevBtn.setTextColor(Color.parseColor("#FFFFFF"));
        prevBtn.setTextSize(20);
        prevBtn.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        prevBtn.setGravity(Gravity.CENTER);
        prevBtn.setBackgroundColor(Color.parseColor("#1FA97A"));
        prevBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        prevBtn.setOnClickListener(v -> step(-1));
        footerBar.addView(prevBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        box.addView(footerBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        hint = label(14, "#6F8C7C", Gravity.CENTER);
        box.addView(hint, row());
        hintAr = label(14, "#6F8C7C", Gravity.CENTER);
        hintAr.setTextDirection(View.TEXT_DIRECTION_RTL);
        box.addView(hintAr, row());
        setContentView(root);
        updateHints(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        buildPool();
        schedule();
    }

    @Override
    protected void onPause() {
        if (mp != null) {
            mp.pause();
            mp.release();
            mp = null;
        }
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (mp != null) {
            mp.pause();
            mp.release();
            mp = null;
        }
        super.onStop();
    }

    /** Build the ayat pool from saved settings: full Quran, one juz, or one surah. */
    private void buildPool() {
        handler.removeCallbacksAndMessages(null);
        prefs = new Prefs(this);
        rotationMs = prefs.seconds() * 1000;
        try {
            data = QuranData.load(this);
        } catch (Exception e) {
            Toast.makeText(this, "Quran data unavailable", Toast.LENGTH_LONG).show();
            return;
        }
        List<QuranData.Ayah> source;
        String mode = prefs.mode();
        if ("juz".equals(mode)) source = data.ofJuz(prefs.juz());
        else if ("surah".equals(mode)) {
            source = data.surahs.get(prefs.surah() - 1).ayahs;
        } else source = data.all;
        if (source == null || source.isEmpty()) source = data.all;

        pool.clear();
        int count = Math.min(prefs.count(), source.size());
        if ("shuffle".equals(prefs.order())) {
            List<QuranData.Ayah> copy = new ArrayList<>(source);
            Collections.shuffle(copy, new Random());
            pool.addAll(copy.subList(0, count));
        } else {
            int start = new Random().nextInt(Math.max(1, source.size() - count + 1));
            pool.addAll(source.subList(start, start + count));
        }
        position = 0;
        lastSurah = -1;
        show(0);
        // First launch: play isti'adha (the ta'awwudh) before the first ayah.
        if (!firstLaunchDone && prefs.startDua() && prefs.audio()) {
            firstLaunchDone = true;
            showIntro(0);   // file 000.mp3 of surah 1 = الاستعاذة
        }
    }

    private final List<QuranData.Ayah> pool = new ArrayList<>();
    private Prefs prefs;
    private QuranData data;

    private void schedule() {
        handler.removeCallbacks(advance);
        if (paused || pool.isEmpty()) return;
        // In audio mode let the MP3 length drive rotation; fall back to the timer
        // when no clip is actually playing (user may have paused audio).
        if (prefs != null && prefs.audio() && mp != null && mp.isPlaying()) return;
        handler.postDelayed(advance, rotationMs);
    }

    private void show(int i) {
        if (pool.isEmpty()) return;
        index = i;
        QuranData.Ayah a = pool.get(index);
        // A new surah in the pool: flag its basmalah and display it. The audio path
        // plays 001.mp3 when it next runs, without re-entering show().
        pendingBasmalah = prefs.basmalah() && a.surah != lastSurah;
        if (pendingBasmalah) lastSurah = a.surah;
        // Show basmalah for a new surah, otherwise the ayah itself.
        if (pendingBasmalah) showBasmalahText(a.surah); else showAyahText(a);
    }

    /** Display an intro recitation (isti'adha / basmalah) without changing the ayah. */
    private void showIntroText(String arabicText, String ref) {
        arabic.setVisibility(View.VISIBLE);
        english.setVisibility(View.GONE);
        englishRule.setVisibility(View.GONE);
        arabic.setText(arabicText);
        arabic.setTextSize(42);
        reference.setText(ref);
        arabicScroll.scrollTo(0, 0);
    }

    private void showBasmalahText(int surah) {
        showIntroText("بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ",
                data.surahs.get(surah - 1).name + "  " + surah + ":Bismillah");
    }

    private void showAyahText(QuranData.Ayah a) {
        String text = prefs.plain() ? QuranData.strip(a.text) : a.text;
        String lang = prefs.lang();
        arabic.setVisibility("en".equals(lang) ? View.GONE : View.VISIBLE);
        english.setVisibility("ar".equals(lang) ? View.GONE : View.VISIBLE);
        englishRule.setVisibility("ar".equals(lang) ? View.GONE : View.VISIBLE);
        arabic.setText(text);
        english.setText(Gloss.get(a.surah, a.number) != null
                ? Gloss.get(a.surah, a.number) : "—");
        arabicScroll.scrollTo(0, 0);
        arabic.post(() -> {
            int available = arabicScroll.getHeight() - dp(8);
            float size = 42f;
            arabic.setTextSize(size);
            while (arabic.getHeight() > available && size > 16f) {
                size -= 2f;
                arabic.setTextSize(size);
                arabic.requestLayout();
            }
        });
        counter.setText("AYAT  ·  " + (index + 1) + " / " + pool.size());
        QuranData.Surah surah = data.surahs.get(a.surah - 1);
        reference.setText(surah.name + "  " + a.surah + ":" + a.number);
        meta.setText("Juz " + surah.juz + "  ·  " + surah.english
                + "  ·  " + pool.size() + " ayat in rotation");
        schedule();
    }

    private void step(int dir) {
        moveTo(index + dir);
    }

    /** Stop the current clip and, if audio was active, play the ayah we just moved to. */
    private void moveTo(int next) {
        if (pool.isEmpty()) return;
        // Remember whether sound was actually on before stopping it. This keeps
        // recitation continuous when the user flips ayat mid-clip, and truly stops
        // it when the user had no audio playing.
        boolean wasPlaying = mp != null && (mp.isPlaying() || audioLoading);
        stopAudio();
        show((next % pool.size() + pool.size()) % pool.size());
        if (wasPlaying || (prefs != null && prefs.audio())) loadAudio();
    }

    private void stopAudio() {
        if (mp != null) {
            try { mp.stop(); } catch (Exception ignored) { }
            mp.release();
            mp = null;
        }
        audioLoading = false;
    }

    private void scrollText(int dir) {
        arabicScroll.smoothScrollBy(0, dir * (arabicScroll.getHeight() / 2));
        paused = true;
        updateHints(true);
    }

    private void updateHints(boolean isPaused) {
        hint.setText(isPaused ? "PAUSED   ‹ › ayah   CH ± scroll   OK resume   BLUE audio"
                : "‹ › ayah   CH ± scroll   OK pause   BLUE audio   BACK exit");
        hintAr.setText(isPaused ? "متوقف   ‹ › آية   قنوات ± تمرير   موافق متابعة   أزرق صوت"
                : "‹ › آية   قنوات ± تمرير   موافق إيقاف   أزرق صوت   رجوع خروج");
    }

    private TextView label(int sp, String colour, int gravity) {
        TextView t = new TextView(this);
        t.setTextColor(Color.parseColor(colour));
        t.setTextSize(sp);
        t.setGravity(gravity);
        t.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        return t;
    }

    private LinearLayout.LayoutParams row() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
                step(-1); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                step(1); return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                scrollText(1); return true;
            case KeyEvent.KEYCODE_CHANNEL_UP:
                scrollText(-1); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE:
                paused = !paused;
                updateHints(paused);
                schedule(); return true;
            case KeyEvent.KEYCODE_SETTINGS:
                startActivity(new Intent(this, SettingsActivity.class)); return true;
            case KeyEvent.KEYCODE_MENU:
                return true;   // reserved (Hmomen screen removed)
            case KeyEvent.KEYCODE_PROG_RED:  // 183: red button (opens Settings)
                startActivity(new Intent(this, SettingsActivity.class)); return true;
            case KeyEvent.KEYCODE_PROG_BLUE:  // 186: blue button on this Haier remote
                if (mp != null && mp.isPlaying()) {
                    stopAudio();
                    updateHints(false);
                } else {
                    loadAudio();
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                finish(); return true;
            default: return true;
        }
    }

    // ---- AUDIO (network URL or local folder) --------------------------------

    /** Play the current ayah: basmalah first on a new surah, then file 00(N+1) = ayah N. */
    private void loadAudio() {
        QuranData.Ayah a = pool.size() > 0 ? pool.get(index) : null;
        if (a == null) return;
        if (pendingBasmalah) {
            pendingBasmalah = false;
            showIntro(1);   // 001.mp3 = البسملة of this surah
        } else {
            playClip(a.surah, a.number, null);
        }
    }

    /** Play a special intro clip: fileNum 0 = isti'adha, 1 = basmalah. */
    private void showIntro(int fileNum) {
        QuranData.Ayah a = pool.size() > 0 ? pool.get(index) : null;
        int surah = a != null ? a.surah : 1;
        playClip(surah, fileNum, fileNum == 0 ? "الاستعاذة" : "البسملة");
    }

    /** Resolve and play one clip. introLabel is non-null for isti'adha/basmalah. */
    private void playClip(int surah, int fileNum, String introLabel) {
        handler.removeCallbacks(advance);   // avoid a double-advance before the clip is ready
        stopAudio();
        audioLoading = true;
        introPlaying = introLabel != null;
        final String clipSource = "local".equals(prefs.audioSource()) ? "local" : "network";
        String url;
        if ("local".equals(clipSource)) {
            String dir = prefs.localDir();
            String rel = String.format("%03d/%03d.mp3", surah, fileNum);
            url = dir.startsWith("/") ? "file://" + dir + "/" + rel
                    : dir + (dir.endsWith("/") ? "" : "/") + rel;
        } else {
            audioBase = prefs.audioBase();
            if (audioBase == null || audioBase.trim().isEmpty()) {
                audioLoading = false;
                Toast.makeText(this, "Audio server not set — check Settings", Toast.LENGTH_LONG).show();
                return;
            }
            url = String.format(audioBase, surah, fileNum);
        }
        final String clipUrl = url;
        mp = new android.media.MediaPlayer();
        mp.setOnCompletionListener(mpl -> {
            mp.release(); mp = null;
            audioLoading = false;
            boolean wasIntro = introPlaying;
            introPlaying = false;
            if (wasIntro) {
                // Intro finished: show the real ayah, then recite it.
                QuranData.Ayah a = pool.get(index);
                showAyahText(a);
                if (!paused) loadAudio();
            } else if (!paused && !pool.isEmpty()) {
                moveTo(index + 1);
            } else updateHints(paused);
        });
        mp.setOnPreparedListener(mpl -> {
            try { mp.start(); } catch (Exception ignored) { /* prepared but start failed */ }
            audioLoading = false;
            handler.removeCallbacks(advance);   // clip length now drives rotation
            counter.setText("AYAT  ·  " + (index + 1) + " / " + pool.size() + "  (♪)");
            if (introPlaying) {
                reference.setText(introLabel + "  ·  " + clipSource);
                showIntroText(introLabel.equals("الاستعاذة")
                        ? "أَعُوذُ بِاللَّهِ مِنَ الشَّيْطَانِ الرَّجِيمِ"
                        : "بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ", introLabel);
            } else {
                QuranData.Ayah a = pool.get(index);
                reference.setText(data.surahs.get(a.surah - 1).name + "  " + a.surah + ":" + a.number);
            }
            meta.setText(clipUrl);
            updateHints(true);
        });
        mp.setOnErrorListener((mpl, what, extra) -> {
            // A missing intro file (e.g. no 000.mp3 outside surah 1) must not block the ayah.
            mp.release(); mp = null;
            audioLoading = false;
            boolean wasIntro = introPlaying;
            introPlaying = false;
            Toast.makeText(this, "Playback failed for " + clipUrl, Toast.LENGTH_SHORT).show();
            if (wasIntro) show(index); else schedule();
            return true;
        });
        try {
            mp.setDataSource(clipUrl);
            mp.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
            mp.prepareAsync();   // non-blocking: network stream must not freeze the UI thread
        } catch (Exception e) {
            mp.release(); mp = null;
            audioLoading = false;
            boolean wasIntro = introPlaying;
            introPlaying = false;
            Toast.makeText(this, "Cannot load " + clipUrl, Toast.LENGTH_SHORT).show();
            if (wasIntro) show(index); else schedule();
        }
    }

    // ---- END AUDIO ----
}
