package com.uacspoofer.mobile.pool

sealed class PoolSource {
    data class Telegram(val channel: String) : PoolSource() {
        val url: String get() = "https://t.me/s/${channel.removePrefix("@").trim()}"
    }
    data class Raw(val url: String) : PoolSource()
}
