import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The one place the version is set: android/version.properties
val versionProps = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
val appVersionCode = versionProps.getProperty("versionCode").toInt()
val appVersionName = versionProps.getProperty("versionName")

// Release signing: keystore.properties (storeFile, storePassword, keyAlias, keyPassword) or env
// FTBTV_KEYSTORE / FTBTV_KEYSTORE_PASSWORD / FTBTV_KEY_ALIAS / FTBTV_KEY_PASSWORD. Unsigned if neither.
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun signingValue(prop: String, env: String): String? = keystoreProps.getProperty(prop) ?: providers.environmentVariable(env).orNull

// Server address to bake in (optional): -Pftbtv.serverUrl=https://media.example.com or env FTBTV_SERVER_URL.
// Empty (the default) builds a generic app that asks for the address on first start.
val bakedServerUrl = buildSetting("ftbtv.serverUrl", "FTBTV_SERVER_URL")

// Web page of the project this is built from (optional), for the source and releases links in Settings:
// -Pftbtv.repoUrl=https://github.com/you/ftbtv or env FTBTV_REPO_URL. Empty: no links.
val repoUrl = buildSetting("ftbtv.repoUrl", "FTBTV_REPO_URL")

fun buildSetting(property: String, env: String): String = providers.gradleProperty(property).orNull.orEmpty().trim()
    .ifEmpty { providers.environmentVariable(env).orNull.orEmpty().trim() }

fun javaString(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "app.ftbtv"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.ftbtv"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "SERVER_URL", javaString(bakedServerUrl))
        buildConfigField("String", "REPO_URL", javaString(repoUrl))
        // ExoPlayer FFmpeg natives: phones + TV boxes are ARM; x86_64 for emulators.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64") }
    }

    val storeFilePath = signingValue("storeFile", "FTBTV_KEYSTORE")
    signingConfigs {
        if (storeFilePath != null) {
            create("release") {
                storeFile = rootProject.file(storeFilePath)
                storePassword = signingValue("storePassword", "FTBTV_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "FTBTV_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "FTBTV_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/previous-compilation-data.bin")
    }
}

// With a baked-in address the app can also open that server's TV sign-in links.
if (bakedServerUrl.isNotEmpty()) {
    val server = uri(if ("://" in bakedServerUrl) bakedServerUrl else "https://$bakedServerUrl")
    android.defaultConfig.manifestPlaceholders += mapOf("linkScheme" to server.scheme, "linkHost" to server.host)
    androidComponents.onVariants { it.sources.manifests.addStaticManifestFile("src/serverLink/AndroidManifest.xml") }
}

// The licence text people get with the app (Settings → About → Licence) is the repository's own LICENSE file.
abstract class CopyLicence : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val licence: RegularFileProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty
    @TaskAction fun copy() {
        licence.get().asFile.copyTo(assets.file("LICENSE.txt").get().asFile, overwrite = true)
    }
}
val copyLicence = tasks.register<CopyLicence>("copyLicence") { licence.set(rootProject.file("../LICENSE")) }
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyLicence, CopyLicence::assets) }

// APK name: ftbtv-<versionCode>-<versionName>.apk (debug: ftbtv-1-1.0.0-debug.apk)
@Suppress("DEPRECATION")
android.applicationVariants.configureEach {
    val variant = this
    outputs.configureEach {
        (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
            "ftbtv-${variant.versionCode}-${variant.versionName}.apk"
    }
}

dependencies {
    implementation(project(":core:ui"))
    implementation(project(":feature:tv"))
    implementation(project(":feature:mobile"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coil.network.okhttp)
}
