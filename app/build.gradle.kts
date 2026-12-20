plugins { id("com.android.application") }

repositories { google(); mavenCentral() }

android {
    namespace = "org.ncaanext.textures"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "org.ncaanext.textures"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "0.1.4"
    }
    signingConfigs {
        create("local") {
            storeFile = file(System.getenv("NEXT_TEXTURES_KEYSTORE") ?: "${System.getProperty("user.home")}/.android/debug.keystore")
            storePassword = System.getenv("NEXT_TEXTURES_STORE_PASSWORD") ?: "android"
            keyAlias = System.getenv("NEXT_TEXTURES_KEY_ALIAS") ?: "androiddebugkey"
            keyPassword = System.getenv("NEXT_TEXTURES_KEY_PASSWORD") ?: "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("local")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}




