package com.uacspoofer.mobile.ui.shell

import com.uacspoofer.mobile.ui.tour.TourIds
import com.uacspoofer.mobile.ui.tour.tourScrollHost
import com.uacspoofer.mobile.ui.tour.tourTarget
import com.uacspoofer.mobile.engine.EngineMode
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** One guide topic: a question and its answer, optionally with a page to open. */
internal data class GuideItem(val q: String, val a: String, val action: Pair<String, Route>? = null)

internal data class GuideSection(val key: String, val title: String, val intro: String, val items: List<GuideItem>)

internal val GUIDE: List<GuideSection> = listOf(
    GuideSection(
        "start", "شروع سریع", "سه قدم تا اتصال امن.",
        listOf(
            GuideItem("۱. دکمه‌ی اتصال را بزنید", "در صفحه‌ی VPN دکمه‌ی بزرگ وسط را لمس کنید. بار اول اندروید اجازه‌ی ساخت وی‌پی‌ان را می‌پرسد؛ «تأیید» را بزنید. وقتی دایره سبز شد و «محافظت شده» نوشته شد، وصل هستید."),
            GuideItem("۲. مکان را انتخاب کنید", "کارت «مکان» زیر دکمه را لمس کنید. «مکان هوشمند» سریع‌ترین سرور اندازه‌گیری‌شده را برمی‌دارد. با ستاره، کشورهای دلخواه را در «علاقه‌مندی‌ها» نگه دارید."),
            GuideItem("۳. اگر وصل نشد", "موتور را روی Auto بگذارید تا بلک دی خودش موتورها را امتحان کند. اگر کانفیگ خودتان را دارید، از «سرورها و کانفیگ‌ها» آن را اضافه کنید.", "تنظیمات Auto" to Route.AUTO_SETTINGS),
        ),
    ),
    GuideSection(
        "engines", "موتورها", "هر موتور راه متفاوتی برای عبور از فیلتر است.",
        listOf(
            GuideItem("کدام موتور را انتخاب کنم؟", "اگر مطمئن نیستید Auto را روشن بگذارید. Auto موتورها را به ترتیبی که در تنظیمات Auto چیده‌اید امتحان می‌کند و موتوری که روی هر شبکه وصل شده را برای دفعه‌ی بعد به خاطر می‌سپارد.", "تنظیمات Auto" to Route.AUTO_SETTINGS),
            GuideItem("Xray", "با کانفیگ‌ها و لینک اشتراک خودتان کار می‌کند (VLESS، VMess، Trojan، Reality). معمولاً سریع‌ترین گزینه است.", "تنظیمات Xray" to Route.XRAY_SETTINGS),
            GuideItem("WARP UAC (Cloudflare WARP و Psiphon)", "بدون نیاز به کانفیگ. WARP تونل WireGuard/MASQUE کلودفلر است و Psiphon شبکه‌ی مقاوم Psiphon. «Psiphon + WARP» دو لایه است: کندتر اما در فیلترینگ سنگین پایدارتر. «WARP داخل WARP» در تنظیمات WARP یک تونل WireGuard دوم را از داخل تونل اول می‌سازد: کندتر، ولی وقتی WARP ساده بسته است گاهی وصل می‌شود.", "تنظیمات WARP و Psiphon" to Route.POW_SETTINGS),
            GuideItem("Firefox VPN", "با حساب فایرفاکس خودتان وارد می‌شوید (هیچ حساب مشترکی در برنامه نیست). بعد از ورود، کشورهای موزیلا با پینگ واقعی در فهرست مکان‌ها می‌آیند.", "Firefox VPN" to Route.FIREFOX),
            GuideItem("Tor + WebTunnel", "مسیر چندلایه‌ی Tor از روی پل‌های WebTunnel. بیشترین ناشناسی را دارد ولی کندتر است؛ کشور خروجی را می‌شود انتخاب کرد.", "تنظیمات Tor" to Route.TOR_SETTINGS),
            GuideItem("Windscribe", "با حساب رایگان Windscribe خودتان (۱۰ گیگ در ماه) با نام کاربری و رمز داخل برنامه وارد شوید؛ مکان‌های رایگان خودکار اضافه می‌شوند. ضد سانسور ایران (Junk Packets) اختیاری است و پیش‌فرض خاموش.", "Windscribe" to Route.WIREGUARD),
            GuideItem("Geph", "بدون ایمیل، رمز یا فایل: بار اول برنامه خودش یک حساب رایگان و ناشناس Geph می‌سازد (حدود یک دقیقه) و کد حساب را رمزگذاری‌شده روی گوشی نگه می‌دارد. اگر حساب Geph دارید، می‌توانید با کد حساب وارد شوید. حساب رایگان فقط کشورهای رایگان را دارد و سرعتش محدود است. «خودکار» کشوری را انتخاب می‌کند که پینگ اندازه‌گیری‌شده‌اش کمتر است؛ سایت‌های ایرانی (.ir) اگر «سایت‌های ایرانی مستقیم» روشن باشد از تونل رد نمی‌شوند.", "Geph" to Route.GEPH),
            GuideItem("Amnezia", "بدون وارد کردن چیزی با سرورهای داخلی برنامه وصل می‌شود. کانفیگ AmneziaWG خودتان (فایل .conf، zip، تصویر QR، لینک wireguard:// یا کلید vpn:// برنامهٔ Amnezia) را هم می‌توانید اضافه کنید که همیشه اول امتحان می‌شود. در حالت خودکار بهترین کانفیگ اول امتحان می‌شود و اگر خروجی ایران بود، کانفیگ بعدی.", "Amnezia" to Route.AMNEZIA),
            GuideItem("Outline", "بدون وارد کردن چیزی با سرورهای داخلی برنامه (فهرست عمومی Shadowmere) وصل می‌شود؛ وقتی وصل هستید، این فهرست هر نیم ساعت از داخل تونل تازه می‌شود. کلید دسترسی Outline خودتان (کلید ss:// یا کلید پویای ssconf://، تصویر QR یا فایل .txt / .json) را هم می‌توانید اضافه کنید که همیشه اول امتحان می‌شود؛ کلید پویا پیش از هر اتصال دوباره خوانده می‌شود. در حالت خودکار بهترین کلید اول امتحان می‌شود و اگر خروجی ایران بود، کلید بعدی.", "Outline" to Route.OUTLINE),
            GuideItem("OpenVPN", "بدون وارد کردن هیچ فایلی با سرورهای داوطلب VPN Gate (پروژهٔ دانشگاهی، فهرست عمومی) وصل می‌شود؛ فهرست هر چند ساعت یک بار تازه می‌شود. پروفایل .ovpn خودتان (با گواهی‌های داخل فایل، بدون tls-auth/tls-crypt) را هم می‌توانید اضافه کنید که همیشه اول امتحان می‌شود. در حالت خودکار تا شش سرور امتحان می‌شود و اگر خروجی ایران بود، سرور بعدی.", "OpenVPN" to Route.OPENVPN),
            GuideItem("WARP → Psiphon", "زنجیرهٔ دولایه: اول WARP (همان اتصال WARP UAC، MASQUE روی HTTP/2) وصل می‌شود و Psiphon همهٔ اتصال‌هایش را از داخل آن می‌زند و کشور خروجی را انتخاب می‌کند؛ پس خروجی شما Psiphon است، نه WARP که گاهی ایران نشان داده می‌شود. بعد از اتصال کشور خروجی بررسی می‌شود و اگر ایران بود، روش بعدی Psiphon امتحان می‌شود.", "WARP → Psiphon" to Route.CHAIN_WARP_PSIPHON),
            GuideItem("DIRECT → Tor", "زنجیره: DIRECT UAC (بدون سرور، شکل‌دادن به دست‌دادن TLS) اتصال پل‌های WebTunnel شبکهٔ Tor را حمل می‌کند. پل‌ها همان پل‌های موتور Tor هستند. اگر خروجی ایران بود، دستهٔ بعدی پل‌ها امتحان می‌شود. کند است ولی بیشترین ناشناسی را دارد.", "DIRECT → Tor" to Route.CHAIN_DIRECT_TOR),
            GuideItem("DIRECT → Psiphon", "زنجیره: DIRECT UAC اتصال Psiphon را حمل می‌کند؛ اول Psiphon از راه CDN (fronted meek)، بعد روش‌های مستقیم. Psiphon کشور خروجی را انتخاب می‌کند و اگر ایران بود، روش بعدی امتحان می‌شود.", "DIRECT → Psiphon" to Route.CHAIN_DIRECT_PSIPHON),
            GuideItem(EngineMode.DNSTT.label, "آخرین راه، برای وقتی که فقط DNS باز است: داده‌ها داخل پرس‌وجوهای DNS به یک سرور dnstt می‌رود و بسیار کند است. دامنهٔ سرور و کلید عمومی آن را از کسی بگیرید که سرور را راه انداخته؛ در برنامه هیچ سروری از پیش نیست. Resolver اختیاری است و اگر خالی بماند DNS خود گوشی به کار می‌رود.", EngineMode.DNSTT.label to Route.DNSTT),
            GuideItem(EngineMode.DONATED_QUIC.label, "سرورهای Hysteria2 و TUIC (روی UDP/QUIC) که دیگران اهدا کرده‌اند، روی هستهٔ sing-box داخل برنامه. هشدار: گردانندهٔ هر سرور می‌تواند ببیند به چه سایت‌هایی وصل می‌شوید؛ برای کارهای حساس استفاده نکنید. تا هشدار را نپذیرید وصل نمی‌شود. منبع‌های اهدایی فقط پس از تأیید گردانندهٔ برنامه اضافه می‌شوند؛ لینک hysteria2:// یا tuic:// خودتان را هم می‌توانید وارد کنید.", EngineMode.DONATED_QUIC.label to Route.DONATED_QUIC),
            GuideItem(EngineMode.UNBOUNDED.label, "Lantern Unbounded: اتصال از راه داوطلبانی که با WebRTC اینترنت خود را به اشتراک می‌گذارند. نشانی سرور هماهنگ‌کننده، صفحهٔ داوطلبان و سرور خروجی (SOCKS5) را کسی می‌دهد که این شبکه را راه انداخته؛ در برنامه هیچ نشانی از پیش نیست.", EngineMode.UNBOUNDED.label to Route.UNBOUNDED),
            GuideItem(EngineMode.LANTERN.label, "روی هستهٔ lantern-box: کانفیگ JSON (lantern-box یا sing-box) را که گردانندهٔ یک سرور به شما داده وارد کنید؛ هر خروجی آن جدا امتحان می‌شود. شبکهٔ خود Lantern با حساب و برنامهٔ خود Lantern کار می‌کند و این برنامه به آن دسترسی ندارد.", EngineMode.LANTERN.label to Route.LANTERN),
            GuideItem(EngineMode.SNOWFLAKE.label, "Tor از راه Snowflake: به‌جای پل ثابت، اتصال Tor از پراکسی‌های داوطلب WebRTC می‌گذرد که مدام عوض می‌شوند و بستنشان سخت است. کند است ولی ناشناسی Tor را دارد. بعد از اتصال کشور خروجی بررسی می‌شود.", EngineMode.SNOWFLAKE.label to Route.SNOWFLAKE),
            GuideItem("DIRECT UAC", "بدون سرور: فقط بسته‌ها طوری فرستاده می‌شوند که فیلتر (DPI) آن‌ها را نشناسد. IP شما عوض نمی‌شود.", "تنظیمات DIRECT UAC" to Route.DIRECT_SETTINGS),
        ),
    ),
    GuideSection(
        "configs", "کانفیگ و اشتراک", "افزودن، به‌روزرسانی و اشتراک‌گذاری.",
        listOf(
            GuideItem("افزودن کانفیگ", "در «سرورها و کانفیگ‌ها» دکمه‌ی + را بزنید و یکی را انتخاب کنید: از کلیپ‌بورد، از فایل، از تصویر QR، یا چسباندن لینک اشتراک.", "سرورها و کانفیگ‌ها" to Route.SERVERS),
            GuideItem("لینک اشتراک (Subscription)", "لینکی که با http یا https شروع می‌شود و چند کانفیگ را با هم می‌آورد. بلک دی آن را ذخیره می‌کند و با «به‌روزرسانی» کانفیگ‌های تازه را می‌گیرد. اگر سرور حجم و تاریخ انقضا را بفرستد، کنار اشتراک نشان داده می‌شود."),
            GuideItem("اشتراک‌گذاری با دیگران", "هر کانفیگ یا لینک اشتراک را می‌شود کپی کرد، به‌صورت QR نشان داد یا با برنامه‌های دیگر فرستاد.", "اشتراک‌گذاری" to Route.SHARE),
        ),
    ),
    GuideSection(
        "why", "چرا وصل نشد؟", "دلیل‌های رایج، به زبان ساده.",
        listOf(
            GuideItem("اینترنت خود گوشی قطع است", "اول بدون وی‌پی‌ان یک سایت ایرانی را باز کنید. اگر باز نشد، مشکل از اینترنت است نه برنامه. روی نقشه «پینگ اینترنت» را بزنید؛ اگر عددی نیامد، شبکه را عوض کنید."),
            GuideItem("این موتور روی شبکه‌ی شما بسته است", "هر اپراتور چیزهای متفاوتی را می‌بندد. موتور را روی Auto بگذارید تا بعدی را خودش امتحان کند، یا یک موتور دیگر را دستی انتخاب کنید.", "تنظیمات Auto" to Route.AUTO_SETTINGS),
            GuideItem("کانفیگ شما از کار افتاده", "کانفیگ‌ها تاریخ و حجم دارند. در «سرورها» پینگ بگیرید؛ اگر همه ناموفق بودند، اشتراک را به‌روز کنید یا کانفیگ تازه بگیرید.", "سرورها و کانفیگ‌ها" to Route.SERVERS),
            GuideItem("وصل شد ولی سایت‌ها باز نمی‌شوند", "یعنی تونل ساخته شده ولی خروجی جواب نمی‌دهد. یک بار قطع و وصل کنید یا کشور دیگری انتخاب کنید. اگر پینگ روی نقشه «ناموفق» است، سرور خروجی مشکل دارد."),
            GuideItem("ساعت گوشی درست نیست", "اگر ساعت و تاریخ گوشی غلط باشد، اتصال امن ساخته نمی‌شود. در تنظیمات گوشی «ساعت خودکار» را روشن کنید."),
            GuideItem("یک وی‌پی‌ان دیگر روشن است", "دو وی‌پی‌ان با هم کار نمی‌کنند. برنامه‌ی دیگر را کامل ببندید و دوباره امتحان کنید."),
            GuideItem("اندروید برنامه را بست", "اگر با خاموش شدن صفحه قطع می‌شود، بلک دی را از بهینه‌سازی باتری خارج کنید.", "باتری و مصرف" to Route.BATTERY),
            GuideItem("هیچ‌کدام نبود", "از «گزارش مشکل» فایل لاگ را بفرستید تا دقیق بررسی شود.", "گزارش مشکل" to Route.REPORT),
        ),
    ),
    GuideSection(
        "trouble", "حل مشکل", "رایج‌ترین مشکل‌ها و راه حل‌شان.",
        listOf(
            GuideItem("وصل نمی‌شود", "۱) Auto را روشن کنید. ۲) اگر کانفیگ دارید، در «سرورها» پینگ همه را بگیرید و سریع‌ترین را انتخاب کنید. ۳) شبکه را عوض کنید (وای‌فای ↔ موبایل). ۴) اگر باز هم نشد، از «گزارش مشکل» فایل لاگ را بفرستید.", "گزارش مشکل" to Route.REPORT),
            GuideItem("با خاموش شدن صفحه قطع می‌شود", "اندروید برنامه را برای صرفه‌جویی می‌بندد. در «باتری و مصرف»، بلک دی را از بهینه‌سازی باتری خارج کنید.", "باتری و مصرف" to Route.BATTERY),
            GuideItem("یک برنامه با وی‌پی‌ان کار نمی‌کند", "برنامه‌های بانکی یا ایرانی را خارج از تونل بگذارید تا مستقیم وصل شوند.", "برنامه‌های خارج از تونل" to Route.APP_BYPASS),
            GuideItem("سایت‌های ایرانی باز نمی‌شوند یا کندند", "در تنظیمات، «سایت‌های ایرانی مستقیم» را روشن کنید تا دامنه‌های ‎.ir‎ و IPهای ایران بدون تونل باز شوند.", "تنظیمات" to Route.SETTINGS),
            GuideItem("سرعت کم است", "در «تست سرعت» سرعت را با و بدون وی‌پی‌ان مقایسه کنید. موتورهای دولایه (Tor و Psiphon + WARP) کندترند؛ برای سرعت Xray یا WireGuard را امتحان کنید."),
        ),
    ),
    GuideSection(
        "privacy", "حریم خصوصی", "بلک دی چه چیزی را اندازه می‌گیرد.",
        listOf(
            GuideItem("پینگ‌ها واقعی‌اند؟", "بله. هیچ عددی تخمینی نیست: کانفیگ‌ها با تست واقعی تأخیر، سرورهای موزیلا با اتصال TCP و دست‌دادن TLS، و اتصال فعلی با درخواست واقعی از داخل تونل اندازه‌گیری می‌شوند."),
            GuideItem("کشور و IP روی نقشه از کجا می‌آید؟", "بعد از اتصال، IP خروجی از داخل تونل با DB-IP و Cloudflare بررسی می‌شود. اگر کشور خروجی واقعی با کشور انتخابی فرق داشته باشد، کشور واقعی نشان داده می‌شود."),
            GuideItem("چه داده‌ای فرستاده می‌شود؟", "بلک دی هیچ آماری از شما جمع نمی‌کند. فایل لاگ فقط وقتی خودتان آن را ذخیره یا ارسال کنید از گوشی خارج می‌شود."),
        ),
    ),
)

