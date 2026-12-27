import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.serialization")
    kotlin("plugin.compose")
}

// Every build on GitHub gets the next number. The updater compares these.
val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "compendium.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jondude1.dndcompendium"
        minSdk = 29
        targetSdk = 36
        versionCode = build
        versionName = "1.0.$build"
    }

    // One permanent key, so every version installs over the last. This app is sideloaded, not on the Play Store.
    signingConfigs {
        create("compendium") {
            storeFile = rootProject.file("keystore/compendium.jks")
            storePassword = "compendium"
            keyAlias = "compendium"
            keyPassword = "compendium"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs["compendium"] }
        release {
            signingConfig = signingConfigs["compendium"]
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    androidResources { localeFilters += "en" }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { warningsAsErrors = false; abortOnError = true }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
    implementation(project(":rules"))
    // Brings the campaign database with it.
    implementation(project(":seats"))
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.10.0")
    testImplementation(kotlin("test-junit"))
}
