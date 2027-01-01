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
    private val playbackCheckpoint = TvPlaybackCheckpoint()
    private var activePlayback: TvNegotiatedPlayback? = null
    private var reportSession = ""
    private var lastReportAt = 0L
    private var playbackFailed = false
    private var explicitSeekDispatch = false
    private fun elapsed() = android.os.SystemClock.elapsedRealtime()
    private var availableTracks: Tracks? = null
    private enum class SubtitleMode { AUTO, OFF, MANUAL }
    private var subtitleMode=SubtitleMode.AUTO
    private var subtitleItemId=""
    private var manualSubtitle:TvSubtitlePolicy.Track?=null
    private data class TextTrack(val group:Tracks.Group,val index:Int,val track:TvSubtitlePolicy.Track)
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
    private var triedSeekableFallback = false
    // "Tried" limits the attempts, "active" names the stream in use. A failed
    // attempt must never make a later reopen depend on the failing stream.
    private var seekableStreamActive = false
    private var seekableNegotiating = false
    private var seekableTargetMs:Long? = null
    private var nonSeekableReadySince:Long? = null
    private val autoSkipGate = PlaybackSegmentPolicy.AutoSkipGate()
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
    private var timelineFocusRequested = false
    private var manualSeekStartedAt: Long? = null
    private var releasedPositionMs = 0L
    private var releasedPlayWhenReady=true
    private var itemType=""
    private var errorDialog:AlertDialog?=null
    private var trackDialog:AlertDialog?=null
    private var episodeDialog:AlertDialog?=null
    private var qualityDialog:AlertDialog?=null
    private var episodePickerLoading=false
    private val episodeIo=Executors.newSingleThreadExecutor()
    private var cachedEpisodeSeries=""
    private var cachedEpisodes:List<JSONObject> = emptyList() // episodeIo only
    private var endActionCapacity=3
    private var playerTopReservedPx=0
    private var playerBottomReservedPx=0
    private var shouldResumeAfterStop = false
    private val introUiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val introUiTick = object : Runnable {
        override fun run() {
            observePlayback()
            updateKeepScreenOn()
            applyTimelineFocusRequest()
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
        if(savedInstanceState!=null){
            itemId=savedInstanceState.getString("active_item_id",itemId)
            startTicks=TvPlaybackRecoveryPolicy.ticks(savedInstanceState.getLong("active_position_ms",TvPlaybackRecoveryPolicy.ms(startTicks)))
            nextItemId=savedInstanceState.getString("active_next_id",nextItemId)
            releasedPlayWhenReady=savedInstanceState.getBoolean("active_play",true)
            triedCompatibleFallback=savedInstanceState.getBoolean("active_compatible",false)
            triedSeekableFallback=savedInstanceState.getBoolean("active_seekable_tried",false)
            seekableStreamActive=savedInstanceState.getBoolean("active_seekable",false)
        }
        autoNextEnabled=getSharedPreferences("velaris_tv",MODE_PRIVATE).getBoolean("auto_next",true)
        if (server.isBlank() || token.isBlank() || userId.isBlank() || itemId.isBlank()) {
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
            // TV remote navigation must not race the native controller's
            // multi-stage hide/show animation (which can interrupt focus).
            setControllerAnimationEnabled(false)
            controllerHideOnTouch = true
            setShowRewindButton(true)
            setShowFastForwardButton(true)
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                val show = visibility == View.VISIBLE
                transportControlsVisible = show
                if (!show) timelineFocusRequested = false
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
        // The native controls, hardware media keys and additional player
        // controls all enter the same guarded absolute-seek path.
        listOf(androidx.media3.ui.R.id.exo_rew,androidx.media3.ui.R.id.exo_rew_with_amount).forEach { id ->
            playerView.findViewById<View>(id)?.setOnClickListener { jumpPlayback(false) }
        }
        listOf(androidx.media3.ui.R.id.exo_ffwd,androidx.media3.ui.R.id.exo_ffwd_with_amount).forEach { id ->
            playerView.findViewById<View>(id)?.setOnClickListener { jumpPlayback(true) }
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        root.addView(TextView(this).apply {
            text = "VELARIS"; textSize = 15f; setTextColor(0x88FFFFFF.toInt()); typeface=Typeface.DEFAULT_BOLD
            setPadding(playerPx(28), playerPx(12), 0, 0)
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
                    if (!hasReadyPlayback(exo) || !canSeekCurrent())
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
                if (!hasReadyPlayback(exo) || !canSeekCurrent())
                    return@setOnClickListener
                // Re-read the decision at click time, not the last rendered label.
                val scene = creditDecision(exo).jump ?: return@setOnClickListener
                if (scene.startMs <= exo.currentPosition || scene.startMs >= exo.duration)
                    return@setOnClickListener
                pendingCreditTarget = scene.startMs
                creditSeekStartedAt = android.os.SystemClock.elapsedRealtime()
                seekAbsolute(exo,scene.startMs)
                setActionVisible(this, false)
            }
        }
        actionArea.addView(creditButton, LinearLayout.LayoutParams(-2, playerPx(44)))
        statsText=TextView(this).apply { textSize=14f; setTextColor(Color.WHITE); setBackgroundColor(0xAA000000.toInt()); setPadding(18,12,18,12); visibility=View.GONE }
        root.addView(statsText,FrameLayout.LayoutParams(-2,-2,Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart=playerPx(24) })
        titleText=TextView(this).apply{
            textSize=19f;setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD
            setPadding(playerPx(14),playerPx(9),playerPx(14),playerPx(9))
            setShadowLayer(playerPx(3).toFloat(),0f,0f,Color.BLACK)
            visibility=View.GONE
        }
        titleText?.apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;textSize=18f}
        playbackTimeText = TextView(this).apply {
            tag="player_playback_time"
            textSize = 16f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(playerPx(14),playerPx(9),playerPx(14),playerPx(9))
            setShadowLayer(playerPx(3).toFloat(),0f,0f,Color.BLACK)
            visibility = View.GONE
        }
        playbackTimeText?.apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;setSingleLine(true)}
        val metadataRow=LinearLayout(this).apply{
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            addView(titleText,LinearLayout.LayoutParams(0,-2,1f))
            addView(playbackTimeText,LinearLayout.LayoutParams(-2,-2))
        }
        root.addView(metadataRow,FrameLayout.LayoutParams(-1,playerPx(54),Gravity.TOP).apply{
            marginStart=playerPx(24);marginEnd=playerPx(24);topMargin=playerPx(28)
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
            safeParams.bottomMargin = maxOf(insets.bottomPx,playerPx(110)).coerceAtMost(h/3)
            playerBottomReservedPx=safeParams.bottomMargin
            val railColumns=TvLayoutPolicy.playerRailColumns((w/resources.displayMetrics.density).toInt(),resources.configuration.fontScale)
            playerTopReservedPx=playerPx(88+if(railColumns==5)48 else 96)
            endActionCapacity=TvLayoutPolicy.playerEndActionCapacity(h,playerTopReservedPx,playerBottomReservedPx,playerPx(58))
            skipButtons.values.forEach { it.maxWidth = insets.maxWidthPx }
            creditButton?.maxWidth = insets.maxWidthPx
            nextTitle?.maxWidth = insets.maxWidthPx
            nextOverlay?.maxWidth = (insets.maxWidthPx - playerPx(40)).coerceAtLeast(1)
            actionArea.layoutParams = safeParams
            updateEpisodeActions()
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
        root.addView(cinematicPlayerActions,FrameLayout.LayoutParams(-1,-2,Gravity.TOP).apply{
            topMargin=playerPx(82);marginStart=playerPx(24);marginEnd=playerPx(24)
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
        preparePlayback(exo,itemId,startTicks,forceCompatible=triedCompatibleFallback,forceSeekable=seekableStreamActive,
            refreshResume=savedInstanceState==null && (intent.getBooleanExtra("resumeFromLibrary",false) || startTicks>0L),
            playWhenReady=releasedPlayWhenReady)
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
        animator.addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_enabled),scale(1.04f))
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
        button.ellipsize = android.text.TextUtils.TruncateAt.END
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
        // Every native center transport button has the same route down. Do not
        // require a click on rewind/forward to establish a focusable ancestor.
        listOf(androidx.media3.ui.R.id.exo_rew,
            androidx.media3.ui.R.id.exo_rew_with_amount, androidx.media3.ui.R.id.exo_ffwd,
            androidx.media3.ui.R.id.exo_ffwd_with_amount, androidx.media3.ui.R.id.exo_prev,
            androidx.media3.ui.R.id.exo_next).forEach { id ->
            playerView.findViewById<View>(id)?.nextFocusDownId = bar.id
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
                if (!canceled) {
                    manualSeekStartedAt = elapsed()
                    if(playbackCheckpoint.pendingMs!=position)playbackCheckpoint.request(position,elapsed())
                }
                scrubPositionMs = null
                updatePlaybackTime()
                // If playback ended while selecting a time, only complete an
                // actual end/cancel after Media3's scrub listener has committed.
                val exo = player
                if (exo != null && (canceled || (exo.duration > 0L && position >= exo.duration))) {
                    bar.post { observePlayback() }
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

    private fun seekAbsolute(exo: ExoPlayer, targetMs: Long) {
        if (!canSeekCurrent()) {
            if (requestSeekableStream(exo,targetMs,"explicit seek")) return
            android.widget.Toast.makeText(this,"Dieser Stream kann momentan nicht gespult werden.",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val target = if (exo.duration > 0L) targetMs.coerceIn(0L,exo.duration) else targetMs.coerceAtLeast(0L)
        manualSeekStartedAt = elapsed()
        playbackCheckpoint.request(target,elapsed())
        explicitSeekDispatch = true
        try { exo.seekTo(target) } finally { explicitSeekDispatch = false }
    }

    private fun jumpPlayback(forward: Boolean) {
        val exo = player ?: return
        if (!hasActionableMedia(exo) || playbackFailed) return
        // Native Media3 owns the position, including its seek masking during
        // rapid repeated jumps. Never use an unconfirmed reporting target.
        val base=exo.currentPosition
        val duration=exo.duration.takeIf{it>0L} ?: activePlayback?.runtimeMs ?: C.TIME_UNSET
        seekAbsolute(exo,TvPlaybackRecoveryPolicy.jumpTarget(base,duration,forward))
        playerViewRef?.showController()
    }

    /** Focus-safe buttons around Media3: no additional ExoPlayer instance or
     * custom seek engine. The on-screen jumps and hardware media keys agree. */
    private fun createCinematicPlayerActions():LinearLayout {
        fun button(label:String,action:()->Unit)=Button(this).apply {
            text=label;isAllCaps=false;contentDescription=label
            minWidth=0;minimumWidth=0
            maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
            setAutoSizeTextTypeUniformWithConfiguration(11,14,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            includeFontPadding=false;textSize=14f
            typeface=Typeface.DEFAULT_BOLD
            setPadding(playerPx(13),0,playerPx(13),0)
            styleMinimalAction(this)
            setOnClickListener{action()}
        }
        return LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;gravity=Gravity.END
            clipChildren=false;clipToPadding=false
            visibility=View.GONE
            val actions=listOf(
                "↶ 15s" to { jumpPlayback(false) },
                "15s ↷" to { jumpPlayback(true) },
                "Audio / Untertitel" to { showTrackMenu() },
                "Episoden" to { showEpisodePicker() },
                "⚙ Qualität" to { showQualityMenu() }
            )
            val columns=TvLayoutPolicy.playerRailColumns(resources.configuration.screenWidthDp,resources.configuration.fontScale)
            actions.chunked(columns).forEach { entries ->
                val row=LinearLayout(this@PlayerActivity).apply{
                    orientation=LinearLayout.HORIZONTAL;gravity=Gravity.END
                    clipChildren=false;clipToPadding=false
                    entries.forEach{(label,click)->
                        addView(button(label,click),LinearLayout.LayoutParams(0,playerPx(46),1f).apply{marginStart=playerPx(4);marginEnd=playerPx(4)})
                    }
                }
                addView(row,LinearLayout.LayoutParams(-1,playerPx(48)))
            }
        }
    }

    private val clientVersion by lazy { packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown" }
    private fun authorizationHeader():String =
        """MediaBrowser Client="Velaris TV", Device="Android TV", DeviceId="${TvPlaybackDevice.id(this)}", Version="$clientVersion", Token="$token" """

    private fun createPlayer():ExoPlayer {
        // Authenticate HLS playlists and their segments, not just the metadata call.
        val headers=mapOf("X-Emby-Token" to token,"Authorization" to authorizationHeader().trim())
        val http=DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)
        val mediaData=TvOptionalSubtitleDataSource.Factory(http,server,headers)
        // Restore the proven 5.0.0 Media3 loading/buffering engine.
        // No custom LoadControl or forced rebuffer after a routine seek.
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(mediaData))
            .setSeekBackIncrementMs(TvTransportPolicy.JUMP_STEP_MS)
            .setSeekForwardIncrementMs(TvTransportPolicy.JUMP_STEP_MS)
            .build()
    }

    private fun attachPlayerListener(exo:ExoPlayer) {
        exo.addListener(object:Player.Listener {
            override fun onIsPlayingChanged(isPlaying:Boolean) {
                if(player===exo && playbackReadyForActions && !stoppedReported)
                    observePlayback(forceReport=true)
            }
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int) {
                if (player === exo && playbackReadyForActions && sessionStarted && !stoppedReported)
                    observePlayback(forceReport=true)
            }
            override fun onPositionDiscontinuity(oldPosition:Player.PositionInfo,newPosition:Player.PositionInfo,reason:Int) {
                if (player !== exo || !playbackReadyForActions || exo.currentMediaItem?.mediaId != itemId) return
                if(reason==Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    playbackCheckpoint.noteAdjustment(newPosition.positionMs)
                    return
                }
                if(reason!=Player.DISCONTINUITY_REASON_SEEK)return
                if(newPosition.positionMs<oldPosition.positionMs)autoSkipGate.onBackwardSeek()
                // Media3 reports SEEK only for a requested seek, including the
                // native "previous" button that restarts at zero. Always
                // follow it: keeping the old position would hold back every
                // later progress report.
                if(!explicitSeekDispatch)
                    playbackCheckpoint.request(scrubPositionMs ?: newPosition.positionMs,elapsed())
            }
            override fun onPlaybackStateChanged(state:Int) {
                if (state == Player.STATE_ENDED) observePlayback()
            }
            override fun onRenderedFirstFrame() {
                if(player === exo && !firstFrameLogged && playbackReadyForActions && exo.currentMediaItem?.mediaId==itemId) {
                    firstFrameLogged=true
                    Log.i("VelarisPerf","player first_frame ${android.os.SystemClock.elapsedRealtime()-prepareStartedAt}ms")
                    logPosition(exo,"first frame")
                }
            }
            override fun onTracksChanged(tracks:Tracks) {
                if(player!==exo || !playbackReadyForActions || exo.currentMediaItem?.mediaId!=itemId)return
                availableTracks=tracks
                applySubtitleMode(exo,tracks)
                // Without any decodable video track Media3 plays only the sound
                // and raises no error, so request the compatible stream here.
                if(player===exo && playbackReadyForActions && exo.currentMediaItem?.mediaId==itemId &&
                    !triedCompatibleFallback && tracks.containsType(C.TRACK_TYPE_VIDEO) &&
                    !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO,true)) {
                    val serial=playbackRequestSerial
                    playerViewRef?.post {
                        if(player===exo && serial==playbackRequestSerial && !triedCompatibleFallback &&
                            !isFinishing && !isDestroyed)switchToCompatibleStream(exo)
                    }
                }
            }
            override fun onPlayerError(error:PlaybackException) {
                if (player !== exo || exo.currentMediaItem?.mediaId != itemId || !playbackReadyForActions) return
                Log.w("VelarisPlayback","Player error ${error.errorCodeName}",error)
                val retriable=error.errorCode in 3000..5999 ||
                    error.errorCode==PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                // A real decoder/HTTP error can still require the original
                // H.264/AAC compatibility fallback. Routine seeks never do.
                if(seekableStreamActive && !triedCompatibleFallback && !firstFrameLogged) {
                    // The optional seekable stream never started. The direct
                    // source it replaced was already playing; return to it.
                    returnToDirectStream(exo)
                } else if(!triedCompatibleFallback && retriable) switchToCompatibleStream(exo)
                else {
                    playbackFailed = true
                    val network=error.errorCode in 2000..2999 &&
                        error.errorCode!=PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                    showPlaybackError("Playerfehler: ${error.errorCodeName}. "+
                        (if(network)"Prüfe die Verbindung zu deinem Jellyfin-Server."
                        else "Prüfe in Jellyfin, ob Transcoding für deinen Benutzer erlaubt ist."),keepStream=network)
                }
            }
        })
    }

    private fun switchToCompatibleStream(exo:ExoPlayer) {
        triedCompatibleFallback=true
        seekableStreamActive=false
        android.widget.Toast.makeText(this,"Versuche kompatiblen H.264/AAC-Stream …",android.widget.Toast.LENGTH_SHORT).show()
        preparePlayback(exo,itemId,TvPlaybackRecoveryPolicy.ticks(playbackCheckpoint.resumeMs),
            forceCompatible=true,playWhenReady=exo.playWhenReady)
    }

    /** triedSeekableFallback stays set, so this cannot alternate between the
     * direct source and a server stream that does not work. */
    private fun returnToDirectStream(exo:ExoPlayer) {
        seekableStreamActive=false
        android.widget.Toast.makeText(this,"Der Server kann diesen Titel nicht spulbar bereitstellen.",android.widget.Toast.LENGTH_LONG).show()
        preparePlayback(exo,itemId,TvPlaybackRecoveryPolicy.ticks(playbackCheckpoint.resumeMs),
            playWhenReady=exo.playWhenReady)
    }

    /** A paused title may still let the TV enter its screensaver. */
    private fun updateKeepScreenOn() {
        val exo=player
        playerViewRef?.keepScreenOn=exo!=null && exo.playWhenReady && !playbackFailed &&
            (exo.playbackState==Player.STATE_READY || exo.playbackState==Player.STATE_BUFFERING)
    }

    private fun logPosition(exo:ExoPlayer,event:String) {
        Log.i("VelarisPlayback","$event method=${activePlayback?.method} targetMs=${playbackCheckpoint.pendingMs} "+
            "actualMs=${exo.currentPosition} durationMs=${exo.duration} state=${exo.playbackState} "+
            "seekable=${exo.isCurrentMediaItemSeekable} seekCommand=${exo.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)}")
    }

    private fun canRequestSeekableStream(exo:ExoPlayer):Boolean {
        val source=activePlayback ?: return false
        return player===exo && playbackReadyForActions && !playbackFailed && !stoppedReported &&
            firstFrameLogged && exo.playbackState==Player.STATE_READY && !exo.isCurrentMediaItemSeekable &&
            source.itemId==itemId && exo.currentMediaItem?.mediaId==itemId &&
            source.method=="DirectPlay" && !source.infinite &&
            (source.runtimeMs?.let{it>0L}==true || exo.duration>0L) &&
            !triedSeekableFallback && !triedCompatibleFallback
    }

    /** Restore the server-stream route available in 5.0.0 only when a finite
     * Direct Play source cannot actually seek. Prefer stream copy; never
     * restart a normal buffering/seek operation. One attempt per item.
     *
     * The running source keeps playing until the server has actually offered
     * a replacement: a refused stream must not stop a title that plays.
     * targetMs is null when the user has not asked for a position. */
    private fun requestSeekableStream(exo:ExoPlayer,targetMs:Long?,reason:String):Boolean {
        if(seekableNegotiating) {
            if(targetMs!=null)seekableTargetMs=targetMs
            return true
        }
        if(!canRequestSeekableStream(exo))return false
        val source=activePlayback ?: return false
        triedSeekableFallback=true
        seekableNegotiating=true
        seekableTargetMs=targetMs
        logPosition(exo,"Requesting seekable server stream ($reason), requestedMs=$targetMs")
        val id=itemId
        val request=playbackRequestSerial
        io.execute {
            val result=runCatching{resolvePlaybackUrl(id,forceSeekable=true,preferredSourceId=source.sourceId)}
            runOnUiThread {
                if(isFinishing||isDestroyed||player!==exo||itemId!=id||request!=playbackRequestSerial)return@runOnUiThread
                val explicit=seekableTargetMs
                seekableNegotiating=false
                seekableTargetMs=null
                result.onSuccess{ negotiated ->
                    val wanted=(explicit ?: playbackCheckpoint.pendingMs ?: exo.currentPosition).coerceAtLeast(0L)
                    val duration=source.runtimeMs ?: exo.duration
                    seekableStreamActive=true
                    preparePlayback(exo,id,TvPlaybackRecoveryPolicy.ticks(if(duration>0L)wanted.coerceAtMost(duration) else wanted),
                        forceSeekable=true,playWhenReady=exo.playWhenReady,negotiated=negotiated)
                }.onFailure{ err ->
                    Log.w("VelarisPlayback","No seekable server stream; keeping the running source",err)
                    if(explicit!=null || playbackCheckpoint.pendingMs!=null)
                        android.widget.Toast.makeText(this,"Der Server kann diesen Titel nicht spulbar bereitstellen.",android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        return true
    }

    private fun observePlayback(forceReport:Boolean=false) {
        val exo = player ?: return
        if (!playbackReadyForActions || playbackFailed || stoppedReported || scrubPositionMs != null ||
            activePlayback?.itemId != itemId || exo.currentMediaItem?.mediaId != itemId) return
        val ready = firstFrameLogged && (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_ENDED)
        // Do not mistake a temporary, unprepared timeline or a slow seek
        // for an unseekable file. Require a rendered READY timeline with a
        // sustained lack of native random access. This also enables the
        // time bar on titles initially opened from zero.
        if (ready && exo.playbackState==Player.STATE_READY && !exo.isCurrentMediaItemSeekable &&
            canRequestSeekableStream(exo)) {
            val since=nonSeekableReadySince ?: elapsed().also{nonSeekableReadySince=it}
            if(elapsed()-since>=1250L && requestSeekableStream(exo,null,"nonseekable ready timeline"))
                nonSeekableReadySince=null
        } else nonSeekableReadySince=null
        // A native READY notification is enough to complete transport
        // timing. Checkpoint rejection must not block playback or UI.
        if (ready) manualSeekStartedAt?.let {
            Log.i("VelarisPerf","seek ready ${elapsed()-it}ms")
            manualSeekStartedAt = null
        }
        val pending = playbackCheckpoint.pendingMs != null
        if (playbackCheckpoint.acceptSample(exo.currentPosition,ready,elapsed(),exo.isPlaying)) {
            if (!sessionStarted) { sessionStarted = true; report("Playing") }
            else if (pending || forceReport || elapsed()-lastReportAt >= TvPlaybackRecoveryPolicy.REPORT_INTERVAL_MS) report("Progress")
        }
        // Native end-of-item handling is independent of reporting acceptance.
        if (exo.playbackState == Player.STATE_ENDED) finishEndedPlayback(exo)
    }

    private fun finishEndedPlayback(exo: ExoPlayer) {
        if (player !== exo || !playbackReadyForActions || scrubPositionMs != null ||
            playbackFailed || exo.currentMediaItem?.mediaId != itemId || exo.playbackState != Player.STATE_ENDED ||
            isFinishing || isDestroyed || stoppedReported) return
        hideEpisodeActions()
        if (nextItemId.isNotBlank() && autoNextEnabled && dismissedFor != itemId) {
            playNextEpisodeNow()
        } else {
            reportStoppedOnce()
            finish()
        }
    }

    /** keepStream: a connection problem says nothing about the stream, so a
     * retry reopens the same one instead of repeating every fallback. */
    private fun showPlaybackError(message:String,keepStream:Boolean=false) {
        if(isFinishing||isDestroyed||errorDialog?.isShowing==true)return
        errorDialog=AlertDialog.Builder(this).setTitle("Wiedergabe fehlgeschlagen")
            .setMessage(message)
            .setPositiveButton("Erneut versuchen"){_,_->
                if(!keepStream) {
                    triedCompatibleFallback=false
                    seekableStreamActive=false
                }
                player?.let{
                    val target = playbackCheckpoint.resumeMs
                    preparePlayback(it,itemId,TvPlaybackRecoveryPolicy.ticks(target),
                        forceCompatible=triedCompatibleFallback,forceSeekable=seekableStreamActive)
                }
            }
            .setNegativeButton("Schließen"){_,_->finish()}
            // Back would otherwise leave a black screen without a player.
            .setOnCancelListener{finish()}
            .show()
    }

    private fun loadFollowingEpisodeAndPlay(exo: ExoPlayer, id:String, refreshResume:Boolean=false) {
        // Do not delay playback while waiting for the NextUp endpoint.
        // The next episode is resolved asynchronously from the item's series later.
        if(isFinishing||isDestroyed||player!==exo||itemId!=id)return
        nextItemId=""
        itemType=""
        titleText?.text=""
        availableTracks=null
        nextEpisodeLabel=""
        nextResolvedFor=""
        dismissedFor=""
        preparePlayback(exo,id,0L,refreshResume=refreshResume)
        loadPlayerTitle(id)
    }

    private fun preparePlayback(exo:ExoPlayer,id:String,resumeTicks:Long,forceCompatible:Boolean=false,
                                refreshResume:Boolean=false,playWhenReady:Boolean=true,forceSeekable:Boolean=false,negotiated:TvNegotiatedPlayback?=null) {
        reportStoppedOnce()
        playbackReadyForActions = false
        sessionStarted = false
        stoppedReported = false
        activePlayback = null
        reportSession = java.util.UUID.randomUUID().toString()
        lastReportAt = 0L
        playbackFailed = false
        availableTracks=null
        if(subtitleItemId!=id) {
            subtitleItemId=id
            subtitleMode=SubtitleMode.AUTO
            manualSubtitle=null
        }
        // Track groups belong to a source, not a title. Drop the old override
        // before loading; match manual choices again when native tracks arrive.
        exo.trackSelectionParameters=exo.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,subtitleMode==SubtitleMode.OFF).build()
        playbackCheckpoint.prepare(id,TvPlaybackRecoveryPolicy.ms(resumeTicks),elapsed())
        exo.stop()
        // Set now, not after negotiation: Pause must also work while loading.
        exo.playWhenReady=playWhenReady
        seekableNegotiating=false
        seekableTargetMs=null
        autoSkipGate.reset()
        prepareStartedAt=android.os.SystemClock.elapsedRealtime()
        firstFrameLogged=false
        nonSeekableReadySince=null
        manualSeekStartedAt = null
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
            val selectedTicks = if (refreshResume) TvPlaybackRecoveryPolicy.resumeTicks(
                resumeTicks,parsePlayedAt(intent.getStringExtra("resumeAt").takeIf{intent.getStringExtra("itemId")==id}),readFreshResume(id),
                TvPlaybackReporter.pending(applicationContext,preloadAccount(),id),System.currentTimeMillis())
                else resumeTicks
            val result=runCatching { negotiated ?: resolvePlaybackUrl(id, forceCompatible, forceSeekable) }
            runOnUiThread {
                if(isFinishing||isDestroyed||player!==exo||request!=playbackRequestSerial)return@runOnUiThread
                playbackCheckpoint.prepare(id,TvPlaybackRecoveryPolicy.ms(selectedTicks),elapsed())
                result.onSuccess { playback ->
                    val requestedMs=TvPlaybackRecoveryPolicy.ms(selectedTicks)
                    val runtimeMs=playback.runtimeMs
                    val resolvedMs=if(runtimeMs!=null && (requestedMs>runtimeMs || refreshResume && requestedMs>=runtimeMs))
                        (runtimeMs-15_000L).coerceAtLeast(0L) else requestedMs
                    if(resolvedMs!=requestedMs)android.widget.Toast.makeText(this,"Gespeicherte Position lag außerhalb der Laufzeit.",android.widget.Toast.LENGTH_SHORT).show()
                    playbackCheckpoint.prepare(id,resolvedMs,elapsed())
                    activePlayback = playback
                    lastPlaybackLabel = if (playback.method == "DirectPlay") "Direct Play" else if(forceSeekable && !forceCompatible) "Server-Stream (HLS)" else "Transcoding (H.264/AAC)"
                    Log.i("VelarisPlayback","Prepared source method=${playback.method} targetMs=$resolvedMs runtimeMs=$runtimeMs seekableFallback=$forceSeekable compatibleFallback=$forceCompatible")
                    lastMediaInfo = playback.mediaInfo
                    val url = playback.url
                    val sourceId = playback.sourceId
                    val direct = playback.method == "DirectPlay"
                    // Chapters must belong to the selected media source, not a
                    // possibly different edition sharing the library entry.
                    loadCreditChapters(id, sourceId, request)
                    CreditChapterPolicy.normalizeId(sourceId)?.let { loadMediaSegments(id, it, request) }
                    val subtitles=playback.externalSubtitles.mapNotNull { track ->
                        val subtitleUrl=TvSubtitlePolicy.url(server,id,sourceId,track.index) ?: return@mapNotNull null
                        MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(subtitleUrl))
                            .setId("jellyfin-srt-${track.index}")
                            .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                            .setLanguage(track.language)
                            .setLabel(track.title)
                            .setSelectionFlags(if(track.forced)C.SELECTION_FLAG_FORCED else 0)
                            .build()
                    }
                    // The hand-built ProgressiveMediaSource bypasses Media3's
                    // subtitle merging. Only use it if there are no sidecars.
                    val warm=TvPlaybackPreloader.take(this,preloadAccount(),id,TvPlaybackRecoveryPolicy.ticks(resolvedMs),url,sourceId,direct && !forceCompatible && subtitles.isEmpty())
                    val media=MediaItem.Builder().setMediaId(id).setUri(url).apply {
                        if(subtitles.isNotEmpty())setSubtitleConfigurations(subtitles)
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
                    // Exact 5.0.0 ordering: assign source, set resume
                    // position, then prepare. No playback at zero first.
                    if(resolvedMs>0L)exo.seekTo(resolvedMs)
                    playbackReadyForActions = true
                    exo.prepare()
                }.onFailure { err ->
                    Log.w("VelarisPlayback","Unable to resolve playback stream",err)
                    val network=err is java.io.IOException
                    if(forceSeekable && !forceCompatible && !network)returnToDirectStream(exo)
                    else showPlaybackError("Jellyfin konnte keinen kompatiblen Videostream bereitstellen. "+
                        (err.message?:"Unbekannter Serverfehler")+
                        "\nPrüfe die Jellyfin-Transcoding-Berechtigung und FFmpeg.",keepStream=network)
                }
            }
        }
    }

    private fun playNextEpisodeNow() {
        val target = nextItemId
        val exo = player ?: return
        if (target.isBlank() || !playbackReadyForActions || playbackFailed || exo.currentMediaItem?.mediaId != itemId)
            return
        switchEpisode(exo, target)
    }

    private fun switchEpisode(exo: ExoPlayer, target: String, refreshResume:Boolean=false) {
        if (target.isBlank() || target == itemId || player !== exo) return
        // Stop the old episode before changing its ID. Its late STATE_ENDED or
        // progress callback must never finish or report the new episode.
        reportStoppedOnce()
        playbackReadyForActions = false
        hideEpisodeActions()
        exo.stop()
        // Play during loading must not restart the previous episode.
        exo.clearMediaItems()
        itemId = target
        stoppedReported = false
        sessionStarted = false
        triedCompatibleFallback = false
        triedSeekableFallback = false
        seekableStreamActive = false
        loadFollowingEpisodeAndPlay(exo,target,refreshResume)
    }

    private fun hasActionableMedia(exo: ExoPlayer): Boolean =
        playbackReadyForActions && !playbackFailed && exo.currentMediaItem?.mediaId == itemId &&
            (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_BUFFERING)

    private fun hasReadyPlayback(exo: ExoPlayer): Boolean =
        hasActionableMedia(exo) && firstFrameLogged && exo.playbackState==Player.STATE_READY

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
        if(itemType.isNotBlank()) itemType=="Episode"
        else chapterItem?.itemType?.takeIf { it.isNotBlank() }?.let { it == "Episode" }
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
        if (closing && (!chapterLookupComplete || chapterItem==null || decision.protectsScene ||
                !isEpisode())) return false
        return true
    }

    private fun skipSegment(exo: ExoPlayer, segment: Segment) {
        val target = if (exo.duration > 0) minOf(segment.endMs, exo.duration) else segment.endMs
        if (target > exo.currentPosition) seekAbsolute(exo,target)
    }

    private fun updateEpisodeActions() {
        val exo = player
        if (exo == null || !hasReadyPlayback(exo)) {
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
        // Automatic skips follow confirmed playback only, and never undo a
        // deliberate jump back into an intro. The skip button stays available.
        autoSkipGate.onPosition(active.values)
        val auto = active.values.filter { segment ->
            playbackCheckpoint.pendingMs == null && autoSkipGate.allows(segment) &&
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
        val jumpAvailable=seekable && decision.jump!=null && decision.jump.startMs!=pendingCreditTarget
        // Reserve two rows for the next-label + footer, and one for any known bonus scene.
        var remainingRows=(endActionCapacity-(if(jumpAvailable)1 else 0)-(if(offer.visible)2 else 0)).coerceAtLeast(0)
        for ((kind, button) in skipButtons) {
            val segment = active[kind]
            val closing = kind == Kind.PREVIEW || kind == Kind.OUTRO
            val show = remainingRows>0 && seekable && segment != null && segment != lastSkippedSegment &&
                allowSegmentSkip(exo, segment, decision) && !(closing && offer.visible)
            if(show)remainingRows--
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
    private fun seriesEpisodes(seriesId:String):List<JSONObject> {
        if(cachedEpisodeSeries==seriesId && cachedEpisodes.isNotEmpty())return cachedEpisodes
        val pager=TvCatalogPaging()
        val path="/Shows/${URLEncoder.encode(seriesId,"UTF-8")}/Episodes?UserId=${URLEncoder.encode(userId,"UTF-8")}&Fields=RunTimeTicks"
        while(true) {
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val connection=URL(server+TvCatalogPaging.path(path,pager.offset)).openConnection() as HttpURLConnection
            val more=try {
                connection.instanceFollowRedirects=false
                connection.connectTimeout=6000;connection.readTimeout=10000
                connection.setRequestProperty("Authorization",authorizationHeader().trim())
                if(connection.responseCode !in 200..299)error("Jellyfin HTTP ${connection.responseCode}")
                val result=JSONObject(connection.inputStream.bufferedReader().use{it.readText()})
                val raw=result.optJSONArray("Items") ?: error("Keine gültige Episodenliste")
                pager.append((0 until raw.length()).mapNotNull{raw.optJSONObject(it)},result.optInt("TotalRecordCount",-1))
            } finally {connection.disconnect()}
            if(!more)break
        }
        return TvCatalogPaging.orderedEpisodes(pager.result()).also{
            cachedEpisodeSeries=seriesId;cachedEpisodes=it
        }
    }

    private fun resolveFollowingEpisode(current:JSONObject,id:String) {
        val seriesId=current.optString("SeriesId")
        if(seriesId.isBlank())return
        nextResolvedFor=id
        episodeIo.execute {
            val result=runCatching{
                val episodes=seriesEpisodes(seriesId)
                val index=episodes.indexOfFirst{it.optString("Id")==id}
                if(index<0)error("Aktuelle Folge fehlt in der Liste")
                episodes.getOrNull(index+1)
            }
            runOnUiThread {
                if(itemId!=id || nextResolvedFor!=id || isFinishing || isDestroyed)return@runOnUiThread
                result.onSuccess{ next ->
                    nextItemId=next?.optString("Id").orEmpty()
                    nextEpisodeLabel=next?.let{
                        val season=it.optInt("ParentIndexNumber",-1)
                        val number=it.optInt("IndexNumber",-1)
                        val name=it.optString("Name")
                        if(season>=0 && number>=0)"S$season:E$number · $name" else name
                    }.orEmpty()
                    updateEpisodeActions()
                }
            }
        }
    }

    private fun loadPlayerTitle(id:String) {
        io.execute {
            try {
                val c=URL("$server/Users/$userId/Items/$id").openConnection() as HttpURLConnection
                try {
                    c.instanceFollowRedirects=false
                    c.connectTimeout=5000;c.readTimeout=8000
                    c.setRequestProperty("Authorization", authorizationHeader().trim())
                    if(c.responseCode in 200..299) {
                        val x=JSONObject(c.inputStream.bufferedReader().use{it.readText()})
                        val name=x.optString("Name");val series=x.optString("SeriesName");val season=x.optInt("ParentIndexNumber",0);val ep=x.optInt("IndexNumber",0)
                        val label=if(series.isNotBlank()) "$series  •  S$season:E$ep  •  $name" else name
                        runOnUiThread {
                            if(itemId==id && !isFinishing && !isDestroyed) {
                                itemType=x.optString("Type")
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

    private fun resolvePlaybackUrl(id:String,forceCompatible:Boolean=false,forceSeekable:Boolean=false,preferredSourceId:String?=null):TvNegotiatedPlayback {
        val bitrate=TvPlaybackPreloader.bitrate(this)
        val body=TvPreloadPolicy.body(userId,bitrate,forceCompatible,false,forceSeekable).apply {
            preferredSourceId?.takeIf{it.isNotBlank()}?.let{put("MediaSourceId",it)}
        }.toString()
        val c=URL("$server/Items/$id/PlaybackInfo").openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects=false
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
            val source=if(preferredSourceId.isNullOrBlank())sources.getJSONObject(0) else
                (0 until sources.length()).map{sources.getJSONObject(it)}.firstOrNull{it.optString("Id")==preferredSourceId}
                    ?: throw IllegalStateException("Jellyfin hat die ursprüngliche Medienquelle nicht erneut geliefert.")
            val mediaSourceId=source.optString("Id")
            val playSessionId=json.optString("PlaySessionId").takeUnless{it.equals("null",true)}.orEmpty()
            val streams=source.optJSONArray("MediaStreams")
            val externalSubtitles=TvSubtitlePolicy.externalSrt(streams)
            var video:JSONObject?=null
            if(streams!=null)for(i in 0 until streams.length()){
                val candidate=streams.getJSONObject(i)
                if(candidate.optString("Type")=="Video"){video=candidate;break}
            }
            val mediaInfo=listOfNotNull(
                video?.optString("Codec")?.uppercase()?.takeIf{it.isNotBlank()},
                video?.optInt("Width")?.takeIf{it>0}?.let{"$it px"},
                source.optLong("Bitrate").takeIf{it>0}?.let{"${it/1_000_000} Mbps"}
            ).joinToString(" • ")
            val transcode=source.optString("TranscodingUrl").takeUnless { it.equals("null",true) }.orEmpty()
            val container=source.optString("Container","mp4").split(",")
                .firstOrNull().orEmpty().ifBlank{"mp4"}
            val directAllowed=source.optBoolean("SupportsDirectPlay",false)
            val runtimeMs=source.optLong("RunTimeTicks",-1L).takeIf{it>0L}?.let{TvPlaybackRecoveryPolicy.ms(it)}?.takeIf{it>0L}
            fun direct()=TvNegotiatedPlayback(id,TvPreloadPolicy.directUrl(preloadAccount(),id,mediaSourceId,container),
                mediaSourceId,playSessionId,"DirectPlay",mediaInfo,source.optBoolean("IsInfiniteStream",false),runtimeMs,externalSubtitles)
            if (!forceCompatible && !forceSeekable && directAllowed && !source.optBoolean("RequiresOpening",false) &&
                !source.optBoolean("IsInfiniteStream",false) && mediaSourceId.isNotBlank() &&
                TvPreloadPolicy.isPlaybackDirectContainer(container)) return direct()
            if(transcode.isNotBlank()){
                val absolute=if(transcode.startsWith("http",ignoreCase=true))transcode else server.trimEnd('/')+"/"+transcode.trimStart('/')
                val streamUri=java.net.URI(absolute)
                val serverUri=java.net.URI(server)
                fun port(uri:java.net.URI)=if(uri.port>=0)uri.port else if(uri.scheme.equals("https",true))443 else 80
                require(streamUri.host.equals(serverUri.host,true) && streamUri.scheme.equals(serverUri.scheme,true) && port(streamUri)==port(serverUri)) {
                    "Jellyfin lieferte eine unerwartete Stream-Adresse."
                }
                return TvNegotiatedPlayback(id,TvPlaybackRecoveryPolicy.fullTimelineUrl(absolute),
                    mediaSourceId,playSessionId,"Transcode",mediaInfo,source.optBoolean("IsInfiniteStream",false),runtimeMs,externalSubtitles)
            }
            if(forceCompatible || forceSeekable)throw IllegalStateException("Der Server hat keinen spulbaren HLS-Stream geliefert.")
            if(!directAllowed)throw IllegalStateException("Jellyfin erlaubt für diesen Titel weder Direct Play noch Transcoding.")
            return direct()
        }finally{c.disconnect()}
    }

    /** A direction from the playback surface or any control above the
     * scrubber can reach it without first activating a transport button.
     * Media3 may enable the time bar only after the show/layout transition. */
    private fun applyTimelineFocusRequest() {
        if (!timelineFocusRequested || isFinishing || isDestroyed) return
        val view = playerViewRef ?: return
        val bar = timeline ?: return
        if (!view.isControllerFullyVisible || !bar.isShown || !canSeekCurrent()) return
        // Native navigation normally sets this when it observes the timeline.
        // On TV opening/closing controls can leave an outdated enabled flag.
        // Only enable once the actual Media3 seek command is available.
        bar.isEnabled = true
        bar.isFocusable = true
        bar.isFocusableInTouchMode = true
        val focused = bar.requestFocus()
        Log.d("VelarisPlayback","timeline focus requested: focused=$focused shown=${bar.isShown} enabled=${bar.isEnabled}")
        if (focused) timelineFocusRequested = false
    }

    private fun isAboveTimeline(focus: View?, bar: View): Boolean {
        if (focus == null || focus === playerViewRef || focus === window.decorView) return true
        // Preserve vertical movement between the two quick-action rows at
        // compact widths before routing the last row to the timeline.
        val rail = cinematicPlayerActions
        if (rail != null && rail.hasFocus() && rail.childCount > 1 &&
            rail.getChildAt(0).hasFocus()) return false
        if (!bar.isShown || bar.height == 0) return false
        val here = IntArray(2)
        val there = IntArray(2)
        focus.getLocationOnScreen(here)
        bar.getLocationOnScreen(there)
        return here[1] + focus.height / 2 < there[1] + bar.height / 2
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val view = playerViewRef
            val bar = timeline
            if (event.repeatCount == 0 && view != null && bar != null) {
                val direction = when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> TvTransportPolicy.Direction.DOWN
                    KeyEvent.KEYCODE_DPAD_LEFT -> TvTransportPolicy.Direction.LEFT
                    else -> TvTransportPolicy.Direction.OTHER
                }
                val focus = currentFocus
                val controllerVisible = view.isControllerFullyVisible
                val seekRouteAvailable = !controllerVisible || canSeekCurrent() ||
                    player?.playbackState != Player.STATE_READY
                if (direction == TvTransportPolicy.Direction.DOWN)
                    Log.d("VelarisPlayback","D-pad down: controller=$controllerVisible focus=${focus?.javaClass?.simpleName} barShown=${bar.isShown} barFocused=${bar.hasFocus()} seek=${canSeekCurrent()}")
                if (seekRouteAvailable && TvTransportPolicy.opensTimeline(direction, controllerVisible,
                        isAboveTimeline(focus,bar), endActions?.hasFocus() == true,
                        focus === dismissNextButton, controllerVisible && bar.hasFocus())) {
                    // Show first; requiring isEnabled/canSeek before opening
                    // the controller deadlocks focus when the timeline is
                    // temporarily disabled during initial buffering.
                    view.showController()
                    timelineFocusRequested = true
                    applyTimelineFocusRequest()
                    bar.post { applyTimelineFocusRequest() }
                    return true
                }
                // A different deliberate navigation cancels a late focus request.
                timelineFocusRequested = false
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (player?.playWhenReady == true) player?.pause() else player?.play(); return true }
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
        val selectedId=itemId
        val currentPlayer=player ?: return
        val values=intArrayOf(4_000_000,8_000_000,12_000_000,20_000_000)
        val labels=arrayOf("Datensparend · 4 Mbit/s","Standard · 8 Mbit/s",
            "Hoch · 12 Mbit/s","Maximum · 20 Mbit/s")
        val current=getSharedPreferences("velaris_tv",MODE_PRIVATE).getInt("max_video_bitrate",8_000_000)
        val selected=values.indexOf(current).coerceAtLeast(0)
        if(qualityDialog?.isShowing==true)return
        qualityDialog=AlertDialog.Builder(this).setTitle("Streamingqualität")
            .setSingleChoiceItems(labels,selected) { dialog,index ->
                if(player!==currentPlayer || itemId!=selectedId){dialog.dismiss();return@setSingleChoiceItems}
                getSharedPreferences("velaris_tv",MODE_PRIVATE).edit()
                    .putInt("max_video_bitrate",values[index]).apply()
                dialog.dismiss()
                TvPlaybackPreloader.invalidate(this)
                val exo=player
                if(exo!=null) {
                    val position=TvPlaybackRecoveryPolicy.ticks(
                        if(hasReadyPlayback(exo))exo.currentPosition else playbackCheckpoint.resumeMs)
                    triedCompatibleFallback=false
                    preparePlayback(exo,itemId,position,playWhenReady=exo.playWhenReady,forceSeekable=seekableStreamActive)
                }
            }.setNegativeButton("Abbrechen",null).show()
    }

    /** Server-backed episode picker. Only usable for a Jellyfin Episode; never
     * assumes arbitrary Movies belong to a series. Work stays off the UI thread. */
    private fun showEpisodePicker() {
        val selectedId=itemId
        val currentPlayer=player ?: return
        if(userId.isBlank() || episodePickerLoading || episodeDialog?.isShowing==true)return
        if(itemType.isNotBlank() && itemType!="Episode"){
            android.widget.Toast.makeText(this,"Für diesen Titel sind keine Episoden verfügbar.",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        episodePickerLoading=true
        episodeIo.execute {
            val options=runCatching{
                val current=requestPlayerItem(selectedId)
                val seriesId=current.optString("SeriesId")
                if(seriesId.isBlank())emptyList() else seriesEpisodes(seriesId)
            }.getOrDefault(emptyList())
            runOnUiThread {
                episodePickerLoading=false
                if(isFinishing||isDestroyed||player!==currentPlayer||itemId!=selectedId)return@runOnUiThread
                if(options.isEmpty()){
                    android.widget.Toast.makeText(this,"Für diesen Titel sind keine Episoden verfügbar.",android.widget.Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val names=options.map{"S${it.optInt("ParentIndexNumber",0)} · E${it.optInt("IndexNumber",0)} · ${it.optString("Name","Episode")}"}.toTypedArray()
                val selected=options.indexOfFirst{it.optString("Id")==selectedId}
                episodeDialog=AlertDialog.Builder(this).setTitle("Episoden auswählen")
                    .setSingleChoiceItems(names,selected){dialog,index->
                        dialog.dismiss()
                        val target=options[index].optString("Id")
                        if(player===currentPlayer && itemId==selectedId && target.isNotBlank() && target!=itemId)
                            switchEpisode(currentPlayer,target,refreshResume=true)
                    }.setNegativeButton("Schließen",null).show()
            }
        }
    }

    private fun parsePlayedAt(value:String?):Long? =
        runCatching { java.time.Instant.parse(value.orEmpty()).toEpochMilli() }.getOrNull()

    private fun readFreshResume(id:String):TvPlaybackRecoveryPolicy.Resume? {
        if (userId.isBlank()) return null
        return runCatching {
            val url="$server/Users/${URLEncoder.encode(userId,"UTF-8")}/Items/${URLEncoder.encode(id,"UTF-8")}?EnableUserData=true"
            val c=URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout=2_000; c.readTimeout=3_000
                c.setRequestProperty("Authorization",authorizationHeader().trim())
                if (c.responseCode !in 200..299) return null
                val data=JSONObject(c.inputStream.bufferedReader().use{it.readText()}).optJSONObject("UserData") ?: return null
                TvPlaybackRecoveryPolicy.Resume(
                    if(data.has("PlaybackPositionTicks") && !data.isNull("PlaybackPositionTicks")) data.optLong("PlaybackPositionTicks") else null,
                    parsePlayedAt(data.optString("LastPlayedDate")),data.optBoolean("Played",false))
            } finally { c.disconnect() }
        }.getOrNull()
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

    private fun subtitleTrack(group:Tracks.Group,index:Int):TvSubtitlePolicy.Track {
        val format=group.getTrackFormat(index)
        return TvSubtitlePolicy.Track(format.id,format.language,format.label,
            TvSubtitlePolicy.forced(format.selectionFlags and C.SELECTION_FLAG_FORCED != 0,format.label))
    }

    private fun textTracks(tracks:Tracks):List<TextTrack> = tracks.groups
        .filter{it.type==C.TRACK_TYPE_TEXT}
        .flatMap{group->(0 until group.length).filter{group.isTrackSupported(it)}
            .map{TextTrack(group,it,subtitleTrack(group,it))}}

    /** Only change text track parameters. No seek, prepare, source switch or
     * PlaybackInfo request. Comparing parameters prevents callback loops. */
    private fun applySubtitleMode(exo:ExoPlayer,tracks:Tracks) {
        val candidates=textTracks(tracks)
        val selected=when(subtitleMode){
            SubtitleMode.AUTO -> candidates.getOrNull(TvSubtitlePolicy.preferred(candidates.map{it.track}))
            SubtitleMode.OFF -> null
            SubtitleMode.MANUAL -> candidates.firstOrNull{it.track==manualSubtitle}
        }
        val old=exo.trackSelectionParameters
        val builder=old.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,subtitleMode==SubtitleMode.OFF ||
                (subtitleMode==SubtitleMode.MANUAL && selected==null))
        if(selected!=null)builder.setOverrideForType(TrackSelectionOverride(selected.group.mediaTrackGroup,selected.index))
        val next=builder.build()
        if(next!=old)exo.trackSelectionParameters=next
    }

    private fun showTrackMenu() {
        val exo=player ?: return
        val tracks=availableTracks ?: return
        val selectedId=itemId
        if(trackDialog?.isShowing==true)return
        val choices=mutableListOf<Pair<String,Pair<Tracks.Group,Int>>>()
        for(group in tracks.groups) {
            if(group.type!=C.TRACK_TYPE_AUDIO && group.type!=C.TRACK_TYPE_TEXT) continue
            for(i in 0 until group.length) {
                if(!group.isTrackSupported(i)) continue
                val format=group.getTrackFormat(i)
                val kind=if(group.type==C.TRACK_TYPE_AUDIO) "Audio" else "Untertitel"
                val label=if(group.type==C.TRACK_TYPE_TEXT)
                    TvSubtitlePolicy.display(subtitleTrack(group,i),"Spur ${i+1}")
                else format.label ?: format.language ?: "Spur ${i+1}"
                val isSelected=group.isTrackSelected(i)
                choices.add((if(isSelected)"✓ $kind: $label" else "$kind: $label") to (group to i))
            }
        }
        val labels=mutableListOf(
            if(subtitleMode==SubtitleMode.AUTO)"✓ Untertitel automatisch (Deutsch Forced)" else "Untertitel automatisch (Deutsch Forced)",
            if(subtitleMode==SubtitleMode.OFF)"✓ Untertitel aus" else "Untertitel aus")
        labels.addAll(choices.map{it.first})
        trackDialog=AlertDialog.Builder(this).setTitle("Audio & Untertitel").setItems(labels.toTypedArray()) { _,which ->
            if(player!==exo || itemId!=selectedId || availableTracks!==tracks)return@setItems
            when(which) {
                0 -> { subtitleMode=SubtitleMode.AUTO;manualSubtitle=null;applySubtitleMode(exo,tracks) }
                1 -> { subtitleMode=SubtitleMode.OFF;manualSubtitle=null;applySubtitleMode(exo,tracks) }
                else -> {
                    val (group,index)=choices[which-2].second
                    if(group.type==C.TRACK_TYPE_TEXT) {
                        subtitleMode=SubtitleMode.MANUAL
                        manualSubtitle=subtitleTrack(group,index)
                        applySubtitleMode(exo,tracks)
                    } else {
                        val builder=exo.trackSelectionParameters.buildUpon()
                        builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,index))
                        exo.trackSelectionParameters=builder.build()
                    }
                }
            }
        }.setNegativeButton("Schließen",null).show()
    }

    override fun onSaveInstanceState(outState:Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("active_item_id",itemId)
        outState.putLong("active_position_ms",if(player!=null)playbackCheckpoint.resumeMs else releasedPositionMs)
        outState.putString("active_next_id",nextItemId)
        outState.putBoolean("active_play",player?.playWhenReady ?: releasedPlayWhenReady)
        outState.putBoolean("active_compatible",triedCompatibleFallback)
        outState.putBoolean("active_seekable",seekableStreamActive)
        outState.putBoolean("active_seekable_tried",triedSeekableFallback)
    }

    override fun onStop() {
        trackDialog?.dismiss();episodeDialog?.dismiss();errorDialog?.dismiss();qualityDialog?.dismiss()
        TvPlaybackPreloader.invalidate(this)
        introUiHandler.removeCallbacks(introUiTick)
        scrubPositionMs = null
        val p=player
        reportStoppedOnce()
        if(p!=null) { releasedPositionMs=playbackCheckpoint.resumeMs; releasedPlayWhenReady=p.playWhenReady; shouldResumeAfterStop=!isFinishing }
        playbackReadyForActions = false
        hideEpisodeActions()
        playerViewRef?.keepScreenOn=false
        playerViewRef?.player=null
        player=null
        p?.release()
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        if(player==null && shouldResumeAfterStop && server.isNotBlank() && itemId.isNotBlank()) {
            val exo=createPlayer()
            player=exo;playerViewRef?.player=exo
            attachPlayerListener(exo)
            stoppedReported=false; sessionStarted=false; shouldResumeAfterStop=false
            preparePlayback(exo,itemId,TvPlaybackRecoveryPolicy.ticks(releasedPositionMs),forceCompatible=triedCompatibleFallback,playWhenReady=releasedPlayWhenReady,forceSeekable=seekableStreamActive)
            introUiHandler.removeCallbacks(introUiTick)
            introUiHandler.post(introUiTick)
        }
    }

    override fun onDestroy() {
        TvPlaybackPreloader.invalidate(this)
        introUiHandler.removeCallbacks(introUiTick)
        reportStoppedOnce()
        playerViewRef?.player=null
        timeline=null
        scrubPositionMs=null
        player?.release()
        player=null
        io.shutdownNow()
        playbackIo.shutdownNow()
        segmentIo.shutdownNow()
        chapterIo.shutdownNow()
        episodeIo.shutdownNow()
        super.onDestroy()
    }

    private fun reportStoppedOnce() {
        if (stoppedReported || !sessionStarted) return
        val exo = player ?: return
        if (!playbackFailed && playbackReadyForActions && scrubPositionMs == null &&
            exo.currentMediaItem?.mediaId == itemId && firstFrameLogged &&
            (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_ENDED))
            playbackCheckpoint.acceptSample(exo.currentPosition,true,elapsed(),exo.isPlaying)
        stoppedReported = true
        report("Stopped")
    }

    private fun report(kind: String) {
        val exo = player ?: return
        val source = activePlayback ?: return
        val confirmed = playbackCheckpoint.confirmedMs ?: return
        if (source.itemId != itemId || exo.currentMediaItem?.mediaId != itemId || playbackCheckpoint.itemId != itemId) return
        lastReportAt = elapsed()
        // The returning series page can select the exact season immediately,
        // even if Jellyfin has not yet acknowledged the final progress POST.
        setResult(Activity.RESULT_OK,android.content.Intent().putExtra("last_played_item_id",source.itemId))
        TvPlaybackReporter.send(this,preloadAccount(),authorizationHeader().trim(),source,kind,
            confirmed,!exo.playWhenReady,exo.isCurrentMediaItemSeekable,reportSession)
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
