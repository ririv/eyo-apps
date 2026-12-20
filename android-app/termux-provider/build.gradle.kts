plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.infinity.termux"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

}

dependencies {
    implementation(project(":agent-viewport"))
    implementation(project(":render-pipeline:gui-bridge"))
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    testImplementation("junit:junit:4.13.2")
}
