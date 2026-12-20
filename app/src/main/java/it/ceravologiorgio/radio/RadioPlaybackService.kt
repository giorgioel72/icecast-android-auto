package it.ceravologiorgio.radio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class RadioPlaybackService : MediaLibraryService() {

    private var mediaLibrarySession: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var cachedChannels: List<MediaItem> = emptyList()

    private val artworkCacheDir: File by lazy {
        File(applicationContext.cacheDir, "artwork").apply { mkdirs() }
    }

    companion object {
        const val ROOT_ID = "root_stations"

        // Endpoint pubblico del server (alias aggiunto lato FastAPI)
        const val CONFIG_URL = "https://www.ceravologiorgio.it/config.json"

        // Endpoint con copertine già in base64: nessuna richiesta HTTP extra
        const val CONFIG_INLINE_URL = "https://www.ceravologiorgio.it/config.json/inline"

        const val DEFAULT_COVER = "https://www.ceravologiorgio.it/cover1.png"

        const val MAX_PARALLEL_DOWNLOADS = 6
        const val ARTWORK_CACHE_TTL_MS = 24 * 3600 * 1000L
        const val CONNECT_TIMEOUT_MS = 8000
        const val READ_TIMEOUT_MS = 8000
    }

    override fun onCreate() {
        super.onCreate()

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE

                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED && repeatMode != Player.REPEAT_MODE_OFF) {
                            seekTo(0L)
                            prepare()
                            play()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (repeatMode != Player.REPEAT_MODE_OFF) {
                            prepare()
                            play()
                        }
                    }
                })
            }

        mediaLibrarySession = MediaLibrarySession.Builder(this, player, CustomLibraryCallback())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onDestroy() {
        mediaLibrarySession?.run {
            player.release()
            release()
            mediaLibrarySession = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private inner class CustomLibraryCallback : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("Canali Radio")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            if (parentId != ROOT_ID) {
                return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
            }

            return serviceScope.future {
                val channels = fetchChannelsFromConfig()
                cachedChannels = channels
                LibraryResult.ofItemList(ImmutableList.copyOf(channels), params)
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mediaItems.map { item ->
                cachedChannels.find { it.mediaId == item.mediaId } ?: item
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val requested = mediaItems.getOrNull(startIndex) ?: mediaItems.firstOrNull()
            val resolvedSingle = requested?.let { item ->
                cachedChannels.find { it.mediaId == item.mediaId } ?: item
            }
            val singleList = if (resolvedSingle != null) listOf(resolvedSingle) else emptyList()
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(singleList, 0, 0L)
            )
        }
    }

    // -------------------------------------------------------------------------
    // ARTWORK: cache su disco + download parallelo + resize solo se pesante
    // -------------------------------------------------------------------------

    private fun artworkCacheFile(url: String): File {
        val md = MessageDigest.getInstance("MD5").digest(url.toByteArray(Charsets.UTF_8))
        val name = md.joinToString("") { "%02x".format(it) } + ".img"
        return File(artworkCacheDir, name)
    }

    private suspend fun fetchArtwork(url: String): ByteArray? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        val cacheFile = artworkCacheFile(url)

        // 1) cache valida?
        if (cacheFile.exists() &&
            System.currentTimeMillis() - cacheFile.lastModified() < ARTWORK_CACHE_TTL_MS
        ) {
            try {
                return@withContext cacheFile.readBytes()
            } catch (_: Exception) { /* ignora, riscarica */ }
        }

        // 2) download
        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "image/*, */*")
                setRequestProperty("User-Agent", "RadioPizzoCalabra/1.0")
            }
            conn.connect()
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return@withContext if (cacheFile.exists()) cacheFile.readBytes() else null
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()

            val finalBytes = if (bytes.size > 250_000) {
                resizeArtwork(bytes) ?: bytes
            } else bytes

            try {
                cacheFile.writeBytes(finalBytes)
            } catch (_: Exception) { /* cache non critica */ }

            finalBytes
        } catch (_: Exception) {
            // fallback: cache scaduta se esiste
            if (cacheFile.exists()) {
                try { cacheFile.readBytes() } catch (_: Exception) { null }
            } else null
        }
    }

    private fun resizeArtwork(bytes: ByteArray): ByteArray? {
        return try {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val scaled = Bitmap.createScaledBitmap(bmp, 512, 512, true)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeDataUri(dataUri: String): ByteArray? {
        return try {
            if (!dataUri.startsWith("data:")) return null
            val comma = dataUri.indexOf(',')
            if (comma < 0) return null
            val b64 = dataUri.substring(comma + 1)
            Base64.decode(b64, Base64.DEFAULT)
        } catch (_: Exception) {
            null
        }
    }

    private data class RawChannel(
        val index: Int,
        val title: String,
        val streamUrl: String,
        val coverUrl: String,
        val coverData: String?
    )

    private suspend fun fetchChannelsFromConfig(): List<MediaItem> = withContext(Dispatchers.IO) {
        // 1) endpoint "inline" (tutto in una chiamata, nessuna richiesta extra per le cover)
        val inlineResult = tryFetchConfig(CONFIG_INLINE_URL, inlineMode = true)
        if (!inlineResult.isNullOrEmpty()) {
            return@withContext inlineResult
        }
        // 2) endpoint classico con download parallelo delle cover
        val classicResult = tryFetchConfig(CONFIG_URL, inlineMode = false)
        if (!classicResult.isNullOrEmpty()) {
            return@withContext classicResult
        }
        // 3) ultima spiaggia: 20 canali con cover default
        buildFallbackChannels()
    }

    private suspend fun tryFetchConfig(url: String, inlineMode: Boolean): List<MediaItem>? {
        return try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "RadioPizzoCalabra/1.0")
            }
            connection.connect()
            if (connection.responseCode !in 200..299) {
                connection.disconnect()
                return null
            }
            val rawJson = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()

            val array: JSONArray = when {
                rawJson.trim().startsWith("[") -> JSONArray(rawJson)
                else -> {
                    val obj = JSONObject(rawJson)
                    obj.optJSONArray("channels")
                        ?: obj.optJSONArray("streams")
                        ?: obj.optJSONArray("decks")
                        ?: JSONArray()
                }
            }

            val raws = mutableListOf<RawChannel>()
            for (i in 0 until array.length()) {
                val ch = array.getJSONObject(i)
                val isActive = when {
                    ch.has("active") -> ch.optBoolean("active", true)
                    ch.has("enabled") -> ch.optBoolean("enabled", true)
                    else -> true
                }
                if (!isActive) continue

                val index = ch.optInt("id", i + 1)
                val title = ch.optString("title")
                    .ifBlank { ch.optString("name") }
                    .ifBlank { ch.optString("label") }
                    .ifBlank { "Negozio $index" }

                val streamUrl = ch.optString("url")
                    .ifBlank { ch.optString("streamUrl") }
                    .ifBlank { ch.optString("stream") }
                    .ifBlank { "https://radio.ceravologiorgio.it/negozio$index" }

                val rawCover = ch.optString("cover")
                    .ifBlank { ch.optString("coverUrl") }
                    .ifBlank { ch.optString("image") }
                    .ifBlank { ch.optString("logo") }

                val resolvedCoverUrl = when {
                    rawCover.startsWith("http://") || rawCover.startsWith("https://") -> rawCover
                    rawCover.isNotBlank() && !rawCover.startsWith("data:") ->
                        "https://www.ceravologiorgio.it/${rawCover.trimStart('/')}"
                    else -> "https://www.ceravologiorgio.it/cover$index.png"
                }

                val coverData = ch.optString("cover_data").takeIf { it.startsWith("data:") }

                raws.add(RawChannel(index, title, streamUrl, resolvedCoverUrl, coverData))
            }

            if (raws.isEmpty()) return null

            // Download in parallelo (max 6 alla volta)
            val sem = Semaphore(MAX_PARALLEL_DOWNLOADS)
            val artBytesList = raws.map { raw ->
                serviceScope.async(Dispatchers.IO) {
                    sem.withPermit {
                        // 1) base64 inline (se presente)
                        raw.coverData?.let { dataUri ->
                            decodeDataUri(dataUri)?.let { return@withPermit it }
                        }
                        // 2) download cover
                        fetchArtwork(raw.coverUrl) ?: fetchArtwork(DEFAULT_COVER)
                    }
                }
            }.awaitAll()

            raws.mapIndexed { idx, raw ->
                val artBytes = artBytesList.getOrNull(idx)
                val metadataBuilder = MediaMetadata.Builder()
                    .setTitle(raw.title)
                    .setArtist("Radio Pizzo Calabra")
                    .setArtworkUri(Uri.parse(raw.coverUrl))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)

                if (artBytes != null) {
                    metadataBuilder.setArtworkData(artBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }

                MediaItem.Builder()
                    .setMediaId("channel_${raw.index}")
                    .setUri(raw.streamUrl)
                    .setMediaMetadata(metadataBuilder.build())
                    .build()
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun buildFallbackChannels(): List<MediaItem> {
        val raws = (1..20).map { i ->
            Triple(
                i,
                "https://www.ceravologiorgio.it/cover$i.png",
                "https://radio.ceravologiorgio.it/negozio$i"
            )
        }

        val sem = Semaphore(MAX_PARALLEL_DOWNLOADS)
        val arts = raws.map { (_, coverUrl, _) ->
            serviceScope.async(Dispatchers.IO) {
                sem.withPermit {
                    fetchArtwork(coverUrl) ?: fetchArtwork(DEFAULT_COVER)
                }
            }
        }.awaitAll()

        return raws.mapIndexed { idx, (i, coverUrl, streamUrl) ->
            val art = arts.getOrNull(idx)
            val mb = MediaMetadata.Builder()
                .setTitle("Negozio $i")
                .setArtist("Radio Pizzo Calabra")
                .setArtworkUri(Uri.parse(coverUrl))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)

            if (art != null) {
                mb.setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }

            MediaItem.Builder()
                .setMediaId("channel_$i")
                .setUri(streamUrl)
                .setMediaMetadata(mb.build())
                .build()
        }
    }
}
