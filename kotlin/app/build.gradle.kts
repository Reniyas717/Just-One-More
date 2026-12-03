import java.util.Properties

plugins {
    id("com.android.application") version "8.13.1"
    id("org.jetbrains.kotlin.android") version "2.3.0"
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}

fun buildConfigString(key: String): String {
    val value = (project.findProperty(key)?.toString() ?: localProps.getProperty(key) ?: "").trim()
    val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\""
}

android {
    namespace = "com.reniyas.justonemore"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.reniyas.justonemore"
        minSdk = 29
        targetSdk = 36
        versionCode = 25
        versionName = "0.9.3"
        testInstrumentationRunner = "com.reniyas.justonemore.VerificationRunner"
        buildConfigField("String", "SUPABASE_URL", buildConfigString("SUPABASE_URL"))
        buildConfigField("String", "SUPABASE_ANON_KEY", buildConfigString("SUPABASE_ANON_KEY"))
    }

    buildTypes {
        debug {
            if (providers.gradleProperty("sideBySide").isPresent) applicationIdSuffix = ".debug"
        }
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
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
