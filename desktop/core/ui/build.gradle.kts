// Shared ViewModels, theme/tokens and composables: android/core/ui minus its Android-bound files, plus desktop
// replacements in src/main/kotlin (named Desktop*.kt so the exclude patterns below never match them).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose)
}

val androidCore: File by rootProject.extra
val pkg = "app/ftbtv/core/ui"

kotlin { jvmToolchain(17) }

sourceSets {
    main {
        kotlin.srcDir(androidCore.resolve("ui/src/main/java"))
        kotlin.exclude(
            "$pkg/di/AppContainer.kt",              // → di/DesktopAppContainer.kt
            "$pkg/components/Brand.kt",             // R.drawable → components/DesktopBrand.kt (classpath PNG/SVG)
            "$pkg/theme/Font.kt",                   // R.font → theme/DesktopFont.kt (classpath)
            "$pkg/components/PreviewImages.kt",     // BitmapFactory → components/DesktopPreviewImages.kt
            "$pkg/components/SubtitleStyles.kt",    // Media3 CaptionStyleCompat (mpv styles subtitles itself)
            "$pkg/components/VideoSurface.kt",      // Media3 PlayerView (the mpv video host is in :mpv)
        )
    }
    test {
        kotlin.srcDir(androidCore.resolve("ui/src/test/java"))
        kotlin.exclude("$pkg/SubtitleStyleAndRatingsTest.kt")
    }
}

dependencies {
    api(project(":core:data"))
    api(project(":core:player"))

    api(compose.runtime)
    api(compose.foundation)
    api(compose.ui)
    api(compose.material3)
    api(compose.desktop.common)
    api(libs.kotlinx.coroutines.swing)
    api(libs.lifecycle.viewmodel.compose)
    api(libs.lifecycle.runtime.compose)
    api(libs.navigation.compose)
    api(libs.coil.compose)
    api(libs.coil.network.okhttp)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(compose.desktop.currentOs)
}
