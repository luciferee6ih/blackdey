package com.uacspoofer.mobile.ui.tour

import com.uacspoofer.mobile.ui.shell.Route

/**
 * One stop of the guided tour.
 *
 * [tab] is the bottom tab that must be showing (0 VPN, 1 engines, 2 speed test, 3 guide,
 * 4 profile) and [route] the full-screen page opened over it, if any. [targets] are the
 * [tourTarget] ids to light up, first one found wins (so a restyled screen can add its own
 * mark without breaking the tour). [host] names the [tourScrollHost] list to scroll when the
 * target is off screen. A step whose target cannot be found is shown as a centred card, or
 * skipped when [skipIfMissing].
 */
data class TourStep(
    val key: String,
    val title: String,
    val body: String,
    val tab: Int,
    val route: Route? = null,
    val targets: List<String> = emptyList(),
    val host: String? = null,
    val skipIfMissing: Boolean = true,
    val channel: Boolean = false,
)

object TourIds {
    const val CONNECT = "home_connect"
    const val LOCATION = "home_location"
    const val SHORTCUTS = "home_shortcuts"
    const val SPEED = "home_speed"
    const val MAP = "home_map"
    fun nav(tab: Int) = "nav_$tab"
    /** Home cards are marked by their HomeCard name: home_location, home_map, ... */
    fun homeCard(name: String) = "home_" + name.lowercase()
    const val ENGINE_AUTO = "engines_auto"
    const val ENGINE_SETTINGS = "engines_settings"
    const val SERVERS_ADD = "servers_add"
    const val SPEED_TEST = "speedtest_start"
    const val GUIDE_WHY = "guide_why"
    const val PROFILE_PERSONALIZE = "profile_personalize"
    const val DESIGN_PICKER = "personalize_design"
    const val SETTINGS_GEAR = "settings_gear"
    const val PROFILE_SETTINGS = "profile_settings"
    const val ADDONS = "settings_addons"

    const val HOST_HOME = "home"
    const val HOST_ENGINES = "engines"
    const val HOST_SPEED = "speed"
    const val HOST_GUIDE = "guide"
    const val HOST_PROFILE = "profile"
    const val HOST_PERSONALIZE = "personalize"
    const val HOST_SETTINGS = "settings"
    const val HOST_SERVERS = "servers"
}

object TourSteps {
    /** Persian is the source text; English comes from assets/i18n/en.json through tr(). */
    val ALL: List<TourStep> = listOf(
        TourStep(
            "connect", "دکمه‌ی اتصال",
            "یک بار بزنید تا وصل شوید، دوباره بزنید تا قطع شود. وقتی سبز شد یعنی وصل هستید.",
            tab = 0, targets = listOf(TourIds.CONNECT), host = TourIds.HOST_HOME,
        ),
        TourStep(
            "location", "مکان و سرور",
            "اینجا می‌بینید از کدام کشور وصل می‌شوید. بزنید تا کشور یا سرور دیگری انتخاب کنید.",
            tab = 0, targets = listOf(TourIds.LOCATION), host = TourIds.HOST_HOME,
        ),
        TourStep(
            "shortcuts", "مکان هوشمند و اخیر",
            "«مکان هوشمند» سریع‌ترین سرور را خودش پیدا می‌کند. «مکان اخیر» همان جایی است که دفعه‌ی قبل وصل شدید.",
            tab = 0, targets = listOf(TourIds.SHORTCUTS), host = TourIds.HOST_HOME,
        ),
        TourStep(
            "speed", "سرعت دانلود و آپلود",
            "وقتی وصل هستید، سرعت همین لحظه اینجا دیده می‌شود.",
            tab = 0, targets = listOf(TourIds.SPEED), host = TourIds.HOST_HOME,
        ),
        TourStep(
            "map", "نقشه",
            "کشور و IP شما روی نقشه است. بعد از اتصال، کشور سرور روشن می‌شود.",
            tab = 0, targets = listOf(TourIds.MAP), host = TourIds.HOST_HOME,
        ),
        TourStep(
            "nav_engines", "بخش موتورها",
            "موتور یعنی راهی که بلک دی با آن از فیلتر رد می‌شود. همه‌ی موتورها اینجا هستند.",
            tab = 0, targets = listOf(TourIds.nav(1)),
        ),
        TourStep(
            "engine_auto", "Auto، بهترین انتخاب",
            "اگر مطمئن نیستید Auto را نگه دارید. خودش موتورها را یکی‌یکی امتحان می‌کند تا یکی وصل شود.",
            tab = 1, targets = listOf(TourIds.ENGINE_AUTO), host = TourIds.HOST_ENGINES,
        ),
        TourStep(
            "engine_settings", "تنظیمات موتور",
            "ترتیب و گزینه‌های Auto را از اینجا عوض کنید. هر موتور هم دکمه‌ی تنظیمات خودش را دارد.",
            tab = 1, targets = listOf(TourIds.ENGINE_SETTINGS), host = TourIds.HOST_ENGINES,
        ),
        TourStep(
            "servers", "سرورها و کانفیگ‌ها",
            "کانفیگ یا لینک اشتراک خودتان را با این دکمه اضافه کنید. با پینگ، سرورهای سریع‌تر را پیدا کنید.",
            tab = 0, route = Route.SERVERS, targets = listOf(TourIds.SERVERS_ADD), host = TourIds.HOST_SERVERS,
        ),
        TourStep(
            "nav_speed", "تست سرعت",
            "سرعت واقعی اینترنت را بسنجید، با وی‌پی‌ان یا بدون آن.",
            tab = 0, targets = listOf(TourIds.nav(2)),
        ),
        TourStep(
            "speed_test", "شروع تست",
            "این را بزنید تا سرعت دانلود، آپلود و پینگ اندازه گرفته شود.",
            tab = 2, targets = listOf(TourIds.SPEED_TEST), host = TourIds.HOST_SPEED,
        ),
        TourStep(
            "nav_guide", "راهنما",
            "هر سؤالی داشتید، جوابش ساده و قدم‌به‌قدم اینجاست.",
            tab = 2, targets = listOf(TourIds.nav(3)),
        ),
        TourStep(
            "guide_why", "چرا وصل نشد؟",
            "اگر وصل نشدید، این بخش می‌گوید چه شد و چه کار کنید.",
            tab = 3, targets = listOf(TourIds.GUIDE_WHY), host = TourIds.HOST_GUIDE,
        ),
        TourStep(
            "nav_profile", "پروفایل",
            "تنظیمات، شخصی‌سازی، ابزارها و پشتیبانی همه اینجا هستند.",
            tab = 3, targets = listOf(TourIds.nav(4)),
        ),
        TourStep(
            "personalize", "شخصی‌سازی",
            "ظاهر برنامه را به سلیقه‌ی خودتان درست کنید.",
            tab = 4, targets = listOf(TourIds.PROFILE_PERSONALIZE), host = TourIds.HOST_PROFILE,
        ),
        TourStep(
            "design", "طرح و پوسته",
            "طرح برنامه، رنگ، پوسته‌ی روشن یا تیره و زبان را از اینجا عوض کنید.",
            tab = 4, route = Route.PERSONALIZE, targets = listOf(TourIds.DESIGN_PICKER), host = TourIds.HOST_PERSONALIZE,
        ),
        TourStep(
            "settings", "تنظیمات",
            "اتصال، امنیت، باتری و ابزارهای بیشتر اینجاست. آموزش را هم از همین‌جا دوباره ببینید.",
            tab = 4, targets = listOf(TourIds.SETTINGS_GEAR, TourIds.PROFILE_SETTINGS), host = TourIds.HOST_PROFILE,
        ),
        TourStep(
            "addons", "افزونه‌ی موتورها",
            "بعضی موتورها جدا نصب می‌شوند. از اینجا دانلود و نصبشان کنید.",
            tab = 4, route = Route.SETTINGS, targets = listOf(TourIds.ADDONS), host = TourIds.HOST_SETTINGS,
        ),
        TourStep(
            "channel", "کانال تلگرام ما",
            "خبرها، نسخه‌های تازه و راهنمایی‌ها را در کانال ببینید. آماده‌اید؟ بزنید و وصل شوید!",
            tab = 0, skipIfMissing = false, channel = true,
        ),
    )
}

