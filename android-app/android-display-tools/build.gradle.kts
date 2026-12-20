plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ririv.infinity.displaytools"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
}

dependencies {
    api(project(":agent-viewport"))
    api(project(":browser-driver"))
    api(project(":uniffi-bindings"))
    implementation(project(":virtual-display"))
    implementation(project(":render-pipeline:gui-bridge"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
