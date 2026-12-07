plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.eege.nav"
    // §7.3：對 API 36 編譯，才能在 SDK_INT 判斷內安全引用 Android 16 的類別。
    compileSdk = 36

    defaultConfig {
        applicationId = "com.eege.nav"
        minSdk = 31          // §7.1 Android 12
        targetSdk = 36       // §7.1 Android 16
        versionCode = 2
        versionName = "0.1.1-diag"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
}
