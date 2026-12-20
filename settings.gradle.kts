@file:Suppress("UnstableApiUsage")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "SoundPod"

// Modules
include(":app")
include(":innertube")
include(":core:ui")
include(":core:visuals")
include(":core:music-api")
include(":provider:innertube")
include(":provider:newpipe")
include(":github")
include(":better-lyrics")

