import java.time.Duration

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.ftbtv.feature.mobile"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        // Keeps the Cast OptionsProvider (instantiated by class name from manifest meta-data) and mobile-only routes.
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }
}

// Robolectric + Roborazzi screenshot tests: keep the forked test JVM small.
tasks.withType<Test>().configureEach {
    maxHeapSize = "1g"
    // An infinite animation in a screenshot never idles; fail instead of hanging the build.
    timeout.set(Duration.ofMinutes(15))
    systemProperty("robolectric.logging.enabled", "false")
}

roborazzi {
    outputDir.set(layout.buildDirectory.dir("screenshots")) // generated on demand, never committed
}

dependencies {
    implementation(project(":core:ui"))
    implementation(libs.compose.material.icons.extended)
    implementation(libs.play.services.cast.framework)
    implementation(libs.androidx.mediarouter)
    // MediaRouter dialogs are AppCompat dialogs; activity 1.10 for PiP/user-leave-hint/new-intent listeners.
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
}
