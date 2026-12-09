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
        // PLATZHALTER: Falls sherpa-onnx (neuronale TTS / KWS) als AAR aus einem
        // eigenen Repository kommt, hier ergänzen – oder die AAR nach app/libs legen.
    }
}

rootProject.name = "AetherHome"
include(":app", ":core")