/** Where the tour card sits relative to the lit part. */
enum class CardSide { ABOVE, BELOW, CENTER }

/**
 * Pure placement of the tour card (kept out of Compose so it can be unit tested).
 * Returns the side and the card's top in px. [safeTop]/[safeBottom] bound the usable area,
 * [gap] is the space kept for the arrow between the card and the lit part.
 */
fun placeTourCard(
    target: androidx.compose.ui.geometry.Rect?,
    cardHeight: Float,
    safeTop: Float,
    safeBottom: Float,
    gap: Float,
): Pair<CardSide, Float> {
    val area = (safeBottom - safeTop).coerceAtLeast(cardHeight)
    if (target == null) return CardSide.CENTER to (safeTop + (area - cardHeight) / 2f)
    val spaceAbove = target.top - safeTop
    val spaceBelow = safeBottom - target.bottom
    val needed = cardHeight + gap
    val side = when {
        spaceBelow >= needed && (spaceBelow >= spaceAbove || spaceAbove < needed) -> CardSide.BELOW
        spaceAbove >= needed -> CardSide.ABOVE
        else -> if (spaceAbove > spaceBelow) CardSide.ABOVE else CardSide.BELOW
    }
    val raw = if (side == CardSide.BELOW) target.bottom + gap else target.top - gap - cardHeight
    val top = raw.coerceIn(safeTop, (safeBottom - cardHeight).coerceAtLeast(safeTop))
    return side to top
}

/**
 * How far to scroll a list so [target] sits fully inside the safe area with room for the card.
 * Positive scrolls the content up (shows what is below). 0 when nothing needs to move.
 */
fun tourScrollDelta(
    target: androidx.compose.ui.geometry.Rect,
    cardHeight: Float,
    safeTop: Float,
    safeBottom: Float,
    gap: Float,
    margin: Float,
): Float {
    val needed = cardHeight + gap
    val h = target.height
    val area = safeBottom - safeTop
    fun fits(top: Float): Boolean = top - safeTop >= needed || safeBottom - (top + h) >= needed
    var newTop = target.top
    if (newTop < safeTop + margin) newTop = safeTop + margin
    if (newTop + h > safeBottom - margin) newTop = maxOf(safeBottom - margin - h, safeTop + margin)
    if (!fits(newTop)) newTop = if (h + needed <= area) safeTop + needed else safeTop + margin
    return target.top - newTop
}
