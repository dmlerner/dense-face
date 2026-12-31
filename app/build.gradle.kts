// Watch Face Format watch face: resources only, no code (android:hasCode="false").
plugins {
    id("com.android.application")
}

android {
    namespace = "com.denseface"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.denseface"
        // WFF v4 needs Wear OS 6 (API 36). Alex's Pixel Watch 5 is API 37.
        minSdk = 36
        targetSdk = 36
        versionCode = 48
        versionName = "6.10"
        // -Pbench: a second copy, com.denseface.bench, that tools/mandelbrot/measure.sh installs with
        // each background mode as its default, so measuring never resets the real face's settings.
        if (project.hasProperty("bench")) applicationIdSuffix = ".bench"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
}

// Validate the watch face XML against Google's WFF v4 schema before every build.
val validateWatchFace by tasks.registering(Exec::class) {
    val xml = file("src/main/res/raw/watchface.xml")
    inputs.file(xml)
    commandLine("java", "-jar", rootProject.file("tools/wff-validator.jar").path, "4", xml.path)
}
tasks.named("preBuild") { dependsOn(validateWatchFace) }
