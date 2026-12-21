pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

plugins {
    // Version catalog aliases are not available in settings plugin declarations.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository {
                maven { url = uri("https://jitpack.io") }
            }
            filter { includeGroup("com.github.zerofancy.updater-suite") }
        }
        google()
        mavenCentral()
        maven {
            url = uri("https://maven.scijava.org/content/repositories/public/")
        }
    }
}

rootProject.name = "AWall"
include(":app")
