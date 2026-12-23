/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.easytv.data.AccountApi
import app.easytv.data.Category
import app.easytv.data.Channel
import app.easytv.data.FriendlyException
import app.easytv.data.Login
import app.easytv.data.LoginStore
import app.easytv.data.NowNext
import app.easytv.data.PlaylistApi
import app.easytv.data.Programme
import app.easytv.data.Provider
import app.easytv.addons.Addon
import app.easytv.addons.AddonCatalog
import app.easytv.addons.AddonStore
import app.easytv.addons.LinkChecker
import app.easytv.addons.WatchProgressStore
import app.easytv.addons.WatchEntry
import app.easytv.addons.MyListStore
import app.easytv.addons.StremioAccount
import app.easytv.comfort.LockStore
import app.easytv.addons.Episode
import app.easytv.addons.MetaItem
import app.easytv.addons.StreamOption
import app.easytv.addons.StremioClient
import app.easytv.sports.ChannelMatch
import app.easytv.sports.ChannelMatcher
import app.easytv.sports.DefaultLeagues
import app.easytv.sports.Game
import app.easytv.sports.GameState
import app.easytv.sports.SportsApi
import app.easytv.ui.isTelevision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import app.easytv.update.UpdateChecker
import app.easytv.update.Updater
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient

/** Where an app update is up to. Shown as a message box over the TV guide. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data class Offer(val update: UpdateChecker.Update) : UpdateState
    data class NeedPermission(val update: UpdateChecker.Update) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data object Installing : UpdateState
    data class Problem(val message: String, val update: UpdateChecker.Update?) : UpdateState
}

/** Which screen is showing. There is nothing else in the app. */
sealed interface Screen {
    data object Starting : Screen
    data object SignIn : Screen
    /** Saved login exists but the channels could not be loaded (internet down, provider down). */
    data class CannotConnect(val message: String, val detail: String? = null) : Screen
    data object Guide : Screen
    data object Settings : Screen
    /** This device is waiting to receive everything from another device. */
    data object LinkReceive : Screen
    data object Sports : Screen
    data object Movies : Screen
    data class WatchingMovie(val title: String, val stream: StreamOption, val startAtMs: Long = 0L) : Screen
    /** Two to four live channels at once. */
    data object MultiView : Screen
    /** The TV SHOWS tab (the same screen as Movies, showing TV shows). */
    data object Shows : Screen
    data class Watching(val channel: Channel) : Screen
}

/** OpenTV's "Is this a TV or a phone/tablet?" question, asked on the sign-in screen. */
enum class AppMode { TV, PHONE }

/** The two parts of the main menu. */
enum class HomeTab { GUIDE, SPORTS, MOVIES, SHOWS }

/** One row on the Movies tab: a catalog from one add-on. */
data class MovieRow(val addon: Addon, val catalog: AddonCatalog) {
    val key: String get() = "${addon.manifestUrl}|${catalog.type}|${catalog.id}"
}

class TvViewModel(app: Application) : AndroidViewModel(app) {

    private val store = LoginStore(app)
    private val settings = app.getSharedPreferences("easytv_settings", Context.MODE_PRIVATE)
    private val accountApi = AccountApi(http)
    private val playlistApi = PlaylistApi(http)
    private var login: Login? = store.load()
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager

    var screen by mutableStateOf<Screen>(Screen.Starting)
        private set

    // ---- Sign-in screen ----
    var appMode by mutableStateOf(
        // The phone and tablet app is always laid out for touch.
        if (BuildConfig.IS_MOBILE) AppMode.PHONE
        else settings.getString(KEY_MODE, null)?.let { runCatching { AppMode.valueOf(it) }.getOrNull() }
            ?: if (isTelevision(app)) AppMode.TV else AppMode.PHONE,
    )
        private set
    var signingIn by mutableStateOf(false)
        private set
    var signInError by mutableStateOf<String?>(null)
        private set
    var testing by mutableStateOf(false)
        private set
    var testResult by mutableStateOf<String?>(null)
        private set
    var testError by mutableStateOf<String?>(null)
        private set

    // ---- Settings: saved providers ----
    var providers by mutableStateOf(store.providers())
        private set
    var activeProviderId by mutableStateOf(store.active()?.id)
        private set

    // ---- Guide ----
    /** The provider's channel groups (not including "All channels"), hidden ones included. */
    var categories by mutableStateOf<List<Category>>(emptyList())
        private set
    /** Favourite channel ids and hidden group ids, for the provider in use. */
    var favouriteIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var hiddenCategoryIds by mutableStateOf<Set<String>>(emptySet())
        private set
    /** The groups shown in the Live TV list (hidden ones left out). */
    val visibleCategories: List<Category> get() = categories.filter { it.id !in hiddenCategoryIds }
    private var allChannels: List<Channel> = emptyList()
    var selectedCategoryId by mutableStateOf<String>(ALL)
        private set
    var channelsShown by mutableStateOf<List<Channel>>(emptyList())
        private set
    var refreshing by mutableStateOf(false)
        private set

    /** Upcoming programmes per channel id, filled in as rows come into view. */
    val programmes = mutableStateMapOf<String, List<Programme>>()
    private val programmesLoadedAt = HashMap<String, Long>()
    private var playlistGuide: Map<String, List<Programme>> = emptyMap()
    private val guideRequests = Semaphore(4)
    private val inFlight = HashSet<String>()
    /** Goes up whenever the guide is reloaded, so visible rows ask again. */
    var guideVersion by mutableStateOf(0)
        private set
    /** When channels and guide were last loaded (shown in Settings). */
    var lastRefresh by mutableStateOf(0L)
        private set
    private var pendingGuideUrl: String? = null
    private var refreshLoop: Job? = null

    val lastChannelId: String? get() = store.lastChannelId

    // ---- Main menu and Sports Hub ----
    var homeTab by mutableStateOf(HomeTab.GUIDE)
        private set
    private val sportsApi = SportsApi(http)
    /** 0 = today, -1 = yesterday, 1 = tomorrow... */
    var sportsDay by mutableStateOf(0)
        private set
    var sportsGames by mutableStateOf<List<Game>>(emptyList())
        private set
    var sportsLoading by mutableStateOf(false)
        private set
    var sportsError by mutableStateOf<String?>(null)
        private set
    var sportsUpdatedAt by mutableStateOf(0L)
        private set
    /** Rail selection: [SPORTS_LIVE], [SPORTS_ALL] or a league id. */
    var sportsFilter by mutableStateOf(SPORTS_ALL)
        private set
    /** Boxing and MMA events over the coming weeks (looked up at most every 30 minutes). */
    var sportsFights by mutableStateOf<List<Game>>(emptyList())
        private set
    private var fightsLoadedAt = 0L

    /** Channels in the playlist showing each game, keyed by [Game.key]. */
    var sportsMatches by mutableStateOf<Map<String, List<ChannelMatch>>>(emptyMap())
        private set
    private var sportsPoll: Job? = null

    // ---- Stremio add-ons and the Movies tab ----
    val stremio = StremioClient(http)
    val addonStore = AddonStore(app, stremio)
    var addons by mutableStateOf(addonStore.addons.value)
        private set
    var addonBusy by mutableStateOf(false)
        private set
    var addonMessage by mutableStateOf<String?>(null)
        private set
    val catalogItems = mutableStateMapOf<String, List<MetaItem>>()
    private val catalogLoading = HashSet<String>()
    var selectedMovie by mutableStateOf<MetaItem?>(null)
        private set
    var movieStreams by mutableStateOf<List<StreamOption>?>(null)
        private set

