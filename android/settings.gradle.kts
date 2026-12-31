pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ftbtv"

include(
    ":app",
    ":core:model",
    ":core:data",
    ":core:player",
    ":core:ui",
    ":feature:tv",
    ":feature:mobile",
)
