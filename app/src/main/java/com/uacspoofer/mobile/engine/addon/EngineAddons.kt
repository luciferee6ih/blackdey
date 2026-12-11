package com.uacspoofer.mobile.engine.addon

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.uacspoofer.mobile.engine.EngineMode
import java.io.File

/**
 * One engine add-on: a tiny APK with no code that only carries `lib/<abi>/<lib>`. The main app
 * runs the binary from the add-on's own native library folder, so heavy engines stay out of the
 * base APK. Its package is `<applicationId>.addon.<id>` and it must be signed with the app's key.
 */
data class EngineAddon(
    val id: String,
    val lib: String,
    val title: String,
    val summaryFa: String,
    /** Rough download size, shown before the real file size is known. */
    val approxMb: Int,
    val modes: Set<EngineMode> = emptySet(),
    /** False for an add-on CI does not publish yet: the resolver knows it, the list hides it. */
    val listed: Boolean = true,
)

object EngineAddons {
    val all: List<EngineAddon> = listOf(
        EngineAddon("lantern", "liblantern.so", "Lantern", "موتور Lantern (lantern-box)", 25, setOf(EngineMode.LANTERN)),
        EngineAddon("foxybox", "libfoxybox.so", "sing-box (Firefox VPN · Hysteria2/TUIC)", "هستهٔ sing-box برای Firefox VPN و Hysteria2 / TUIC", 13, setOf(EngineMode.FOXY_FIREFOX, EngineMode.DONATED_QUIC)),
        EngineAddon("openrung", "libopenrung_proxy.so", "OpenRung", "موتور OpenRung", 11, setOf(EngineMode.OPENRUNG)),
        EngineAddon("geph", "libgeph.so", "Geph", "موتور Geph", 7, setOf(EngineMode.GEPH)),
        EngineAddon("snowflake", "libsnowflake.so", "Tor Snowflake", "کلاینت Snowflake برای Tor", 6, setOf(EngineMode.SNOWFLAKE)),
        EngineAddon("unbounded", "libunbounded.so", "Lantern Unbounded", "موتور Lantern Unbounded", 5, setOf(EngineMode.UNBOUNDED)),
        EngineAddon("openvpn", "libopenvpn.so", "OpenVPN", "موتور OpenVPN", 3, setOf(EngineMode.OPENVPN)),
        EngineAddon("sstp", "libsstp_proxy.so", "SSTP Proxy", "موتور SSTP", 3, setOf(EngineMode.SSTP)),
        EngineAddon("fluxcore", "libfluxcore.so", "Fluxcore", "موتور Fluxcore", 3, setOf(EngineMode.FLUXCORE)),
        EngineAddon("dnstt", "libdnstt.so", "DNS Tunnel", "کلاینت تونل DNS", 3, setOf(EngineMode.DNSTT)),
        EngineAddon("opera", "libopera_proxy.so", "Opera Proxy", "موتور Opera Proxy", 3, setOf(EngineMode.OPERA)),
        EngineAddon("nulldpi", "libnulldpi.so", "NullDPI", "کمکی NullDPI برای DIRECT UAC", 3),
        EngineAddon("outline", "liboutline.so", "Outline", "موتور Outline", 3, setOf(EngineMode.OUTLINE)),
        EngineAddon("amnezia", "libamnezia.so", "Amnezia", "موتور Amnezia", 3, setOf(EngineMode.AMNEZIA)),
        EngineAddon("proxyharvest", "libproxyharvest.so", "ProxyHarvest", "ابزار جمع‌آوری پراکسی", 3),
        EngineAddon("v2box", "libv2box.so", "V2 · sing-box", "هستهٔ sing-box موتور V2 (لازم)", 16, setOf(EngineMode.V2)),
        EngineAddon("v2meta", "libv2meta.so", "V2 · mihomo", "هستهٔ mihomo موتور V2 برای Mieru، SSR، Snell و VLESS XHTTP (اختیاری)", 18),
        EngineAddon("v2juicity", "libv2juicity.so", "V2 · Juicity", "کلاینت Juicity موتور V2 (اختیاری)", 5),
        EngineAddon("urnetwork", "liburnetwork.so", "URnetwork", "موتور URnetwork", 12, setOf(EngineMode.URNETWORK, EngineMode.DIRECT_URNETWORK)),
        EngineAddon("arman", "libarman.so", "Arman", "هستهٔ Arman", 3, listed = false),
    )

