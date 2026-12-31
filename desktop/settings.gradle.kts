pluginManagement {
    repositories {
        mavenCentral()
        google()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "ftbtv-desktop"

// :core:* compile the pure-Kotlin sources of ../android/core/* (see README.md "Shared source").
// :mpv is the libmpv playback engine, :app the application.
include(
    ":core:model",
    ":core:data",
    ":core:player",
    ":core:ui",
    ":mpv",
    ":app",
)
