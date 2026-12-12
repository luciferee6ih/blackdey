package com.uacspoofer.mobile.ui.shell

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NetworkPing
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Redeem
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.EngineModeStore
import com.uacspoofer.mobile.engine.foxy.FoxyAccount
import com.uacspoofer.mobile.engine.foxy.FoxyAccountState
import com.uacspoofer.mobile.engine.foxy.FoxyErrors
import com.uacspoofer.mobile.engine.pow.PowRegions
import com.uacspoofer.mobile.engine.tor.TorExitCountry
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.profiles.ProxyProfile
import com.uacspoofer.mobile.profiles.Subscription
import com.uacspoofer.mobile.profiles.SubscriptionManager
import com.uacspoofer.mobile.profiles.SubscriptionStore
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.countryName
import com.uacspoofer.mobile.simorgh.servers.ConfigSort
import com.uacspoofer.mobile.simorgh.servers.FastRow
import com.uacspoofer.mobile.simorgh.servers.FastestRepository
import com.uacspoofer.mobile.simorgh.servers.RowSource
import com.uacspoofer.mobile.simorgh.servers.ServerList
import com.uacspoofer.mobile.simorgh.servers.TestKind
import com.uacspoofer.mobile.ui.FoxySignInScreen
import com.uacspoofer.mobile.ui.i18n.tr
import com.uacspoofer.mobile.ui.tour.TourIds
import com.uacspoofer.mobile.ui.tour.tourScrollHost
import com.uacspoofer.mobile.ui.tour.tourTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * «سرورها و کانفیگ‌ها»: one screen for every way out.
 *  - کانفیگ‌های من: the user's own configs, then each subscription (traffic, expiry, last update);
 *  - رایگان: public free feeds and free SOCKS proxies, kept apart from the user's own;
 *  - کشورها: every country with each way out to it (configs, Firefox VPN, engine exits), with flags.
 * Every list can be searched, filtered by protocol, sorted, tested (real delay or TCP), cleaned of
 * dead or repeated configs, and multi-selected. Tests run only while the screen is in front.
 */

/** Sections of the screen (the index is what routes pass as initialTab). */
private enum class Section(val fa: String) { MINE("کانفیگ‌های من"), FREE("رایگان"), COUNTRIES("کشورها") }

/** Index of «کانفیگ‌های من», for routes that open the configs list. */
internal const val SERVERS_TAB_PRIVATE = 0
/** Index of «کشورها», for an engine's country picker. */
internal const val SERVERS_TAB_ALL = 2

/** Group key of the user's own configs (not from a subscription). */
private const val LOOSE_GROUP = "loose"

/** Favourite country codes, persisted (read off the main thread). */
internal object FavouriteCountries {
    private const val PREFS = "simorgh_favourites_v1"
    fun read(context: Context): Set<String> =
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("codes", emptySet())?.toSet() }
            .getOrNull() ?: emptySet()
    fun write(context: Context, codes: Set<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet("codes", codes).apply()
    }
}

private sealed interface Ask {
    data class Profiles(val ids: Set<String>, val title: String, val text: String) : Ask
    data class Sub(val s: Subscription) : Ask
}

/** A country with every way out we know for it (configs, Mozilla, engine exits). */
private data class CountryGroup(val code: String, val items: List<FastRow>, val engineOnly: List<EngineMode>) {
    val best: Long? get() = items.mapNotNull { it.bestMs }.minOrNull()
    val count: Int get() = items.size + engineOnly.size
}

