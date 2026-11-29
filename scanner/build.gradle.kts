plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "vn.khachung.scan"
    compileSdk = 35

    defaultConfig {
        applicationId = "vn.khachung.scan"
        minSdk = 29
        targetSdk = 34
        versionCode = 4
        versionName = "1.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // Trình scan tài liệu của Google: tự nhận mép giấy, căn phẳng trang
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    // Trích xuất văn bản (OCR) – chạy offline trên máy
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
}
