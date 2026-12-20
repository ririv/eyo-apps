plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.infinity.godoteditordemo"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ririv.infinity.godoteditordemo"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {}
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(project(":godot-editor"))
    implementation(project(":godot-player"))
    implementation(project(path = ":godot-editor", configuration = "editorEngine"))
}
