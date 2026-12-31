// Player logic: android/core/player minus ExoPlayer/Android files, plus desktop PlayerModule and a tiny
// androidx.media3.common.Player shim (src/main/kotlin/androidx/media3/common/Player.kt) so PlayerEngine.kt and
// PlayerViewModel.kt compile unchanged. The real engine (libmpv) lives in :mpv.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

val androidCore: File by rootProject.extra
val pkg = "app/ftbtv/core/player"

kotlin { jvmToolchain(17) }

sourceSets {
    main {
        kotlin.srcDir(androidCore.resolve("player/src/main/java"))
        kotlin.exclude(
            "$pkg/ExoPlayerEngine.kt",
            "$pkg/SafeDataSource.kt",
            "$pkg/PlayerModule.kt",          // → desktop PlayerModule.kt (injected engine factory + profile)
            "$pkg/DeviceProfileDetector.kt", // MediaCodec/Display; the desktop detector is in :mpv
            "$pkg/FrameRateMatcher.kt",
        )
    }
    test {
        kotlin.srcDir(androidCore.resolve("player/src/test/java"))
        kotlin.exclude(
            "$pkg/FrameRateAndDownloadLimitsTest.kt",
            "$pkg/SafeDataSourceTest.kt",
        )
    }
}

dependencies {
    api(project(":core:data"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
