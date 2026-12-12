import java.util.Properties

plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.jamir_boop.dictatebubble"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.jamir_boop.dictatebubble"
        minSdk = 33
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }

    val signingFile = File(System.getProperty("user.home"), ".config/dictate-build/keystore.properties")
    val releaseSigning = if (signingFile.isFile) {
        val values = Properties().apply { signingFile.inputStream().use { load(it) } }
        signingConfigs.create("release") {
            storeFile = file(values.getProperty("storeFile"))
            storePassword = values.getProperty("storePassword")
            keyAlias = values.getProperty("keyAlias")
            keyPassword = values.getProperty("keyPassword")
        }
    } else null

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = releaseSigning
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
