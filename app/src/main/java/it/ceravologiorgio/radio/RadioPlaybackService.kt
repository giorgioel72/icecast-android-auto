package it.ceravologiorgio.radio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class RadioPlaybackService : MediaLibraryService() {

    private var mediaLibrarySession: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var cachedChannels: List<MediaItem> = emptyList()

    companion object {
        const val ROOT_ID = "root_stations"
        const val CONFIG_URL = "https://www.ceravologiorgio.it/config.json"
        const val DEFAULT_COVER = "https://www.ceravologiorgio.it/cover1.png"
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
                repeatMode = Player.REPEAT_MODE_ALL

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
            val targetItem = mediaItems.getOrNull(startIndex) ?: mediaItems.firstOrNull()
            if (cachedChannels.isNotEmpty() && targetItem != null) {
                val idx = cachedChannels.indexOfFirst { it.mediaId == targetItem.mediaId }
                if (idx != -1) {
                    return Futures.immediateFuture(
                        MediaSession.MediaItemsWithStartPosition(cachedChannels, idx, 0L)
                    )
                }
            }
            val resolved = mediaItems.map { item ->
                cachedChannels.find { it.mediaId == item.mediaId } ?: item
            }
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(resolved, startIndex.coerceAtLeast(0), 0L)
            )
        }
    }

    private fun downloadArtworkBytes(imageUrl: String): ByteArray? {
        return try {
            val url = URL(imageUrl)
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.instanceFollowRedirects = true
            conn.doInput = true
            conn.connect()

            val originalBitmap = BitmapFactory.decodeStream(conn.inputStream)
            conn.disconnect()

            if (originalBitmap != null) {
                val scaled = Bitmap.createScaledBitmap(originalBitmap, 512, 512, true)
                val stream = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.PNG, 90, stream)
                stream.toByteArray()
            } else null
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun fetchChannelsFromConfig(): List<MediaItem> = withContext(Dispatchers.IO) {
        try {
            val connection = URL(CONFIG_URL).openConnection() as HttpURLConnection
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.setRequestProperty("Cache-Control", "no-cache")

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

            val items = mutableListOf<MediaItem>()
            for (i in 0 until array.length()) {
                val ch = array.getJSONObject(i)

                val isActive = when {
                    ch.has("active") -> ch.optBoolean("active", true)
                    ch.has("enabled") -> ch.optBoolean("enabled", true)
                    else -> true
                }
                if (!isActive) continue

                val index = i + 1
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

                val artBytes = downloadArtworkBytes(resolvedCoverUrl)
                    ?: downloadArtworkBytes(DEFAULT_COVER)

                val metadataBuilder = MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist("Radio Pizzo Calabra")
                    .setArtworkUri(Uri.parse(resolvedCoverUrl))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)

                if (artBytes != null) {
                    metadataBuilder.setArtworkData(artBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }

                items.add(
                    MediaItem.Builder()
                        .setMediaId("channel_$index")
                        .setUri(streamUrl)
                        .setMediaMetadata(metadataBuilder.build())
                        .build()
                )
            }

            if (items.isNotEmpty()) items else buildFallbackChannels()
        } catch (e: Exception) {
            buildFallbackChannels()
        }
    }

    private fun buildFallbackChannels(): List<MediaItem> {
        return (1..20).map { i ->
            val coverUrl = "https://www.ceravologiorgio.it/cover$i.png"
            val artBytes = downloadArtworkBytes(coverUrl) ?: downloadArtworkBytes(DEFAULT_COVER)

            val metadataBuilder = MediaMetadata.Builder()
                .setTitle("Negozio $i")
                .setArtist("Radio Pizzo Calabra")
                .setArtworkUri(Uri.parse(coverUrl))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)

            if (artBytes != null) {
                metadataBuilder.setArtworkData(artBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }

            MediaItem.Builder()
                .setMediaId("channel_$i")
                .setUri("https://radio.ceravologiorgio.it/negozio$i")
                .setMediaMetadata(metadataBuilder.build())
                .build()
        }
    }
}
