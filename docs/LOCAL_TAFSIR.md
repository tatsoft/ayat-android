# Local Al-Amthal tafsir index

The mobile app can read the full "Al-Amthal fi Tafsir Kitab Allah al-Manzal"
by al-Shirazi from two plain files in its external files directory:

- `amthal_full.jsonl` — one JSON object per ayah: `key` (`SSS:AAA`), `text`,
  `length`, `groupStart`, `groupEnd`, `verseStart`, `verseEnd`.
- `amthal_offsets.txt` — `key<TAB>byte-offset` index for random access.

Generate them on a workstation:

```sh
python3 tools/build_amthal_index.py --volumes 1-20 --out amthal_full.jsonl
```

Push them to the device:

```sh
adb push amthal_full.jsonl /sdcard/Android/data/com.gathin.ayat.mobile/files/
adb push amthal_offsets.txt /sdcard/Android/data/com.gathin.ayat.mobile/files/
```

Then choose **Settings -> Tafsir source -> Offline (local file)**. The online
source (inoor.ir) remains available and is the default.

Notes:
- The source groups ayat into ranges (e.g. `الآيات 8 الى 16`). The app shows the
  group range in the title, highlights the selected ayah and scrolls to it;
  the commentary text is never split artificially.
- The older `tools/download_amthal.py` uses inoor's JSON API but that endpoint
  is limited to 30 requests/day, so the HTML book index above is preferred.
- Search inside the tafsir dialog highlights matches; pinch-to-zoom works on
  both the ayah text and the tafsir text.
