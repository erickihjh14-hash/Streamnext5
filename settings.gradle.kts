pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    // Espejo de Google de Maven Central: el central directo devuelve 429
    // intermitentes desde IPs compartidas de los runners de CI. El espejo
    // sirve los mismos artefactos; mavenCentral() queda de respaldo.
    maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
    mavenCentral()
    gradlePluginPortal()
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    // Mismo espejo de Google de Maven Central (evita los 429 de CI).
    maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
    mavenCentral()
  }
}

rootProject.name = "Andromeda"

include(":app")
