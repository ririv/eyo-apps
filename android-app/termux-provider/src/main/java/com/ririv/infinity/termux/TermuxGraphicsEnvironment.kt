package com.ririv.infinity.termux

import com.ririv.infinity.agentviewport.AgentDisplayId
import com.ririv.infinity.agentviewport.AgentDisplayWindowOwner

internal sealed interface TermuxGraphicsEnvironment {
    data object Headless : TermuxGraphicsEnvironment

    data class Ready(
        val displayId: AgentDisplayId,
        val owner: AgentDisplayWindowOwner.Thread,
        val variables: Map<String, String>,
    ) : TermuxGraphicsEnvironment

    data class Failed(
        val message: String,
    ) : TermuxGraphicsEnvironment
}

internal fun interface TermuxGraphicsEnvironmentResolver {
    fun resolve(threadId: String?): TermuxGraphicsEnvironment
}
