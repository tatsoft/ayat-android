#!/usr/bin/env python3
"""Download and index the full Al-Amthal (Al-Shirazi) tafsir for every Quran ayah.

Uses inoor.ir public JSON APIs:
  1. /api/Ayah/ListCommentary  -> commentary Id for (surah, ayah) with BookId=129
  2. /api/commentary/GetCommentary -> full uncropped Text for that Id

Output is JSON Lines (one record per ayah) so the run is resumable.
"""
import argparse, html, json, os, re, sys, time, urllib.error, urllib.parse, urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from threading import Lock

LIST_URL = "https://apiquran.inoor.ir/api/Ayah/ListCommentary"
FULL_URL = "https://apiquran.inoor.ir/api/commentary/GetCommentary"
BOOK_ID = 129  # الأمثل في تفسیر کتاب الله المنزل
QURAN_INDEX = "/home/tatsoftku/Documents/quran-index.json"
HEADERS = {"User-Agent": "Mozilla/5.0 (compatible; AyatTafsirIndex/1.0)"}

_lock = Lock()


class QuotaExceeded(RuntimeError):
    pass


def get_json(url, params, tries=5):
    full = url + "?" + urllib.parse.urlencode(params)
    last = None
    for attempt in range(tries):
        try:
            req = urllib.request.Request(full, headers=HEADERS)
            with urllib.request.urlopen(req, timeout=40) as r:
                payload = json.load(r)
            if payload.get("IsSuccess") is False or str(payload.get("StatusCode")) == "429":
                raise QuotaExceeded(payload.get("Message", "API quota exceeded"))
            return payload
        except Exception as e:
            last = e
            if "429" in str(e) or "500" in str(e) or "502" in str(e) or "503" in str(e):
                time.sleep(1.5 * (attempt + 1))
            else:
                time.sleep(0.5 * (attempt + 1))
    raise RuntimeError(f"failed {full}: {last}")


def clean_html(raw):
    if not raw:
        return ""
    s = re.sub(r"(?i)<br\s*/?>|</p>|</div>|</li>", "\n", raw)
    s = re.sub(r"<[^>]+>", "", s)
    s = html.unescape(s).replace("\r", "")
    s = re.sub(r"\n{3,}", "\n\n", s)
    return s.strip()


def fetch_one(surah, ayah):
    listing = get_json(LIST_URL, {
        "ayahNumber": ayah, "bookIds": BOOK_ID, "language": "fa",
        "order": 0, "pageNumber": 1, "pageSize": 20, "surahId": surah,
    })
    rows = (listing.get("Data") or {}).get("ResultSet1") or []
    row = next((r for r in rows if int(r.get("BookId", -1)) == BOOK_ID), None)
    if not row:
        return {"key": f"{surah:03d}:{ayah:03d}", "surah": surah, "ayah": ayah,
                "error": "no Amthal entry", "text": ""}
    cid = int(row["Id"])
    detail = get_json(FULL_URL, {
        "bySarAyah": "true", "checkAuth": "false", "id": cid,
        "language": "fa", "returnUrl": "",
    })
    data = detail.get("Data") or {}
    text = clean_html(data.get("Text") or "")
    if len(text) < 80:
        text = clean_html(data.get("Brief") or "")
    return {
        "key": f"{surah:03d}:{ayah:03d}", "surah": surah, "ayah": ayah,
        "id": cid, "length": len(text), "text": text,
        "volume": data.get("Volume"), "page": data.get("BookFromPage"),
        "source": f"{FULL_URL}?id={cid}&language=fa",
    }


def load_keys(path):
    done = set()
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                try:
                    done.add(json.loads(line)["key"])
                except Exception:
                    pass
    return done


def ayah_list(surahs_arg):
    idx = json.load(open(QURAN_INDEX, encoding="utf-8"))
    out = []
    wanted = None
    if surahs_arg:
        if "-" in surahs_arg:
            a, b = surahs_arg.split("-", 1)
            wanted = set(range(int(a), int(b) + 1))
        else:
            wanted = {int(surahs_arg)}
    for key in idx:
        m = re.fullmatch(r"(\d{3}):(\d{3})", key)
        if not m:
            continue
        s, a = int(m.group(1)), int(m.group(2))
        if s < 1 or (wanted and s not in wanted):
            continue
        out.append((s, a))
    return sorted(out)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--surahs", help="e.g. 1 or 1-2; omit for all 6236 ayahs")
    ap.add_argument("--out", default="/home/tatsoftku/Documents/amthal_full.jsonl")
    ap.add_argument("--workers", type=int, default=4)
    ap.add_argument("--limit", type=int, default=0)
    args = ap.parse_args()

    todo = ayah_list(args.surahs)
    if args.limit:
        todo = todo[:args.limit]
    done = load_keys(args.out)
    todo = [x for x in todo if f"{x[0]:03d}:{x[1]:03d}" not in done]
    print(f"to fetch: {len(todo)} (already indexed: {len(done)})", flush=True)

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    errors = 0
    with open(args.out, "a", encoding="utf-8") as out, ThreadPoolExecutor(max_workers=args.workers) as ex:
        futures = {ex.submit(fetch_one, s, a): (s, a) for s, a in todo}
        for n, fut in enumerate(as_completed(futures), 1):
            try:
                rec = fut.result()
            except Exception as e:
                if isinstance(e, QuotaExceeded) or "quota" in str(e).lower() or "429" in str(e):
                    print("QUOTA EXCEEDED - stopping; rerun tomorrow or use a bulk source", flush=True)
                    for other in futures:
                        other.cancel()
                    break
                s, a = futures[fut]
                rec = {"key": f"{s:03d}:{a:03d}", "surah": s, "ayah": a,
                       "error": str(e), "text": ""}
            if rec.get("error") or not rec.get("text"):
                errors += 1
            with _lock:
                out.write(json.dumps(rec, ensure_ascii=False) + "\n")
                out.flush()
            if n % 50 == 0 or n == len(todo):
                print(f"progress {n}/{len(todo)} errors={errors}", flush=True)
    print(f"DONE: {args.out} errors={errors}", flush=True)


if __name__ == "__main__":
    main()
