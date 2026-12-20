import java.net.URI

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}



/**
 * Python 组件枚举
 * 用于定义文件名生成规则。
 * - Embed: 用于生成 Python 运行时压缩包的文件名 (python-embed-...)
 * - Exec: 用于生成 Python 可执行程序压缩包的文件名 (python-exec-...)
 */
enum class PythonComponent(val componentName: String) {
    Embed("python-embed"),
    Exec("python-exec");

    // 统一定义 Python 版本号
    val version: String get() = "3.13.12"
    val shortVersion: String get() = "3.13"
    
    fun getArchiveName(abi: String): String {
        return if (this == Exec) {
            "python-exec-${version}-${abi}-linux-android.tar.gz"
        } else {
            "python-${version}-${abi}-linux-android.tar.gz"
        }
    }
}

val UNIFIED_PYTHON_VERSION = PythonComponent.Embed.version
val UNIFIED_PYTHON_SHORT_VERSION = PythonComponent.Embed.shortVersion

// 将版本号导出到 extra 属性，供子脚本和 native-cli 模块使用
extra.set("pythonVersion", UNIFIED_PYTHON_VERSION)
extra.set("pythonShortVersion", UNIFIED_PYTHON_SHORT_VERSION)


android {
    namespace = "com.ririv.infinity.pythonsdk"
    compileSdk = 34

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        
        // 将版本号注入到 BuildConfig
        buildConfigField("String", "PYTHON_VERSION", "\"$UNIFIED_PYTHON_VERSION\"")
        buildConfigField("String", "PYTHON_SHORT_VERSION", "\"$UNIFIED_PYTHON_SHORT_VERSION\"")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DPYTHON_EXTRACT_DIR=${layout.buildDirectory.dir("python-extract").get().asFile.absolutePath}",
                    "-DPYTHON_VERSION=$UNIFIED_PYTHON_SHORT_VERSION"
                )
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("python-assets"))

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

}

dependencies {
    implementation(project(":native-cli"))
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

// 嵌入式 Python 仍由 SDK 自己交付；CLI 运行时统一来自 runtime bundle。
apply(from = "gradle/python-jni-assets.gradle.kts")

// 获取外部脚本中定义的 task 引用
val preparePythonRuntime = tasks.named("preparePythonRuntime")

tasks.named("preBuild") {
    dependsOn(preparePythonRuntime)
}
