plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.infinity.screenguidance"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
}

dependencies {
    api(project(":agent-pointer-ui"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("androidx.compose.remote:remote-creation-core:1.0.0-alpha26")
    implementation("androidx.compose.remote:remote-player-core:1.0.0-alpha26")
    implementation("androidx.compose.remote:remote-player-view:1.0.0-alpha26")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
