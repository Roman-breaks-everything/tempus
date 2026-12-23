plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "am.hourlimit"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "am.hourlimit"
        minSdk = 29
        targetSdk = 36
        versionCode = 37
        versionName = "5.11"
    }

    // Same key as previous versions, otherwise an update over the installed app fails.
    signingConfigs {
        create("tempus") {
            storeFile = rootProject.file("debug.keystore")
            storePassword = "android"
            keyAlias = "key"
            keyPassword = "android"
        }
    }

    buildTypes {
        // Minified build. Pass -Pdebuggable to make it debuggable: run-as is needed to read files/log.txt.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = providers.gradleProperty("debuggable").isPresent
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("tempus")
        }
        debug {
            signingConfig = signingConfigs.getByName("tempus")
        }
    }

    buildFeatures { compose = true; buildConfig = true }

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

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
}
