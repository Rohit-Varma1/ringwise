plugins {
    id("com.android.application")
}

/**
 * Developer-only probe app for ringing voice. It runs the shared voice code against the
 * device's real speech service under its own package, so testing never stops, replaces or
 * reinstalls Ringwise (an instrumented run force-stops its target, which would drop alarms).
 * Not built or published by CI.
 */
android {
    namespace = "com.rohitvarma.ringwise.voiceprobe"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rohitvarma.ringwise.voiceprobe"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "probe"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
}
