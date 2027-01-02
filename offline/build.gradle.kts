/*
 * 不依赖 AGP / Google Maven 的构建：同一份 app/ 源码，直接驱动 aapt2、R8、zipalign、apksigner。
 *   python3 fetch_deps.py && ANDROID_HOME=... gradle assembleRelease | assembleDebug | test
 * 能访问 dl.google.com 时，用根目录的标准工程即可（./gradlew :app:assembleRelease）。
 */
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("org.jetbrains.kotlin.jvm") version "2.3.21"
}

val sdk = System.getenv("ANDROID_HOME") ?: error("请设置 ANDROID_HOME")
val tools = "$sdk/build-tools/36.1.0"
val androidJar = file("$sdk/platforms/android-36/android.jar")
val appDir = rootDir.resolve("../app").canonicalFile
val srcMain = appDir.resolve("src/main")
val pkg = "com.duiye.reader"
val gen = layout.buildDirectory.dir("generated/r").get().asFile
val work = layout.buildDirectory.dir("android").get().asFile
val version = Properties().apply { rootDir.resolve("../version.properties").inputStream().use { load(it) } }
val signing = Properties().apply {
    rootDir.resolve("../keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val storePass: String? = signing.getProperty("storePassword") ?: System.getenv("DUIYE_STOREPASSWORD")

// ---- AAR 展开 ----
val aarDir = rootDir.resolve("deps/aar")
val exploded = work.resolve("aar")
val aars: List<File> = aarDir.listFiles { f -> f.extension == "aar" }?.sorted().orEmpty()
require(aars.isNotEmpty()) { "先运行 python3 fetch_deps.py" }
aars.forEach { a ->
    val out = exploded.resolve(a.nameWithoutExtension)
    if (!out.resolve(".done").exists()) {
        copy { from(zipTree(a)); into(out) }
        out.resolve(".done").writeText("")
    }
}
val aarRoots = aars.map { exploded.resolve(it.nameWithoutExtension) }
val aarJars = aarRoots.flatMap { r -> listOf(r.resolve("classes.jar")) + (r.resolve("libs").listFiles()?.toList() ?: emptyList()) }
val looseJars = rootDir.resolve("deps/jar").listFiles()?.toList().orEmpty()

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xskip-prerelease-check")
    }
}
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

sourceSets {
    main {
        kotlin.setSrcDirs(listOf(srcMain.resolve("java"), gen))
        java.setSrcDirs(listOf(srcMain.resolve("java"), gen))
        resources.setSrcDirs(emptyList<File>())
    }
    test {
        kotlin.setSrcDirs(listOf(appDir.resolve("src/test/java")))
        resources.setSrcDirs(listOf(appDir.resolve("src/test/resources")))
    }
}

dependencies {
    compileOnly(files(androidJar))
    implementation("com.google.guava:listenablefuture:1.0")
    implementation(files(aarJars + looseJars))
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    testImplementation(libs.junit)
}

fun run(vararg cmd: String) {
    val p = ProcessBuilder(*cmd).redirectErrorStream(true)
        .apply { environment().remove("JAVA_TOOL_OPTIONS"); environment().remove("_JAVA_OPTIONS") }.start()
    val out = p.inputStream.bufferedReader().readText()
    if (p.waitFor() != 0) throw GradleException(cmd.take(4).joinToString(" ") + "\n" + out)
    // build-tools 自带的 R8 重写 Kotlin 2.3 元数据时会告警；应用不用 kotlin-reflect，可忽略
    val noise = Regex("(?i)^\\s+at |kotlin.?metadata|Should never be called|Picked up|^Command line args|key pair|for: CN=")
    out.lines().filter { it.isNotBlank() && !noise.containsMatchIn(it) }.take(40).takeIf { it.isNotEmpty() }
        ?.let { logger.lifecycle(it.joinToString("\n")) }
}

