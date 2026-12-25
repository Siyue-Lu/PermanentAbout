plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.permanentabout"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.permanentabout"
        minSdk = 31
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
    }

    buildTypes {
        release {
            // Keep R8 off so the Xposed entry class is not stripped or renamed.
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
    // Provided by LSPosed at runtime; must not be bundled.
    compileOnly(libs.xposed.api)
    // Finds WhatsApp's obfuscated About setter at runtime. Bundled (includes a native lib).
    implementation(libs.dexkit)
}
