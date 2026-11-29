// "Next event" complication data source: the next calendar event's title and when it is, also for
// events tomorrow or later (Google Calendar's own complication only says "Tomorrow" then).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.denseface.nextevent"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.denseface.nextevent"
        minSdk = 36
        targetSdk = 36
        versionCode = 6
        versionName = "1.5"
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
