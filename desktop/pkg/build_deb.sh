#!/bin/bash
# 把 gradle installLibs 的产物做成 .deb 和免安装的 tar.gz。
# 用法：JPACKAGE_JDK=/path/to/jdk pkg/build_deb.sh
# 随包带的 Java 运行时取自 JPACKAGE_JDK。应选可移植的发行版（Temurin、Microsoft Build of OpenJDK 等），
# 不要用 Ubuntu 仓库里的 openjdk：它依赖本机的 glibc 和图形库版本，装到旧一些的 Ubuntu 上打不开。
set -euo pipefail
cd "$(dirname "$0")/.."
jdk=${JPACKAGE_JDK:?请设置 JPACKAGE_JDK}
version=$(sed -n 's/^versionName=//p' ../version.properties)
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
out=build/package; rm -rf "$out"; mkdir -p "$out"
lib=build/dist/lib

# 只留 64 位 Linux 的 SQLite 本地库，其余平台的占了十几兆
mkdir -p "$out/in"; cp "$lib"/*.jar "$out/in/"
python3 -I - "$out"/in/sqlite-jdbc-*.jar <<'P'
import os, sys, zipfile
src = sys.argv[1]; tmp = src + '.tmp'
with zipfile.ZipFile(src) as a, zipfile.ZipFile(tmp, 'w', zipfile.ZIP_DEFLATED) as b:
    for i in a.infolist():
        if i.filename.startswith('org/sqlite/native/') and not i.filename.startswith('org/sqlite/native/Linux/x86_64/'): continue
        b.writestr(i, a.read(i))
os.replace(tmp, src)
P

# jdk.crypto.ec：HTTPS；jdk.charsets：GBK、Big5 编码的 TXT
"$jdk/bin/jpackage" --type app-image --name duiye --app-version "$version" --vendor duiye \
    --input "$out/in" --main-jar duiye.jar --main-class com.duiye.reader.MainKt --dest "$out" --icon res/icon.png \
    --add-modules java.desktop,java.sql,java.naming,java.management,jdk.unsupported,jdk.crypto.ec,jdk.charsets \
    --jlink-options "--strip-debug --no-header-files --no-man-pages --compress zip-6" \
    --java-options "-Xms64m -Xmx1g -XX:+UseSerialGC -XX:TieredStopAtLevel=4 -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Djava.net.useSystemProxies=true" \
    --java-options "-Dduiye.assets=\$APPDIR/../../assets -Dduiye.remind=\$APPDIR/../../bin/duiye-remind -Dduiye.version=$version"
img=$out/duiye
cp -r build/dist/assets "$img/assets"
cp pkg/duiye-remind "$img/bin/"
mkdir -p "$img/share"; cp res/icon.png "$img/share/duiye.png"

# ---- 免安装版 ----
cp pkg/README.txt "$img/"
tar -C "$out" --owner=0 --group=0 --transform "s,^duiye,duiye-$version," -czf "$out/duiye-$version-linux-x64.tar.gz" duiye
rm "$img/README.txt"

# ---- deb ----
root=$out/deb; mkdir -p "$root"/{DEBIAN,opt,usr/bin,usr/share/applications,usr/share/icons/hicolor/{scalable,256x256}/apps,usr/share/doc/duiye}
mv "$img" "$root/opt/duiye"
ln -s /opt/duiye/bin/duiye "$root/usr/bin/duiye"
cp pkg/duiye.desktop "$root/usr/share/applications/"
cp pkg/icon.svg "$root/usr/share/icons/hicolor/scalable/apps/duiye.svg"
cp res/icon.png "$root/usr/share/icons/hicolor/256x256/apps/duiye.png"
cp ../app/src/main/assets/licences.txt "$root/usr/share/doc/duiye/copyright"
find "$root" -type d -exec chmod 755 {} +; find "$root" -type f -exec chmod u=rwX,go=rX {} +
sed -e "s/@VERSION@/$version/" -e "s/@SIZE@/$(du -sk --exclude=DEBIAN "$root" | cut -f1)/" pkg/control > "$root/DEBIAN/control"
dpkg-deb --root-owner-group -Zxz --build "$root" "$out/duiye_${version}_amd64.deb"
ls -l "$out"/*.deb "$out"/*.tar.gz
