// Live Mandelbrot complication data source: renders the set on the GPU and pushes frames into a
// full-screen SMALL_IMAGE slot of the Dense face (docs/live-mandelbrot-plan.md).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.denseface.mandel"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.denseface.mandel"
        // 33 (not nextevent's 36) so it also runs on the Wear OS 4 / API 33+ emulator images;
        // nextevent's 36 only mirrors the face's WFF v4 requirement and nothing here needs it.
        minSdk = 33
        targetSdk = 36
        versionCode = 24
        versionName = "2.13"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
    testImplementation("junit:junit:4.13.2")
}