/** One collapsing group of configs as the list draws it. */
private data class ConfigGroup(val key: String, val sub: Subscription?, val rows: List<FastRow>, val total: Int)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ServersTab(
    state: ConnectionState,
    onConnect: () -> Unit,
    onOpen: (Route) -> Unit,
    onBack: () -> Unit,
    contentPadding: PaddingValues,
    initialTab: Int = 0,
    /** Picking a server returns to the previous screen (home), like a location picker. */
    closeOnPick: Boolean = true,
    initialExpanded: Set<String> = emptySet(),
    /** Opened as an engine's country picker: list only that engine's ways out. */
    initialEngine: EngineMode? = null,
) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val clock = rememberEnterClock()
    val listState = rememberLazyListState()
    val fastest by FastestRepository.state.collectAsStateWithLifecycle()
    val location by LocationState.current.collectAsStateWithLifecycle()
    val account = remember(context) { FoxyAccount.get(context) }
    val accountStatus by account.status.collectAsStateWithLifecycle()
    val wide = com.uacspoofer.mobile.ui.LocalWideShell.current
    val animate = sx.anim != AnimLevel.OFF

    var section by rememberSaveable { mutableStateOf(Section.entries[initialTab.coerceIn(0, Section.entries.lastIndex)]) }
    var query by rememberSaveable { mutableStateOf("") }
    var protocol by rememberSaveable { mutableStateOf<String?>(null) }
    var sortName by rememberSaveable { mutableStateOf(ConfigSort.PING.name) }
    val sort = ConfigSort.valueOf(sortName)
    var engineFilter by rememberSaveable { mutableStateOf(initialEngine?.id) }
    var favourites by remember { mutableStateOf<Set<String>>(emptySet()) }
    var expandedCountry by remember { mutableStateOf<String?>(null) }
    // Own groups start open, free feeds start closed (or as [initialExpanded] says); this holds
    // the groups the user flipped away from that.
    var toggled by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var marked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var subs by remember { mutableStateOf<List<Subscription>>(emptyList()) }
    var freeSubIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var refreshing by remember { mutableStateOf<String?>(null) }
    var refreshingAll by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var addOpen by remember { mutableStateOf(false) }
    var subDialog by remember { mutableStateOf(false) }
    var manualDialog by remember { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<FastRow?>(null) }
    var qrFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editor by remember { mutableStateOf<EditorState?>(null) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var phoneImport by remember { mutableStateOf(false) }
    var pendingBest by remember { mutableStateOf<Set<String>?>(null) }
    var signingIn by rememberSaveable { mutableStateOf(false) }
    var signBusy by remember { mutableStateOf(false) }
    var signMessage by remember { mutableStateOf<String?>(null) }
    var harvesting by remember { mutableStateOf(false) }
    var harvestProgress by remember { mutableStateOf<String?>(null) }
    var harvestJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    androidx.activity.compose.BackHandler(enabled = selecting) { selecting = false; marked = emptySet() }

    fun isOpen(key: String, free: Boolean): Boolean = (key in initialExpanded || !free) != (key in toggled)
    @Suppress("UNUSED_PARAMETER")
    fun toggle(key: String, free: Boolean) {
        toggled = if (key in toggled) toggled - key else toggled + key
    }

    fun reloadSubs() {
        scope.launch {
            val (all, free) = withContext(Dispatchers.IO) {
                val list = runCatching { SubscriptionStore(context).all() }.getOrDefault(emptyList())
                val ids = runCatching {
                    com.uacspoofer.mobile.v2free.FreeConfigFeeds.feeds(context).mapNotNull { com.uacspoofer.mobile.v2free.FreeFeedsManager.subscriptionId(context, it.id) }.toSet()
                }.getOrDefault(emptySet())
                list to ids
            }
            subs = all
            freeSubIds = free
        }
    }

    fun changed() {
        LocationState.bumpProfiles()
        reloadSubs()
        FastestRepository.loadCached(context)
    }

    LaunchedEffect(Unit) {
        favourites = withContext(Dispatchers.IO) { FavouriteCountries.read(context) }
        FastestRepository.loadCached(context)
        reloadSubs()
        if (runCatching { account.hasStoredSession() }.getOrDefault(false)) runCatching { account.refreshStatus() }
    }
    // Tests and the proxy harvest run only while this screen is in front: leaving it or sending the
    // app to the background stops them (nothing keeps measuring unseen).
    DisposableEffect(Unit) {
        onDispose {
            FastestRepository.cancel()
            harvestJob?.cancel()
            harvestJob = null
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (FastestRepository.state.value.running) FastestRepository.cancel()
        harvestJob?.cancel()
    }
    LaunchedEffect(accountStatus.state) {
        if (accountStatus.state == FoxyAccountState.SIGNED_IN) FastestRepository.loadCached(context)
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            kotlinx.coroutines.delay(2_800L)
            toast = null
        }
    }

    // ------------------------------------------------------------------ links and import

    fun linksOf(ids: Collection<String>): List<String> {
        val all = runCatching { ProfileStore(context).snapshot().customProfiles }.getOrDefault(emptyList())
        val wanted = ids.toSet()
        return all.filter { it.id in wanted }.map { p ->
            p.rawUri.trim().takeIf { com.uacspoofer.mobile.profiles.ProfileUriParser.extractUris(it).size == 1 }
                ?: com.uacspoofer.mobile.profiles.ProfileUriParser.canonicalUri(p)
        }
    }

    fun shareText(text: String) {
        runCatching {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            context.startActivity(Intent.createChooser(send, tr("اشتراک‌گذاری")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { toast = "برنامه‌ای برای اشتراک‌گذاری پیدا نشد" }
    }

    fun importText(text: String) {
        scope.launch {
            val clean = text.trim()
            if (clean.isEmpty()) { toast = "متنی برای وارد کردن پیدا نشد"; return@launch }
            toast = try {
                withContext(Dispatchers.IO) {
                    if (SubscriptionManager.isSubscriptionUrl(clean)) {
                        val r = SubscriptionManager.importOrRefresh(context, clean)
                        "اشتراک «${r.subscription.name}» اضافه شد: ${r.addedCount} کانفیگ"
                    } else {
                        val split = com.uacspoofer.mobile.engine.npv.NpvImport.split(clean)
                        if (split.shadowsocks.isEmpty() && split.quic.isEmpty()) {
                            val r = ProfileStore(context).importText(clean)
                            // No plain link: a subscription file (base64 or a list), as Argo and others share them.
                            if (r.importedCount > 0) "${r.importedCount} کانفیگ اضافه شد" else com.uacspoofer.mobile.engine.argo.Argo.importText(context, clean)
                        } else {
                            // Mixed links (an NPV export, a shared post): each goes to the engine that runs it.
                            com.uacspoofer.mobile.engine.npv.NpvImport.message(com.uacspoofer.mobile.engine.npv.NpvImport.importText(context, clean))
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                "وارد کردن ناموفق بود"
            }
            changed()
        }
    }

    fun clipboardText(): String = runCatching {
        context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
    }.getOrNull().orEmpty()

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(512 * 1024).toByteArray() } }.getOrNull()
            }
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull() ?: uri.lastPathSegment
            }
            // A locked NPV Tunnel file is refused untouched: only NPV Tunnel opens it.
            if (bytes != null && com.uacspoofer.mobile.engine.npv.NpvImport.isLocked(name, bytes)) {
                toast = com.uacspoofer.mobile.engine.npv.NpvImport.message(com.uacspoofer.mobile.engine.npv.NpvImport.Result(locked = true))
            } else {
                importText(bytes?.toString(Charsets.UTF_8).orEmpty())
            }
        }
    }
    val qrLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.Default) { decodeQr(context, uri) }
            if (text == null) toast = "کد QR در تصویر پیدا نشد" else importText(text)
        }
    }
    // Camera: a full-size photo from the phone's camera app (a preview thumbnail is too small for a
    // dense code), decoded at a reduced size off the main thread like a picked image.
    val cameraUri = remember { qrPhotoUri(context) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) scope.launch {
            val text = withContext(Dispatchers.Default) { decodeQr(context, uri) }
            if (text == null) toast = "کد QR در عکس پیدا نشد؛ نزدیک‌تر و واضح‌تر بگیرید" else importText(text)
        }
    }
    fun openCamera() {
        val uri = cameraUri
        if (uri == null || runCatching { cameraLauncher.launch(uri) }.isFailure) toast = "دوربین در دسترس نیست؛ از «QR از عکس» استفاده کنید"
    }

    // ------------------------------------------------------------------ lists

    val configs = remember(fastest.rows) { ServerList.configs(fastest.rows) }
    val tabConfigs = remember(configs, freeSubIds, section) {
        when (section) {
            Section.MINE -> configs.filter { it.subscriptionId !in freeSubIds }
            Section.FREE -> configs.filter { it.subscriptionId.isNotEmpty() && it.subscriptionId in freeSubIds }
            Section.COUNTRIES -> configs
        }
    }
    val shown = remember(tabConfigs, query, protocol, sort) {
        ServerList.sort(ServerList.filter(tabConfigs, query, protocol) { "${countryName(it)} ${countryName(it, false)}" }, sort)
    }
    val protocols = remember(tabConfigs) { ServerList.protocolsIn(tabConfigs) }
    val groups = remember(shown, tabConfigs, subs, freeSubIds, section) {
        val bySub = shown.groupBy { it.subscriptionId }
        val totals = tabConfigs.groupingBy { it.subscriptionId }.eachCount()
        when (section) {
            Section.MINE -> buildList {
                if (totals[""] != null) add(ConfigGroup(LOOSE_GROUP, null, bySub[""].orEmpty(), totals[""] ?: 0))
                subs.filter { it.id !in freeSubIds }.forEach { s -> add(ConfigGroup(s.id, s, bySub[s.id].orEmpty(), totals[s.id] ?: 0)) }
            }
            Section.FREE -> subs.filter { it.id in freeSubIds }.map { s -> ConfigGroup(s.id, s, bySub[s.id].orEmpty(), totals[s.id] ?: 0) }
            Section.COUNTRIES -> emptyList()
        }
    }
    val gephExits by remember(context) { com.uacspoofer.mobile.engine.geph.GephStore.get(context) }.exits.collectAsStateWithLifecycle()
    LaunchedEffect(engineFilter, section) {
        // Geph's exit list comes from the network; fetch it once when its countries are asked for.
        if (section == Section.COUNTRIES && engineFilter == EngineMode.GEPH.id && gephExits.isEmpty() &&
            com.uacspoofer.mobile.engine.geph.GephEngine.available(context)
        ) {
            withContext(Dispatchers.IO) { com.uacspoofer.mobile.engine.geph.GephProbe.refreshExits(context) }
        }
    }
    // Grouping hundreds of rows by country (with name lookups) runs off the main thread.
    val countries by produceState(emptyList<CountryGroup>(), fastest.rows, engineFilter, gephExits) {
        value = withContext(Dispatchers.Default) { buildCountries(context, fastest.rows, engineFilter) }
    }

    // ------------------------------------------------------------------ actions

    val sel = location.selection
    val chosenId = if (sel.engine.isXray && !sel.autoEngine && sel.profileId != ProxyProfile.AUTO_ID) sel.profileId else ""
    val connectedId = if (location.connection == ConnectionState.CONNECTED && location.engine.isXray) chosenId else ""

    fun apply(target: Target) {
        SelectionActions.apply(context, target, onConnect)
        if (closeOnPick) { onBack(); return }
        toast = "در حال اتصال با ${target.engine.fa}" + (countryName(target.countryCode).takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
    }

    fun applyRow(row: FastRow) {
        if (selecting && row.profileId.isNotEmpty()) {
            marked = if (row.profileId in marked) marked - row.profileId else marked + row.profileId
            return
        }
        if (row.unsupported) { toast = "این کانفیگ با هسته‌ی فعلی اجرا نمی‌شود"; return }
        apply(Target(row.engine, if (row.profileId.isNotEmpty()) "" else row.countryCode, row.profileId))
    }

    fun startSelecting(row: FastRow? = null) {
        selecting = true
        if (row != null && row.profileId.isNotEmpty()) marked = marked + row.profileId
    }

    fun test(ids: Collection<String>, kind: TestKind) {
        val set = ids.toSet()
        if (set.isEmpty()) { toast = "کانفیگی برای تست نیست"; return }
        if (fastest.running) FastestRepository.cancel()
        FastestRepository.testConfigs(context, set, kind)
    }

    fun choose(row: FastRow) {
        val target = Target(row.engine, "", row.profileId)
        if (location.connection == ConnectionState.CONNECTED || location.connection == ConnectionState.CONNECTING) {
            SelectionActions.apply(context, target, onConnect)
        } else {
            SelectionActions.select(context, target)
            runCatching { EngineModeStore.get(context).setMode(row.engine) }
        }
        toast = "بهترین انتخاب شد: ${row.title}"
    }

    fun pickBest(ids: Set<String>) {
        val rows = configs.filter { it.profileId in ids }
        val best = ServerList.best(rows)
        if (best != null) { choose(best); return }
        // Nothing measured yet: test these, then pick.
        pendingBest = ids
        test(ids, TestKind.REAL)
        toast = "اول تست می‌گیرم، بعد بهترین را انتخاب می‌کنم"
    }
    LaunchedEffect(fastest.running) {
        val ids = pendingBest ?: return@LaunchedEffect
        if (fastest.running) return@LaunchedEffect
        pendingBest = null
        val best = ServerList.best(FastestRepository.state.value.rows.filter { it.profileId in ids })
        if (best != null) choose(best) else toast = "هیچ کانفیگی جواب نداد"
    }

    fun deleteProfiles(ids: Set<String>) {
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    ProfileStore(context).deleteMany(ids)
                    com.uacspoofer.mobile.profiles.ProfileLatencyCache(context).removeAll(ids)
                }
            }
            marked = marked - ids
            if (marked.isEmpty()) selecting = false
            changed()
            toast = "${ids.size} کانفیگ حذف شد"
        }
    }

    /** Detach configs from their subscription: they stay as the user's own. */
    fun moveToMine(ids: Set<String>) {
        scope.launch {
            val moved = withContext(Dispatchers.IO) {
                runCatching {
                    val store = SubscriptionStore(context)
                    var n = 0
                    store.all().forEach { s ->
                        val keep = s.profileIds.filter { it !in ids }
                        if (keep.size != s.profileIds.size) {
                            n += s.profileIds.size - keep.size
                            store.upsert(s.copy(profileIds = keep))
                        }
                    }
                    n
                }.getOrDefault(0)
            }
            marked = emptySet(); selecting = false
            changed()
            toast = if (moved > 0) "$moved کانفیگ به کانفیگ‌های من آمد" else "این‌ها از قبل جزو کانفیگ‌های شما هستند"
        }
    }

    fun refreshSub(sub: Subscription) {
        refreshing = sub.id
        scope.launch {
            toast = try {
                val r = withContext(Dispatchers.IO) { SubscriptionManager.importOrRefresh(context, sub.url, sub.id) }
                "«${r.subscription.name}» به‌روز شد: ${r.addedCount} کانفیگ"
            } catch (c: CancellationException) { throw c } catch (_: Throwable) { "به‌روزرسانی اشتراک ناموفق بود" }
            refreshing = null
            changed()
        }
    }

    fun refreshAll() {
        val mine = subs.filter { it.id !in freeSubIds }
        if (mine.isEmpty() || refreshingAll) return
        refreshingAll = true
        scope.launch {
            val (ok, failed) = withContext(Dispatchers.IO) {
                runCatching { SubscriptionManager.refreshAll(context, mine.mapTo(hashSetOf()) { it.id }) }.getOrDefault(0 to mine.size)
            }
            refreshingAll = false
            changed()
            toast = if (failed == 0) "$ok اشتراک به‌روز شد" else "$ok اشتراک به‌روز شد، $failed ناموفق"
        }
    }

    fun openEditor(profileId: String) {
        scope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { ProfileStore(context).snapshot().customProfiles.firstOrNull { it.id == profileId } }.getOrNull() }
                ?: return@launch
            editor = EditorState(p.id, p.name, p.rawUri.ifBlank { com.uacspoofer.mobile.profiles.ProfileUriParser.canonicalUri(p) })
        }
    }

    fun askDelete(ids: Set<String>, name: String? = null) {
        if (ids.isEmpty()) return
        ask = Ask.Profiles(ids, if (name != null) "حذف «$name»؟" else "حذف ${ids.size} کانفیگ؟", "از گوشی حذف می‌شود.")
    }

    fun rowActions(row: FastRow) = ConfigActions(
        onConnect = { applyRow(row) },
        onTest = { test(listOf(row.profileId), TestKind.REAL) },
        onEdit = { openEditor(row.profileId) },
        onShare = { linksOf(listOf(row.profileId)).firstOrNull()?.let { shareText(it) } },
        onQr = { linksOf(listOf(row.profileId)).firstOrNull()?.let { qrFor = row.title to it } },
        onCopy = { linksOf(listOf(row.profileId)).firstOrNull()?.let { copyToClipboard(context, "Blackdey configuration", it); toast = "لینک کپی شد" } },
        onMove = if (row.subscriptionId.isNotEmpty()) ({ moveToMine(setOf(row.profileId)) }) else null,
        onDelete = { askDelete(setOf(row.profileId), row.title) },
    )

    // ------------------------------------------------------------------ list

    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().tourScrollHost(TourIds.HOST_SERVERS, listState),
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding() + 84.dp,
            ),
        ) {
            item(key = "title") {
                ServersTitle("سرورها و کانفیگ‌ها", onBack) {
                    ServersTitleButton(Icons.Outlined.QrCodeScanner, "اسکن QR", onClick = { openCamera() })
                    ServersTitleButton(Icons.Outlined.Add, "افزودن", Modifier.tourTarget(TourIds.SERVERS_ADD), accent = true) { addOpen = true }
                }
            }
            item(key = "current") {
                val row = configs.firstOrNull { it.profileId == chosenId && chosenId.isNotEmpty() }
                val (title, subtitle) = when {
                    chosenId.isNotEmpty() && sel.profileName.isNotBlank() -> sel.profileName to "کانفیگ انتخاب‌شده"
                    sel.autoEngine -> "خودکار" to "موتور و مکان را برنامه انتخاب می‌کند"
                    sel.countryCode.isNotEmpty() -> countryName(sel.countryCode) to "مکان انتخاب‌شده · ${sel.engine.fa}"
                    else -> "سریع‌ترین مکان" to "موتور ${sel.engine.fa}"
                }
                Box(Modifier.padding(top = 4.dp).enterStagger(0, clock)) {
                    CurrentChoiceCard(
                        title, subtitle, sel.countryCode, row?.protocol.orEmpty(), row,
                        connected = state == ConnectionState.CONNECTED,
                        onConnect = if (state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR) ({ onConnect(); if (closeOnPick) onBack() }) else null,
                    )
                }
            }
            item(key = "sections") {
                Box(Modifier.padding(top = 12.dp).enterStagger(1, clock)) {
                    ServersSections(Section.entries.map { it.fa }, section.ordinal) {
                        section = Section.entries[it]; selecting = false; marked = emptySet(); protocol = null
                    }
                }
            }
            when (section) {
                Section.MINE, Section.FREE -> configSection(
                    free = section == Section.FREE,
                    clock = clock,
                    animate = animate,
                    hasAny = tabConfigs.isNotEmpty(),
                    shown = shown,
                    groups = groups,
                    protocols = protocols,
                    query = query, onQuery = { query = it },
                    protocol = protocol, onProtocol = { protocol = it },
                    sort = sort, onSort = { sortName = it.name },
                    selecting = selecting, marked = marked,
                    testing = fastest.running,
                    refreshingAll = refreshingAll, hasSubs = subs.any { it.id !in freeSubIds },
                    isOpen = { key, free -> isOpen(key, free) }, onToggle = { key, free -> toggle(key, free) },
                    refreshing = refreshing,
                    chosenId = chosenId, connectedId = connectedId,
                    onRow = { applyRow(it) }, onLong = { startSelecting(it) }, onMore = { actionsFor = it },
                    onSwipeDelete = { askDelete(setOf(it.profileId), it.title) },
                    onSwipeShare = { actionsFor = it },
                    onTestAll = { if (fastest.running) FastestRepository.cancel() else test(shown.map { it.profileId }, TestKind.REAL) },
                    onTcpAll = { test(shown.map { it.profileId }, TestKind.TCP) },
                    onBest = { pickBest(shown.mapTo(linkedSetOf()) { it.profileId }) },
                    onDead = {
                        val ids = ServerList.deadIds(shown)
                        if (ids.isEmpty()) toast = "کانفیگ خرابی پیدا نشد؛ اول «تست همه» را بزنید"
                        else ask = Ask.Profiles(ids, "حذف ${ids.size} کانفیگ خراب؟", "کانفیگ‌هایی که در آخرین تست جواب ندادند یا با هسته اجرا نمی‌شوند حذف می‌شوند.")
                    },
                    onDuplicates = {
                        val ids = ServerList.duplicateIds(configs)
                        if (ids.isEmpty()) toast = "کانفیگ تکراری پیدا نشد"
                        else ask = Ask.Profiles(ids, "حذف ${ids.size} کانفیگ تکراری؟", "از هر سرور فقط یکی نگه داشته می‌شود (کانفیگ خودتان، بعد سریع‌ترین).")
                    },
                    onSelectMode = { startSelecting() },
                    onRefreshAll = { refreshAll() },
                    onAdd = { addOpen = true },
                    onPaste = { importText(clipboardText()) },
                    onAddSub = { subDialog = true },
                    selectionBar = {
                        SelectionBar(
                            count = marked.size,
                            onAll = {
                                val all = shown.mapTo(linkedSetOf()) { it.profileId }
                                marked = if (marked.containsAll(all)) marked - all else marked + all
                            },
                            onTest = { test(marked, TestKind.REAL) },
                            onCopy = {
                                val links = linksOf(marked)
                                if (links.isNotEmpty()) { copyToClipboard(context, "Blackdey configurations", links.joinToString("\n")); toast = "${links.size} لینک کپی شد" }
                            },
                            onShare = { linksOf(marked).takeIf { it.isNotEmpty() }?.let { shareText(it.joinToString("\n")) } },
                            onMove = if (configs.any { it.profileId in marked && it.subscriptionId.isNotEmpty() }) ({ moveToMine(marked) }) else null,
                            onDelete = { askDelete(marked) },
                            onClose = { selecting = false; marked = emptySet() },
                        )
                    },
                    subHeader = { g, pos ->
                        val sub = g.sub
                        if (sub == null) {
                            GroupHeaderCard(
                                icon = Icons.Outlined.Key,
                                title = "کانفیگ‌های تکی",
                                status = countLine(g.rows.size, g.total),
                                statusBad = false,
                                open = isOpen(g.key, false), pos = pos, busy = false, sub = null,
                                onToggle = { toggle(g.key, false) }, onRefresh = null,
                                menu = listOf(
                                    "تست همه‌ی این گروه" to { test(g.rows.map { it.profileId }, TestKind.REAL) },
                                    "انتخاب همه‌ی این گروه" to { selecting = true; marked = marked + g.rows.map { it.profileId } },
                                ),
                            )
                        } else {
                            val free = sub.id in freeSubIds
                            val busy = refreshing == sub.id || (refreshingAll && !free)
                            GroupHeaderCard(
                                icon = if (free) Icons.Outlined.Redeem else Icons.Outlined.Sync,
                                title = sub.name.ifBlank { "اشتراک" },
                                status = subStatus(sub, g.rows.size, g.total),
                                statusBad = sub.lastError != null,
                                open = isOpen(g.key, free), pos = pos, busy = busy, sub = if (free) null else sub,
                                onToggle = { toggle(g.key, free) },
                                onRefresh = { refreshSub(sub) },
                                menu = buildList {
                                    add("تست همه‌ی این گروه" to { test(g.rows.map { it.profileId }, TestKind.REAL) })
                                    add("انتخاب بهترین این گروه" to { pickBest(g.rows.mapTo(linkedSetOf()) { it.profileId }) })
                                    add("انتخاب همه‌ی این گروه" to { selecting = true; marked = marked + g.rows.map { it.profileId } })
                                    if (!free) {
                                        add("کپی لینک اشتراک" to { copyToClipboard(context, "Blackdey subscription", sub.url); toast = "لینک اشتراک کپی شد" })
                                        add("QR لینک اشتراک" to { qrFor = sub.name.ifBlank { "اشتراک" } to sub.url })
                                    }
                                },
                                destructive = if (free) null else ("حذف اشتراک" to { ask = Ask.Sub(sub) }),
                                iconTint = if (free) sx.good else sx.accent,
                            )
                        }
                    },
                    freeExtras = {
                        FreeFeedsGroup(subs = subs, onChanged = { changed() }, onToast = { toast = it })
                    },
                    harvest = {
                        HarvestCard(
                            harvesting = harvesting, progress = harvestProgress,
                            onToggle = {
                                if (harvesting) {
                                    harvestJob?.cancel(); harvestJob = null; harvesting = false; harvestProgress = null
                                    toast = "جمع‌آوری متوقف شد"
                                } else if (!com.uacspoofer.mobile.tools.ProxyHarvestRunner.isBundled(context)) {
                                    toast = "افزونه‌ی ProxyHarvest نصب نیست"
                                    AddonNav.openManager()
                                } else {
                                    harvesting = true
                                    harvestProgress = "در حال دریافت فهرست پراکسی‌ها…"
                                    harvestJob = scope.launch {
                                        try {
                                            val count = com.uacspoofer.mobile.tools.ProxyHarvestRunner.harvestAndImport(context) { line -> scope.launch { harvestProgress = line } }
                                            changed()
                                            toast = if (count > 0) "$count پراکسی SOCKS5 اضافه شد" else "پراکسی سالمی پیدا نشد"
                                        } catch (_: CancellationException) {
                                            // stopped, or the screen was left
                                        } catch (t: Throwable) {
                                            toast = "خطا در جمع‌آوری پراکسی"
                                        } finally {
                                            harvesting = false; harvestProgress = null; harvestJob = null
                                        }
                                    }
                                }
                            },
                        )
                    },
                )
                Section.COUNTRIES -> countriesSection(
                    clock = clock, animate = animate,
                    countries = countries, favourites = favourites, query = query, onQuery = { query = it },
                    engineFilter = engineFilter, onEngine = { engineFilter = it },
                    expanded = expandedCountry, onExpand = { expandedCountry = if (expandedCountry == it) null else it },
                    foxySignedIn = accountStatus.state == FoxyAccountState.SIGNED_IN,
                    testing = fastest.running,
                    onSignIn = { signingIn = true },
                    onPingAll = { if (fastest.running) FastestRepository.cancel() else FastestRepository.pingAll(context) },
                    onStar = { code -> favourites = favourites.toggle(code); FavouriteCountries.write(context, favourites) },
                    onRow = { applyRow(it) },
                    onEngineExit = { engine, code -> apply(Target(engine, code)) },
                )
            }
        }

        // Running test: progress and stop, at the bottom; gone when nothing runs.
        AnimatedVisibility(
            fastest.running,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + 20.dp).zIndex(2f),
            enter = toastIn(sx.anim),
            exit = toastOut(sx.anim),
        ) {
            val press = remember { MutableInteractionSource() }
            Row(
                Modifier.pressScale(press, 0.94f).clip(RoundedCornerShape(24.dp)).background(sx.accent)
                    .sxClick(press) { FastestRepository.cancel(); pendingBest = null }
                    .padding(horizontal = 20.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Speed, null, tint = sx.onAccent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                val label = if (fastest.testing == TestKind.TCP) "پینگ TCP" else "تست تأخیر"
                SText(label, size = 14.5.sp, weight = FontWeight.Bold, color = sx.onAccent)
                if (fastest.testTotal > 0) {
                    Spacer(Modifier.width(8.dp))
                    SText("${fastest.testDone.coerceAtMost(fastest.testTotal)}/${fastest.testTotal}", size = 14.sp, color = sx.onAccent, ltr = true)
                }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.size(1.dp, 18.dp).background(sx.onAccent.copy(alpha = 0.4f)))
                Spacer(Modifier.width(12.dp))
                SText("توقف", size = 14.5.sp, weight = FontWeight.Bold, color = sx.onAccent)
            }
        }
        AnimatedVisibility(
            toast != null,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = contentPadding.calculateTopPadding() + 60.dp, start = 24.dp, end = 24.dp).zIndex(3f),
            enter = revealIn(sx.anim),
            exit = revealOut(sx.anim),
        ) {
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(sx.surfaceHigh).padding(horizontal = 16.dp, vertical = 10.dp)) {
                SText(toast.orEmpty(), size = 13.sp, maxLines = 3)
            }
        }

        if (addOpen) {
            AddConfigSheet(
                onDismiss = { addOpen = false },
                actions = AddActions(
                    onClipboard = { importText(clipboardText()) },
                    onCamera = { openCamera() },
                    onQrImage = { runCatching { qrLauncher.launch("image/*") } },
                    onFile = { runCatching { fileLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) } },
                    onSubscription = { subDialog = true },
                    onManual = { manualDialog = true },
                    onText = { importText(it) },
                    onShare = { onOpen(Route.SHARE) },
                ),
                argoUrl = com.uacspoofer.mobile.engine.argo.Argo.collectorUrl(context),
                onArgoRefresh = { url ->
                    scope.launch {
                        toast = withContext(Dispatchers.IO) {
                            if (!com.uacspoofer.mobile.engine.argo.Argo.setCollectorUrl(context, url)) "آدرس Collector معتبر نیست"
                            else com.uacspoofer.mobile.engine.argo.Argo.refreshCollector(context)
                        }
                        changed()
                    }
                },
            )
        }
        if (subDialog) SubscriptionUrlDialog(onAdd = { importText(it) }, onDismiss = { subDialog = false })
        if (manualDialog) ManualConfigDialog(onSave = { importText(it) }, onDismiss = { manualDialog = false })
        actionsFor?.let { row -> ConfigActionsSheet(row, rowActions(row)) { actionsFor = null } }
        qrFor?.let { (title, link) ->
            QrShareDialog(
                title = title, link = link,
                onCopy = { copyToClipboard(context, "Blackdey", link); toast = "لینک کپی شد" },
                onShare = { shareText(link) },
                onDismiss = { qrFor = null },
            )
        }
        editor?.let { e ->
            ConfigEditor(
                state = e,
                onDismiss = { editor = null },
                onPaste = {
                    val text = clipboardText()
                    editor = if (text.isBlank()) e.copy(error = "کلیپ‌بورد خالی است")
                    else e.copy(uri = com.uacspoofer.mobile.profiles.ProfileUriParser.extractUris(text).firstOrNull() ?: text.trim(), error = null)
                },
                onFile = { runCatching { fileLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) } },
                onPhone = if (wide && e.id == null) ({ editor = null; phoneImport = true }) else null,
                onChange = { editor = it },
                onSave = {
                    if (e.id == null) {
                        importText(e.uri); editor = null
                    } else scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { ProfileStore(context).update(e.id, e.uri, e.name) } }
                        r.onSuccess { changed(); editor = null; toast = "کانفیگ ذخیره شد" }
                            .onFailure { editor = e.copy(error = configErrorFa(it.message ?: "invalid")) }
                    }
                },
            )
        }
        when (val a = ask) {
            is Ask.Profiles -> SConfirmDialog(a.title, a.text, "حذف", { ask = null; deleteProfiles(a.ids) }, { ask = null }, destructive = true)
            is Ask.Sub -> SConfirmDialog("حذف اشتراک «${a.s.name}»؟", "لینک اشتراک و همه‌ی کانفیگ‌هایی که آورده از گوشی حذف می‌شوند.", "حذف", {
                ask = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            SubscriptionManager.delete(context, a.s.id)
                            com.uacspoofer.mobile.profiles.ProfileLatencyCache(context).removeAll(a.s.profileIds.toSet())
                        }
                    }
                    changed(); toast = "اشتراک حذف شد"
                }
            }, { ask = null }, destructive = true)
            null -> Unit
        }
        if (phoneImport) PhoneImportDialog(onImported = { importText(it) }, onDismiss = { phoneImport = false }, onFailed = {
            phoneImport = false; toast = "شبکه‌ی محلی پیدا نشد؛ گوشی و این دستگاه باید روی یک وای‌فای باشند."
        })
        if (signingIn) {
            Box(Modifier.fillMaxSize().zIndex(10f)) {
                FoxySignInScreen(
                    startUrl = remember { runCatching { account.loginUrl() }.getOrDefault("https://accounts.firefox.com") },
                    busy = signBusy,
                    message = signMessage,
                    onSessionCaptured = { token ->
                        if (!signBusy) scope.launch {
                            signBusy = true
                            signMessage = null
                            val result = try { account.completeSignIn(token) } finally { signBusy = false }
                            result.onSuccess {
                                signingIn = false
                                toast = "ورود به فایرفاکس انجام شد؛ کشورهای موزیلا اضافه می‌شوند"
                                FastestRepository.loadCached(context)
                                FastestRepository.pingAll(context)
                            }.onFailure { signMessage = FoxyErrors.persian(it) }
                        }
                    },
                    onCancel = { signingIn = false; signMessage = null },
                )
            }
        }
    }
}

