// DTOs: compiled straight from android/core/model (pure Kotlin, nothing excluded).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

val androidCore: File by rootProject.extra

kotlin { jvmToolchain(17) }

sourceSets {
    main { kotlin.srcDir(androidCore.resolve("model/src/main/java")) }
    test {
        kotlin.srcDir(androidCore.resolve("model/src/test/java"))
        resources.srcDir(androidCore.resolve("model/src/test/resources"))
    }
}

dependencies {
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
