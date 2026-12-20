plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.infinity.godotapkexport"
    compileSdk = 36

    defaultConfig { minSdk = 26 }

}

dependencies {
    api(project(":godot-player"))
    implementation("com.android.tools.build:apksig:8.12.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
}
