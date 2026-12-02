package com.gathin.ayat;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Settings screen: ayat pool, display, audio source (network or local folder) and recitation. */
public class SettingsActivity extends Activity {

    private static final String[] MODES = {"all", "juz", "surah"};
    private static final int[] COUNTS = {5, 10, 20, 50, 100, 200, 500, 1000};
    private static final int[] SECONDS = {10, 15, 20, 30, 60};
    private static final String[] LANGS = {"both", "ar", "en"};
    private static final String[] SOURCES = {"network", "local"};
    // Common mounts; the SAF picker (OK on the row) can supply any other folder.
    private static final String[] LOCAL_DIRS = {
            "", "/storage/usb", "/storage/usb1", "/storage/sdcard1",
            "/mnt/usb", "/storage/emulated/0/Quran"
    };

    private static final int N = 15;
    private final TextView[] values = new TextView[N];
    private final TextView[] labels = new TextView[N];
    private final LinearLayout[] rows = new LinearLayout[N];
    private int focus;
    private ScrollView scroll;
    private Prefs prefs;
    private int mode, count, juz, surah, seconds;
    private boolean translation, plain, startDua, basmalah;
    private int order, lang, source;
    private boolean audio;
    private String audioBase, localDir;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        mode = index(MODES, prefs.mode());
        count = nearest(COUNTS, prefs.count());
        juz = prefs.juz();
        surah = prefs.surah();
        seconds = nearest(SECONDS, prefs.seconds());
        translation = prefs.translation();
        plain = prefs.plain();
        order = prefs.order().equals("shuffle") ? 1 : 0;
        lang = index(LANGS, prefs.lang());
        audio = prefs.audio();
        audioBase = prefs.audioBase();
        source = index(SOURCES, prefs.audioSource());
        localDir = prefs.localDir();
        startDua = prefs.startDua();
        basmalah = prefs.basmalah();

        scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#04120C"));
        scroll.setScrollbarFadingEnabled(false);
        scroll.setVerticalScrollBarEnabled(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(64), dp(48), dp(64), dp(48));
        scroll.addView(box, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        title(box, "AYAT SETTINGS");
        String[] names = {"Source", "Ayat per round", "Juz", "Surah", "Seconds per ayah",
                "English gloss", "Plain Arabic", "Order", "Language", "Online audio",
                "Audio host", "Audio source", "Local folder", "Start with isti'adha",
                "Basmalah at each surah"};
        for (int i = 0; i < names.length; i++) row(box, names[i], i);
        TextView help = label(15, "#6F8C7C", Gravity.CENTER);
        help.setText("‹ › change   CH ± / D-pad move   OK on Local folder picks a folder   BACK save");
        help.setPadding(0, dp(32), 0, 0);
        box.addView(help);
        setContentView(scroll);
        render();
    }

    private void title(LinearLayout box, String text) {
        TextView t = label(30, "#E8C87A", Gravity.CENTER);
        t.setText(text);
        t.setPadding(0, 0, 0, dp(36));
        box.addView(t);
    }

    private void row(LinearLayout box, String name, int i) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(20), dp(14), dp(20), dp(14));
        rows[i] = r;
        labels[i] = label(20, "#7FBF9F", Gravity.START);
        labels[i].setText(name);
        r.addView(labels[i], new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        values[i] = label(20, "#F6F1E3", Gravity.END);
        r.addView(values[i], new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(r);
    }

    private void render() {
        String[] modeLabels = {"Full Quran", "One Juz", "One Surah"};
        values[0].setText(modeLabels[mode]);
        values[1].setText(String.valueOf(COUNTS[count]));
        values[2].setText(juz + " / 30");
        values[3].setText(surah + " / 114");
        values[4].setText(SECONDS[seconds] + " s");
        values[5].setText(translation ? "On" : "Off");
        values[6].setText(plain ? "On" : "Off");
        values[7].setText(order == 0 ? "Sequential" : "Shuffle");
        String[] languageLabels = {"Arabic + English", "Arabic only", "English only"};
        values[8].setText(languageLabels[lang]);
        values[9].setText(audio ? "On" : "Off");
        audioBase = audioBase.trim().isEmpty() ? "http://192.168.3.41:8100/ayatq/%03d/%03d%03d.mp3"
                : audioBase;
        String base = audioBase.endsWith(".mp3") ? audioBase : audioBase + "/{0}/{1}.mp3";
        values[10].setText(base);
        values[11].setText(source == 0 ? "Network" : "Local folder");
        values[12].setText(localDir.isEmpty() ? "(not set)" : localDir);
        values[13].setText(startDua ? "On" : "Off");
        values[14].setText(basmalah ? "On" : "Off");
        for (int i = 0; i < values.length; i++) {
            boolean on = i == focus;
            labels[i].setTextColor(Color.parseColor(on ? "#E8C87A" : "#7FBF9F"));
            values[i].setTextColor(Color.parseColor(on ? "#1FA97A" : "#F6F1E3"));
            values[i].setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
        }
        final int selected = focus;
        labels[selected].post(() -> scroll.smoothScrollTo(0,
                Math.max(0, rows[selected].getBottom() - scroll.getHeight() / 2)));
    }

    private void adjust(int dir) {
        switch (focus) {
            case 0: mode = (mode + dir + MODES.length) % MODES.length; break;
            case 1: count = (count + dir + COUNTS.length) % COUNTS.length; break;
            case 2: juz = Math.max(1, Math.min(30, juz + dir)); break;
            case 3: surah = Math.max(1, Math.min(114, surah + dir)); break;
            case 4: seconds = (seconds + dir + SECONDS.length) % SECONDS.length; break;
            case 5: translation = !translation; break;
            case 6: plain = !plain; break;
            case 7: order = 1 - order; break;
            case 8: lang = (lang + dir + LANGS.length) % LANGS.length; break;
            case 9: audio = !audio; break;
            case 10: audioBase = audioBase.substring(0, audioBase.length() - 1); break;
            case 11: source = 1 - source; break;
            case 12: localDir = LOCAL_DIRS[(index(LOCAL_DIRS, localDir) + dir + LOCAL_DIRS.length)
                    % LOCAL_DIRS.length]; break;
            case 13: startDua = !startDua; break;
            case 14: basmalah = !basmalah; break;
        }
        render();
    }

    private void save() {
        prefs.save(MODES[mode], COUNTS[count], juz, surah, SECONDS[seconds],
                translation, plain, order == 0 ? "sequential" : "shuffle", LANGS[lang],
                audio, audioBase, SOURCES[source], localDir, startDua, basmalah);
        finish();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                focus = (focus + values.length - 1) % values.length; render(); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                focus = (focus + 1) % values.length; render(); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_PAGE_UP:
                adjust(-1); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                adjust(1); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (focus == 12) {
                    // Let any installed file manager / DocumentsUI pick a folder (USB, SD, mount).
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 42);
                    return true;
                }
                save(); return true;
            case KeyEvent.KEYCODE_BACK:
                save(); return true;
            default: return true;
        }
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == 42 && result == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
                localDir = uri.toString();
                render();
            }
        }
    }

    private static int index(String[] a, String v) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(v)) return i;
        return 0;
    }

    private static int nearest(int[] a, int v) {
        int best = 0, diff = Integer.MAX_VALUE;
        for (int i = 0; i < a.length; i++) {
            int d = Math.abs(a[i] - v);
            if (d < diff) { diff = d; best = i; }
        }
        return best;
    }

    private TextView label(int sp, String colour, int gravity) {
        TextView t = new TextView(this);
        t.setTextColor(Color.parseColor(colour));
        t.setTextSize(sp);
        t.setGravity(gravity);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
