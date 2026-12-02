package com.gathin.ayat;

import android.content.Context;
import android.content.SharedPreferences;

/** Settings persisted on the TV: how many ayat to show and how to show them. */
final class Prefs {
    private static final String NAME = "ayat";
    static final String MODE = "mode";           // "all" | "juz" | "surah"
    static final String COUNT = "count";         // 1..1000 ayat per rotation
    static final String JUZ = "juz";             // 1..30
    static final String SURAH = "surah";         // 1..114
    static final String SECONDS = "seconds";     // rotation seconds (10..120)
    static final String TRANSLATION = "translation"; // show English gloss (bool)
    static final String PLAIN = "plain";         // strip diacritics (bool)
    static final String ORDER = "order";         // "sequential" | "shuffle"
    static final String LANG = "lang";           // "both" | "ar" | "en"
    static final String AUDIO = "audio";         // online audio mode (bool)
    static final String AUDIO_BASE = "audioBase"; // audio URL template, e.g. http://host/%04d/%03d.mp3
    static final String AUDIO_SOURCE = "audioSource"; // "network" | "local"
    static final String LOCAL_DIR = "localDir";  // local folder URI (USB/SD/network mount)
    static final String START_DUA = "startDua";   // play isti'adha on first launch (bool)
    static final String BASMALAH = "basmalah";   // play+show basmalah at each surah start (bool)
    private static final String DEFAULT_AUDIO_BASE =
            "http://192.168.3.41:8100/ayatq/%03d/%03d%03d.mp3";

    private final SharedPreferences p;

    Prefs(Context ctx) {
        p = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    String mode() { return p.getString(MODE, "all"); }
    int count() { return p.getInt(COUNT, 10); }
    int juz() { return p.getInt(JUZ, 1); }
    int surah() { return p.getInt(SURAH, 1); }
    int seconds() { return p.getInt(SECONDS, 15); }
    boolean translation() { return p.getBoolean(TRANSLATION, true); }
    boolean plain() { return p.getBoolean(PLAIN, false); }
    String order() { return p.getString(ORDER, "sequential"); }
    String lang() { return p.getString(LANG, "both"); }
    boolean audio() { return p.getBoolean(AUDIO, false); }
    String audioSource() { return p.getString(AUDIO_SOURCE, "network"); }
    String localDir() { return p.getString(LOCAL_DIR, ""); }
    boolean startDua() { return p.getBoolean(START_DUA, false); }
    boolean basmalah() { return p.getBoolean(BASMALAH, false); }
    String audioBase() {
        String v = p.getString(AUDIO_BASE, "");
        // Migrate stale defaults / old servers to the current Docker audio server.
        if (v == null || v.trim().isEmpty()
                || v.contains("192.168.3.79")
                || v.contains("192.168.3.41:8080")
                || v.contains("192.168.3.41:8100")
                || v.contains("192.168.3.42:8080")
                || v.contains("192.168.3.70:8100")) {
            v = DEFAULT_AUDIO_BASE;
            p.edit().putString(AUDIO_BASE, v).apply();
        }
        return v;
    }

    void save(String mode, int count, int juz, int surah, int seconds,
              boolean translation, boolean plain, String order, String lang,
              boolean audio, String audioBase, String audioSource, String localDir,
              boolean startDua, boolean basmalah) {
        p.edit()
                .putString(MODE, mode).putInt(COUNT, count).putInt(JUZ, juz)
                .putInt(SURAH, surah).putInt(SECONDS, seconds)
                .putBoolean(TRANSLATION, translation).putBoolean(PLAIN, plain)
                .putString(ORDER, order).putString(LANG, lang)
                .putBoolean(AUDIO, audio).putString(AUDIO_BASE, audioBase)
                .putString(AUDIO_SOURCE, audioSource).putString(LOCAL_DIR, localDir)
                .putBoolean(START_DUA, startDua).putBoolean(BASMALAH, basmalah).apply();
    }
}
