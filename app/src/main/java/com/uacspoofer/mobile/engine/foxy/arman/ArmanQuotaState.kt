package com.uacspoofer.mobile.engine.foxy.arman

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ArmanQuotaState(
    val activeAccountId: String = "",
    val activeEmailMasked: String = "",
    val usedBytes: Long = 0L,
    val limitBytes: Long = 0L,
    val remainingBytes: Long = 0L,
    val percent: Float = 0f,
    val resetDate: String = "",
    val readyAccountCount: Int = 0,
    val unlimited: Boolean = false,
    val hasActiveAccount: Boolean = false,
    val isLoading: Boolean = false,
    val error: String = "",
) {
    val fraction: Float
        get() = (percent / 100f).coerceIn(0f, 1f)

    companion object {
        private val ISO_DATE_PREFIX = Regex("""^(\d{4}-\d{2}-\d{2})""")
        private val UNIX_SECONDS = Regex("""^\d{9,13}$""")

        fun from(
            status: ArmanStatus? = null,
            accounts: List<ArmanAccount> = emptyList(),
            isLoading: Boolean = false,
            error: String = "",
        ): ArmanQuotaState {
            val activeAccount = findActiveAccount(status, accounts)
            val readyCount = countReadyAccounts(status, accounts)

            val rawEmail = activeAccount?.email
                ?.ifBlank { status?.activeAccountEmail.orEmpty() }
                ?: status?.activeAccountEmail.orEmpty()
            val maskedEmail = maskEmail(rawEmail)
            val activeId = activeAccount?.id
                ?.ifBlank { status?.activeAccountId.orEmpty() }
                ?: status?.activeAccountId.orEmpty()

            val unlimited = activeAccount?.unlimited == true
            val rawLimit = activeAccount?.limitBytes?.coerceAtLeast(0L)
            val rawUsed = activeAccount?.usedBytes?.coerceAtLeast(0L)
            val rawRemaining = activeAccount?.remainingBytes?.coerceAtLeast(0L)

            val limit = rawLimit ?: if (rawUsed != null && rawRemaining != null) {
                rawUsed + rawRemaining
            } else {
                0L
            }
            val used = rawUsed ?: if (rawRemaining != null && limit > 0L) {
                (limit - rawRemaining).coerceAtLeast(0L)
            } else {
                0L
            }
            val remaining = rawRemaining ?: if (limit > 0L) {
                (limit - used).coerceAtLeast(0L)
            } else {
                0L
            }
            val percent = if (unlimited || limit <= 0L) {
                0f
            } else {
                ((used.toDouble() / limit.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
            }

            return ArmanQuotaState(
                activeAccountId = activeId,
                activeEmailMasked = maskedEmail,
                usedBytes = used,
                limitBytes = limit,
                remainingBytes = remaining,
                percent = percent,
                resetDate = formatResetDate(activeAccount?.resetAt.orEmpty()),
                readyAccountCount = readyCount,
                unlimited = unlimited,
                hasActiveAccount = activeAccount != null || activeId.isNotBlank() || rawEmail.isNotBlank(),
                isLoading = isLoading,
                error = error,
            )
        }

        fun maskEmail(email: String): String {
            val trimmed = email.trim()
            if (trimmed.isEmpty()) return ""
            val atIndex = trimmed.indexOf('@')
            if (atIndex < 0) {
                return when {
                    trimmed.length <= 1 -> "*"
                    trimmed.length == 2 -> "${trimmed[0]}*"
                    else -> "${trimmed.take(2)}***"
                }
            }
            val local = trimmed.substring(0, atIndex)
            val domain = trimmed.substring(atIndex + 1)
            val maskedLocal = when {
                local.isEmpty() -> ""
                local.length == 1 -> "*"
                local.length == 2 -> "${local[0]}*"
                else -> "${local.take(2)}***"
            }
            return if (domain.isEmpty()) maskedLocal else "$maskedLocal@$domain"
        }

        internal fun formatResetDate(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val isoMatch = ISO_DATE_PREFIX.find(trimmed)
            if (isoMatch != null) {
                return isoMatch.groupValues[1]
            }
            if (UNIX_SECONDS.matches(trimmed)) {
                val value = trimmed.toLongOrNull() ?: return trimmed
                val millis = if (trimmed.length >= 12) value else value * 1000L
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                return fmt.format(Date(millis))
            }
            return trimmed
        }

        private fun findActiveAccount(
            status: ArmanStatus?,
            accounts: List<ArmanAccount>,
        ): ArmanAccount? {
            if (accounts.isEmpty()) return null
            accounts.firstOrNull { it.active }?.let { return it }
            val statusId = status?.activeAccountId.orEmpty()
            if (statusId.isNotBlank()) {
                accounts.firstOrNull { it.id == statusId }?.let { return it }
            }
            val statusEmail = status?.activeAccountEmail.orEmpty()
            if (statusEmail.isNotBlank()) {
                accounts.firstOrNull { it.email.equals(statusEmail, ignoreCase = true) }?.let { return it }
            }
            return accounts.firstOrNull { it.status.equals("active", ignoreCase = true) }
        }

        private fun countReadyAccounts(
            status: ArmanStatus?,
            accounts: List<ArmanAccount>,
        ): Int {
            if (accounts.isEmpty()) {
                return (status?.readyAccountCount ?: 0).coerceAtLeast(0)
            }
            return accounts.count { account ->
                account.enabled && (
                    account.active ||
                        account.status.equals("ready", ignoreCase = true) ||
                        account.status.equals("active", ignoreCase = true)
                    )
            }
        }
    }
}

internal interface ArmanQuotaSource {
    fun statusOrNull(): ArmanStatus?
    fun accounts(): List<ArmanAccount>
    fun refreshAccountQuota(id: String)
}

internal class ArmanApiQuotaSource(
    private val api: ArmanApi,
) : ArmanQuotaSource {
    override fun statusOrNull(): ArmanStatus? = runCatching { api.status() }.getOrNull()
    override fun accounts(): List<ArmanAccount> = api.accounts()
    override fun refreshAccountQuota(id: String) {
        api.refreshAccountQuota(id)
    }
}

internal class ArmanQuotaMonitor(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val refreshIntervalMs: Long = DEFAULT_REFRESH_INTERVAL_MS,
) {
    private val mutableState = MutableStateFlow(ArmanQuotaState())
    val state: StateFlow<ArmanQuotaState> = mutableState.asStateFlow()

    @Volatile private var activeSource: ArmanQuotaSource? = null
    private var periodicJob: Job? = null

    fun start(source: ArmanQuotaSource) {
        activeSource = source
        periodicJob?.cancel()
        periodicJob = scope.launch {
            while (isActive) {
                fetchOnce(source, forceServerRefresh = false, explicitAccountId = null)
                if (!isActive || refreshIntervalMs <= 0L) break
                delay(refreshIntervalMs)
            }
        }
    }

    fun stop() {
        periodicJob?.cancel()
        periodicJob = null
        activeSource = null
        mutableState.value = ArmanQuotaState()
    }

    fun refreshOnDemand(accountId: String? = null) {
        val source = activeSource ?: return
        scope.launch {
            fetchOnce(source, forceServerRefresh = true, explicitAccountId = accountId)
        }
    }

    suspend fun refreshNow(accountId: String? = null): ArmanQuotaState {
        val source = activeSource ?: return mutableState.value
        return fetchOnce(source, forceServerRefresh = true, explicitAccountId = accountId)
    }

    private suspend fun fetchOnce(
        source: ArmanQuotaSource,
        forceServerRefresh: Boolean,
        explicitAccountId: String?,
    ): ArmanQuotaState {
        mutableState.value = mutableState.value.copy(isLoading = true, error = "")
        return try {
            val next = withContext(ioDispatcher) {
                val initialAccounts = source.accounts()
                val status = source.statusOrNull()
                val targetId = explicitAccountId?.takeIf { it.isNotBlank() }
                    ?: mutableState.value.activeAccountId.takeIf { it.isNotBlank() }
                    ?: initialAccounts.firstOrNull { it.active }?.id
                    ?: status?.activeAccountId.orEmpty()

                val accounts = if (forceServerRefresh && targetId.isNotBlank()) {
                    source.refreshAccountQuota(targetId)
                    source.accounts()
                } else {
                    initialAccounts
                }
                ArmanQuotaState.from(status = status, accounts = accounts, isLoading = false, error = "")
            }
            mutableState.value = next
            next
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            val failed = mutableState.value.copy(
                isLoading = false,
                error = err.message ?: "Quota refresh failed",
            )
            mutableState.value = failed
            failed
        }
    }

    companion object {
        const val DEFAULT_REFRESH_INTERVAL_MS = 60_000L
    }
}
