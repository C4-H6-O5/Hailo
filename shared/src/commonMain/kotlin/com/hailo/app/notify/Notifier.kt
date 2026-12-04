package com.hailo.app.notify

interface Notifier {
    fun notifyMatch(peerShortId: Long, matchedSkills: List<String>)
    fun notifyIncomingInterest(peerShortId: Long) {}
    fun notifyConnected(peerShortId: Long, peerName: String)
}
