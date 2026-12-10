pluginManagement {
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "org.jetbrains.kotlin.plugin.compose" -> requested.version?.let {
                    useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:$it")
                }
            }
        }
    }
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
    }
}

rootProject.name = "Ringwise"
include(":core", ":mobile", ":wear")

// Developer-only ringing-voice probe app (separate package, run on a phone by hand).
// Left out of normal builds; add it with: ./gradlew -PringwiseVoiceProbe=true :voiceprobe:...
if (providers.gradleProperty("ringwiseVoiceProbe").orNull == "true") {
    include(":voiceprobe")
}

