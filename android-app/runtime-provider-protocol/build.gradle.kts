plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.infinity.runtimeprovider.protocol"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
