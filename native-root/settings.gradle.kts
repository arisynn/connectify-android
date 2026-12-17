pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com[.]android([.].*)?")
                includeGroupByRegex("androidx([.].*)?")
                includeGroup("com.google.testing.platform")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com[.]android([.].*)?")
                includeGroupByRegex("androidx([.].*)?")
                includeGroup("com.google.testing.platform")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "connectify-native"
include(":native-engine", ":native-app")
project(":native-engine").projectDir = file("../native-engine")
project(":native-app").projectDir = file("../native-app")
