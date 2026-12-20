import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val godotVersion = "4.7.2"
val godotTemplate = "org.godotengine:godot:$godotVersion.stable"
val godotWebAssets = layout.buildDirectory.dir("generated/assets/godot-web")
val stageGodotWebAssets by tasks.registering {
    val release = "$godotVersion-stable"
    val templateUrl = "https://godot-releases.nbg1.your-objectstorage.com/$release/Godot_v${release}_export_templates.tpz?infinity=web-template"
    // 4.7.2 官方 TPZ 中 web_nothreads_release.zip 的 deflate 数据区，不下载完整 TPZ。
    val templateRange = "bytes=1053533838-1063755633"
    val artifacts = listOf(
        Triple("godot-web-template.zip", templateUrl, "d3ee2f08cef0cf3cf6678a6355a92a8db48ccdd35cbd2e8bfd5f0e8a0b4032a0"),
        Triple("godot-license.txt", "https://raw.githubusercontent.com/godotengine/godot/$release/LICENSE.txt", "b0435e3b3e4e55238f05f4b306f30524a1b2e20147810d436eaa554fa6855c80"),
        Triple("godot-copyright.txt", "https://raw.githubusercontent.com/godotengine/godot/$release/COPYRIGHT.txt", "cb1980c88089573bcacd7221d777c689bb8bbd778799f24c27fca0fe5f774d6d"),
    )
    inputs.property("artifacts", artifacts.map { it.toString() })
    inputs.property("templateRange", templateRange)
    outputs.dir(godotWebAssets)
    doLast {
        val directory = godotWebAssets.get().asFile.toPath()
        Files.createDirectories(directory)
        for ((name, url, sha256) in artifacts) {
            fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val destination = directory.resolve(name)
            if (Files.isRegularFile(destination) && digest(Files.readAllBytes(destination)) == sha256) continue
            val template = name.endsWith(".zip")
            val connection = URI(url).toURL().openConnection() as HttpURLConnection
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            if (template) connection.setRequestProperty("Range", templateRange)
            val bytes = try {
                check(connection.responseCode == if (template) 206 else 200) { "无法获取 Godot Web 资源：$name，HTTP ${connection.responseCode}" }
                connection.inputStream.use { network ->
                    if (template) {
                        val inflater = Inflater(true)
                        try { InflaterInputStream(network, inflater).use { it.readAllBytes() } }
                        finally { inflater.end() }
                    } else network.readAllBytes()
                }
            } finally { connection.disconnect() }
            check(digest(bytes) == sha256) { "Godot Web 资源 SHA-256 不匹配：$name" }
            val staged = Files.createTempFile(directory, ".godot-web-", ".tmp")
            try {
                Files.write(staged, bytes)
                Files.move(staged, destination, StandardCopyOption.REPLACE_EXISTING)
            } finally { Files.deleteIfExists(staged) }
        }
    }
}
val templateArchive by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
val playerEngine by configurations.creating {
    isCanBeResolved = false
}

val playerLibrary = providers.gradleProperty("infinity.godotPlayerLibrary")
    .map(rootProject::file)
    .orElse(rootProject.layout.buildDirectory
        .file("godot-artifacts/godot-player-$godotVersion/arm64-v8a/libgodot_android.so")
        .map { it.asFile })

val assembleGodotPlayerEngine by tasks.registering(Zip::class) {
    archiveFileName.set("godot-player-$godotVersion.aar")
    destinationDirectory.set(layout.buildDirectory.dir("outputs/player-engine"))
    duplicatesStrategy = DuplicatesStrategy.FAIL

    from(templateArchive.elements.map { archives -> zipTree(archives.single().asFile) }) {
        exclude("jni/**")
    }
    from(playerLibrary) {
        into("jni/arm64-v8a")
        rename { "libgodot_android.so" }
    }
    doFirst {
        check(playerLibrary.get().isFile) {
            "Godot $godotVersion 的 Android arm64 运行库不存在：${playerLibrary.get()}。请准备该文件或用 -Pinfinity.godotPlayerLibrary 指定路径。"
        }
    }
}

artifacts.add(playerEngine.name, assembleGodotPlayerEngine.flatMap { it.archiveFile }) {
    type = "aar"
    builtBy(assembleGodotPlayerEngine)
}

android {
    namespace = "com.ririv.infinity.godotplayer"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    sourceSets.getByName("main").assets.srcDir(godotWebAssets)

}

tasks.named("preBuild") { dependsOn(stageGodotWebAssets) }

dependencies {
    templateArchive("$godotTemplate@aar")
    compileOnly(godotTemplate)
    api("androidx.fragment:fragment:1.8.6")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("com.caverock:androidsvg-aar:1.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    testImplementation("junit:junit:4.13.2")
}
