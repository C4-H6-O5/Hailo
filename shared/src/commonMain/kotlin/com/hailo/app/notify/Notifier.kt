package com.hailo.app.notify

interface Notifier {
    fun notifyMatch(peerShortId: Long, matchedSkills: List<String>)
    fun notifyConnected(peerShortId: Long, peerName: String)
}
