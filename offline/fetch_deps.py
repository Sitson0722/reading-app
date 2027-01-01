#!/usr/bin/env python3
"""把 AndroidX / Compose 的原版 AAR 从 NuGet（微软官方发布的 Xamarin.AndroidX.* 包）取到 offline/deps/。

用于无法访问 Google Maven (dl.google.com) 的环境。版本与哈希固定在 deps.txt。
"""
import concurrent.futures as cf, hashlib, io, os, subprocess, sys, zipfile

here = os.path.dirname(os.path.abspath(__file__))
cache, aars, jars = (os.path.join(here, "deps", d) for d in ("nupkg", "aar", "jar"))
for d in (cache, aars, jars):
    os.makedirs(d, exist_ok=True)


def one(line):
    pkg, ver, sha = line.split()
    path = os.path.join(cache, f"{pkg}.{ver}.nupkg")
    if not os.path.exists(path):
        url = f"https://api.nuget.org/v3-flatcontainer/{pkg}/{ver}/{pkg}.{ver}.nupkg"
        subprocess.run(["curl", "-sSf", "--retry", "4", "-o", path + ".part", url], check=True)
        os.replace(path + ".part", path)
    data = open(path, "rb").read()
    if hashlib.sha256(data).hexdigest() != sha:
        sys.exit(f"哈希不符: {pkg} {ver}")
    z = zipfile.ZipFile(io.BytesIO(data))
    for n in z.namelist():
        base = os.path.basename(n)
        if n.endswith(".jar"):
            open(os.path.join(jars, base), "wb").write(z.read(n))
        elif n.endswith(".aar"):
            a = z.read(n)
            if "classes.jar" in zipfile.ZipFile(io.BytesIO(a)).namelist():
                open(os.path.join(aars, base), "wb").write(a)


with cf.ThreadPoolExecutor(8) as ex:
    list(ex.map(one, [l for l in open(os.path.join(here, "deps.txt")) if l.strip()]))
print(len(os.listdir(aars)), "aar,", len(os.listdir(jars)), "jar")
