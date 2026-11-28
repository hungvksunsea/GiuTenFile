plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "vn.khachung.giuten"
    compileSdk = 35

    defaultConfig {
        applicationId = "vn.khachung.giuten"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "2.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Dùng khóa debug để APK release cài được ngay (app dùng cá nhân)
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

