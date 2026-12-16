plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.elad.claudeauto"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.elad.claudeauto"
        minSdk = 26
        targetSdk = 35
        // כל בנייה ב-GitHub מקבלת מספר גרסה גבוה יותר, כדי שתותקן כעדכון מעל הקודמת
        val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = runNumber
        versionName = "1.$runNumber"
    }

    // שתי גרסאות:
    // media  - מופיעה באנדרואיד אוטו כ"אפליקציית מדיה". עובדת עם התקנה ידנית + "Unknown sources".
    // carapp - Car App Library (כפתור גדול). אנדרואיד אוטו מציג אותה ברכב רק אם הותקנה מ-Google Play
    //          (למשל Internal testing), או בבדיקה על DHU במחשב.
    flavorDimensions += "mode"
    productFlavors {
        create("media") {
            dimension = "mode"
            isDefault = true
        }
        create("carapp") {
            dimension = "mode"
            applicationIdSuffix = ".car"
        }
    }

    // מפתח debug קבוע, כדי שכל APK חדש יתעדכן מעל הקודם בלי למחוק
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media:media:1.7.0")
    implementation("androidx.car.app:app:1.4.0")
}
