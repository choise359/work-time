plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.worktime"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.worktime"
        minSdk = 30          // Android 11+
        targetSdk = 34
        // Номер растёт с каждой сборкой, поэтому новый APK ставится поверх старого
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.10"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    // Геозоны: за границей круга следит система, а не само приложение
    implementation("com.google.android.gms:play-services-location:21.3.0")
    // Карта OpenStreetMap: работает без ключа и регистрации
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("androidx.core:core:1.13.1") // FileProvider: передать APK установщику
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
