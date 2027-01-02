#!/usr/bin/env python3
"""由 ECDICT (MIT, https://github.com/skywind3000/ECDICT) 生成 app/src/main/assets/dict.tsv.gz。

用法: build_dict.py ecdict.csv
每行: 词 \t 音标 \t 释义（多行用 \\n 连接）；变形写成: 变形 \t =原形。按 UTF-8 字节序排序，供二分查找。
像 left 这样自己有词条、又是别的词变形的，另写一行“left =”指向原形，只在查短语时用（left behind → leave behind）。
"""
import csv, gzip, os, re, sys

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/main/assets/dict.tsv.gz")
entries, forms = {}, {}
word_ok = re.compile(r"^[A-Za-z][A-Za-z'’.\- ]*$")


def clean(tr):
    lines = [re.sub(r"\s+", " ", x).strip() for x in tr.replace("\\r", "").replace("\\n", "\n").split("\n")]
    lines = [x for x in lines if x]
    solid = [x for x in lines if not x.startswith("[网络]")]
    lines = solid or [x[4:].strip() for x in lines]
    res, n = [], 0
    for x in lines[:6]:
        x = x[:90]
        res.append(x)
        n += len(x)
        if n > 200:
            break
    return "\\n".join(res)


source = list(csv.DictReader(open(sys.argv[1], encoding="utf-8")))

# 短语在 ECDICT 里没有词频，改看组成它的词：都常用才收，免得装进大量术语
rank = {}
for r in source:
    for x in (r["frq"], r["bnc"]):
        if int(x or 0) and " " not in r["word"]:
            rank[r["word"].lower()] = min(int(x), rank.get(r["word"].lower(), 1 << 30))
COMMON = 12000
slots = {"one's", "oneself", "sb", "sth", "sb's"}


def phrase(w):
    """短语的统一写法：占位的 sb. sth. 去掉点，末尾的省略号去掉。不收则为 None。"""
    w = re.sub(r"\bsomebody('s)?(?= |$)", r"sb\1", re.sub(r"\bsomething(?= |$)", "sth", re.sub(r"\b(sb|sth)\.", r"\1", w.lower().replace("’", "'"))))
    w = re.sub(r"\s+", " ", w.replace("...", " ")).strip()
    ws = w.split(" ")
    if not 2 <= len(ws) <= 6 or not re.match(r"^[a-z][a-z' -]*$", w):
        return None
    return w if all(x in slots or rank.get(x, 1 << 30) <= COMMON for x in ws) else None


# 源数据里明显写错的
fixes = {"out of the question": "不可能, 办不到"}

for r in source:
    w = r["word"].strip()
    frq, bnc = int(r["frq"] or 0), int(r["bnc"] or 0)
    if not r["translation"] or not word_ok.match(w) or w.count(" ") > 3:
        continue
    common = frq or bnc or r["tag"] or r["collins"] or r["oxford"]
    # 首字母大写的人名、地名对段落对齐很有用
    name = w[0].isupper() and w[1:].islower() and len(w) > 2 and re.search(r"名|姓|城|市|国|州|河|山|岛", r["translation"])
    if not common and not name:
        continue
    k = w.lower()
    ph = r["phonetic"].replace("ә", "ə").replace("'", "ˈ").replace(",", "ˌ").replace(":", "ː").strip()
    tr = clean(r["translation"])
    if k in entries:  # 大小写同形：普通词在前，专名附在后面
        old = entries[k]
        first, second = (old[1], tr) if name or not common else (tr, old[1])
        entries[k] = [old[0] or ph, first + "\\n" + second[:60] if second not in first else first]
    else:
        entries[k] = [ph, tr]
    for x in (r["exchange"] or "").split("/"):
        t, _, v = x.partition(":")
        if t in "pdi3rts" and word_ok.match(v or "") and v.lower() != k:
            forms.setdefault(v.lower(), k)

phrases = {}
for r in source:
    w = r["word"].strip()
    tr = r["translation"].strip()
    if " " not in w or not tr or tr.startswith("[") or not w[0].islower():
        continue
    k = phrase(w)
    if k and k not in entries:
        # 同一个短语的几种写法，取释义更全的
        t = fixes.get(k) or clean(tr)
        if len(t) > len(phrases.get(k, ["", ""])[1]):
            phrases[k] = [re.sub("[\u04d9]", "ə", r["phonetic"]).replace("'", "ˈ").replace(",", "ˌ").replace(":", "ː").strip(), t]
entries.update(phrases)
for k, t in fixes.items():
    entries[k][1] = t

rows = {k: f"{k}\t{v[0]}\t{v[1]}" for k, v in entries.items()}
for f, k in forms.items():
    if f in entries and " " not in f:
        rows[f + " ="] = f"{f} =\t={k}"
    rows.setdefault(f, f"{f}\t={k}")
data = "\n".join(rows[k] for k in sorted(rows, key=lambda s: s.encode())).encode() + b"\n"
with open(out, "wb") as fh, gzip.GzipFile(fileobj=fh, mode="wb", compresslevel=9, mtime=0) as g:
    g.write(data)
print(len(entries), "词条（其中短语", len(phrases), "）", len(rows) - len(entries), "变形", len(data) // 1024, "KB ->", os.path.getsize(out) // 1024, "KB")
