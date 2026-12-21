pluginManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://repo1.maven.org/maven2")
        gradlePluginPortal()
        maven("https://plugins.gradle.org/m2")
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("androidx[.].*")
                includeGroupByRegex("com[.]android([.].*)?")
                includeGroupByRegex("com[.]google[.]android[.].*")
                includeGroupByRegex("com[.]google[.]testing[.].*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "CcSshAndroid"
include(":app")
include(":designkit-core")
include(":designkit-components")
