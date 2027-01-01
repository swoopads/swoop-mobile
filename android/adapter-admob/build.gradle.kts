plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// AdMob custom event adapter for the Swoop rewarded unlock. NOT PUBLISHED. The app brings its own Google Mobile Ads SDK (compileOnly here);
// built and checked against com.google.android.gms:play-services-ads:25.6.0.
android {
    namespace = "xyz.swoopads.adapter.admob"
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
    compileOnly("com.google.android.gms:play-services-ads:25.6.0")
}