// ---- 资源 ----
val linkResources by tasks.registering {
    inputs.dir(srcMain.resolve("res")); inputs.file(srcMain.resolve("AndroidManifest.xml"))
    inputs.property("version", version.toString())
    val ap = work.resolve("resources.ap_")
    outputs.file(ap); outputs.dir(gen); outputs.file(work.resolve("aapt-rules.pro"))
    doLast {
        val flat = work.resolve("flat").apply { mkdirs() }
        aarRoots.forEach { r ->
            val res = r.resolve("res"); val out = flat.resolve(r.name + ".zip")
            if (res.exists() && res.walk().any { it.isFile } && !out.exists())
                run("$tools/aapt2", "compile", "--dir", res.path, "-o", out.path)
        }
        val appFlat = flat.resolve("_app.zip")
        run("$tools/aapt2", "compile", "--dir", srcMain.resolve("res").path, "-o", appFlat.path)
        val libPkgs = aarRoots.mapNotNull { r ->
            Regex("package=\"([^\"]+)\"").find(r.resolve("AndroidManifest.xml").readText())?.groupValues?.get(1)
        }.distinct()
        // 标准工程由 AGP 注入 package 与 SDK 版本，这里手动补上
        val mf = work.resolve("AndroidManifest.xml")
        mf.writeText(srcMain.resolve("AndroidManifest.xml").readText().replaceFirst("<manifest ", "<manifest package=\"$pkg\" "))
        gen.deleteRecursively(); gen.mkdirs()
        val args = mutableListOf(
            "$tools/aapt2", "link", "-o", ap.path, "-I", androidJar.path, "--manifest", mf.path,
            "--java", gen.path, "--extra-packages", libPkgs.joinToString(":"), "--auto-add-overlay", "--no-version-vectors",
            "--min-sdk-version", "26", "--target-sdk-version", "36",
            "--version-code", version.getProperty("versionCode"), "--version-name", version.getProperty("versionName"),
            "--proguard", work.resolve("aapt-rules.pro").path, "--proguard-conditional-keep-rules",
        )
        flat.listFiles()!!.filter { it.extension == "zip" && it.name != "_app.zip" }.sorted().forEach { args += listOf("-R", it.path) }
        args += listOf("-R", appFlat.path)
        run(*args.toTypedArray())
    }
}
tasks.compileKotlin { dependsOn(linkResources) }
tasks.compileJava { dependsOn(linkResources) }

fun programJars(): List<File> =
    (sourceSets.main.get().output.classesDirs.files.filter { it.exists() }.map { dir ->
        val jar = work.resolve("classes-${dir.parentFile.parentFile.name}-${dir.parentFile.name}.jar")
        ZipOutputStream(jar.outputStream().buffered()).use { z ->
            dir.walk().filter { it.extension == "class" }.forEach {
                z.putNextEntry(ZipEntry(it.relativeTo(dir).path)); z.write(it.readBytes()); z.closeEntry()
            }
        }
        jar
    } + configurations.runtimeClasspath.get().files).filter { it.exists() && ZipFile(it).use { z -> z.entries().asSequence().any { e -> e.name.endsWith(".class") } } }

fun assemble(name: String, dexDir: File, resAp: File, out: File) {
    val raw = work.resolve("$name-unaligned.apk")
    val seen = HashSet<String>()
    ZipOutputStream(raw.outputStream().buffered()).use { z ->
        fun put(n: String, data: ByteArray, store: Boolean = false) {
            if (!seen.add(n)) return
            val e = ZipEntry(n)
            if (store) {
                e.method = ZipEntry.STORED; e.size = data.size.toLong(); e.compressedSize = e.size
                e.crc = CRC32().apply { update(data) }.value
            }
            z.putNextEntry(e); z.write(data); z.closeEntry()
        }
        ZipFile(resAp).use { r ->
            r.entries().asSequence().filter { !it.isDirectory }.forEach { e ->
                put(e.name, r.getInputStream(e).readBytes(), e.method == ZipEntry.STORED)
            }
        }
        dexDir.listFiles()!!.filter { it.extension == "dex" }.sorted().forEach { put(it.name, it.readBytes()) }
        val assets = srcMain.resolve("assets")
        assets.walk().filter { it.isFile }.forEach {
            put("assets/" + it.relativeTo(assets).path, it.readBytes(), it.extension in setOf("gz", "otf", "ttf"))
        }
        work.resolve("$name-prof").takeIf { it.exists() }?.walk()?.filter { it.isFile }?.forEach {
            put("assets/dexopt/" + it.name, it.readBytes(), true)
        }
        aarRoots.map { it.resolve("jni") }.filter { it.exists() }.forEach { jni ->
            jni.walk().filter { it.extension == "so" }.forEach { put("lib/" + it.relativeTo(jni).path, it.readBytes(), true) }
        }
        // 第三方库的运行时资源（okhttp 的公共后缀表）
        configurations.runtimeClasspath.get().files.filter { "okhttp" in it.name }.forEach { j ->
            ZipFile(j).use { f ->
                f.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("okhttp3/internal/publicsuffix/") && !it.name.endsWith(".class") }
                    .forEach { put(it.name, f.getInputStream(it).readBytes()) }
            }
        }
    }
    val aligned = work.resolve("$name-aligned.apk"); aligned.delete()
    run("$tools/zipalign", "-P", "16", "4", raw.path, aligned.path)
    out.parentFile.mkdirs()
    if (name == "release" && storePass != null) {
        run("$tools/apksigner", "sign", "--ks", rootDir.resolve("../keystore/duiye-release.p12").path, "--ks-type", "PKCS12",
            "--ks-key-alias", "duiye", "--ks-pass", "pass:$storePass", "--out", out.path, aligned.path)
    } else {
        val ks = work.resolve("debug.p12")
        if (!ks.exists()) run("keytool", "-genkeypair", "-keystore", ks.path, "-storetype", "PKCS12", "-storepass", "android",
            "-alias", "debug", "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000", "-dname", "CN=Debug")
        run("$tools/apksigner", "sign", "--ks", ks.path, "--ks-key-alias", "debug", "--ks-pass", "pass:android", "--out", out.path, aligned.path)
    }
    logger.lifecycle("${out.path}  ${out.length() / 1024} KB")
}

