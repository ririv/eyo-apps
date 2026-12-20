package com.ririv.infinity.webui


/** Composes independent provider families without assigning priority by scan order. */
internal class CompositeExecutionProviderAccess(
    private val children: List<AppExecutionProviderAccess>,
) : AppExecutionProviderAccess {
    override fun discover(): List<AppExecutionProviderCandidate> {
        val candidates = children.flatMap(AppExecutionProviderAccess::discover)
        val duplicateIds = candidates.groupBy(AppExecutionProviderCandidate::id)
            .filterValues { values -> values.size > 1 }
            .keys
        check(duplicateIds.isEmpty()) {
            "Execution Provider ID 重复：${duplicateIds.joinToString()}"
        }
        return candidates
    }

    override suspend fun connect(providerId: String, trigger: ProviderConnection): AppExecutionProviderCandidate {
        val owners = children.filter { child ->
            child.discover().any { candidate -> candidate.id == providerId }
        }
        require(owners.size == 1) {
            when {
                owners.isEmpty() -> "Execution Provider 不存在：$providerId"
                else -> "Execution Provider ID 不唯一：$providerId"
            }
        }
        return owners.single().connect(providerId, trigger)
    }

    override fun close() {
        children.forEach(AppExecutionProviderAccess::close)
    }
}
