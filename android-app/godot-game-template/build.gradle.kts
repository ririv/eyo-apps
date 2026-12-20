plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.infinity.godotgametemplate"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ririv.godot.generated.template"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    packaging {
        jniLibs {
            // 导出时从 Infinity Player 复制同一份 arm64 引擎。
            excludes += "**/*.so"
            useLegacyPackaging = true
        }
    }

    lint {
        checkReleaseBuilds = false
    }
}

val gameTemplate by configurations.creating {
    isCanBeResolved = false
}

artifacts.add(gameTemplate.name, layout.buildDirectory.file("outputs/apk/release/godot-game-template-release-unsigned.apk")) {
    type = "apk"
    builtBy("assembleRelease")
}

dependencies {
    implementation("org.godotengine:godot:4.7.2.stable")
    implementation("androidx.fragment:fragment:1.8.6")
    implementation("androidx.documentfile:documentfile:1.1.0")
}
