package com.gathin.ayat.mobile;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The complete Quran bundled in assets: juz, surahs and ayahs from hmomen.com. */
final class QuranData {

    static final class Ayah {
        final int surah;      // 1-based surah number
        final int number;     // verse number within the surah
        final String text;    // Arabic with diacritics
        final String plain;   // Arabic without diacritics (for search)

        Ayah(int surah, int number, String text, String plain) {
            this.surah = surah;
            this.number = number;
            this.text = text;
            this.plain = plain;
        }
    }

    static final class Surah {
        final int number;
        final String name;
        final String english;
        final List<Ayah> ayahs;
        final int juz;

        Surah(int number, String name, String english, List<Ayah> ayahs, int juz) {
            this.number = number;
            this.name = name;
            this.english = english;
            this.ayahs = Collections.unmodifiableList(ayahs);
            this.juz = juz;
        }
    }

    final List<Surah> surahs;
    final List<Ayah> all;

    private QuranData(List<Surah> surahs, List<Ayah> all) {
        this.surahs = Collections.unmodifiableList(surahs);
        this.all = Collections.unmodifiableList(all);
    }

    static QuranData load(Context ctx) throws Exception {
        InputStream in = ctx.getAssets().open("quran.json");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        JSONObject root = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));

        JSONArray juzMap = root.getJSONArray("juz");
        int[] startSurah = new int[juzMap.length() + 1];
        for (int i = 0; i < juzMap.length(); i++) {
            JSONObject j = juzMap.getJSONObject(i);
            startSurah[j.getInt("id")] = j.getInt("surah_start");
        }

        JSONArray arr = root.getJSONArray("surahs");
        List<Surah> surahs = new ArrayList<>();
        List<Ayah> all = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONArray s = arr.getJSONArray(i);
            int number = s.getInt(0);
            String name = s.getString(1);
            String english = s.getString(2);
            JSONArray ayahsJson = s.getJSONArray(3);
            List<Ayah> ayahs = new ArrayList<>();
            for (int j = 0; j < ayahsJson.length(); j++) {
                JSONArray a = ayahsJson.getJSONArray(j);
                String text = a.getString(1);
                Ayah ayah = new Ayah(number, a.getInt(0), text, strip(text));
                ayahs.add(ayah);
                all.add(ayah);
            }
            surahs.add(new Surah(number, name, english, ayahs, juzOf(number, startSurah)));
        }
        return new QuranData(surahs, all);
    }

    private static int juzOf(int surah, int[] startSurah) {
        int found = 1;
        for (int j = 1; j < startSurah.length; j++) {
            if (startSurah[j] > 0 && startSurah[j] <= surah) found = j;
        }
        return found;
    }

    /** Match without Arabic diacritics so "الحمد" finds "الْحَمْدُ". */
    static String strip(String s) {
        return s.replaceAll("[\\u064B-\\u0652\\u0670\\u0640]", "");
    }

    /** Ayahs of one juz (by the surah where each juz starts, approximated from surah metadata). */
    List<Ayah> ofJuz(int juz) {
        List<Ayah> result = new ArrayList<>();
        for (Surah s : surahs) if (s.juz == juz) result.addAll(s.ayahs);
        return result;
    }

    List<Ayah> search(String query) {
        String q = strip(query.trim());
        List<Ayah> result = new ArrayList<>();
        for (Ayah a : all) if (a.plain.contains(q)) result.add(a);
        return result;
    }
}
