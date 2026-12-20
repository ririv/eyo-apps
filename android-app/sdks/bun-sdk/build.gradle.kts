plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

object BunComponent {
    val version: String get() = "1.3.11"
}

val unifiedBunVersion = BunComponent.version
extra.set("bunVersion", unifiedBunVersion)

android {
    namespace = "com.ririv.infinity.bunsdk"
    compileSdk = 36

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        minSdk = 26
        buildConfigField("String", "BUN_VERSION", "\"$unifiedBunVersion\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    val bunJniLibsDir = layout.buildDirectory.dir("bun-jniLibs")
    sourceSets["main"].jniLibs.srcDir(bunJniLibsDir)
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("bun-assets"))
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    api(project(":native-cli"))
}

apply(from = "gradle/bun-runtime.gradle.kts")

val prepareBunRuntime = tasks.named("prepareBunRuntime")

tasks.named("preBuild") {
    dependsOn(prepareBunRuntime)
}
