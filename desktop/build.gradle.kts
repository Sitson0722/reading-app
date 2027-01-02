/*
 * Ubuntu 桌面版。界面、排版、对齐、定时等源码直接取自 ../app，这里只有桌面特有的部分：
 *   shim/  共用代码用到的少量 android.* / androidx.* 接口，在桌面上的实现
 *   src/   窗口、通知、文件选择等，对应安卓端的 App、MainActivity 和 platform/
 * 用法：先在 ../offline 运行 python3 fetch_deps.py，然后
 *   gradle run          直接运行
 *   gradle test         共用代码的测试 + 桌面部分的测试
 *   gradle installLibs  收集打包要用的文件，再由 pkg/build_deb.sh 做成安装包
 */
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("org.jetbrains.kotlin.jvm") version "2.3.21"
}

val compose = "1.8.2" // 最后一个组件全部发布在中央仓库的桌面版
val app = rootDir.resolve("../app/src").canonicalFile
val assets = app.resolve("main/assets")
val deps = rootDir.resolve("../offline/deps").canonicalFile
val version = Properties().apply { rootDir.resolve("../version.properties").inputStream().use { load(it) } }.getProperty("versionName")!!

// Compose 桌面版还需要几个只在 Google 仓库发布的 AndroidX 小库，取自 fetch_deps.py 已下载的同名包
val androidxDir = layout.buildDirectory.dir("androidx").get().asFile
fun unsigned(jar: File, name: String) = androidxDir.resolve(name).also { out ->
    // 这些包带 NuGet 的签名，与同名 package 的其他 jar 混用会被类加载器拒绝；只取其中的类和资源
    if (!out.exists()) ant.withGroovyBuilder { "zip"("destfile" to out) { "zipfileset"("src" to jar, "excludes" to "META-INF/MANIFEST.MF,META-INF/*.SF,META-INF/*.RSA") } }
}
val androidx = listOf("annotation.annotation-jvm", "arch.core.core-common", "collection.collection-jvm", "lifecycle.lifecycle-common-jvm").map { n ->
    val jar = deps.resolve("jar/androidx.$n.jar")
    require(jar.exists()) { "先在 ../offline 运行 python3 fetch_deps.py" }
    unsigned(jar, "$n.jar")
} + listOf("lifecycle.lifecycle-runtime-android", "lifecycle.lifecycle-viewmodel-android").map { n ->
    copy { from(zipTree(deps.resolve("aar/androidx.$n.aar"))) { include("classes.jar") }; into(androidxDir.resolve("aar/$n")) }
    unsigned(androidxDir.resolve("aar/$n/classes.jar"), "$n.jar")
}

kotlin {
    jvmToolchain(21)
    compilerOptions { freeCompilerArgs.add("-Xskip-prerelease-check") }
}

sourceSets {
    main {
        kotlin.setSrcDirs(listOf(app.resolve("main/java"), rootDir.resolve("shim"), rootDir.resolve("src")))
        // 这几处只属于安卓
        kotlin.exclude { f -> f.file.startsWith(app) && (f.file.parentFile.name == "platform" || f.file.name in setOf("App.kt", "MainActivity.kt", "TimerReceiver.kt")) }
        resources.setSrcDirs(listOf(rootDir.resolve("res")))
    }
    test {
        kotlin.setSrcDirs(listOf(app.resolve("test/java"), rootDir.resolve("test")))
        resources.setSrcDirs(listOf(app.resolve("test/resources")))
    }
}

configurations.all { exclude("androidx.annotation"); exclude("androidx.collection"); exclude("androidx.lifecycle"); exclude("androidx.arch.core") }

dependencies {
    implementation(files(androidx))
    implementation("org.jetbrains.compose.ui:ui-desktop:$compose")
    implementation("org.jetbrains.compose.foundation:foundation-desktop:$compose")
    implementation("org.jetbrains.compose.material3:material3-desktop:$compose")
    implementation("org.jetbrains.compose.desktop:desktop-jvm-linux-x64:$compose")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose-desktop:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation("org.xerial:sqlite-jdbc:3.50.3.0")
    testImplementation(libs.junit)
}

val jvmFlags = listOf("-Dduiye.assets=$assets", "-Dduiye.version=$version")

tasks.register<JavaExec>("run") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "com.duiye.reader.MainKt"
    jvmArgs(jvmFlags)
}

tasks.test {
    maxHeapSize = "256m"
    useJUnit()
    jvmArgs(jvmFlags)
    workingDir = rootDir.resolve("../offline")
    testLogging { events("passed", "failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

val installLibs by tasks.registering(Sync::class) {
    into(layout.buildDirectory.dir("dist"))
    into("lib") { from(tasks.jar, configurations.runtimeClasspath) }
    into("assets") { from(assets) }
}
tasks.jar { archiveFileName = "duiye.jar" }