private fun Set<String>.toggle(code: String): Set<String> = if (code in this) this - code else this + code

private fun countLine(shown: Int, total: Int): String = if (shown == total) "$total کانفیگ" else "$shown از $total کانفیگ"

private fun subStatus(sub: Subscription, shown: Int, total: Int): String = when {
    sub.lastError != null -> "آخرین به‌روزرسانی ناموفق بود · ${countLine(shown, total)}"
    sub.updatedAt > 0 -> "${countLine(shown, total)} · به‌روزرسانی ${timeAgoFa(sub.updatedAt)}"
    else -> countLine(shown, total)
}

/** Items of «کانفیگ‌های من» and «رایگان». */
@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.configSection(
    free: Boolean,
    clock: EnterClock,
    animate: Boolean,
    hasAny: Boolean,
    shown: List<FastRow>,
    groups: List<ConfigGroup>,
    protocols: List<String>,
    query: String,
    onQuery: (String) -> Unit,
    protocol: String?,
    onProtocol: (String?) -> Unit,
    sort: ConfigSort,
    onSort: (ConfigSort) -> Unit,
    selecting: Boolean,
    marked: Set<String>,
    testing: Boolean,
    refreshingAll: Boolean,
    hasSubs: Boolean,
    isOpen: (String, Boolean) -> Boolean,
    onToggle: (String, Boolean) -> Unit,
    refreshing: String?,
    chosenId: String,
    connectedId: String,
    onRow: (FastRow) -> Unit,
    onLong: (FastRow) -> Unit,
    onMore: (FastRow) -> Unit,
    onSwipeDelete: (FastRow) -> Unit,
    onSwipeShare: (FastRow) -> Unit,
    onTestAll: () -> Unit,
    onTcpAll: () -> Unit,
    onBest: () -> Unit,
    onDead: () -> Unit,
    onDuplicates: () -> Unit,
    onSelectMode: () -> Unit,
    onRefreshAll: () -> Unit,
    onAdd: () -> Unit,
    onPaste: () -> Unit,
    onAddSub: () -> Unit,
    selectionBar: @Composable () -> Unit,
    subHeader: @Composable (ConfigGroup, RowPos) -> Unit,
    freeExtras: @Composable () -> Unit,
    harvest: @Composable () -> Unit,
) {
    if (free) {
        item(key = "free-note") {
            Box(Modifier.padding(top = 14.dp).enterStagger(2, clock)) {
                SNote("کانفیگ‌های رایگان عمومی‌اند و هر کسی آن‌ها را دارد؛ برای کارهای حساس (بانک، رمزها) استفاده نکنید.", tone = LocalSx.current.warn)
            }
        }
        item(key = "free-feeds") { Box(Modifier.padding(top = 4.dp).enterStagger(3, clock)) { freeExtras() } }
        item(key = "harvest") { Box(Modifier.padding(top = 12.dp).enterStagger(4, clock)) { harvest() } }
    }
    if (!hasAny) {
        if (!free) item(key = "empty") {
            Box(Modifier.padding(top = 16.dp).enterStagger(2, clock)) { EmptyMine(onAdd, onPaste, onAddSub) }
        }
        return
    }
    item(key = "search") {
        Box(Modifier.padding(top = if (free) 4.dp else 14.dp).enterStagger(2, clock)) {
            ServersSearch(query, "جستجوی نام، کشور یا پروتکل", onQuery)
        }
    }
    item(key = "filters") {
        Box(Modifier.padding(top = 10.dp).enterStagger(3, clock)) {
            ChipRow {
                SortChip(sort, onSort)
                if (protocols.size > 1) {
                    SChip("همه", selected = protocol == null) { onProtocol(null) }
                    protocols.forEach { p -> SChip(ServerList.protocolLabel(p), selected = protocol == p) { onProtocol(if (protocol == p) null else p) } }
                }
            }
        }
    }
    if (selecting) {
        stickyHeader(key = "selection") { selectionBar() }
    } else {
        item(key = "tools") {
            var cleanOpen by remember { mutableStateOf(false) }
            Box(Modifier.padding(top = 8.dp).enterStagger(4, clock)) {
                ChipRow {
                    ToolChip(if (testing) "توقف تست" else "تست همه", if (testing) Icons.Outlined.Close else Icons.Outlined.Speed, onTestAll)
                    ToolChip("پینگ TCP", Icons.Outlined.NetworkPing, onTcpAll, enabled = !testing)
                    ToolChip("بهترین", Icons.Outlined.WorkspacePremium, onBest)
                    Box {
                        ToolChip("پاک‌سازی", Icons.Outlined.CleaningServices, { cleanOpen = true })
                        DropdownMenu(cleanOpen, { cleanOpen = false }) {
                            DropdownMenuItem({ SText("حذف کانفیگ‌های خراب") }, { cleanOpen = false; onDead() })
                            DropdownMenuItem({ SText("حذف تکراری‌ها") }, { cleanOpen = false; onDuplicates() })
                        }
                    }
                    ToolChip("انتخاب", Icons.Outlined.Checklist, onSelectMode)
                    if (!free && hasSubs) ToolChip(if (refreshingAll) "در حال به‌روزرسانی…" else "به‌روزرسانی اشتراک‌ها", Icons.Outlined.Refresh, onRefreshAll, enabled = !refreshingAll)
                }
            }
        }
    }
    if (shown.isEmpty()) {
        item(key = "no-match") { Box(Modifier.padding(top = 14.dp)) { ServersEmpty("چیزی با این جستجو پیدا نشد.") } }
    }
    groups.forEach { g ->
        val open = isOpen(g.key, free)
        val rows = if (open) g.rows else emptyList()
        item(key = "g:" + g.key, contentType = "group") {
            val sx = LocalSx.current
            Box(Modifier.padding(top = if (sx.classic) 18.dp else 14.dp).animateRowItem(this, animate)) {
                subHeader(g, if (sx.classic && rows.isNotEmpty()) RowPos.FIRST else RowPos.SINGLE)
            }
        }
        itemsIndexed(rows, key = { _, r -> r.key }, contentType = { _, _ -> "config" }) { i, row ->
            val sx = LocalSx.current
            val pos = when {
                !sx.classic -> RowPos.SINGLE
                i == rows.lastIndex -> RowPos.LAST
                else -> RowPos.MIDDLE
            }
            ConfigRowItem(
                row = row, pos = pos,
                chosen = row.profileId == chosenId,
                connected = row.profileId == connectedId && connectedId.isNotEmpty(),
                selecting = selecting, checked = row.profileId in marked,
                showSource = false,
                onClick = { onRow(row) }, onLongClick = { onLong(row) }, onMore = { onMore(row) },
                onSwipeDelete = { onSwipeDelete(row) }, onSwipeShare = { onSwipeShare(row) },
                modifier = Modifier.padding(top = if (sx.classic) 0.dp else 8.dp).animateRowItem(this, animate),
            )
        }
        if (open && g.rows.isEmpty() && g.total == 0 && (refreshingAll || refreshing != null)) {
            item(key = "gs:" + g.key) {
                // Loading: skeleton rows instead of an empty message while configs are fetched.
                Column(Modifier.padding(top = 8.dp).serversCard()) { repeat(3) { SkeletonRow() } }
            }
        } else if (open && g.rows.isEmpty()) {
            item(key = "ge:" + g.key) {
                Box(Modifier.padding(top = 8.dp)) { ServersEmpty(if (g.total == 0) "این گروه هنوز کانفیگی ندارد؛ به‌روزرسانی را بزنید." else "در این گروه چیزی با این فیلتر نیست.") }
            }
        }
    }
}

