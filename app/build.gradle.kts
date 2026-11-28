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
        versionCode = 5
        versionName = "2.0"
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

dependencies {
    // Trình scan tài liệu của Google: tự nhận mép giấy, căn phẳng trang
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
}
