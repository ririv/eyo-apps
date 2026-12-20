plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val prefixRuntimeArchive = providers.gradleProperty("prefixRuntimeArchive").map(::file)
val prefixRuntimeSha256 = providers.gradleProperty("prefixRuntimeSha256")
val execServerExecutable = providers.gradleProperty("runtimeProviderExecServer").map(::file)
val generatedRuntime = layout.buildDirectory.dir("generated/runtime-provider")

android {
    namespace = "com.ririv.infinity.runtimeprovider.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ririv.infinity.runtimeprovider"
        minSdk = 26
        // 独立 Provider 不通过 Play 分发，需要在私有 Prefix 中执行随 Provider 安装的程序。
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += "arm64-v8a"
        }
        buildConfigField(
            "String",
            "PREFIX_RUNTIME_SHA256",
            prefixRuntimeSha256.map { value -> "\"$value\"" }.orElse("\"\"").get(),
        )
    }

    sourceSets.getByName("main") {
        assets.srcDir(generatedRuntime.map { it.dir("assets") })
        jniLibs.srcDir(generatedRuntime.map { it.dir("jniLibs") })
    }

    buildFeatures {
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    packaging.jniLibs.useLegacyPackaging = true

}

dependencies {
    implementation(project(":prefix-runtime-android"))
    implementation(project(":runtime-provider-protocol"))
    implementation(project(":runtime-provider-service"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

val prepareRuntimeProviderPayload = tasks.register<Sync>("prepareRuntimeProviderPayload") {
    group = "build"
    description = "组装独立 Runtime Provider 的 Prefix archive 与 exec-server"
    doFirst {
        check(prefixRuntimeArchive.isPresent) { "缺少 -PprefixRuntimeArchive=<prefix-runtime.tar>" }
        check(prefixRuntimeSha256.isPresent) { "缺少 -PprefixRuntimeSha256=<sha256>" }
        check(execServerExecutable.isPresent) { "缺少 -PruntimeProviderExecServer=<exec-server>" }
        check(prefixRuntimeArchive.get().isFile) { "Prefix Runtime archive 不存在" }
        check(execServerExecutable.get().isFile) { "exec-server 不存在" }
    }
    from(prefixRuntimeArchive) {
        into("assets")
        rename { "prefix-runtime.tar" }
    }
    from(execServerExecutable) {
        into("jniLibs/arm64-v8a")
        rename { "libinfinity_exec_server.so" }
    }
    into(generatedRuntime)
}

tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets")) {
        dependsOn(prepareRuntimeProviderPayload)
    }
    if (name.startsWith("merge") && name.endsWith("JniLibFolders")) {
        dependsOn(prepareRuntimeProviderPayload)
    }
}
