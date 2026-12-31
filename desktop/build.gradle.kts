plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose) apply false
}

/** android/ next to this directory: the shared :core sources live there. */
extra["androidCore"] = rootDir.resolve("../android/core").normalize()

subprojects {
    // Unique jar names in the staged lib/ folder (several modules are called "model", "data", "ui" ...).
    plugins.withId("org.jetbrains.kotlin.jvm") {
        tasks.withType<Jar>().configureEach {
            archiveBaseName.set("ftbtv" + project.path.replace(':', '-'))
        }
        tasks.withType<Test>().configureEach {
            maxHeapSize = "768m"
            testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
        }
    }
}