    // ---- Over-the-air updates ----
    private val updateChecker = UpdateChecker(http)
    private val updater = Updater(http)
    var update by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    private var lastUpdateCheck = 0L
    private var lastOffered: UpdateChecker.Update? = null



    // ==== Sign in ===============================================================================

    fun chooseMode(mode: AppMode) {
        appMode = mode
        settings.edit().putString(KEY_MODE, mode.name).apply()
    }

    fun signIn(newLogin: Login) {
        if (signingIn) return
        signInError = null
        testResult = null
        testError = null
        loadChannels(newLogin, firstTime = true)
    }

    /** OpenTV's "Test connection": checks the details without saving anything. */
    fun testLogin(candidate: Login, serverIp: String? = null) {
        if (testing) return
        applyServerIp(candidate, serverIp?.takeIf { it.isNotBlank() })
        testing = true
        testResult = null
        testError = null
        signInError = null
        viewModelScope.launch {
            try {
                val count = when (candidate) {
                    is Login.Account -> {
                        accountApi.signIn(candidate)
                        accountApi.channels(candidate).size
                    }
                    is Login.Playlist -> playlistApi.load(candidate).channels.size
                }
                testResult = "Connected — $count channels found."
            } catch (e: FriendlyException) {
                testError = e.message
            } catch (e: Exception) {
                testError = "Something went wrong. Please try again."
            } finally {
                testing = false
                login?.let { applyServerIp(it) } // back to the provider in use
            }
        }
    }

    fun retry() {
        login?.let { loadChannels(it, firstTime = false) }
    }

    private fun syncProviders() {
        providers = store.providers()
        activeProviderId = store.active()?.id
    }

    // ==== Linking another device ================================================================

    /** Where to go back to when the receiving screen is closed without linking. */
    private var beforeLink: Screen = Screen.SignIn

    fun openLinkReceive() {
        beforeLink = screen
        screen = Screen.LinkReceive
    }

    fun closeLinkReceive() {
        screen = beforeLink
    }

    /** Everything this device has: providers, favourites, hidden groups and add-ons. */
    fun linkBundle(): kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(
        mapOf(
            "version" to kotlinx.serialization.json.JsonPrimitive(1),
            "from" to kotlinx.serialization.json.JsonPrimitive(app.easytv.link.LinkReceiver.deviceName()),
            "logins" to store.exportForLink(),
            "addons" to addonStore.exportForLink(),
            "watching" to watchStore.exportForLink(),
            "mylist" to myListStore.exportForLink(),
        ),
    )

