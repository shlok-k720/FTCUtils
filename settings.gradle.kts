pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://maven.brott.dev/") } // FTC Dashboard, if used
        maven { url = uri("https://repo.dairy.foundation/releases") } // frozenmilk Sloth
    }
}

rootProject.name = "FTCUtils"

include(":logger")
include(":core")
include(":health")
include(":power")
include(":ftc")
include(":telemetry")
include(":test-utils")