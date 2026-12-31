// Data layer: android/core/data minus its Android-bound files, plus desktop replacements in src/main/kotlin
// (see README.md "Shared source"). A new android.* / androidx.datastore / androidx.core import in a shared file
// breaks this build: add the file to the excludes below and provide a desktop version.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

val androidCore: File by rootProject.extra
val pkg = "app/ftbtv/core/data"

kotlin { jvmToolchain(17) }

sourceSets {
    main {
        kotlin.srcDir(androidCore.resolve("data/src/main/java"))
        kotlin.exclude(
            "$pkg/DataModule.kt",                     // → desktop DataModule.kt
            "$pkg/auth/DataStoreTokenStore.kt",       // → auth/DesktopTokenStore.kt (DPAPI on Windows)
            "$pkg/auth/SecretCipher.kt",              // Android Keystore → auth/TokenProtector.kt
            "$pkg/downloads/DownloadRepository.kt",   // Android DownloadManager → downloads stub (no downloads in the desktop app)
            "$pkg/update/SystemApkLauncher.kt",       // → update/WindowsInstallerLauncher.kt
            "$pkg/update/ApkUpdateVerifier.kt",       // → update/WindowsUpdateVerifier.kt
        )
    }
    test {
        kotlin.srcDir(androidCore.resolve("data/src/test/java"))
        kotlin.exclude("$pkg/ApkUpdateVerifierTest.kt", "$pkg/DownloadRepositoryTest.kt") // tests of files excluded above
        resources.srcDir(androidCore.resolve("model/src/test/resources"))
    }
}

dependencies {
    api(project(":core:model"))
    api(libs.kotlinx.coroutines.core)
    api(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.jna.platform)
    compileOnly(libs.datastore.preferences.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testCompileOnly(libs.datastore.preferences.core)
}