/** Placement and fade of list rows, skipped with animations off. */
private fun Modifier.animateRowItem(scope: LazyItemScope, animate: Boolean): Modifier =
    if (animate) with(scope) { this@animateRowItem.animateItem() } else this

@Composable
private fun EmptyMine(onAdd: () -> Unit, onPaste: () -> Unit, onAddSub: () -> Unit) {
    val sx = LocalSx.current
    Column(Modifier.fillMaxWidth().serversCard().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconBox(Icons.Outlined.Key, size = 52.dp)
        Spacer(Modifier.height(12.dp))
        SText("هنوز کانفیگی ندارید", size = 16.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        SText("لینک کانفیگ یا اشتراکی که دارید را کپی کنید و «از کلیپ‌بورد» را بزنید.", size = 13.sp, color = sx.textDim, maxLines = 3, align = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SButton("از کلیپ‌بورد", onPaste, Modifier.weight(1f), icon = Icons.Outlined.ContentPaste)
            SButton("راه‌های دیگر", onAdd, Modifier.weight(1f), primary = false, icon = Icons.Outlined.Add)
        }
        Spacer(Modifier.height(8.dp))
        SButton("افزودن لینک اشتراک", onAddSub, Modifier.fillMaxWidth(), primary = false)
    }
}

/** Items of «کشورها». */
private fun LazyListScope.countriesSection(
    clock: EnterClock,
    animate: Boolean,
    countries: List<CountryGroup>,
    favourites: Set<String>,
    query: String,
    onQuery: (String) -> Unit,
    engineFilter: String?,
    onEngine: (String?) -> Unit,
    expanded: String?,
    onExpand: (String) -> Unit,
    foxySignedIn: Boolean,
    testing: Boolean,
    onSignIn: () -> Unit,
    onPingAll: () -> Unit,
    onStar: (String) -> Unit,
    onRow: (FastRow) -> Unit,
    onEngineExit: (EngineMode, String) -> Unit,
) {
    item(key = "c-search") { Box(Modifier.padding(top = 14.dp).enterStagger(2, clock)) { ServersSearch(query, "جستجوی کشور", onQuery) } }
    item(key = "engines") {
        Box(Modifier.padding(top = 10.dp).enterStagger(3, clock)) {
            ChipRow {
                SChip("همه موتورها", selected = engineFilter == null) { onEngine(null) }
                listOf(EngineMode.XRAY_CF, EngineMode.FOXY_FIREFOX, EngineMode.TOR_WEBTUNNEL, EngineMode.UAC_POW, EngineMode.GEPH).forEach { m ->
                    SChip(m.fa, selected = engineFilter == m.id) { onEngine(if (engineFilter == m.id) null else m.id) }
                }
            }
        }
    }
    if (!foxySignedIn && (engineFilter == null || engineFilter == EngineMode.FOXY_FIREFOX.id)) {
        item(key = "foxy") { Box(Modifier.padding(top = 10.dp).enterStagger(4, clock)) { FoxyBanner(false, onSignIn) } }
    }
    val pickerEngine = EngineMode.byId(engineFilter)?.takeIf { !it.isXray }
    if (pickerEngine != null) item(key = "auto-exit") {
        Row(
            Modifier.padding(top = 10.dp).fillMaxWidth().serversCard(highlight = true).sxClick { onEngineExit(pickerEngine, "") }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBox(Icons.Outlined.Bolt)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SText("خودکار · ${pickerEngine.fa}", size = 15.sp, weight = FontWeight.Bold)
                SText("بدون کشور ثابت؛ سریع‌ترین خروجی همین موتور", size = 12.sp, color = LocalSx.current.textDim, maxLines = 2)
            }
        }
    }
    item(key = "c-head") {
        ServersLabel("کشورها") {
            ToolChip(if (testing) "توقف" else "پینگ همه", if (testing) Icons.Outlined.Close else Icons.Outlined.NetworkPing, onPingAll)
        }
    }
    val q = query.trim()
    val list = countries
        .filter { q.isEmpty() || countryName(it.code).contains(q, true) || countryName(it.code, false).contains(q, true) || it.code.equals(q, true) }
        .sortedBy { if (it.code in favourites) 0 else 1 }
    if (list.isEmpty()) item(key = "c-empty") { ServersEmpty("کشوری پیدا نشد.") }
    itemsIndexed(list, key = { _, g -> "c:" + g.code }, contentType = { _, _ -> "country" }) { i, g ->
        Box(Modifier.padding(top = 8.dp).enterStagger(5 + i, clock).animateRowItem(this, animate)) {
            CountryCard(
                g, g.code in favourites, expanded == g.code, animate,
                onToggle = { onExpand(g.code) }, onStar = { onStar(g.code) },
                onRow = onRow, onEngine = { onEngineExit(it, g.code) },
            )
        }
    }
}

