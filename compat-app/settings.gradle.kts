// A small app that uses the library as a customer's app does. `bin/check-publish`
// builds it with an old and a new Kotlin, against the files about to be published.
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
        providers.gradleProperty("adinizeRepo").orNull?.let { folder ->
            // The library comes from this folder and nowhere else.
            exclusiveContent {
                forRepository { maven { url = uri(folder) } }
                filter { includeGroup("io.udin") }
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "compat-app"
include(":app")