/** «راهنما»: quick start first, then engines, configs, troubleshooting and privacy, each as its own section. */
@Composable
internal fun GuideTab(
    onOpen: (Route) -> Unit,
    onOpenEngines: () -> Unit,
    contentPadding: PaddingValues,
    onShowTour: () -> Unit = {},
) {
    val sx = LocalSx.current
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf("") }
    // Item index of each section header (title row + tour row + lastfail + chips row come first).
    val headerIndex = remember(GUIDE) {
        var i = 4
        GUIDE.associate { s -> (s.key to i).also { i += 1 + s.items.size } }
    }
    val clock = rememberEnterClock()
    LazyColumn(Modifier.fillMaxSize().tourScrollHost(TourIds.HOST_GUIDE, listState), state = listState, contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) { staggered(clock) {
        item(key = "t") { ScreenTitle("راهنما") }
        item(key = "tour") {
            SGroup {
                SRow(Icons.AutoMirrored.Outlined.Send, "نمایش دوباره‌ی آموزش", "مرور سریع امکانات بلک دی", onClick = onShowTour)
            }
        }
        item(key = "lastfail") { LastFailureCard(onWhy = { scope.launch { listState.animateScrollToItem(headerIndex["why"] ?: 0) } }) }
        item(key = "chips") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(GUIDE, key = { it.key }) { s ->
                    SChip(s.title, onClick = { scope.launch { listState.animateScrollToItem(headerIndex[s.key] ?: 0) } })
                }
            }
        }
        GUIDE.forEachIndexed { si, section ->
            item(key = "h:" + section.key) {
                Row(Modifier.fillMaxWidth().then(if (section.key == "why") Modifier.tourTarget(TourIds.GUIDE_WHY) else Modifier).padding(top = 14.dp, bottom = 2.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(sx.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                        SText("${si + 1}", size = 13.sp, weight = FontWeight.Bold, color = sx.accent)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        SText(section.title, size = 17.sp, weight = FontWeight.Bold)
                        SText(section.intro, size = 12.5.sp, color = sx.textDim)
                    }
                }
            }
            section.items.forEachIndexed { ii, it ->
                val id = section.key + ii
                item(key = "q:$id") {
                    GuideCard(it, open == id, onToggle = { open = if (open == id) "" else id }, onOpen = onOpen)
                }
            }
        }
        item(key = "more") {
            Column(Modifier.padding(top = 14.dp)) {
                SGroup("هنوز سؤال دارید؟") {
                    SRow(Icons.AutoMirrored.Outlined.Send, "کانال رسمی تلگرام", SIMORGH_TELEGRAM_HANDLE) { openTelegramChannel(context) }
                    RowDivider()
                    SRow(Icons.Outlined.Forum, SIMORGH_SUPPORT_GROUP_TITLE, SIMORGH_SUPPORT_GROUP_HANDLE) { openSupportGroup(context) }
                    RowDivider()
                    SRow(Icons.Outlined.BugReport, "گزارش مشکل", "فایل لاگ و مشخصات دستگاه را بفرستید") { onOpen(Route.REPORT) }
                }
            }
        }
    } }
}

