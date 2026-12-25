plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.github.updatemanager.offlineplugin"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.github.updatemanager.offlineplugin"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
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
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
