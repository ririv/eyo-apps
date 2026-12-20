// Top-level build file where you can add configuration options common to all sub-projects/modules.
import groovy.json.JsonSlurper
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    id("com.android.application") version "8.12.3" apply false
    id("com.android.library") version "8.12.3" apply false
    id("org.jetbrains.kotlin.android") version "2.3.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.3.0" apply false
}

val androidJvmVersion = providers.fileContents(layout.projectDirectory.file("gradle/gradle-daemon-jvm.properties"))
    .asText.map { content ->
        requireNotNull(Properties().apply { load(content.reader()) }.getProperty("toolchainVersion")) {
            "没有配置 Gradle JVM 版本"
        }.toInt()
    }.get()
val androidJavaTarget = JavaVersion.toVersion(androidJvmVersion)

subprojects {
    // 外部构建引用的模块由各自仓库设置编译目标。
    if (!projectDir.toPath().startsWith(rootProject.projectDir.toPath())) return@subprojects

    pluginManager.withPlugin("com.android.application") {
        extensions.configure<ApplicationExtension> {
            compileOptions {
                sourceCompatibility = androidJavaTarget
                targetCompatibility = androidJavaTarget
            }
        }
    }
    pluginManager.withPlugin("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileOptions {
                sourceCompatibility = androidJavaTarget
                targetCompatibility = androidJavaTarget
            }
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.android") {
        extensions.configure<KotlinAndroidProjectExtension> {
            jvmToolchain(androidJvmVersion)
            compilerOptions.jvmTarget.set(JvmTarget.fromTarget(androidJvmVersion.toString()))
        }
    }
}

fun Map<*, *>.requiredObject(name: String): Map<*, *> =
    this[name] as? Map<*, *> ?: throw GradleException("runtime manifest 缺少对象：$name")

fun Map<*, *>.requiredArray(name: String): List<*> =
    this[name] as? List<*> ?: throw GradleException("runtime manifest 缺少数组：$name")

fun Map<*, *>.requiredString(name: String): String =
    this[name] as? String ?: throw GradleException("runtime manifest 缺少字符串：$name")

fun java.io.File.contained(relativePath: String): java.io.File {
    val root = canonicalFile
    val result = resolve(relativePath).canonicalFile
    if (!result.toPath().startsWith(root.toPath())) {
        throw GradleException("runtime manifest 路径越出 Bundle：$relativePath")
    }
    return result
}

fun MessageDigest.updateField(value: ByteArray) {
    update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(value.size.toLong()).array())
    update(value)
}

fun java.io.File.runtimeBundleContentSha256(manifest: java.io.File): String {
    val root = canonicalFile.toPath()
    val manifestPath = manifest.canonicalFile.toPath()
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update("rivetoo-runtime-bundle-content-v1\u0000".toByteArray(Charsets.UTF_8))
    val entries = Files.walk(root).use { paths ->
        paths
            .filter { path -> path != root && path != manifestPath }
            .sorted(compareBy { path -> root.relativize(path).toString().replace('\\', '/') })
            .toList()
    }
    entries.forEach { path ->
        val relative = root.relativize(path).toString().replace('\\', '/').toByteArray(Charsets.UTF_8)
        val attributes = Files.readAttributes(
            path,
            BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS,
        )
        when {
            attributes.isDirectory -> {
                digest.update('D'.code.toByte())
                digest.updateField(relative)
            }
            attributes.isSymbolicLink -> {
                digest.update('L'.code.toByte())
                digest.updateField(relative)
                digest.updateField(Files.readSymbolicLink(path).toString().toByteArray(Charsets.UTF_8))
            }
            attributes.isRegularFile -> {
                digest.update('F'.code.toByte())
                digest.updateField(relative)
                val permissions = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
                val executable = permissions.any { permission ->
                    permission == PosixFilePermission.OWNER_EXECUTE ||
                        permission == PosixFilePermission.GROUP_EXECUTE ||
                        permission == PosixFilePermission.OTHERS_EXECUTE
                }
                digest.update((if (executable) 1 else 0).toByte())
                digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(attributes.size()).array())
                var bytesRead = 0L
                Files.newInputStream(path).use { input ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        bytesRead += count
                    }
                }
                if (bytesRead != attributes.size()) {
                    throw GradleException("校验期间 runtime bundle 文件发生变化：$path")
                }
            }
            else -> throw GradleException("runtime bundle 包含不支持的文件类型：$path")
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}

val androidRuntimeBundleDirectory = providers.gradleProperty("androidRuntimeBundleDir")
    .map(::file)
    .orElse(layout.buildDirectory.dir("android-runtime-bundle").map { directory -> directory.asFile })

extra["androidRuntimeBundleDirectory"] = androidRuntimeBundleDirectory

