pluginManagement {
    repositories {
        val offlineMaven = System.getenv("CIRCUITLAB_OFFLINE_MAVEN")
        if (!offlineMaven.isNullOrBlank()) {
            maven { url = uri(offlineMaven) }
        } else {
            google()
            mavenCentral()
            gradlePluginPortal()
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        val offlineMaven = System.getenv("CIRCUITLAB_OFFLINE_MAVEN")
        if (!offlineMaven.isNullOrBlank()) {
            maven { url = uri(offlineMaven) }
        } else {
            google()
            mavenCentral()
        }
    }
}

rootProject.name = "CircuitLab"
include(":app")
