package com.hailo.app.notify

class IosNotifier : Notifier {
    override fun notifyMatch(peerShortId: Long, peerName: String?, matchedSkills: List<String>) {}
    override fun notifyConnected(peerShortId: Long, peerName: String) {}
}