private fun buildCountries(context: Context, rows: List<FastRow>, engineFilter: String?): List<CountryGroup> {
    val filtered = rows.filter { engineFilter == null || it.engine.id == engineFilter }.filter { it.countryCode.length == 2 }
    val byCode = filtered.groupBy { it.countryCode }
    val engineCodes = HashMap<String, MutableList<EngineMode>>()
    if (engineFilter == null || engineFilter == EngineMode.TOR_WEBTUNNEL.id) {
        TorExitCountry.RECOMMENDED.forEach { engineCodes.getOrPut(it.uppercase()) { mutableListOf() } += EngineMode.TOR_WEBTUNNEL }
    }
    if (engineFilter == null || engineFilter == EngineMode.UAC_POW.id) {
        PowRegions.options(emptyList()).forEach { engineCodes.getOrPut(it.uppercase()) { mutableListOf() } += EngineMode.UAC_POW }
    }
    if (engineFilter == null || engineFilter == EngineMode.GEPH.id) {
        // Only the countries this Geph account may use: a free account sees free exits only.
        val geph = com.uacspoofer.mobile.engine.geph.GephStore.get(context).exits.value
        val level = com.uacspoofer.mobile.engine.geph.GephAccount.level(context)
        com.uacspoofer.mobile.engine.geph.GephExits.countries(geph, level).forEach {
            engineCodes.getOrPut(it.code) { mutableListOf() } += EngineMode.GEPH
        }
    }
    val codes = (byCode.keys + engineCodes.keys).distinct()
    return codes.map { CountryGroup(it, byCode[it].orEmpty().sortedBy { r -> r.bestMs ?: Long.MAX_VALUE }, engineCodes[it].orEmpty()) }
        .sortedWith(compareBy({ it.best == null }, { it.best ?: Long.MAX_VALUE }, { countryName(it.code) }))
}

