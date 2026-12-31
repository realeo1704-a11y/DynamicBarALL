import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The signing key and its passwords stay out of the project, in ~/.dynamicbar. Without them the
// debug build uses the standard debug key and the release build is left unsigned.
val signingDir = File(System.getProperty("user.home"), ".dynamicbar")
val signing = Properties().apply {
    val file = File(signingDir, "signing.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.dynamicbar.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dynamicbar.app"
        minSdk = 31
        targetSdk = 36
        versionCode = 17
        versionName = "0.1.4 beta"
    }

    // Self-signed key so an updated build installs over the previous one.
    signingConfigs {
        if (!signing.isEmpty) create("local") {
            storeFile = File(signingDir, signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug { signingConfigs.findByName("local")?.let { signingConfig = it } }
        release {
            signingConfig = signingConfigs.findByName("local")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    testOptions { unitTests.isIncludeAndroidResources = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
