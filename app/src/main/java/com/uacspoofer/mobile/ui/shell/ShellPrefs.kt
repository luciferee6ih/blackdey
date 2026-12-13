package com.uacspoofer.mobile.ui.shell

import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Skin(val fa: String) { SYSTEM("سیستم"), LIGHT("روشن"), DARK("تیره"), AMOLED("مشکی"), MONO("سیاه‌وسفید") }
enum class ButtonStyle(val fa: String) { SOFT("نرم"), RING("حلقه"), FILLED("توپر"), PLAIN("ساده") }
enum class AnimLevel(val fa: String) { FULL("کامل"), REDUCED("کم"), OFF("خاموش") }
/** Hero look behind the power button. */
enum class HeroStyle(val fa: String) { ARCS("سه کمان"), SOLID("یک‌رنگ"), MINIMAL("ساده"), IMAGE("عکس") }
/**
 * Logo of the start animation. It follows the app icon set: by default whichever launcher icon is
 * chosen, or one of them fixed, or a picture from the gallery. (The old shield / rocket / bird
 * values of earlier builds read as [FOLLOW_APP].)
 */
enum class LogoChoice(val fa: String, val icon: AppIcon?) {
    FOLLOW_APP("همان آیکون", null),
    TULIP("لاله", AppIcon.DEFAULT),
    SIMORGH_SHIELD("سپر بلک‌دی", AppIcon.SHIELD),
    SIMORGH_POWER("دکمهٔ بلک‌دی", AppIcon.POWER),
    SIMORGH_PRISM("بلک‌دی هندسی", AppIcon.PRISM),
    SIMORGH_NEON("نئون", AppIcon.NEON),
    SIMORGH_NIGHT("شب پرستاره", AppIcon.NIGHT),
    CUSTOM("سفارشی", null),
    ;

    /** The launcher icon this logo draws; [CUSTOM] falls back to it when no picture is saved. */
    fun iconFor(appIcon: AppIcon): AppIcon = icon ?: appIcon
}
/**
 * The two app designs: «طراحی ۱» (the default Blackdey UI) and «طراحی ۲», the old app's layout (dome and
 * power ring, floating glass tab bar, engine cubes). Older saved values (Aurora, Liquid Glass) read
 * as the default.
 */
enum class UiDesign(val fa: String) { BLACKDEY("طراحی ۱"), CLASSIC("طراحی ۲") }

/**
 * Launcher icon. Each one is an activity-alias in the manifest; only the chosen alias is enabled.
 * The artwork is a placeholder (the current Blackdey icon in three treatments) until the final
 * images are supplied.
 */
enum class AppIcon(val fa: String, val alias: String) {
    /** The red tulip, unchanged. */
    DEFAULT("لاله", ".ui.LauncherDefault"),
    SHIELD("سپر بلک‌دی", ".ui.LauncherIcon1"),
    POWER("دکمهٔ بلک‌دی", ".ui.LauncherIcon2"),
    PRISM("بلک‌دی هندسی", ".ui.LauncherIcon3"),
    NEON("نئون", ".ui.LauncherIcon4"),
    NIGHT("شب پرستاره", ".ui.LauncherIcon5"),
    ;

    companion object {
        /**
         * Aliases older builds shipped (placeholder art). Kept in the manifest, showing the
         * default icon, so a phone that had one enabled never ends up without a launcher entry;
         * the switcher turns them off on the next pick.
         */
        val LEGACY_ALIASES = listOf(".ui.LauncherMidnight", ".ui.LauncherMono")
    }
}
/** Bottom bar of design 1: flat or frosted. (The liquid-glass pill was removed for now; a saved value reads as frosted.) */
enum class GlassStyle(val fa: String) { OFF("ساده"), SOFT("مات") }
/** Home cards in their default order. The small ones pair up two to a row (see homeRows). */
enum class HomeCard(val fa: String) {
    LOCATION("مکان انتخابی"), SHORTCUTS("مکان هوشمند و اخیر"), MAP("نقشه"), SPEED("دانلود و آپلود"),
    TIME("زمان محافظت"), USAGE("مصرف داده"), AUTOCONNECT("اتصال خودکار"), ENGINE("موتور اتصال"),
}

