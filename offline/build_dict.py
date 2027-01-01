#!/usr/bin/env python3
"""由 ECDICT (MIT, https://github.com/skywind3000/ECDICT) 生成 app/src/main/assets/dict.tsv.gz。

用法: build_dict.py ecdict.csv
每行: 词 \t 音标 \t 释义（多行用 \\n 连接）；变形写成: 变形 \t =原形。按 UTF-8 字节序排序，供二分查找。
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


for r in csv.DictReader(open(sys.argv[1], encoding="utf-8")):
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

rows = {k: f"{k}\t{v[0]}\t{v[1]}" for k, v in entries.items()}
for f, k in forms.items():
    rows.setdefault(f, f"{f}\t={k}")
data = "\n".join(rows[k] for k in sorted(rows, key=lambda s: s.encode())).encode() + b"\n"
with open(out, "wb") as fh, gzip.GzipFile(fileobj=fh, mode="wb", compresslevel=9, mtime=0) as g:
    g.write(data)
print(len(entries), "词条", len(rows) - len(entries), "变形", len(data) // 1024, "KB ->", os.path.getsize(out) // 1024, "KB")
