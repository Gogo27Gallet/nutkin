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
        // carte native (globe 3D) : dépôt public de Mapbox, sans clé de téléchargement
        maven("https://api.mapbox.com/downloads/v2/releases/maven") { content { includeGroupByRegex("com\\.mapbox.*") } }
    }
}
rootProject.name = "Nutkin"
include(":app")