@Immutable
data class ShellPrefs(
    val skin: Skin = Skin.LIGHT,
    val accent: Long = DEFAULT_ACCENT,
    val glass: Float = 0.6f,
    val radius: Int = 14,
    val textStep: Int = 1,
    val compact: Boolean = false,
    val button: ButtonStyle = ButtonStyle.SOFT,
    val anim: AnimLevel = AnimLevel.FULL,
    val hero: HeroStyle = HeroStyle.ARCS,
    val logo: LogoChoice = LogoChoice.FOLLOW_APP,
    val glassStyle: GlassStyle = GlassStyle.OFF,
    val design: UiDesign = UiDesign.BLACKDEY,
    /** Map pan/pulse. Still capped by the power mode (SAVER: pan only, ULTRA: static). */
    val mapAnim: Boolean = true,
    val cards: List<HomeCard> = HomeCard.entries.toList(),
    val hidden: Set<HomeCard> = DEFAULT_HIDDEN,
    val appIcon: AppIcon = AppIcon.DEFAULT,
) {
    val textScale: Float get() = TEXT_SCALES[textStep.coerceIn(0, 3)]

    companion object {
        /** Blackdey green; the dark theme uses its bright variant. */
        const val DEFAULT_ACCENT = 0xFF1F7A5C
        /**
         * Frost of the bottom bars. The glass-intensity slider is gone for now (the glass design
         * was dropped); a stored value is kept but not read, so an old 0% cannot leave design 2's
         * floating bar unfrosted.
         */
        const val DEFAULT_GLASS = 0.6f
        /** The 1.0.2 default; stored prefs with it move to the new default. */
        const val OLD_DEFAULT_ACCENT = 0xFF3ED6B0
        val DEFAULT_HIDDEN = emptySet<HomeCard>()
        val ACCENTS = listOf(DEFAULT_ACCENT, 0xFF4F8DF7, 0xFF8B6CF6, 0xFFF0588A, 0xFFF98D3A, 0xFFF2C14E, 0xFF3CC6E8, 0xFF9CCB5A)
        val TEXT_SCALES = listOf(0.92f, 1f, 1.08f, 1.16f)
    }
}

class ShellPrefsStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("simorgh_shell_v1", Context.MODE_PRIVATE)
    private val lowRam = runCatching {
        context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true ||
            (context.getSystemService(ActivityManager::class.java)?.memoryClass ?: 256) <= 192
    }.getOrDefault(false)
    private val mutable = MutableStateFlow(read())
    val prefsFlow: StateFlow<ShellPrefs> = mutable.asStateFlow()

    fun snapshot() = mutable.value

    /**
     * Applies at once in memory (the UI reads the flow), persists on a background thread.
     * Rapid changes (slider drags) coalesce into one write of the latest value.
     */
    @Synchronized
    fun update(transform: (ShellPrefs) -> ShellPrefs) {
        val next = transform(mutable.value)
        if (next == mutable.value) return
        mutable.value = next
        if (writePending.compareAndSet(false, true)) {
            writer.execute {
                writePending.set(false)
                persist(mutable.value)
            }
        }
    }

    private val writePending = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun persist(next: ShellPrefs) {
        prefs.edit()
            .putString(KEY_SKIN, next.skin.name)
            .putLong("accent", next.accent)
            .putFloat("glass", next.glass)
            .putInt(KEY_RADIUS, next.radius)
            .putInt("text", next.textStep)
            .putBoolean("compact", next.compact)
            .putString("button", next.button.name)
            .putString("anim", next.anim.name)
            .putString(KEY_HERO, next.hero.name)
            .putString(KEY_LOGO, next.logo.name)
            .putString(KEY_GLASS_STYLE, next.glassStyle.name)
            .putString("ui_design", next.design.name)
            .putBoolean(KEY_MAP_ANIM, next.mapAnim)
            .putString(KEY_CARDS, next.cards.joinToString(",") { it.name })
            .putString(KEY_HIDDEN, next.hidden.joinToString(",") { it.name })
            .putString(KEY_APP_ICON, next.appIcon.name)
            .apply()
    }

    /**
     * Back to the default look. The design, the app icon and the language are choices, not looks,
     * so they stay as they are (the icon change would also need the app to restart its launcher entry).
     */
    fun reset() = update { ShellPrefs(anim = if (lowRam) AnimLevel.REDUCED else AnimLevel.FULL, design = it.design, appIcon = it.appIcon, logo = it.logo) }

    private fun read(): ShellPrefs = runCatching {
        val cards = prefs.getString(KEY_CARDS, null)?.split(',')?.mapNotNull { n -> HomeCard.entries.firstOrNull { it.name == n } }
            ?.let { (it + HomeCard.entries).distinct() } ?: HomeCard.entries.toList()
        ShellPrefs(
            skin = enumOr(prefs.getString(KEY_SKIN, null), Skin.LIGHT),
            accent = prefs.getLong("accent", ShellPrefs.DEFAULT_ACCENT).let { if (it == ShellPrefs.OLD_DEFAULT_ACCENT) ShellPrefs.DEFAULT_ACCENT else it },
            glass = prefs.getFloat("glass", 0.6f).coerceIn(0f, 1f),
            radius = prefs.getInt(KEY_RADIUS, 14).coerceIn(0, 28),
            textStep = prefs.getInt("text", 1).coerceIn(0, 3),
            compact = prefs.getBoolean("compact", false),
            button = enumOr(prefs.getString("button", null), ButtonStyle.SOFT),
            anim = enumOr(prefs.getString("anim", null), if (lowRam) AnimLevel.REDUCED else AnimLevel.FULL),
            hero = enumOr(prefs.getString(KEY_HERO, null), HeroStyle.ARCS),
            logo = enumOr(prefs.getString(KEY_LOGO, null), LogoChoice.FOLLOW_APP),
            glassStyle = prefs.getString(KEY_GLASS_STYLE, null).let { if (it == "LIQUID") GlassStyle.SOFT else enumOr(it, GlassStyle.OFF) },
            design = enumOr(prefs.getString("ui_design", null), UiDesign.BLACKDEY),
            mapAnim = prefs.getBoolean(KEY_MAP_ANIM, true),
            cards = cards,
            hidden = prefs.getString(KEY_HIDDEN, null)?.split(',')?.mapNotNull { n -> HomeCard.entries.firstOrNull { it.name == n } }?.toSet()
                ?: ShellPrefs.DEFAULT_HIDDEN,
            // The launcher-icon picker was removed: the launcher always shows the default icon,
            // so a logo that follows the app icon follows the default one.
            appIcon = AppIcon.DEFAULT,
        )
    }.getOrDefault(ShellPrefs())

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default

    /** The palette button on home: light <-> dark (system/amoled/mono count as dark). */
    fun toggleTheme() = update { it.copy(skin = if (isLight(it.skin)) Skin.DARK else Skin.LIGHT) }

    private fun isLight(skin: Skin): Boolean = skin == Skin.LIGHT

    companion object {
        // 1.1 layout keys: the old skin/cards/radius defaults do not carry over.
        private const val KEY_SKIN = "skin2"
        private const val KEY_CARDS = "cards2"
        private const val KEY_HIDDEN = "hidden2"
        private const val KEY_RADIUS = "radius2"
        private const val KEY_HERO = "hero"
        private const val KEY_LOGO = "logo"
        private const val KEY_GLASS_STYLE = "glass_style"
        private const val KEY_MAP_ANIM = "map_anim"
        private const val KEY_APP_ICON = "app_icon"
        private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "shell-prefs").apply { isDaemon = true } }
        @Volatile private var instance: ShellPrefsStore? = null
        fun get(context: Context): ShellPrefsStore = instance ?: synchronized(this) {
            instance ?: ShellPrefsStore(context.applicationContext).also { instance = it }
        }
    }
}
