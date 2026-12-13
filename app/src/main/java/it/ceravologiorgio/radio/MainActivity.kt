package it.ceravologiorgio.radio

import android.content.ComponentName
import android.os.Bundle
import android.widget.ArrayAdapter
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val statusView = TextView(this).apply {
            text = "Caricamento canali da config.json..."
            textSize = 18f
            setPadding(32, 32, 32, 24)
        }

        val listView = ListView(this)
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(statusView)
            addView(listView)
        }
        setContentView(layout)

        val sessionToken = SessionToken(this, ComponentName(this, RadioPlaybackService::class.java))
        val browserFuture = MediaBrowser.Builder(this, sessionToken).buildAsync()

        browserFuture.addListener({
            val mediaBrowser = browserFuture.get()
            browser = mediaBrowser

            val childrenFuture = mediaBrowser.getChildren(RadioPlaybackService.ROOT_ID, 0, 50, null)
            childrenFuture.addListener({
                val result = childrenFuture.get()
                loadedItems.clear()
                result.value?.let { loadedItems.addAll(it) }

                val titles = loadedItems.map { it.mediaMetadata.title?.toString() ?: it.mediaId }
                statusView.text = "Canali attivi (${titles.size}) - Tocca per ascoltare:"
                listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, titles)

                listView.setOnItemClickListener { _, _, position, _ ->
                    val selected = loadedItems[position]
                    mediaBrowser.setMediaItem(selected)
                    mediaBrowser.prepare()
                    mediaBrowser.play()
                    statusView.text = "In riproduzione: ${selected.mediaMetadata.title}"
                }
            }, MoreExecutors.directExecutor())
        }, MoreExecutors.directExecutor())
    }

    override fun onDestroy() {
        browser?.release()
        super.onDestroy()
    }
}
