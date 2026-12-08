/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv

import android.app.Application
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
import app.easytv.update.UpdateChecker
import app.easytv.update.Updater
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient

/** Where an app update is up to. Shown as a big message box over the TV guide. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data class Offer(val update: UpdateChecker.Update) : UpdateState
    data class NeedPermission(val update: UpdateChecker.Update) : UpdateState
    data class Downloading(val percent: Int) : UpdateState
    data object Installing : UpdateState
    data class Problem(val message: String, val update: UpdateChecker.Update?) : UpdateState
}

/** Which of the three screens is showing. There is nothing else in the app. */
sealed interface Screen {
    data object Starting : Screen
    data object SignIn : Screen
    /** Saved login exists but the channels could not be loaded (internet down, provider down). */
    data class CannotConnect(val message: String) : Screen
    data object Guide : Screen
    data class Watching(val channel: Channel) : Screen
}

class TvViewModel(app: Application) : AndroidViewModel(app) {

    private val store = LoginStore(app)
    private val accountApi = AccountApi(http)
    private val playlistApi = PlaylistApi(http)
    private var login: Login? = store.load()

    var screen by mutableStateOf<Screen>(Screen.Starting)
        private set

    // ---- Sign-in screen state ----
    var signingIn by mutableStateOf(false)
        private set
    var signInError by mutableStateOf<String?>(null)
        private set

    // ---- Guide state ----
    var categories by mutableStateOf<List<Category>>(emptyList())
        private set
    private var allChannels: List<Channel> = emptyList()
    var selectedCategoryId by mutableStateOf<String?>(null)
        private set
    var channelsShown by mutableStateOf<List<Channel>>(emptyList())
        private set
    val nowNext = mutableStateMapOf<String, NowNext>()
    /** Goes up when a playlist's guide finishes downloading, so visible rows look again. */
    var guideVersion by mutableStateOf(0)
        private set
    private var playlistGuide: Map<String, List<Programme>> = emptyMap()
    private val guideRequests = Semaphore(4)
    private val inFlight = HashSet<String>()

    val lastChannelId: String? get() = store.lastChannelId

    // ---- Over-the-air updates ----
    private val updateChecker = UpdateChecker(http)
    private val updater = Updater(http)
    var update by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    private var lastUpdateCheck = 0L
    private var lastOffered: UpdateChecker.Update? = null

    init {
        val saved = login
        if (saved == null) screen = Screen.SignIn else loadChannels(saved, firstTime = false)
        checkForUpdate()
        viewModelScope.launch {
            Updater.installFailure.collect { message ->
                if (message != null) {
                    update = UpdateState.Problem(message, lastOffered)
                    Updater.installFailure.value = null
                }
            }
        }
    }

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

    fun signIn(newLogin: Login) {
        if (signingIn) return
        signInError = null
        loadChannels(newLogin, firstTime = true)
    }

    fun retry() {
        login?.let { loadChannels(it, firstTime = false) }
    }

    fun signOut() {
        store.signOut()
        login = null
        allChannels = emptyList()
        categories = emptyList()
        channelsShown = emptyList()
        nowNext.clear()
        playlistGuide = emptyMap()
        signInError = null
        screen = Screen.SignIn
    }

    private fun loadChannels(target: Login, firstTime: Boolean) {
        signingIn = true
        if (!firstTime) screen = Screen.Starting
        viewModelScope.launch {
            try {
                val (channels, cats, guideUrl) = when (target) {
                    is Login.Account -> {
                        accountApi.signIn(target)
                        Triple(accountApi.channels(target), runCatching { accountApi.categories(target) }.getOrDefault(emptyList()), null)
                    }
                    is Login.Playlist -> playlistApi.load(target).let { Triple(it.channels, it.categories, it.guideUrl) }
                }
                if (channels.isEmpty()) throw FriendlyException("Signed in, but your TV service has no channels to show.")

                if (firstTime) store.save(target)
                login = target
                allChannels = channels
                val used = channels.mapNotNull { it.categoryId }.toSet()
                categories = listOf(Category(ALL, "All channels")) + cats.filter { it.id in used }
                val remembered = store.lastCategoryId
                showCategory(if (categories.any { it.id == remembered }) remembered else ALL)
                nowNext.clear()
                screen = Screen.Guide

                if (target is Login.Playlist && guideUrl != null) {
                    val ids = channels.mapNotNull { it.guideId }.toSet()
                    playlistGuide = playlistApi.loadGuide(guideUrl, ids)
                    nowNext.clear()
                    guideVersion++
                }
            } catch (e: FriendlyException) {
                if (firstTime) signInError = e.message else screen = Screen.CannotConnect(e.message.orEmpty())
            } catch (e: Exception) {
                val msg = "Something went wrong. Please try again."
                if (firstTime) signInError = msg else screen = Screen.CannotConnect(msg)
            } finally {
                signingIn = false
            }
        }
    }

    fun showCategory(id: String?) {
        val chosen = id ?: ALL
        selectedCategoryId = chosen
        store.lastCategoryId = chosen
        channelsShown = if (chosen == ALL) allChannels else allChannels.filter { it.categoryId == chosen }
    }

    /** Called by each visible guide row. Fetches "on now / next" once, and again when the show ends. */
    fun ensureNowNext(channel: Channel) {
        val now = System.currentTimeMillis()
        val cached = nowNext[channel.id]
        if (cached != null) {
            val showEnded = cached.now != null && cached.now.endMillis <= now
            val nextStarted = cached.now == null && cached.next != null && cached.next.startMillis <= now
            if (!showEnded && !nextStarted) return
        }
        when (val l = login) {
            is Login.Playlist -> {
                val list = channel.guideId?.let { playlistGuide[it] }.orEmpty().filter { it.endMillis > now }
                nowNext[channel.id] = NowNext(
                    now = list.firstOrNull { it.startMillis <= now },
                    next = list.firstOrNull { it.startMillis > now },
                )
            }
            is Login.Account -> {
                val streamId = channel.accountStreamId ?: return
                if (!inFlight.add(channel.id)) return
                viewModelScope.launch {
                    try {
                        nowNext[channel.id] = guideRequests.withPermit { accountApi.nowNext(l, streamId) }
                    } finally {
                        inFlight.remove(channel.id)
                    }
                }
            }
            null -> Unit
        }
    }

    fun watch(channel: Channel) {
        store.lastChannelId = channel.id
        screen = Screen.Watching(channel)
    }

    /** Channel up / down, like a normal TV. Wraps around at the ends of the list. */
    fun changeChannel(step: Int) {
        val current = (screen as? Screen.Watching)?.channel ?: return
        val list = channelsShown.ifEmpty { allChannels }
        if (list.isEmpty()) return
        val index = list.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
        watch(list[Math.floorMod(index + step, list.size)])
    }

    fun backToGuide() {
        screen = Screen.Guide
        checkForUpdate()
    }

    companion object {
        const val ALL = "__all__"

        val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }
    }
}
