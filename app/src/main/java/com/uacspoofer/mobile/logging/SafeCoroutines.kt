package com.uacspoofer.mobile.logging

import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * Last-resort handler for long-lived scopes: a failure in one background job is logged
 * instead of taking the whole app down.
 */
object SafeCoroutines {
    val handler = CoroutineExceptionHandler { context, error ->
        runCatching {
            AppLogRepository.error(
                LogSource.APP,
                "خطای پس‌زمینه مهار شد (${context[kotlinx.coroutines.CoroutineName]?.name ?: "job"})",
                error,
            )
        }
    }
}
