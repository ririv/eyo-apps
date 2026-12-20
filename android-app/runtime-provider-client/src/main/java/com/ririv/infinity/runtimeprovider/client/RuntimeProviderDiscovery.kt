package com.ririv.infinity.runtimeprovider.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Build
import com.ririv.infinity.runtimeprovider.androidipc.RUNTIME_PROVIDER_ANDROID_SERVICE_ACTION
import com.ririv.infinity.runtimeprovider.androidipc.RUNTIME_PROVIDER_CONTROL_SERVICE_ACTION
import com.ririv.infinity.runtimeprovider.androidipc.RUNTIME_PROVIDER_WAYLAND_SERVICE_ACTION

class RuntimeProviderDiscovery(
    context: Context,
) {
    private val applicationContext = context.applicationContext

    fun descriptors(): List<RuntimeProviderDescriptor> = discover().map(RuntimeProviderCandidate::toDescriptor)

    fun discover(): List<RuntimeProviderCandidate> {
        val packageManager = applicationContext.packageManager
        val controlServices = singleServiceByPackage(
            RUNTIME_PROVIDER_CONTROL_SERVICE_ACTION,
            "控制",
        )
        val waylandServices = queryServices(RUNTIME_PROVIDER_WAYLAND_SERVICE_ACTION)
            .groupBy { component -> component.packageName }
        val ambiguousPackages = waylandServices.filterValues { components -> components.size > 1 }
        check(ambiguousPackages.isEmpty()) {
            val detail = ambiguousPackages.entries.joinToString { (packageName, components) ->
                "$packageName=[${components.joinToString { it.flattenToShortString() }}]"
            }
            "Runtime Provider 包不能声明多个 Wayland 服务：$detail"
        }
        return queryExternalServices(RUNTIME_PROVIDER_ANDROID_SERVICE_ACTION)
            .map { (resolveInfo, service) ->
                RuntimeProviderCandidate(
                    component = ComponentName(service.packageName, service.name),
                    displayName = resolveInfo.loadLabel(packageManager).toString(),
                    control = controlServices[service.packageName]
                        ?.let(RuntimeProviderControlCapability::Available)
                        ?: RuntimeProviderControlCapability.Unsupported,
                    wayland = waylandServices[service.packageName]
                        ?.singleOrNull()
                        ?.let { RuntimeProviderWaylandCapability.Available(it) }
                        ?: RuntimeProviderWaylandCapability.Unsupported,
                )
            }
            .distinctBy(RuntimeProviderCandidate::component)
            .sortedWith(
                compareBy<RuntimeProviderCandidate> { it.displayName }
                    .thenBy { it.component.flattenToString() },
            )
    }

    private fun singleServiceByPackage(action: String, capabilityName: String): Map<String, ComponentName> {
        val services = queryServices(action).groupBy { component -> component.packageName }
        val ambiguous = services.filterValues { components -> components.size > 1 }
        check(ambiguous.isEmpty()) {
            val detail = ambiguous.entries.joinToString { (packageName, components) ->
                "$packageName=[${components.joinToString { it.flattenToShortString() }}]"
            }
            "Runtime Provider 包不能声明多个${capabilityName}服务：$detail"
        }
        return services.mapValues { (_, components) -> components.single() }
    }

    private fun queryServices(action: String): List<ComponentName> =
        queryExternalServices(action).map { (_, service) ->
            ComponentName(service.packageName, service.name)
        }.distinct()

    private fun queryExternalServices(action: String): List<Pair<ResolveInfo, ServiceInfo>> {
        val packageManager = applicationContext.packageManager
        val intent = Intent(action)
        val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentServices(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentServices(intent, PackageManager.MATCH_ALL)
        }
        return services.mapNotNull { resolveInfo ->
            val service = resolveInfo.serviceInfo ?: return@mapNotNull null
            // 本 APK 的运行时是 local，不能经 Binder 把自己的服务再注册成外部环境。
            if (!isExternalProviderService(applicationContext.packageName, service.packageName, service.exported))
                return@mapNotNull null
            resolveInfo to service
        }
    }
}

internal fun isExternalProviderService(hostPackage: String, servicePackage: String, exported: Boolean): Boolean =
    exported && servicePackage != hostPackage

internal fun RuntimeProviderCandidate.toDescriptor() = RuntimeProviderDescriptor(
    id = id,
    displayName = displayName,
    environmentId = "local:runtime:$id",
    hasControlProtocol = control is RuntimeProviderControlCapability.Available,
)
