package com.uacspoofer.mobile.engine.scanner

/** CDN networks the clean-IP scanner knows how to probe. */
enum class CdnProvider(val persianName: String) {
    CLOUDFLARE("کلودفلر"),
    FASTLY("فستلی"),
    GCORE("جی‌کور"),
    CLOUDFRONT("کلودفرانت"),
}
