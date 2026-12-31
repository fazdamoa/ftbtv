// :mpv: the libmpv playback engine for the desktop app. See README.md.
// - JNA binding for the libmpv client API (binding/), MpvEngine : PlayerEngine, the Compose video host
//   (video/MpvVideoWindow), DesktopDeviceProfileDetector.
// - Integration tests against a real libmpv are tagged (category MpvIntegration) and only run with FTBTV_MPV_IT=1:
//   FTBTV_MPV_IT=1 ./gradlew :mpv:test      (libmpv from -Dftbtv.mpvDir / FTBTV_MPV_DIR, default ~/.cache/ftbtv-desktop/libmpv-linux/lib)
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:player"))
    api(libs.jna)
    implementation(libs.jna.platform)
    implementation(libs.kotlinx.coroutines.swing)
    // Library module: the app adds compose.desktop.currentOs / windows_x64 (skiko natives).
    implementation(compose.desktop.common)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    // For the Linux/X11 video-host smoke run below (skiko natives for this OS).
    testImplementation(compose.desktop.currentOs)
}

// Opens the real video window (MpvVideoWindow + overlay) on an X display, plays the integration-test MKV and saves
// screenshots: xvfb-run -a -s "-screen 0 1600x900x24" ./gradlew :mpv:videoHostSmoke   (see README "Verification").
tasks.register<JavaExec>("videoHostSmoke") {
    group = "verification"
    dependsOn("testClasses")
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.ftbtv.desktop.mpv.VideoHostSmokeKt")
    val home = System.getProperty("user.home")
    systemProperty("ftbtv.mpvDir", providers.environmentVariable("FTBTV_MPV_DIR").orElse("$home/.cache/ftbtv-desktop/libmpv-linux/lib").get())
    systemProperty("sun.awt.noerasebackground", "true")
    systemProperty("ftbtv.mpvAllowApi1", "true")
    // A libmpv outside the system path needs its dependencies findable (forked JVMs inherit the daemon's env, not ours).
    providers.environmentVariable("LD_LIBRARY_PATH").orNull?.let { environment("LD_LIBRARY_PATH", it) }
    maxHeapSize = "512m"
    args(
        layout.buildDirectory.file("mpv-it/test.mkv").get().asFile.path,
        layout.buildDirectory.dir("smoke").get().asFile.path,
        providers.gradleProperty("smokeMode").orElse("overlay").get(),
    )
}

val integration = providers.environmentVariable("FTBTV_MPV_IT").map { it == "1" }.orElse(false)

tasks.test {
    useJUnit {
        if (!integration.get()) excludeCategories("app.ftbtv.desktop.mpv.MpvIntegration")
    }
    // The integration tests need the real libmpv (on Windows: <installdir>\mpv, libmpv-2.dll).
    val mpvDir = providers.environmentVariable("FTBTV_MPV_DIR")
        .orElse(System.getProperty("user.home") + "/.cache/ftbtv-desktop/libmpv-linux/lib")
    systemProperty("ftbtv.mpvDir", mpvDir.get())
    environment("FTBTV_MPV_IT", if (integration.get()) "1" else "0")
    outputs.upToDateWhen { !integration.get() }
}
