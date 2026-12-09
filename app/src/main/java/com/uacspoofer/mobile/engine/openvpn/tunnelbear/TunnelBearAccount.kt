package com.uacspoofer.mobile.engine.openvpn.tunnelbear

import android.content.Context
import com.uacspoofer.mobile.engine.wireguard.SecretFile
import org.json.JSONObject

data class TunnelBearCredential(
    val username: String,
    val password: String,
) {
    /** Never print the credentials. */
    override fun toString(): String = "TunnelBearCredential(username=***, password=***)"

    fun toJson(): JSONObject = JSONObject()
        .put("username", username)
        .put("password", password)

    companion object {
        fun fromJson(o: JSONObject?): TunnelBearCredential? {
            if (o == null) return null
            val username = o.optString("username").trim()
            val password = o.optString("password")
            if (username.isEmpty() || password.isEmpty()) return null
            return TunnelBearCredential(username = username, password = password)
        }
    }
}

/**
 * The user's own TunnelBear OpenVPN credentials on this phone, stored encrypted at rest with
 * [SecretFile] (Android Keystore AES-GCM, outside backups). No default or shared account exists,
 * and credentials are never logged.
 */
object TunnelBearAccount {

    private const val FILE = "tunnelbear-account.bin"
    private const val ALIAS = "blackdey_tunnelbear_v1"
    private const val PREFS = "blackdey_tunnelbear_account"
    private const val KEY_PRESENT = "present"

    private fun file(context: Context) = SecretFile(context.applicationContext, FILE, ALIAS)
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** No Keystore, no lock: safe from the main thread. */
    fun hasAccount(context: Context): Boolean = prefs(context).getBoolean(KEY_PRESENT, false)

    @Synchronized
    fun credential(context: Context): TunnelBearCredential? = runCatching {
        file(context).read()?.let { TunnelBearCredential.fromJson(JSONObject(it)) }
    }.getOrNull()

    @Synchronized
    fun save(context: Context, credential: TunnelBearCredential) {
        val clean = TunnelBearCredential(credential.username.trim(), credential.password)
        require(clean.username.isNotEmpty()) { "TunnelBear username must not be empty" }
        require(clean.password.isNotEmpty()) { "TunnelBear password must not be empty" }
        file(context).write(clean.toJson().toString())
        prefs(context).edit().putBoolean(KEY_PRESENT, true).apply()
    }

    @Synchronized
    fun save(context: Context, username: String, password: String) {
        save(context, TunnelBearCredential(username, password))
    }

    @Synchronized
    fun forget(context: Context) {
        file(context).delete()
        prefs(context).edit().putBoolean(KEY_PRESENT, false).apply()
    }
}
