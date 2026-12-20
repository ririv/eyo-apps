package com.ririv.infinity.nativecli.runtime

data class AndroidRuntimeBundleManifest(
    val schemaVersion: Int,
    val contentIdentity: RuntimeBundleContentIdentity.Sha256,
    val target: RuntimeBundleTarget.Android,
    val format: RuntimeBundleFormat.AndroidApk,
    val roots: AndroidRuntimeRoots,
    val components: List<AndroidRuntimeComponent>,
    val nativeFiles: List<AndroidRuntimeNativeFile>,
    val assets: List<AndroidRuntimeAsset>,
    val runtimeLinks: List<AndroidRuntimeLink>,
    val commands: List<AndroidRuntimeCommand>,
    val environment: AndroidRuntimeEnvironment,
)

sealed interface RuntimeBundleContentIdentity {
    data class Sha256(val value: String) : RuntimeBundleContentIdentity
}

sealed interface RuntimeBundleInstallationIdentity {
    data class Sha256(val value: String) : RuntimeBundleInstallationIdentity
}

sealed interface RuntimeBundleTarget {
    data class Android(
        val abi: String,
        val apiLevel: Int,
    ) : RuntimeBundleTarget
}

sealed interface RuntimeBundleFormat {
    data object AndroidApk : RuntimeBundleFormat
}

data class AndroidRuntimeRoots(
    val native: String,
    val assets: String,
)

data class AndroidRuntimeComponent(
    val name: String,
    val version: String,
    val source: AndroidRuntimeComponentSource,
)

sealed interface AndroidRuntimeComponentSource {
    data class Archive(
        val identity: RuntimeSourceIdentity.Sha256,
    ) : AndroidRuntimeComponentSource

    data class Package(
        val options: List<String>,
        val products: AndroidRuntimePackageProducts,
        val target: AndroidRuntimePackageTarget,
    ) : AndroidRuntimeComponentSource

    data object Artifact : AndroidRuntimeComponentSource
}

sealed interface RuntimeSourceIdentity {
    data class Sha256(val value: String) : RuntimeSourceIdentity
}

sealed interface AndroidRuntimePackageProducts {
    data object WholeInstall : AndroidRuntimePackageProducts
    data class Selected(val names: List<String>) : AndroidRuntimePackageProducts
}

data class AndroidRuntimePackageTarget(
    val os: String,
    val arch: String,
)

data class AndroidRuntimeNativeFile(
    val component: String,
    val path: String,
)

data class AndroidRuntimeAsset(
    val component: String,
    val path: String,
)

data class AndroidRuntimeLink(
    val component: String,
    val path: String,
    val target: AndroidRuntimeLinkTarget.Native,
)

sealed interface AndroidRuntimeLinkTarget {
    data class Native(val path: String) : AndroidRuntimeLinkTarget
}

data class AndroidRuntimeCommand(
    val component: String,
    val alias: String,
    val target: AndroidRuntimeNativeCommandTarget,
    val arguments: List<AndroidRuntimeCommandArgument>,
)

data class AndroidRuntimeNativeCommandTarget(val path: String)

sealed interface AndroidRuntimeCommandArgument {
    data class Literal(val value: String) : AndroidRuntimeCommandArgument
    data class Asset(val path: String) : AndroidRuntimeCommandArgument
}

data class AndroidRuntimeEnvironment(
    val fixed: List<AndroidRuntimeFixedEnvironment>,
    val paths: List<AndroidRuntimePathEnvironment>,
    val prependPaths: List<AndroidRuntimePrependPathEnvironment>,
)

data class AndroidRuntimeFixedEnvironment(
    val name: String,
    val value: String,
)

data class AndroidRuntimePathEnvironment(
    val name: String,
    val location: AndroidRuntimeLocation,
)

data class AndroidRuntimePrependPathEnvironment(
    val name: String,
    val locations: List<AndroidRuntimeLocation>,
)

sealed interface AndroidRuntimeLocation {
    data class Asset(val path: String) : AndroidRuntimeLocation
    data object Native : AndroidRuntimeLocation
    data object Commands : AndroidRuntimeLocation
}

data class LoadedAndroidRuntimeBundle(
    val manifest: AndroidRuntimeBundleManifest,
    val installationIdentity: RuntimeBundleInstallationIdentity.Sha256,
)
