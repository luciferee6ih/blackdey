package com.uacspoofer.mobile.ui.shell

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal object WelcomeTourPrefs {
    private const val PREFS = "simorgh_shell_v1"
    private const val KEY = "tour_done"

    fun isDone(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun markDone(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY, true).apply()
    }
}

private data class TourPage(
    val icon: ImageVector,
    val title: String,
    val body: String,
    val isChannel: Boolean = false,
)

private val TOUR_PAGES = listOf(
    TourPage(Icons.Outlined.Shield, "خوش آمدید به بلک دی", "اینترنت آزاد، اتصال امن."),
    TourPage(Icons.Outlined.PowerSettingsNew, "دکمه‌ی اتصال", "یک لمس تا وصل شدن؛ سبز یعنی محافظت شده، قرمز یعنی وصل نشد."),
    TourPage(Icons.Outlined.Public, "مکان و نقشه", "کشور، IP و پینگ روی نقشه؛ دکمه‌ی پینگ برای تست."),
    TourPage(Icons.Outlined.Dns, "سرورها و کانفیگ", "کانفیگ خودتان را اضافه کنید یا از سرورهای آماده استفاده کنید."),
    TourPage(Icons.Outlined.AutoAwesome, "موتورها و Auto", "Auto به ترتیب اولویت امتحان می‌کند و اولین موتوری که کار کند وصل می‌شود."),
    TourPage(Icons.Outlined.BatterySaver, "باتری", "«فقط تونل وقتی برنامه بسته است» مصرف را پایین نگه می‌دارد."),
    TourPage(Icons.Outlined.Palette, "شخصی‌سازی", "پوسته، رنگ، عکس بالای صفحه، آیکون برنامه."),
    TourPage(Icons.AutoMirrored.Outlined.HelpOutline, "راهنما و «چرا وصل نشد؟»", "اگر مشکلی پیش آمد، بخش راهنما قدم‌به‌قدم کمکتان می‌کند."),
    TourPage(Icons.AutoMirrored.Outlined.Send, "کانال ما", "برای خبرها، نسخه‌های تازه و اطلاع‌رسانی‌ها عضو شوید.", isChannel = true),
)

@Composable
internal fun WelcomeTour(onDone: () -> Unit) {
    val sx = LocalSx.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { TOUR_PAGES.size })
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BackHandler {
        if (pagerState.currentPage > 0) {
            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
        } else {
            onDone()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(sx.bgTop)
            .padding(top = top + 10.dp, bottom = bottom + 18.dp, start = 20.dp, end = 20.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            SChip("رد کردن", onClick = onDone)
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { page ->
            val item = TOUR_PAGES[page]
            Column(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier
                        .size(96.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(sx.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(item.icon, null, tint = sx.accent, modifier = Modifier.size(48.dp))
                }
                Spacer(Modifier.height(28.dp))
                SText(
                    item.title,
                    size = 22.sp,
                    weight = FontWeight.Bold,
                    maxLines = 2,
                    align = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                SText(
                    item.body,
                    size = 15.sp,
                    color = sx.textDim,
                    maxLines = 4,
                    align = TextAlign.Center,
                )
                if (item.isChannel) {
                    Spacer(Modifier.height(18.dp))
                    SText(
                        SIMORGH_TELEGRAM_HANDLE,
                        size = 15.sp,
                        weight = FontWeight.Bold,
                        color = sx.accent,
                        ltr = true,
                    )
                    Spacer(Modifier.height(14.dp))
                    SButton(
                        text = "عضویت در کانال",
                        onClick = { openTelegramChannel(context) },
                        primary = false,
                        icon = Icons.AutoMirrored.Outlined.Send,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(bottom = 18.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(TOUR_PAGES.size) { i ->
                val active = i == pagerState.currentPage
                Box(
                    Modifier
                        .padding(horizontal = 4.dp)
                        .height(8.dp)
                        .width(if (active) 22.dp else 8.dp)
                        .clip(CircleShape)
                        .background(if (active) sx.accent else sx.stroke),
                )
            }
        }

        val last = pagerState.currentPage == TOUR_PAGES.lastIndex
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (pagerState.currentPage > 0) {
                SButton(
                    text = "قبلی",
                    onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                    primary = false,
                )
            } else {
                Spacer(Modifier.width(1.dp))
            }
            Spacer(Modifier.weight(1f))
            SButton(
                text = if (last) "شروع" else "بعدی",
                onClick = {
                    if (last) onDone()
                    else scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                },
            )
        }
    }
}
