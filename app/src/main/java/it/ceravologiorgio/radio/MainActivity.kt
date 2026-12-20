package it.ceravologiorgio.radio

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private var browser: MediaBrowser? = null
    private val loadedItems = mutableListOf<MediaItem>()
    private var currentIndex: Int = -1
    private var loopEnabled: Boolean = true

    private lateinit var headerSubtitle: TextView
    private lateinit var coverView: ImageView
    private lateinit var trackTitleView: TextView
    private lateinit var trackArtistView: TextView
    private lateinit var btnPrev: Button
    private lateinit var btnPlayPause: Button
    private lateinit var btnNext: Button
    private lateinit var btnLoop: Button
    private lateinit var listView: ListView
    private lateinit var channelAdapter: ChannelAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }

        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val appHeader = TextView(this).apply {
            text = "RADIO PIZZO CALABRA"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }

        headerSubtitle = TextView(this).apply {
            text = "Connessione ai canali in corso..."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
        }

        titleBlock.addView(appHeader)
        titleBlock.addView(headerSubtitle)

        btnLoop = Button(this).apply {
            text = "🔁 Loop Canale: ON"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#0F172A"))
            background = createRoundedBg("#38BDF8", 12)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { toggleLoop() }
        }

        val btnRefresh = Button(this).apply {
            text = "↻ Aggiorna"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = createRoundedBg("#1E293B", 12)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { loadChannels() }
        }

        topBar.addView(titleBlock)
        topBar.addView(btnLoop)
        topBar.addView(btnRefresh)
        rootLayout.addView(topBar)

        val playerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = createRoundedBg("#1E293B", 20)
            setPadding(dp(20), dp(20), dp(20), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16)
            }
        }

        coverView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(170), dp(170)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = createRoundedBg("#334155", 16)
            setImageResource(android.R.drawable.ic_media_play)
        }

        trackTitleView = TextView(this).apply {
            text = "Seleziona una stazione"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        trackArtistView = TextView(this).apply {
            text = "Streaming Diretto • In attesa"
            textSize = 13f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(16))
        }

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        btnPrev = Button(this).apply {
            text = "⏮"
            textSize = 20f
            setTextColor(Color.WHITE)
            background = createRoundedBg("#334155", 50)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                marginEnd = dp(18)
            }
            setOnClickListener { playPreviousChannel() }
        }

        btnPlayPause = Button(this).apply {
            text = "▶"
            textSize = 24f
            setTextColor(Color.parseColor("#0F172A"))
            background = createRoundedBg("#38BDF8", 60)
            layoutParams = LinearLayout.LayoutParams(dp(68), dp(68))
            setOnClickListener {
                browser?.let { player ->
                    if (player.isPlaying) {
                        player.pause()
                    } else {
                        if (currentIndex in loadedItems.indices) {
                            playChannelAt(currentIndex)
                        } else if (loadedItems.isNotEmpty()) {
                            playChannelAt(0)
                        }
                    }
                }
            }
        }

        btnNext = Button(this).apply {
            text = "⏭"
            textSize = 20f
            setTextColor(Color.WHITE)
            background = createRoundedBg("#334155", 50)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                marginStart = dp(18)
            }
            setOnClickListener { playNextChannel() }
        }

        controlsRow.addView(btnPrev)
        controlsRow.addView(btnPlayPause)
        controlsRow.addView(btnNext)

        playerCard.addView(coverView)
        playerCard.addView(trackTitleView)
        playerCard.addView(trackArtistView)
        playerCard.addView(controlsRow)
        rootLayout.addView(playerCard)

        val listLabel = TextView(this).apply {
            text = "TUTTI I CANALI"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(4), 0, 0, dp(8))
        }
        rootLayout.addView(listLabel)

        listView = ListView(this).apply {
            dividerHeight = dp(8)
            divider = null
        }
        channelAdapter = ChannelAdapter()
        listView.adapter = channelAdapter

        listView.setOnItemClickListener { _, _, position, _ ->
            playChannelAt(position)
        }

        rootLayout.addView(listView)
        setContentView(rootLayout)

        val sessionToken = SessionToken(this, ComponentName(this, RadioPlaybackService::class.java))
        val browserFuture = MediaBrowser.Builder(this, sessionToken).buildAsync()

        browserFuture.addListener({
            val mediaBrowser = browserFuture.get()
            browser = mediaBrowser

            loopEnabled = mediaBrowser.repeatMode != Player.REPEAT_MODE_OFF
            updateLoopButtonUI()

            mediaBrowser.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    btnPlayPause.text = if (isPlaying) "⏸" else "▶"
                    if (currentIndex in loadedItems.indices) {
                        trackArtistView.text = if (isPlaying) "● IN ONDA LIVE" else "In pausa"
                    }
                }

                override fun onRepeatModeChanged(repeatMode: Int) {
                    loopEnabled = repeatMode != Player.REPEAT_MODE_OFF
                    updateLoopButtonUI()
                }

                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    val art = mediaMetadata.artworkData
                    if (art != null) {
                        val bmp = BitmapFactory.decodeByteArray(art, 0, art.size)
                        if (bmp != null) coverView.setImageBitmap(bmp)
                    }
                }
            })

            loadChannels()
        }, MoreExecutors.directExecutor())
    }

    private fun toggleLoop() {
        val mediaBrowser = browser ?: return
        loopEnabled = !loopEnabled
        mediaBrowser.repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        updateLoopButtonUI()
    }

    private fun updateLoopButtonUI() {
        if (loopEnabled) {
            btnLoop.text = "🔁 Loop Canale: ON"
            btnLoop.setTextColor(Color.parseColor("#0F172A"))
            btnLoop.background = createRoundedBg("#38BDF8", 12)
        } else {
            btnLoop.text = "🔁 Loop Canale: OFF"
            btnLoop.setTextColor(Color.parseColor("#94A3B8"))
            btnLoop.background = createRoundedBg("#1E293B", 12)
        }
    }

    private fun loadChannels() {
        val mediaBrowser = browser ?: return
        headerSubtitle.text = "Sincronizzazione con config.json..."

        val childrenFuture = mediaBrowser.getChildren(RadioPlaybackService.ROOT_ID, 0, 50, null)
        childrenFuture.addListener({
            val result = childrenFuture.get()
            loadedItems.clear()
            result.value?.let { loadedItems.addAll(it) }

            headerSubtitle.text = "${loadedItems.size} stazioni attive"
            channelAdapter.notifyDataSetChanged()

            if (currentIndex in loadedItems.indices) {
                updatePlayerUI(loadedItems[currentIndex])
            } else if (loadedItems.isNotEmpty() && currentIndex == -1) {
                updatePlayerUI(loadedItems[0], previewOnly = true)
            }
        }, MoreExecutors.directExecutor())
    }

    private fun playChannelAt(index: Int) {
        val mediaBrowser = browser ?: return
        if (loadedItems.isEmpty() || index !in loadedItems.indices) return

        currentIndex = index
        val selected = loadedItems[index]

        mediaBrowser.repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        mediaBrowser.stop()
        mediaBrowser.clearMediaItems()
        mediaBrowser.setMediaItem(selected)
        mediaBrowser.prepare()
        mediaBrowser.play()

        updatePlayerUI(selected)
        channelAdapter.notifyDataSetChanged()
        listView.smoothScrollToPosition(index)
    }

    private fun playPreviousChannel() {
        if (loadedItems.isEmpty()) return
        val prevIndex = if (currentIndex <= 0) loadedItems.size - 1 else currentIndex - 1
        playChannelAt(prevIndex)
    }

    private fun playNextChannel() {
        if (loadedItems.isEmpty()) return
        val nextIndex = if (currentIndex < 0 || currentIndex >= loadedItems.size - 1) 0 else currentIndex + 1
        playChannelAt(nextIndex)
    }

    private fun updatePlayerUI(item: MediaItem, previewOnly: Boolean = false) {
        trackTitleView.text = item.mediaMetadata.title ?: item.mediaId
        trackArtistView.text = if (previewOnly) "Pronto • Tocca Play per ascoltare" else "● IN ONDA LIVE"

        val artBytes = item.mediaMetadata.artworkData
        if (artBytes != null) {
            val bmp = BitmapFactory.decodeByteArray(artBytes, 0, artBytes.size)
            if (bmp != null) {
                coverView.setImageBitmap(bmp)
                return
            }
        }

        // Fallback: prova a scaricare da artworkUri in background
        val uri = item.mediaMetadata.artworkUri
        if (uri != null) {
            Thread {
                try {
                    val conn = (URL(uri.toString()).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000
                        readTimeout = 6000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "RadioPizzoCalabra/1.0")
                    }
                    conn.connect()
                    if (conn.responseCode in 200..299) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        conn.disconnect()
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) {
                            runOnUiThread {
                                if (currentIndex in loadedItems.indices &&
                                    loadedItems[currentIndex].mediaId == item.mediaId
                                ) {
                                    coverView.setImageBitmap(bmp)
                                }
                            }
                        }
                    } else {
                        conn.disconnect()
                        runOnUiThread { coverView.setImageResource(android.R.drawable.ic_media_play) }
                    }
                } catch (_: Exception) {
                    runOnUiThread { coverView.setImageResource(android.R.drawable.ic_media_play) }
                }
            }.start()
        } else {
            coverView.setImageResource(android.R.drawable.ic_media_play)
        }
    }

    private inner class ChannelAdapter : BaseAdapter() {
        override fun getCount(): Int = loadedItems.size
        override fun getItem(position: Int): Any = loadedItems[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = loadedItems[position]
            val isSelected = position == currentIndex

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = createRoundedBg(if (isSelected) "#0284C7" else "#1E293B", 14)
                setPadding(dp(12), dp(10), dp(14), dp(10))
            }

            val thumb = ImageView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                    marginEnd = dp(12)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = createRoundedBg("#334155", 10)
            }

            val artBytes = item.mediaMetadata.artworkData
            if (artBytes != null) {
                val bmp: Bitmap? = BitmapFactory.decodeByteArray(artBytes, 0, artBytes.size)
                thumb.setImageBitmap(bmp)
            } else {
                thumb.setImageResource(android.R.drawable.ic_media_play)
            }

            val textCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            val titleTv = TextView(this@MainActivity).apply {
                text = item.mediaMetadata.title ?: item.mediaId
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val subTv = TextView(this@MainActivity).apply {
                text = if (isSelected) "In riproduzione" else "Canale #${position + 1}"
                textSize = 12f
                setTextColor(if (isSelected) Color.parseColor("#E0F2FE") else Color.parseColor("#94A3B8"))
            }

            textCol.addView(titleTv)
            textCol.addView(subTv)

            val badge = TextView(this@MainActivity).apply {
                text = if (isSelected) "🔊" else "▶"
                textSize = 15f
                setTextColor(Color.WHITE)
            }

            row.addView(thumb)
            row.addView(textCol)
            row.addView(badge)

            return row
        }
    }

    private fun createRoundedBg(hexColor: String, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.parseColor(hexColor))
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onDestroy() {
        browser?.release()
        super.onDestroy()
    }
}
