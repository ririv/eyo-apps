plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.guidanceprobe"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ririv.guidanceprobe"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { it.enable = false }
}

dependencies {
    implementation(project(":agent-pointer-ui"))
    implementation(project(":screen-guidance"))
    implementation("androidx.core:core:1.17.0")
    implementation("androidx.compose.remote:remote-creation-core:1.0.0-alpha26")
    implementation("androidx.compose.remote:remote-player-core:1.0.0-alpha26")
    implementation("androidx.compose.remote:remote-player-view:1.0.0-alpha26")
}
