import java.io.OutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val godotVersion = "4.7.2"
val godotTools = "org.godotengine:godot-tools:$godotVersion.stable"
val bundleName = "Godot_v$godotVersion-stable_android_editor.aab"
val bundleUrl = "https://github.com/godotengine/godot/releases/download/$godotVersion-stable/$bundleName"
val bundleSha256 = "e2fcb7f539f6a82f4d064174b382780654677419b988ad38640458ec287904b8"
val editorBundle = rootProject.layout.buildDirectory.file("godot-artifacts/$bundleName")

val godotToolsArchive by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

val editorEngine by configurations.creating {
    isCanBeResolved = false
}

fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(inputStream().buffered(), digest).use { input ->
        input.transferTo(OutputStream.nullOutputStream())
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}

val downloadGodotEditorBundle by tasks.registering {
    inputs.property("url", bundleUrl)
    inputs.property("sha256", bundleSha256)
    outputs.file(editorBundle)

    doLast {
        val bundle = editorBundle.get().asFile
        if (!bundle.isFile || bundle.sha256() != bundleSha256) {
            Files.createDirectories(bundle.toPath().parent)
            val temporary = Files.createTempFile(bundle.toPath().parent, "godot-editor-", ".aab")
            try {
                val connection = URI(bundleUrl).toURL().openConnection().apply {
                    connectTimeout = 30_000
                    readTimeout = 60_000
                }
                connection.getInputStream().use { input ->
                    Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING)
                }
                check(temporary.toFile().sha256() == bundleSha256) { "Godot Editor AAB 的 SHA-256 不匹配" }
                Files.move(temporary, bundle.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }
}

val assembleGodotEditorEngine by tasks.registering(Zip::class) {
    dependsOn(downloadGodotEditorBundle)
    archiveFileName.set("godot-editor-$godotVersion.aar")
    destinationDirectory.set(layout.buildDirectory.dir("outputs/editor-engine"))
    duplicatesStrategy = DuplicatesStrategy.FAIL

    from(godotToolsArchive.elements.map { archives -> zipTree(archives.single().asFile) }) {
        // Maven 的 tools AAR 包含模板原生库，编辑器原生库取自同版官方 AAB。
        exclude("jni/**")
    }
    from(editorBundle.map { zipTree(it.asFile) }) {
        include("base/lib/arm64-v8a/libgodot_android.so", "base/lib/arm64-v8a/libc++_shared.so")
        include("base/assets/keystores/debug.keystore")
        eachFile {
            path = path.removePrefix("base/").replaceFirst(Regex("^lib/"), "jni/")
        }
        includeEmptyDirs = false
    }
}

artifacts.add(editorEngine.name, assembleGodotEditorEngine.flatMap { it.archiveFile }) {
    type = "aar"
    builtBy(assembleGodotEditorEngine)
}

android {
    namespace = "com.ririv.infinity.godoteditor"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

}

dependencies {
    godotToolsArchive("$godotTools@aar")
    compileOnly(godotTools)
    implementation(project(":godot-player"))
}
