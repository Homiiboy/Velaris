package com.novarion.velaristv

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Button
import android.widget.LinearLayout
import android.view.Gravity
import android.app.AlertDialog
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.ui.PlayerView
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener
import com.novarion.velaristv.PlaybackSegmentPolicy.Kind
import com.novarion.velaristv.PlaybackSegmentPolicy.Segment
import java.net.URLEncoder
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

@UnstableApi
class PlayerActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    // Playback URL negotiation must not queue behind optional title/segment requests.
    private val playbackIo = Executors.newSingleThreadExecutor()
    private val segmentIo = Executors.newSingleThreadExecutor()
    private val chapterIo = Executors.newSingleThreadExecutor()
    private var player: ExoPlayer? = null
    private var itemId = ""
    private var server = ""
    private var token = ""
    private var startTicks = 0L
    private var sessionStarted = false
    private var stoppedReported = false
    private var nextItemId = ""
    private var userId = ""
    private var mediaSourceId = ""
    private var availableTracks: Tracks? = null
    // Segment data and views are owned by the main thread.
    private var mediaSegments: List<Segment> = emptyList()
    private val skipButtons = mutableMapOf<Kind, Button>()
    private var endActions: LinearLayout? = null
    private var transportControlsVisible = false
    private var playbackReadyForActions = false
    private var lastSkippedSegment: Segment? = null
    private var statsText: TextView? = null
    private var titleText: TextView? = null
    private var playbackTimeText: TextView? = null
    private var nextOverlay: Button? = null
    private var nextEpisodeLabel = ""
    private var nextActionGroup: LinearLayout? = null
    private var nextTitle: TextView? = null
    private var dismissNextButton: Button? = null
    private var creditButton: Button? = null
    private var chapterItem: CreditChapterPolicy.Item? = null
    private var chapterLookupComplete = false
    private var cachedChapterDuration = -1L
    private var cachedChapterSpans: List<CreditChapterPolicy.Span> = emptyList()
    private var cachedChapterSegments: List<Segment> = emptyList()
    private var pendingCreditTarget: Long? = null
    private var creditSeekStartedAt = 0L
    private var dismissedFor = ""
    private var nextResolvedFor = ""
    private var autoNextEnabled = true
    private var lastPlaybackLabel = "Auto"
    private var triedCompatibleFallback = false
    private var playbackRequestSerial = 0
    private var preloadOfferedFor = ""
    private var prepareStartedAt = 0L
    private var firstFrameLogged = false
    private fun preloadAccount()=TvCatalogSession(server,userId,token)
    private var lastMediaInfo = ""
    private var playerViewRef: PlayerView? = null
    private var cinematicPlayerActions: LinearLayout? = null
    private var timeline: DefaultTimeBar? = null
    private var scrubPositionMs: Long? = null
    private var releasedPositionMs = 0L
    private var shouldResumeAfterStop = false
    private val introUiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val introUiTick = object : Runnable {
        override fun run() {
            updatePlaybackTime()
            updateEpisodeActions()
            introUiHandler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        server = intent.getStringExtra("server").orEmpty()
        token = intent.getStringExtra("token").orEmpty()
        itemId = intent.getStringExtra("itemId").orEmpty()
        userId = intent.getStringExtra("userId").orEmpty()
        startTicks = intent.getLongExtra("startTicks", 0L)
        nextItemId = intent.getStringExtra("nextItemId").orEmpty()
        autoNextEnabled=getSharedPreferences("velaris_tv",MODE_PRIVATE).getBoolean("auto_next",true)
        if (server.isBlank() || token.isBlank() || itemId.isBlank()) {
            android.widget.Toast.makeText(this, "Ungültige Wiedergabeparameter", android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }
        // The player decor view is not attached yet: applying insets here
        // crashes on Android 15 / Google TV emulators (PhoneWindow.getInsetsController).
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val playerView = PlayerView(this).apply {
            useController = true
            controllerShowTimeoutMs = 4000
            controllerHideOnTouch = true
            setShowRewindButton(true)
            setShowFastForwardButton(true)
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                val show = visibility == View.VISIBLE
                transportControlsVisible = show
                titleText?.visibility = if (show) View.VISIBLE else View.GONE
                playbackTimeText?.visibility = if (show) View.VISIBLE else View.GONE
                cinematicPlayerActions?.visibility = if(show) View.VISIBLE else View.GONE
                if (show) updatePlaybackTime()
            })
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            // Respect the user's TV subtitle size without changing the font family.
            subtitleView?.setFractionalTextSize(
                getSharedPreferences("velaris_tv",MODE_PRIVATE).getFloat("subtitle_scale",0.0533f)
            )
        }
        playerViewRef=playerView
        styleMediaControls(playerView)
        configureTimeline(playerView)
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        root.addView(TextView(this).apply {
            text = "VELARIS"; textSize = 15f; setTextColor(0x88FFFFFF.toInt()); typeface=Typeface.DEFAULT_BOLD
            setPadding(28, 18, 0, 0)
        })
        // One small, transparent, right-aligned action area; no artwork card.
        // Leave extra space for D-pad focus scaling inside the TV safe area.
        val actionArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            clipChildren = false
            clipToPadding = false
        }
        endActions = actionArea
        for (kind in Kind.values()) {
            val button = Button(this).apply {
                text = kind.label
                contentDescription = kind.label
                isAllCaps = false
                configureCompactPlaybackAction(this)
                visibility = View.GONE
                setOnClickListener {
                    val exo = player ?: return@setOnClickListener
                    if (!hasActionableMedia(exo) || !exo.isCurrentMediaItemSeekable)
                        return@setOnClickListener
                    val segment = PlaybackSegmentPolicy.active(exo.currentPosition, effectiveSegments(exo))[kind]
                        ?: return@setOnClickListener
                    if (!allowSegmentSkip(exo, segment, creditDecision(exo))) return@setOnClickListener
                    lastSkippedSegment = segment
                    skipSegment(exo, segment)
                    setActionVisible(this, false)
                }
            }
            skipButtons[kind] = button
            actionArea.addView(button, LinearLayout.LayoutParams(-2, playerPx(44)))
        }
        creditButton = Button(this).apply {
            configureCompactPlaybackAction(this)
            visibility = View.GONE
            setOnClickListener {
                val exo = player ?: return@setOnClickListener
                if (!hasActionableMedia(exo) || !exo.isCurrentMediaItemSeekable)
                    return@setOnClickListener
                // Re-read the decision at click time, not the last rendered label.
                val scene = creditDecision(exo).jump ?: return@setOnClickListener
                if (scene.startMs <= exo.currentPosition || scene.startMs >= exo.duration)
                    return@setOnClickListener
                pendingCreditTarget = scene.startMs
                creditSeekStartedAt = android.os.SystemClock.elapsedRealtime()
                exo.seekTo(scene.startMs)
                setActionVisible(this, false)
            }
        }
        actionArea.addView(creditButton, LinearLayout.LayoutParams(-2, playerPx(44)))
        statsText=TextView(this).apply { textSize=14f; setTextColor(Color.WHITE); setBackgroundColor(0xAA000000.toInt()); setPadding(18,12,18,12); visibility=View.GONE }
        root.addView(statsText,FrameLayout.LayoutParams(-2,-2,android.view.Gravity.START or android.view.Gravity.TOP).apply { marginStart=28; topMargin=54 })
        titleText=TextView(this).apply{
            textSize=19f;setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD
            setPadding(playerPx(14),playerPx(9),playerPx(14),playerPx(9))
            setShadowLayer(playerPx(3).toFloat(),0f,0f,Color.BLACK)
            visibility=View.GONE
        }
        root.addView(titleText,FrameLayout.LayoutParams(-2,-2,android.view.Gravity.START or android.view.Gravity.BOTTOM).apply{marginStart=34;bottomMargin=42})
        playbackTimeText = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(playerPx(14),playerPx(9),playerPx(14),playerPx(9))
            setShadowLayer(playerPx(3).toFloat(),0f,0f,Color.BLACK)
            visibility = View.GONE
        }
        root.addView(playbackTimeText, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.END or android.view.Gravity.BOTTOM).apply {
            marginEnd = 34; bottomMargin = 42
        })
        // Approved prototype: title above a compact, transparent next-action,
        // with no thumbnail, colored card, or large popup. The small × retains
        // the ability to dismiss autoplay for this episode.
        nextActionGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            clipChildren = false
            clipToPadding = false
            visibility = View.GONE
        }
        nextTitle = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFFD7DEEB.toInt())
            setShadowLayer(playerPx(3).toFloat(), 0f, 0f, Color.BLACK)
            gravity = Gravity.END
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(playerPx(8), 0, playerPx(8), 0)
        }
        nextActionGroup!!.addView(nextTitle, LinearLayout.LayoutParams(-2, -2))
        val nextRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        nextOverlay = Button(this).apply {
            configureCompactPlaybackAction(this)
            text = "▶  Nächste Folge"
            contentDescription = "Nächste Folge abspielen"
            setOnClickListener {
                val exo = player ?: return@setOnClickListener
                if (!hasActionableMedia(exo) || !canOfferNext(exo, creditDecision(exo)))
                    return@setOnClickListener
                playNextEpisodeNow()
            }
        }
        nextRow.addView(nextOverlay, LinearLayout.LayoutParams(-2, playerPx(44)))
        dismissNextButton = Button(this).apply {
            configureCompactPlaybackAction(this)
            text = "×"
            contentDescription = "Nächste Folgenaktion schließen"
            setPadding(0, 0, 0, 0)
            setOnClickListener {
                dismissedFor = itemId
                TvPlaybackPreloader.invalidate(this@PlayerActivity)
                nextActionGroup?.let { setActionVisible(it, false) }
                playerView.requestFocus()
            }
        }
        nextRow.addView(dismissNextButton, LinearLayout.LayoutParams(playerPx(32), playerPx(44)))
        nextActionGroup!!.addView(nextRow, LinearLayout.LayoutParams(-2, -2))
        actionArea.addView(nextActionGroup, LinearLayout.LayoutParams(-2, -2))
        val safeParams = FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM).apply {
            marginEnd = playerPx(40)
            bottomMargin = playerPx(90)
        }
        root.addView(actionArea, safeParams)
        // Actual display bounds (not a fixed-width card). Recompute on resolution
        // / display changes and reserve the focus animation's extra width.
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val w = right - left
            val h = bottom - top
            if (w <= 0 || h <= 0 || (w == oldRight-oldLeft && h == oldBottom-oldTop))
                return@addOnLayoutChangeListener
            val insets = CreditChapterPolicy.actionInsets(w, h, resources.displayMetrics.density)
            safeParams.marginEnd = insets.rightPx
            safeParams.bottomMargin = insets.bottomPx
            skipButtons.values.forEach { it.maxWidth = insets.maxWidthPx }
            creditButton?.maxWidth = insets.maxWidthPx
            nextTitle?.maxWidth = insets.maxWidthPx
            nextOverlay?.maxWidth = (insets.maxWidthPx - playerPx(32)).coerceAtLeast(1)
            actionArea.layoutParams = safeParams
        }
        // Keep the proven Media3 controller for playback/seek, and add focus-safe
        // premium quick actions. These appear only while controls are shown.
        cinematicPlayerActions=createCinematicPlayerActions()
        // The visibility callback can run before these sibling views exist.
        cinematicPlayerActions?.visibility = if (transportControlsVisible) View.VISIBLE else View.GONE
        titleText?.visibility = if (transportControlsVisible) View.VISIBLE else View.GONE
        playbackTimeText?.visibility = if (transportControlsVisible) View.VISIBLE else View.GONE
        timeline?.let { bar ->
            (skipButtons.values.toList() + listOfNotNull(creditButton, nextOverlay)).forEach {
                it.nextFocusLeftId = bar.id
            }
        }
        root.addView(cinematicPlayerActions,FrameLayout.LayoutParams(-2,playerPx(58),Gravity.TOP or Gravity.END).apply{
            topMargin=playerPx(73);marginEnd=playerPx(35)
        })
        VelarisDesign.load(this)
        loadPlayerTitle(itemId)
        setContentView(root)
        // Wait for the player view to attach before changing system bars.
        root.post { if(!isFinishing && !isDestroyed) immersive() }

        val exo = createPlayer()
        player = exo
        playerView.player = exo
        attachPlayerListener(exo)
        preparePlayback(exo, itemId, startTicks)
        introUiHandler.removeCallbacks(introUiTick)
        introUiHandler.post(introUiTick)
        playerView.requestFocus()
    }

    private fun playerPx(dp:Int):Int=(dp*resources.displayMetrics.density+0.5f).toInt()

    /** Clean Minimal: no fill, outline or ripple, even when focused. */
    private fun minimalFocusAnimator(): android.animation.StateListAnimator {
        val animator = android.animation.StateListAnimator()
        fun scale(value:Float):android.animation.AnimatorSet = android.animation.AnimatorSet().apply {
            playTogether(
                android.animation.ObjectAnimator.ofFloat(null, "scaleX", value),
                android.animation.ObjectAnimator.ofFloat(null, "scaleY", value)
            )
            duration=130L
        }
        animator.addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_enabled),scale(1.10f))
        animator.addState(intArrayOf(),scale(1f))
        return animator
    }

    private fun minimalControlColors() = android.content.res.ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_focused), intArrayOf()),
        intArrayOf(0x66FFFFFF, Color.WHITE, 0xD9FFFFFF.toInt())
    )

    private fun styleMinimalAction(button:Button) {
        button.background=null
        button.foreground=null
        button.setTextColor(minimalControlColors())
        button.setShadowLayer(playerPx(3).toFloat(),0f,0f,0xCC000000.toInt())
        button.stateListAnimator=minimalFocusAnimator()
        button.setOnFocusChangeListener { _,focused ->
            button.setShadowLayer(playerPx(if(focused)5 else 3).toFloat(),0f,0f,
                if(focused)0x99FFFFFF.toInt() else 0xCC000000.toInt())
        }
    }

    private fun configureCompactPlaybackAction(button: Button) {
        button.isAllCaps = false
        button.textSize = 16f
        button.typeface = Typeface.DEFAULT_BOLD
        button.includeFontPadding = false
        button.minHeight = 0
        button.minimumHeight = 0
        button.minWidth = 0
        button.minimumWidth = 0
        button.maxLines = 1
        button.setSingleLine(true)
        button.ellipsize = null
        button.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        button.setPadding(playerPx(8), 0, playerPx(8), 0)
        button.setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        styleMinimalAction(button)
    }

    // Keep Media3's click handlers, focus listeners, seek bar and playback logic.
    private fun styleMediaControls(view:View) {
        if(view is android.widget.ImageButton) {
            view.background=null
            view.foreground=null
            view.imageTintList=minimalControlColors()
            view.stateListAnimator=minimalFocusAnimator()
        }
        if(view is android.view.ViewGroup) {
            for(i in 0 until view.childCount) styleMediaControls(view.getChildAt(i))
        }
    }

    /** Native Media3 time bar: D-pad steps are fixed milliseconds, never a
     * percentage of the total duration. Media3 batches successive key scrubs
     * and commits the selected position through its own seek listener. */
    private fun configureTimeline(playerView: PlayerView) {
        val bar = playerView.findViewById<View>(androidx.media3.ui.R.id.exo_progress)
            as? DefaultTimeBar ?: run {
                Log.w("VelarisPlayback", "Media3 time bar not found")
                return
            }
        timeline = bar
        bar.setKeyTimeIncrement(TvTransportPolicy.TIMELINE_STEP_MS)
        bar.isFocusable = true
        bar.isFocusableInTouchMode = true
        // Explicit path down from the primary transport row; up returns to play/pause.
        playerView.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.let { playPause ->
            playPause.nextFocusDownId = bar.id
            bar.nextFocusUpId = playPause.id
        }
        // Keep D-pad focus on the timeline even at the beginning/end of the movie.
        // Delegate actual scrubbing, clamping, listener notifications and repeat
        // handling to DefaultTimeBar. The other directions still navigate normally.
        bar.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.action == KeyEvent.ACTION_DOWN && canSeekCurrent())
                    bar.onKeyDown(key, event)
                true
            } else false
        }
        // Media3 enlarges the focused scrubber; reinforce it with a bright track.
        bar.setScrubberColor(0xCCFFFFFF.toInt())
        bar.setOnFocusChangeListener { _, focused ->
            bar.setScrubberColor(if (focused) Color.WHITE else 0xCCFFFFFF.toInt())
            bar.setPlayedColor(if (focused) Color.WHITE else 0xCCFFFFFF.toInt())
        }
        bar.addListener(object : TimeBar.OnScrubListener {
            override fun onScrubStart(timeBar: TimeBar, position: Long) {
                scrubPositionMs = position
                updatePlaybackTime()
            }
            override fun onScrubMove(timeBar: TimeBar, position: Long) {
                scrubPositionMs = position
                updatePlaybackTime()
            }
            override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
                scrubPositionMs = null
                updatePlaybackTime()
                // If playback ended while selecting a time, only complete an
                // actual end/cancel after Media3's scrub listener has committed.
                val exo = player
                if (exo != null && (canceled || (exo.duration > 0L && position >= exo.duration))) {
                    bar.post { finishEndedPlayback(exo) }
                }
            }
        })
    }

    private fun canSeekCurrent(): Boolean {
        val exo = player ?: return false
        val stillSelectingAtEnd = scrubPositionMs != null && playbackReadyForActions &&
            exo.currentMediaItem?.mediaId == itemId && exo.playbackState == Player.STATE_ENDED
        return TvTransportPolicy.canSeek(
            hasActionableMedia(exo) || stillSelectingAtEnd, exo.isCurrentMediaItemSeekable,
            exo.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
    }

    private fun jumpPlayback(forward: Boolean) {
        val exo = player ?: return
        if (!canSeekCurrent()) return
        val command = if (forward) Player.COMMAND_SEEK_FORWARD else Player.COMMAND_SEEK_BACK
        if (!exo.isCommandAvailable(command)) return
        if (forward) exo.seekForward() else exo.seekBack()
        playerViewRef?.showController()
    }

    /** Focus-safe buttons around Media3: no additional ExoPlayer instance or
     * custom seek engine. The on-screen jumps and hardware media keys agree. */
    private fun createCinematicPlayerActions():LinearLayout {
        fun button(label:String,action:()->Unit)=Button(this).apply {
            text=label;isAllCaps=false;contentDescription=label
            minWidth=0;minimumWidth=0
            includeFontPadding=false;textSize=14f
            typeface=Typeface.DEFAULT_BOLD
            setPadding(playerPx(13),0,playerPx(13),0)
            styleMinimalAction(this)
            setOnClickListener{action()}
        }
        return LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            clipChildren=false;clipToPadding=false
            visibility=View.GONE
            val actions=listOf(
                "↶ 15s" to { jumpPlayback(false) },
                "15s ↷" to { jumpPlayback(true) },
                "Audio / Untertitel" to { showTrackMenu() },
                "Episoden" to { showEpisodePicker() },
                "⚙ Qualität" to { showQualityMenu() }
            )
            actions.forEach { (label,click) ->
                addView(button(label,click),LinearLayout.LayoutParams(-2,playerPx(46)).apply{marginEnd=playerPx(9)})
            }
        }
    }

    private val clientVersion by lazy { packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown" }
    private fun authorizationHeader():String =
        """MediaBrowser Client="Velaris TV", Device="Android TV", DeviceId="velaris-tv", Version="$clientVersion", Token="$token" """

    private fun createPlayer():ExoPlayer {
        // Authenticate HLS playlists and their segments, not just the metadata call.
        val http=DefaultHttpDataSource.Factory().setDefaultRequestProperties(
            mapOf("X-Emby-Token" to token,"Authorization" to authorizationHeader().trim())
        )
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setSeekBackIncrementMs(TvTransportPolicy.JUMP_STEP_MS)
            .setSeekForwardIncrementMs(TvTransportPolicy.JUMP_STEP_MS)
            .build()
    }

    private fun attachPlayerListener(exo:ExoPlayer) {
        exo.addListener(object:Player.Listener {
            override fun onIsPlayingChanged(isPlaying:Boolean) {
                if (exo.currentMediaItem?.mediaId != itemId || stoppedReported) return
                if(isPlaying && !sessionStarted) {
                    sessionStarted=true
                    report("Playing")
                } else if(!isPlaying && sessionStarted) report("Progress")
            }
            override fun onPlaybackStateChanged(state:Int) {
                if (state == Player.STATE_ENDED) finishEndedPlayback(exo)
            }
            override fun onRenderedFirstFrame() {
                if(!firstFrameLogged && playbackReadyForActions && exo.currentMediaItem?.mediaId==itemId) {
                    firstFrameLogged=true
                    Log.i("VelarisPerf","player first_frame ${android.os.SystemClock.elapsedRealtime()-prepareStartedAt}ms")
                }
            }
            override fun onTracksChanged(tracks:Tracks) {availableTracks=tracks}
            override fun onPlayerError(error:PlaybackException) {
                if (player !== exo || exo.currentMediaItem?.mediaId != itemId || !playbackReadyForActions) return
                Log.w("VelarisPlayback","Player error ${error.errorCodeName}",error)
                val retriable=error.errorCode in 3000..5999 ||
                    error.errorCode==PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                if(!triedCompatibleFallback && retriable) {
                    triedCompatibleFallback=true
                    val ticks=exo.currentPosition.coerceAtLeast(0L)*10_000L
                    android.widget.Toast.makeText(this@PlayerActivity,
                        "Versuche kompatiblen H.264/AAC-Stream …",
                        android.widget.Toast.LENGTH_LONG).show()
                    preparePlayback(exo,itemId,ticks,forceCompatible=true)
                } else {
                    showPlaybackError("Playerfehler: ${error.errorCodeName}. "+
                        "Prüfe in Jellyfin, ob Transcoding für deinen Benutzer erlaubt ist.")
                }
            }
        })
    }

    private fun finishEndedPlayback(exo: ExoPlayer) {
        if (player !== exo || !playbackReadyForActions || scrubPositionMs != null ||
            exo.currentMediaItem?.mediaId != itemId || exo.playbackState != Player.STATE_ENDED ||
            isFinishing || isDestroyed || stoppedReported) return
        hideEpisodeActions()
        if (nextItemId.isNotBlank() && autoNextEnabled && dismissedFor != itemId) {
            playNextEpisodeNow()
        } else {
            reportStoppedOnce()
            finish()
        }
    }

    private fun showPlaybackError(message:String) {
        if(isFinishing||isDestroyed)return
        AlertDialog.Builder(this).setTitle("Wiedergabe fehlgeschlagen")
            .setMessage(message)
            .setPositiveButton("Erneut versuchen"){_,_->
                triedCompatibleFallback=false
                player?.let{preparePlayback(it,itemId,it.currentPosition.coerceAtLeast(0L)*10_000L)}
            }
            .setNegativeButton("Schließen"){_,_->finish()}
            .show()
    }

    private fun loadFollowingEpisodeAndPlay(exo: ExoPlayer, id:String) {
        // Do not delay playback while waiting for the NextUp endpoint.
        // The next episode is resolved asynchronously from the item's series later.
        if(isFinishing||isDestroyed||player!==exo||itemId!=id)return
        nextItemId=""
        nextEpisodeLabel=""
        nextResolvedFor=""
        dismissedFor=""
        preparePlayback(exo,id,0L)
        loadPlayerTitle(id)
    }

    private fun preparePlayback(exo:ExoPlayer,id:String,resumeTicks:Long,forceCompatible:Boolean=false) {
        prepareStartedAt=android.os.SystemClock.elapsedRealtime()
        firstFrameLogged=false
        preloadOfferedFor=""
        scrubPositionMs = null
        playbackReadyForActions = false
        mediaSegments = emptyList()
        chapterItem = null
        chapterLookupComplete = false
        cachedChapterDuration = -1L
        cachedChapterSpans = emptyList()
        cachedChapterSegments = emptyList()
        pendingCreditTarget = null
        lastSkippedSegment = null
        hideEpisodeActions()
        val request=++playbackRequestSerial
        playbackIo.execute {
            val result=runCatching {
                val url = resolvePlaybackUrl(id, forceCompatible)
                Triple(url,mediaSourceId,lastPlaybackLabel=="Direct Play")
            }
            runOnUiThread {
                if(isFinishing||isDestroyed||player!==exo||request!=playbackRequestSerial)return@runOnUiThread
                result.onSuccess { (url, sourceId, direct) ->
                    // Chapters must belong to the selected media source, not a
                    // possibly different edition sharing the library entry.
                    loadCreditChapters(id, sourceId, request)
                    CreditChapterPolicy.normalizeId(sourceId)?.let { loadMediaSegments(id, it, request) }
                    val warm=TvPlaybackPreloader.take(this,preloadAccount(),id,resumeTicks,url,sourceId,direct && !forceCompatible)
                    val media=MediaItem.Builder().setMediaId(id).setUri(url).apply {
                        if(warm!=null)setCustomCacheKey(warm.key)
                        if(url.substringBefore('?').contains(".m3u8",ignoreCase=true))
                            setMimeType(MimeTypes.APPLICATION_M3U8)
                    }.build()
                    // Apply the resume position before preparing the media source so
                    // ExoPlayer can initially buffer from the target position.
                    if(warm!=null) {
                        val source=androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(warm.factory).createMediaSource(media)
                        exo.setMediaSource(source)
                    } else exo.setMediaItem(media)
                    if (resumeTicks > 0L) exo.seekTo(resumeTicks / 10_000L)
                    playbackReadyForActions = true
                    exo.prepare()
                    exo.playWhenReady=true
                }.onFailure { err ->
                    Log.w("VelarisPlayback","Unable to resolve playback stream",err)
                    showPlaybackError("Jellyfin konnte keinen kompatiblen Videostream bereitstellen. "+
                        (err.message?:"Unbekannter Serverfehler")+
                        "\nPrüfe die Jellyfin-Transcoding-Berechtigung und FFmpeg.")
                }
            }
        }
    }

    private fun playNextEpisodeNow() {
        val target = nextItemId
        val exo = player ?: return
        if (target.isBlank() || !playbackReadyForActions || exo.currentMediaItem?.mediaId != itemId)
            return
        switchEpisode(exo, target)
    }

    private fun switchEpisode(exo: ExoPlayer, target: String) {
        if (target.isBlank() || target == itemId || player !== exo) return
        // Stop the old episode before changing its ID. Its late STATE_ENDED or
        // progress callback must never finish or report the new episode.
        playbackReadyForActions = false
        reportStoppedOnce()
        hideEpisodeActions()
        exo.stop()
        itemId = target
        stoppedReported = false
        sessionStarted = false
        triedCompatibleFallback = false
        loadFollowingEpisodeAndPlay(exo, target)
    }

    private fun hasActionableMedia(exo: ExoPlayer): Boolean =
        playbackReadyForActions && exo.currentMediaItem?.mediaId == itemId &&
            (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_BUFFERING)

    private fun setActionVisible(view: View, show: Boolean): Boolean {
        val newVisibility = if (show) View.VISIBLE else View.GONE
        if (view.visibility == newVisibility) return false
        val hadFocus = view.hasFocus()
        view.visibility = newVisibility
        if (!show && hadFocus) playerViewRef?.requestFocus()
        return show
    }

    private fun hideEpisodeActions() {
        skipButtons.values.forEach { setActionVisible(it, false) }
        creditButton?.let { setActionVisible(it, false) }
        nextActionGroup?.let { setActionVisible(it, false) }
    }

    private fun chapterSpans(exo: ExoPlayer): List<CreditChapterPolicy.Span> {
        val duration = exo.duration
        if (cachedChapterDuration != duration) {
            cachedChapterDuration = duration
            cachedChapterSpans = CreditChapterPolicy.spans(chapterItem, duration)
            cachedChapterSegments = CreditChapterPolicy.chapterSegments(chapterItem, duration)
        }
        return cachedChapterSpans
    }

    private fun effectiveSegments(exo: ExoPlayer): List<Segment> {
        chapterSpans(exo)
        return CreditChapterPolicy.mergeSegments(mediaSegments, cachedChapterSegments)
    }

    private fun creditDecision(exo: ExoPlayer): CreditChapterPolicy.Decision {
        val outro = PlaybackSegmentPolicy.active(exo.currentPosition, effectiveSegments(exo))[Kind.OUTRO]
        return CreditChapterPolicy.decide(exo.currentPosition, chapterSpans(exo), outro)
    }

    private fun isEpisode(): Boolean =
        chapterItem?.itemType?.takeIf { it.isNotBlank() }?.let { it == "Episode" }
            ?: nextItemId.isNotBlank()

    private fun canOfferNext(exo: ExoPlayer, decision: CreditChapterPolicy.Decision): Boolean =
        nextItemId.isNotBlank() && isEpisode() && chapterLookupComplete &&
            CreditChapterPolicy.runtimeMatches(chapterItem, exo.duration) && !decision.protectsScene

    private fun allowSegmentSkip(exo: ExoPlayer, segment: Segment,
                                 decision: CreditChapterPolicy.Decision): Boolean {
        val current = exo.currentPosition
        if (!CreditChapterPolicy.runtimeMatches(chapterItem, exo.duration) || decision.insideScene || CreditChapterPolicy.intersectsScene(current, segment.endMs, chapterSpans(exo)))
            return false
        val closing = segment.kind == Kind.OUTRO ||
            (segment.kind == Kind.PREVIEW && exo.duration > 0 && segment.startMs >= exo.duration / 2)
        // A film may have an unmarked stinger. Never jump over its closing
        // credits or automatically skip them, even if an Outro spans the end.
        if (closing && (!chapterLookupComplete || decision.protectsScene ||
                !isEpisode())) return false
        return true
    }

    private fun skipSegment(exo: ExoPlayer, segment: Segment) {
        val target = if (exo.duration > 0) minOf(segment.endMs, exo.duration) else segment.endMs
        if (target > exo.currentPosition) exo.seekTo(target)
    }

    private fun updateEpisodeActions() {
        val exo = player
        if (exo == null || !hasActionableMedia(exo)) {
            hideEpisodeActions()
            return
        }
        // Do not jump past a chapter or steal focus while its target time is
        // being selected. The native time bar commits the seek on scrub stop.
        if (scrubPositionMs != null) return
        val position = exo.currentPosition
        val segments = effectiveSegments(exo)
        val active = PlaybackSegmentPolicy.active(position, segments)
        val decision = creditDecision(exo)
        val prefs = getSharedPreferences("velaris_tv", MODE_PRIVATE)
        val seekable = exo.isCurrentMediaItemSeekable
        // Preserve auto-skip preferences except where a known credit scene
        // would be crossed. The user explicitly chooses the scene jump.
        if (lastSkippedSegment?.let { it !in active.values } == true) lastSkippedSegment = null
        if (pendingCreditTarget?.let {
                position >= it || android.os.SystemClock.elapsedRealtime() - creditSeekStartedAt > 2500L
            } == true) pendingCreditTarget = null
        val auto = active.values.filter { segment ->
            segment.kind.autoPref?.let { prefs.getBoolean(it, false) } == true &&
                allowSegmentSkip(exo, segment, decision)
        }.maxByOrNull { it.endMs }
        if (seekable && auto != null && auto != lastSkippedSegment) {
            lastSkippedSegment = auto
            skipSegment(exo, auto)
            hideEpisodeActions()
            return
        }

        // Do not display a next-episode shortcut or countdown while a chapter
        // lookup is pending, or before/during any known bonus scene.
        val offer = PlaybackSegmentPolicy.nextOffer(position, exo.duration, segments,
            canOfferNext(exo, decision),
            dismissedFor == itemId, autoNextEnabled)
        val canPreload=TvPreloadPolicy.canOfferNext(exo.duration-position,
            (exo.bufferedPosition-position).coerceAtLeast(0L),
            exo.isPlaying && exo.playbackState==Player.STATE_READY,
            canOfferNext(exo,decision) && dismissedFor!=itemId,
            autoNextEnabled,offer.visible)
        val candidate="$itemId:$nextItemId:${TvPlaybackPreloader.bitrate(this)}"
        if(canPreload && preloadOfferedFor!=candidate && TvPlaybackPreloader.allowed(this,0L)) {
            preloadOfferedFor=candidate
            TvPlaybackPreloader.offer(this,this,preloadAccount(),nextItemId,0L)
        } else if(!canPreload) TvPlaybackPreloader.release(this)
        var newFocus: View? = null
        for ((kind, button) in skipButtons) {
            val segment = active[kind]
            val closing = kind == Kind.PREVIEW || kind == Kind.OUTRO
            val show = seekable && segment != null && segment != lastSkippedSegment &&
                allowSegmentSkip(exo, segment, decision) && !(closing && offer.visible)
            if (setActionVisible(button, show) && newFocus == null) newFocus = button
        }
        creditButton?.let { button ->
            val jump = decision.jump
            val show = seekable && jump != null && jump.startMs != pendingCreditTarget
            if (show && jump != null) {
                val label = "▶  ${jump.kind.actionLabel}"
                if (button.text.toString() != label) button.text = label
                button.contentDescription = jump.kind.actionLabel
            }
            if (setActionVisible(button, show) && newFocus == null) newFocus = button
        }
        nextActionGroup?.let { group ->
            if (offer.visible) {
                val label = offer.countdownSeconds?.let { "▶  Nächste Folge  ·  ${it}s" } ?: "▶  Nächste Folge"
                if (nextOverlay?.text?.toString() != label) nextOverlay?.text = label
                if (nextTitle?.text?.toString() != nextEpisodeLabel) nextTitle?.text = nextEpisodeLabel
                nextTitle?.visibility = if (nextEpisodeLabel.isNotBlank()) View.VISIBLE else View.GONE
                if (setActionVisible(group, true) && newFocus == null) newFocus = nextOverlay
            } else setActionVisible(group, false)
        }
        if (!transportControlsVisible && endActions?.hasFocus() != true)
            newFocus?.requestFocus()
    }

    // Resolve the actual next episode from this series, rather than guessing an ID.
    private fun resolveFollowingEpisode(current:JSONObject,id:String) {
        val seriesId=current.optString("SeriesId")
        if(seriesId.isBlank())return
        nextResolvedFor=id
        io.execute {
            var following=""
            var label=""
            var resolved=false
            try {
                val path="/Shows/$seriesId/Episodes?UserId=$userId&Limit=1000&Fields=Overview,PrimaryImageAspectRatio"
                val connection=URL("$server$path").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout=6000
                    connection.readTimeout=10000
                    connection.setRequestProperty("Authorization",authorizationHeader().trim())
                    if(connection.responseCode in 200..299) {
                        val json=JSONObject(connection.inputStream.bufferedReader().use{it.readText()})
                        val raw=json.optJSONArray("Items") ?: JSONArray()
                        val episodes=(0 until raw.length()).mapNotNull { raw.optJSONObject(it) }
                            .filter { it.optString("Id").isNotBlank() && !it.optBoolean("IsMissing",false) }
                            .sortedWith(compareBy({ it.optInt("ParentIndexNumber",0) },{ it.optInt("IndexNumber",0) }))
                        val index=episodes.indexOfFirst { it.optString("Id")==id }
                        if(index>=0) {
                            val next=episodes.getOrNull(index+1)
                            following=next?.optString("Id").orEmpty()
                            label=next?.let {
                                val season=it.optInt("ParentIndexNumber", -1)
                                val number=it.optInt("IndexNumber", -1)
                                val name=it.optString("Name")
                                if(season>=0 && number>=0) "S$season:E$number · $name" else name
                            }.orEmpty()
                            resolved=true
                        }
                    }
                } finally { connection.disconnect() }
            } catch(_:Exception) {}
            runOnUiThread {
                if(itemId==id && nextResolvedFor==id && !isFinishing && !isDestroyed) {
                    // A failed metadata lookup must not erase a valid next-ID hint
                    // already provided by the series detail screen.
                    if(resolved) {
                        nextItemId=following
                        nextEpisodeLabel=label
                        updateEpisodeActions()
                    }
                }
            }
        }
    }

    private fun loadPlayerTitle(id:String) {
        io.execute {
            try {
                val c=URL("$server/Users/$userId/Items/$id").openConnection() as HttpURLConnection
                try {
                    c.setRequestProperty("Authorization", authorizationHeader().trim())
                    if(c.responseCode in 200..299) {
                        val x=JSONObject(c.inputStream.bufferedReader().use{it.readText()})
                        val name=x.optString("Name");val series=x.optString("SeriesName");val season=x.optInt("ParentIndexNumber",0);val ep=x.optInt("IndexNumber",0)
                        val label=if(series.isNotBlank()) "$series  •  S$season:E$ep  •  $name" else name
                        runOnUiThread {
                            if(itemId==id) {
                                titleText?.text=label
                                if(x.optString("Type")=="Episode")resolveFollowingEpisode(x,id)
                            }
                        }
                    }
                } finally {c.disconnect()}
            } catch(_:Exception){}
        }
    }

    private fun loadMediaSegments(id: String, sourceId: String, request: Int) {
        segmentIo.execute {
            val loaded = runCatching {
                // Request all segments; filtering with comma-separated enums
                // (including unsupported "Credits" values) can be rejected by Jellyfin.
                val c = URL("$server/MediaSegments/${URLEncoder.encode(sourceId, "UTF-8")}").openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 6000
                    c.readTimeout = 8000
                    c.setRequestProperty("Accept", "application/json")
                    c.setRequestProperty("X-Emby-Token", token)
                    c.setRequestProperty("Authorization", authorizationHeader().trim())
                    if (c.responseCode !in 200..299) {
                        Log.d("VelarisPlayback", "MediaSegments HTTP ${c.responseCode}")
                        emptyList<Segment>()
                    } else {
                        val payload = JSONTokener(c.inputStream.bufferedReader().use { it.readText() }).nextValue()
                        val items = when (payload) {
                            is JSONArray -> payload
                            is JSONObject -> payload.optJSONArray("Items") ?: JSONArray()
                            else -> JSONArray()
                        }
                        (0 until items.length()).mapNotNull { index ->
                            val item = items.optJSONObject(index) ?: return@mapNotNull null
                            PlaybackSegmentPolicy.fromTicks(item.optString("Type"),
                                item.optLong("StartTicks", -1L), item.optLong("EndTicks", -1L))
                        }
                    }
                } finally { c.disconnect() }
            }.onFailure { Log.d("VelarisPlayback", "Media segments unavailable", it) }
                .getOrDefault(emptyList())
            runOnUiThread {
                if (!isFinishing && !isDestroyed && itemId == id && request == playbackRequestSerial) {
                    mediaSegments = loaded
                    updateEpisodeActions()
                }
            }
        }
    }

    /** Fetch the selected source's DTO. Falls back to the explicit Chapters field query
     * used by Jellyfin item lists, but never to the primary item's different cut. */
    private fun loadCreditChapters(id: String, sourceId: String, request: Int) {
        chapterIo.execute {
            val chapterData = runCatching {
                val source = CreditChapterPolicy.normalizeId(sourceId) ?: return@runCatching null
                val user = URLEncoder.encode(userId, "UTF-8")
                fun getJson(path: String): JSONObject {
                    val c=URL("$server$path").openConnection() as HttpURLConnection
                    try {
                        c.connectTimeout=5000
                        c.readTimeout=7000
                        c.setRequestProperty("Accept","application/json")
                        c.setRequestProperty("X-Emby-Token",token)
                        c.setRequestProperty("Authorization",authorizationHeader().trim())
                        if(c.responseCode !in 200..299) throw IllegalStateException("Jellyfin HTTP ${c.responseCode}")
                        return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    } finally { c.disconnect() }
                }
                // /Items/{id} returns the detailed BaseItemDto including Chapters.
                val detail = runCatching { getJson("/Items/$source?userId=$user") }.getOrNull()
                val primary = detail?.let { CreditChapterPolicy.parseItem(it, source) }
                if (primary != null && primary.chapters.isNotEmpty()) primary else {
                    val queried = runCatching {
                        val raw = getJson("/Items?userId=$user&ids=$source&fields=Chapters&recursive=true&enableImages=false&enableUserData=false")
                            .optJSONArray("Items") ?: JSONArray()
                        (0 until raw.length()).mapNotNull { i ->
                            raw.optJSONObject(i)?.let { CreditChapterPolicy.parseItem(it, source) }
                        }.firstOrNull()
                    }.getOrNull()
                    queried ?: primary
                }
            }.onFailure { Log.d("VelarisPlayback","Credit chapter lookup unavailable",it) }.getOrNull()
            runOnUiThread {
                if (!isFinishing && !isDestroyed && itemId == id && request == playbackRequestSerial) {
                    chapterItem = chapterData
                    chapterLookupComplete = true
                    cachedChapterDuration = -1L
                    cachedChapterSpans = emptyList()
                    cachedChapterSegments = emptyList()
                    pendingCreditTarget = null
                    updateEpisodeActions()
                }
            }
        }
    }

    private fun formatPlaybackTime(ms: Long): String {
        val seconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = seconds / 3600L
        val minutes = (seconds % 3600L) / 60L
        val remainder = seconds % 60L
        return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, remainder)
        else "%02d:%02d".format(minutes, remainder)
    }

    private fun updatePlaybackTime() {
        val view = playbackTimeText ?: return
        if (view.visibility != View.VISIBLE) return
        val exo = player ?: return
        val position = (scrubPositionMs ?: exo.currentPosition).coerceAtLeast(0L)
        val duration = exo.duration
        view.text = if (duration > 0L && duration != C.TIME_UNSET) {
            "${formatPlaybackTime(position)} / ${formatPlaybackTime(duration)}"
        } else formatPlaybackTime(position)
    }

    private fun resolvePlaybackUrl(id:String,forceCompatible:Boolean=false):String {
        val bitrate=TvPlaybackPreloader.bitrate(this)
        val body=TvPreloadPolicy.body(userId,bitrate,forceCompatible,false).toString()
        val c=URL("$server/Items/$id/PlaybackInfo").openConnection() as HttpURLConnection
        try {
            c.requestMethod="POST"
            c.doOutput=true;c.connectTimeout=8000;c.readTimeout=12000
            c.setRequestProperty("Content-Type","application/json")
            c.setRequestProperty("Accept","application/json")
            c.setRequestProperty("Authorization",authorizationHeader().trim())
            c.outputStream.use{it.write(body.toByteArray())}
            val status=c.responseCode
            if(status !in 200..299)throw IllegalStateException("PlaybackInfo HTTP $status")
            val json=JSONObject(c.inputStream.bufferedReader().use{it.readText()})
            val sources=json.optJSONArray("MediaSources")?:throw IllegalStateException("Keine Medienquelle")
            if(sources.length()==0)throw IllegalStateException("Keine Medienquelle")
            val source=sources.getJSONObject(0)
            mediaSourceId=source.optString("Id")
            val streams=source.optJSONArray("MediaStreams")
            var video:JSONObject?=null
            if(streams!=null)for(i in 0 until streams.length()){
                val candidate=streams.getJSONObject(i)
                if(candidate.optString("Type")=="Video"){video=candidate;break}
            }
            lastMediaInfo=listOfNotNull(
                video?.optString("Codec")?.uppercase()?.takeIf{it.isNotBlank()},
                video?.optInt("Width")?.takeIf{it>0}?.let{"$it px"},
                source.optLong("Bitrate").takeIf{it>0}?.let{"${it/1_000_000} Mbps"}
            ).joinToString(" • ")
            val transcode=source.optString("TranscodingUrl")
            if(transcode.isNotBlank()){
                lastPlaybackLabel="Transcoding (H.264/AAC)"
                return if(transcode.startsWith("http",ignoreCase=true))transcode else server+transcode
            }
            if(forceCompatible)throw IllegalStateException(
                "Der Server hat keinen HLS-Transcoding-Stream geliefert."
            )
            if(!source.optBoolean("SupportsDirectPlay",true))
                throw IllegalStateException("Jellyfin erlaubt für diesen Titel weder Direct Play noch Transcoding.")
            lastPlaybackLabel="Direct Play"
            val container=source.optString("Container","mp4").split(",")
                .firstOrNull().orEmpty().ifBlank{"mp4"}
            val encoded=URLEncoder.encode(mediaSourceId,"UTF-8")
            return "$server/Videos/$id/stream.$container?Static=true&MediaSourceId=$encoded&api_key=$token"
        }finally{c.disconnect()}
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val view = playerViewRef
            val bar = timeline
            if (event.repeatCount == 0 && view != null && bar != null && bar.isEnabled && canSeekCurrent()) {
                val direction = when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> TvTransportPolicy.Direction.DOWN
                    KeyEvent.KEYCODE_DPAD_LEFT -> TvTransportPolicy.Direction.LEFT
                    else -> TvTransportPolicy.Direction.OTHER
                }
                if (TvTransportPolicy.opensTimeline(direction, transportControlsVisible,
                        currentFocus === view, endActions?.hasFocus() == true,
                        currentFocus === dismissNextButton)) {
                    view.showController()
                    if (!bar.requestFocus()) bar.post {
                        if (!isFinishing && !isDestroyed && canSeekCurrent() && transportControlsVisible)
                            bar.requestFocus()
                    }
                    return true
                }
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (player?.isPlaying == true) player?.pause() else player?.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { player?.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { player?.pause(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { jumpPlayback(true); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { jumpPlayback(false); return true }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> { showTrackMenu(); return true }
                KeyEvent.KEYCODE_INFO -> { toggleStats(); return true }
                KeyEvent.KEYCODE_PROG_BLUE -> { showQualityMenu(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun toggleStats() {
        val v=statsText ?: return
        if(v.visibility==View.VISIBLE) v.visibility=View.GONE else { v.text="Velaris Wiedergabe\n$lastPlaybackLabel${if(lastMediaInfo.isNotBlank()) "\n$lastMediaInfo" else ""}"; v.visibility=View.VISIBLE }
    }

    private fun showQualityMenu() {
        val values=intArrayOf(4_000_000,8_000_000,12_000_000,20_000_000)
        val labels=arrayOf("Datensparend · 4 Mbit/s","Standard · 8 Mbit/s",
            "Hoch · 12 Mbit/s","Maximum · 20 Mbit/s")
        val current=getSharedPreferences("velaris_tv",MODE_PRIVATE).getInt("max_video_bitrate",8_000_000)
        val selected=values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Streamingqualität")
            .setSingleChoiceItems(labels,selected) { dialog,index ->
                getSharedPreferences("velaris_tv",MODE_PRIVATE).edit()
                    .putInt("max_video_bitrate",values[index]).apply()
                dialog.dismiss()
                TvPlaybackPreloader.invalidate(this)
                val exo=player
                if(exo!=null) {
                    val position=exo.currentPosition.coerceAtLeast(0L)*10_000L
                    preparePlayback(exo,itemId,position)
                }
            }.setNegativeButton("Abbrechen",null).show()
    }

    /** Server-backed episode picker. Only usable for a Jellyfin Episode; never
     * assumes arbitrary Movies belong to a series. Work stays off the UI thread. */
    private fun showEpisodePicker() {
        val selectedId=itemId
        val currentPlayer=player ?: return
        if(userId.isBlank())return
        io.execute {
            var options=emptyList<JSONObject>()
            try {
                val current=requestPlayerItem(selectedId)
                val seriesId=current.optString("SeriesId")
                if(seriesId.isNotBlank()){
                    val url="$server/Shows/${URLEncoder.encode(seriesId,"UTF-8")}/Episodes?UserId=${URLEncoder.encode(userId,"UTF-8")}&Limit=1000&Fields=RunTimeTicks"
                    val connection=URL(url).openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout=6000;connection.readTimeout=12000
                        connection.setRequestProperty("Authorization",authorizationHeader().trim())
                        if(connection.responseCode in 200..299){
                            val response=JSONObject(connection.inputStream.bufferedReader().use{it.readText()})
                            val array=response.optJSONArray("Items")?:JSONArray()
                            options=(0 until array.length()).mapNotNull{array.optJSONObject(it)}
                                .filter{it.optString("Id").isNotBlank() && !it.optBoolean("IsMissing",false)}
                                .sortedWith(compareBy({it.optInt("ParentIndexNumber",0)},{it.optInt("IndexNumber",0)}))
                        }
                    }finally{connection.disconnect()}
                }
            }catch(error:Exception){Log.w("VelarisPlayback","Episoden konnten nicht geladen werden",error)}
            runOnUiThread {
                if(isFinishing||isDestroyed||player!==currentPlayer||itemId!=selectedId)return@runOnUiThread
                if(options.isEmpty()){
                    android.widget.Toast.makeText(this,"Für diesen Titel sind keine Episoden verfügbar.",android.widget.Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val choices=options
                val names=choices.map{
                    "S${it.optInt("ParentIndexNumber",0)} · E${it.optInt("IndexNumber",0)} · ${it.optString("Name","Episode")}"
                }.toTypedArray()
                AlertDialog.Builder(this).setTitle("Episoden auswählen")
                    .setItems(names){_,index ->
                        val target=choices[index].optString("Id")
                        if(target.isNotBlank()&&target!=itemId){
                            switchEpisode(currentPlayer, target)
                        }
                    }.setNegativeButton("Schließen",null).show()
            }
        }
    }

    private fun requestPlayerItem(id:String):JSONObject {
        val url="$server/Users/${URLEncoder.encode(userId,"UTF-8")}/Items/${URLEncoder.encode(id,"UTF-8")}"
        val connection=URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout=6000;connection.readTimeout=12000
            connection.setRequestProperty("Authorization",authorizationHeader().trim())
            if(connection.responseCode !in 200..299)throw IllegalStateException("Jellyfin HTTP ${connection.responseCode}")
            return JSONObject(connection.inputStream.bufferedReader().use{it.readText()})
        }finally{connection.disconnect()}
    }

    private fun showTrackMenu() {
        val exo=player ?: return
        val tracks=availableTracks ?: return
        val choices=mutableListOf<Pair<String,Pair<Tracks.Group,Int>>>()
        for(group in tracks.groups) {
            if(group.type!=C.TRACK_TYPE_AUDIO && group.type!=C.TRACK_TYPE_TEXT) continue
            for(i in 0 until group.length) {
                if(!group.isTrackSupported(i)) continue
                val format=group.getTrackFormat(i)
                val kind=if(group.type==C.TRACK_TYPE_AUDIO) "Audio" else "Untertitel"
                val label=format.label ?: format.language ?: "Spur ${i+1}"
                choices.add("$kind: $label" to (group to i))
            }
        }
        val labels=mutableListOf("Untertitel aus")
        labels.addAll(choices.map{it.first})
        AlertDialog.Builder(this).setTitle("Audio & Untertitel").setItems(labels.toTypedArray()) { _,which ->
            if(which==0) {
                exo.trackSelectionParameters=exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build()
            } else {
                val (group,index)=choices[which-1].second
                val builder=exo.trackSelectionParameters.buildUpon()
                if(group.type==C.TRACK_TYPE_TEXT) builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT,false)
                builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,index))
                exo.trackSelectionParameters=builder.build()
            }
        }.setNegativeButton("Schließen",null).show()
    }

    override fun onStop() {
        TvPlaybackPreloader.invalidate(this)
        introUiHandler.removeCallbacks(introUiTick)
        scrubPositionMs = null
        val p=player
        if(p!=null) { releasedPositionMs=p.currentPosition; shouldResumeAfterStop=!isFinishing }
        playbackReadyForActions = false
        hideEpisodeActions()
        reportStoppedOnce()
        p?.release(); player=null
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        if(player==null && shouldResumeAfterStop && server.isNotBlank() && itemId.isNotBlank()) {
            val exo=createPlayer()
            player=exo;playerViewRef?.player=exo
            attachPlayerListener(exo)
            stoppedReported=false; sessionStarted=false; shouldResumeAfterStop=false
            preparePlayback(exo,itemId,releasedPositionMs*10_000L)
            introUiHandler.removeCallbacks(introUiTick)
            introUiHandler.post(introUiTick)
        }
    }

    override fun onDestroy() {
        TvPlaybackPreloader.invalidate(this)
        introUiHandler.removeCallbacks(introUiTick)
        playerViewRef?.player=null
        timeline=null
        scrubPositionMs=null
        player?.release()
        player=null
        io.shutdownNow()
        playbackIo.shutdownNow()
        segmentIo.shutdownNow()
        chapterIo.shutdownNow()
        super.onDestroy()
    }

    private fun reportStoppedOnce() {
        if (stoppedReported) return
        stoppedReported = true
        report("Stopped")
    }

    private fun report(kind: String) {
        val p = player ?: return
        if (p.currentMediaItem?.mediaId != itemId) return
        val body = JSONObject()
            .put("ItemId", itemId)
            .put("PositionTicks", p.currentPosition * 10_000L)
            .put("IsPaused", !p.isPlaying)
            .put("CanSeek", true)
            .toString()
        io.execute {
            try {
                val endpoint = when(kind) {
                    "Playing" -> "/Sessions/Playing"
                    "Stopped" -> "/Sessions/Playing/Stopped"
                    else -> "/Sessions/Playing/Progress"
                }
                val c = URL(server + endpoint).openConnection() as HttpURLConnection
                try {
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 6000; c.readTimeout = 6000
                c.setRequestProperty("Content-Type","application/json")
                c.setRequestProperty("Authorization", authorizationHeader().trim())
                c.outputStream.use { it.write(body.toByteArray()) }
                c.responseCode
                } finally { c.disconnect() }
            } catch (_: Exception) {}
        }
    }

    private fun immersive() {
        // Never use Window.getInsetsController() before its DecorView exists.
        // The attached decor view returns null safely if insets are not ready.
        val decor = window.decorView
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            decor.windowInsetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = 5894
        }
    }
}
