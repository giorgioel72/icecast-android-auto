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
import androidx.media3.common.Player
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors

class MainActivity : AppCompatActivity() {

    private var browser: MediaBrowser? = null
    private val loadedItems = mutableListOf<MediaItem>()
    private var currentIndex: Int = -1

    private lateinit var headerSubtitle: TextView
    private lateinit var coverView: ImageView
    private lateinit var trackTitleView: TextView
    private lateinit var trackArtistView: TextView
    private lateinit var btnPrev: Button
    private lateinit var btnPlayPause: Button
    private lateinit var btnNext: Button
    private lateinit var listView: ListView
    private lateinit var channelAdapter: ChannelAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Sfondo principale scuro elegante stile Web Radio
        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }

        // Barra superiore con titolo app e pulsante Aggiorna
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

        val btnRefresh = Button(this).apply {
            text = "↻ Aggiorna"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = createRoundedBg("#1E293B", 12)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { loadChannels() }
        }

        topBar.addView(titleBlock)
        topBar.addView(btnRefresh)
        rootLayout.addView(topBar)

        // Scheda Player Centrale (Copertina direttamente sopra il titolo del flusso + controlli)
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

        // Copertina grande del flusso in onda
        coverView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(170), dp(170)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = createRoundedBg("#334155", 16)
            setImageResource(android.R.drawable.ic_media_play)
        }

        // Titolo del flusso (posizionato immediatamente sotto la copertina)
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

        // Barra pulsanti: Sinistra (Precedente) - Centro (Play/Pausa) - Destra (Successivo)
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
                        if (currentIndex == -1 && loadedItems.isNotEmpty()) {
                            playChannelAt(0)
                        } else {
                            player.play()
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

        // Intestazione elenco canali
        val listLabel = TextView(this).apply {
            text = "TUTTI I CANALI"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(4), 0, 0, dp(8))
        }
        rootLayout.addView(listLabel)

        // Lista canali con mini-copertina a sinistra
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

        // Connessione al servizio Media3
        val sessionToken = SessionToken(this, ComponentName(this, RadioPlaybackService::class.java))
        val browserFuture = MediaBrowser.Builder(this, sessionToken).buildAsync()

        browserFuture.addListener({
            val mediaBrowser = browserFuture.get()
            browser = mediaBrowser

            mediaBrowser.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    btnPlayPause.text = if (isPlaying) "⏸" else "▶"
                    if (currentIndex in loadedItems.indices) {
                        trackArtistView.text = if (isPlaying) "● IN ONDA LIVE" else "In pausa"
                    }
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    mediaItem?.let { item ->
                        val idx = loadedItems.indexOfFirst { it.mediaId == item.mediaId }
                        if (idx != -1) {
                            currentIndex = idx
                            updatePlayerUI(loadedItems[idx])
                            channelAdapter.notifyDataSetChanged()
                        }
                    }
                }
            })

            loadChannels()
        }, MoreExecutors.directExecutor())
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
                // Mostra in anteprima il primo canale senza avviarlo automaticamente
                updatePlayerUI(loadedItems[0], previewOnly = true)
            }
        }, MoreExecutors.directExecutor())
    }

    private fun playChannelAt(index: Int) {
        val mediaBrowser = browser ?: return
        if (loadedItems.isEmpty() || index !in loadedItems.indices) return

        currentIndex = index
        val selected = loadedItems[index]

        // Carica tutta la scaletta nel player così anche i tasti auto/Bluetooth scorrono i canali
        mediaBrowser.setMediaItems(loadedItems, index, 0L)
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
            coverView.setImageBitmap(bmp)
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
