package com.hailo.app

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform