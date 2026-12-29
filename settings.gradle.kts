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
        maven { url = uri("m2") }
        maven { url = uri("https://maven.mozilla.org/maven2/") }
        google()
        mavenCentral()
    }
}

rootProject.name = "GreckaTube"
include(":app")
