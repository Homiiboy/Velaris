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
    private data class Entry(val uri: Uri, val name: String, val category: String, val folder: String, val poster: Uri?, val backdrop: Uri?)
    private data class Doc(val uri: Uri, val name: String, val mime: String)
    private val worker = Executors.newSingleThreadExecutor()
    private val artworkWorker = Executors.newFixedThreadPool(2)
    private val artworkCache = object : android.util.LruCache<String, android.graphics.Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private var screenRevision = 0
    private var focusKey: String? = null
    private var previousAccentSection = "Start"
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
        previousAccentSection = VelarisDesign.currentCategory()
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
        artworkCache.evictAll()
        focusKey = null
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
                fun walk(dir: Uri, path: List<String>, inheritedPoster: Uri?, inheritedBackdrop: Uri?) {
                    if (Thread.currentThread().isInterrupted || path.size > 24 || !visited.add(dir)) return
                    val docs = children(tree, dir)
                    val poster = docs.firstOrNull { it.name.lowercase() in setOf("poster.jpg", "poster.png", "folder.jpg", "cover.jpg") }?.uri ?: inheritedPoster
                    val backdrop = docs.firstOrNull { it.name.lowercase() in setOf("backdrop.jpg", "backdrop.png", "fanart.jpg", "fanart.png") }?.uri ?: inheritedBackdrop
                    for (doc in docs) {
                        if (doc.mime == DocumentsContract.Document.MIME_TYPE_DIR) walk(doc.uri, path + doc.name, poster, backdrop)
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
                            found.add(Entry(doc.uri, doc.name.substringBeforeLast('.'), cat, path.joinToString(" / "), art, backdrop))
                        }
                    }
                }
                walk(root, emptyList(), null, null)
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
    private data class Tile(val key: String, val title: String, val subtitle: String, val entry: Entry, val folder: String? = null)

    private fun loadArtwork(image: ImageView, uri: Uri?, maxSize: Int, revision: Int) {
        if (uri == null) return
        val key = "${uri}:$maxSize"
        artworkCache.get(key)?.let { image.setImageBitmap(it); return }
        artworkWorker.execute {
            if (Thread.currentThread().isInterrupted) return@execute
            val bitmap = runCatching {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                if (options.outWidth <= 0 || options.outHeight <= 0) return@runCatching null
                options.inSampleSize = 1
                while (options.outWidth / options.inSampleSize > maxSize || options.outHeight / options.inSampleSize > maxSize) options.inSampleSize *= 2
                options.inJustDecodeBounds = false
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            }.getOrNull()
            runOnUiThread {
                if (!isDestroyed && revision == screenRevision && bitmap != null) {
                    artworkCache.put(key, bitmap)
                    image.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun tiles(source: List<Entry>): List<Tile> {
        val result = mutableListOf<Tile>()
        for ((folder, videos) in source.groupBy { it.folder }) {
            if (selectedFolder != null && selectedFolder != folder) continue
            if (selectedFolder == null && folder.isNotEmpty() && videos.size > 1) {
                result.add(Tile("folder:$folder", folder.substringAfter(" / ").replace(" / ", " · "), "${videos.size} Videos", videos.first(), folder))
            } else for (entry in videos) {
                result.add(Tile(entry.uri.toString(), entry.name, entry.category, entry))
            }
        }
        return result
    }

    private fun openTile(tile: Tile) {
        focusKey = tile.key
        if (tile.folder != null) { selectedFolder = tile.folder; focusKey = null; showLibrary() }
        else play(tile.entry)
    }

    private fun showLibrary(message: String? = null) {
        val revision = ++screenRevision
        VelarisDesign.setCategory(if (category == "Alle") "Start" else category)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(VelarisDesign.color("background", 0xFF08080D.toInt()))
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(36), dp(12), dp(36), dp(8))
            setBackgroundColor(0xFF101018.toInt())
        }
        header.addView(label("VELARIS", 24f).apply {
            setTextColor(accent()); typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.12f
        })
        header.addView(label("  PORTABLE", 12f).apply { setTextColor(Color.LTGRAY) })
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val nav = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; isFocusable = false
            addView(tabs)
        }
        header.addView(nav, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(20) })
        val categories = listOf("Alle", "Filme", "Serien", "Anime", "Anime Filme", "Animation", "Cartoons", "Videos")
            .filter { it == "Alle" || entries.any { e -> e.category == it } }
        var activeTab: View? = null
        for (cat in categories) {
            val tab = action(if (cat == "Alle") "Start" else cat) {
                category = cat; selectedFolder = null; focusKey = null; showLibrary()
            }
            if (cat == category) {
                activeTab = tab
                tab.setTextColor(accent())
            }
            tabs.addView(tab, LinearLayout.LayoutParams(-2, dp(46)).apply { marginEnd = dp(6) })
        }
        val usb = action("USB") { choose() }
        header.addView(usb)
        header.addView(action("↻") { selectedUri?.let { scan(it) } ?: choose() }.apply { contentDescription = "Mediathek aktualisieren" })
        header.addView(action("Jellyfin") { finish() })
        root.addView(header)
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFocusable = false; clipToPadding = false }
        val rows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(36), dp(8), dp(36), dp(36))
            clipChildren = false; clipToPadding = false
        }
        scroll.addView(rows)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val filtered = entries.filter { category == "Alle" || it.category == category }
        val available = tiles(filtered)
        val resume = entries.filter { prefs.getLong("position:" + it.uri, 0L) > 0L }
        var restoreView: View? = null
        var firstCard: View? = null

        if (selectedFolder != null) {
            rows.addView(action("‹ Zurück zur Übersicht") { selectedFolder = null; focusKey = null; showLibrary() })
            rows.addView(label(selectedFolder.orEmpty(), 28f).apply { typeface = Typeface.DEFAULT_BOLD })
        } else if (available.isNotEmpty() && message == null) {
            val featured = available.firstOrNull { it.entry.backdrop != null } ?: available.first()
            val hero = FrameLayout(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF302746.toInt(), 0xFF101018.toInt()))
            }
            val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            if (featured.entry.backdrop != null) {
                hero.addView(image, FrameLayout.LayoutParams(-1, -1))
                loadArtwork(image, featured.entry.backdrop, 1280, revision)
            } else if (featured.entry.poster != null) {
                image.scaleType = ImageView.ScaleType.FIT_CENTER
                hero.addView(image, FrameLayout.LayoutParams(dp(220), -1, Gravity.END))
                loadArtwork(image, featured.entry.poster, 720, revision)
            }
            hero.addView(View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF08080D.toInt(), 0xDD08080D.toInt(), 0x1808080D))
            }, FrameLayout.LayoutParams(-1, -1))
            val copy = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(24), dp(12), dp(24), dp(12))
            }
            copy.addView(label("LOKALE MEDIATHEK  ·  OFFLINE", 13f).apply { setTextColor(accent()); typeface = Typeface.DEFAULT_BOLD })
            copy.addView(label(featured.title, 34f).apply { typeface = Typeface.DEFAULT_BOLD; maxLines = 2 })
            copy.addView(label(featured.subtitle + "  ·  Direkt vom USB", 16f).apply { setTextColor(Color.LTGRAY) })
            val play = action(if (featured.folder != null) "Öffnen  ›" else "▶  Abspielen") { openTile(featured) }
            copy.addView(play, LinearLayout.LayoutParams(dp(190), dp(52)).apply { topMargin = dp(14) })
            hero.addView(copy, FrameLayout.LayoutParams(dp(440), -1, Gravity.START))
            rows.addView(hero, LinearLayout.LayoutParams(-1, dp(280)).apply { bottomMargin = dp(18) })
            firstCard = play
        }

        fun addRow(title: String, items: List<Tile>) {
            if (items.isEmpty()) return
            rows.addView(label(title, 23f).apply {
                typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(14), 0, dp(8))
            })
            val strip = LinearLayout(this).apply { clipChildren = false; clipToPadding = false; setPadding(dp(4), dp(5), dp(12), dp(8)) }
            val horizontal = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false; isFocusable = false; clipToPadding = false
                addView(strip)
            }
            for (tile in items) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    fun style(focus: Boolean) {
                        background = GradientDrawable().apply {
                            setColor(if (focus) 0xFF302A43.toInt() else VelarisDesign.color("surface", 0xFF18181E.toInt()))
                            cornerRadius = dp(12).toFloat()
                            if (focus) setStroke(dp(2), accent())
                        }
                    }
                    style(false)
                    setOnFocusChangeListener { _, focus -> style(focus); if (focus) focusKey = tile.key }
                    setOnClickListener { openTile(tile) }
                }
                val poster = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0xFF252331.toInt())
                    if (tile.entry.poster == null) {
                        scaleType = ImageView.ScaleType.FIT_CENTER; setImageResource(R.drawable.velaris_logo)
                    }
                }
                card.addView(poster, LinearLayout.LayoutParams(-1, dp(170)))
                loadArtwork(poster, tile.entry.poster, 360, revision)
                card.addView(label(tile.title, 15f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(-1, dp(42)))
                card.addView(label(tile.subtitle, 12f).apply { setTextColor(Color.LTGRAY); maxLines = 1 })
                strip.addView(card, LinearLayout.LayoutParams(dp(128), dp(244)).apply { marginEnd = dp(10) })
                if (firstCard == null) firstCard = card
                if (restoreView == null && tile.key == focusKey) restoreView = card
            }
            rows.addView(horizontal)
        }

        if (message != null || available.isEmpty()) {
            rows.addView(label(message ?: "Keine lokalen Videos. USB-Stick anschließen und Medienordner auswählen.", 20f))
            rows.addView(action("USB-Ordner auswählen") { choose() }, LinearLayout.LayoutParams(dp(280), dp(56)))
        } else if (selectedFolder != null) {
            addRow("Videos", available)
        } else if (category == "Alle") {
            addRow("Weiterschauen", resume.map { Tile(it.uri.toString(), it.name, it.category, it) })
            for (cat in categories.filter { it != "Alle" }) addRow(cat, tiles(entries.filter { it.category == cat }))
        } else {
            addRow(category, available)
        }
        rows.addView(label("${entries.size} lokale Videos  ·  Keine Serververbindung erforderlich", 13f).apply {
            setTextColor(Color.GRAY); setPadding(0, dp(24), 0, 0)
        })
        setContentView(root)
        root.post { (restoreView ?: activeTab ?: firstCard ?: usb).requestFocus() }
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
    override fun onDestroy() { generation++; screenRevision++; releasePlayer(); worker.shutdownNow(); artworkWorker.shutdownNow(); artworkCache.evictAll(); VelarisDesign.setCategory(previousAccentSection); super.onDestroy() }
}
