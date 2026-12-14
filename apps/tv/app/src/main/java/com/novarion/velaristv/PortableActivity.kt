package com.novarion.velaristv

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.View
import android.view.Gravity
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

@UnstableApi
class PortableActivity : Activity() {
    private data class Entry(val uri: Uri, val name: String, val category: String, val folder: String, val poster: Uri?)
    private data class Doc(val uri: Uri, val name: String, val mime: String)
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("velaris_portable", MODE_PRIVATE) }
    private var entries = emptyList<Entry>()
    private var category = "Alle"
    private var player: ExoPlayer? = null
    private var playing: Entry? = null
    private var generation = 0
    private var selectedUri: Uri? = null
    private var selectedFolder: String? = null
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun accent() = VelarisDesign.color("accent", 0xFF7C5CFC.toInt())
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        VelarisDesign.load(this)
        VelarisDesign.setCategory("Start")
        showLibrary()
        prefs.getString("tree", null)?.let { scan(Uri.parse(it)) }
    }
    private fun choose() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 81)
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Dieser Fernseher bietet keine Ordnerauswahl an.", Toast.LENGTH_LONG).show()
        }
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 81 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val old = prefs.getString("tree", null)
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs.edit().putString("tree", uri.toString()).apply()
            if (old != null && old != uri.toString()) runCatching {
                contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (_: SecurityException) {
            prefs.edit().remove("tree").apply()
        }
        scan(uri)
    }
    private fun children(tree: Uri, parent: Uri): List<Doc> {
        val id = DocumentsContract.getDocumentId(parent)
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val result = mutableListOf<Doc>()
        contentResolver.query(query, arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { cursor ->
            while (cursor.moveToNext() && !Thread.currentThread().isInterrupted) {
                result.add(Doc(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)),
                    cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty()))
            }
        } ?: error("Datenträger nicht verfügbar")
        return result
    }
    private fun scan(tree: Uri) {
        selectedUri = tree
        val request = ++generation
        entries = emptyList()
        selectedFolder = null
        category = "Alle"
        showLibrary("Mediathek wird eingelesen …")
        worker.execute {
            val result = runCatching {
                val found = mutableListOf<Entry>()
                val visited = hashSetOf<Uri>()
                val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                fun walk(dir: Uri, path: List<String>, inheritedPoster: Uri?) {
                    if (Thread.currentThread().isInterrupted || path.size > 24 || !visited.add(dir)) return
                    val docs = children(tree, dir)
                    val poster = docs.firstOrNull { it.name.lowercase() in setOf("poster.jpg", "poster.png", "folder.jpg", "cover.jpg") }?.uri ?: inheritedPoster
                    for (doc in docs) {
                        if (doc.mime == DocumentsContract.Document.MIME_TYPE_DIR) walk(doc.uri, path + doc.name, poster)
                        else if (doc.mime.startsWith("video/") || doc.name.substringAfterLast('.').lowercase() in setOf("mp4","mkv","webm","avi","mov","m4v","ts","mpg","mpeg")) {
                            val cat = when(path.firstOrNull()?.lowercase()) {
                                "movies", "filme" -> "Filme"
                                "series", "serien", "tv shows" -> "Serien"
                                "anime", "animes" -> "Anime"
                                "anime movies", "anime filme" -> "Anime Filme"
                                "cartoons" -> "Cartoons"
                                "animation" -> "Animation"
                                else -> "Videos"
                            }
                            val art = docs.firstOrNull { it.name.substringBeforeLast('.') == doc.name.substringBeforeLast('.') && it.name.substringAfterLast('.').lowercase() in setOf("jpg","jpeg","png") }?.uri ?: poster
                            found.add(Entry(doc.uri, doc.name.substringBeforeLast('.'), cat, path.joinToString(" / "), art))
                        }
                    }
                }
                walk(root, emptyList(), null)
                found.sortedWith(compareBy({ it.folder.lowercase() }, { it.name.lowercase() }))
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || request != generation) return@runOnUiThread
                entries = result.getOrDefault(emptyList())
                showLibrary(if (result.isFailure) "USB nicht verfügbar. Bitte erneut auswählen." else null)
            }
        }
    }
    private fun label(value: String, size: Float) = TextView(this).apply {
        text = value; textSize = size; setTextColor(Color.WHITE)
    }
    private fun action(value: String, click: () -> Unit) = Button(this).apply {
        text = value; isAllCaps = false; isFocusable = true; setTextColor(Color.WHITE)
        fun style(focus: Boolean) { background = GradientDrawable().apply {
            setColor(if (focus) accent() else 0xFF22212E.toInt())
            cornerRadius = dp(12).toFloat()
            if (focus) setStroke(dp(2), Color.WHITE)
        } }
        style(false); setOnFocusChangeListener { _, focus -> style(focus) }
        setOnClickListener { click() }
    }
    private fun showLibrary(message: String? = null) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(40), dp(24), dp(40), dp(24))
            setBackgroundColor(VelarisDesign.color("background", 0xFF08080D.toInt()))
        }
        root.addView(label("VELARIS  /  PORTABLE", 28f).apply { setTextColor(accent()); typeface = Typeface.DEFAULT_BOLD })
        val controls = LinearLayout(this)
        controls.addView(action("USB-Ordner wählen") { choose() })
        controls.addView(action("Aktualisieren") { selectedUri?.let { scan(it) } ?: choose() })
        controls.addView(action("Zurück zu Velaris") { finish() })
        root.addView(controls)
        val tabs = LinearLayout(this)
        for (cat in listOf("Alle") + entries.map { it.category }.distinct()) {
            tabs.addView(action(if (cat == category) "• " + cat else cat) {
                category = cat; selectedFolder = null; showLibrary()
            })
        }
        root.addView(HorizontalScrollView(this).apply { addView(tabs) })
        root.addView(label(message ?: (selectedFolder ?: if (entries.isEmpty()) "USB-Stick anschließen und Medienordner auswählen." else "${entries.size} lokale Videos · Offline"), 16f))
        val scroll = ScrollView(this)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rows)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val filtered = entries.filter { category == "Alle" || it.category == category }
        val grouped = filtered.groupBy { it.folder }
        if (selectedFolder != null) rows.addView(action("‹ Alle Ordner") { selectedFolder = null; showLibrary() })
        var row: LinearLayout? = null
        var count = 0
        fun card(title: String, poster: Uri?, click: () -> Unit) {
            if (count % 4 == 0) {
                row = LinearLayout(this); rows.addView(row)
            }
            val tile = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isFocusable = true; isClickable = true
                fun style(focused: Boolean) { background = GradientDrawable().apply {
                    setColor(if (focused) accent() else 0xFF22212E.toInt()); cornerRadius = dp(12).toFloat()
                    if (focused) setStroke(dp(2), Color.WHITE)
                } }
                style(false); setOnFocusChangeListener { _, focus -> style(focus) }; setOnClickListener { click() }
            }
            val image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageResource(R.drawable.velaris_logo) }
            tile.addView(image, LinearLayout.LayoutParams(-1, dp(135)))
            tile.addView(label(title, 15f).apply { maxLines = 2; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, dp(56)))
            row!!.addView(tile, LinearLayout.LayoutParams(0, dp(200), 1f).apply { setMargins(dp(5),dp(5),dp(5),dp(5)) })
            if (poster != null) worker.execute {
                val bitmap = runCatching {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(poster)?.use { BitmapFactory.decodeStream(it, null, options) }
                    options.inSampleSize = 1
                    while (options.outWidth / options.inSampleSize > 600 || options.outHeight / options.inSampleSize > 600) options.inSampleSize *= 2
                    options.inJustDecodeBounds = false
                    contentResolver.openInputStream(poster)?.use { BitmapFactory.decodeStream(it, null, options) }
                }.getOrNull()
                runOnUiThread { if (!isDestroyed && image.isAttachedToWindow && bitmap != null) image.setImageBitmap(bitmap) }
            }
            count++
        }
        for ((folder, videos) in grouped) {
            if (selectedFolder != null && folder != selectedFolder) continue
            if (selectedFolder == null && folder.isNotEmpty() && videos.size > 1) {
                card(folder + " · " + videos.size, videos.first().poster) { selectedFolder = folder; showLibrary() }
            } else for (entry in videos) card(entry.name, entry.poster) { play(entry) }
        }
        setContentView(root)
        controls.getChildAt(0).requestFocus()
    }
    private fun play(entry: Entry) {
        releasePlayer()
        val p = ExoPlayer.Builder(this).build()
        player = p; playing = entry
        val view = PlayerView(this).apply { player = p; useController = true; isFocusable = true }
        setContentView(view); view.requestFocus()
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(this@PortableActivity, "Video nicht abspielbar oder USB getrennt.", Toast.LENGTH_LONG).show()
                releasePlayer(); showLibrary()
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    releasePlayer(true); showLibrary()
                }
            }
        })
        p.setMediaItem(MediaItem.fromUri(entry.uri))
        p.seekTo(prefs.getLong("position:" + entry.uri, 0L))
        p.prepare(); p.playWhenReady = true
    }
    private fun releasePlayer(completed: Boolean = false) {
        val p = player ?: return
        playing?.let { prefs.edit().putLong("position:" + it.uri, if (completed) 0L else p.currentPosition.coerceAtLeast(0L)).apply() }
        player = null; playing = null; p.release()
    }
    override fun onStop() {
        super.onStop()
        if (player != null) { releasePlayer(); showLibrary() }
    }
    override fun onBackPressed() {
        if (player != null) { releasePlayer(); showLibrary() }
        else if (selectedFolder != null) { selectedFolder = null; showLibrary() }
        else super.onBackPressed()
    }
    override fun onDestroy() { generation++; releasePlayer(); worker.shutdownNow(); super.onDestroy() }
}
