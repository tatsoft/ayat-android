import json, re, time, urllib.request, os

BASE = "https://hmomen.com/quran/surah/%d"
ASSET = os.path.join(os.path.dirname(__file__), "app/src/main/assets/quran.json")


def props(url, tries=4):
    for n in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            h = urllib.request.urlopen(req, timeout=45).read().decode("utf-8", "replace")
            m = re.search(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', h, re.S)
            if m:
                return json.loads(m.group(1))["props"]["pageProps"]
        except Exception:
            pass
        time.sleep(2 * (n + 1))
    return None


def main():
    q = json.load(open(ASSET, encoding="utf-8"))
    for s in q["surahs"]:
        number = s[0]                 # 1..114
        props_page = props(BASE % (number + 1))  # hmomen id = index + 1
        items = (props_page or {}).get("surahId") or []
        ayahs = [[a["item"]["anum"], a["item"]["text"], a["item"]["ar_text"]]
                 for a in items if a.get("type") == "ayah"]
        if ayahs:
            s[3] = ayahs
        print("surah %3d %-18s %3d ayahs" % (number, s[2], len(s[3])), flush=True)
        time.sleep(0.15)
    raw = json.dumps(q, ensure_ascii=False, separators=(",", ":"))
    open(ASSET, "w", encoding="utf-8").write(raw)
    print("total:", sum(len(s[3]) for s in q["surahs"]), "bytes:", len(raw.encode()), flush=True)


if __name__ == "__main__":
    main()
