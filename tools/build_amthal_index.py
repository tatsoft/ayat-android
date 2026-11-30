#!/usr/bin/env python3
"""Build a per-ayah index of the full Al-Amthal tafsir from lib.eshia.ir.

The site serves the whole 20-volume book as clean HTML pages with markers like:
    الآية [سورة الفاتحة (1): آية 3]
We crawl all pages, split on those markers, and emit one JSONL record per ayah.
"""
import argparse, html, json, os, re, time, urllib.request, unicodedata
from concurrent.futures import ThreadPoolExecutor, as_completed

BASE = "https://lib.eshia.ir/27526"
HEADERS = {"User-Agent": "Mozilla/5.0 (compatible; AyatTafsirIndex/1.0)"}
DIGITS = str.maketrans("٠١٢٣٤٥٦٧٨٩", "0123456789")
MARK = re.compile(r"\[سورة\s+(.+?)\s*\((\d+)\)\s*:\s*(?:الآيتين|آيتان|آية|الآية)\s*(\d+)(?:\s*(?:الى|إلى|-)\s*(\d+))?\]")
RANGE = re.compile(r"الآيات\s+(\d+)\s+(?:الى|إلى)\s+(\d+)")
SKIP = re.compile(r"(کتابخانه|مدرسه|جلد\s*:|صفحه\s*:|نویسنده|دانلود|فرمت PDF|شناسنامه|فهرست|جستجو|هوش مصنوعی|share|http)", re.I)


def fetch(url, tries=4):
    last = None
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            with urllib.request.urlopen(req, timeout=45) as r:
                return r.read().decode("utf-8", "replace")
        except Exception as e:
            last = e
            time.sleep(1 + i)
    raise RuntimeError(f"{url}: {last}")


def norm_digits(s):
    return s.translate(DIGITS)


def parse_page(volume, page, raw):
    m = re.search(r'<td[^>]*id="book-page-content"[^>]*>(.*?)</td>', raw, re.S)
    if not m:
        m = re.search(r'<div[^>]*id="book-page-content"[^>]*>(.*?)</div>', raw, re.S)
    body = m.group(1) if m else raw
    body = re.sub(r"<script.*?</script>|<style.*?</style>", "", body, flags=re.S)
    text = html.unescape(re.sub(r"<[^>]+>", "\n", body)).replace("\r", "")
    # markers are frequently broken across two lines; join inside [ ... ]
    text = re.sub(r"\[([^\]]*)\]", lambda mm: "[" + re.sub(r"\s+", " ", mm.group(1)).strip() + "]", text)
    lines = [x.strip() for x in text.splitlines() if x.strip()]
    out = []
    for line in lines:
        line = norm_digits(line)
        mm = re.search(r"\[سورة\s+(.+?)\s*\((\d+)\)\s*:\s*(.*?)\]", line)
        if mm:
            surah = int(mm.group(2))
            payload = mm.group(3)
            nums = [int(x) for x in re.findall(r"\d+", payload)]
            if nums:
                plural = any(p in payload for p in ["الآيات", "الآیات", "آیات", "الآيتين", "آيتان"])
                a1, a2 = (nums[0], nums[1]) if (plural and len(nums) >= 2) else (nums[0], nums[0])
                keys = [f"{surah:03d}:{a:03d}" for a in range(a1, a2 + 1)]
                out.append(("MARK", keys))
                continue
        if SKIP.search(line):
            continue
        out.append(("TEXT", line))
    return out


def last_page(volume):
    raw = fetch(f"{BASE}/{volume}/2")
    pats = [
        rf'href="/?27526/{volume}/(\d+)"[^>]*title="(?:نمایش فهرست|نمایش صفحه آخر)"',
        rf'href="{BASE}/{volume}/(\d+)"[^>]*title="(?:نمایش فهرست|نمایش صفحه آخر)"',
        rf'{volume}/(\d+)"\s+title="نمایش صفحه آخر"',
    ]
    for pat in pats:
        nums = re.findall(pat, raw)
        if nums:
            return int(nums[-1])
    return None


def crawl_volume(volume, workers):
    end = last_page(volume)
    if not end:
        raise RuntimeError(f"volume {volume}: no last page found")
    print(f"volume {volume}: pages 1..{end}", flush=True)
    pages = {}
    with ThreadPoolExecutor(max_workers=workers) as ex:
        futs = {ex.submit(fetch, f"{BASE}/{volume}/{p}"): p for p in range(1, end + 1)}
        for fut in as_completed(futs):
            p = futs[fut]
            try:
                pages[p] = parse_page(volume, p, fut.result())
            except Exception as e:
                print(f"  warn page {volume}/{p}: {e}", flush=True)
                pages[p] = []
    result = []
    for p in sorted(pages):
        result.extend(pages[p])
    return result


def save(out, texts):
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8") as f:
        for key in sorted(texts):
            body = "\n".join(texts[key]).strip()
            f.write(json.dumps({"key": key, "text": body, "length": len(body),
                                "source": "lib.eshia.ir/27526"}, ensure_ascii=False) + "\n")


def build(vols, workers, out, resume=False):
    state = out + ".volumes"
    done = set()
    texts = {}
    if resume:
        if os.path.exists(state):
            done = {int(x.strip()) for x in open(state) if x.strip()}
        if os.path.exists(out):
            for line in open(out, encoding="utf-8"):
                try:
                    r = json.loads(line)
                    texts[r["key"]] = r["text"].split("\n")
                except Exception:
                    pass
    current = None
    for v in vols:
        if v in done:
            continue
        print(f"START volume {v}", flush=True)
        for kind, val in crawl_volume(v, workers):
            if kind == "MARK":
                current = val or None
            elif current and val:
                for key in current:
                    texts.setdefault(key, []).append(val)
        save(out, texts)
        with open(state, "a", encoding="utf-8") as f:
            f.write(str(v) + "\n")
        print(f"SAVED after volume {v}: {len(texts)} ayahs", flush=True)
    print(f"DONE {len(texts)} ayah records -> {out}", flush=True)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--volumes", default="1-20")
    ap.add_argument("--workers", type=int, default=8)
    ap.add_argument("--out", default="/home/tatsoftku/Documents/amthal_full.jsonl")
    ap.add_argument("--resume", action="store_true")
    a = ap.parse_args()
    if "-" in a.volumes:
        x, y = a.volumes.split("-", 1)
        vols = list(range(int(x), int(y) + 1))
    else:
        vols = [int(a.volumes)]
    build(vols, a.workers, a.out, a.resume)
