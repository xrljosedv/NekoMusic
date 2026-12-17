package com.xrljosedv.nekomusic.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

object MusicApiEngine {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val fastClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

    private val pipedInstances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi.adminforge.de",
        "https://api.piped.private.coffee",
        "https://pipedapi.drgns.space",
        "https://api.piped.yt",
        "https://pipedapi.owo.si",
        "https://pipedapi.ducks.party",
        "https://pipedapi.r4fo.com"
    )

    private val invidiousInstances = listOf(
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://yt.artemislena.eu"
    )

    private val blockedBrandRegex = Regex(
        """(?i)\b(youtube|spotify|soundcloud|deezer|itunes|apple music|audius|piped|invidious|vevo)\b"""
    )
    private val multiSpaceRegex = Regex("""\s{2,}""")
    private val nonAlphaNumRegex = Regex("""[^a-z0-9]""")
    private val parenCleanupRegex = Regex("""\(.*?\)|\[.*?\]""")

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun cleanBrandText(text: String): String {
        val noBrand = blockedBrandRegex.replace(text, "")
        val collapsed = multiSpaceRegex.replace(noBrand, " ").trim()
        return collapsed.ifEmpty { "NekoMusic" }
    }

    private fun getString(
        url: String,
        extraHeaders: Map<String, String> = emptyMap(),
        fast: Boolean = false
    ): String? {
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
            extraHeaders.forEach { (k, v) -> builder.header(k, v) }
            val http = if (fast) fastClient else client
            http.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizeKey(a: String, b: String): String {
        val p1 = nonAlphaNumRegex.replace(a.lowercase(Locale.ROOT), "").take(24)
        val p2 = nonAlphaNumRegex.replace(b.lowercase(Locale.ROOT), "").take(18)
        return "$p1|$p2"
    }

    suspend fun searchAll(query: String): JSONObject = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) {
            return@withContext JSONObject()
                .put("tracks", JSONArray())
                .put("albums", JSONArray())
                .put("artists", JSONArray())
        }

        coroutineScope {
            val t1 = async { fetchTracksPrimary(q, 30) }
            val t2 = async { fetchTracksSecondary(q, 25) }
            val t3 = async { fetchTracksOpen(q, 18) }
            val alb1 = async { fetchAlbumsPrimary(q, 18) }
            val alb2 = async { fetchAlbumsSecondary(q, 14) }
            val art1 = async { fetchArtistsPrimary(q, 16) }

            val mergedTracks = LinkedHashMap<String, JSONObject>()
            for (list in listOf(t1.await(), t2.await(), t3.await())) {
                for (item in list) {
                    val key = normalizeKey(item.optString("title"), item.optString("artist"))
                    val existing = mergedTracks[key]
                    if (existing == null) {
                        mergedTracks[key] = item
                    } else {
                        if (existing.optString("genre").isEmpty() && item.optString("genre").isNotEmpty()) {
                            existing.put("genre", item.optString("genre"))
                        }
                        if (existing.optString("year").isEmpty() && item.optString("year").isNotEmpty()) {
                            existing.put("year", item.optString("year"))
                        }
                        if (existing.optString("albumId").isEmpty() && item.optString("albumId").isNotEmpty()) {
                            existing.put("albumId", item.optString("albumId"))
                        }
                        if (existing.optString("artistId").isEmpty() && item.optString("artistId").isNotEmpty()) {
                            existing.put("artistId", item.optString("artistId"))
                        }
                        if (existing.optString("directStream").isEmpty() && item.optString("directStream").isNotEmpty()) {
                            existing.put("directStream", item.optString("directStream"))
                        }
                        if (existing.optString("fallbackUrl").isEmpty() && item.optString("fallbackUrl").isNotEmpty()) {
                            existing.put("fallbackUrl", item.optString("fallbackUrl"))
                        }
                        if (existing.optString("cover").length < item.optString("cover").length) {
                            existing.put("cover", item.optString("cover"))
                        }
                    }
                    if (mergedTracks.size >= 45) break
                }
                if (mergedTracks.size >= 45) break
            }

            val mergedAlbums = LinkedHashMap<String, JSONObject>()
            for (list in listOf(alb1.await(), alb2.await())) {
                for (alb in list) {
                    val key = normalizeKey(alb.optString("title"), alb.optString("artist"))
                    val existing = mergedAlbums[key]
                    if (existing == null) {
                        mergedAlbums[key] = alb
                    } else {
                        if (existing.optString("year").isEmpty() && alb.optString("year").isNotEmpty()) {
                            existing.put("year", alb.optString("year"))
                        }
                        if (existing.optString("genre").isEmpty() && alb.optString("genre").isNotEmpty()) {
                            existing.put("genre", alb.optString("genre"))
                        }
                    }
                    if (mergedAlbums.size >= 24) break
                }
                if (mergedAlbums.size >= 24) break
            }

            val tracksArr = JSONArray()
            mergedTracks.values.forEach { tracksArr.put(it) }

            val albumsArr = JSONArray()
            mergedAlbums.values.forEach { albumsArr.put(it) }

            val artistsArr = JSONArray()
            art1.await().forEach { artistsArr.put(it) }

            JSONObject()
                .put("tracks", tracksArr)
                .put("albums", albumsArr)
                .put("artists", artistsArr)
        }
    }

    private fun parsePrimaryTrack(
        item: JSONObject,
        overrideAlbumTitle: String = "",
        overrideAlbumCover: String = "",
        overrideAlbumId: String = "",
        overrideArtistName: String = "",
        overrideArtistId: String = ""
    ): JSONObject {
        val artistObj = item.optJSONObject("artist")
        val albumObj = item.optJSONObject("album")
        val title = cleanBrandText(item.optString("title"))
        val artist = cleanBrandText(
            artistObj?.optString("name")?.ifEmpty { overrideArtistName } ?: overrideArtistName.ifEmpty { "Artista" }
        )
        val artistId = (artistObj?.optLong("id", 0L) ?: 0L).let {
            if (it > 0L) "nk_art_d_$it" else overrideArtistId
        }
        val album = cleanBrandText(
            albumObj?.optString("title")?.ifEmpty { overrideAlbumTitle } ?: overrideAlbumTitle.ifEmpty { "Sencillo" }
        )
        val albumId = (albumObj?.optLong("id", 0L) ?: 0L).let {
            if (it > 0L) "nk_alb_d_$it" else overrideAlbumId
        }
        val cover = albumObj?.optString("cover_xl")?.ifEmpty {
            albumObj.optString("cover_big").ifEmpty { albumObj.optString("cover_medium") }
        }?.ifEmpty { overrideAlbumCover } ?: overrideAlbumCover
        val coverSmall = albumObj?.optString("cover_medium")?.ifEmpty { cover } ?: cover
        val duration = item.optInt("duration", 180)
        val rank = item.optInt("rank", 550000)

        return JSONObject()
            .put("id", "nk_p_${item.optLong("id")}")
            .put("title", title)
            .put("artist", artist)
            .put("artistId", artistId)
            .put("artistAvatar", artistObj?.optString("picture_medium") ?: "")
            .put("album", album)
            .put("albumId", albumId)
            .put("cover", cover)
            .put("coverSmall", coverSmall)
            .put("durationSec", duration)
            .put("year", "")
            .put("genre", "Música")
            .put("explicit", item.optBoolean("explicit_lyrics", false))
            .put("popularity", (rank / 10000).coerceIn(50, 99))
            .put("quality", "Hi-Fi 320kbps")
            .put("directStream", "")
            .put("fallbackUrl", item.optString("preview"))
    }

    private fun fetchTracksPrimary(query: String, limit: Int): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        val raw = getString("https://api.deezer.com/search?q=${enc(query)}&limit=$limit") ?: return list
        try {
            val data = JSONObject(raw).optJSONArray("data") ?: return list
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                list.add(parsePrimaryTrack(item))
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun fetchTracksSecondary(query: String, limit: Int): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        val raw = getString("https://itunes.apple.com/search?term=${enc(query)}&media=music&entity=song&limit=$limit") ?: return list
        try {
            val results = JSONObject(raw).optJSONArray("results") ?: return list
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val title = cleanBrandText(item.optString("trackName"))
                val artist = cleanBrandText(item.optString("artistName"))
                if (title.isEmpty() || artist.isEmpty()) continue
                val album = cleanBrandText(item.optString("collectionName").ifEmpty { "Sencillo" })
                val collId = item.optLong("collectionId", 0L)
                val albumId = if (collId > 0L) "nk_alb_i_$collId" else ""
                val art100 = item.optString("artworkUrl100")
                val artHd = art100.replace("100x100bb", "600x600bb")
                val durationSec = (item.optLong("trackTimeMillis", 180000L) / 1000L).toInt().coerceAtLeast(30)
                val release = item.optString("releaseDate").take(4)
                val genre = cleanBrandText(item.optString("primaryGenreName").ifEmpty { "Pop" })
                val preview = item.optString("previewUrl")
                val explicit = item.optString("trackExplicitness").equals("explicit", ignoreCase = true)

                list.add(
                    JSONObject()
                        .put("id", "nk_s_${item.optLong("trackId")}")
                        .put("title", title)
                        .put("artist", artist)
                        .put("artistId", "")
                        .put("artistAvatar", art100)
                        .put("album", album)
                        .put("albumId", albumId)
                        .put("cover", artHd)
                        .put("coverSmall", art100)
                        .put("durationSec", durationSec)
                        .put("year", release)
                        .put("genre", genre)
                        .put("explicit", explicit)
                        .put("popularity", (74 + (i % 24)).coerceAtMost(98))
                        .put("quality", "Lossless HD")
                        .put("directStream", "")
                        .put("fallbackUrl", preview)
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun fetchTracksOpen(query: String, limit: Int): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        val raw = getString("https://discoveryprovider.audius.co/v1/tracks/search?query=${enc(query)}&app_name=NekoMusic", fast = true) ?: return list
        try {
            val data = JSONObject(raw).optJSONArray("data") ?: return list
            val count = minOf(data.length(), limit)
            for (i in 0 until count) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optString("id")
                if (id.isEmpty()) continue
                val title = cleanBrandText(item.optString("title"))
                val userObj = item.optJSONObject("user")
                val artist = cleanBrandText(userObj?.optString("name") ?: "Artista Independiente")
                val artObj = item.optJSONObject("artwork")
                val cover = artObj?.optString("480x480")?.ifEmpty { artObj.optString("150x150") } ?: ""
                val duration = item.optInt("duration", 180)
                val genre = cleanBrandText(item.optString("genre").ifEmpty { "Electrónica" })
                val year = item.optString("release_date").take(4)
                val plays = item.optInt("play_count", 15000)
                val streamUrl = "https://discoveryprovider.audius.co/v1/tracks/$id/stream?app_name=NekoMusic"

                list.add(
                    JSONObject()
                        .put("id", "nk_o_$id")
                        .put("title", title)
                        .put("artist", artist)
                        .put("artistId", "")
                        .put("artistAvatar", "")
                        .put("album", genre)
                        .put("albumId", "")
                        .put("cover", cover)
                        .put("coverSmall", cover)
                        .put("durationSec", duration)
                        .put("year", year)
                        .put("genre", genre)
                        .put("explicit", false)
                        .put("popularity", (64 + (plays % 34)).coerceIn(64, 97))
                        .put("quality", "Stream Completo HD")
                        .put("directStream", streamUrl)
                        .put("fallbackUrl", streamUrl)
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun fetchAlbumsPrimary(query: String, limit: Int): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        val raw = getString("https://api.deezer.com/search/album?q=${enc(query)}&limit=$limit") ?: return list
        try {
            val data = JSONObject(raw).optJSONArray("data") ?: return list
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optLong("id", 0L)
                if (id <= 0L) continue
                val artistObj = item.optJSONObject("artist")
                val cover = item.optString("cover_xl").ifEmpty {
                    item.optString("cover_big").ifEmpty { item.optString("cover_medium") }
                }
                val artistId = (artistObj?.optLong("id", 0L) ?: 0L).let {
                    if (it > 0L) "nk_art_d_$it" else ""
                }
                list.add(
                    JSONObject()
                        .put("id", "nk_alb_d_$id")
                        .put("title", cleanBrandText(item.optString("title")))
                        .put("artist", cleanBrandText(artistObj?.optString("name") ?: "Varios Artistas"))
                        .put("artistId", artistId)
                        .put("cover", cover)
                        .put("coverSmall", item.optString("cover_medium").ifEmpty { cover })
                        .put("trackCount", item.optInt("nb_tracks", 0))
                        .put("year", "")
                        .put("genre", "Álbum")
                        .put("recordType", item.optString("record_type").ifEmpty { "album" })
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun fetchAlbumsSecondary(query: String, limit: Int): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        val raw = getString("https://itunes.apple.com/search?term=${enc(query)}&media=music&entity=album&limit=$limit") ?: return list
        try {
            val results = JSONObject(raw).optJSONArray("results") ?: return list
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val id = item.optLong("collectionId", 0L)
                if (id <= 0L) continue
                val art100 = item.optString("artworkUrl100")
                val artHd = art100.replace("100x100bb", "600x600bb")
                list.add(
                    JSONObject()
                        .put("id", "nk_alb_i_$id")
                        .put("title", cleanBrandText(item.optString("collectionName")))
                        .put("artist", cleanBrandText(item.optString("artistName")))
                        .put("artistId", "")
                        .put("cover", artHd)
                        .put("coverSmall", art100)
                        .put("trackCount", item.optInt("trackCount", 0))
                        .put("year", item.optString("releaseDate").take(4))
                        .put("genre", cleanBrandText(item.optString("primaryGenreName").ifEmpty { "Álbum" }))
                        .put("recordType", "album")
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun fetchArtistsPrimary(query: String, limit: Int): List<JSONObject> {
        val list = mutableListOf<JSONObject>()
        val raw = getString("https://api.deezer.com/search/artist?q=${enc(query)}&limit=$limit") ?: return list
        try {
            val data = JSONObject(raw).optJSONArray("data") ?: return list
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optLong("id", 0L)
                if (id <= 0L) continue
                val pic = item.optString("picture_xl").ifEmpty {
                    item.optString("picture_big").ifEmpty { item.optString("picture_medium") }
                }
                list.add(
                    JSONObject()
                        .put("id", "nk_art_d_$id")
                        .put("name", cleanBrandText(item.optString("name")))
                        .put("picture", pic)
                        .put("pictureSmall", item.optString("picture_medium").ifEmpty { pic })
                        .put("fans", item.optInt("nb_fan", 0))
                        .put("albumCount", item.optInt("nb_album", 0))
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    suspend fun getAlbumDetail(albumId: String): JSONObject = withContext(Dispatchers.IO) {
        if (albumId.startsWith("nk_alb_d_")) {
            val rawId = albumId.removePrefix("nk_alb_d_")
            val raw = getString("https://api.deezer.com/album/$rawId")
            if (raw != null) {
                try {
                    val obj = JSONObject(raw)
                    val title = cleanBrandText(obj.optString("title"))
                    val artistObj = obj.optJSONObject("artist")
                    val artistName = cleanBrandText(artistObj?.optString("name") ?: "Artista")
                    val artistId = (artistObj?.optLong("id", 0L) ?: 0L).let {
                        if (it > 0L) "nk_art_d_$it" else ""
                    }
                    val cover = obj.optString("cover_xl").ifEmpty {
                        obj.optString("cover_big").ifEmpty { obj.optString("cover_medium") }
                    }
                    val year = obj.optString("release_date").take(4)
                    val genresArr = obj.optJSONObject("genres")?.optJSONArray("data")
                    val genre = cleanBrandText(genresArr?.optJSONObject(0)?.optString("name") ?: "Álbum")
                    val tracksData = obj.optJSONObject("tracks")?.optJSONArray("data") ?: JSONArray()
                    val tracks = JSONArray()
                    for (i in 0 until tracksData.length()) {
                        val tr = tracksData.optJSONObject(i) ?: continue
                        val parsed = parsePrimaryTrack(
                            item = tr,
                            overrideAlbumTitle = title,
                            overrideAlbumCover = cover,
                            overrideAlbumId = albumId,
                            overrideArtistName = artistName,
                            overrideArtistId = artistId
                        )
                        if (year.isNotEmpty()) parsed.put("year", year)
                        parsed.put("genre", genre)
                        tracks.put(parsed)
                    }
                    return@withContext JSONObject()
                        .put("ok", true)
                        .put("id", albumId)
                        .put("title", title)
                        .put("artist", artistName)
                        .put("artistId", artistId)
                        .put("cover", cover)
                        .put("year", year)
                        .put("genre", genre)
                        .put("fans", obj.optInt("fans", 0))
                        .put("durationSec", obj.optInt("duration", 0))
                        .put("trackCount", tracks.length())
                        .put("tracks", tracks)
                } catch (_: Exception) {
                }
            }
        } else if (albumId.startsWith("nk_alb_i_")) {
            val rawId = albumId.removePrefix("nk_alb_i_")
            val raw = getString("https://itunes.apple.com/lookup?id=$rawId&entity=song")
            if (raw != null) {
                try {
                    val results = JSONObject(raw).optJSONArray("results") ?: JSONArray()
                    if (results.length() > 0) {
                        val header = results.optJSONObject(0) ?: JSONObject()
                        val title = cleanBrandText(header.optString("collectionName"))
                        val artistName = cleanBrandText(header.optString("artistName"))
                        val art100 = header.optString("artworkUrl100")
                        val cover = art100.replace("100x100bb", "600x600bb")
                        val year = header.optString("releaseDate").take(4)
                        val genre = cleanBrandText(header.optString("primaryGenreName").ifEmpty { "Álbum" })
                        val tracks = JSONArray()
                        var totalSec = 0
                        for (i in 1 until results.length()) {
                            val item = results.optJSONObject(i) ?: continue
                            if (item.optString("wrapperType") != "track") continue
                            val dur = (item.optLong("trackTimeMillis", 180000L) / 1000L).toInt().coerceAtLeast(30)
                            totalSec += dur
                            tracks.put(
                                JSONObject()
                                    .put("id", "nk_s_${item.optLong("trackId")}")
                                    .put("title", cleanBrandText(item.optString("trackName")))
                                    .put("artist", cleanBrandText(item.optString("artistName").ifEmpty { artistName }))
                                    .put("artistId", "")
                                    .put("artistAvatar", art100)
                                    .put("album", title)
                                    .put("albumId", albumId)
                                    .put("cover", cover)
                                    .put("coverSmall", art100)
                                    .put("durationSec", dur)
                                    .put("year", year)
                                    .put("genre", genre)
                                    .put("explicit", item.optString("trackExplicitness").equals("explicit", ignoreCase = true))
                                    .put("popularity", 88)
                                    .put("quality", "Lossless HD")
                                    .put("directStream", "")
                                    .put("fallbackUrl", item.optString("previewUrl"))
                            )
                        }
                        return@withContext JSONObject()
                            .put("ok", true)
                            .put("id", albumId)
                            .put("title", title)
                            .put("artist", artistName)
                            .put("artistId", "")
                            .put("cover", cover)
                            .put("year", year)
                            .put("genre", genre)
                            .put("fans", 0)
                            .put("durationSec", totalSec)
                            .put("trackCount", tracks.length())
                            .put("tracks", tracks)
                    }
                } catch (_: Exception) {
                }
            }
        }
        JSONObject().put("ok", false).put("tracks", JSONArray())
    }

    suspend fun getArtistDetail(artistId: String, artistNameFallback: String): JSONObject = withContext(Dispatchers.IO) {
        var numericId = if (artistId.startsWith("nk_art_d_")) artistId.removePrefix("nk_art_d_") else ""
        if (numericId.isEmpty() && artistNameFallback.isNotEmpty()) {
            val found = fetchArtistsPrimary(artistNameFallback, 1).firstOrNull()
            if (found != null) {
                numericId = found.optString("id").removePrefix("nk_art_d_")
            }
        }
        if (numericId.isEmpty()) {
            return@withContext JSONObject().put("ok", false).put("tracks", JSONArray()).put("albums", JSONArray())
        }

        coroutineScope {
            val infoJob = async { getString("https://api.deezer.com/artist/$numericId") }
            val topJob = async { getString("https://api.deezer.com/artist/$numericId/top?limit=25") }
            val albJob = async { getString("https://api.deezer.com/artist/$numericId/albums?limit=24") }

            val infoRaw = infoJob.await()
            val topRaw = topJob.await()
            val albRaw = albJob.await()

            var name = cleanBrandText(artistNameFallback)
            var picture = ""
            var fans = 0
            var albumCount = 0

            if (infoRaw != null) {
                try {
                    val obj = JSONObject(infoRaw)
                    name = cleanBrandText(obj.optString("name").ifEmpty { name })
                    picture = obj.optString("picture_xl").ifEmpty {
                        obj.optString("picture_big").ifEmpty { obj.optString("picture_medium") }
                    }
                    fans = obj.optInt("nb_fan", 0)
                    albumCount = obj.optInt("nb_album", 0)
                } catch (_: Exception) {
                }
            }

            val tracks = JSONArray()
            if (topRaw != null) {
                try {
                    val arr = JSONObject(topRaw).optJSONArray("data") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val tr = arr.optJSONObject(i) ?: continue
                        tracks.put(
                            parsePrimaryTrack(
                                item = tr,
                                overrideArtistName = name,
                                overrideArtistId = "nk_art_d_$numericId"
                            )
                        )
                    }
                } catch (_: Exception) {
                }
            }

            val albums = JSONArray()
            if (albRaw != null) {
                try {
                    val arr = JSONObject(albRaw).optJSONArray("data") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val alb = arr.optJSONObject(i) ?: continue
                        val aid = alb.optLong("id", 0L)
                        if (aid <= 0L) continue
                        val cov = alb.optString("cover_xl").ifEmpty {
                            alb.optString("cover_big").ifEmpty { alb.optString("cover_medium") }
                        }
                        albums.put(
                            JSONObject()
                                .put("id", "nk_alb_d_$aid")
                                .put("title", cleanBrandText(alb.optString("title")))
                                .put("artist", name)
                                .put("artistId", "nk_art_d_$numericId")
                                .put("cover", cov)
                                .put("coverSmall", alb.optString("cover_medium").ifEmpty { cov })
                                .put("year", alb.optString("release_date").take(4))
                                .put("genre", "Álbum")
                                .put("trackCount", 0)
                                .put("recordType", alb.optString("record_type").ifEmpty { "album" })
                        )
                    }
                } catch (_: Exception) {
                }
            }

            JSONObject()
                .put("ok", true)
                .put("id", "nk_art_d_$numericId")
                .put("name", name)
                .put("picture", picture)
                .put("fans", fans)
                .put("albumCount", albumCount)
                .put("tracks", tracks)
                .put("albums", albums)
        }
    }

    suspend fun getHomeFeed(): JSONObject = withContext(Dispatchers.IO) {
        coroutineScope {
            val chartJob = async { fetchChartAll() }
            val rockJob = async { fetchTracksPrimary("Rock en español Soda Stereo Enanitos Verdes", 14) }
            val latinJob = async { fetchTracksPrimary("Sebastian Yatra Carlos Vives Morat Pablo Alboran", 14) }
            val phonkJob = async { fetchTracksPrimary("Phonk Night Drive Electronic", 12) }
            val albumJob = async { fetchAlbumsPrimary("Pop Latino Rock Exitos", 16) }

            val chart = chartJob.await()
            val trending = chart.optJSONArray("tracks") ?: JSONArray()
            val chartAlbums = chart.optJSONArray("albums") ?: JSONArray()
            val chartArtists = chart.optJSONArray("artists") ?: JSONArray()

            val featuredAlbums = JSONArray()
            for (i in 0 until chartAlbums.length()) {
                featuredAlbums.put(chartAlbums.optJSONObject(i))
            }
            albumJob.await().forEach { featuredAlbums.put(it) }

            val rock = JSONArray()
            rockJob.await().forEach { rock.put(it) }

            val latin = JSONArray()
            latinJob.await().forEach { latin.put(it) }

            val phonk = JSONArray()
            phonkJob.await().forEach { phonk.put(it) }

            JSONObject()
                .put("trending", trending)
                .put("albums", featuredAlbums)
                .put("artists", chartArtists)
                .put("rock", rock)
                .put("latin", latin)
                .put("phonk", phonk)
        }
    }

    private fun fetchChartAll(): JSONObject {
        val tracks = JSONArray()
        val albums = JSONArray()
        val artists = JSONArray()
        val raw = getString("https://api.deezer.com/chart/0?limit=18")
        if (raw != null) {
            try {
                val root = JSONObject(raw)
                val tArr = root.optJSONObject("tracks")?.optJSONArray("data")
                if (tArr != null) {
                    for (i in 0 until tArr.length()) {
                        val tr = tArr.optJSONObject(i) ?: continue
                        val parsed = parsePrimaryTrack(tr)
                        parsed.put("genre", "Tendencias")
                        parsed.put("year", "2026")
                        tracks.put(parsed)
                    }
                }
                val aArr = root.optJSONObject("albums")?.optJSONArray("data")
                if (aArr != null) {
                    for (i in 0 until aArr.length()) {
                        val alb = aArr.optJSONObject(i) ?: continue
                        val aid = alb.optLong("id", 0L)
                        if (aid <= 0L) continue
                        val artObj = alb.optJSONObject("artist")
                        val cov = alb.optString("cover_xl").ifEmpty {
                            alb.optString("cover_big").ifEmpty { alb.optString("cover_medium") }
                        }
                        albums.put(
                            JSONObject()
                                .put("id", "nk_alb_d_$aid")
                                .put("title", cleanBrandText(alb.optString("title")))
                                .put("artist", cleanBrandText(artObj?.optString("name") ?: "Artista"))
                                .put("artistId", (artObj?.optLong("id", 0L) ?: 0L).let { if (it > 0L) "nk_art_d_$it" else "" })
                                .put("cover", cov)
                                .put("coverSmall", alb.optString("cover_medium").ifEmpty { cov })
                                .put("year", "2026")
                                .put("genre", "Destacado")
                                .put("trackCount", alb.optInt("nb_tracks", 0))
                        )
                    }
                }
                val arArr = root.optJSONObject("artists")?.optJSONArray("data")
                if (arArr != null) {
                    for (i in 0 until arArr.length()) {
                        val ar = arArr.optJSONObject(i) ?: continue
                        val arid = ar.optLong("id", 0L)
                        if (arid <= 0L) continue
                        val pic = ar.optString("picture_xl").ifEmpty {
                            ar.optString("picture_big").ifEmpty { ar.optString("picture_medium") }
                        }
                        artists.put(
                            JSONObject()
                                .put("id", "nk_art_d_$arid")
                                .put("name", cleanBrandText(ar.optString("name")))
                                .put("picture", pic)
                                .put("pictureSmall", ar.optString("picture_medium").ifEmpty { pic })
                                .put("fans", ar.optInt("nb_fan", 0))
                                .put("albumCount", ar.optInt("nb_album", 0))
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }
        return JSONObject()
            .put("tracks", tracks)
            .put("albums", albums)
            .put("artists", artists)
    }

    suspend fun resolveFullStream(
        title: String,
        artist: String,
        directStream: String,
        fallbackUrl: String,
        customApiUrl: String
    ): String = withContext(Dispatchers.IO) {
        if (directStream.startsWith("http")) {
            return@withContext directStream
        }

        val cleanTitle = parenCleanupRegex.replace(title, "").trim().ifEmpty { title }
        val query = "$cleanTitle $artist audio"

        if (customApiUrl.startsWith("http")) {
            val sep = if (customApiUrl.contains("?")) "&" else "?"
            val raw = getString("${customApiUrl.trim()}${sep}q=${enc(query)}", fast = true)
            if (raw != null) {
                try {
                    val obj = JSONObject(raw)
                    val url = obj.optString("url")
                        .ifEmpty { obj.optString("audio") }
                        .ifEmpty { obj.optString("stream") }
                        .ifEmpty { obj.optJSONObject("data")?.optString("url") ?: "" }
                    if (url.startsWith("http")) return@withContext url
                } catch (_: Exception) {
                }
            }
        }

        for (base in pipedInstances) {
            val resolved = resolveViaPiped(base, query)
            if (resolved != null) return@withContext resolved
        }

        for (base in invidiousInstances) {
            val resolved = resolveViaInvidious(base, query)
            if (resolved != null) return@withContext resolved
        }

        val openMatch = fetchTracksOpen("$cleanTitle $artist", 3).firstOrNull()
        val openUrl = openMatch?.optString("directStream") ?: ""
        if (openUrl.startsWith("http")) {
            val matchedTitle = openMatch?.optString("title")?.lowercase(Locale.ROOT) ?: ""
            val wantWord = cleanTitle.lowercase(Locale.ROOT).split(" ").firstOrNull { it.length >= 3 } ?: ""
            if (wantWord.isNotEmpty() && matchedTitle.contains(wantWord)) {
                return@withContext openUrl
            }
        }

        fallbackUrl
    }

    private fun resolveViaPiped(base: String, query: String): String? {
        val searchRaw = getString("$base/search?q=${enc(query)}&filter=music_songs", fast = true) ?: return null
        return try {
            val items = JSONObject(searchRaw).optJSONArray("items") ?: return null
            if (items.length() == 0) return null
            val firstUrl = items.optJSONObject(0)?.optString("url") ?: return null
            val vid = firstUrl.substringAfter("v=").substringBefore("&").ifEmpty {
                firstUrl.substringAfterLast("/")
            }
            if (vid.isEmpty()) return null
            val streamRaw = getString("$base/streams/$vid", fast = true) ?: return null
            val audioStreams = JSONObject(streamRaw).optJSONArray("audioStreams") ?: return null
            var bestUrl: String? = null
            var bestScore = -1
            for (i in 0 until audioStreams.length()) {
                val st = audioStreams.optJSONObject(i) ?: continue
                val url = st.optString("url")
                val mime = st.optString("mimeType")
                val bitrate = st.optInt("bitrate", 0)
                if (url.startsWith("http") && (mime.contains("mp4") || mime.contains("m4a") || mime.contains("webm"))) {
                    val boost = if (mime.contains("mp4") || mime.contains("m4a")) 50000 else 0
                    if (bitrate + boost > bestScore) {
                        bestScore = bitrate + boost
                        bestUrl = url
                    }
                }
            }
            bestUrl
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveViaInvidious(base: String, query: String): String? {
        val searchRaw = getString("$base/api/v1/search?q=${enc(query)}&type=video", fast = true) ?: return null
        return try {
            val arr = JSONArray(searchRaw)
            if (arr.length() == 0) return null
            val vid = arr.optJSONObject(0)?.optString("videoId") ?: return null
            if (vid.isEmpty()) return null
            val videoRaw = getString("$base/api/v1/videos/$vid", fast = true) ?: return null
            val formats = JSONObject(videoRaw).optJSONArray("adaptiveFormats") ?: return null
            var bestUrl: String? = null
            var bestBitrate = -1
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val type = f.optString("type")
                val url = f.optString("url")
                val bitrate = f.optString("bitrate").toIntOrNull() ?: 0
                if (type.startsWith("audio/") && url.startsWith("http") && bitrate > bestBitrate) {
                    bestBitrate = bitrate
                    bestUrl = url
                }
            }
            bestUrl
        } catch (_: Exception) {
            null
        }
    }

    suspend fun getLyrics(title: String, artist: String, album: String, durationSec: Int): JSONObject = withContext(Dispatchers.IO) {
        val cleanTitle = parenCleanupRegex.replace(title, "").trim().ifEmpty { title }
        val exactUrl = buildString {
            append("https://lrclib.net/api/get?track_name=").append(enc(cleanTitle))
            append("&artist_name=").append(enc(artist))
            if (album.isNotEmpty() && album != "Sencillo") {
                append("&album_name=").append(enc(album))
            }
            if (durationSec > 0) {
                append("&duration=").append(durationSec)
            }
        }
        val exactRaw = getString(exactUrl)
        if (exactRaw != null) {
            try {
                val obj = JSONObject(exactRaw)
                val synced = obj.optString("syncedLyrics")
                val plain = obj.optString("plainLyrics")
                if (synced.isNotEmpty() || plain.isNotEmpty()) {
                    return@withContext JSONObject()
                        .put("found", true)
                        .put("synced", synced)
                        .put("plain", plain)
                        .put("instrumental", obj.optBoolean("instrumental", false))
                }
            } catch (_: Exception) {
            }
        }

        val searchRaw = getString("https://lrclib.net/api/search?q=${enc("$cleanTitle $artist")}")
        if (searchRaw != null) {
            try {
                val arr = JSONArray(searchRaw)
                var best: JSONObject? = null
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (item.optString("syncedLyrics").isNotEmpty()) {
                        best = item
                        break
                    }
                    if (best == null && item.optString("plainLyrics").isNotEmpty()) {
                        best = item
                    }
                }
                if (best != null) {
                    return@withContext JSONObject()
                        .put("found", true)
                        .put("synced", best.optString("syncedLyrics"))
                        .put("plain", best.optString("plainLyrics"))
                        .put("instrumental", best.optBoolean("instrumental", false))
                }
            } catch (_: Exception) {
            }
        }

        JSONObject()
            .put("found", false)
            .put("synced", "")
            .put("plain", "")
            .put("instrumental", false)
    }

    suspend fun fetchGithubUser(username: String): JSONObject = withContext(Dispatchers.IO) {
        val clean = username.trim().removePrefix("@").replace(" ", "")
        if (clean.isEmpty()) {
            return@withContext JSONObject().put("ok", false).put("error", "Ingresa tu usuario de GitHub")
        }
        val raw = getString(
            "https://api.github.com/users/${enc(clean)}",
            mapOf("Accept" to "application/vnd.github+json")
        ) ?: return@withContext JSONObject().put("ok", false).put("error", "No se encontró ese usuario en GitHub")

        try {
            val gh = JSONObject(raw)
            val login = gh.optString("login")
            if (login.isEmpty()) {
                return@withContext JSONObject().put("ok", false).put("error", "Usuario de GitHub inválido")
            }
            val user = JSONObject()
                .put("id", "gh_${gh.optLong("id")}")
                .put("name", gh.optString("name").ifEmpty { login })
                .put("email", gh.optString("email").ifEmpty { "$login@github.nekomusic" })
                .put("provider", "github")
                .put("githubUser", login)
                .put("avatar", gh.optString("avatar_url"))
                .put("bio", gh.optString("bio").ifEmpty { "Conectado con GitHub (@$login)" })
                .put("followers", gh.optInt("followers", 0))
                .put("repos", gh.optInt("public_repos", 0))
                .put("profileUrl", gh.optString("html_url"))
            JSONObject().put("ok", true).put("user", user)
        } catch (_: Exception) {
            JSONObject().put("ok", false).put("error", "Error al conectar con GitHub")
        }
    }
}