/** File the camera app writes the QR photo to (shared through this app's file provider). */
private fun qrPhotoUri(context: Context): Uri? = runCatching {
    val dir = java.io.File(context.cacheDir, "qr").apply { mkdirs() }
    androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".qrfiles", java.io.File(dir, "scan.jpg"))
}.getOrNull()

internal fun decodeQr(context: Context, uri: Uri): String? = runCatching {
    // Read the size first and decode a camera photo at a power-of-two sample: a 12 MP picture
    // decoded at full size is ~48 MB of RAM just to find a QR code.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = com.uacspoofer.mobile.runtime.BitmapBudget.sampleSize(bounds.outWidth, bounds.outHeight, 1600)
    }
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    val scaled = if (bitmap.width > 1600 || bitmap.height > 1600) {
        val f = 1600f / maxOf(bitmap.width, bitmap.height)
        android.graphics.Bitmap.createScaledBitmap(bitmap, (bitmap.width * f).toInt(), (bitmap.height * f).toInt(), true)
            .also { if (it !== bitmap) bitmap.recycle() }
    } else bitmap
    val pixels = IntArray(scaled.width * scaled.height)
    scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
    scaled.recycle()
    val source = com.google.zxing.RGBLuminanceSource(scaled.width, scaled.height, pixels)
    val hints = mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)
    val reader = com.google.zxing.MultiFormatReader()
    runCatching { reader.decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source)), hints).text }
        .getOrElse { reader.decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.GlobalHistogramBinarizer(source)), hints).text }
}.getOrNull()

