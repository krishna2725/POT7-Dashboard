pluginManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://maven.videolan.org") }
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://maven.videolan.org") }
    }
}
rootProject.name = "POT7Android"
include(":app")
