pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name = "lisyx-tv"
include(":app")
include(":baselineprofile")
include(":ffmpeg-decoder-downmix")

// Lisyx Core: Stalker portal client, channel grouping, guide and replay rules
// shared with Lisyx Desktop. Pass -PlisyxCoreDir=/path to develop against another checkout.
val lisyxCoreOverride = providers.gradleProperty("lisyxCoreDir").orNull
val lisyxCoreDirectory = file(lisyxCoreOverride ?: "lisyx-core")
if (lisyxCoreOverride == null && !lisyxCoreDirectory.resolve("settings.gradle.kts").isFile) {
    providers.exec {
        workingDir(rootDir)
        commandLine("git", "submodule", "update", "--init", "--", "lisyx-core")
    }.result.get().assertNormalExitValue()
}
check(lisyxCoreDirectory.resolve("settings.gradle.kts").isFile) {
    "Lisyx Core checkout is missing at ${lisyxCoreDirectory.absolutePath}"
}
includeBuild(lisyxCoreDirectory)
