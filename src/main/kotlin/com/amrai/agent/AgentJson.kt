package com.amrai.agent

import kotlinx.serialization.json.Json

internal val agentJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}
