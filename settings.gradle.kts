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
        // libsu is only published on JitPack. Restricted to that group so no other
        // dependency can be resolved from JitPack by accident.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeGroup("com.github.topjohnwu.libsu") }
        }
    }
}

rootProject.name = "files"

include(":app")
include(":baselineprofile")
include(":core:common")
include(":core:designsystem")
include(":core:filesystem")
include(":core:data")
include(":core:database")
include(":core:security")
include(":core:testing")
include(":feature:browser")
include(":feature:viewer")
include(":feature:properties")
include(":feature:trash")
include(":feature:cleanup")
include(":feature:connections")
include(":feature:settings")