@Composable
private fun GuideCard(item: GuideItem, expanded: Boolean, onToggle: () -> Unit, onOpen: (Route) -> Unit) {
    val sx = LocalSx.current
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(Modifier.fillMaxWidth().pressScale(press, 0.98f).sxCard(sx).sxClick(press, onToggle).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SText(item.q, size = 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2)
            Icon(Icons.Outlined.ExpandMore, null, tint = sx.textDim, modifier = Modifier.turnWith(expanded))
        }
        SxReveal(expanded) {
            Column {
                Spacer(Modifier.height(8.dp))
                SParagraph(item.a)
                item.action?.let { (label, route) ->
                    Spacer(Modifier.height(10.dp))
                    SChip(label, selected = true, onClick = { onOpen(route) })
                }
            }
        }
    }
}

/** When the last connect attempt failed, its reason sits at the top of the guide with a jump to «چرا وصل نشد؟». */
@Composable
private fun LastFailureCard(onWhy: () -> Unit) {
    val sx = LocalSx.current
    val state by com.uacspoofer.mobile.core.ConnectionStateStore.state.collectAsStateWithLifecycle()
    val hint by com.uacspoofer.mobile.core.ConnectionStateStore.errorHint.collectAsStateWithLifecycle()
    if (state != com.uacspoofer.mobile.core.ConnectionState.ERROR) return
    Column(Modifier.fillMaxWidth().feedback(hint, success = false).sxCard(sx).sxClick(onWhy).padding(horizontal = 16.dp, vertical = 14.dp)) {
        SText("آخرین اتصال برقرار نشد", size = 15.sp, weight = FontWeight.SemiBold, color = sx.bad)
        Spacer(Modifier.height(4.dp))
        SText(hint ?: "دلیل دقیق ثبت نشد.", size = 13.sp, color = sx.textDim)
        Spacer(Modifier.height(8.dp))
        SChip("چرا وصل نشد؟", selected = true, onClick = onWhy)
    }
}
