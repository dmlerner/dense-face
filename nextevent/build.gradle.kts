// "Next event" complication data source: the next calendar event's title and when it is, also for
// events tomorrow or later (Google Calendar's own complication only says "Tomorrow" then).
// Also "Next alarm with countdown" and (2.0, DENSE-qndvnv) the quick one-off alarm.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.denseface.nextevent"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.denseface.nextevent"
        minSdk = 36
        targetSdk = 36
        versionCode = 17
        versionName = "2.7"
    }
    buildTypes {
        release {
            // Compose on Pixel Watch 5 (API 37): always deploy release (R8-minified, non-debuggable)
            // plus `cmd package compile -f -m speed`; debuggable builds run in ART's slow interpreter.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
    implementation("androidx.wear.compose:compose-material3:1.5.6")
    implementation("androidx.activity:activity-compose:1.9.1")
    testImplementation("junit:junit:4.13.2")
}
