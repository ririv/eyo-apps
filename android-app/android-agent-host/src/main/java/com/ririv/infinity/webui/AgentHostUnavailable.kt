package com.ririv.infinity.webui

class AgentHostUnavailable(cause: Exception) : Exception("Embedded app-server failed to start", cause)
