package com.hailo.app.cloud

class IosEventAuthClient : EventAuthClient {
    override suspend fun resolveEvent(rawCode: String): VerifiedEvent = offlineVerifiedEvent(rawCode)
}
