plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "xyz.swoopads.sample"
    compileSdk = 36
    defaultConfig {
        applicationId = "xyz.swoopads.sample"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // Rewarded unlock test (docs/rewarded-unlock.md): the https addresses of the local test servers, e.g. through a tunnel.
        //   ./gradlew :sample:assembleDebug -PswoopDemoApi=https://api-xxxx.example -PswoopDemoSite=https://site-xxxx.example
        buildConfigField("String", "UNLOCK_API", "\"${(project.findProperty("swoopDemoApi") ?: "")}\"")
        buildConfigField("String", "UNLOCK_SITE", "\"${(project.findProperty("swoopDemoSite") ?: "")}\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies { implementation(project(":swoop")) }