    /**
     * Takes in everything another device sent (runs on the receiving server's thread), then
     * opens the TV guide with it. Returns a summary for the screen.
     */
    fun receiveLink(bundle: kotlinx.serialization.json.JsonObject): String {
        val providers = (bundle["logins"] as? kotlinx.serialization.json.JsonObject)?.let { store.importFromLink(it) } ?: 0
        val addonCount = (bundle["addons"] as? kotlinx.serialization.json.JsonObject)?.let { addonStore.importFromLink(it) } ?: 0
        (bundle["watching"] as? kotlinx.serialization.json.JsonObject)?.let { watchStore.importFromLink(it) }
        (bundle["mylist"] as? kotlinx.serialization.json.JsonArray)?.let { myListStore.importFromLink(it) }
        viewModelScope.launch(Dispatchers.Main) { continueWatching = watchStore.entries(); myList = myListStore.items() }
        val from = (bundle["from"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "the other device"
        viewModelScope.launch(Dispatchers.Main) {
            delay(2_500) // let the "All set" message be read
            syncProviders()
            val target = store.load()
            if (target != null) {
                login = target
                loadChannels(target, firstTime = false)
            } else {
                screen = beforeLink
            }
        }
        return "Copied from $from: $providers provider${if (providers == 1) "" else "s"} and $addonCount add-on${if (addonCount == 1) "" else "s"}."
    }

    // ==== Settings ==============================================================================

    fun openSettings() {
        if (lockStore.hasPin && lockStore.lockSettings && !unlocked) {
            askPin("Enter your PIN to open Settings") { openSettings() }
            return
        }
        testResult = null
        testError = null
        screen = Screen.Settings
    }

    fun closeSettings() {
        when {
            store.active() == null -> screen = Screen.SignIn
            allChannels.isNotEmpty() && login == store.load() -> goHome()
            else -> retry()
        }
    }

    /** Adds a provider (id == null) or saves changes to one. Reloads if it's the one in use. */
    fun saveProvider(id: String?, name: String, newLogin: Login, useNow: Boolean, serverIp: String? = null) {
        val old = id?.let { i -> store.providers().firstOrNull { it.id == i } }
        val provider = Provider(
            id = id ?: LoginStore.newId(),
            name = name.trim().ifBlank { LoginStore.defaultName(newLogin) },
            login = newLogin,
            serverIp = serverIp?.trim()?.takeIf { it.isNotEmpty() },
        )
        store.upsert(provider)
        val wasActive = provider.id == store.active()?.id
        if (useNow) store.setActive(provider.id)
        syncProviders()
        if (useNow || (wasActive && (login != newLogin || old?.serverIp != provider.serverIp))) {
            login = provider.login
            loadChannels(provider.login, firstTime = false)
        }
    }

    fun switchProvider(id: String) {
        val provider = store.providers().firstOrNull { it.id == id } ?: return
        store.setActive(id)
        syncProviders()
        login = provider.login
        loadChannels(provider.login, firstTime = false)
    }

    fun deleteProvider(id: String) {
        val wasActive = id == store.active()?.id
        store.delete(id)
        syncProviders()
        if (!wasActive) return
        val next = store.active()
        if (next == null) signOut() else switchProvider(next.id)
    }

    fun signOut() {
        refreshLoop?.cancel()
        store.signOut()
        syncProviders()
        login = null
        allChannels = emptyList()
        categories = emptyList()
        channelsShown = emptyList()
        programmes.clear()
        programmesLoadedAt.clear()
        playlistGuide = emptyMap()
        signInError = null
        testResult = null
        testError = null
        screen = Screen.SignIn
    }

    /** "Trying again (2 of 4)…" while the first connection is being retried; null otherwise. */
    var connectingNote by mutableStateOf<String?>(null)
        private set
    private var loadJob: Job? = null

    private fun loadChannels(target: Login, firstTime: Boolean) {
        signingIn = true
        if (!firstTime) screen = Screen.Starting
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                // A TV often opens the app before its Wi-Fi has finished connecting, so a
                // connection problem is retried a few times (waiting longer each time) before
                // anything is shown. A wrong password or an expired account isn't retried.
                applyServerIp(target)
                var attempt = 1
                while (true) {
                    try {
                        fetchAndApply(target)
                        break
                    } catch (e: FriendlyException) {
                        val worthRetrying = e.cause is java.io.IOException || e.retryable
                        if (!worthRetrying || attempt >= CONNECT_ATTEMPTS) throw e
                        connectingNote = "Connecting… trying again (${attempt + 1} of $CONNECT_ATTEMPTS)"
                        delay(attempt * 3_000L)
                        attempt++
                    }
                }
                if (firstTime && store.providers().none { it.login == target }) store.save(target)
                syncProviders()
                login = target
                goHome()
                startRefreshLoop()
                loadPlaylistGuideIfAny(target)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: FriendlyException) {
                if (firstTime) signInError = e.message + (e.detail?.let { "\n\nDetails: $it" } ?: "")
                else screen = Screen.CannotConnect(e.message.orEmpty(), e.detail)
            } catch (e: Exception) {
                val msg = "Something went wrong. Please try again."
                val detail = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(160)}"
                if (firstTime) signInError = "$msg\n\nDetails: $detail" else screen = Screen.CannotConnect(msg, detail)
            } finally {
                connectingNote = null
                signingIn = false
            }
        }
    }

    /** Points the provider's server name at its saved IP (if any) for every connection. */
    private fun applyServerIp(target: Login, ipOverride: String? = null) {
        app.easytv.net.ServerDns.clear()
        val host = hostOf(target) ?: return
        val saved = store.providers().firstOrNull { it.login == target }
        // A saved provider uses its own setting (even if cleared); a brand-new sign-in uses the
        // address set up for this build, if its server has one.
        val ip = ipOverride ?: if (saved != null) saved.serverIp else PRESET_SERVER_IPS[host.lowercase()]
        app.easytv.net.ServerDns.point(host, ip)
    }

    private fun hostOf(target: Login): String? {
        val raw = when (target) {
            is Login.Account -> AccountApi.normaliseServer(target.server)
            is Login.Playlist -> target.url.trim().let { if (it.contains("://")) it else "http://$it" }
        }
        return runCatching { java.net.URI(raw).host }.getOrNull()
    }

    // When the TV's internet comes back while "Can't connect" is showing, try again by itself.
    private val networkCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            viewModelScope.launch(Dispatchers.Main) {
                if (screen is Screen.CannotConnect) {
                    delay(2_000)
                    if (screen is Screen.CannotConnect) retry()
                }
            }
        }
    }

    override fun onCleared() {
        runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        super.onCleared()
    }

    /** Downloads the channel list and groups and puts them on screen. Throws on failure. */
    private suspend fun fetchAndApply(target: Login) {
        val (channels, cats, guideUrl) = when (target) {
            is Login.Account -> {
                accountApi.signIn(target)
                Triple(
                    accountApi.channels(target),
                    runCatching { accountApi.categories(target) }.getOrDefault(emptyList()),
                    null,
                )
            }
            is Login.Playlist -> playlistApi.load(target).let { Triple(it.channels, it.categories, it.guideUrl) }
        }
        if (channels.isEmpty()) throw FriendlyException("Signed in, but your TV service has no channels to show.")
        pendingGuideUrl = guideUrl
        allChannels = channels
        val used = channels.mapNotNull { it.categoryId }.toSet()
        categories = cats.filter { it.id in used }
        store.active()?.id?.let { pid ->
            favouriteIds = store.favourites(pid)
            hiddenCategoryIds = store.hiddenGroups(pid)
            lockedGroupIds = lockStore.lockedGroups(pid)
        }
        val remembered = store.lastCategoryId ?: selectedCategoryId
        showCategory(
            if (remembered == ALL || remembered == FAVOURITES || visibleCategories.any { it.id == remembered }) remembered else ALL,
            ask = false,
        )
        programmes.clear()
        programmesLoadedAt.clear()
        guideVersion++
        lastRefresh = System.currentTimeMillis()
    }

    private suspend fun loadPlaylistGuideIfAny(target: Login) {
        val url = pendingGuideUrl
        if (target !is Login.Playlist || url == null) return
        val ids = allChannels.mapNotNull { it.guideId }.toSet()
        playlistGuide = playlistApi.loadGuide(url, ids)
        programmes.clear()
        programmesLoadedAt.clear()
        guideVersion++
    }

    // ==== Refreshing channels and guide every 3 hours ===========================================

    private fun startRefreshLoop() {
        refreshLoop?.cancel()
        refreshLoop = viewModelScope.launch {
            while (true) {
                delay(REFRESH_EVERY_MS)
                refreshNow()
            }
        }
    }

    /** Called when the app comes back to the screen: catches up if it slept through a refresh. */
    fun refreshIfStale() {
        if (screen !is Screen.Settings && login != null && lastRefresh > 0 && System.currentTimeMillis() - lastRefresh >= REFRESH_EVERY_MS) {
            refreshNow()
            startRefreshLoop()
        }
    }

    /**
     * Reloads channels, groups and the guide in the background. Whatever is on screen stays put
     * (including a programme being watched); if the provider can't be reached, the old list stays.
     */
    fun refreshNow() {
        val target = login ?: return
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            try {
                fetchAndApply(target)
                loadPlaylistGuideIfAny(target)
            } catch (_: Exception) {
                // Keep showing what we had; the next refresh will try again.
            } finally {
                refreshing = false
            }
        }
    }

    // ==== Guide data ============================================================================

    fun showCategory(id: String) = showCategory(id, ask = true)

    private fun showCategory(id: String, ask: Boolean) {
        if (id != ALL && id != FAVOURITES && isLockedGroup(id) && !unlocked) {
            if (ask) {
                askPin("Enter your PIN to open \"${categories.firstOrNull { it.id == id }?.name ?: "this group"}\"") { showCategory(id, ask = false) }
                return
            }
            if (!unlocked) return showCategory(ALL, ask = false)
        }
        selectedCategoryId = id
        store.lastCategoryId = id
        channelsShown = when (id) {
            // "All channels" leaves out the groups the viewer hid, and locked ones until the PIN is entered.
            ALL -> allChannels.filter { it.categoryId == null || (it.categoryId !in hiddenCategoryIds && (unlocked || !isLockedGroup(it.categoryId))) }
            FAVOURITES -> allChannels.filter { it.id in favouriteIds }
            else -> allChannels.filter { it.categoryId == id }
        }
    }

    // ==== Multi-view =============================================================================

    /** Channels picked for Multi-view (up to 4). */
    val multiView = androidx.compose.runtime.mutableStateListOf<Channel>()
    /** Which Multi-view tile has the sound. */
    var multiAudio by androidx.compose.runtime.mutableIntStateOf(0)

    fun inMultiView(channel: Channel) = multiView.any { it.id == channel.id }

    fun toggleMultiView(channel: Channel) {
        val i = multiView.indexOfFirst { it.id == channel.id }
        if (i >= 0) {
            multiView.removeAt(i)
            if (multiAudio >= multiView.size) multiAudio = 0
        } else if (multiView.size < 4) {
            multiView += channel
        }
    }

    fun openMultiView() {
        if (multiView.size >= 2) { multiAudio = 0; screen = Screen.MultiView }
    }

    fun closeMultiView() = goHome()

    fun clearMultiView() {
        multiView.clear()
        multiAudio = 0
    }

    // ==== Sleep timer ===========================================================================

    /** When Easy TV will switch itself off (0 = timer off). */
    var sleepAt by mutableStateOf(0L)
        private set
    /** The one-minute "turning off soon" message is showing. */
    var sleepWarning by mutableStateOf(false)
        private set
    /** Time's up: the screen closes the app. */
    var sleepNow by mutableStateOf(false)
        private set
    var sleepMenuOpen by mutableStateOf(false)
        private set
    private var sleepJob: Job? = null

    fun openSleepMenu() { sleepMenuOpen = true }
    fun closeSleepMenu() { sleepMenuOpen = false }

    /** 0 turns the timer off. */
    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepWarning = false
        sleepMenuOpen = false
        if (minutes <= 0) { sleepAt = 0L; return }
        sleepAt = System.currentTimeMillis() + minutes * 60_000L
        sleepJob = viewModelScope.launch {
            delay((sleepAt - System.currentTimeMillis() - 60_000L).coerceAtLeast(0L))
            sleepWarning = true
            delay((sleepAt - System.currentTimeMillis()).coerceAtLeast(0L))
            sleepWarning = false
            sleepAt = 0L
            sleepNow = true
        }
    }

    fun sleepDone() { sleepNow = false }

        // ==== PIN lock ==============================================================================

    private val lockStore = LockStore(app)

    /** The PIN was entered recently (stays open for 30 minutes, or until Lock now). */
    private var unlockedUntil by mutableStateOf(0L)
    val unlocked: Boolean get() = !lockStore.hasPin || System.currentTimeMillis() < unlockedUntil

    var hasPin by mutableStateOf(lockStore.hasPin)
        private set
    var lockSettingsOn by mutableStateOf(lockStore.lockSettings)
        private set
    var lockAdultOn by mutableStateOf(lockStore.lockAdult)
        private set
    private var lockedGroupIds by mutableStateOf(store.active()?.id?.let { lockStore.lockedGroups(it) }.orEmpty())

    /** A PIN box on screen: what it's for, and what happens once the right PIN is typed. */
    data class PinPrompt(val title: String, val creating: Boolean, val onSuccess: () -> Unit)
    var pinPrompt by mutableStateOf<PinPrompt?>(null)
        private set

    fun isLockedGroup(id: String?): Boolean {
        if (id == null || !lockStore.hasPin) return false
        if (id in lockedGroupIds) return true
        return lockAdultOn && categories.firstOrNull { it.id == id }?.name?.let(LockStore::looksAdult) == true
    }

    private fun askPin(title: String, then: () -> Unit) {
        pinPrompt = PinPrompt(title, creating = false, onSuccess = then)
    }

    /** Settings: make a new PIN (or change it). */
    fun createPin(then: () -> Unit = {}) {
        pinPrompt = PinPrompt("Choose a 4-digit PIN", creating = true, onSuccess = then)
    }

    /** Returns false if the PIN was wrong. */
    fun submitPin(pin: String): Boolean {
        val prompt = pinPrompt ?: return false
        if (prompt.creating) {
            lockStore.setPin(pin)
            hasPin = true
        } else if (!lockStore.checkPin(pin)) {
            return false
        }
        unlockedUntil = System.currentTimeMillis() + 30 * 60_000L
        pinPrompt = null
        prompt.onSuccess()
        return true
    }

    /** Runs [then] straight away if the PIN was entered recently, or after asking for it. */
    fun requirePin(then: () -> Unit) {
        if (unlocked) then() else askPin("Enter your PIN", then)
    }

        fun cancelPin() {
        pinPrompt = null
    }

    fun lockNow() {
        unlockedUntil = 0L
        if (isLockedGroup(selectedCategoryId)) showCategory(ALL, ask = false) else showCategory(selectedCategoryId, ask = false)
    }

    fun turnOffPin() {
        lockStore.clear()
        hasPin = false
        lockSettingsOn = false
        lockAdultOn = lockStore.lockAdult
        lockedGroupIds = emptySet()
        showCategory(selectedCategoryId, ask = false)
    }

    fun setLockSettings(on: Boolean) { lockStore.lockSettings = on; lockSettingsOn = on }

    fun setLockAdult(on: Boolean) {
        lockStore.lockAdult = on
        lockAdultOn = on
        showCategory(selectedCategoryId, ask = false)
    }

    /** Hold a group in the guide → "Lock with PIN" (makes a PIN first if there isn't one). */
    fun toggleGroupLock(id: String) {
        val pid = store.active()?.id ?: return
        val change = {
            lockedGroupIds = if (id in lockedGroupIds) lockedGroupIds - id else lockedGroupIds + id
            lockStore.setLockedGroups(pid, lockedGroupIds)
            unlockedUntil = 0L
            showCategory(if (selectedCategoryId == id && id in lockedGroupIds) ALL else selectedCategoryId, ask = false)
        }
        when {
            !lockStore.hasPin -> createPin(change)
            unlocked -> change()
            else -> askPin("Enter your PIN") { change() }
        }
    }

    fun isGroupLockedByHand(id: String) = id in lockedGroupIds

    // ==== Favourites and hidden groups ==========================================================

    fun isFavourite(channel: Channel) = channel.id in favouriteIds

    fun toggleFavourite(channel: Channel) {
        val pid = store.active()?.id ?: return
        favouriteIds = if (channel.id in favouriteIds) favouriteIds - channel.id else favouriteIds + channel.id
        store.setFavourites(pid, favouriteIds)
        if (selectedCategoryId == FAVOURITES) showCategory(FAVOURITES)
    }

    fun hideCategory(id: String) {
        val pid = store.active()?.id ?: return
        hiddenCategoryIds = hiddenCategoryIds + id
        store.setHiddenGroups(pid, hiddenCategoryIds)
        showCategory(if (selectedCategoryId == id) ALL else selectedCategoryId)
    }

    fun unhideCategory(id: String) {
        val pid = store.active()?.id ?: return
        hiddenCategoryIds = hiddenCategoryIds - id
        store.setHiddenGroups(pid, hiddenCategoryIds)
        showCategory(selectedCategoryId)
    }

    /** Called by each visible guide row. Loads its schedule once per refresh. */
    fun ensureGuide(channel: Channel) {
        val now = System.currentTimeMillis()
        val loadedAt = programmesLoadedAt[channel.id]
        val list = programmes[channel.id]
        // Load again if never loaded, older than the refresh period, or the schedule has run out.
        val stale = loadedAt == null || now - loadedAt > REFRESH_EVERY_MS ||
            (list != null && list.isNotEmpty() && list.last().endMillis <= now)
        if (!stale) return
        when (val l = login) {
            is Login.Playlist -> {
                programmes[channel.id] = channel.guideId?.let { playlistGuide[it] }.orEmpty().filter { it.endMillis > now }
                programmesLoadedAt[channel.id] = now
            }
            is Login.Account -> {
                val streamId = channel.accountStreamId ?: return
                if (!inFlight.add(channel.id)) return
                viewModelScope.launch {
                    try {
                        programmes[channel.id] = guideRequests.withPermit { accountApi.programmes(l, streamId) }
                        programmesLoadedAt[channel.id] = System.currentTimeMillis()
                    } finally {
                        inFlight.remove(channel.id)
                    }
                }
            }
            null -> Unit
        }
    }

    /** What's on now and next for a channel, or null if its guide hasn't loaded yet. */
    fun nowNext(channel: Channel, now: Long = System.currentTimeMillis()): NowNext? {
        val list = programmes[channel.id] ?: return null
        val upcoming = list.filter { it.endMillis > now }
        return NowNext(
            now = upcoming.firstOrNull { it.startMillis <= now },
            next = upcoming.firstOrNull { it.startMillis > now },
        )
    }

    // ==== Watching ==============================================================================

    fun watch(channel: Channel) {
        store.lastChannelId = channel.id
        screen = Screen.Watching(channel)
    }

    /** Channel up / down. Wraps around at the ends of the list. */
    fun changeChannel(step: Int) {
        val current = (screen as? Screen.Watching)?.channel ?: return
        val list = channelsShown.ifEmpty { allChannels }
        if (list.isEmpty()) return
        val index = list.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
        watch(list[Math.floorMod(index + step, list.size)])
    }

    /** Back from a channel: returns to whichever part of the menu it was opened from. */
    fun backToGuide() {
        goHome()
        checkForUpdate()
    }

    private fun goHome() {
        when (homeTab) {
            HomeTab.SPORTS -> openSports()
            HomeTab.MOVIES -> openMovies()
            HomeTab.SHOWS -> openShows()
            HomeTab.GUIDE -> openGuide()
        }
    }

    // ==== Movies & TV (from Stremio add-ons) ===================================================

    fun openMovies() {
        homeTab = HomeTab.MOVIES
        stopSportsPoll()
        screen = Screen.Movies
    }

    fun openShows() {
        homeTab = HomeTab.SHOWS
        stopSportsPoll()
        screen = Screen.Shows
    }

    /** The Movies or TV Shows screen, whichever of the two was open. */
    private val mediaScreen: Screen get() = if (homeTab == HomeTab.SHOWS) Screen.Shows else Screen.Movies

    /** The movie lists (Movies tab) or TV show lists (TV Shows tab) the installed add-ons offer. */
    fun catalogRows(series: Boolean): List<MovieRow> = addons.flatMap { a ->
        a.catalogs.filter { !it.needsInput && it.type == (if (series) "series" else "movie") }.map { MovieRow(a, it) }
    }

    /** Every movie list, then every TV show list. */
    val movieRows: List<MovieRow>
        get() = catalogRows(series = false) + catalogRows(series = true)

    // ---- Continue watching ----

    private val watchStore = WatchProgressStore(app)

    /** Movies and TV shows you've started, newest first. */
    var continueWatching by mutableStateOf(watchStore.entries())
        private set

    // ---- My List ----

    private val myListStore = MyListStore(app)

    /** Movies and shows saved to watch later, newest first. */
    var myList by mutableStateOf(myListStore.items())
        private set

    fun inMyList(item: MetaItem): Boolean = myList.any { it.id == item.id && it.type == item.type }

    fun toggleMyList(item: MetaItem) {
        if (inMyList(item)) myListStore.remove(item) else myListStore.add(item)
        myList = myListStore.items()
    }

    /** Where you stopped in a movie or episode (position, length), or null. */
    fun watchedSpot(videoId: String): Pair<Long, Long>? = watchStore.spot(videoId)

    /** The show's entry in "Continue watching" (the episode you're up to), if any. */
    fun continueFor(item: MetaItem): WatchEntry? = continueWatching.firstOrNull { it.titleId == item.id && it.type == item.type }

    fun removeFromContinue(entry: WatchEntry) {
        watchStore.remove(entry.key)
        continueWatching = watchStore.entries()
    }

    /** Picks up a "Continue watching" title where it was left. */
    fun resume(entry: WatchEntry) {
        titleHistory.clear()
        val item = MetaItem(entry.titleId, entry.type, entry.name, entry.poster, entry.background, null, null, null, null, emptyList())
        openMovie(item, autoPlay = false)
        val start = if (entry.durationMs > 0 && entry.positionMs < entry.durationMs - 60_000) entry.positionMs else 0L
        playing = Playing(item, entry.videoId, entry.episodeLabel)
        play(entry.type, entry.videoId, if (entry.isSeries) "${entry.name} · ${entry.episodeLabel ?: ""}" else entry.name, start)
    }

    /** What's playing now, so its spot can be remembered. */
    private data class Playing(val item: MetaItem, val videoId: String, val episodeLabel: String?)
    private var playing: Playing? = null

    /** The movie or episode id that's playing, for the player to label its saves with. */
    fun playingVideoId(): String? = playing?.videoId

    /** Called by the player every few seconds and when it closes. */
    fun saveMovieProgress(positionMs: Long, durationMs: Long, videoId: String? = null) {
        val p = playing ?: return
        // The player closing after "Play next episode" must not save onto the new episode.
        if (videoId != null && videoId != p.videoId) return
        if (durationMs <= 0 || positionMs < 30_000) return
        if (positionMs >= durationMs * 0.93 || durationMs - positionMs < 90_000) {
            markFinished()
            return
        }
        val item = selectedMovie?.takeIf { it.id == p.item.id } ?: p.item
        watchStore.save(
            WatchEntry(
                titleId = item.id, type = item.type, name = item.name, poster = item.poster, background = item.background,
                videoId = p.videoId, episodeLabel = p.episodeLabel, positionMs = positionMs, durationMs = durationMs,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        continueWatching = watchStore.entries()
    }

    /** Watched to the end: a movie leaves the list; a show moves on to its next episode. */
    fun markFinished() {
        val p = playing ?: return
        val item = selectedMovie?.takeIf { it.id == p.item.id } ?: p.item
        val next = if (item.isSeries) {
            val sorted = item.episodes.sortedWith(compareBy<Episode>({ it.season == 0 }, { it.season }, { it.episode }))
            val i = sorted.indexOfFirst { it.id == p.videoId }
            sorted.getOrNull(i + 1)?.takeIf { i >= 0 }?.let { ep ->
                WatchEntry(
                    titleId = item.id, type = item.type, name = item.name, poster = item.poster, background = item.background,
                    videoId = ep.id, episodeLabel = episodeLabel(ep), positionMs = 0L, durationMs = 0L,
                    updatedAt = System.currentTimeMillis(),
                )
            }
        } else null
        watchStore.finished(item.type, item.id, p.videoId, next)
        continueWatching = watchStore.entries()
    }

    /** The episode after the one playing, if a show's episode is playing and there is one. */
    fun nextEpisode(): Episode? {
        val p = playing ?: return null
        val show = selectedMovie?.takeIf { it.id == p.item.id && it.isSeries } ?: return null
        val sorted = show.episodes.sortedWith(compareBy<Episode>({ it.season == 0 }, { it.season }, { it.episode }))
        val i = sorted.indexOfFirst { it.id == p.videoId }
        return if (i >= 0) sorted.getOrNull(i + 1) else null
    }

    fun nextEpisodeLabel(): String? = nextEpisode()?.let(::episodeLabel)

    /** Auto-play: this episode is done, start the next one (it plays from the beginning). */
    fun playNextEpisode() {
        val next = nextEpisode() ?: return
        markFinished()
        screen = mediaScreen
        playEpisode(next, fromStart = true)
    }

    private fun episodeLabel(ep: Episode) = "S${ep.season} E${ep.episode} · ${ep.title}"

    /** A movie you'd started: where it was left, offered as "Resume" on its page. */
    var resumeOfferMs by mutableStateOf(0L)
        private set

    /** Plays the open movie, from the start or from where it was left. */
    fun playMovie(fromStart: Boolean) {
        val item = selectedMovie ?: return
        playing = Playing(item, item.id, null)
        play("movie", item.id, item.name, if (fromStart) 0L else resumeOfferMs)
    }

    fun ensureCatalog(row: MovieRow) {
        if (catalogItems.containsKey(row.key) || !catalogLoading.add(row.key)) return
        viewModelScope.launch {
            try {
                catalogItems[row.key] = withContext(Dispatchers.IO) { runCatching { stremio.catalog(row.addon, row.catalog) }.getOrDefault(emptyList()) }
            } finally {
                catalogLoading.remove(row.key)
            }
        }
    }

    // ---- Search ----

    var searchQuery by mutableStateOf("")
        private set
    var searching by mutableStateOf(false)
        private set
    /** Search results, movies and TV shows, or null when not searching. */
    var searchMovies by mutableStateOf<List<MetaItem>?>(null)
        private set
    var searchShows by mutableStateOf<List<MetaItem>?>(null)
        private set
    private var searchJob: Job? = null

    /** Searches every add-on that can search, for movies and TV shows at once. */
    fun search(query: String) {
        val q = query.trim()
        searchQuery = q
        searchJob?.cancel()
        if (q.isEmpty()) { clearSearch(); return }
        searching = true
        val current = addons
        searchJob = viewModelScope.launch {
            val results = withContext(Dispatchers.IO) {
                current.flatMap { a -> a.catalogs.filter { it.supportsSearch && (it.type == "movie" || it.type == "series") }.map { a to it } }
                    .map { (a, c) -> async { runCatching { stremio.catalog(a, c, q) }.getOrDefault(emptyList()) } }
                    .awaitAll().flatten()
                    .distinctBy { it.type + ":" + it.id }
            }
            searchMovies = results.filter { it.type == "movie" }
            searchShows = results.filter { it.type == "series" }
            searching = false
            // "You might also like": titles similar to the best match.
            val top = if (homeTab == HomeTab.SHOWS) searchShows?.firstOrNull() ?: searchMovies?.firstOrNull()
            else searchMovies?.firstOrNull() ?: searchShows?.firstOrNull()
            searchSuggestFor = top
            if (top != null) loadSimilar(top, cacheKey = "search:" + q.lowercase() + ":" + similarKey(top), exclude = results.map { it.id }.toSet())
        }
    }

    /** The search result "You might also like" is based on. */
    var searchSuggestFor by mutableStateOf<MetaItem?>(null)
        private set

    fun searchSuggestKey(): String? = searchSuggestFor?.let { "search:" + searchQuery.lowercase() + ":" + similarKey(it) }

    fun clearSearch() {
        searchJob?.cancel()
        searchSuggestFor = null
        searching = false
        searchQuery = ""
        searchMovies = null
        searchShows = null
    }

    // ---- A title's page, and playing it ----

    /** "Getting it ready…" while a source is being found in the background; null otherwise. */
    var movieAutoStatus by mutableStateOf<String?>(null)
        private set
    /** Why nothing played (no sources, only torrents, nothing answered); null when fine. */
    var movieProblem by mutableStateOf<String?>(null)
        private set
    /** A short message on the player ("That one didn't play — trying another…"). */
    var movieNotice by mutableStateOf<String?>(null)
        private set
    private var autoPlayJob: Job? = null
    /** Sources in the order they'll be tried for what's playing, and how many have been tried. */
    private var movieQueue: List<StreamOption> = emptyList()
    private var movieAttempts = 0
    private var playingTitle = ""
    /** What the last "play" was for, so "Try again" can repeat it. */
    private var lastRequest: Triple<String, String, String>? = null
    private var lastStartAt = 0L

    /**
     * Opens a movie or TV show page. A movie starts getting ready to play straight away, unless
     * it was started before: then its page offers "Resume" and "Start over".
     */
    fun openMovie(item: MetaItem) {
        titleHistory.clear()
        openMovie(item, autoPlay = true)
    }

    // ---- "More like this" ----

    /** Titles like a movie or show (or like the top search result), by its key. */
    val similarItems = androidx.compose.runtime.mutableStateMapOf<String, List<MetaItem>>()
    private val similarLoading = mutableSetOf<String>()
    /** Pages opened from "More like this", so Back returns to the one before. */
    private val titleHistory = ArrayDeque<MetaItem>()

    fun similarKey(item: MetaItem) = "${item.type}:${item.id}"

    /** Opens a suggested title without playing it straight away, so you can look first. */
    fun openSuggestion(item: MetaItem) {
        selectedMovie?.let { titleHistory.addLast(it) }
        openMovie(item, autoPlay = false)
    }

    private fun loadSimilar(item: MetaItem, cacheKey: String = similarKey(item), exclude: Set<String> = emptySet()) {
        if (similarItems.containsKey(cacheKey) || !similarLoading.add(cacheKey)) return
        val current = addons
        viewModelScope.launch {
            try {
                similarItems[cacheKey] = withContext(Dispatchers.IO) { runCatching { findSimilar(current, item, exclude) }.getOrDefault(emptyList()) }
            } finally {
                similarLoading.remove(cacheKey)
            }
        }
    }

    /**
     * Stremio add-ons have no "similar titles" list, so: ask each add-on's list for the same
     * genres (Cinemeta's popular lists can be narrowed by genre), then put the titles sharing
     * the most genres first. Without genre lists, the add-ons' usual lists are used instead.
     */
    private suspend fun findSimilar(current: List<Addon>, item: MetaItem, exclude: Set<String>): List<MetaItem> = coroutineScope {
        val genres = item.genres.take(3)
        val wanted = genres.map { it.lowercase() }.toSet()
        val queries = buildList {
            for (a in current) {
                val lists = a.catalogs.filter { it.type == item.type && it.genreOptions.isNotEmpty() }
                for (g in genres.take(2)) {
                    val c = lists.firstOrNull { c -> c.genreOptions.any { it.equals(g, ignoreCase = true) } } ?: continue
                    val option = c.genreOptions.first { it.equals(g, ignoreCase = true) }
                    add(async { runCatching { stremio.catalog(a, c, genre = option) }.getOrDefault(emptyList()) })
                }
            }
        }
        var pool = queries.awaitAll().flatten()
        if (pool.isEmpty()) {
            pool = current.flatMap { a -> a.catalogs.filter { it.type == item.type && !it.needsInput }.take(2).map { a to it } }
                .map { (a, c) -> async { runCatching { stremio.catalog(a, c) }.getOrDefault(emptyList()) } }
                .awaitAll().flatten()
        }
        val seen = HashMap<String, Int>()
        pool.forEach { seen.merge(it.id, 1, Int::plus) }
        pool.asSequence()
            .filter { it.id != item.id && it.id !in exclude && it.poster != null }
            .distinctBy { it.id }
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<MetaItem>> { v -> v.value.genres.count { it.lowercase() in wanted } }
                    .thenByDescending { seen[it.value.id] ?: 0 }
                    .thenBy { it.index },
            )
            .map { it.value }
            .take(20)
            .toList()
    }

    private fun openMovie(item: MetaItem, autoPlay: Boolean) {
        autoPlayJob?.cancel()
        movieAutoStatus = null
        movieProblem = null
        val saved = if (item.isSeries) null else watchStore.spot(item.id)?.first
        resumeOfferMs = saved ?: 0L
        selectedMovie = item
        movieStreams = null
        val current = addons
        viewModelScope.launch {
            val details = withContext(Dispatchers.IO) {
                current.filter { it.serves("meta", item.type, item.id) }.firstNotNullOfOrNull { a ->
                    runCatching { stremio.meta(a, item.type, item.id) }.getOrNull()?.takeIf { !item.isSeries || it.episodes.isNotEmpty() }
                }
            }
            if (details != null && selectedMovie?.id == item.id) {
                selectedMovie = details.copy(poster = details.poster ?: item.poster, type = item.type)
            }
            if (selectedMovie?.id == item.id) loadSimilar(selectedMovie ?: item)
        }
        if (autoPlay && !item.isSeries && resumeOfferMs == 0L) playMovie(fromStart = true)
    }

    /** Plays one episode of the open TV show, from where it was left if it was started. */
    fun playEpisode(episode: Episode, fromStart: Boolean = false) {
        val show = selectedMovie ?: return
        val spot = watchStore.spot(episode.id)
        val start = if (!fromStart && spot != null && (spot.second == 0L || spot.first < spot.second - 60_000)) spot.first else 0L
        playing = Playing(show, episode.id, episodeLabel(episode))
        play("series", episode.id, "${show.name} · ${episodeLabel(episode)}", start)
    }

    /** "Continue S1 E3" on a show's page: the episode you're up to. */
    fun continueShow() {
        val show = selectedMovie ?: return
        val entry = continueFor(show) ?: return
        val ep = show.episodes.firstOrNull { it.id == entry.videoId }
        if (ep != null) playEpisode(ep) else resume(entry)
    }

    fun retryPlay() {
        lastRequest?.let { (type, id, title) -> play(type, id, title, lastStartAt) }
    }

    /**
     * Everything happens out of sight: ask every add-on for sources, put them in a sensible order,
     * check which ones answer, and play the first that does.
     */
    private fun play(type: String, id: String, title: String, startAtMs: Long = 0L) {
        chosenByHand = false
        linkPickerOpen = false
        triedLinks.clear()
        lastRequest = Triple(type, id, title)
        lastStartAt = startAtMs
        autoPlayJob?.cancel()
        movieProblem = null
        movieAutoStatus = "Getting it ready…"
        val current = addons
        autoPlayJob = viewModelScope.launch {
            val streams = withContext(Dispatchers.IO) {
                current.filter { it.serves("stream", type, id) }.map { a ->
                    async { runCatching { stremio.streams(a, type, id) }.getOrDefault(emptyList()) }
                }.awaitAll().flatten()
            }
            movieStreams = streams
            val ranked = LinkChecker.rank(streams.filter { it.playable })
            movieQueue = ranked
            movieAttempts = 0
            playingTitle = title
            if (ranked.isEmpty()) {
                movieAutoStatus = null
                val torrents = streams.count { it.isTorrent }
                movieProblem = when {
                    torrents > 0 -> "Only torrent sources were found, and Easy TV can't play torrents. An add-on with direct web links is needed."
                    current.none { a -> a.resources.any { it.name == "stream" } } ->
                        "Your add-ons only list titles; none of them provides something to play. Add an add-on that provides sources in Settings."
                    else -> "Nothing to play was found for this one."
                }
                return@launch
            }
            val first = findWorking(ranked, startAt = 0)
            movieAutoStatus = null
            if (first != null) startMovie(first) else movieProblem = "None of the sources answered just now. Try again in a little while."
        }
    }

    private suspend fun findWorking(queue: List<StreamOption>, startAt: Int): StreamOption? = coroutineScope {
        val candidates = queue.drop(startAt).take(12)
        if (candidates.isEmpty()) return@coroutineScope null
        val gate = Semaphore(4)
        val checks = candidates.map { s -> async { gate.withPermit { LinkChecker.works(http, s) } } }
        for ((i, check) in checks.withIndex()) {
            if (check.await()) {
                checks.drop(i + 1).forEach { it.cancel() }
                return@coroutineScope candidates[i]
            }
        }
        null
    }

    fun closeMovie() {
        // Came here from "More like this": go back to the title before.
        titleHistory.removeLastOrNull()?.let { previous ->
            openMovie(previous, autoPlay = false)
            return
        }
        autoPlayJob?.cancel()
        movieAutoStatus = null
        movieProblem = null
        selectedMovie = null
        movieStreams = null
    }

    private fun startMovie(stream: StreamOption) {
        movieAttempts++
        if (stream.url !in triedLinks) triedLinks += stream.url
        // After a fallback, carry on from wherever the last source got to.
        val start = playing?.let { watchStore.spot(it.videoId)?.first }?.takeIf { it > lastStartAt } ?: lastStartAt
        screen = Screen.WatchingMovie(playingTitle, stream, start)
    }

    /**
     * The player couldn't play a source: like Nuvio's stream fallback, quietly move on to the next
     * working source, up to 5 tries. Returns false when there's nothing left to try.
     */
    fun moviePlaybackFailed(failed: StreamOption): Boolean {
        if (chosenByHand) return false
        if (movieAttempts >= 5) return false
        val index = movieQueue.indexOf(failed)
        if (index < 0 || index >= movieQueue.lastIndex) return false
        movieNotice = "That one didn't play — trying another…"
        autoPlayJob?.cancel()
        autoPlayJob = viewModelScope.launch {
            val next = findWorking(movieQueue, startAt = index + 1)
            if (next != null) {
                startMovie(next)
            } else {
                movieNotice = null
                movieProblem = "None of the other sources worked. Try again in a little while."
                screen = mediaScreen
            }
        }
        return true
    }

    // ---- Choosing a link yourself (when auto-play couldn't find one that works) ----

    /** The list of links is open. */
    var linkPickerOpen by mutableStateOf(false)
        private set
    /** Links already tried for what's playing (so the list can say "didn't play"). */
    val triedLinks = androidx.compose.runtime.mutableStateListOf<String>()
    /** A link chosen by hand doesn't jump to another one if it fails. */
    private var chosenByHand = false

    /** Every link found for what you tried to play, best first (torrents left out: they can't play). */
    val pickableLinks: List<StreamOption> get() = LinkChecker.rank(movieStreams.orEmpty().filter { it.playable })

    /** What the links are for ("Movie name", or "Show · S1 E3 · Title"). */
    val linkPickerTitle: String get() = playingTitle

    fun openLinkPicker() {
        if (pickableLinks.isNotEmpty()) linkPickerOpen = true
    }

    fun closeLinkPicker() {
        linkPickerOpen = false
    }

    fun playChosenLink(stream: StreamOption) {
        autoPlayJob?.cancel()
        linkPickerOpen = false
        movieProblem = null
        movieAutoStatus = null
        movieNotice = null
        chosenByHand = true
        startMovie(stream)
    }

    fun clearMovieNotice() {
        movieNotice = null
    }

    fun stopMovie() {
        autoPlayJob?.cancel()
        movieAutoStatus = null
        movieNotice = null
        screen = mediaScreen
        val selected = selectedMovie
        if (selected != null && !selected.isSeries) resumeOfferMs = watchStore.spot(selected.id)?.first ?: 0L
    }

    // ==== Add-ons ===============================================================================

    fun installAddon(url: String) {
        if (addonBusy) return
        addonBusy = true
        addonMessage = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { addonStore.install(url) }
            addonMessage = result.fold({ "Added ${it.name}." }, { it.message ?: "Couldn't add that add-on." })
            addonBusy = false
        }
    }

    fun removeAddon(manifestUrl: String) {
        viewModelScope.launch(Dispatchers.IO) { addonStore.remove(manifestUrl) }
    }

    /** Re-reads every add-on's manifest and reloads the Movies tab. */
    fun refreshAddons() {
        if (addonBusy) return
        addonBusy = true
        addonMessage = null
        viewModelScope.launch {
            val total = addons.size
            val updated = withContext(Dispatchers.IO) {
                // Signed in to Stremio: pick up add-ons added to the account since last time.
                if (stremioAccount.email != null) stremioAccount.addons().onSuccess { addonStore.addFromAccount(it) }
                addonStore.refreshAll()
            }
            catalogItems.clear()
            addonMessage = if (total == 0) "No add-ons installed yet." else "Refreshed $updated of $total add-ons."
            addonBusy = false
        }
    }

    // ---- Stremio account ----

    private val stremioAccount = StremioAccount(app, http)

    /** The Stremio account signed in on this device, or null. */
    var stremioEmail by mutableStateOf(stremioAccount.email)
        private set
    var stremioBusy by mutableStateOf(false)
        private set
    /** The last result, and whether it was a problem. */
    var stremioMessage by mutableStateOf<Pair<String, Boolean>?>(null)
        private set

    /** Signs in and brings over the account's add-ons. */
    fun stremioSignIn(email: String, password: String) {
        if (stremioBusy) return
        stremioBusy = true
        stremioMessage = null
        viewModelScope.launch {
            val message = withContext(Dispatchers.IO) { stremioSignInNow(email, password) }
            stremioMessage = message
            stremioBusy = false
        }
    }

    /** The same, for the phone page (already on a background thread). */
    fun stremioSignInNow(email: String, password: String): Pair<String, Boolean> {
        if (email.isBlank() || password.isEmpty()) return "Enter your Stremio email and password." to true
        stremioAccount.signIn(email, password)?.let { return it to true }
        viewModelScope.launch(Dispatchers.Main) { stremioEmail = stremioAccount.email }
        return syncStremioNow()
    }

    /** Fetches the account's add-ons again (new ones are added; nothing is removed). */
    fun stremioSync() {
        if (stremioBusy) return
        stremioBusy = true
        stremioMessage = null
        viewModelScope.launch {
            stremioMessage = withContext(Dispatchers.IO) { syncStremioNow() }
            stremioBusy = false
        }
    }

    private fun syncStremioNow(): Pair<String, Boolean> {
        val list = stremioAccount.addons().getOrElse { return (it.message ?: "Couldn't get your Stremio add-ons.") to true }
        val added = addonStore.addFromAccount(list)
        viewModelScope.launch(Dispatchers.Main) { catalogItems.clear(); similarItems.clear() }
        return when {
            list.isEmpty() -> "Signed in, but there are no add-ons on this Stremio account yet." to false
            added == 0 -> "All ${list.size} add-ons from Stremio are here and up to date." to false
            else -> "Added $added add-on${if (added == 1) "" else "s"} from Stremio (${list.size} on the account)." to false
        }
    }

    /** Signs out. The add-ons already brought over stay. */
    fun stremioSignOut() {
        viewModelScope.launch(Dispatchers.IO) { stremioAccount.signOut() }
        stremioEmail = null
        stremioMessage = "Signed out of Stremio. Your add-ons are still here; remove any you don't want in Settings." to false
    }

    // ==== Main menu: TV GUIDE / SPORTS HUB =====================================================

    fun openGuide() {
        homeTab = HomeTab.GUIDE
        stopSportsPoll()
        screen = Screen.Guide
    }

    fun openSports() {
        homeTab = HomeTab.SPORTS
        screen = Screen.Sports
        startSportsPoll()
    }

    fun filterSports(filter: String) {
        sportsFilter = filter
    }

    fun changeSportsDay(delta: Int) {
        val day = (sportsDay + delta).coerceIn(-3, 7)
        if (day == sportsDay) return
        sportsDay = day
        sportsGames = emptyList()
        sportsMatches = emptyMap()
        refreshSports()
    }

    /** Scores update every minute while the Sports Hub is on screen. */
    private fun startSportsPoll() {
        sportsPoll?.cancel()
        sportsPoll = viewModelScope.launch {
            while (true) {
                loadSports()
                delay(60_000)
            }
        }
    }

    private fun stopSportsPoll() {
        sportsPoll?.cancel()
        sportsPoll = null
    }

    fun refreshSports() {
        if (screen == Screen.Sports) startSportsPoll() else viewModelScope.launch { loadSports() }
    }

    private suspend fun loadSports() {
        sportsLoading = true
        try {
            val games = sportsApi.games(DefaultLeagues, sportsDay)
            sportsGames = games
            val anyFightLive = sportsFights.any { it.state == GameState.LIVE }
            if (System.currentTimeMillis() - fightsLoadedAt > (if (anyFightLive) 2 else 30) * 60_000L) {
                sportsFights = sportsApi.fights()
                fightsLoadedAt = System.currentTimeMillis()
            }
            val fights = sportsFights
            sportsError = null
            sportsUpdatedAt = System.currentTimeMillis()
            // Match games to channels off the main thread: big playlists have thousands of channels.
            val channels = allChannels
            val guideCache = HashMap(programmes)
            val playlist = playlistGuide
            sportsMatches = withContext(Dispatchers.Default) {
                val matcher = ChannelMatcher(channels)
                (games.filter { it.state != GameState.POST || sportsDay < 0 } + fights.filter { it.state != GameState.POST })
                    .associate { game ->
                        game.key to matcher.match(game) { c -> guideCache[c.id] ?: c.guideId?.let { playlist[it] } }
                    }
            }
        } catch (e: Exception) {
            sportsError = "Couldn't load scores. Check the internet connection."
        } finally {
            sportsLoading = false
        }
    }

    // ==== Updates ===============================================================================

    /** Looks for a new version at most every 6 hours. Never interrupts someone watching. */
    fun checkForUpdate() {
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheck < 6 * 60 * 60 * 1000L) return
        lastUpdateCheck = now
        viewModelScope.launch {
            val found = updateChecker.check() ?: return@launch
            if (update is UpdateState.Idle) update = UpdateState.Offer(found)
        }
    }

    fun updateNow(found: UpdateChecker.Update) {
        val app = getApplication<Application>()
        lastOffered = found
        if (!updater.canInstall(app)) {
            update = UpdateState.NeedPermission(found)
            return
        }
        update = UpdateState.Downloading(0)
        viewModelScope.launch {
            try {
                var lastPercent = -1
                updater.install(app, found) { fraction ->
                    val percent = (fraction * 100).toInt().coerceIn(0, 100)
                    if (percent != lastPercent) {
                        lastPercent = percent
                        update = UpdateState.Downloading(percent)
                    }
                }
                update = UpdateState.Installing
            } catch (e: Exception) {
                update = UpdateState.Problem(
                    "The update couldn't be downloaded. Please check the internet and try again.",
                    found,
                )
            }
        }
    }

    fun openInstallPermission() = updater.openInstallPermissionSettings(getApplication<Application>())

    /** "Not now": ask again next time the app is started. */
    fun updateLater() {
        update = UpdateState.Idle
    }

    // Startup runs last, after every property above has been set up.
    init {
        val saved = login
        if (saved == null) screen = Screen.SignIn else loadChannels(saved, firstTime = false)
        checkForUpdate()
        runCatching { connectivity?.registerDefaultNetworkCallback(networkCallback) }
        // Pre-installed add-ons (Cinemeta and Streaming Catalogs), fetched on first start.
        viewModelScope.launch(Dispatchers.IO) { addonStore.installDefaults(AddonStore.DEFAULT_ADDONS) }
        viewModelScope.launch {
            addonStore.addons.collect { list ->
                addons = list
                catalogItems.keys.retainAll(list.flatMap { a -> a.catalogs.map { MovieRow(a, it).key } }.toSet())
            }
        }
        viewModelScope.launch {
            Updater.installFailure.collect { message ->
                if (message != null) {
                    update = UpdateState.Problem(message, lastOffered)
                    Updater.installFailure.value = null
                }
            }
        }
    }

    companion object {
        const val ALL = "__all__"
        const val FAVOURITES = "__favourites__"
        const val SPORTS_ALL = "__all_games__"
        const val SPORTS_LIVE = "__live__"
        const val SPORTS_FIGHTS = "__fights__"
        private const val KEY_MODE = "app_mode"
        /** Channels and guide are reloaded this often. */
        val REFRESH_EVERY_MS = TimeUnit.HOURS.toMillis(3)
        private const val CONNECT_ATTEMPTS = 4
        /** Server names pointed at a fixed IP for this build (see LoginStore.applyPresets). */
        private val PRESET_SERVER_IPS = mapOf("ezpz928.com" to "152.233.94.39")

        val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dns(app.easytv.net.ServerDns)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }
    }
}
