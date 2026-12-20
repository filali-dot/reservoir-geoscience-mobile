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
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ReservoirGeoscienceMobile"

// Pure Kotlin modules: no Android dependency, testable on any PC.
include(":core:model")
include(":core:io")
include(":core:compute")

// Android modules.
include(":core:data")
include(":feature:welllog")
include(":feature:petro")
include(":feature:crossplot")
include(":feature:corefacies")
include(":feature:electrofacies")
include(":feature:correlation")
include(":feature:maps")
include(":app")