val assembleDebug by tasks.registering {
    dependsOn(tasks.classes)
    doLast {
        // 依赖库单独 dex 一次并缓存，改业务代码时只重新处理自己的类
        val jars = programJars()
        val (own, libs) = jars.partition { it.parentFile == work }
        val libDex = work.resolve("debug-libdex")
        val stamp = libs.map { it.path }.hashCode().toString()
        val stampFile = libDex.resolve("stamp")
        if (!stampFile.exists() || stampFile.readText() != stamp) {
            libDex.deleteRecursively(); libDex.mkdirs()
            run("java", "-Xmx3g", "-cp", "$tools/lib/d8.jar", "com.android.tools.r8.D8", "--release", "--min-api", "26",
                "--lib", androidJar.path, "--output", libDex.path, *libs.map { it.path }.toTypedArray())
            stampFile.writeText(stamp)
        }
        val ownDex = work.resolve("debug-owndex").apply { deleteRecursively(); mkdirs() }
        run("java", "-Xmx3g", "-cp", "$tools/lib/d8.jar", "com.android.tools.r8.D8", "--release", "--min-api", "26",
            "--lib", androidJar.path, *libs.flatMap { listOf("--classpath", it.path) }.toTypedArray(),
            "--output", ownDex.path, *own.map { it.path }.toTypedArray())
        val all = work.resolve("debug-dex").apply { deleteRecursively(); mkdirs() }
        (ownDex.listFiles()!!.filter { it.extension == "dex" }.sorted() + libDex.listFiles()!!.filter { it.extension == "dex" }.sorted())
            .forEachIndexed { i, f -> f.copyTo(all.resolve(if (i == 0) "classes.dex" else "classes${i + 1}.dex")) }
        assemble("debug", all, work.resolve("resources.ap_"), layout.buildDirectory.file("outputs/duiye-debug.apk").get().asFile)
    }
}

val assembleRelease by tasks.registering {
    dependsOn(tasks.classes)
    doLast {
        val dex = work.resolve("release-dex").apply { deleteRecursively(); mkdirs() }
        val rules = mutableListOf(appDir.resolve("proguard-rules.pro"), rootDir.resolve("proguard-base.pro"), work.resolve("aapt-rules.pro"))
        aarRoots.map { it.resolve("proguard.txt") }.filterTo(rules) { it.exists() }
        val mapping = work.resolve("mapping.txt")
        run("java", "-Xmx4g", "-cp", "$tools/lib/d8.jar", "com.android.tools.r8.R8", "--release", "--min-api", "26",
            "--lib", androidJar.path, "--lib", "$tools/core-lambda-stubs.jar", "--output", dex.path,
            "--pg-map-output", mapping.path, *rules.flatMap { listOf("--pg-conf", it.path) }.toTypedArray(),
            *programJars().map { it.path }.toTypedArray())
        // Baseline Profile：让 Compose 首次启动就走 AOT
        val prof = work.resolve("release-prof").apply { deleteRecursively(); mkdirs() }
        val profgen = System.getenv("PROFGEN")
        if (profgen != null) {
            val hrf = work.resolve("baseline-prof.txt")
            hrf.writeText((aarRoots.map { it.resolve("baseline-prof.txt") } + srcMain.resolve("baseline-prof.txt"))
                .filter { it.exists() }.joinToString("\n") { it.readText() })
            val tmpApk = work.resolve("prof-input.apk")
            ZipOutputStream(tmpApk.outputStream()).use { z ->
                dex.listFiles()!!.filter { it.extension == "dex" }.sorted().forEach { z.putNextEntry(ZipEntry(it.name)); z.write(it.readBytes()); z.closeEntry() }
            }
            run(profgen, "bin", hrf.path, "--apk", tmpApk.path, "--map", mapping.path,
                "--output", prof.resolve("baseline.prof").path, "--output-meta", prof.resolve("baseline.profm").path)
        }
        assemble("release", dex, work.resolve("resources.ap_"), layout.buildDirectory.file("outputs/duiye-${version.getProperty("versionName")}.apk").get().asFile)
    }
}

tasks.test {
    maxHeapSize = "256m" // 与手机上单个应用的内存上限相当，能暴露内存问题
    useJUnit()
    testLogging { events("passed", "failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    classpath += files(androidJar)
}
