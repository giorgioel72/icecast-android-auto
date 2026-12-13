package it.ceravologiorgio.radio

import android.content.ComponentName
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors

class MainActivity : AppCompatActivity() {

    private var browser: MediaBrowser? = null
    private val loadedItems = mutableListOf<MediaItem>()
    private lateinit var statusView: TextView
    private lateinit var coverView: ImageView
    private lateinit var listView: ListView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        coverView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(260, 260).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = 24
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
        }

        statusView = TextView(this).apply {
            text = "Caricamento canali..."
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(24, 16, 24, 16)
        }

        val btnPlayPause = Button(this).apply {
            text = "Pausa / Riprendi"
            setOnClickListener {
                browser?.let {
                    if (it.isPlaying) it.pause() else it.play()
                }
            }
        }

        val btnRefresh = Button(this).apply {
            text = "Aggiorna lista"
            setOnClickListener {
                loadChannels()
            }
        }

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(btnPlayPause)
            addView(btnRefresh)
        }

        listView = ListView(this)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(coverView)
            addView(statusView)
            addView(controlsRow)
            addView(listView)
        }
        setContentView(layout)

        val sessionToken = SessionToken(this, ComponentName(this, RadioPlaybackService::class.java))
        val browserFuture = MediaBrowser.Builder(this, sessionToken).buildAsync()

        browserFuture.addListener({
            browser = browserFuture.get()
            loadChannels()
        }, MoreExecutors.directExecutor())
    }

    private fun loadChannels() {
        val mediaBrowser = browser ?: return
        statusView.text = "Aggiornamento da config.json..."

        val childrenFuture = mediaBrowser.getChildren(RadioPlaybackService.ROOT_ID, 0, 50, null)
        childrenFuture.addListener({
            val result = childrenFuture.get()
            loadedItems.clear()
            result.value?.let { loadedItems.addAll(it) }

            val titles = loadedItems.map { it.mediaMetadata.title?.toString() ?: it.mediaId }
            statusView.text = "Canali attivi (${titles.size}) - Tocca per ascoltare"
            listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, titles)

            listView.setOnItemClickListener { _, _, position, _ ->
                val selected = loadedItems[position]
                mediaBrowser.setMediaItem(selected)
                mediaBrowser.prepare()
                mediaBrowser.play()
                statusView.text = "In onda: ${selected.mediaMetadata.title}"

                val artBytes = selected.mediaMetadata.artworkData
                if (artBytes != null) {
                    val bmp = BitmapFactory.decodeByteArray(artBytes, 0, artBytes.size)
                    coverView.setImageBitmap(bmp)
                }
            }
        }, MoreExecutors.directExecutor())
    }

    override fun onDestroy() {
        browser?.release()
        super.onDestroy()
    }
}
