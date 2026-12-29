plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "nl.elegast.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "nl.elegast.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 11
        versionName = "0.4.2"
        // Same property as in :core. The default is the phone type only.
        ndk { abiFilters += (providers.gradleProperty("elegastAbis").orNull ?: "arm64-v8a").split(",").map { it.trim() } }
    }
    buildTypes {
        // The build without debugging leaves out the code and resources the app never uses. Debug and bench stay whole.
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Same application id and signing as debug, so it installs over the normal app and keeps its notes and model.
        // The bench code lives in src/bench and is in no other build.
        create("bench") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
            versionNameSuffix = "-bench"
        }
    }
    buildFeatures {
        compose = true
    }
    // The app speaks English, Dutch and Spanish: the strings of the libraries in other languages are left out.
    androidResources {
        localeFilters += listOf("en", "nl", "es")
    }
    // The name sound rules of commons-codec, which commons-compress brings along. Nothing in the app encodes names.
    packaging {
        resources.excludes += "org/apache/commons/codec/language/**"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests {
        isReturnDefaultValues = true
        // Robolectric reads the app resources and manifest, so the screen tests get the real theme.
        isIncludeAndroidResources = true
        all {
            // The default test heap of 512 MB is too small for a Robolectric Android and Compose.
            it.maxHeapSize = "1g"
            it.maxParallelForks = 1
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    // Puts the empty activity the Compose test rule starts into the test manifest.
    debugImplementation(libs.compose.ui.test.manifest)
}
