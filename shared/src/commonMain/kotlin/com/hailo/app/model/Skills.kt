package com.hailo.app.model

object Skills {
    const val KOTLIN = 1 shl 0
    const val UI_UX = 1 shl 1
    const val ML = 1 shl 2
    const val FRONTEND = 1 shl 3
    const val BACKEND = 1 shl 4
    const val PITCHING = 1 shl 5

    val all = listOf(
        "Kotlin" to KOTLIN, "UI/UX" to UI_UX, "ML" to ML,
        "Frontend" to FRONTEND, "Backend" to BACKEND, "Pitching" to PITCHING
    )

    fun names(mask: Int): List<String> =
        all.filter { (mask and it.second) != 0 }.map { it.first }
}
