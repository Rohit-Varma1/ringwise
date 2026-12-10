// Website update manifest. Release builds always use the canonical URL; a local banner test may
// pass -PringwiseUpdateManifestUrl=http://127.0.0.1:<port>/ringwise-latest.json with `adb reverse`.
val canonicalUpdateManifestUrl = "https://updates.example.com/ringwise-latest.json" // set -PringwiseUpdateManifestUrl to your own
val updateManifestUrl = providers.gradleProperty("ringwiseUpdateManifestUrl")
    .orNull ?: canonicalUpdateManifestUrl
val localUpdateManifestTest = updateManifestUrl.startsWith("http://127.0.0.1:")
require(updateManifestUrl.startsWith("https://") || localUpdateManifestTest) {
    "ringwiseUpdateManifestUrl must be https:// or a local http://127.0.0.1:<port>/ test URL"
}
// Remote-control relay (browser alerts). An emulator test may pass
// -PringwiseRemoteRelayUrl=http://127.0.0.1:<port> with `adb reverse`.
val remoteRelayUrl = (providers.gradleProperty("ringwiseRemoteRelayUrl").orNull ?: "https://ringwise-remote.pages.dev")
    .trimEnd('/')
val localRemoteRelayTest = remoteRelayUrl.startsWith("http://127.0.0.1:")
require(remoteRelayUrl.startsWith("https://") || localRemoteRelayTest) {
    "ringwiseRemoteRelayUrl must be https:// or a local http://127.0.0.1:<port> test URL"
}

plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.rohitvarma.ringwise.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rohitvarma.ringwise"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Phone builds stay above the entire direct-sideload Wear version band.
        // This makes Android reject a Wear APK as a downgrade on a protected phone.
        versionCode = 100215
        versionName = "0.2.112-dev"
        buildConfigField("String", "UPDATE_MANIFEST_URL", "\"$updateManifestUrl\"")
        buildConfigField("String", "REMOTE_RELAY_URL", "\"$remoteRelayUrl\"")
        // Cleartext stays off except in a local test build.
        manifestPlaceholders["usesCleartextTraffic"] = (localUpdateManifestTest || localRemoteRelayTest).toString()
    }

    signingConfigs {
        getByName("debug") {
            System.getenv("ANDROID_DEBUG_KEYSTORE_PATH")?.let {
                storeFile = file(it)
            }
        }
    }

    buildTypes {
        // What goes on Rohit's phone and the site: not debuggable, so Android compiles it at install and in its
        // overnight pass. A debuggable build runs from the APK with no compiled code, verifying and JIT-compiling
        // again on every start; that pushed Ringwise past Android's background processor limit (2026-11-01).
        // Signed with the same key as the debug builds, so it installs over them and over earlier releases.
        // No shrinking: the code is the same as the debug build's.
        getByName("release") {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    // Writes the remote drawing the launcher plays for Brim's loop (WidgetBrim.document). An alpha: its writer is
    // not public yet, so a newer version can need WidgetBrim changed.
    implementation("androidx.compose.remote:remote-core:1.0.0-alpha24")
    implementation("androidx.compose.remote:remote-creation-core:1.0.0-alpha24")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // 1.19.0 requires compileSdk 37; this workspace currently has API 36.
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.room:room-ktx:2.8.4")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation(platform("com.google.firebase:firebase-bom:34.16.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-messaging")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.google.android.gms:play-services-auth:21.6.0")
    // On-device Gemini Nano (AICore) for cleaning up voice alarm transcripts; optional at runtime.
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta4")

    ksp("androidx.room:room-compiler:2.8.4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
