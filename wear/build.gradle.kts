plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.rohitvarma.ringwise.wear"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rohitvarma.ringwise"
        minSdk = 30
        targetSdk = 36
        // Keep direct-sideload Wear builds below the 100000 phone safety band.
        versionCode = 20073
        versionName = "0.1.72-dev"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            System.getenv("ANDROID_DEBUG_KEYSTORE_PATH")?.let {
                storeFile = file(it)
            }
        }
    }

    buildTypes {
        // What goes on Rohit's watch and the site: not debuggable, so Android can compile it. The
        // debuggable build ran straight from the APK (Android refuses to compile one) and took
        // 4.6 to 5.4 s to start on his Pixel Watch 3; a ring's screen came up seconds after the
        // buzz and the crown did nothing until then (2026-12-03). Same key as the debug builds,
        // so it installs over them. No shrinking: the code is the same as the debug build's.
        getByName("release") {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.13.0")
    // Play Services Wearable still pulls Fragment 1.1.0; Activity Result requires 1.3.0+.
    implementation("androidx.fragment:fragment:1.8.9")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.wear.compose:compose-foundation:1.6.2")
    implementation("androidx.compose.ui:ui")
    // 1.19.0 requires compileSdk 37; this workspace currently has API 36.
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.wear.compose:compose-material3:1.6.2")
    implementation("androidx.wear.tiles:tiles:1.6.2")
    implementation("androidx.wear.protolayout:protolayout:1.4.2")
    implementation("androidx.wear.protolayout:protolayout-material:1.4.2")
    implementation("androidx.wear.protolayout:protolayout-material3:1.4.2")
    implementation("androidx.wear.watchface:watchface-complications-data-source:1.3.0")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.test:runner:1.7.0")
    // Older transitive Espresso versions reflect on InputManager.getInstance,
    // which is unavailable on newer Watch system builds.
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
