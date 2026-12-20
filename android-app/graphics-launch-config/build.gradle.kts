plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.infinity.graphicslaunchconfig"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
