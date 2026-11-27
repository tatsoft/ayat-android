package com.gathin.ayat;

import java.util.HashMap;
import java.util.Map;

/** Short English glosses keyed by "surah:ayah"; only well-known verses are covered. */
final class Gloss {
    private static final Map<String, String> MAP = new HashMap<>();
    static {
        MAP.put("1:1", "In the name of Allah, the Most Gracious, the Most Merciful.");
        MAP.put("1:2", "All praise is for Allah, Lord of all worlds.");
        MAP.put("1:3", "The Most Gracious, the Most Merciful.");
        MAP.put("1:4", "Master of the Day of Judgement.");
        MAP.put("1:5", "You alone we worship, and You alone we ask for help.");
        MAP.put("1:6", "Guide us along the straight path.");
        MAP.put("2:255", "Allah — there is no god but Him, the Ever-Living, the Sustainer of all.");
        MAP.put("2:153", "You who believe, seek help through patience and prayer.");
        MAP.put("3:103", "Hold fast to the rope of Allah together, and do not divide.");
        MAP.put("3:169", "Never think those slain in Allah's cause are dead; they are alive with their Lord.");
        MAP.put("2:286", "Allah does not burden any soul beyond its capacity.");
        MAP.put("5:2", "Help one another in goodness and mindfulness of Allah.");
        MAP.put("55:1", "The Most Gracious taught the Quran.");
        MAP.put("112:1", "Say: He is Allah, the One.");
        MAP.put("103:1", "By time.");
        MAP.put("103:2", "Mankind is indeed in loss.");
        MAP.put("113:1", "Say: I seek refuge with the Lord of the dawn.");
        MAP.put("114:1", "Say: I seek refuge with the Lord of mankind.");
    }

    static String get(int surah, int ayah) {
        return MAP.get(surah + ":" + ayah);
    }
}