fun registerAndroidRuntimeBundleValidation(
    taskName: String,
    directory: Provider<File>,
    excludedComponents: Set<String>,
) {
    val marker = layout.buildDirectory.file("runtime-bundle-validation/$taskName")
    tasks.register(taskName) {
        group = "verification"
        description = "验证待打包的 Android runtime bundle"
        inputs.dir(directory)
        inputs.property("excludedComponents", excludedComponents.sorted())
        outputs.file(marker)

        doLast {
            val bundle = directory.get()
            val manifest = bundle.resolve("assets/rivetoo-runtime/runtime-bundle.json")
            if (!manifest.isFile) {
                throw GradleException("缺少 Android runtime manifest：${manifest.absolutePath}")
            }
            val document = JsonSlurper().parse(manifest) as? Map<*, *>
                ?: throw GradleException("Android runtime manifest 顶层必须是对象")
            if (document["schema_version"] != 1) {
                throw GradleException("Android runtime manifest schema_version 必须为 1")
            }
            val components = document.requiredArray("components").map { value ->
                val item = value as? Map<*, *>
                    ?: throw GradleException("Android runtime component 条目必须是对象")
                item.requiredString("name")
            }.toSet()
            val unexpected = components.intersect(excludedComponents)
            if (unexpected.isNotEmpty()) {
                throw GradleException("Android runtime bundle 包含不允许打包的组件：$unexpected")
            }
            val contentSha256 = document.requiredString("content_sha256")
            if (!contentSha256.matches(Regex("[0-9a-f]{64}"))) {
                throw GradleException("Android runtime manifest content_sha256 非法：$contentSha256")
            }
            val actualContentSha256 = bundle.runtimeBundleContentSha256(manifest)
            if (actualContentSha256 != contentSha256) {
                throw GradleException(
                    "Android runtime bundle 内容身份不匹配：" +
                        "期望=$contentSha256，实际=$actualContentSha256",
                )
            }

            val android = document.requiredObject("target").requiredObject("android")
            val abi = android.requiredString("abi")
            val androidApkFormat = document.requiredObject("format").requiredObject("android_apk")
            if (androidApkFormat.isNotEmpty()) {
                throw GradleException("Android runtime format.android_apk 必须是空标签对象")
            }
            val roots = document.requiredObject("roots")
            val nativeRootPath = roots.requiredString("native")
            val assetRootPath = roots.requiredString("assets")
            if (nativeRootPath != "jniLibs/$abi") {
                throw GradleException("Android runtime native root 与 ABI 不一致：$nativeRootPath")
            }
            if (assetRootPath != "assets/rivetoo-runtime") {
                throw GradleException("Android runtime assets root 非法：$assetRootPath")
            }

            val nativeRoot = bundle.contained(nativeRootPath)
            if (!nativeRoot.isDirectory) {
                throw GradleException("缺少 Android runtime native 根目录：${nativeRoot.absolutePath}")
            }
            val declaredNative = document.requiredArray("native").map { value ->
                val item = value as? Map<*, *>
                    ?: throw GradleException("Android runtime native 条目必须是对象")
                item.requiredString("path").also { path ->
                    if (!bundle.contained("$nativeRootPath/$path").isFile) {
                        throw GradleException("缺少声明的 Android runtime native 文件：$path")
                    }
                }
            }.toSet()
            val actualNative = nativeRoot.listFiles()
                ?.filter(java.io.File::isFile)
                ?.map(java.io.File::getName)
                ?.toSet()
                ?: emptySet()
            if (actualNative != declaredNative) {
                throw GradleException(
                    "Android runtime native 清单与成品不一致：" +
                        "缺少=${declaredNative - actualNative}，额外=${actualNative - declaredNative}",
                )
            }

            val assetRoot = bundle.contained(assetRootPath)
            document.requiredArray("assets").forEach { value ->
                val item = value as? Map<*, *>
                    ?: throw GradleException("Android runtime asset 条目必须是对象")
                val path = item.requiredString("path")
                if (!assetRoot.contained(path).isDirectory) {
                    throw GradleException("缺少声明的 Android runtime asset tree：$path")
                }
            }
            val markerFile = marker.get().asFile
            if (!markerFile.parentFile.isDirectory && !markerFile.parentFile.mkdirs()) {
                throw GradleException("无法创建 runtime bundle 校验标记目录：${markerFile.parent}")
            }
            markerFile.writeText("${bundle.canonicalPath}\n$contentSha256\n")
        }
    }
}

registerAndroidRuntimeBundleValidation(
    "validateAndroidRuntimeBundle",
    androidRuntimeBundleDirectory,
    excludedComponents = setOf("infinity-node-app"),
)
