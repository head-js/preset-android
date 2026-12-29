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
        maven { url = uri("https://developer.hihonor.com/repo" ) }
        maven { url = uri("https://developer.huawei.com/repo/" ) }
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "preset-android"
include(":app")
include(":deviceinfo")
include(":permission")