@Composable
private fun FoxyBanner(signedIn: Boolean, onSignIn: () -> Unit) {
    val sx = LocalSx.current
    val tone = if (signedIn) sx.good else sx.warn
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(sx.radius.coerceAtMost(20.dp))).background(tone.copy(alpha = 0.10f)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBox(if (signedIn) EngineMode.FOXY_FIREFOX.icon else Icons.Outlined.Info, tint = tone, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        SText("با اکانت فایرفاکس خودتان وارد شوید تا کشورهای موزیلا هم اضافه شوند", size = 13.sp, maxLines = 3, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.clip(RoundedCornerShape(12.dp)).background(sx.warn).sxClick(onSignIn).padding(horizontal = 16.dp, vertical = 8.dp)) {
            SText("ورود", size = 14.sp, weight = FontWeight.Bold, color = Color(0xFF2A1A00))
        }
    }
}

@Composable
private fun CountryCard(
    g: CountryGroup,
    favourite: Boolean,
    open: Boolean,
    animate: Boolean,
    onToggle: () -> Unit,
    onStar: () -> Unit,
    onRow: (FastRow) -> Unit,
    onEngine: (EngineMode) -> Unit,
) {
    val sx = LocalSx.current
    val press = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxWidth().pressScale(press, 0.985f).serversCard()) {
        Row(Modifier.fillMaxWidth().sxClick(press, onToggle).padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            FlagBox(g.code, 28.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SText(countryName(g.code), size = 15.sp, weight = FontWeight.Bold)
                SText("${g.count} مسیر", size = 12.sp, color = sx.textDim)
            }
            if (g.best != null) PingPill(g.best)
            Icon(
                if (favourite) Icons.Outlined.Star else Icons.Outlined.StarBorder, tr("علاقه‌مندی"),
                tint = if (favourite) sx.warn else sx.textFaint,
                modifier = Modifier.size(38.dp).clip(CircleShape).sxClick(onStar).padding(8.dp),
            )
            Icon(Icons.Outlined.ExpandMore, null, tint = sx.textDim, modifier = Modifier.size(24.dp).turnWith(open))
        }
        SxReveal(open) {
            Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp).clip(RoundedCornerShape(sx.radius.coerceAtMost(18.dp))).background(sx.surfaceHigh.copy(alpha = 0.5f))) {
                g.items.forEachIndexed { i, row ->
                    if (i > 0) DividerLine()
                    Row(Modifier.fillMaxWidth().sxClick { onRow(row) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (row.source == RowSource.RUBAH) row.engine.icon else Icons.Outlined.Place, null, tint = sx.textDim, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        SText(if (row.source == RowSource.RUBAH) "موزیلا" else row.title, size = 14.sp, modifier = Modifier.weight(1f))
                        if (row.protocol.isNotEmpty()) ProtocolChip(row.protocol) else SChip(row.engine.fa)
                        Spacer(Modifier.width(6.dp))
                        DelayChip(row)
                    }
                }
                g.engineOnly.forEachIndexed { i, engine ->
                    if (g.items.isNotEmpty() || i > 0) DividerLine()
                    Row(Modifier.fillMaxWidth().sxClick { onEngine(engine) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(engine.icon, null, tint = sx.textDim, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        SText("خروجی ${engine.fa}", size = 14.sp, modifier = Modifier.weight(1f))
                        SText("پینگ بعد از اتصال", size = 11.5.sp, color = sx.textFaint)
                    }
                }
            }
        }
    }
}

