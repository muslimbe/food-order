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
        // Gapiring (Uzbek text-to-speech, model included) is published in its Hugging Face Maven repository.
        maven {
            url = uri("https://huggingface.co/islomov/gapi-uz-gapiring-v2/resolve/main/android/maven")
            content { includeGroup("uz.gapi") }
        }
    }
}
rootProject.name = "MatnOvoz"
include(":app")
