import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.roborazzi) apply false
}

// One test JVM at a time: Robolectric tests take up to 1 GB each.
abstract class TestSlot : BuildService<BuildServiceParameters.None>

val testSlot = gradle.sharedServices.registerIfAbsent("testSlot", TestSlot::class) { maxParallelUsages.set(1) }
subprojects { tasks.withType<Test>().configureEach { usesService(testSlot) } }