/** Free SOCKS proxies, collected only on a tap. */
@Composable
private fun HarvestCard(harvesting: Boolean, progress: String?, onToggle: () -> Unit) {
    val sx = LocalSx.current
    Column(Modifier.fillMaxWidth().serversCard().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBox(Icons.Outlined.Bolt, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SText("پراکسی‌های رایگان SOCKS5", size = 15.sp, weight = FontWeight.Bold)
                SText("فقط با لمس شما (حداکثر ۳ دقیقه)؛ با خروج از صفحه متوقف می‌شود", size = 12.sp, color = sx.textDim, maxLines = 2)
            }
        }
        Spacer(Modifier.height(10.dp))
        SButton(
            text = if (harvesting) "توقف جمع‌آوری" else "جمع‌آوری پراکسی رایگان",
            onClick = onToggle, primary = !harvesting,
            icon = if (harvesting) Icons.Outlined.Close else Icons.Outlined.Bolt,
            modifier = Modifier.fillMaxWidth(),
        )
        if (harvesting) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)), color = sx.accent, trackColor = sx.surfaceHigh)
            progress?.let {
                Spacer(Modifier.height(6.dp))
                SText(it, size = 11.5.sp, color = sx.textDim, maxLines = 2, ltr = true)
            }
        }
    }
}

/** The public free feeds: each can be switched on or off; on ones refresh on their own schedule. */
@Composable
private fun FreeFeedsGroup(subs: List<Subscription>, onChanged: () -> Unit, onToast: (String) -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    var enabledIds by remember {
        mutableStateOf(
            com.uacspoofer.mobile.v2free.FreeConfigFeeds.feeds(context)
                .filter { com.uacspoofer.mobile.v2free.FreeFeedsManager.isEnabled(context, it.id) }
                .map { it.id }
                .toSet(),
        )
    }
    var busyFeeds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var refreshingNow by remember { mutableStateOf(false) }
    val subById = remember(subs) { subs.associateBy { it.id } }
    Column(Modifier.fillMaxWidth()) {
        ServersLabel("منبع‌های رایگان") {
            ToolChip(if (refreshingNow) "در حال دریافت…" else "به‌روزرسانی", Icons.Outlined.Refresh, {
                refreshingNow = true
                scope.launch {
                    val (ok, failed) = com.uacspoofer.mobile.v2free.FreeFeedsManager.refreshEnabledNow(context)
                    refreshingNow = false
                    onChanged()
                    onToast(if (failed == 0) "$ok منبع رایگان به‌روز شد" else "$ok منبع به‌روز شد، $failed ناموفق")
                }
            }, enabled = !refreshingNow)
        }
        Column(Modifier.fillMaxWidth().serversCard()) {
            com.uacspoofer.mobile.v2free.FreeConfigFeeds.feeds(context).forEachIndexed { i, feed ->
                if (i > 0) RowDivider(inset = 14.dp)
                val checked = feed.id in enabledIds
                val busy = feed.id in busyFeeds
                val sub = com.uacspoofer.mobile.v2free.FreeFeedsManager.subscriptionId(context, feed.id)?.let { subById[it] }
                val status = when {
                    busy -> "در حال دریافت…"
                    !checked -> "خاموش"
                    sub != null && sub.lastError != null -> "دریافت ناموفق بود"
                    sub != null -> "${sub.profileIds.size} کانفیگ · ${timeAgoFa(sub.updatedAt)}"
                    else -> "در انتظار به‌روزرسانی"
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SText(feed.name, size = 14.5.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                            if (feed.iranFocused) STag("ایران")
                        }
                        Spacer(Modifier.height(2.dp))
                        if (busy) SkeletonBlock(Modifier.padding(top = 3.dp).fillMaxWidth(0.45f).height(10.dp), 5.dp)
                        else SText(status, size = 12.sp, color = if (sub?.lastError != null && checked) sx.warn else sx.textDim)
                    }
                    Spacer(Modifier.width(8.dp))
                    SToggle(
                        checked = checked,
                        enabled = !busy && !refreshingNow,
                        onChange = { next ->
                            enabledIds = if (next) enabledIds + feed.id else enabledIds - feed.id
                            busyFeeds = busyFeeds + feed.id
                            scope.launch {
                                val ok = com.uacspoofer.mobile.v2free.FreeFeedsManager.toggleFeed(context, feed, next)
                                busyFeeds = busyFeeds - feed.id
                                onChanged()
                                if (next && !ok) onToast("دریافت ${feed.name} ناموفق بود")
                            }
                        },
                    )
                }
            }
        }
    }
}
