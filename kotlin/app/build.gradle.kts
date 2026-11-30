plugins {
    id("com.android.application") version "8.13.1"
    id("org.jetbrains.kotlin.android") version "2.3.0"
}

android {
    namespace = "com.reniyas.justonemore"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.reniyas.justonemore"
        minSdk = 29
        targetSdk = 36
        versionCode = 11
        versionName = "0.6.0"
        testInstrumentationRunner = "com.reniyas.justonemore.VerificationRunner"
    }

    buildFeatures { buildConfig = true }

    flavorDimensions += "tracking"
    productFlavors {
        create("usage") {
            dimension = "tracking"
            buildConfigField("boolean", "FEED_TRACKING", "false")
        }
        create("full") {
            dimension = "tracking"
            buildConfigField("boolean", "FEED_TRACKING", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}
