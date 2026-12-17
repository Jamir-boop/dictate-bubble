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
        versionCode = 10
        versionName = "0.3.6"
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

    packaging {
        // No Kotlin reflection is used, so its metadata files are dead weight.
        resources { excludes += "kotlin/**.kotlin_builtins" }
    }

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
