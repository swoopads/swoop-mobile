plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// AppLovin MAX custom network adapter for the Swoop rewarded unlock. NOT PUBLISHED. The app brings its own AppLovin MAX SDK (compileOnly here);
// built and checked against com.applovin:applovin-sdk:13.7.2.
android {
    namespace = "xyz.swoopads.adapter.applovin"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation(project(":swoop"))
    compileOnly("com.applovin:applovin-sdk:13.7.2")
}
