import json, re, time, urllib.request, os, sys

BASE = "https://hmomen.com"
ASSET = os.path.join(os.path.dirname(__file__), "app/src/main/assets/quran.json")


def page_props(url, tries=5):
    for n in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 (compatible; AyatTV/1.0)"})
            html = urllib.request.urlopen(req, timeout=60).read().decode("utf-8", "replace")
            m = re.search(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', html, re.S)
            if m:
                return json.loads(m.group(1))["props"]["pageProps"]
        except Exception as e:
            print("  retry", n + 1, str(e)[:80], flush=True)
        time.sleep(1.5 * (n + 1))
    return None


def main():
    index = page_props(BASE + "/quran")
    if not index:
        sys.exit("could not load surah index")
    surahs = index["surahs"]
    juz = index["juz"]
    print("surahs:", len(surahs), "juz:", len(juz), flush=True)
    out, empty = [], []
    for s in surahs:
        props = page_props(BASE + "/quran/surah/%d" % s["id"])
        ayahs = []
        for item in (props or {}).get("surahId") or []:
            if item.get("type") == "ayah":
                a = item["item"]
                ayahs.append([a["anum"], a["text"], a["ar_text"]])
        if not ayahs:
            empty.append(s["surah_index"])
        out.append([s["surah_index"], s["name"], s["name_en"], ayahs])
        print("surah %3d: %3d ayahs" % (s["surah_index"], len(ayahs)), flush=True)
        time.sleep(0.2)
    data = {"juz": juz, "surahs": out}
    raw = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
    with open(ASSET, "w", encoding="utf-8") as f:
        f.write(raw)
    print("TOTAL ayahs:", sum(len(s[3]) for s in out), "empty:", empty, "bytes:", len(raw.encode()), flush=True)


if __name__ == "__main__":
    main()
