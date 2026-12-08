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
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient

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

    init {
        val saved = login
        if (saved == null) screen = Screen.SignIn else loadChannels(saved, firstTime = false)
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