    val listed: List<EngineAddon> get() = all.filter { it.listed }

    fun byId(id: String): EngineAddon? = all.firstOrNull { it.id == id }

    fun forLib(libName: String): EngineAddon? = all.firstOrNull { it.lib == libName }

    /** The add-ons an engine needs before it can run (empty for engines in the base APK). */
    fun forMode(mode: EngineMode?): List<EngineAddon> = if (mode == null) emptyList() else all.filter { mode in it.modes }

    fun packageName(context: Context, addon: EngineAddon): String = "${context.packageName}$PACKAGE_INFIX${addon.id}"

    /** The add-on ABI that matches how this app runs (its own native folder), else the device's first. */
    fun abi(context: Context): String {
        val dir = context.applicationInfo.nativeLibraryDir.orEmpty()
        return when {
            dir.endsWith("/arm64") -> "arm64-v8a"
            dir.endsWith("/arm") -> "armeabi-v7a"
            dir.endsWith("/x86_64") -> "x86_64"
            dir.endsWith("/x86") -> "x86"
            else -> Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "armeabi-v7a" } ?: "arm64-v8a"
        }
    }

    fun fileName(addon: EngineAddon, abi: String): String = "blackdey-addon-${addon.id}-$abi.apk"

    const val PACKAGE_INFIX = ".addon."
}

/** Where an exec'd engine binary lives: in the app itself, or in its signed add-on. */
object NativeBins {
    /**
     * [libName] in this app's own native folder first, then in the installed add-on for it, and
     * only when that add-on is signed with this app's key. Null when neither has it.
     */
    fun find(context: Context, libName: String): File? {
        val app = context.applicationContext ?: context
        own(app, libName)?.let { return it }
        val addon = EngineAddons.forLib(libName) ?: return null
        return fromAddon(app, addon)
    }

    fun own(context: Context, libName: String): File? =
        File(context.applicationInfo.nativeLibraryDir.orEmpty(), libName).takeIf { it.isFile && it.length() > 0L }

    fun isBundledInApp(context: Context, libName: String): Boolean = own(context.applicationContext ?: context, libName) != null

    /** The binary from [addon]'s package, when that package is installed and trusted. */
    fun fromAddon(context: Context, addon: EngineAddon): File? {
        val info = trustedAddonInfo(context, addon) ?: return null
        return File(info.nativeLibraryDir.orEmpty(), addon.lib).takeIf { it.isFile && it.length() > 0L }
    }

    /** Whether everything [addon] provides is present (bundled or from a trusted add-on). */
    fun isAvailable(context: Context, addon: EngineAddon): Boolean = find(context, addon.lib) != null

    /** Whether the add-on package is installed at all (trusted or not). */
    fun isInstalled(context: Context, addon: EngineAddon): Boolean = runCatching {
        context.packageManager.getApplicationInfo(EngineAddons.packageName(context, addon), 0)
        true
    }.getOrDefault(false)

    /** Installed but signed with another key: the app refuses to run it. */
    fun isUntrusted(context: Context, addon: EngineAddon): Boolean =
        isInstalled(context, addon) && trustedAddonInfo(context, addon) == null

    private fun trustedAddonInfo(context: Context, addon: EngineAddon): ApplicationInfo? {
        val pm = context.packageManager
        val pkg = EngineAddons.packageName(context, addon)
        val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return null
        if (!info.enabled) return null
        val match = runCatching { pm.checkSignatures(context.packageName, pkg) }.getOrDefault(PackageManager.SIGNATURE_NO_MATCH)
        return info.takeIf { match == PackageManager.SIGNATURE_MATCH }
    }

    /** The user-facing reason an engine cannot start without its add-on. */
    fun missingMessage(libName: String): String {
        val addon = EngineAddons.forLib(libName)
        return if (addon == null) "$libName is not bundled in this build" else missingMessage(addon)
    }

    fun missingMessage(addon: EngineAddon): String =
        "افزونهٔ موتور «${addon.title}» نصب نیست. از تنظیمات › افزونه موتورها نصبش کنید."
}

/** Thrown when an engine binary is neither bundled nor provided by a trusted add-on. */
class EngineAddonMissingException(val libName: String) : IllegalStateException(NativeBins.missingMessage(libName))
