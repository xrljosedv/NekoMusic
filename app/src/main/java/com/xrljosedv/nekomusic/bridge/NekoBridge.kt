package com.xrljosedv.nekomusic.bridge

import android.webkit.JavascriptInterface
import com.xrljosedv.nekomusic.MainActivity
import com.xrljosedv.nekomusic.data.AuthStorage
import com.xrljosedv.nekomusic.data.MusicApiEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

class NekoBridge(
    private val activity: MainActivity,
    private val authStorage: AuthStorage,
    private val scope: CoroutineScope
) {

    @JavascriptInterface
    fun getInitData(): String {
        val data = JSONObject()
            .put("user", authStorage.getActiveUser() ?: JSONObject.NULL)
            .put("settings", authStorage.getSettings())
            .put("favorites", authStorage.getFavorites())
            .put("savedAlbums", authStorage.getSavedAlbums())
            .put("playlists", authStorage.getPlaylists())
            .put("history", authStorage.getHistory())
            .put("appName", "NekoMusic")
            .put("version", "2.0.0")
            .put("creator", "José Elber")
            .put("creatorHandle", "@xrljosedv")
        return data.toString()
    }

    @JavascriptInterface
    fun registerEmail(name: String, email: String, password: String): String {
        return authStorage.registerEmail(name, email, password).toString()
    }

    @JavascriptInterface
    fun loginEmail(email: String, password: String): String {
        return authStorage.loginEmail(email, password).toString()
    }

    @JavascriptInterface
    fun loginGithub(username: String, callbackId: String) {
        scope.launch(Dispatchers.IO) {
            val res = MusicApiEngine.fetchGithubUser(username)
            if (res.optBoolean("ok", false)) {
                val user = res.optJSONObject("user")
                if (user != null) {
                    authStorage.saveExternalUser(user)
                }
            }
            activity.deliverAsyncResult(callbackId, res.toString())
        }
    }

    @JavascriptInterface
    fun loginQuick(name: String, email: String, provider: String): String {
        val cleanName = name.trim().ifEmpty { "Invitado Neko" }
        val cleanEmail = email.trim().ifEmpty { "invitado@nekomusic.app" }
        val user = JSONObject()
            .put("id", "nk_q_${System.currentTimeMillis()}")
            .put("name", cleanName)
            .put("email", cleanEmail)
            .put("provider", provider.ifEmpty { "quick" })
            .put("avatar", "")
            .put("bio", "Sesión activa en NekoMusic")
        return authStorage.saveExternalUser(user).toString()
    }

    @JavascriptInterface
    fun logout() {
        authStorage.logout()
    }

    @JavascriptInterface
    fun loadHomeFeed(callbackId: String) {
        scope.launch(Dispatchers.IO) {
            val feed = MusicApiEngine.getHomeFeed()
            activity.deliverAsyncResult(callbackId, feed.toString())
        }
    }

    @JavascriptInterface
    fun searchAll(query: String, callbackId: String) {
        scope.launch(Dispatchers.IO) {
            val results = MusicApiEngine.searchAll(query)
            activity.deliverAsyncResult(callbackId, results.toString())
        }
    }

    @JavascriptInterface
    fun getAlbumDetail(albumId: String, callbackId: String) {
        scope.launch(Dispatchers.IO) {
            val detail = MusicApiEngine.getAlbumDetail(albumId)
            activity.deliverAsyncResult(callbackId, detail.toString())
        }
    }

    @JavascriptInterface
    fun getArtistDetail(artistId: String, artistName: String, callbackId: String) {
        scope.launch(Dispatchers.IO) {
            val detail = MusicApiEngine.getArtistDetail(artistId, artistName)
            activity.deliverAsyncResult(callbackId, detail.toString())
        }
    }

    @JavascriptInterface
    fun getLyrics(title: String, artist: String, album: String, durationSec: Int, callbackId: String) {
        scope.launch(Dispatchers.IO) {
            val lyrics = MusicApiEngine.getLyrics(title, artist, album, durationSec)
            activity.deliverAsyncResult(callbackId, lyrics.toString())
        }
    }

    @JavascriptInterface
    fun playTrack(trackJson: String, queueJson: String, index: Int) {
        activity.runOnUiThread {
            activity.ensureServiceStartedAndPlay(trackJson, queueJson, index)
        }
    }

    @JavascriptInterface
    fun togglePlayPause() {
        activity.runOnUiThread {
            activity.getPlayerService()?.togglePlayPause()
        }
    }

    @JavascriptInterface
    fun seekTo(ms: Long) {
        activity.runOnUiThread {
            activity.getPlayerService()?.seekTo(ms)
        }
    }

    @JavascriptInterface
    fun playNext() {
        activity.runOnUiThread {
            activity.getPlayerService()?.playNext()
        }
    }

    @JavascriptInterface
    fun playPrev() {
        activity.runOnUiThread {
            activity.getPlayerService()?.playPrev()
        }
    }

    @JavascriptInterface
    fun setShuffle(enabled: Boolean) {
        activity.runOnUiThread {
            activity.getPlayerService()?.setShuffle(enabled)
        }
    }

    @JavascriptInterface
    fun setRepeatMode(mode: Int) {
        activity.runOnUiThread {
            activity.getPlayerService()?.setRepeatMode(mode)
        }
    }

    @JavascriptInterface
    fun setPlaybackSpeed(speed: Float) {
        activity.runOnUiThread {
            activity.getPlayerService()?.setPlaybackSpeed(speed)
        }
    }

    @JavascriptInterface
    fun setSleepTimer(minutes: Int) {
        activity.runOnUiThread {
            activity.getPlayerService()?.setSleepTimerMinutes(minutes)
        }
    }

    @JavascriptInterface
    fun setEqualizerPreset(preset: String) {
        activity.runOnUiThread {
            activity.getPlayerService()?.applyEqualizerPreset(preset)
        }
    }

    @JavascriptInterface
    fun saveFavorites(raw: String) {
        authStorage.saveFavorites(raw)
    }

    @JavascriptInterface
    fun saveSavedAlbums(raw: String) {
        authStorage.saveSavedAlbums(raw)
    }

    @JavascriptInterface
    fun savePlaylists(raw: String) {
        authStorage.savePlaylists(raw)
    }

    @JavascriptInterface
    fun saveHistory(raw: String) {
        authStorage.saveHistory(raw)
    }

    @JavascriptInterface
    fun saveSettings(raw: String) {
        authStorage.saveSettings(raw)
    }

    @JavascriptInterface
    fun pickBackgroundImage() {
        activity.runOnUiThread {
            activity.launchBackgroundPicker()
        }
    }

    @JavascriptInterface
    fun resetBackgroundImage() {
        activity.runOnUiThread {
            activity.resetCustomBackground()
        }
    }

    @JavascriptInterface
    fun openExternalUrl(url: String) {
        activity.runOnUiThread {
            activity.openBrowserUrl(url)
        }
    }
}
