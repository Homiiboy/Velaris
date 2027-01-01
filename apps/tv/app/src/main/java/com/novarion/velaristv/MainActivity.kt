package com.novarion.velaristv

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.WindowManager
import android.view.Gravity
import android.view.View
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.*
import androidx.media3.common.util.UnstableApi
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

@UnstableApi
class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("velaris_tv", MODE_PRIVATE) }
    private val deviceId by lazy { TvPlaybackDevice.id(this) }
    private val clientVersion by lazy { packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown" }
    private val io = Executors.newFixedThreadPool(6)
    // The catalog pool never waits on its own workers. Home has a small,
    // independent pool so browsing/details remain responsive during warmup.
    private val homeIo = Executors.newFixedThreadPool(3)
    private val imageIo = Executors.newFixedThreadPool(2) // shared Jellyfin profile images
    private val homeCache = TvHomeCache<List<JSONObject>>({ android.os.SystemClock.elapsedRealtime() })
    private val homeTasks = mutableListOf<java.util.concurrent.Future<*>>()
    private var homeGeneration = 0L
    private var server = ""
    private var token = ""
    private var userId = ""
    @Volatile private var screenRevision=0L
    private val workerRevision=ThreadLocal<Long>()
    private val workerSession=ThreadLocal<TvCatalogSession>()
    private fun requestAccount()=workerSession.get() ?: catalogSession()
    private val catalogUser get()=requestAccount().user
    private fun routeTicket()=TvRouteTicket(screenRevision,catalogSession())
    private fun isCurrent(ticket:TvRouteTicket)=ticket.matches(screenRevision,catalogSession(),!destroyed && !isFinishing)
    private fun installScreen(view:View) {
        screenRevision++
        super.setContentView(view)
    }
    private fun scopedWork(block:()->Unit) {
        val account=requestAccount()
        val revision=screenRevision
        if(destroyed)return
        io.execute {
            workerSession.set(account);workerRevision.set(revision)
            try { block() } finally { workerSession.remove();workerRevision.remove() }
        }
    }
    private fun pendingRoute(title:String):TvRouteTicket {
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(48),dp(28),dp(48),dp(28))
            addView(brandedHeading(title))
            addView(premiumLoadingScene())
        }
        showAppPage(ScrollView(this).apply{addView(root)})
        return routeTicket()
    }
    private fun failedRoute(ticket:TvRouteTicket, title:String, retry:()->Unit) {
        if(!isCurrent(ticket))return
        val root=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(48),dp(32),dp(48),dp(32))
            addView(brandedHeading(title))
            addView(TextView(this@MainActivity).apply{text="Inhalte konnten nicht geladen werden.";textSize=18f;setTextColor(Color.LTGRAY)})
            addView(button("Erneut versuchen"){retry()},params(250,56,20))
            addView(button("Zurück"){onBackPressed()},params(180,56,10))
        }
        showAppPage(ScrollView(this).apply{addView(root)})
    }
    private fun libraryFailure(root:LinearLayout,loading:View,title:String,retry:()->Unit) {
        if(!root.isAttachedToWindow || destroyed || isFinishing)return
        root.removeView(loading)
        root.addView(TextView(this).apply{text="$title konnte nicht geladen werden.";textSize=18f;setTextColor(Color.LTGRAY)},params(-1,-2,18))
        root.addView(button("Erneut versuchen"){retry()},params(250,56,12))
    }
    private var cachedCatalogSession: TvCatalogSession? = null
    private fun catalogSession(): TvCatalogSession {
        val old = cachedCatalogSession
        if(old != null && old.server == server && old.user == userId && old.token == token) return old
        return TvCatalogSession(server, userId, token).also { cachedCatalogSession = it }
    }
    private val artwork by lazy {
        TvArtworkLoader(this, { catalogSession() }, {
            prefs.getBoolean("ui_animations", true) && android.animation.ValueAnimator.areAnimatorsEnabled()
        })
    }
    private val virtualViewport by lazy { TvVirtualViewport(this) }
    private var preloadFocus:View?=null
    private var homeRoot: LinearLayout? = null
    private var homeVisible = false
    private var activeSection = "Start"
        set(value) { field = value; VelarisDesign.setCategory(value) }
    private var activeCollectionId = ""
    private var searchMode = "Alle"
    private var editProfilesMode = false
    private var restoreMediaFocusId = ""
    @Volatile private var destroyed = false
    private val backStack = java.util.ArrayDeque<()->Unit>()
    private var suppressHistory = false
    private val playbackRequestCode = 701
    private var playbackReturnSection: String? = null
    private var playbackReturnCollection = ""
    private var playbackReturnItem = ""
    private data class DetailRoute(val id:String,val series:Boolean)
    private var visibleDetail:DetailRoute? = null
    private var playbackReturnDetail:DetailRoute? = null
    private var homeNeedsRefresh=false
    private var currentSeasonId=""
    private data class DetailRestore(val route:DetailRoute,val scrollY:Int,val focusTag:String?,val seasonId:String)
    private var detailRestore:DetailRestore?=null
    private fun rememberDetailState(route:DetailRoute) {
        val current=findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0) as? android.view.ViewGroup
        val scroll=current?.getChildAt(0) as? ScrollView
        detailRestore=DetailRestore(route,scroll?.scrollY ?: 0,currentFocus?.tag as? String,currentSeasonId)
    }
    private fun restoreDetailState(route:DetailRoute,scroll:ScrollView) {
        val saved=detailRestore?.takeIf{it.route==route} ?: return
        detailRestore=null
        scroll.post{
            if(!scroll.isAttachedToWindow)return@post
            scroll.scrollTo(0,saved.scrollY)
            val tag=saved.focusTag ?: return@post
            val direct=scroll.findViewWithTag<View>(tag)
            if(direct!=null)direct.requestFocus()
            else if(tag.startsWith("velaris_media_")){
                val id=tag.removePrefix("velaris_media_")
                fun findSlot(v:View):TvVirtualSlot? {
                    if(v is TvVirtualSlot && v.tag=="slot_$tag")return v
                    if(v is android.view.ViewGroup)for(i in 0 until v.childCount)findSlot(v.getChildAt(i))?.let{return it}
                    return null
                }
                findSlot(scroll)?.focusMedia(id)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        playbackReturnSection?.let {
            outState.putString("playback_return_section", it)
            outState.putString("playback_return_collection", playbackReturnCollection)
            outState.putString("playback_return_item", playbackReturnItem)
            outState.putString("playback_return_user", userId)
            playbackReturnDetail?.let { detail ->
                outState.putString("playback_detail_id",detail.id)
                outState.putBoolean("playback_detail_series",detail.series)
            }
        }
    }

    private fun restorePlaybackCategory(section: String, collection: String, item: String) {
        backStack.clear()
        restoreMediaFocusId = item
        when(section) {
            "Filme" -> showLibrary("Filme", "Movie")
            "Serien" -> showLibrary("Serien", "Series")
            "Anime" -> showMediaFolderLibrary("Anime", "Series")
            "Anime Filme" -> showMediaFolderLibrary("Anime Filme", "Movie")
            "Animation", "Cartoons" -> showMediaFolderLibrary(section, "Movie,Series")
            "Meine Liste" -> showFavorites()
            "Sammlungen" -> if(collection.isNotBlank()) showCollection(collection) else showLibrary(section, "BoxSet")
            else -> showHome()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if(requestCode != playbackRequestCode) return
        homeCache.clear()
        homeNeedsRefresh=true
        val section=playbackReturnSection ?: return
        val collection=playbackReturnCollection
        val item=playbackReturnItem
        val lastPlayedItem=data?.getStringExtra("last_played_item_id")?.takeIf{resultCode==Activity.RESULT_OK}
        val detail=playbackReturnDetail
        playbackReturnSection=null
        playbackReturnCollection=""
        playbackReturnItem=""
        playbackReturnDetail=null
        if(server.isBlank() || token.isBlank() || userId.isBlank())return
        // The player is a separate Activity. Keep the existing detail view,
        // including its focus and scroll position, when it is still attached.
        if(detail!=null) {
            if(visibleDetail==detail)rememberDetailState(detail)
            suppressHistory=true
            try {if(detail.series)showSeries(detail.id,followPlayback=true,playedItemHint=lastPlayedItem) else showDetails(detail.id)} finally{suppressHistory=false}
            return
        }
        // Playback can also be started directly from a poster or the home hero.
        // Resolve episodes to their series so Back returns to the series page.
        val ticket=routeTicket()
        scopedWork {
            val itemInfo=runCatching { request("/Users/$catalogUser/Items/$item") }.getOrNull()
            runOnUiThread {
                if(!isCurrent(ticket))return@runOnUiThread
                when(itemInfo?.optString("Type")) {
                    "Series" -> showSeries(item)
                    "Episode" -> {
                        val seriesId=itemInfo.optString("SeriesId")
                        if(seriesId.isNotBlank())showSeries(seriesId,followPlayback=true,playedItemHint=lastPlayedItem) else showDetails(item)
                    }
                    else -> showDetails(item)
                }
            }
        }
    }


    private var startupIntro: android.webkit.WebView? = null

    private fun finishStartupIntro() {
        val intro = startupIntro ?: return
        startupIntro = null
        (intro.parent as? android.view.ViewGroup)?.removeView(intro)
        intro.stopLoading()
        intro.destroy()
    }

    private fun showStartupIntro() {
        if (!prefs.getBoolean("startup_animation", true)) return
        if (android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) return
        val decor = window.decorView as? android.view.ViewGroup ?: return
        val html = try { assets.open("startup-intro.html").bufferedReader().use { it.readText() } } catch (_: Exception) { return }
        val intro = android.webkit.WebView(this)
        startupIntro = intro
        intro.setBackgroundColor(Color.rgb(3,3,5))
        intro.settings.javaScriptEnabled = true
        intro.settings.mediaPlaybackRequiresUserGesture = false
        intro.settings.allowFileAccess = false
        intro.settings.allowContentAccess = false
        intro.isFocusable = true
        intro.isFocusableInTouchMode = true
        intro.webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean = true
            override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                intro.postDelayed({ if (startupIntro === intro) finishStartupIntro() }, 3000L)
            }
        }
        decor.addView(intro, android.view.ViewGroup.LayoutParams(-1,-1))
        intro.requestFocus()
        intro.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        intro.postDelayed({ if (startupIntro === intro) finishStartupIntro() }, 5000L)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (startupIntro != null) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN) finishStartupIntro()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VelarisDesign.load(this)
        VelarisDesign.setCategory(activeSection)
        // Keep the on-screen keyboard hidden until the user chooses a text field.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        immersive()
        server = prefs.getString("server_url", "").orEmpty()
        token = prefs.getString("access_token", "").orEmpty()
        userId = prefs.getString("user_id", "").orEmpty()
        when {
            server.isBlank() -> showServer()
            token.isBlank() || userId.isBlank() -> showLogin()
            savedInstanceState?.getString("playback_return_section") != null &&
                savedInstanceState.getString("playback_return_user") == userId -> {
                playbackReturnSection = savedInstanceState.getString("playback_return_section")
                playbackReturnCollection = savedInstanceState.getString("playback_return_collection").orEmpty()
                playbackReturnItem = savedInstanceState.getString("playback_return_item").orEmpty()
                playbackReturnDetail=savedInstanceState.getString("playback_detail_id")?.let {
                    DetailRoute(it,savedInstanceState.getBoolean("playback_detail_series"))
                }
                restorePlaybackCategory(playbackReturnSection ?: "Start", playbackReturnCollection, playbackReturnItem)
            }
            else -> showProfiles(true)
        }
        artwork.start()
        virtualViewport.start()
        if (savedInstanceState == null) showStartupIntro()
    }

    override fun onDestroy() {
        finishStartupIntro()
        destroyed = true
        cancelHomeLoad()
        homeIo.shutdownNow()
        preloadFocus?.let{TvPlaybackPreloader.release(it)}
        virtualViewport.close()
        artwork.close()
        imageIo.shutdownNow()
        io.shutdownNow()
        super.onDestroy()
    }

    override fun onTrimMemory(level:Int) {
        super.onTrimMemory(level)
        if(level >= TRIM_MEMORY_BACKGROUND) { artwork.trim(true); homeCache.clear() }
        else if(level >= TRIM_MEMORY_RUNNING_LOW) artwork.trim(false)
    }

    override fun onBackPressed() {
        if(token.isBlank() || userId.isBlank()) {
            if(server.isNotBlank()){clearConnection();showServer()} else finishAndRemoveTask()
            return
        }
        if(homeVisible) {
            finishAndRemoveTask()
            return
        }
        if(backStack.isNotEmpty()) {
            val action=backStack.removeLast()
            suppressHistory=true
            try { action() } finally { suppressHistory=false }
        } else if(activeSection!="Start") {
            showHome()
        } else {
            // A new settings page must not accumulate recursive Back actions.
            showSettingsDialog()
        }
    }

    private fun rememberBack(action:()->Unit) {
        if(!suppressHistory) {
            // Bound the history retained through extensive D-pad navigation.
            if(backStack.size>=40)backStack.removeFirst()
            backStack.addLast(action)
        }
    }

    // TV keyboards vary: handle the IME Next/Done button AND D-pad down.
    // Moving focus after hiding the IME allows continued remote navigation.
    private fun hideTvKeyboardAndFocus(field:EditText,next:View) {
        val ime=getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        ime.hideSoftInputFromWindow(field.windowToken,0)
        field.clearFocus()
        next.post {
            if(!isFinishing && !isDestroyed) {
                next.requestFocus()
                ime.hideSoftInputFromWindow(next.windowToken,0)
            }
        }
    }

    /** One look for all text fields, with a clearly visible remote focus. */
    private fun styleTvInput(field:EditText) {
        fun surface(focused:Boolean)=GradientDrawable().apply {
            setColor(VelarisDesign.color("surfaceAlt",0xFF202026.toInt()))
            cornerRadius=dp(12).toFloat()
            setStroke(dp(if(focused)2 else 1),if(focused)Color.WHITE else VelarisDesign.color("border",0x40FFFFFF))
        }
        field.textSize=18f
        field.includeFontPadding=false
        field.setTextColor(Color.WHITE)
        field.setHintTextColor(VelarisDesign.color("muted",Color.LTGRAY))
        field.background=surface(false)
        field.setPadding(dp(18),0,dp(18),0)
        field.setOnFocusChangeListener{_,focused->field.background=surface(focused)}
    }

    private fun configureTvInput(field:EditText,next:View,done:Boolean=false) {
        field.imeOptions=if(done) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
        field.setOnEditorActionListener { _,action,event->
            val imeAction=action==EditorInfo.IME_ACTION_NEXT || action==EditorInfo.IME_ACTION_DONE
            val enter=event?.keyCode==KeyEvent.KEYCODE_ENTER && event.action==KeyEvent.ACTION_DOWN
            if(imeAction || enter) {
                hideTvKeyboardAndFocus(field,next)
                true
            } else false
        }
        field.setOnKeyListener { _,code,event->
            if(code==KeyEvent.KEYCODE_DPAD_DOWN && event.action==KeyEvent.ACTION_DOWN) {
                hideTvKeyboardAndFocus(field,next)
                true
            } else false
        }
    }

    private fun showServer() {
        val input = EditText(this).apply {
            hint = VelarisDesign.defaultServerUrl()
            setText(server.ifBlank { VelarisDesign.defaultServerUrl() }); setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            styleTvInput(this)
        }
        val root = setupPage("Velaris verbinden", "Adresse deines Jellyfin-Servers", input)
        val connectButton=button("Verbinden") {
            val value = normalize(input.text.toString())
            if (value == null) toast("Ungültige Server-Adresse") else {
                server = value; prefs.edit().putString("server_url", server).apply(); showLogin()
            }
        }
        root.addView(connectButton, params(260, 64, 18))
        configureTvInput(input,connectButton,done=true)
        homeVisible=false
        visibleDetail=null
        installScreen(scrollForm(root))
    }

    private fun showLogin() {
        val user = EditText(this).apply { hint="Benutzername"; setSingleLine(); styleTvInput(this) }
        val pass = EditText(this).apply {
            hint="Passwort"; setSingleLine()
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            styleTvInput(this)
        }
        val root = setupPage("Willkommen bei Velaris", "Mit deinem Jellyfin-Konto anmelden", user)
        root.addView(pass, params(formWidth(600), 62, 12))
        // Two equally sized actions in one row: consistent with the TV login card.
        // Reserve enough space for a visible D-pad focus ring on both buttons.
        val actions=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            clipChildren=false
            clipToPadding=false
        }
        val signInButton=button("Anmelden") { login(user.text.toString(), pass.text.toString()) }.apply {
            id=View.generateViewId()
        }
        val backButton=actionButton("Zurück",false) { clearConnection(); showServer() }.apply {
            id=View.generateViewId()
        }
        actions.addView(signInButton,LinearLayout.LayoutParams(0,dp(64),1f).apply {
            marginEnd=dp(10)
        })
        actions.addView(backButton,LinearLayout.LayoutParams(0,dp(64),1f).apply {
            marginStart=dp(10)
        })
        root.addView(actions,params(formWidth(600),64,18))
        signInButton.nextFocusRightId=backButton.id
        backButton.nextFocusLeftId=signInButton.id
        configureTvInput(user,pass)
        configureTvInput(pass,signInButton,done=true)
        homeVisible=false
        visibleDetail=null
        installScreen(scrollForm(root))
        root.post{user.requestFocus()}
    }

    private fun login(username: String, password: String) {
        if (username.isBlank()) return toast("Benutzername eingeben")
        val ticket=routeTicket()
        scopedWork {
            try {
                val body = JSONObject().put("Username", username.trim()).put("Pw", password).toString()
                val json = request("/Users/AuthenticateByName", "POST", body, false)
                val newToken = json.getString("AccessToken")
                val newUser = json.getJSONObject("User").getString("Id")
                val accountName = json.getJSONObject("User").optString("Name", username)
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    token=newToken;userId=newUser
                    prefs.edit().putString("access_token", token).putString("user_id", userId)
                        .putString("active_profile_name", accountName).apply()
                    if (saveJellyfinProfile(server, userId, token, accountName, 0)) {
                        showProfiles(true)
                    } else {
                        toast("Maximal ${VelarisDesign.maxProfiles()} Jellyfin-Profile. Entferne zuerst ein bestehendes Profil.")
                        showProfiles(true)
                    }
                }
            } catch (e: Exception) { runOnUiThread { if(isCurrent(ticket))toast("Anmeldung fehlgeschlagen: ${e.message ?: "Server nicht erreichbar"}") } }
        }
    }

    /** Shared TV header. Only complete tabs are rendered on each page. */
    private fun appHeader(home:Boolean):View {
        val top=LinearLayout(this).apply {
            tag="tv_header"
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(40),dp(10),dp(40),dp(10))
            clipChildren=false;clipToPadding=false
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(VelarisDesign.alpha("background",0xE6),VelarisDesign.alpha("background",0x99),VelarisDesign.alpha("background",0x00)))
        }
        top.addView(TextView(this).apply {
            textSize=26f;typeface=Typeface.DEFAULT_BOLD
            VelarisDesign.applyWordmark(this)
            gravity=Gravity.CENTER_VERTICAL;maxLines=1
            setAutoSizeTextTypeUniformWithConfiguration(16,26,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        },LinearLayout.LayoutParams(dp(124),dp(50)).apply{marginEnd=dp(12)})
        val destinations=listOf<Pair<String,()->Unit>>(
            VelarisDesign.navigation("home","Start") to {showHome()},
            VelarisDesign.navigation("movies","Filme") to {showLibrary("Filme","Movie")},
            VelarisDesign.navigation("series","Serien") to {showLibrary("Serien","Series")},
            VelarisDesign.navigation("anime","Anime") to {showMediaFolderLibrary("Anime","Series")},
            VelarisDesign.navigation("animeMovies","Anime Filme") to {showMediaFolderLibrary("Anime Filme","Movie")},
            VelarisDesign.navigation("animation","Animation") to {showMediaFolderLibrary("Animation","Movie,Series")},
            VelarisDesign.navigation("cartoons","Cartoons") to {showMediaFolderLibrary("Cartoons","Movie,Series")},
            "Meine Liste" to {showFavorites()},
            VelarisDesign.navigation("collections","Sammlungen") to {showLibrary("Sammlungen","BoxSet")}
        )
        val box=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            clipChildren=false;clipToPadding=false
        }
        val tabs=LinearLayout(this).apply {
            tag="tv_header_tabs"
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(6),dp(5),dp(6),dp(5));clipChildren=false;clipToPadding=false
        }
        var page=0
        var pages:List<List<Int>> = emptyList()
        var tabCapacityPx=dp(140)
        val left=glassArrow("left","Vorherige Kategorien") {}
        val right=glassArrow("right","Weitere Kategorien") {}
        fun renderPage(focus:Boolean=false) {
            if(pages.isEmpty())return
            page=page.coerceIn(pages.indices)
            tabs.removeAllViews()
            pages[page].forEach { index ->
                val (label,action)=destinations[index]
                val button=headerNavButton(label,action).apply {
                    isSelected=label==activeSection;styleNavButton(this,false)
                }
                // Use the same bold, scaled-text reservation for paging and rendering.
                val width=headerNavWidthPx(label,72).coerceAtMost((tabCapacityPx-dp(20)).coerceAtLeast(1))
                tabs.addView(button,LinearLayout.LayoutParams(width,dp(42)).apply{marginEnd=dp(8)})
            }
            left.alpha=if(page>0)1f else .3f;left.isFocusable=page>0;left.isClickable=page>0
            right.alpha=if(page<pages.lastIndex)1f else .3f;right.isFocusable=page<pages.lastIndex;right.isClickable=page<pages.lastIndex
            if(focus)tabs.getChildAt(0)?.requestFocus()
        }
        left.setOnClickListener { if(page>0){page--;renderPage(true)} }
        right.setOnClickListener { if(page<pages.lastIndex){page++;renderPage(true)} }
        box.addView(left,LinearLayout.LayoutParams(dp(38),dp(38)).apply{marginEnd=dp(4)})
        box.addView(tabs,LinearLayout.LayoutParams(0,dp(54),1f))
        box.addView(right,LinearLayout.LayoutParams(dp(38),dp(38)).apply{marginStart=dp(4)})
        top.addView(box,LinearLayout.LayoutParams(0,dp(54),1f).apply{marginEnd=dp(10)})
        top.addView(headerNavButton("⌕"){showSearch()}.apply{
            tag="tv_header_search";setPadding(dp(6),0,dp(6),0)
        },LinearLayout.LayoutParams(dp(46),dp(44)).apply{marginEnd=dp(6)})
        top.addView(headerNavButton("Profil"){showProfiles()}.apply{tag="tv_header_profile"},
            LinearLayout.LayoutParams(headerNavWidthPx("Profil",82),dp(44)).apply{marginEnd=dp(6)})
        top.addView(headerNavButton("⚙"){showSettingsDialog()}.apply{
            tag="tv_header_settings";setPadding(dp(6),0,dp(6),0)
        },LinearLayout.LayoutParams(dp(46),dp(44)))
        var lastWidth=0
        box.addOnLayoutChangeListener { _,l,_,r,_,ol,_,or_,_ ->
            val width=r-l
            if(width>0 && width!=lastWidth) {
                lastWidth=width
                box.post {
                    val available=(width-dp(104)).coerceAtLeast(dp(24))
                    tabCapacityPx=available
                    val result=mutableListOf<MutableList<Int>>()
                    var used=dp(12)
                    destinations.forEachIndexed { index,entry ->
                        val size=headerNavWidthPx(entry.first,72).coerceAtMost((available-dp(20)).coerceAtLeast(1))+dp(8)
                        if(result.isEmpty() || (used+size>available && result.last().isNotEmpty())) {
                            result.add(mutableListOf());used=dp(12)
                        }
                        result.last().add(index);used+=size
                    }
                    pages=result
                    page=pages.indexOfFirst { group -> group.any { destinations[it].first==activeSection } }.coerceAtLeast(0)
                    renderPage()
                }
            }
        }
        return top
    }

    private fun showAppPage(page:View) {
        visibleDetail=null
        val frame=FrameLayout(this).apply{
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
        }
        frame.addView(page,FrameLayout.LayoutParams(-1,-1).apply{topMargin=dp(82)})
        val header=appHeader(false)
        frame.addView(header,FrameLayout.LayoutParams(-1,dp(82),Gravity.TOP))
        (page as? ScrollView)?.setOnScrollChangeListener { _,_,scrollY,_,_ ->
            updateTvHeaderAtmosphere(header,scrollY>dp(55))
        }
        homeVisible=false
        installScreen(frame)
        // Small, non-blocking reveal for navigating between media sections.
        // The header remains fixed and responds immediately to the remote.
        if(prefs.getBoolean("ui_animations",true) &&
            android.animation.ValueAnimator.areAnimatorsEnabled()) {
            page.alpha=0.9f
            page.animate().alpha(1f).setDuration(210).start()
        } else page.alpha=1f
    }

    /** A single pulsing placeholder scene with automatically cancelled animation. */
    private fun premiumLoadingScene(home:Boolean=false,heroOnly:Boolean=false):LinearLayout {
        val shell=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(if(home)dp(52)else 0,dp(18),dp(48),dp(34))
            isFocusable=false
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        fun bar(w:Int,h:Int):View=View(this).apply {
            isFocusable=false
            background=GradientDrawable().apply {
                setColor(VelarisDesign.color("surfaceAlt",0xFF292633.toInt()));cornerRadius=dp(10).toFloat()
            }
            layoutParams=LinearLayout.LayoutParams(if(w<0)w else dp(w),dp(h))
        }
        // heroOnly fills exactly the hero slot; the rows below have their own skeletons.
        shell.addView(bar(if(home)-1 else 370,if(heroOnly)(heroHeight()-87).coerceAtLeast(80) else if(home)330 else 30))
        shell.addView(bar(230,15),LinearLayout.LayoutParams(dp(230),dp(15)).apply{
            topMargin=dp(20)
        })
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        if(!heroOnly)repeat(5){
            row.addView(bar(140,203),LinearLayout.LayoutParams(0,dp(203),1f).apply{
                marginEnd=dp(12)
            })
        }
        if(!heroOnly)shell.addView(row,LinearLayout.LayoutParams(-1,dp(203)).apply{topMargin=dp(25)})
        val pulse=android.animation.ValueAnimator.ofFloat(0.55f,0.95f).apply {
            duration=850
            repeatCount=android.animation.ValueAnimator.INFINITE
            repeatMode=android.animation.ValueAnimator.REVERSE
            addUpdateListener{shell.alpha=it.animatedValue as Float}
        }
        shell.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View){if(prefs.getBoolean("ui_animations",true) && android.animation.ValueAnimator.areAnimatorsEnabled())pulse.start()}
            override fun onViewDetachedFromWindow(v:View){pulse.cancel()}
        })
        return shell
    }

    private fun showHome() {
        visibleDetail=null
        activeSection="Start";activeCollectionId=""
        if(!suppressHistory) backStack.clear()

        val content = LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
            setPadding(0,0,0,dp(30))
            clipToPadding=false
        }
        homeRoot=content
        content.addView(premiumLoadingScene(home=true))
        content.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View) {}
            override fun onViewDetachedFromWindow(v:View) {
                if(homeRoot===content)cancelHomeLoad()
            }
        })
        val scroll=ScrollView(this).apply {
            isVerticalScrollBarEnabled=false
            clipChildren=false;clipToPadding=false
            descendantFocusability=android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(content)
        }
        val screen=FrameLayout(this).apply { setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
        screen.addView(scroll,FrameLayout.LayoutParams(-1,-1))

        val header=appHeader(true)
        screen.addView(header,FrameLayout.LayoutParams(-1,dp(82),Gravity.TOP))
        scroll.setOnScrollChangeListener { _,_,scrollY,_,_ ->
            updateTvHeaderAtmosphere(header,scrollY>dp(55))
        }
        installScreen(screen)
        homeVisible=true
        homeNeedsRefresh=false
        content.post { if(!destroyed && homeRoot===content && content.isAttachedToWindow)loadHome() }
    }

    private fun playRandomMovie() {
        val ticket=routeTicket()
        scopedWork {
            try {
                val movies=items("/Users/$catalogUser/Items?Recursive=true&IncludeItemTypes=Movie&Filters=IsNotFolder&Limit=200&SortBy=Random&EnableUserData=true")
                val selected=movies.randomOrNull()
                runOnUiThread { if(!isCurrent(ticket))return@runOnUiThread;
                    if(selected!=null) playNative(selected.optString("Id"),0L)
                    else toast("Keine Filme für die Zufallswiedergabe gefunden.")
                }
            } catch (_: Exception) {
                runOnUiThread { if(!isCurrent(ticket))return@runOnUiThread; toast("Zufälliger Film konnte nicht geladen werden.") }
            }
        }
    }

    private fun cancelHomeLoad() {
        homeGeneration++
        homeTasks.forEach { it.cancel(true) }
        homeTasks.clear()
    }

    private fun withHomeTarget(target: LinearLayout, block: () -> Unit) {
        val previous = homeRoot
        homeRoot = target
        try { block() } finally { homeRoot = previous }
    }

    private fun rowSkeleton(key: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(sectionTitle(homeRowKeys().firstOrNull { it.first == key }?.second.orEmpty()))
        val normalWidth = TvLayoutPolicy.normalRailCardWidth(viewportWidth()).coerceAtLeast(80)
        val height = when(key) { "resume" -> 343+textExtra(85); "topTen" -> 332; else -> ((normalWidth-8)*3)/2 + 132 + textExtra(33) }
        val tileW = when(key) { "resume" -> 310; "topTen" -> 160; else -> normalWidth-8 }
        val tileH = when(key) { "resume" -> 174; "topTen" -> 234; else -> (tileW*3)/2 }
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(52),dp(12),dp(56),0)
            repeat(if(key=="resume")3 else 4) {
                addView(View(this@MainActivity).apply {
                    background = GradientDrawable().apply {
                        setColor(VelarisDesign.color("surfaceAlt",0xFF292633.toInt()))
                        cornerRadius = dp(10).toFloat()
                    }
                },LinearLayout.LayoutParams(dp(tileW),dp(tileH)).apply { marginEnd = dp(16) })
            }
        },LinearLayout.LayoutParams(-1,dp(height)))
    }

    private fun loadHome() {
        val root = homeRoot ?: return
        if(!root.isAttachedToWindow)return
        cancelHomeLoad()
        val generation = homeGeneration
        val account = catalogSession()
        val started = android.os.SystemClock.elapsedRealtime()
        val hidden = prefs.getStringSet("hidden_home_rows_$userId",emptySet<String>()).orEmpty()
        val order = savedHomeOrder().filterNot { it in hidden }
        val queryOrder = TvPerformancePolicy.queryOrder(order)
        val labels = homeRowKeys().toMap()
        val results = mutableMapOf<String,List<JSONObject>>()
        val failed = mutableSetOf<String>()
        val rendered = mutableSetOf<String>()
        val slots = linkedMapOf<String,LinearLayout>()
        val loading = premiumLoadingScene(home=true,heroOnly=true)
        val heroSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren=false; clipToPadding=false }
        val footer = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        var heroReady = false
        var firstUseful = false
        var becauseTitle = ""
        fun active() = !destroyed && homeGeneration == generation && homeRoot === root &&
            root.isAttachedToWindow && catalogSession() == account
        fun metric(event: String) {
            android.util.Log.i("VelarisPerf","home $event ${android.os.SystemClock.elapsedRealtime()-started}ms")
        }
        fun useful() { if(!firstUseful) { firstUseful=true; metric("first_content") } }
        // Build the shell exactly once. Stable per-row containers preserve the
        // remote focus and scroll state; completed rows never get removed.
        root.tag="velaris_home_loading"
        root.removeAllViews()
        root.addView(heroSlot,LinearLayout.LayoutParams(-1,-2))
        heroSlot.addView(loading,LinearLayout.LayoutParams(-1,dp(heroHeight())))
        val randomButton=actionButton("🎲  Zufälliger Film",false){playRandomMovie()}
        root.addView(randomButton,LinearLayout.LayoutParams(dp(255),dp(54)).apply {
            leftMargin=dp(52);topMargin=dp(7);bottomMargin=dp(12)
        })
        order.forEach { key ->
            val slot=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL; clipChildren=false; clipToPadding=false
                addView(rowSkeleton(key))
            }
            slots[key]=slot
            root.addView(slot,LinearLayout.LayoutParams(-1,-2))
        }
        root.addView(footer)
        root.alpha=1f

        fun fillReady() {
            if(!active()) return
            val latest=results["latest"].orEmpty()
            val recommended=results["recommended"].orEmpty()
            // Keep the first real hero mounted, even when slower requests finish.
            if(!heroReady && (latest.isNotEmpty() || recommended.isNotEmpty() || ("latest" in results && "recommended" in results))) {
                val hero=(latest+recommended).distinctBy{it.optString("Id")}.take(5)
                if(hero.isNotEmpty() || "recommended" in results) {
                    heroReady=true
                    heroSlot.removeAllViews()
                    if(hero.isNotEmpty()) {
                        withHomeTarget(heroSlot){addHeroCarousel(hero)}
                        useful(); metric("hero")
                    } else heroSlot.visibility=View.GONE
                }
            }
            val ready=TvPerformancePolicy.readyRows(order,results.keys,rendered)
            // Post only one row construction per frame instead of creating
            // hundreds of focusable views in one main-thread callback.
            if(ready.isNotEmpty()) {
                val key=ready.first()
                rendered.add(key)
                val data=when(key) {
                    "movieNight" -> recommended.filter{it.optString("Type")=="Movie"}
                    "unwatched" -> latest.filter{it.optJSONObject("UserData")?.optBoolean("Played",false)!=true}
                    "popular" -> (latest+recommended).distinctBy{it.optString("Id")}
                        .filter{it.optDouble("CommunityRating",0.0)>0}.sortedByDescending{it.optDouble("CommunityRating",0.0)}
                    "hiddenGems" -> latest.filter{it.optJSONObject("UserData")?.optBoolean("Played",false)!=true && it.optDouble("CommunityRating",0.0)>=7.0}
                    "short" -> latest.filter{it.optString("Type")=="Movie" && it.optLong("RunTimeTicks",0L) in 1..60_000_000_000L}
                    "upcoming" -> latest.filter{it.optString("PremiereDate").take(10).let { date ->
                        date.length==10 && date>java.time.LocalDate.now().toString() }}
                    else -> results[key].orEmpty()
                }
                val slot=slots.getValue(key)
                // Never re-create a focused row; compensate for empty or shorter
                // rows inserted above the user's existing focus where necessary.
                val focus=root.findFocus()
                val before=IntArray(2)
                if(focus!=null)focus.getLocationInWindow(before)
                slot.removeAllViews()
                if(data.isNotEmpty() && (key!="because" || becauseTitle.isNotBlank())) {
                    val title=if(key=="because")"Weil du „$becauseTitle“ gesehen hast" else labels[key] ?: key
                    withHomeTarget(slot) {
                        when(key) {
                            "topTen" -> addRankedRow(title,data)
                            "resume" -> addContinueRow(data)
                            else -> addRow(title,data)
                        }
                    }
                    if(slot.childCount>0) useful() else slot.visibility=View.GONE
                } else slot.visibility=View.GONE
                val focusId=restoreMediaFocusId
                if(focusId.isNotBlank()) {
                    if(data.any{it.optString("Id")==focusId} &&
                        !(key=="resume" && prefs.getStringSet("hidden_resume_$userId",emptySet<String>()).orEmpty().contains(focusId))) {
                        virtualSlotIn(slot)?.let { virtual ->
                            restoreMediaFocusId=""
                            virtual.post{if(active() && virtual.isAttachedToWindow)virtual.focusMedia(focusId)}
                        }
                    }
                } else if(focus!=null) root.post {
                    if(active() && focus.isAttachedToWindow && focus.hasFocus()) {
                        val after=IntArray(2);focus.getLocationInWindow(after)
                        val delta=after[1]-before[1]
                        // Only compensate when the changed slot was above the focus.
                        if(delta!=0 && focus.parent!==slot)(root.parent as? ScrollView)?.scrollBy(0,delta)
                    }
                }
            }
            if(rendered.size==order.size && queryOrder.all{it in results}) {
                if(!heroReady){heroSlot.removeAllViews();heroSlot.visibility=View.GONE;heroReady=true}
                if(failed.isNotEmpty() && footer.childCount==0) {
                    footer.addView(TextView(this).apply {
                        text=if(firstUseful)"Einige Reihen konnten nicht geladen werden." else "Velaris konnte den Server gerade nicht erreichen."
                        textSize=19f;setTextColor(Color.WHITE);setPadding(dp(52),dp(24),dp(52),dp(12))
                    })
                    footer.addView(button("Erneut versuchen"){loadHome()},
                        LinearLayout.LayoutParams(dp(250),dp(54)).apply{leftMargin=dp(52)})
                }
                root.tag="velaris_home_complete"
                metric("complete errors=${failed.size}")
            }
        }
        // Coalesce overlapping completions; at most one new row per display frame.
        var framePending=false
        fun scheduleRender() {
            if(framePending || !active()) return
            framePending=true
            root.postOnAnimation {
                framePending=false
                if(active()) {
                    fillReady()
                    if(TvPerformancePolicy.readyRows(order,results.keys,rendered).isNotEmpty())scheduleRender()
                }
            }
        }
        val user=account.user
        val paths=mapOf(
            "resume" to "/Users/$user/Items/Resume?Limit=12&Fields=PrimaryImageAspectRatio,Overview,RunTimeTicks&MediaTypes=Video&EnableUserData=true",
            "latest" to "/Users/$user/Items/Latest?Limit=18&Fields=PrimaryImageAspectRatio,Overview,PremiereDate&IncludeItemTypes=Movie,Series",
            "favorites" to "/Users/$user/Items?Recursive=true&Limit=18&Filters=IsFavorite&IncludeItemTypes=Movie,Series&Fields=PrimaryImageAspectRatio",
            "recommended" to "/Users/$user/Items?Recursive=true&Limit=18&SortBy=CommunityRating,DatePlayed&SortOrder=Descending&IncludeItemTypes=Movie,Series&Filters=IsNotFolder&Fields=PrimaryImageAspectRatio,CommunityRating",
            "topTen" to "/Users/$user/Items?Recursive=true&Limit=10&SortBy=CommunityRating&SortOrder=Descending&IncludeItemTypes=Movie,Series&Filters=IsNotFolder&Fields=PrimaryImageAspectRatio,CommunityRating",
            "action" to "/Users/$user/Items?Recursive=true&Limit=18&Genres=Action&IncludeItemTypes=Movie,Series&Fields=PrimaryImageAspectRatio",
            "comedy" to "/Users/$user/Items?Recursive=true&Limit=18&Genres=Comedy&IncludeItemTypes=Movie,Series&Fields=PrimaryImageAspectRatio",
            "scifi" to "/Users/$user/Items?Recursive=true&Limit=18&Genres=Science%20Fiction&IncludeItemTypes=Movie,Series&Fields=PrimaryImageAspectRatio",
            "replay" to "/Users/$user/Items?Recursive=true&Limit=18&SortBy=DatePlayed&SortOrder=Descending&IncludeItemTypes=Movie,Series&Filters=IsPlayed&Fields=PrimaryImageAspectRatio"
        )
        for(key in queryOrder) {
            val cached=homeCache.get(account.scope,key)
            if(cached!=null) {
                results[key]=cached
                metric("cache_$key")
                continue
            }
            homeTasks.add(homeIo.submit {
                var watchedTitle=""
                val result=runCatching {
                    if(Thread.currentThread().isInterrupted)throw InterruptedException()
                    if(key=="because") {
                        val watched=items("/Users/$user/Items?Recursive=true&Limit=1&SortBy=DatePlayed&SortOrder=Descending&IncludeItemTypes=Movie,Series&Filters=IsPlayed&Fields=PrimaryImageAspectRatio",account)
                        val first=watched.firstOrNull()
                        watchedTitle=first?.optString("Name").orEmpty()
                        val id=first?.optString("Id").orEmpty()
                        if(id.isBlank())emptyList() else items("/Items/$id/Similar?UserId=$user&Limit=18&Fields=PrimaryImageAspectRatio,CommunityRating",account)
                    } else items(paths.getValue(key),account)
                }
                runOnUiThread {
                    if(!active())return@runOnUiThread
                    if(result.isFailure) {
                        failed.add(key)
                        if(result.exceptionOrNull() is SecurityException)homeCache.clear()
                    }
                    val data=result.getOrDefault(emptyList())
                    if(result.isSuccess)homeCache.put(account.scope,key,data)
                    if(key=="because")becauseTitle=watchedTitle
                    results[key]=data
                    metric("query_$key")
                    scheduleRender()
                }
            })
        }
        scheduleRender()
    }

    private fun items(path: String, account:TvCatalogSession?=null): List<JSONObject> {
        val json=request(path,account=account)
        val arr=if(json.has("Items")) json.getJSONArray("Items") else json.optJSONArray("array")
        val out=mutableListOf<JSONObject>()
        if(arr!=null) for(i in 0 until arr.length()) out.add(arr.getJSONObject(i))
        return out
    }

    // Fetch every catalog page, not just the first Jellyfin result limit.
    // Only metadata is fetched here; poster views are created one screen page at a time.
    private fun catalogItems(path:String, account:TvCatalogSession=requestAccount()):List<JSONObject> {
        val pager=TvCatalogPaging()
        do {
            if(destroyed || Thread.currentThread().isInterrupted)throw InterruptedException()
            val result=request(TvCatalogPaging.path(path,pager.offset),account=account)
            val array=result.optJSONArray("Items") ?: result.optJSONArray("array") ?: error("Keine gültige Katalogantwort")
            val page=(0 until array.length()).mapNotNull{array.optJSONObject(it)}
            val more=pager.append(page,result.optInt("TotalRecordCount",-1))
            if(!more)break
        } while(true)
        return pager.result()
    }

    private fun addHeroCarousel(items:List<JSONObject>) {
        if(items.isEmpty()) return
        val holder=FrameLayout(this).apply {
            // Crossfade both layers instead of fading the whole hero to black.
            clipChildren=false
            clipToPadding=false
        }
        val wrapper=FrameLayout(this).apply { clipChildren=false;clipToPadding=false }
        wrapper.addView(holder,FrameLayout.LayoutParams(-1,-1))
        homeRoot?.addView(wrapper,LinearLayout.LayoutParams(-1,dp(heroHeight())).apply{bottomMargin=dp(8)})
        val indicators=mutableListOf<View>()
        var currentIndex=-1
        fun render(index:Int) {
            if(destroyed || items.isEmpty() || index==currentIndex) return
            val previous=homeRoot
            val temp=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
            homeRoot=temp
            try { addHero(items[index % items.size]) } finally { homeRoot=previous }
            if(temp.childCount==0) return
            val hero=temp.getChildAt(0)
            temp.removeView(hero)
            holder.animate().cancel()
            // Remove stale layers if a previous transition was interrupted.
            while(holder.childCount>1) holder.removeViewAt(0)
            val oldHero=if(holder.childCount>0)holder.getChildAt(0) else null
            val shouldAnimate=oldHero!=null && prefs.getBoolean("ui_animations",true) &&
                android.animation.ValueAnimator.areAnimatorsEnabled()
            hero.alpha=if(shouldAnimate)0f else 1f
            holder.addView(hero,FrameLayout.LayoutParams(-1,-1))
            currentIndex=index
            indicators.forEachIndexed { dotIndex,dot ->
                dot.background=GradientDrawable().apply {
                    setColor(if(dotIndex==currentIndex)VelarisDesign.color("accent",0xFF7C5CFC.toInt())
                        else 0x99FFFFFF.toInt())
                    cornerRadius=dp(5).toFloat()
                }
                dot.alpha=if(dotIndex==currentIndex)1f else 0.65f
            }
            if(shouldAnimate) {
                hero.animate().alpha(1f).setDuration(550).withEndAction {
                    if(oldHero?.parent===holder)holder.removeView(oldHero)
                }.start()
            } else if(oldHero?.parent===holder) holder.removeView(oldHero)
        }
        render(0)
        if(items.size>1) {
            val pagination=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
                clipChildren=false;clipToPadding=false
            }
            items.forEachIndexed { index,_ ->
                val dot=View(this).apply {
                    isFocusable=true
                    isClickable=true
                    contentDescription="Highlight ${index+1} von ${items.size}"
                    background=GradientDrawable().apply {
                        setColor(if(index==0)VelarisDesign.color("accent",0xFF7C5CFC.toInt())
                            else 0x99FFFFFF.toInt())
                        cornerRadius=dp(5).toFloat()
                    }
                    setOnFocusChangeListener { view,focused->
                        view.animate().scaleX(if(focused)1.25f else 1f)
                            .scaleY(if(focused)1.25f else 1f).setDuration(110).start()
                    }
                    setOnClickListener { render(index) }
                }
                indicators.add(dot)
                pagination.addView(dot,LinearLayout.LayoutParams(dp(22),dp(8)).apply {
                    marginStart=dp(10)
                })
            }
            wrapper.addView(pagination,FrameLayout.LayoutParams(-2,dp(35),Gravity.END or Gravity.BOTTOM).apply {
                marginEnd=dp(58);bottomMargin=dp(23)
            })
        }
        if(items.size>1 && prefs.getBoolean("auto_hero",true)) holder.postDelayed(object:Runnable {
            var index=1
            override fun run() {
                if(wrapper.isAttachedToWindow && !wrapper.hasFocus()) {
                    render(index)
                    index=(index+1)%items.size
                }
                if(holder.isAttachedToWindow) holder.postDelayed(this,9000)
            }
        },9000)
    }

    /** Lightweight artwork-driven ambience; only a 640px image is requested.
     * RenderEffect is optional on older Google TV devices, with a dim fallback.
     * This layer is never focusable and doesn't change playback/navigation. */
    private fun addTvArtAmbient(hero:FrameLayout,mediaId:String) {
        if(mediaId.isBlank() || !prefs.getBoolean("ui_animations",true)) return
        val glow=ImageView(this).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            alpha=0.13f
            isFocusable=false
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if(android.os.Build.VERSION.SDK_INT>=31) {
                setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    dp(42).toFloat(),dp(42).toFloat(),android.graphics.Shader.TileMode.CLAMP))
            }
        }
        hero.addView(glow,FrameLayout.LayoutParams(-1,-1))
        loadImage(glow,mediaId,"Backdrop",640)
    }

    /** D-pad geometry stays fixed; the translucent header becomes denser
     * when scrolling through a page and lighter again at the top. */
    private fun updateTvHeaderAtmosphere(header:View,scrolled:Boolean) {
        val top=header as? LinearLayout ?: return
        // Only the background changes. Different paddings would resize the
        // category strip and move every tab while the page is scrolling.
        if(top.isActivated==scrolled)return
        top.isActivated=scrolled
        top.background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            if(scrolled)intArrayOf(VelarisDesign.alpha("background",0xFA),VelarisDesign.alpha("background",0xE4),VelarisDesign.alpha("background",0xB0))
            else intArrayOf(VelarisDesign.alpha("background",0xE6),VelarisDesign.alpha("background",0x99),VelarisDesign.alpha("background",0x00)))
    }

    /** Identical cinematic shading for home, movie and series backdrops. */
    private fun addCinematicHeroShades(hero:FrameLayout) {
        hero.addView(View(this).apply {
            isFocusable=false
            background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(VelarisDesign.alpha("background",0xFB),VelarisDesign.alpha("background",0xE6),VelarisDesign.alpha("background",0xA0),VelarisDesign.alpha("background",0x12)))
        },FrameLayout.LayoutParams(-1,-1))
        hero.addView(View(this).apply {
            isFocusable=false
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(VelarisDesign.alpha("background",0),VelarisDesign.alpha("background",0x30),VelarisDesign.alpha("background",0xF0)))
        },FrameLayout.LayoutParams(-1,dp(320),Gravity.BOTTOM))
    }

    private fun heroEyebrow(label:String)=TextView(this).apply {
        text=label;maxLines=1
        textSize=13f;letterSpacing=0.15f
        typeface=Typeface.DEFAULT_BOLD
        setTextColor(VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
        setPadding(0,0,0,dp(10))
    }

    private fun heroMediaMeta(item:JSONObject):String {
        val year=item.optInt("ProductionYear",0)
        val rating=item.optDouble("CommunityRating",0.0)
        val runtime=item.optLong("RunTimeTicks",0L)/600_000_000L
        val type=when(item.optString("Type")) {
            "Series"->"Serie";"Episode"->"Episode";"Movie"->"Film";else->"Titel"
        }
        return listOfNotNull(
            year.takeIf{it>0}?.toString(),type,
            runtime.takeIf{it>0 && item.optString("Type")!="Series"}?.let{"$it Min."},
            rating.takeIf{it>0}?.let{"★ %.1f".format(it)}
        ).joinToString("   ·   ")
    }

    private fun heroGenres(item:JSONObject):String {
        val genres=item.optJSONArray("Genres")?:return ""
        return (0 until minOf(3,genres.length()))
            .mapNotNull{genres.optString(it).takeIf(String::isNotBlank)}
            .joinToString("   ·   ")
    }

    private fun addHero(item: JSONObject?) {
        if(item==null) return
        val id=item.optString("Id"); if(id.isBlank()) return
        val title=item.optString("Name","Velaris")
        val overview=item.optString("Overview")
        val year=item.optInt("ProductionYear",0)
        val rating=item.optDouble("CommunityRating",0.0)
        val ticks=item.optJSONObject("UserData")?.optLong("PlaybackPositionTicks",0L) ?: 0L

        val hero=FrameLayout(this).apply {
            minimumHeight=dp(heroHeight())
            setBackgroundColor(VelarisDesign.color("background",0xFF0C0C12.toInt()))
        }
        val image=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP }
        hero.addView(image, FrameLayout.LayoutParams(-1,-1))
        loadImage(image,id,"Backdrop",1920)
        addTvArtAmbient(hero,id)
        addCinematicHeroShades(hero)

        val info=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.BOTTOM
            clipChildren=false;clipToPadding=false
            setPadding(dp(52),dp(82),dp(52),dp(40))
        }
        info.addView(heroEyebrow(VelarisDesign.themeText("heroLabel","IM RAMPENLICHT")))
        val logo=ImageView(this).apply{scaleType=ImageView.ScaleType.FIT_START;visibility=View.INVISIBLE}
        info.addView(logo,LinearLayout.LayoutParams(heroCopyWidth(470),dp(if(heroHeight()<520)90 else 112)))
        loadImageWithFallback(logo,id,"Logo",850) {
            logo.visibility=View.GONE
            info.addView(TextView(this).apply { text=title; textSize=if(heroHeight()<520)36f else 46f; setTextColor(Color.WHITE); typeface=Typeface.DEFAULT_BOLD;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END },1)
        }
        val meta=heroMediaMeta(item)
        if(meta.isNotBlank())info.addView(TextView(this).apply {
            text=meta;textSize=16f;setTextColor(0xFFEBE9F3.toInt())
            setPadding(0,dp(10),0,0)
        })
        val genres=heroGenres(item)
        if(genres.isNotBlank())info.addView(TextView(this).apply{
            text=genres;textSize=14f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
            setTextColor(VelarisDesign.color("muted",0xFFC5BFDB.toInt()));setPadding(0,dp(7),0,0)
        },LinearLayout.LayoutParams(heroCopyWidth(650),-2))
        watchedLabel(item)?.let { label ->
            info.addView(TextView(this).apply {
                text=label;setTextColor(VelarisDesign.color("success",0xFF46D369.toInt()))
                textSize=15f;typeface=Typeface.DEFAULT_BOLD;setPadding(0,dp(8),0,0)
            })
        }
        if(overview.isNotBlank()) info.addView(TextView(this).apply {
            text=overview;textSize=17f;setTextColor(VelarisDesign.color("muted",0xFFE6E3ED.toInt()))
            maxLines=if(heroHeight()<480)1 else if(heroHeight()<520)2 else 3;ellipsize=android.text.TextUtils.TruncateAt.END;setLineSpacing(dp(2).toFloat(),1.06f)
            setPadding(0,dp(12),0,0)
        },LinearLayout.LayoutParams(heroCopyWidth(650),-2))

        val actions=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            clipChildren=false;clipToPadding=false
            setPadding(dp(8),dp(24),dp(8),dp(8))
        }
        val playable=TvCatalogPaging.playable(item.optString("Type"))
        val playAction=actionButton(if(!playable) "Folgen ansehen" else if(ticks>0) "▶  Fortsetzen" else "▶  Abspielen",true) {
            if(playable)playNative(id,ticks,resumeFromLibrary=true,resumeAt=item.optJSONObject("UserData")?.optString("LastPlayedDate").orEmpty())
            else openMediaItem(item)
        }
        if(playable)preloadOnFocus(playAction,id,ticks)
        actions.addView(playAction,LinearLayout.LayoutParams(dp(220),dp(58)).apply {marginEnd=dp(12)})
        val isFav=item.optJSONObject("UserData")?.optBoolean("IsFavorite",false)?:false
        actions.addView(actionButton(if(isFav)"✓  Meine Liste" else "+  Meine Liste",false) { setFavorite(id,!isFav){showHome()} },
            LinearLayout.LayoutParams(dp(210),dp(58)).apply{marginEnd=dp(12)})
        actions.addView(actionButton("ⓘ  Mehr Infos",false){openMediaItem(item)},
            LinearLayout.LayoutParams(dp(195),dp(58)))
        fitHeroActions(actions)
        info.addView(actions,LinearLayout.LayoutParams(heroCopyWidth(700),-2))
        hero.addView(info,FrameLayout.LayoutParams(-1,-1))
        homeRoot?.addView(hero,LinearLayout.LayoutParams(-1,dp(heroHeight())).apply { bottomMargin=dp(8) })
    }

    private fun watchedLabel(item:JSONObject):String? {
        if(item.optJSONObject("UserData")?.optBoolean("Played",false)!=true)return null
        return when(item.optString("Type")) {
            "Movie" -> "✓ GESEHEN"
            "Episode" -> "✓ FOLGE"
            "Season" -> "✓ STAFFEL"
            "Series" -> "✓ SERIE"
            else -> null
        }
    }

    private fun playbackPercent(item:JSONObject):Int {
        val user=item.optJSONObject("UserData")?:return 0
        if(user.optBoolean("Played",false))return 100
        val ticks=user.optLong("PlaybackPositionTicks",0L).coerceAtLeast(0L)
        val duration=item.optLong("RunTimeTicks",0L)
        val measured=if(duration>0)ticks.toDouble()/duration*100.0 else 0.0
        val reported=user.optDouble("PlayedPercentage",0.0).takeIf{it.isFinite()}?:0.0
        return maxOf(measured,reported).coerceIn(0.0,100.0).toInt()
    }

    private fun hasResumeProgress(item:JSONObject):Boolean {
        val pct=playbackPercent(item)
        return item.optJSONObject("UserData")?.optBoolean("Played",false)!=true &&
            pct in 1..99
    }

    private fun remainingMinutes(item:JSONObject):Long? {
        if(!hasResumeProgress(item))return null
        val duration=item.optLong("RunTimeTicks",0L)
        if(duration<=0L)return null
        val position=item.optJSONObject("UserData")?.optLong("PlaybackPositionTicks",0L)?:0L
        val fraction=maxOf(position.toDouble()/duration,playbackPercent(item)/100.0)
            .coerceIn(0.0,1.0)
        val remaining=kotlin.math.ceil(duration.toDouble()*(1-fraction)/600_000_000.0).toLong()
        return remaining.takeIf{it>0L}
    }

    private fun statusBadge(item:JSONObject):Pair<String,Boolean>? {
        val played=watchedLabel(item)
        if(played!=null)return played to true
        return if(hasResumeProgress(item))"FORTSETZEN" to false else null
    }

    private fun watchedPoster(item:JSONObject,w:Int,h:Int,imageType:String,requestedWidth:Int,landscape:Boolean=false):FrameLayout {
        val frame=FrameLayout(this).apply {
            background=GradientDrawable().apply{
                setColor(VelarisDesign.color("surface",0xFF15151B.toInt()))
                cornerRadius=dp(9).toFloat()
            }
            clipToOutline=true
        }
        val poster=ImageView(this).apply{
            // Only cinematic 16:9 previews crop; vertical posters stay complete.
            scaleType=if(landscape)ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(VelarisDesign.color("surface",0xFF15151B.toInt()))
        }
        frame.addView(poster,FrameLayout.LayoutParams(-1,-1))
        loadImage(poster,item.optString("Id"),imageType,requestedWidth)
        // A focused card reveals a small metadata ribbon inside the artwork.
        // Keeping the ribbon INSIDE the poster avoids resizing or cutting edges.
        val year=item.optInt("ProductionYear",0)
        val kind=when(item.optString("Type")) {
            "Series" -> "SERIE"
            "Episode" -> "EPISODE"
            "BoxSet" -> "SAMMLUNG"
            else -> "FILM"
        }
        val focusInfo=listOfNotNull(kind,year.takeIf{it>0}?.toString()).joinToString("  ·  ")
        val focusCaption=TextView(this).apply {
            tag="velaris_poster_focus_caption"
            text=focusInfo
            textSize=12f
            typeface=Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(12),dp(9),dp(12),dp(10))
            background=GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x10101017,0xEE101017.toInt())
            )
            isFocusable=false
            alpha=0f
            visibility=View.GONE
        }
        frame.addView(focusCaption,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        statusBadge(item)?.let{(label,watched)->
            frame.addView(TextView(this).apply{
                text=label;setTextColor(if(watched)0xFF80ECA3.toInt() else VelarisDesign.color("text",0xFFE6DEFF.toInt()))
                textSize=11f;typeface=Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER
                setPadding(dp(9),dp(5),dp(9),dp(5))
                background=GradientDrawable().apply{
                    setColor(if(watched)0xEE172A22.toInt() else 0xEE231846.toInt())
                    cornerRadius=dp(6).toFloat()
                    setStroke(dp(1),if(watched)
                        VelarisDesign.color("success",0xFF46D369.toInt())
                        else VelarisDesign.color("accent",0xFFB49DFF.toInt()))
                }
            },FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.RIGHT).apply{
                setMargins(dp(6),dp(7),dp(7),0)
            })
        }
        return frame
    }

    // Draw the play triangle with its visual center on the circle's center.
    // Android font glyphs (▶) have asymmetric side bearings on different TVs.
    private fun playCircle(diameter:Int=46):View = object:View(this) {
        private val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color=Color.WHITE
            style=android.graphics.Paint.Style.FILL
        }
        override fun onDraw(canvas:android.graphics.Canvas) {
            super.onDraw(canvas)
            val x=width/2f
            val y=height/2f
            val halfHeight=dp(9).toFloat()*diameter/46f
            val leftOffset=dp(5).toFloat()*diameter/46f
            val rightOffset=leftOffset*2f
            val triangle=android.graphics.Path().apply {
                moveTo(x-leftOffset,y-halfHeight)
                lineTo(x+rightOffset,y)
                lineTo(x-leftOffset,y+halfHeight)
                close()
            }
            canvas.drawPath(triangle,paint)
        }
    }.apply {
        contentDescription="Abspielen"
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        background=GradientDrawable().apply {
            setColor(0xAA101016.toInt())
            cornerRadius=dp(diameter/2).toFloat()
            setStroke(dp(2),0xFFF4F0FF.toInt())
        }
    }

    private fun addContinueRow(data:List<JSONObject>) {
        val hidden=prefs.getStringSet("hidden_resume_$userId",emptySet<String>()).orEmpty()
        val visible=data.filter { !hidden.contains(it.optString("Id")) }
        if(visible.isEmpty())return
        homeRoot?.addView(sectionTitle(VelarisDesign.homeRow("resume","Weiterschauen")))
        val valid=visible.filter{it.optString("Id").isNotBlank()}
        if(valid.isEmpty())return
        homeRoot?.addView(virtualMediaRail(valid,326,280+textExtra(85),16,343+textExtra(85),34) { _,item ->
            val id=item.optString("Id")
            val progressTicks=item.optJSONObject("UserData")?.optLong("PlaybackPositionTicks",0L)?:0L
            val total=item.optLong("RunTimeTicks",0L)
            val percent=playbackPercent(item)
            val remaining=remainingMinutes(item)
            val thumb=FrameLayout(this).apply{
                background=GradientDrawable().apply{
                    setColor(VelarisDesign.color("surface",0xFF15151B.toInt()))
                    cornerRadius=dp(10).toFloat()
                }
                clipToOutline=true
            }
            val imageType=if((item.optJSONArray("BackdropImageTags")?.length()?:0)>0)"Backdrop" else "Primary"
            val poster=ImageView(this).apply{
                scaleType=if(imageType=="Backdrop")ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(VelarisDesign.color("surfaceAlt",0xFF202027.toInt()))
            }
            thumb.addView(poster,FrameLayout.LayoutParams(-1,-1))
            loadImage(poster,id,imageType,720)
            thumb.addView(playCircle().apply{tag="velaris_continue_play"},
                FrameLayout.LayoutParams(dp(46),dp(46),Gravity.CENTER))
            if(hasResumeProgress(item))thumb.addView(TextView(this).apply{
                text="FORTSETZEN";textSize=11f;typeface=Typeface.DEFAULT_BOLD
                setTextColor(VelarisDesign.color("text",0xFFE6DEFF.toInt()))
                setPadding(dp(9),dp(6),dp(9),dp(6))
                background=GradientDrawable().apply{
                    setColor(VelarisDesign.alpha("surface",0xEE));cornerRadius=dp(6).toFloat()
                    setStroke(dp(1),VelarisDesign.color("accent",0xFFB49DFF.toInt()))
                }
            },FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.LEFT).apply{
                leftMargin=dp(10);topMargin=dp(10)
            })
            if(percent in 1..99)thumb.addView(
                ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
                    max=1000
                    progress=percent*10
                    progressTintList=android.content.res.ColorStateList.valueOf(
                        VelarisDesign.color("progress",0xFFE50914.toInt()))
                    progressBackgroundTintList=android.content.res.ColorStateList.valueOf(0xAA888888.toInt())
                },FrameLayout.LayoutParams(-1,dp(4),Gravity.BOTTOM)
            )
            val card=LinearLayout(this).apply {
                tag="velaris_media_$id"
                orientation=LinearLayout.VERTICAL;isFocusable=true;isClickable=true
                clipChildren=false;clipToPadding=false
                setPadding(dp(3),dp(3),dp(3),dp(3))
                setOnClickListener{playNative(id,progressTicks,resumeFromLibrary=true,resumeAt=item.optJSONObject("UserData")?.optString("LastPlayedDate").orEmpty())}
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Aus Weiterschauen ausblenden?")
                        .setMessage("Der Jellyfin-Fortschritt von \"${item.optString("Name")}\" bleibt gespeichert.")
                        .setNegativeButton("Abbrechen",null)
                        .setPositiveButton("Ausblenden"){_,_->
                            val old=prefs.getStringSet("hidden_resume_$userId",emptySet<String>()).orEmpty()
                            prefs.edit().putStringSet("hidden_resume_$userId",old+id).apply()
                            showHome()
                        }.show()
                    true
                }
                applyCardFocus(this,thumb)
            }
            card.addView(thumb,LinearLayout.LayoutParams(dp(310),dp(174)))
            card.addView(TextView(this).apply{
                text=if(item.optString("Type")=="Episode")episodeTitle(item) else item.optString("Name");textSize=17f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                typeface=Typeface.DEFAULT_BOLD;setTextColor(Color.WHITE)
                setPadding(dp(4),dp(8),0,0)
                ellipsize=android.text.TextUtils.TruncateAt.END
            },LinearLayout.LayoutParams(dp(310),dp(34+textExtra(34))))
            val episode=item.optInt("IndexNumber",0)
            val season=item.optInt("ParentIndexNumber",0)
            val series=if(item.optString("Type")=="Episode")
                item.optString("SeriesName").takeIf(String::isNotBlank) else null
            val episodeCode=if(episode>0)"S$season:E$episode" else null
            val description=listOfNotNull(series,episodeCode).joinToString("   ·   ")
            if(description.isNotBlank())card.addView(TextView(this).apply{
                text=description;textSize=13f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;setTextColor(VelarisDesign.color("muted",0xFFD5D0E3.toInt()))
                setPadding(dp(4),0,0,0)
            },LinearLayout.LayoutParams(dp(310),dp(26+textExtra(26))))
            if(remaining!=null)card.addView(TextView(this).apply{
                text="Noch $remaining Min.";textSize=13f
                typeface=Typeface.DEFAULT_BOLD;setTextColor(VelarisDesign.color("focus",0xFFDCCFFF.toInt()))
                setPadding(dp(4),0,0,0)
            },LinearLayout.LayoutParams(dp(310),dp(25+textExtra(25))))
            preloadOnFocus(card,id,progressTicks)
        })
    }

    private fun homeRowKeys():List<Pair<String,String>> = listOf(
        "topTen" to "Top 10 für dich", "resume" to "Weiterschauen",
        "favorites" to "Meine Liste", "because" to "Weil du … gesehen hast",
        "latest" to "Kürzlich hinzugefügt", "recommended" to "Für dich",
        "movieNight" to "Für deinen Filmabend", "unwatched" to "Noch nicht angesehen",
        "upcoming" to "Demnächst", "popular" to "Heute beliebt",
        "hiddenGems" to "Verborgene Schätze", "short" to "Kurz und spannend",
        "action" to "Action", "comedy" to "Komödien",
        "scifi" to "Science-Fiction", "replay" to "Noch einmal ansehen"
    )

    private fun savedHomeOrder():List<String> {
        val available=homeRowKeys().map { it.first }
        val saved=prefs.getString("home_row_order_$userId","").orEmpty()
            .split(",").filter { it in available }.distinct()
        return saved+available.filterNot { it in saved }
    }

    private fun showHomeRowSettings(refresh:Boolean=false) {
        if(!refresh)rememberBack { showSettingsDialog() }
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(52),dp(30),dp(52),dp(65))
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
        }
        root.addView(TextView(this).apply {
            text="Startseite anpassen";textSize=34f
            typeface=Typeface.DEFAULT_BOLD;setTextColor(Color.WHITE)
        },params(-1,-2,10))
        root.addView(TextView(this).apply {
            text="OK blendet eine Reihe ein oder aus. Mit den Pfeilen änderst du die Reihenfolge."
            textSize=16f;setTextColor(Color.LTGRAY)
        },params(-1,-2,20))
        val hidden=prefs.getStringSet("hidden_home_rows_$userId",emptySet<String>()).orEmpty()
        savedHomeOrder().forEachIndexed { index,key ->
            val title=homeRowKeys().firstOrNull{it.first==key}?.second ?:key
            val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL }
            val enabled=key !in hidden
            row.addView(settingsCard(if(enabled)"✓" else "○",title,if(enabled)"Sichtbar" else "Ausgeblendet") {
                val latest=prefs.getStringSet("hidden_home_rows_$userId",emptySet<String>()).orEmpty()
                prefs.edit().putStringSet("hidden_home_rows_$userId",
                    if(key in latest)latest-key else latest+key).apply()
                showHomeRowSettings(true)
            },LinearLayout.LayoutParams(0,dp(76),1f))
            fun reorder(direction:Int) {
                val order=savedHomeOrder().toMutableList()
                val old=order.indexOf(key);val new=old+direction
                if(old>=0&&new in order.indices) {
                    java.util.Collections.swap(order,old,new)
                    prefs.edit().putString("home_row_order_$userId",order.joinToString(",")).apply()
                }
                showHomeRowSettings(true)
            }
            row.addView(glassArrow("up","Nach oben verschieben"){reorder(-1)},
                LinearLayout.LayoutParams(dp(65),dp(64)).apply { marginStart=dp(10) })
            row.addView(glassArrow("down","Nach unten verschieben"){reorder(1)},
                LinearLayout.LayoutParams(dp(65),dp(64)).apply { marginStart=dp(8) })
            root.addView(row,LinearLayout.LayoutParams(-1,dp(83)).apply{bottomMargin=dp(6)})
        }
        root.addView(actionButton("Standard wiederherstellen",false) {
            prefs.edit().remove("home_row_order_$userId").remove("hidden_home_rows_$userId").apply()
            showHomeRowSettings(true)
        },params(320,56,16))
        root.addView(actionButton("Zurück",false){showSettingsDialog()},params(160,55,12))
        showAppPage(ScrollView(this).apply {
            isVerticalScrollBarEnabled=false
            addView(root)
        })
        root.post { (root.getChildAt(2) as? LinearLayout)?.getChildAt(0)?.requestFocus() }
    }

    private fun showPosterQuickActions(item:JSONObject) {
        val id=item.optString("Id")
        if(id.isBlank())return
        val title=item.optString("Name","Titel")
        val year=item.optInt("ProductionYear",0)
        val genres=item.optJSONArray("Genres")
        val primaryGenre=genres?.optString(0).orEmpty()
        val runtime=item.optLong("RunTimeTicks",0L)/600_000_000L
        val details=listOfNotNull(
            year.takeIf{it>0}?.toString(),
            runtime.takeIf{it>0}?.let{"$it Min."},
            primaryGenre.takeIf{it.isNotBlank()},
            item.optDouble("CommunityRating",0.0).takeIf{it>0}?.let{"★ %.1f".format(it)}
        ).joinToString(" · ")
        val favorite=item.optJSONObject("UserData")?.optBoolean("IsFavorite",false)==true
        val user=item.optJSONObject("UserData")
        val options=mutableListOf<Pair<String,()->Unit>>()
        // A series or collection is not a playable media source.
        if(TvCatalogPaging.playable(item.optString("Type")))options.add("▶ Abspielen" to {
            playNative(id,user?.optLong("PlaybackPositionTicks",0L)?:0L,resumeFromLibrary=true,
                resumeAt=user?.optString("LastPlayedDate").orEmpty())
        })
        options.add((if(item.optString("Type")=="Series")"Folgen ansehen" else "ⓘ Mehr Infos") to {openMediaItem(item)})
        if(item.optString("Type")!="BoxSet")options.add((if(favorite)"Aus Meine Liste entfernen" else "Zu Meine Liste") to {
            setFavorite(id,!favorite){if(homeVisible)showHome()}
        })
        // AlertDialog shows either a message or a list, never both: a message
        // here hides every action. The details belong in the title.
        android.app.AlertDialog.Builder(this)
            .setTitle(if(details.isBlank())title else "$title\n$details")
            .setItems(options.map{it.first}.toTypedArray()){ _,which -> options[which].second() }
            .setNegativeButton("Schließen",null)
            .show()
    }

    private fun addRankedRow(title:String,data:List<JSONObject>) {
        if(data.isEmpty()) return
        homeRoot?.addView(sectionTitle(title))
        val valid=data.filter{it.optString("Id").isNotBlank()}.take(10)
        homeRoot?.addView(virtualMediaRail(valid,235,262,16,332,44) { index,item ->
            val cover=watchedPoster(item,160,234,"Primary",450)
            val wrap=FrameLayout(this).apply {
                isFocusable=true;isClickable=true
                clipChildren=false;clipToPadding=false
                setOnClickListener { openMediaItem(item) }
                setOnLongClickListener { showPosterQuickActions(item); true }
                applyCardFocus(this,cover)
                tag="velaris_media_${item.optString("Id")}"
            }
            wrap.addView(TextView(this).apply {
                text="${index+1}";maxLines=1
                // The number fills a fixed area, so it must not follow the font
                // scale. "10" needs narrower digits to stay left of the poster.
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,if(index>=9)88f else 137f)
                if(index>=9)letterSpacing=-0.12f
                includeFontPadding=false
                typeface=Typeface.create("sans-serif-black",Typeface.BOLD)
                setTextColor(VelarisDesign.color("onAccent",0xFF0B1017.toInt()))
                setShadowLayer(dp(3).toFloat(),0f,0f,VelarisDesign.color("focus",0xFFDCCFFF.toInt()))
                gravity=Gravity.BOTTOM or Gravity.LEFT
            },FrameLayout.LayoutParams(dp(148),dp(255),Gravity.BOTTOM or Gravity.LEFT))
            wrap.addView(cover,FrameLayout.LayoutParams(dp(160),dp(234),Gravity.TOP or Gravity.RIGHT).apply{marginEnd=dp(1)})
            wrap
        })
    }

    /** Category heading with the current brand accent; backgrounds stay near black. */
    private fun brandedHeading(title:String)=TextView(this).apply {
        text="VELARIS ${title.uppercase(java.util.Locale.ROOT)}"
        textSize=32f
        typeface=Typeface.DEFAULT_BOLD
        setTextColor(VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
        setPadding(0,0,0,dp(14))
        maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
    }

    private fun sectionTitle(label:String)=TextView(this).apply {
        text=label; setTextColor(VelarisDesign.color("accent",0xFF7C5CFC.toInt())); textSize=26f; typeface=Typeface.DEFAULT_BOLD
        setPadding(dp(52),dp(18),0,dp(12))
    }

    private fun applyCardFocus(v:View, poster:View?=null) {
        v.setOnFocusChangeListener { _,focused ->
            val target=poster ?: v
            val showPreview=prefs.getBoolean("ui_preview",true)
            if(poster is FrameLayout) {
                poster.foreground=if(focused)GradientDrawable().apply{
                    setColor(Color.TRANSPARENT)
                    cornerRadius=dp(10).toFloat()
                    setStroke(dp(3),VelarisDesign.color("focus",0xFFDCCFFF.toInt()))
                } else null
                val caption=poster.findViewWithTag<TextView>("velaris_poster_focus_caption")
                if(caption!=null) {
                    caption.animate().cancel()
                    if(focused && showPreview) {
                        caption.alpha=0f
                        caption.postDelayed({
                            if(v.hasFocus() && prefs.getBoolean("ui_preview",true)) {
                                caption.visibility=View.VISIBLE
                                caption.animate().alpha(1f).setDuration(150).start()
                            }
                        },450L)
                    } else {
                        caption.animate().alpha(0f).setDuration(115)
                            .withEndAction { if(!v.hasFocus())caption.visibility=View.GONE }
                            .start()
                    }
                }
                // Play bubble stays in the middle while changing only its tint.
                val bubble=poster.findViewWithTag<View>("velaris_continue_play")
                if(bubble!=null) {
                    bubble.background=GradientDrawable().apply{
                        setColor(if(focused)VelarisDesign.color("accent",0xFFD95B3E.toInt()) else 0xAA101016.toInt())
                        cornerRadius=dp(23).toFloat()
                        setStroke(dp(2),if(focused)VelarisDesign.color("focus",0xFFDCCFFF.toInt()) else Color.WHITE)
                    }
                }
            } else {
                v.background=GradientDrawable().apply {
                    setColor(if(focused)0x302E2E38 else Color.TRANSPARENT)
                    cornerRadius=dp(12).toFloat()
                    if(focused)setStroke(dp(2),VelarisDesign.color("focus",0xFFDCCFFF.toInt()))
                }
            }
            // UI-Pass 4: a matching 3.5% focus lift for TV and desktop Web.
            // Raise the focused card above adjacent cards; no size/layout jump.
            // Preserve D-pad navigation order; elevation alone draws the focused card above siblings.
            target.animate().cancel()
            target.animate()
                .scaleX(if(focused)1.052f else 1f)
                .scaleY(if(focused)1.052f else 1f)
                .translationZ(if(focused)dp(16).toFloat() else 0f)
                .setDuration(if(prefs.getBoolean("ui_animations",true)) { if(focused)180 else 140 } else 0).start()
        }
    }

    private fun addRow(title: String, data: List<JSONObject>) {
        if(data.isEmpty()) return
        homeRoot?.addView(sectionTitle(title))
        // UI-Pass 1: four FULL posters per normal home row on TV.
        // Use the window's dp width rather than an arbitrary fixed poster size.
        val screenWidthDp=resources.configuration.screenWidthDp
        val cardGap=16
        val cardWidth=TvLayoutPolicy.normalRailCardWidth(screenWidthDp).coerceAtLeast(80)
        val posterWidth=cardWidth-8
        val posterHeight=(posterWidth*3)/2
        val rowHeight=posterHeight+84+textExtra(33)
        val valid=data.filter{it.optString("Id").isNotBlank()}
        homeRoot?.addView(virtualMediaRail(valid,cardWidth,rowHeight,cardGap,rowHeight+48,26) { _,item ->
            val id=item.optString("Id")
            val cover=watchedPoster(item,posterWidth,posterHeight,"Primary",posterWidth*2)
            val card=LinearLayout(this).apply {
                tag="velaris_media_$id"
                orientation=LinearLayout.VERTICAL; isFocusable=true; isClickable=true
                clipChildren=false;clipToPadding=false
                setPadding(dp(4),dp(4),dp(4),dp(4))
                setOnClickListener { openMediaItem(item) }
                applyCardFocus(this,cover)
            }
            card.addView(cover,LinearLayout.LayoutParams(dp(posterWidth),dp(posterHeight)))
            card.setOnLongClickListener { showPosterQuickActions(item); true }
            val percent=playbackPercent(item)
            if(percent in 1..99)card.addView(ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
                max=1000;progress=percent*10
                progressTintList=android.content.res.ColorStateList.valueOf(
                    VelarisDesign.color("progress",0xFFE50914.toInt()))
                progressBackgroundTintList=android.content.res.ColorStateList.valueOf(
                    0xAA888888.toInt())
            },LinearLayout.LayoutParams(dp(posterWidth),dp(4)))
            card.addView(TextView(this).apply {
                text=item.optString("Name")
                textSize=15f
                typeface=Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                maxLines=1
                ellipsize=android.text.TextUtils.TruncateAt.END
                setPadding(dp(2),dp(9),dp(2),0)
            },LinearLayout.LayoutParams(dp(posterWidth),dp(33+textExtra(33))))
            card
        })
    }

    private fun addLibraryGrid(data:List<JSONObject>) {
        if(data.isEmpty()) return
        val host=homeRoot ?: return
        val container=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false
        }
        host.addView(container,LinearLayout.LayoutParams(-1,-2))
        val columns=TvLayoutPolicy.gridColumns(viewportWidth())
        val gridCardWidth=TvLayoutPolicy.gridCardWidth(viewportWidth())
        val gridPosterWidth=(gridCardWidth-16).coerceAtLeast(1)
        val gridPosterHeight=(gridPosterWidth*276/196).coerceAtLeast(1)
        val gridCardHeight=gridPosterHeight+50+textExtra(30)
        val pageSize=columns*20
        val pages=(data.size-1)/pageSize+1
        val requestedFocus=restoreMediaFocusId
        val targetIndex=data.indexOfFirst{it.optString("Id")==requestedFocus}
        var currentPage=if(targetIndex>=0)targetIndex/pageSize else 0
        if(targetIndex>=0)restoreMediaFocusId=""
        fun renderPage(page:Int, moveFocus:Boolean=false, targetId:String="") {
            currentPage=page.coerceIn(0,pages-1)
            container.removeAllViews()
            val first=currentPage*pageSize
            val end=(first+pageSize).coerceAtMost(data.size)
            fun navigation():LinearLayout=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                clipChildren=false;clipToPadding=false
                addView(TextView(this@MainActivity).apply {
                    text="${data.size} Titel · ${first+1}–$end · Seite ${currentPage+1}/$pages"
                    textSize=16f;setTextColor(Color.LTGRAY)
                },LinearLayout.LayoutParams(0,-2,1f))
                if(currentPage>0)addView(glassArrow("left","Vorherige Seite"){renderPage(currentPage-1,true)},LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginEnd=dp(12)})
                if(currentPage<pages-1)addView(glassArrow("right","Nächste Seite"){renderPage(currentPage+1,true)},LinearLayout.LayoutParams(dp(44),dp(44)))
            }
            container.addView(navigation(),LinearLayout.LayoutParams(-1,dp(70)))
            val grid=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false;setPadding(dp(16),dp(20),dp(16),dp(24)) }
            var firstSlot:TvVirtualSlot?=null
            var targetSlot:TvVirtualSlot?=null
            var firstId=""
            data.subList(first,end).chunked(columns).forEach { entries ->
                val entryIds=entries.map{it.optString("Id")}
                val slot=TvVirtualSlot(this,virtualViewport) {
                val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.START;clipChildren=false;clipToPadding=false }
                entries.forEach { item ->
                    val id=item.optString("Id")
                    if(id.isNotBlank()) {
                        val cover=watchedPoster(item,gridPosterWidth,gridPosterHeight,"Primary",460)
                        val card=LinearLayout(this).apply {
                            tag="velaris_media_$id"
                            orientation=LinearLayout.VERTICAL;isFocusable=true;isClickable=true
                            clipChildren=false;clipToPadding=false
                            setOnClickListener { openMediaItem(item) }
                            applyCardFocus(this,cover)
                        }
                        card.addView(cover,LinearLayout.LayoutParams(dp(gridPosterWidth),dp(gridPosterHeight)))
                        card.addView(TextView(this).apply { text=item.optString("Name");textSize=15f;setTextColor(Color.WHITE);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(dp(4),dp(7),dp(4),0) },LinearLayout.LayoutParams(dp(gridPosterWidth),dp(30+textExtra(30))))
                        row.addView(card,LinearLayout.LayoutParams(dp(gridCardWidth),dp(gridCardHeight)).apply { marginEnd=dp(16);bottomMargin=dp(18) })
                    }
                }
                row
                }
                if(firstSlot==null){firstSlot=slot;firstId=entryIds.firstOrNull().orEmpty()}
                if(targetId in entryIds && targetId.isNotBlank())targetSlot=slot
                grid.addView(slot,LinearLayout.LayoutParams(-1,dp(gridCardHeight+18)))
            }
            container.addView(grid,LinearLayout.LayoutParams(-1,-2))
            if(pages>1)container.addView(navigation(),LinearLayout.LayoutParams(-1,dp(70)))
            if(moveFocus || targetSlot!=null) {
                val focus=targetSlot ?: firstSlot
                val focusId=if(targetSlot!=null)targetId else firstId
                container.post { if(container.isAttachedToWindow && focusId.isNotBlank())focus?.focusMedia(focusId) }
            }
        }
        renderPage(currentPage,targetId=requestedFocus)
    }

    private fun showMediaFolderLibrary(title:String, type:String, refresh:Boolean=false) {
        activeSection=title;activeCollectionId=""
        if(!refresh)rememberBack { showHome() }
        val filterable=title=="Anime" || title=="Anime Filme"
        val selected=libraryGenres[genreKey(title)].orEmpty()
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(48),dp(28),dp(48),dp(28)); setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
        root.addView(brandedHeading(title))
        val filter=genreRail()
        if(filterable)root.addView(filter,LinearLayout.LayoutParams(-1,dp(62)))
        val loading=premiumLoadingScene()
        root.addView(loading,LinearLayout.LayoutParams(-1,-2))
        showAppPage(ScrollView(this).apply { addView(root) })
        val ticket=routeTicket()
        scopedWork {
            try {
                val views=items("/Users/$catalogUser/Views")
                val folderIds=libraryIds(views,title)
                val genres=if(filterable)folderIds.flatMap{loadGenres(type,it)}.distinct().sorted() else emptyList()
                val raw=sortCatalog(folderIds.flatMap{folderId->
                    catalogItems("/Users/$catalogUser/Items?ParentId=$folderId&Recursive=true&SortBy=SortName&SortOrder=Ascending&IncludeItemTypes=$type&Fields=PrimaryImageAspectRatio,Genres&EnableUserData=true"+genreSuffix(selected))
                })
                val data=if(title=="Animation" || title=="Cartoons")categorizedOnly(raw,views,title) else raw
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    if(!root.isAttachedToWindow)return@runOnUiThread
                    root.removeView(loading); homeRoot=root
                    if(filterable && folderIds.isNotEmpty())bindGenreRail(filter,title,selected,genres,refresh){showMediaFolderLibrary(title,type,true)}
                    if(folderIds.isEmpty()) {
                        val names=views.mapNotNull{it.optString("Name").takeIf(String::isNotBlank)}.joinToString(", ")
                        root.addView(TextView(this).apply { text="Die Jellyfin-Bibliothek „$title“ wurde nicht gefunden.${if(names.isNotBlank()) "\nGefunden: $names" else ""}"; textSize=18f; setTextColor(Color.LTGRAY); setPadding(0,dp(24),0,dp(24)) })
                    } else if(data.isEmpty()) root.addView(TextView(this).apply { text="In „$title“ wurden keine passenden Inhalte gefunden."; textSize=18f; setTextColor(Color.LTGRAY); setPadding(0,dp(24),0,dp(24)) })
                    else addLibraryGrid(data)
                }
            } catch(e:Exception){ runOnUiThread{if(isCurrent(ticket))libraryFailure(root,loading,title){showMediaFolderLibrary(title,type,true)}} }
        }
    }

    private fun showGenreLibrary(title:String, type:String) {
        activeSection=title;activeCollectionId=""
        rememberBack { showHome() }
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(48),dp(28),dp(48),dp(28)); setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
        root.addView(brandedHeading(title))
        val loading=premiumLoadingScene()
        root.addView(loading,LinearLayout.LayoutParams(-1,-2))
        showAppPage(ScrollView(this).apply { addView(root) })
        val ticket=routeTicket()
        scopedWork {
            try {
                val data=catalogItems("/Users/$catalogUser/Items?Recursive=true&Limit=100&SortBy=SortName&SortOrder=Ascending&IncludeItemTypes=$type&Genres=Anime&Fields=PrimaryImageAspectRatio")
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    root.removeView(loading); homeRoot=root
                    if(data.isEmpty()) root.addView(TextView(this).apply { text="Keine $title gefunden. Prüfe, ob deine Jellyfin-Titel das Genre „Anime“ verwenden."; textSize=18f; setTextColor(Color.LTGRAY); setPadding(0,dp(24),0,dp(24)) })
                    else addLibraryGrid(data)
                }
            } catch(e:Exception){ runOnUiThread{if(isCurrent(ticket))libraryFailure(root,loading,title){suppressHistory=true;try{showGenreLibrary(title,type)}finally{suppressHistory=false}}} }
        }
    }

    private fun openMediaItem(item:JSONObject) {
        val id=item.optString("Id")
        if(id.isBlank())return
        when(item.optString("Type")) {
            "BoxSet" -> showCollection(id)
            "Series" -> showSeries(id)
            else -> showDetails(id)
        }
    }

    private fun showCollection(collectionId:String) {
        activeSection="Sammlungen";activeCollectionId=collectionId
        rememberBack { showLibrary("Sammlungen","BoxSet") }
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(48),dp(34),dp(48),dp(55))
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
            clipChildren=false;clipToPadding=false
        }
        root.addView(TextView(this).apply {
            text="Sammlung wird geladen …";textSize=26f;setTextColor(Color.WHITE)
        })
        val spinner=premiumLoadingScene()
        root.addView(spinner,LinearLayout.LayoutParams(-1,-2))
        showAppPage(ScrollView(this).apply{
            isVerticalScrollBarEnabled=false;clipChildren=false;clipToPadding=false
            addView(root)
        })
        val ticket=routeTicket()
        scopedWork {
            try {
                val collection=request("/Users/$catalogUser/Items/$collectionId")
                // Jellyfin BoxSets expose their actual member movies as children.
                // Do not treat the BoxSet as a playable Movie.
                val children=catalogItems("/Users/$catalogUser/Items?ParentId=$collectionId&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=PremiereDate,SortName&SortOrder=Ascending&Limit=500&EnableUserData=true&Fields=Overview,PremiereDate,ProductionYear,PrimaryImageAspectRatio")
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    root.removeAllViews()
                    val collectionHero=FrameLayout(this).apply{
                        minimumHeight=dp(380)
                        setBackgroundColor(VelarisDesign.color("surface",0xFF15151B.toInt()))
                    }
                    val backdrop=ImageView(this).apply{
                        scaleType=ImageView.ScaleType.CENTER_CROP
                    }
                    collectionHero.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
                    loadImage(backdrop,collectionId,"Backdrop",1920)
                    addTvArtAmbient(collectionHero,collectionId)
                    addCinematicHeroShades(collectionHero)
                    val copy=LinearLayout(this).apply{
                        orientation=LinearLayout.VERTICAL
                        gravity=Gravity.BOTTOM
                        setPadding(dp(40),0,dp(45),dp(48))
                    }
                    copy.addView(heroEyebrow("VELARIS KOLLEKTION"))
                    copy.addView(TextView(this).apply{
                        text=collection.optString("Name","Sammlung")
                        textSize=49f;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                        typeface=Typeface.DEFAULT_BOLD;setTextColor(Color.WHITE)
                    })
                    val overview=collection.optString("Overview")
                    if(overview.isNotBlank())copy.addView(TextView(this).apply{
                        text=overview;setTextColor(VelarisDesign.color("muted",0xFFE6E3ED.toInt()));textSize=16f
                        maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(0,dp(10),0,0)
                    })
                    copy.addView(TextView(this).apply{
                        text="${children.size} Titel · Nach Erscheinungsjahr"
                        textSize=15f;setTextColor(Color.LTGRAY)
                        setPadding(0,dp(10),0,0)
                    })
                    collectionHero.addView(copy,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
                    root.addView(collectionHero,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(28)})
                    homeRoot=root
                    if(children.isEmpty())root.addView(TextView(this).apply {
                        text="Diese Sammlung enthält keine verfügbaren Filme oder Serien."
                        textSize=18f;setTextColor(Color.LTGRAY)
                    },params(-1,-2,28))
                    else addLibraryGrid(children)
                }
            } catch(e:Exception) {
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    root.removeView(spinner)
                    root.addView(TextView(this).apply{
                        text="Sammlung konnte nicht geladen werden: ${e.message ?: "Verbindungsfehler"}"
                        textSize=17f;setTextColor(Color.LTGRAY)
                    })
                }
            }
        }
    }

    private val libraryGenres=java.util.concurrent.ConcurrentHashMap<String,String>()
    private fun genreKey(title:String)="${requestAccount().scope}|$title"
    private fun genreSuffix(selected:String)=if(selected.isBlank()) "" else "&Genres="+java.net.URLEncoder.encode(selected,"UTF-8")
    private fun loadGenres(type:String,parent:String=""):List<String> = runCatching {
        val scope=if(parent.isBlank()) "" else "&ParentId=$parent"
        catalogItems("/Genres?UserId=$catalogUser&Recursive=true&IncludeItemTypes=$type&SortBy=SortName"+scope)
            .map { it.optString("Name") }.filter { it.isNotBlank() }.distinct().sorted()
    }.getOrDefault(emptyList())
    private fun glassBackground(active:Boolean,focused:Boolean,round:Boolean=false)=GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(
            if(active) (VelarisDesign.color("accent",0xFF7C5CFC.toInt()) and 0x00FFFFFF) or 0x66000000 else 0x36FFFFFF,
            0x0CFFFFFF, if(active) (VelarisDesign.color("accent",0xFF7C5CFC.toInt()) and 0x00FFFFFF) or 0x44000000 else 0x28B4B4D3
        )).apply {
        cornerRadius=dp(if(round) 100 else 28).toFloat()
        setStroke(dp(if(focused)2 else 1),if(focused)Color.WHITE else if(active)VelarisDesign.color("accent",0xFF7C5CFC.toInt()) else 0x40FFFFFF)
    }
    private fun glassArrow(direction:String,label:String,click:()->Unit)=object:View(this) {
        private val pen=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color=0xFFE1E1E7.toInt();style=android.graphics.Paint.Style.STROKE
            strokeWidth=dp(3).toFloat();strokeCap=android.graphics.Paint.Cap.ROUND;strokeJoin=android.graphics.Paint.Join.ROUND
        }
        override fun onDraw(canvas:android.graphics.Canvas) {
            super.onDraw(canvas)
            canvas.save();canvas.translate(width/2f,height/2f)
            canvas.rotate(when(direction){"left"->180f;"up"->270f;"down"->90f;else->0f})
            val p=android.graphics.Path().apply {moveTo(-dp(4).toFloat(),-dp(7).toFloat());lineTo(dp(4).toFloat(),0f);lineTo(-dp(4).toFloat(),dp(7).toFloat())}
            canvas.drawPath(p,pen);canvas.restore()
        }
    }.apply {
        contentDescription=label;isFocusable=true;isClickable=true
        background=glassBackground(false,false,true)
        setOnClickListener{click()}
        setOnFocusChangeListener{v,focused->v.background=glassBackground(false,focused,true);v.animate().scaleX(if(focused)1.05f else 1f).scaleY(if(focused)1.05f else 1f).setDuration(100).start()}
    }
    private fun virtualMediaRail(items:List<JSONObject>, cardWidth:Int, cardHeight:Int,
                                 gap:Int, rowHeight:Int, bottomPadding:Int,
                                 card:(Int,JSONObject)->View):TvVirtualSlot {
        val ids=items.map{it.optString("Id")}
        return TvVirtualSlot(this,virtualViewport) {
            LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                clipChildren=false;clipToPadding=false
                val rail=TvMediaRecycler(this@MainActivity,ids,dp(cardWidth),dp(cardHeight),dp(gap)) {
                    card(it,items[it])
                }.apply { setPadding(dp(52),dp(12),dp(56),dp(bottomPadding)) }
                val left=glassArrow("left","Vorherige Medien"){rail.smoothScrollBy(-rail.width*3/4,0)}
                val right=glassArrow("right","Weitere Medien"){rail.smoothScrollBy(rail.width*3/4,0)}
                addView(left,LinearLayout.LayoutParams(dp(40),dp(40)))
                addView(rail,LinearLayout.LayoutParams(0,-1,1f))
                addView(right,LinearLayout.LayoutParams(dp(40),dp(40)))
                fun update(){
                    val canLeft=rail.canScrollHorizontally(-1)
                    val canRight=rail.canScrollHorizontally(1)
                    left.alpha=if(canLeft)1f else .3f
                    right.alpha=if(canRight)1f else .3f
                    left.isClickable=canLeft;right.isClickable=canRight
                    left.isFocusable=canLeft || left.hasFocus();right.isFocusable=canRight || right.hasFocus()
                    rail.post { if(rail.isAttachedToWindow)virtualViewport.schedule() }
                }
                rail.addOnScrollListener(object:androidx.recyclerview.widget.RecyclerView.OnScrollListener(){
                    override fun onScrolled(recyclerView:androidx.recyclerview.widget.RecyclerView,dx:Int,dy:Int){update()}
                })
                rail.post { update() }
            }
        }.apply { layoutParams=LinearLayout.LayoutParams(-1,dp(rowHeight)) }
    }

    private fun virtualSlotIn(root:View):TvVirtualSlot? {
        if(root is TvVirtualSlot)return root
        if(root is android.view.ViewGroup)for(i in 0 until root.childCount)
            virtualSlotIn(root.getChildAt(i))?.let{return it}
        return null
    }

    private fun genreRail()=LinearLayout(this).apply {
        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;clipChildren=false;clipToPadding=false
    }
    /** Anchored, remote-focusable glass genre selector. */
    private fun bindGenreRail(rail:LinearLayout,title:String,selected:String,genres:List<String>,restoreFocus:Boolean,reload:()->Unit) {
        rail.removeAllViews()
        rail.setPadding(dp(6),dp(6),dp(6),dp(6))
        val anchor=Button(this).apply {
            text="Genre · ${selected.ifBlank{"Alle"}}  ▾"
            isAllCaps=false;textSize=15f;setSingleLine(true);includeFontPadding=false
        setAutoSizeTextTypeUniformWithConfiguration(11,15,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            minWidth=0;minimumWidth=0;setPadding(dp(18),0,dp(18),0)
            background=glassBackground(selected.isNotBlank(),false)
            setTextColor(Color.WHITE);stateListAnimator=null
            setOnFocusChangeListener { v,focused -> v.background=glassBackground(selected.isNotBlank(),focused) }
        }
        rail.addView(anchor,LinearLayout.LayoutParams(-2,dp(44)))
        anchor.setOnClickListener {
            val options=(listOf("")+(genres+listOf(selected)).filter{it.isNotBlank()}.distinct().sorted())
            val list=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL;setPadding(dp(8),dp(8),dp(8),dp(8))
            }
            val scroll=android.widget.ScrollView(this).apply {
                isVerticalScrollBarEnabled=true
                background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xF52A2540.toInt(),0xFA171624.toInt())).apply {
                    cornerRadius=dp(16).toFloat();setStroke(dp(1),0x66C5B7FF)
                }
                clipToOutline=true;addView(list)
            }
            val popup=android.widget.PopupWindow(scroll,dp(240),
                minOf(dp(360),resources.displayMetrics.heightPixels/2),true).apply {
                isOutsideTouchable=true
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                elevation=dp(12).toFloat()
            }
            var selectedButton:Button?=null
            options.forEach { genre ->
                val button=Button(this).apply {
                    text=genre.ifBlank{"Alle"};isAllCaps=false;textSize=15f
                    gravity=Gravity.CENTER_VERTICAL or Gravity.START
                    minWidth=0;minimumWidth=0;setPadding(dp(16),0,dp(12),0)
                    setTextColor(Color.WHITE);stateListAnimator=null
                    background=glassBackground(genre==selected,false)
                    setOnFocusChangeListener { v,focused -> v.background=glassBackground(genre==selected,focused) }
                    setOnClickListener {
                        popup.dismiss()
                        if(genre!=selected){libraryGenres[genreKey(title)]=genre;reload()}
                    }
                }
                list.addView(button,LinearLayout.LayoutParams(-1,dp(42)).apply{bottomMargin=dp(4)})
                if(genre==selected)selectedButton=button
            }
            popup.setOnDismissListener { if(anchor.isAttachedToWindow)anchor.requestFocus() }
            popup.showAsDropDown(anchor,0,dp(6))
            selectedButton?.let { button -> list.post { button.requestFocus();scroll.scrollTo(0,button.top-dp(8)) } }
        }
        if(restoreFocus)anchor.post { if(anchor.isAttachedToWindow)anchor.requestFocus() }
    }
    private fun libraryIds(views:List<JSONObject>,section:String):List<String> =
        views.filter{TvLibraryPolicy.matchesLibrary(section,it.optString("Name"))}
            .map{it.optString("Id")}.filter{it.isNotBlank()}.distinct()

    private fun sortCatalog(items:List<JSONObject>):List<JSONObject> =
        items.distinctBy{it.optString("Id")}.filter{it.optString("Id").isNotBlank()}
            .sortedBy{it.optString("SortName",it.optString("Name")).lowercase(java.util.Locale.ROOT)}

    // Cache dedicated library membership briefly. Titles without genre tags are
    // still classified by their Jellyfin library.
    private val categoryMembership=java.util.concurrent.ConcurrentHashMap<String,Pair<Long,Map<String,Set<String>>>>()
    private fun categoryIds(views:List<JSONObject>):Map<String,Set<String>> {
        val categories=listOf("Anime","Anime Filme","Cartoons","Animation")
        val folders=categories.associateWith { section ->
            views.filter { TvLibraryPolicy.matchesLibrary(section,it.optString("Name")) }
                .map { it.optString("Id") }.filter { it.isNotBlank() }.distinct().sorted()
        }
        val key="${requestAccount().scope}|$folders"
        val now=android.os.SystemClock.elapsedRealtime()
        categoryMembership[key]?.let { (time,ids) -> if(now-time<60_000L)return ids }
        val ids=folders.mapValues { (_,sectionFolders) ->
            sectionFolders.flatMap { folder ->
                catalogItems("/Users/$catalogUser/Items?ParentId=$folder&Recursive=true&IncludeItemTypes=Movie,Series")
                    .map { it.optString("Id") }.filter { it.isNotBlank() }
            }.toSet()
        }
        categoryMembership[key]=now to ids
        return ids
    }

    private fun categorizedOnly(data:List<JSONObject>,views:List<JSONObject>,section:String):List<JSONObject> {
        val memberships=categoryIds(views)
        return data.filter { item ->
            val genres=item.optJSONArray("Genres")
            val names=if(genres==null) emptyList() else (0 until genres.length()).map { genres.optString(it) }
            TvLibraryPolicy.belongsTo(section,item.optString("Id"),names,memberships)
        }
    }

    private val separatedSections=setOf("Serien","Filme","Cartoons","Animation")

    private fun showLibrary(title:String, type:String, refresh:Boolean=false) {
        activeSection=title;activeCollectionId=""
        if(!refresh)rememberBack { showHome() }
        val account=genreKey(title)
        val filterable=type=="Movie" || type=="Series"
        val selected=if(filterable) libraryGenres[account].orEmpty() else ""
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(48),dp(28),dp(48),dp(28)); setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
        root.addView(brandedHeading(title))
        val filter=genreRail()
        if(filterable) {
            root.addView(filter,LinearLayout.LayoutParams(-1,dp(62)))
        }
        val loading=premiumLoadingScene()
        root.addView(loading,LinearLayout.LayoutParams(-1,-2))
        showAppPage(ScrollView(this).apply { addView(root) })
        val ticket=routeTicket()
        scopedWork {
            try {
                val views=if(title in separatedSections)items("/Users/$catalogUser/Views") else emptyList()
                val parents=if(title in separatedSections)libraryIds(views,title).ifEmpty{listOf("")} else listOf("")
                val genres=if(filterable)parents.flatMap{loadGenres(type,it)}.distinct().sorted() else emptyList()
                val suffix=genreSuffix(selected)
                val raw=sortCatalog(parents.flatMap{parent->
                    val scope=if(parent.isBlank()) "" else "ParentId=$parent&"
                    catalogItems("/Users/$catalogUser/Items?${scope}Recursive=true&SortBy=SortName&SortOrder=Ascending&IncludeItemTypes=$type&Fields=PrimaryImageAspectRatio,Genres&EnableUserData=true"+suffix)
                })
                val data=if(title in separatedSections)categorizedOnly(raw,views,title) else raw
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    if(!root.isAttachedToWindow)return@runOnUiThread
                    root.removeView(loading)
                    homeRoot=root
                    if(filterable)bindGenreRail(filter,title,selected,genres,refresh){showLibrary(title,type,true)}
                    if(data.isEmpty()) root.addView(TextView(this).apply {
                        text="Keine passenden Titel vorhanden."
                        textSize=19f;setTextColor(Color.LTGRAY);setPadding(0,dp(28),0,dp(24))
                    }) else addLibraryGrid(data)
                }
            } catch(e:Exception){ runOnUiThread{
                if(isCurrent(ticket))libraryFailure(root,loading,title){showLibrary(title,type,true)}
            } }
        }
    }

    private fun showFavorites() {
        activeSection="Meine Liste";activeCollectionId=""
        rememberBack { showHome() }
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(48),dp(28),dp(48),dp(28)); setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
        root.addView(brandedHeading("Meine Liste"))
        val loading=premiumLoadingScene()
        root.addView(loading,LinearLayout.LayoutParams(-1,-2))
        showAppPage(ScrollView(this).apply { addView(root) })
        val ticket=routeTicket()
        scopedWork {
            try {
                val data=catalogItems("/Users/$catalogUser/Items?Recursive=true&Limit=100&SortBy=SortName&SortOrder=Ascending&Filters=IsFavorite&IncludeItemTypes=Movie,Series&Fields=PrimaryImageAspectRatio")
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    root.removeView(loading); homeRoot=root
                    if(data.isEmpty()) root.addView(TextView(this).apply { text="Deine Liste ist noch leer."; textSize=18f; setTextColor(Color.LTGRAY); setPadding(0,dp(24),0,dp(24)) })
                    else addLibraryGrid(data)
                    root.addView(button("Zurück") { showHome() },params(220,56,16))
                }
            } catch(e:Exception){ runOnUiThread{if(isCurrent(ticket))libraryFailure(root,loading,"Meine Liste"){suppressHistory=true;try{showFavorites()}finally{suppressHistory=false}}} }
        }
    }

    private fun showSearch() {
        searchMode="Alle"
        val fromSection=activeSection
        val fromCollection=activeCollectionId
        rememberBack {
            activeSection=fromSection;activeCollectionId=fromCollection
            when(fromSection) {
                "Start" -> showHome()
                "Anime","Anime Filme","Animation","Cartoons" -> showMediaFolderLibrary(fromSection,when(fromSection) {
                    "Anime" -> "Series"
                    "Anime Filme" -> "Movie"
                    else -> "Movie,Series"
                })
                "Sammlungen" -> if(fromCollection.isNotBlank())showCollection(fromCollection) else showLibrary(fromSection,"BoxSet")
                "Filme" -> showLibrary(fromSection,"Movie")
                "Serien" -> showLibrary(fromSection,"Series")
                else -> showHome()
            }
        }
        val root=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setPadding(dp(32),dp(22),dp(32),dp(22));setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))}
        val leftWidth=TvLayoutPolicy.searchLeftWidth(viewportWidth()-64)
        val left=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(6),0,dp(18),dp(16))}
        left.addView(TextView(this).apply{
            text=if(activeSection=="Start")"Suche" else "Suche in $activeSection"
            textSize=36f;setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD
        })
        val input=EditText(this).apply{
            hint="Titel suchen…";setSingleLine();styleTvInput(this)
            setOnEditorActionListener{_,_,_->val q=text.toString().trim();if(q.isNotBlank())search(q);true}
        }
        left.addView(input,LinearLayout.LayoutParams(-1,dp(64)).apply{topMargin=dp(24)})
        left.addView(actionButton("Suchen",true){val q=input.text.toString().trim();if(q.isNotBlank())search(q)},LinearLayout.LayoutParams(dp(180),dp(58)).apply{topMargin=dp(16)})
        val filters=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false}
        val filterColumns=TvLayoutPolicy.searchFilterColumns(leftWidth)
        listOf("Alle","Filme","Serien","Ungesehen").chunked(filterColumns).forEach{labels->
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;clipChildren=false}
            labels.forEach{label->
                val chip=navButton(label){
                    searchMode=label
                    val q=input.text.toString().trim()
                    if(q.isNotBlank())search(q) else toast("Zuerst einen Suchbegriff eingeben")
                }
                row.addView(chip,LinearLayout.LayoutParams(0,dp(50),1f).apply{marginEnd=dp(8)})
            }
            filters.addView(row,LinearLayout.LayoutParams(-1,dp(54)))
        }
        left.addView(filters,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(14)})
        val history=prefs.getString("search_history_$userId","").orEmpty().split("|").filter(String::isNotBlank).take(5)
        if(history.isNotEmpty()){
            left.addView(TextView(this).apply {
                text="ZULETZT GESUCHT"
                textSize=14f
                typeface=Typeface.DEFAULT_BOLD
                setTextColor(VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
            },params(-1,-2,18))
            history.forEach { previous ->
                left.addView(actionButton("⌕  $previous",false) {
                    input.setText(previous)
                    search(previous)
                },LinearLayout.LayoutParams(-1,dp(51)).apply{bottomMargin=dp(7)})
            }
        }
        root.addView(ScrollView(this).apply{isVerticalScrollBarEnabled=false;isFillViewport=true;clipChildren=false;addView(left)},
            LinearLayout.LayoutParams(dp(leftWidth),-1))
        val suggestions=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false
            setPadding(dp(8),dp(6),dp(14),dp(16))
        }
        val suggestionScroll=ScrollView(this).apply {
            isVerticalScrollBarEnabled=false;clipChildren=false;clipToPadding=false
            addView(suggestions)
        }
        root.addView(suggestionScroll,LinearLayout.LayoutParams(0,-1,1f))
        val handler=android.os.Handler(android.os.Looper.getMainLooper())
        var pending:Runnable?=null
        var generation=0
        val searchAccount=catalogSession()
        val searchUser=searchAccount.user
        val searchServer=searchAccount.server
        fun valid(g:Int,q:String)=!destroyed && root.isAttachedToWindow &&
            generation==g && input.text.toString().trim()==q &&
            catalogSession()==searchAccount &&
            activeSection==fromSection && activeCollectionId==fromCollection
        fun message(textValue:String) {
            suggestions.removeAllViews()
            suggestions.addView(TextView(this).apply {
                text=textValue;textSize=18f;setTextColor(Color.LTGRAY)
                setPadding(dp(12),dp(12),dp(12),dp(12))
            },LinearLayout.LayoutParams(-1,-2))
        }
        fun refreshSuggestions() {
            pending?.let{handler.removeCallbacks(it)}
            val g=++generation
            val q=input.text.toString().trim()
            if(q.length<3) {
                message("Gib mindestens 3 Zeichen ein, um Medienvorschläge zu sehen.")
                return
            }
            message("Vorschläge werden geladen …")
            val mode=searchMode
            val task=Runnable {
                if(valid(g,q))scopedWork {
                    try {
                        val raw=searchPaths(q,false,fromSection,fromCollection,mode,50).flatMap{items(it)}.distinctBy{it.optString("Id")}
                        val results=if(fromSection in separatedSections && fromCollection.isBlank())
                            categorizedOnly(raw,items("/Users/$searchUser/Views"),fromSection).take(12) else raw.take(12)
                        runOnUiThread {
                            if(!valid(g,q))return@runOnUiThread
                            suggestions.removeAllViews()
                            if(results.isEmpty()) {
                                message("Keine passenden Titel gefunden.")
                                return@runOnUiThread
                            }
                            suggestions.addView(TextView(this).apply {
                                text="VORSCHLÄGE · ${results.size}"
                                textSize=16f;typeface=Typeface.DEFAULT_BOLD
                                setTextColor(Color.WHITE)
                                setPadding(dp(8),dp(8),0,dp(12))
                            },LinearLayout.LayoutParams(-1,-2))
                            results.forEach { item ->
                                val id=item.optString("Id")
                                if(id.isNotBlank()) {
                                    val poster=watchedPoster(item,64,92,"Primary",160)
                                    val row=LinearLayout(this).apply {
                                        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                                        isFocusable=true;isClickable=true;clipChildren=false;clipToPadding=false
                                        setPadding(dp(8),dp(5),dp(8),dp(5))
                                        setOnClickListener {
                                            generation++
                                            val ime=getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                                            ime.hideSoftInputFromWindow(input.windowToken,0)
                                                    openMediaItem(item)
                                        }
                                        applyCardFocus(this,poster)
                                    }
                                    row.addView(poster,LinearLayout.LayoutParams(dp(64),dp(92)))
                                    val copy=LinearLayout(this).apply {
                                        orientation=LinearLayout.VERTICAL
                                        setPadding(dp(16),0,dp(8),0)
                                    }
                                    copy.addView(TextView(this).apply {
                                        text=item.optString("Name");textSize=19f;typeface=Typeface.DEFAULT_BOLD
                                        setTextColor(Color.WHITE);maxLines=2
                                        ellipsize=android.text.TextUtils.TruncateAt.END
                                    })
                                    copy.addView(TextView(this).apply {
                                        val year=item.optInt("ProductionYear",0)
                                        val kind=when(item.optString("Type")) {
                                            "Movie"->"Film";"Series"->"Serie";"BoxSet"->"Sammlung";else->"Medium"
                                        }
                                        text=if(year>0)"$kind · $year" else kind
                                        textSize=13f;setTextColor(Color.LTGRAY)
                                    })
                                    row.addView(copy,LinearLayout.LayoutParams(0,-2,1f))
                                    suggestions.addView(row,LinearLayout.LayoutParams(-1,dp(104)).apply{bottomMargin=dp(8)})
                                }
                            }
                            suggestionScroll.scrollTo(0,0)
                        }
                    } catch(e:Exception) {
                        runOnUiThread { if(valid(g,q))message("Vorschläge konnten nicht geladen werden. Die normale Suche bleibt verfügbar.") }
                    }
                }
            }
            pending=task
            handler.postDelayed(task,350L)
        }
        input.addTextChangedListener(object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { refreshSuggestions() }
            override fun afterTextChanged(s:android.text.Editable?) {}
        })
        root.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View) {}
            override fun onViewDetachedFromWindow(v:View) {
                generation++
                pending?.let{handler.removeCallbacks(it)}
            }
        })
        message("Gib mindestens 3 Zeichen ein, um Medienvorschläge zu sehen.")
        showAppPage(root);input.requestFocus()
    }

    // Suggestions and full search share exactly the same category and profile scope.
    private fun searchPaths(query:String, person:Boolean, scope:String, collectionId:String, mode:String, limit:Int):List<String> {
        val encoded=java.net.URLEncoder.encode(query,"UTF-8")
        val queryParts=mutableListOf("Recursive=true","Limit=$limit",
            if(person)"Person=$encoded" else "SearchTerm=$encoded",
            "Fields=PrimaryImageAspectRatio,ProductionYear,Genres","EnableUserData=true")
        var parents=listOf("")
        if(collectionId.isNotBlank()) {
            queryParts.add("ParentId=$collectionId")
            queryParts.add("IncludeItemTypes=Movie,Series")
        } else if(scope=="Sammlungen") {
            queryParts.add("IncludeItemTypes=BoxSet")
        } else if(scope=="Meine Liste") {
            queryParts.add("Filters=IsFavorite")
            queryParts.add("IncludeItemTypes=Movie,Series")
        } else if(scope=="Start") {
            queryParts.add("IncludeItemTypes="+when(mode) {
                "Filme" -> "Movie"
                "Serien" -> "Series"
                else -> "Movie,Series"
            })
            if(mode=="Ungesehen")queryParts.add("Filters=IsUnplayed")
        } else {
            parents=libraryIds(items("/Users/$catalogUser/Views"),scope)
            if(parents.isEmpty()) {
                if(scope=="Filme" || scope=="Serien")parents=listOf("") else return emptyList()
            }
            queryParts.add("IncludeItemTypes="+when(scope) {
                "Anime Filme","Filme" -> "Movie"
                "Anime","Serien" -> "Series"
                else -> "Movie,Series"
            })
        }
        if(scope in listOf("Filme","Serien","Anime","Anime Filme")) {
            val genre=libraryGenres[genreKey(scope)].orEmpty()
            if(genre.isNotBlank())queryParts.add("Genres="+java.net.URLEncoder.encode(genre,"UTF-8"))
        }
        if(mode=="Ungesehen" && scope!="Start")queryParts.add("IsPlayed=false")
        val mediaFilter=if(mode=="Filme")"Movie" else if(mode=="Serien")"Series" else ""
        if(mediaFilter.isNotBlank() && scope!="Start") {
            val current=queryParts.indexOfFirst{it.startsWith("IncludeItemTypes=")}
            if(current>=0){
                val types=queryParts[current].substringAfter('=').split(',')
                if(mediaFilter !in types)return emptyList()
                queryParts[current]="IncludeItemTypes=$mediaFilter"
            }
        }
        return parents.map{parent->"/Users/$catalogUser/Items?"+(queryParts+if(parent.isNotBlank())listOf("ParentId=$parent")else emptyList()).joinToString("&")}
    }

    private fun search(query:String, person:Boolean=false) {
        if(!person) {
            val current=prefs.getString("search_history_$userId","").orEmpty()
                .split("|").filter(String::isNotBlank)
            val trimmed=query.trim().replace("|"," ").replace("\n"," ")
            prefs.edit().putString("search_history_$userId",
                (listOf(trimmed)+current.filter{!it.equals(trimmed,true)}).take(5).joinToString("|")).apply()
        }
        rememberBack { showSearch() }
        val scope=activeSection
        val collectionId=activeCollectionId
        val mode=searchMode
        val ticket=pendingRoute("Suche")
        scopedWork {
            try {
                val raw=searchPaths(query,person,scope,collectionId,mode,150).flatMap{catalogItems(it)}.distinctBy{it.optString("Id")}
                val data=if(scope in separatedSections && collectionId.isBlank())
                    categorizedOnly(raw,items("/Users/$catalogUser/Views"),scope) else raw
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    val root=LinearLayout(this).apply {
                        orientation=LinearLayout.VERTICAL
                        setPadding(dp(48),dp(28),dp(48),dp(28))
                        setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
                    }
                    root.addView(TextView(this).apply {
                        text="Suchergebnisse in $scope für „$query“"
                        textSize=30f;setTextColor(Color.WHITE)
                    })
                    homeRoot=root
                    if(data.isEmpty()) root.addView(TextView(this).apply {
                        text="Keine passenden Titel gefunden."
                        textSize=18f;setTextColor(Color.LTGRAY)
                    },params(-1,-2,20))
                    else addLibraryGrid(data)
                    root.addView(button("Neue Suche") { showSearch() },params(220,56,16))
                    showAppPage(ScrollView(this).apply {
                        isVerticalScrollBarEnabled=false;addView(root)
                    })
                }
            } catch(e:Exception){runOnUiThread{failedRoute(ticket,"Suche"){suppressHistory=true;try{search(query,person)}finally{suppressHistory=false}}}}
        }
    }

    // Jellyfin may return a placeholder Name even when it knows the episode's
    // real EpisodeTitle or OriginalTitle. Do not invent unavailable metadata.
    private fun episodeTitle(item:JSONObject):String {
        val generic=Regex("""^(?:(?:folge|episode|ep\.?|teil|part)\s*#?\s*\d+|s\d{1,2}\s*e\d{1,3}|\d+)$""",RegexOption.IGNORE_CASE)
        val prefix=Regex("""^(?:(?:folge|episode|ep\.?)\s*\d+|s\d{1,2}\s*e\d{1,3}|\d+\s*[.):])\s*[-:–—]\s*""",RegexOption.IGNORE_CASE)
        val numbered=Regex("""^\d+\s*[.):]\s*""")
        val candidates=listOf("Name","EpisodeTitle","OriginalTitle").map{
            item.optString(it).trim().replace(Regex("""\s+""")," ")
        }.filter(String::isNotBlank)
        candidates.forEach { candidate ->
            val stripped=candidate.replace(prefix,"")
            if(stripped.isNotBlank() && !generic.matches(stripped))return stripped
            val withoutNumber=candidate.replace(numbered,"")
            if(withoutNumber.isNotBlank() && !generic.matches(withoutNumber))return withoutNumber
        }
        val num=item.optInt("IndexNumber",0)
        return if(num>0)"Folge $num" else candidates.firstOrNull().orEmpty().ifBlank{"Folge"}
    }

    private fun episodeHeading(item:JSONObject):String {
        val title=episodeTitle(item)
        if(Regex("""^(?:folge|episode)\s*\d+$""",RegexOption.IGNORE_CASE).matches(title))return title
        val num=item.optInt("IndexNumber",0)
        return if(num>0)"$num. $title" else title
    }

    /** Retain the actual browsing view so its page, filters and scroll positions
     * survive opening a detail page. Restore the focused poster with the D-pad. */
    private fun rememberDetailOrigin(id:String,series:Boolean) {
        if(visibleDetail==DetailRoute(id,series) || suppressHistory)return
        val host=findViewById<android.view.ViewGroup>(android.R.id.content)
        val screen=host.getChildAt(0) ?: return
        val previousRoot=homeRoot
        val previousSection=activeSection
        val previousCollection=activeCollectionId
        val previousHome=homeVisible
        val previousDetail=visibleDetail
        val focused=currentFocus
        var ancestor=focused
        while(ancestor!=null && ancestor.tag!="velaris_media_$id")ancestor=ancestor.parent as? View
        val target=ancestor ?: screen.findViewWithTag<View>("velaris_media_$id") ?: focused
        val scrollPositions=mutableListOf<Triple<View,Int,Int>>()
        var virtualOrigin:TvVirtualSlot?=null
        var parent=target?.parent as? View
        while(parent!=null) {
            if(parent is TvVirtualSlot)virtualOrigin=parent
            if(parent is ScrollView || parent is HorizontalScrollView)
                scrollPositions.add(Triple(parent,parent.scrollX,parent.scrollY))
            parent=parent.parent as? View
        }
        rememberBack {
            homeRoot=previousRoot
            activeSection=previousSection
            activeCollectionId=previousCollection
            homeVisible=previousHome
            visibleDetail=previousDetail
            installScreen(screen)
            screen.post {
                if(!screen.isAttachedToWindow)return@post
                scrollPositions.forEach { (view,x,y) -> view.scrollTo(x,y) }
                if(previousHome && (homeNeedsRefresh || previousRoot?.tag=="velaris_home_loading")) {
                    homeNeedsRefresh=false
                    restoreMediaFocusId=id
                    loadHome()
                } else if(virtualOrigin!=null) virtualOrigin?.focusMedia(id)
                else target?.requestFocus()
                virtualViewport.schedule()
            }
        }
    }

    private fun showSeries(seriesId:String,followPlayback:Boolean=false,playedItemHint:String?=null) {
        rememberDetailOrigin(seriesId,true)
        val ticket=pendingRoute("Serie wird geladen …")
        scopedWork {
            try {
                val series=request("/Users/$catalogUser/Items/$seriesId")
                val seasons=items("/Shows/$seriesId/Seasons?UserId=$catalogUser&Fields=PrimaryImageAspectRatio&EnableUserData=true")
                    .sortedBy{it.optInt("IndexNumber",Int.MAX_VALUE)}
                val allEpisodes=TvCatalogPaging.orderedEpisodes(catalogItems("/Shows/$seriesId/Episodes?UserId=$catalogUser&EnableUserData=true&Fields=Overview,OriginalTitle,RunTimeTicks"))
                val episodesBySeason=seasons.associate{season->
                    season.optString("Id") to TvCatalogPaging.episodesForSeason(allEpisodes,season)
                }
                val localHistory=TvPlaybackReporter.pendingPlayedAt(applicationContext,requestAccount(),allEpisodes.map{it.optString("Id")})
                val latestViewed=TvSeasonSelectionPolicy.viewedEpisode(seasons,episodesBySeason,playedItemHint)
                    ?: TvSeasonSelectionPolicy.mostRecent(seasons,episodesBySeason,localHistory)
                val finishedSeasons=seasons.associate { season ->
                    val episodes=episodesBySeason[season.optString("Id")]
                    season.optString("Id") to (episodes!=null && episodes.isNotEmpty() &&
                        episodes.all { it.optJSONObject("UserData")?.optBoolean("Played",false)==true })
                }
                val seriesComplete=seasons.isNotEmpty() && finishedSeasons.values.all { it }
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
                    val hero=FrameLayout(this).apply{minimumHeight=dp(TvLayoutPolicy.detailHeroMinHeight(resources.configuration.screenHeightDp,440))}
                    val bg=ImageView(this).apply{scaleType=ImageView.ScaleType.CENTER_CROP}; hero.addView(bg,FrameLayout.LayoutParams(-1,-1)); loadImage(bg,seriesId,"Backdrop",1920)
                    addTvArtAmbient(hero,seriesId)
                    addCinematicHeroShades(hero)
                    val info=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.BOTTOM;setPadding(dp(54),dp(28),dp(54),dp(36))}
                    info.addView(heroEyebrow("SERIE AUF VELARIS"))
                    info.addView(TextView(this).apply{
                        text=series.optString("Name");textSize=42f;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                        setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD
                    },LinearLayout.LayoutParams(heroCopyWidth(770,54),-2))
                    val seriesMeta=heroMediaMeta(series)
                    if(seriesMeta.isNotBlank())info.addView(TextView(this).apply{
                        text=seriesMeta;textSize=16f
                        setTextColor(VelarisDesign.color("muted",0xFFE6E3ED.toInt()));setPadding(0,dp(9),0,0)
                    })
                    val seriesGenres=heroGenres(series)
                    if(seriesGenres.isNotBlank())info.addView(TextView(this).apply{
                        text=seriesGenres;textSize=14f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                        setTextColor(VelarisDesign.color("muted",0xFFC5BFDB.toInt()));setPadding(0,dp(7),0,0)
                    })
                    if(seriesComplete)info.addView(TextView(this).apply {
                        text="✓ SERIE VOLLSTÄNDIG GESEHEN"
                        textSize=16f;typeface=Typeface.DEFAULT_BOLD
                        setTextColor(VelarisDesign.color("success",0xFF46D369.toInt()))
                        setPadding(0,dp(9),0,0)
                    })
                    if(series.optString("Overview").isNotBlank())
                        info.addView(TextView(this).apply{
                            text=series.optString("Overview");textSize=16f;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                            setTextColor(VelarisDesign.color("muted",0xFFE6E3ED.toInt()));setLineSpacing(dp(2).toFloat(),1.04f)
                            setPadding(0,dp(11),0,0)
                        },LinearLayout.LayoutParams(heroCopyWidth(740,54),-2))
                    val favorite=series.optJSONObject("UserData")?.optBoolean("IsFavorite",false)?:false
                    val acts=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setPadding(0,dp(16),0,0)}
                    acts.addView(actionButton(if(favorite)"✓  Meine Liste" else "+  Meine Liste",false){setFavorite(seriesId,!favorite){rememberDetailState(DetailRoute(seriesId,true));showSeries(seriesId)}},LinearLayout.LayoutParams(dp(220),dp(56)).apply{marginEnd=dp(10)})
                    val orderedEpisodes=allEpisodes
                    val regularEpisodes=orderedEpisodes.filter{it.optInt("ParentIndexNumber",0)>0}.ifEmpty{orderedEpisodes}
                    val followingIds=orderedEpisodes.zipWithNext().associate{(from,to)->from.optString("Id") to to.optString("Id")}
                    val nextUnwatched=regularEpisodes.firstOrNull{
                        (it.optJSONObject("UserData")?.optLong("PlaybackPositionTicks",0L)?:0L)>0L &&
                            it.optJSONObject("UserData")?.optBoolean("Played",false)!=true
                    } ?: regularEpisodes.firstOrNull{
                        it.optJSONObject("UserData")?.optBoolean("Played",false)!=true
                    }
                    if(nextUnwatched!=null) {
                        val target=nextUnwatched.optString("Id")
                        val position=nextUnwatched.optJSONObject("UserData")?.optLong("PlaybackPositionTicks",0L)?:0L
                        acts.addView(preloadOnFocus(actionButton(if(position>0)"▶  Fortsetzen" else "▶  Nächste Folge",true) {
                            playNative(target,position,resumeFromLibrary=true,resumeAt=nextUnwatched.optJSONObject("UserData")?.optString("LastPlayedDate").orEmpty())
                        },target,position).apply{tag="detail_play"},LinearLayout.LayoutParams(dp(225),dp(56)).apply{marginEnd=dp(10)})
                    }
                    acts.addView(actionButton("Zufällige Folge",false){playRandomEpisode(seriesId)},LinearLayout.LayoutParams(dp(200),dp(56)))
                    fitHeroActions(acts)
                    info.addView(acts,LinearLayout.LayoutParams(heroCopyWidth(700,54),-2))
                    hero.addView(info,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM)); root.addView(hero,LinearLayout.LayoutParams(-1,-2))
                    // Season selector stays on the series page. Open the last viewed season
                    // from this profile's episode history (or season one without history).
                    val selector=LinearLayout(this).apply {
                        orientation=LinearLayout.VERTICAL
                        setPadding(dp(54),dp(26),dp(54),dp(14))
                        clipChildren=false;clipToPadding=false
                    }
                    selector.addView(TextView(this).apply {
                        text="Episoden";textSize=31f;typeface=Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                    })
                    val chooser=LinearLayout(this).apply {
                        orientation=LinearLayout.VERTICAL
                        visibility=View.GONE
                        setPadding(0,dp(4),0,dp(6))
                    }
                    val episodeList=LinearLayout(this).apply{
                        orientation=LinearLayout.VERTICAL
                        setPadding(0,dp(14),0,dp(36))
                        clipChildren=false;clipToPadding=false
                    }
                    lateinit var seasonButton:Button
                    val seasonOptions=mutableListOf<Button>()
                    var selectedSeasonIndex=-1
                    val seasonControlWidth=minOf(292,(viewportWidth()-108).coerceAtLeast(1))
                    fun renderSeason(index:Int) {
                        val selected=seasons.getOrNull(index) ?: return
                        val seasonId=selected.optString("Id")
                        currentSeasonId=seasonId
                        selectedSeasonIndex=index
                        val episodes=episodesBySeason[seasonId]
                        seasonButton.text=(if(finishedSeasons[seasonId]==true)"✓  " else "")+
                            selected.optString("Name","Staffel ${index+1}")
                        seasonButton.contentDescription="${seasonButton.text} – ausgewählt, Staffeln anzeigen"
                        updateSeasonChoice(seasonButton,true)
                        seasonOptions.forEachIndexed{optionIndex,button->
                            updateSeasonChoice(button,optionIndex==index)
                            button.contentDescription=if(optionIndex==index)"${button.text} – ausgewählt" else button.text
                        }
                        chooser.visibility=View.GONE
                        seasonButton.nextFocusDownId=View.NO_ID
                        episodeList.removeAllViews()
                        if(finishedSeasons[seasonId]==true) episodeList.addView(TextView(this).apply{
                            text="✓ STAFFEL VOLLSTÄNDIG GESEHEN"
                            textSize=14f;typeface=Typeface.DEFAULT_BOLD
                            setTextColor(VelarisDesign.color("success",0xFF46D369.toInt()))
                        },params(-1,-2,10))
                        if(episodes==null) episodeList.addView(TextView(this).apply {
                            text="Folgen konnten nicht geladen werden."
                            textSize=16f;setTextColor(Color.LTGRAY)
                        },params(-1,-2,12))
                        else if(episodes.isEmpty()) episodeList.addView(TextView(this).apply {
                            text="Keine Episoden in dieser Staffel."
                            textSize=16f;setTextColor(Color.LTGRAY)
                        },params(-1,-2,12))
                        else episodes.forEachIndexed { i,ep ->
                            val eid=ep.optString("Id")
                            val ticks=ep.optJSONObject("UserData")?.optLong("PlaybackPositionTicks",0L)?:0L
                            val nextId=followingIds[eid].orEmpty()
                            val virtual=TvVirtualSlot(this,virtualViewport) {
                            val thumbWidth=minOf(290,(viewportWidth()*.30f).toInt())
                            val thumbHeight=thumbWidth*9/16
                            val cover=watchedPoster(ep,thumbWidth,thumbHeight,"Primary",640,landscape=true)
                            val card=LinearLayout(this).apply {
                                tag="velaris_media_$eid"
                                orientation=LinearLayout.HORIZONTAL
                                gravity=Gravity.CENTER_VERTICAL
                                isFocusable=true;isClickable=true
                                setPadding(dp(16),dp(14),dp(16),dp(14))
                                background=GradientDrawable().apply{setColor(VelarisDesign.color("surface",0xFF181720.toInt()));cornerRadius=dp(16).toFloat()}
                                setOnClickListener { startEpisode(eid,ticks,nextId,ep.optJSONObject("UserData")?.optString("LastPlayedDate").orEmpty()) }
                                applyCardFocus(this,cover)
                            }
                            card.addView(cover,LinearLayout.LayoutParams(dp(thumbWidth),dp(thumbHeight)))
                            val detail=LinearLayout(this).apply{
                                orientation=LinearLayout.VERTICAL
                                setPadding(dp(22),0,dp(12),0)
                            }
                            detail.addView(TextView(this).apply {
                                text=episodeHeading(ep)
                                textSize=20f;typeface=Typeface.DEFAULT_BOLD;setTextColor(Color.WHITE);maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                            })
                            if(watchedLabel(ep)!=null)detail.addView(TextView(this).apply {
                                text="✓ FOLGE GESEHEN";textSize=13f
                                setTextColor(VelarisDesign.color("success",0xFF46D369.toInt()))
                            },params(-1,-2,5))
                            val duration=ep.optLong("RunTimeTicks",0L)/600_000_000L
                            if(duration>0)detail.addView(TextView(this).apply {
                                text="$duration Min.";textSize=13f;setTextColor(Color.LTGRAY)
                            },params(-1,-2,5))
                            detail.addView(TextView(this).apply {
                                text=ep.optString("Overview");textSize=15f;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                                setTextColor(Color.LTGRAY)
                            },params(-1,-2,8))
                            card.addView(detail,LinearLayout.LayoutParams(0,-2,1f))
                            preloadOnFocus(card,eid,ticks)
                            }
                            virtual.tag="slot_velaris_media_$eid"
                            episodeList.addView(virtual,params(-1,(205*resources.configuration.fontScale.coerceAtLeast(1f)).toInt(),16))
                        }
                    }
                    seasonButton=seasonChoiceButton("Staffel wählen") {
                        if(chooser.visibility==View.VISIBLE) {
                            chooser.visibility=View.GONE
                            seasonButton.nextFocusDownId=View.NO_ID
                            seasonButton.requestFocus()
                            revealWhenFocused(seasonButton)
                        } else {
                            chooser.visibility=View.VISIBLE
                            val target=seasonOptions.getOrNull(selectedSeasonIndex) ?: seasonOptions.firstOrNull()
                            if(target!=null) {
                                seasonButton.nextFocusDownId=target.id
                                // The chosen option may be far below the fold. Allow the
                                // GONE -> VISIBLE layout to settle and scroll it into view
                                // before requesting focus. Retry only until focus is
                                // confirmed, never while a user navigates the open menu.
                                val focusTask=object:Runnable {
                                    private var attempts=0
                                    override fun run() {
                                        if(!chooser.isAttachedToWindow || chooser.visibility!=View.VISIBLE)return
                                        if(target.isShown && target.width>0 && target.height>0) {
                                            val inset=dp(8)
                                            target.requestRectangleOnScreen(android.graphics.Rect(-inset,-inset,target.width+inset,target.height+inset),true)
                                            if(!target.requestFocus())target.requestFocusFromTouch()
                                            if(target.hasFocus()) {
                                                revealWhenFocused(target)
                                                return
                                            }
                                        }
                                        if(++attempts<12)chooser.postDelayed(this,30L)
                                    }
                                }
                                chooser.postOnAnimation(focusTask)
                            }
                        }
                    }.apply {tag="season_selector";id=View.generateViewId()}
                    selector.addView(seasonButton,params(seasonControlWidth,58,20))
                    seasons.forEachIndexed { index,season ->
                        val id=season.optString("Id")
                        val label=(if(finishedSeasons[id]==true)"✓  " else "")+
                            season.optString("Name","Staffel ${index+1}")
                        val option=seasonChoiceButton(label){
                            renderSeason(index)
                            seasonButton.requestFocus()
                            revealWhenFocused(seasonButton)
                        }.apply {tag="season_option_$index";this.id=View.generateViewId()}
                        option.nextFocusUpId=seasonOptions.lastOrNull()?.id ?: seasonButton.id
                        seasonOptions.lastOrNull()?.nextFocusDownId=option.id
                        seasonOptions.add(option)
                        chooser.addView(option,params(seasonControlWidth,52,7))
                    }
                    selector.addView(chooser)
                    selector.addView(episodeList)
                    root.addView(selector)
                    if(seasons.isNotEmpty()) {
                        val restore=detailRestore?.takeIf{it.route==DetailRoute(seriesId,true)}
                        val chosen=TvSeasonSelectionPolicy.initialIndex(seasons,latestViewed,restore?.seasonId,followPlayback)
                        renderSeason(chosen)
                        // If autoplay crossed a season boundary, restore focus to the
                        // actual last played episode rather than a removed old card.
                        if(followPlayback && restore!=null && latestViewed!=null && latestViewed.seasonIndex==chosen &&
                            restore.seasonId!=currentSeasonId) {
                            detailRestore=restore.copy(seasonId=currentSeasonId,focusTag="velaris_media_${latestViewed.episodeId}")
                        }
                    } else {
                        currentSeasonId=""
                        seasonButton.isEnabled=false;seasonButton.isFocusable=false
                        episodeList.addView(TextView(this).apply{
                            text="Keine Staffeln gefunden.";textSize=16f;setTextColor(Color.LTGRAY)
                        },params(-1,-2,12))
                    }
                    val scroll=ScrollView(this).apply{isVerticalScrollBarEnabled=false;addView(root)}
                    showAppPage(scroll)
                    visibleDetail=DetailRoute(seriesId,true)
                    restoreDetailState(DetailRoute(seriesId,true),scroll)
                }
            } catch(e:Exception){ runOnUiThread{failedRoute(ticket,"Serie"){suppressHistory=true;try{showSeries(seriesId,followPlayback,playedItemHint)}finally{suppressHistory=false}}} }
        }
    }

    private fun showSeason(seriesId:String, seasonId:String) {
        rememberBack { showSeries(seriesId) }
        val ticket=pendingRoute("Episoden wird geladen …")
        scopedWork {
            try {
                val episodes=TvCatalogPaging.orderedEpisodes(catalogItems("/Shows/$seriesId/Episodes?UserId=$catalogUser&SeasonId=$seasonId&Fields=Overview,OriginalTitle,PrimaryImageAspectRatio,RunTimeTicks&EnableUserData=true"))
                val seasonComplete=episodes.isNotEmpty() && episodes.all{it.optJSONObject("UserData")?.optBoolean("Played",false)==true}
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(48),dp(28),dp(48),dp(28)); setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
                    root.addView(TextView(this).apply { text="Episoden"; textSize=32f; setTextColor(Color.WHITE) })
                    if(seasonComplete)root.addView(TextView(this).apply {
                        text="✓ STAFFEL VOLLSTÄNDIG GESEHEN"
                        textSize=16f;typeface=Typeface.DEFAULT_BOLD
                        setTextColor(VelarisDesign.color("success",0xFF46D369.toInt()))
                    },params(-1,-2,9))
                    episodes.forEachIndexed { index,ep ->
                        val eid=ep.optString("Id")
                        val ticks=ep.optJSONObject("UserData")?.optLong("PlaybackPositionTicks",0L) ?: 0L
                        val number=ep.optInt("IndexNumber",0)
                        val name=episodeHeading(ep)
                        val nextId=episodes.getOrNull(index+1)?.optString("Id").orEmpty()
                        val virtual=TvVirtualSlot(this,virtualViewport) {
                        val card=LinearLayout(this).apply { tag="velaris_media_$eid"; orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL; isFocusable=true; isClickable=true; setPadding(dp(8),dp(8),dp(8),dp(8)); setOnClickListener { startEpisode(eid,ticks,nextId,ep.optJSONObject("UserData")?.optString("LastPlayedDate").orEmpty()) }; applyCardFocus(this) }
                        card.addView(watchedPoster(ep,250,140,"Primary",500,landscape=true),
                            LinearLayout.LayoutParams(dp(250),dp(140)))
                        val info=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),0,0,0) }
                        info.addView(TextView(this).apply {
                            text=name
                            textSize=20f;setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                        })
                        if(watchedLabel(ep)!=null)info.addView(TextView(this).apply{
                            text="✓ FOLGE GESEHEN";textSize=12f;typeface=Typeface.DEFAULT_BOLD
                            setTextColor(VelarisDesign.color("success",0xFF46D369.toInt()))
                        },params(-1,-2,4))
                        val runtime=ep.optLong("RunTimeTicks",0L)/600_000_000L
                        if(runtime>0) info.addView(TextView(this).apply { text="$runtime Min."; textSize=13f; setTextColor(Color.GRAY) },params(-1,-2,3))
                        info.addView(TextView(this).apply { text=ep.optString("Overview"); textSize=14f; setTextColor(Color.LTGRAY); maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END },params(-1,-2,5))
                        card.addView(info,LinearLayout.LayoutParams(0,-2,1f))
                        preloadOnFocus(card,eid,ticks)
                        }
                        root.addView(virtual,params(-1,(174*resources.configuration.fontScale.coerceAtLeast(1f)).toInt(),8))
                    }
                    root.addView(button("Zurück zur Serie") { showSeries(seriesId) },params(260,56,18))
                    showAppPage(ScrollView(this).apply { addView(root) })
                }
            } catch(e:Exception){ runOnUiThread{failedRoute(ticket,"Episoden"){suppressHistory=true;try{showSeason(seriesId,seasonId)}finally{suppressHistory=false}}} }
        }
    }

    private fun startEpisode(id:String,ticks:Long,nextId:String="",resumeAt:String="")=playNative(id,ticks,nextId,resumeFromLibrary=true,resumeAt=resumeAt)

    private fun showDetails(id:String) {
        rememberDetailOrigin(id,false)
        val ticket=pendingRoute("Details wird geladen …")
        scopedWork {
            try {
                val x=request("/Users/$catalogUser/Items/$id")
                val similar=runCatching { items("/Items/$id/Similar?UserId=$catalogUser&Limit=16&Fields=PrimaryImageAspectRatio") }.getOrDefault(emptyList())
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    val outer=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
                    val hero=FrameLayout(this).apply{minimumHeight=dp(TvLayoutPolicy.detailHeroMinHeight(resources.configuration.screenHeightDp,415))}
                    val bg=ImageView(this).apply{scaleType=ImageView.ScaleType.CENTER_CROP}; hero.addView(bg,FrameLayout.LayoutParams(-1,-1)); loadImage(bg,id,"Backdrop",1600)
                    addCinematicHeroShades(hero)
                    val info=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.BOTTOM;setPadding(dp(54),dp(26),dp(54),dp(36))}
                    info.addView(heroEyebrow(when(x.optString("Type")){
                        "Series"->"SERIE AUF VELARIS";"Episode"->"EPISODE AUF VELARIS"
                        else->"FILM AUF VELARIS"
                    }))
                    info.addView(TextView(this).apply{
                        text=if(x.optString("Type")=="Episode")episodeTitle(x) else x.optString("Name")
                        textSize=40f;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                        setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD
                    },LinearLayout.LayoutParams(heroCopyWidth(790,54),-2))
                    val meta=heroMediaMeta(x)
                    if(meta.isNotBlank())info.addView(TextView(this).apply{
                        text=meta;textSize=16f;setTextColor(VelarisDesign.color("muted",0xFFE6E3ED.toInt()))
                        setPadding(0,dp(10),0,0)
                    })
                    val streams=x.optJSONArray("MediaSources")?.optJSONObject(0)?.optJSONArray("MediaStreams")
                    var video:JSONObject?=null
                    var audio:JSONObject?=null
                    var subtitles=false
                    if(streams!=null) for(index in 0 until streams.length()){
                        val stream=streams.optJSONObject(index)?:continue
                        when(stream.optString("Type")) {
                            "Video" -> if(video==null)video=stream
                            "Audio" -> if(audio==null)audio=stream
                            "Subtitle" -> subtitles=true
                        }
                    }
                    val picture=video
                    val sound=audio
                    val badges=listOfNotNull(
                        when {
                            (picture?.optInt("Width")?:0)>=3800 -> "4K"
                            (picture?.optInt("Height")?:0)>=1080 -> "Full HD"
                            (picture?.optInt("Height")?:0)>=720 -> "HD"
                            else -> null
                        },
                        when {
                            picture?.optString("VideoRangeType").orEmpty().contains("dolbyvision",true) -> "Dolby Vision"
                            picture?.optString("VideoRange").orEmpty().let{it.isNotBlank()&&!it.equals("SDR",true)} -> "HDR"
                            else -> null
                        },
                        if((sound?.optInt("Channels")?:0)>=6) "5.1 Audio" else null,
                        if(subtitles)"Untertitel" else null
                    )
                    if(badges.isNotEmpty()) info.addView(TextView(this).apply {
                        text=badges.joinToString("    ·    ")
                        textSize=13f
                        typeface=Typeface.DEFAULT_BOLD
                        setTextColor(VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
                    },params(-1,-2,10))
                    val detailGenres=heroGenres(x)
                    if(detailGenres.isNotBlank())info.addView(TextView(this).apply{
                        text=detailGenres;textSize=14f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                        setTextColor(VelarisDesign.color("muted",0xFFC5BFDB.toInt()));setPadding(0,dp(7),0,0)
                    })
                    watchedLabel(x)?.let { label ->
                        info.addView(TextView(this).apply {
                            text=label;typeface=Typeface.DEFAULT_BOLD;textSize=16f
                            setTextColor(VelarisDesign.color("success",0xFF46D369.toInt()))
                        },params(-1,-2,9))
                    }
                    if(x.optString("Overview").isNotBlank())
                        info.addView(TextView(this).apply{
                            text=x.optString("Overview");textSize=16f;maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END
                            setTextColor(VelarisDesign.color("muted",0xFFE6E3ED.toInt()));setLineSpacing(dp(2).toFloat(),1.06f)
                            setPadding(0,dp(12),0,0)
                        },LinearLayout.LayoutParams(heroCopyWidth(750,54),-2))
                    val ud=x.optJSONObject("UserData"); val ticks=ud?.optLong("PlaybackPositionTicks",0L)?:0L; val fav=ud?.optBoolean("IsFavorite",false)?:false
                    val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setPadding(0,dp(20),0,0)}
                    val playable=TvCatalogPaging.playable(x.optString("Type"))
                    val playAction=actionButton(if(!playable)"Details öffnen" else if(ticks>0)"▶  Fortsetzen" else "▶  Abspielen",true){
                        if(playable)playNative(id,ticks,resumeFromLibrary=true,resumeAt=ud?.optString("LastPlayedDate").orEmpty())
                        else if(x.optString("Type")=="Series")showSeries(id)
                        else if(x.optString("Type")=="BoxSet")showCollection(id)
                    }
                    playAction.tag="detail_play"
                    if(playable)preloadOnFocus(playAction,id,ticks)
                    actions.addView(playAction,LinearLayout.LayoutParams(dp(220),dp(58)).apply{marginEnd=dp(12)})
                    actions.addView(actionButton(if(fav)"✓  Meine Liste" else "+  Meine Liste",false){setFavorite(id,!fav){rememberDetailState(DetailRoute(id,false));showDetails(id)}},LinearLayout.LayoutParams(dp(220),dp(58)).apply{marginEnd=dp(12)})
                    if(x.optString("Type")=="Series") actions.addView(actionButton("Zufällige Folge",false){playRandomEpisode(id)},LinearLayout.LayoutParams(dp(210),dp(58)))
                    fitHeroActions(actions)
                    info.addView(actions,LinearLayout.LayoutParams(heroCopyWidth(700,54),-2))
                    hero.addView(info,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM)); outer.addView(hero,LinearLayout.LayoutParams(-1,-2))
                    val people=x.optJSONArray("People")
                    if(people!=null && people.length()>0) {
                        outer.addView(sectionTitle("Cast & Crew"))
                        val peopleRow=LinearLayout(this).apply {
                            orientation=LinearLayout.HORIZONTAL
                            setPadding(dp(52),dp(8),dp(52),dp(20))
                        }
                        for(index in 0 until minOf(12,people.length())){
                            val person=people.optJSONObject(index)?:continue
                            val name=person.optString("Name")
                            if(name.isBlank())continue
                            peopleRow.addView(actionButton(name,false) {
                                activeSection="Start"
                                activeCollectionId=""
                                search(name,true)
                            },LinearLayout.LayoutParams(dp(190),dp(57)).apply { marginEnd=dp(12) })
                        }
                        outer.addView(HorizontalScrollView(this).apply {
                            isHorizontalScrollBarEnabled=false
                            addView(peopleRow)
                        })
                    }
                    homeRoot=outer
                    addRow("Ähnliche Titel",similar)
                    val scroll=ScrollView(this).apply{isVerticalScrollBarEnabled=false;addView(outer)}
                    showAppPage(scroll)
                    visibleDetail=DetailRoute(id,false)
                    restoreDetailState(DetailRoute(id,false),scroll)
                }
            } catch(e:Exception){ runOnUiThread{failedRoute(ticket,"Details"){suppressHistory=true;try{showDetails(id)}finally{suppressHistory=false}}} }
        }
    }

    private fun showSimilar(id:String) {
        rememberBack { showDetails(id) }
        val ticket=pendingRoute("Ähnliche Titel wird geladen …")
        scopedWork {
            try {
                val data=items("/Items/$id/Similar?UserId=$catalogUser&Limit=20&Fields=PrimaryImageAspectRatio")
                runOnUiThread {
                    if(!isCurrent(ticket))return@runOnUiThread
                    val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(48),dp(28),dp(48),dp(28)); setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt())) }
                    root.addView(TextView(this).apply { text="Ähnliche Titel"; textSize=32f; setTextColor(Color.WHITE) })
                    homeRoot=root; addRow("Das könnte dir gefallen",data)
                    root.addView(button("Zurück") { showDetails(id) },params(220,56,18))
                    showAppPage(ScrollView(this).apply { addView(root) })
                }
            } catch(e:Exception){runOnUiThread{failedRoute(ticket,"Ähnliche Titel"){suppressHistory=true;try{showSimilar(id)}finally{suppressHistory=false}}}}
        }
    }

    private fun playRandomEpisode(seriesId:String) {
        val ticket=routeTicket()
        scopedWork {
            try {
                val data=items("/Users/$catalogUser/Items?Recursive=true&ParentId=$seriesId&IncludeItemTypes=Episode&SortBy=Random&Limit=20").filter{!it.optBoolean("IsMissing",false) && it.optString("Id").isNotBlank()}
                val ep=if(data.isEmpty()) null else data[java.util.concurrent.ThreadLocalRandom.current().nextInt(data.size)]
                runOnUiThread { if(!isCurrent(ticket))return@runOnUiThread; if(ep==null) toast("Keine Episode gefunden") else playNative(ep.optString("Id"),0L) }
            } catch(e:Exception) { runOnUiThread { if(!isCurrent(ticket))return@runOnUiThread; toast("Zufällige Folge konnte nicht gestartet werden") } }
        }
    }

    // Profiles are Jellyfin accounts, not independent local display names.
    // Legacy local-only profiles are intentionally migrated to the one authenticated
    // account; there is no valid Jellyfin token for the other legacy aliases.
    private fun readProfiles():org.json.JSONArray {
        val stored=prefs.getString("velaris_profiles","").orEmpty()
        val existing=runCatching{org.json.JSONArray(stored)}.getOrDefault(org.json.JSONArray())
        if(existing.length()>0 && (0 until existing.length()).all { i ->
            val p=existing.optJSONObject(i)
            p!=null && p.optString("userId").isNotBlank() && p.optString("token").isNotBlank()
        }) return existing
        if(server.isBlank() || userId.isBlank() || token.isBlank()) return org.json.JSONArray()
        val oldAvatar=prefs.getInt("active_profile_avatar",0)
        val avatar=if(stored.isBlank()) 0 else when(oldAvatar){0->2;1->3;else->oldAvatar.coerceIn(0,3)}
        val migrated=org.json.JSONArray().put(JSONObject()
            .put("id","$server:$userId")
            .put("server",server).put("userId",userId).put("token",token)
            .put("name",prefs.getString("active_profile_name","Jellyfin") ?: "Jellyfin")
            .put("avatar",avatar))
        prefs.edit().putString("velaris_profiles",migrated.toString()).apply()
        return migrated
    }

    private fun saveJellyfinProfile(serverUrl:String, id:String, accessToken:String, name:String, avatar:Int):Boolean {
        val profiles=readProfiles()
        val key="$serverUrl:$id"
        val existing=(0 until profiles.length()).firstOrNull{profiles.optJSONObject(it)?.optString("id")==key}
        if(existing==null && profiles.length()>=VelarisDesign.maxProfiles()) return false
        val account=JSONObject().put("id",key).put("server",serverUrl).put("userId",id)
            .put("token",accessToken).put("name",name).put("avatar",avatar.coerceIn(0,3))
        if(existing!=null) {
            val old=profiles.optJSONObject(existing)
            if(old!=null)account.put("avatar",old.optInt("avatar",avatar).coerceIn(0,3))
            profiles.put(existing,account)
        } else profiles.put(account)
        prefs.edit().putString("velaris_profiles",profiles.toString()).apply()
        return true
    }

    private fun activateJellyfinProfile(profile:JSONObject) {
        val nextServer=profile.optString("server")
        val nextUser=profile.optString("userId")
        val nextToken=profile.optString("token")
        if(nextServer.isBlank() || nextUser.isBlank() || nextToken.isBlank()) {
            toast("Bitte dieses Jellyfin-Profil erneut anmelden")
            return
        }
        homeCache.clear()
        backStack.clear()
        restoreMediaFocusId=""
        detailRestore=null
        currentSeasonId=""
        categoryMembership.clear()
        preloadFocus?.let{TvPlaybackPreloader.invalidate(it)}
        preloadFocus=null
        server=nextServer;userId=nextUser;token=nextToken
        prefs.edit().putString("server_url",server).putString("user_id",userId)
            .putString("access_token",token)
            .putString("active_profile_name",profile.optString("name","Jellyfin"))
            .putInt("active_profile_avatar",profile.optInt("avatar",0)).apply()
        showHome()
    }

    private fun avatarFrame(index:Int,description:String):FrameLayout {
        return FrameLayout(this).apply {
            clipChildren=false;clipToPadding=false
            addView(avatarFace(index,description),FrameLayout.LayoutParams(-1,-1).apply {
                setMargins(dp(4),dp(4),dp(4),dp(4))
            })
        }
    }

    private fun highlightAvatar(frame:View,focused:Boolean,selected:Boolean=false) {
        frame.background=GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius=dp(20).toFloat()
            if(focused)setStroke(dp(2),VelarisDesign.color("focus",0xFFDCCFFF.toInt()))
            else if(selected)setStroke(dp(2),VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
        }
        frame.animate().scaleX(if(focused)1.025f else 1f).scaleY(if(focused)1.025f else 1f)
            .setDuration(120).start()
    }

    // Cinematic, non-interactive hero slideshow on the right of the profile picker.
    // It never starts playback; all focus remains in the profile column.
    private fun loadProfileHeroCarousel(screen:FrameLayout,hero:FrameLayout) {
        val requestedServer=server
        val requestedUser=userId
        if(requestedServer.isBlank()||requestedUser.isBlank()||token.isBlank())return
        scopedWork {
            val candidates=runCatching {
                items("/Users/$requestedUser/Items?Recursive=true&IncludeItemTypes=Movie,Series" +
                    "&SortBy=DateCreated&SortOrder=Descending&Limit=75" +
                    "&Fields=Overview,ProductionYear,BackdropImageTags")
                    .filter { item ->
                        item.optString("Id").isNotBlank() &&
                            (item.optJSONArray("BackdropImageTags")?.length()?:0)>0
                    }
                    .distinctBy{it.optString("Id")}.shuffled().take(7)
            }.getOrDefault(emptyList())
            if(candidates.isEmpty())return@scopedWork
            runOnUiThread {
                if(!screen.isAttachedToWindow||destroyed ||
                    requestedServer!=server||requestedUser!=userId)return@runOnUiThread
                fun render(index:Int) {
                    if(!screen.isAttachedToWindow || destroyed ||
                        requestedServer!=server||requestedUser!=userId)return
                    val item=candidates[index%candidates.size]
                    hero.animate().cancel()
                    hero.animate().alpha(0f).setDuration(240).withEndAction {
                        if(!screen.isAttachedToWindow || destroyed)return@withEndAction
                        hero.removeAllViews()
                        val backdrop=ImageView(this).apply {
                            scaleType=ImageView.ScaleType.CENTER_CROP
                            isFocusable=false
                            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }
                        hero.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
                        loadImage(backdrop,item.optString("Id"),"Backdrop",1600)
                        hero.addView(View(this).apply {
                            background=GradientDrawable(
                                GradientDrawable.Orientation.LEFT_RIGHT,
                                intArrayOf(VelarisDesign.alpha("background",0xD8),VelarisDesign.alpha("background",0x48),VelarisDesign.alpha("background",0x18)))
                        },FrameLayout.LayoutParams(-1,-1))
                        hero.addView(View(this).apply {
                            background=GradientDrawable(
                                GradientDrawable.Orientation.TOP_BOTTOM,
                                intArrayOf(VelarisDesign.alpha("background",0x08),VelarisDesign.alpha("background",0x08),VelarisDesign.alpha("background",0xE8)))
                        },FrameLayout.LayoutParams(-1,-1))
                        val info=LinearLayout(this).apply {
                            orientation=LinearLayout.VERTICAL
                            gravity=Gravity.BOTTOM
                            setPadding(dp(52),0,dp(64),dp(66))
                        }
                        info.addView(TextView(this).apply {
                            text="JETZT AUF VELARIS"
                            textSize=13f;letterSpacing=0.15f
                            typeface=Typeface.DEFAULT_BOLD
                            setTextColor(VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
                        },params(-1,-2,8))
                        info.addView(TextView(this).apply {
                            text=item.optString("Name")
                            textSize=39f;typeface=Typeface.DEFAULT_BOLD
                            setTextColor(Color.WHITE);maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                        },params(-1,-2,9))
                        val year=item.optInt("ProductionYear",0)
                        if(year>0)info.addView(TextView(this).apply {
                            text=year.toString();textSize=15f
                            setTextColor(0xFFE3E3E9.toInt())
                        },params(-1,-2,8))
                        val overview=item.optString("Overview")
                            .replace(Regex("<[^>]+>")," ").trim()
                        if(overview.isNotBlank())info.addView(TextView(this).apply {
                            text=overview;textSize=16f;maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END
                            setTextColor(0xFFE2E2E7.toInt())
                        },params(-1,-2,20))
                        info.addView(TextView(this).apply {
                            text=candidates.indices.joinToString("  ") {
                                if(it==index%candidates.size)"●" else "○"
                            }
                            textSize=18f;setTextColor(Color.WHITE)
                        })
                        hero.addView(info,FrameLayout.LayoutParams(-1,-1))
                        hero.animate().alpha(1f).setDuration(550).start()
                    }.start()
                }
                render(0)
                if(candidates.size>1) {
                    val tick=object:Runnable {
                        var slide=1
                        override fun run() {
                            if(!screen.isAttachedToWindow||destroyed ||
                                requestedServer!=server||requestedUser!=userId)return
                            render(slide++)
                            screen.postDelayed(this,8500L)
                        }
                    }
                    screen.postDelayed(tick,8500L)
                }
            }
        }
    }

    private fun profileImageConnection(profile:JSONObject,path:String):HttpURLConnection {
        val conn=URL(profile.optString("server").trimEnd('/')+path).openConnection() as HttpURLConnection
        conn.connectTimeout=6000;conn.readTimeout=8000
        conn.setRequestProperty("X-Emby-Token",profile.optString("token"))
        conn.instanceFollowRedirects=false
        return conn
    }

    private fun loadSharedProfileImage(profile:JSONObject,view:ImageView) {
        imageIo.execute {
            val bitmap=runCatching {
                val userConn=profileImageConnection(profile,"/Users/Me")
                val user=try { JSONObject(userConn.inputStream.bufferedReader().use{it.readText()}) } finally {userConn.disconnect()}
                val tag=user.optString("PrimaryImageTag")
                if(tag.isBlank()) return@runCatching null
                val id=Uri.encode(profile.optString("userId"))
                val conn=profileImageConnection(profile,"/Users/$id/Images/Primary?maxWidth=256&tag="+Uri.encode(tag))
                try { conn.inputStream.use{android.graphics.BitmapFactory.decodeStream(it)} } finally {conn.disconnect()}
            }.getOrNull()
            if(bitmap!=null)runOnUiThread{if(!destroyed)view.setImageBitmap(bitmap)}
        }
    }

    private fun uploadSharedAvatar(profile:JSONObject,index:Int) {
        val avatars=intArrayOf(R.drawable.velaris_avatar_red,R.drawable.velaris_avatar_blue,R.drawable.avatar_seal_white,R.drawable.avatar_seal_gray)
        val bitmap=android.graphics.BitmapFactory.decodeResource(resources,avatars[index.coerceIn(0,3)])
        val output=java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output)
        val encoded=android.util.Base64.encode(output.toByteArray(),android.util.Base64.NO_WRAP)
        val id=Uri.encode(profile.optString("userId"))
        val conn=profileImageConnection(profile,"/Users/$id/Images/Primary")
        try {
            conn.requestMethod="POST";conn.doOutput=true
            conn.setRequestProperty("Content-Type","image/png")
            conn.setFixedLengthStreamingMode(encoded.size)
            conn.outputStream.use{it.write(encoded)}
            if(conn.responseCode !in 200..299)error("Jellyfin HTTP "+conn.responseCode)
        } finally {conn.disconnect()}
    }

    private fun showProfileAvatarEditor(profile:JSONObject) {
        val labels=arrayOf("Rot","Blau","Weiße Robbe","Graue Robbe")
        val avatar=profile.optInt("avatar",0).coerceIn(0,labels.lastIndex)
        AlertDialog.Builder(this)
            .setTitle("Avatar für ${profile.optString("name","Profil")} auswählen")
            .setSingleChoiceItems(labels,avatar) { dialog,selected ->
                dialog.dismiss()
                val ticket=routeTicket()
                scopedWork {
                    val result=runCatching{uploadSharedAvatar(profile,selected)}
                    runOnUiThread {
                        if(!isCurrent(ticket))return@runOnUiThread
                        if(result.isFailure){toast("Profilbild konnte nicht auf Jellyfin gespeichert werden");return@runOnUiThread}
                        val all=readProfiles()
                        val found=(0 until all.length()).firstOrNull{all.optJSONObject(it)?.optString("id")==profile.optString("id")}
                        if(found!=null){
                            all.optJSONObject(found)?.put("avatar",selected)
                            prefs.edit().putString("velaris_profiles",all.toString()).apply()
                            if(profile.optString("userId")==userId && profile.optString("server")==server)
                                prefs.edit().putInt("active_profile_avatar",selected).apply()
                        }
                        showProfiles(true)
                    }
                }
            }
            .setNegativeButton("Abbrechen",null)
            .show()
    }

    private fun showProfiles(startup:Boolean=false) {
        if(!startup) {
            editProfilesMode=false
            rememberBack { showHome() }
        }
        val profiles=readProfiles()
        val scene=FrameLayout(this).apply {
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
        }
        val columns=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            isFocusable=false
        }
        scene.addView(columns,FrameLayout.LayoutParams(-1,-1))
        val rail=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(42),dp(46),dp(22),dp(34))
            setBackgroundColor(VelarisDesign.alpha("background",0xEE))
            // Clip the scrolling list, otherwise profiles are drawn over the
            // heading and the edit button as soon as the list scrolls.
            clipChildren=true;clipToPadding=false
        }
        columns.addView(rail,LinearLayout.LayoutParams(dp(TvLayoutPolicy.profileRailWidth(viewportWidth())),-1))
        val hero=FrameLayout(this).apply {
            isFocusable=false
            setBackgroundColor(VelarisDesign.color("surface",0xFF12121C.toInt()))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        columns.addView(hero,LinearLayout.LayoutParams(0,-1,1f))
        rail.addView(TextView(this).apply {
            textSize=26f;VelarisDesign.applyWordmark(this)
            typeface=Typeface.DEFAULT_BOLD
            setTextColor(VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
        },params(-1,-2,20))
        rail.addView(TextView(this).apply {
            text="Wer schaut gerade?"
            textSize=33f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE);maxLines=2
        },params(-1,-2,7))
        val hint=TextView(this).apply {
            text=if(editProfilesMode)"Profil wählen, um den Avatar zu ändern"
                else "Wähle dein Profil"
            textSize=15f;setTextColor(VelarisDesign.color("muted",0xFFB9B9C3.toInt()))
            maxLines=2
        }
        rail.addView(hint,params(-1,-2,17))
        val list=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            clipChildren=false;clipToPadding=false
        }
        val scroller=ScrollView(this).apply {
            isVerticalScrollBarEnabled=false
            clipChildren=false;clipToPadding=false
            isFillViewport=false
            addView(list)
        }
        rail.addView(scroller,LinearLayout.LayoutParams(-1,0,1f))
        val editIndicators=mutableListOf<View>()
        var firstProfile:View?=null
        for(i in 0 until profiles.length()) {
            val profile=profiles.optJSONObject(i)?:continue
            val name=profile.optString("name","Profil")
            val picture=avatarFrame(profile.optInt("avatar",i),name)
            (picture.getChildAt(0) as? ImageView)?.let{loadSharedProfileImage(profile,it)}
            val editIcon=TextView(this).apply {
                text="✎";textSize=23f
                setTextColor(VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
                gravity=Gravity.CENTER
                visibility=if(editProfilesMode)View.VISIBLE else View.GONE
            }
            editIndicators.add(editIcon)
            val tile=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
                isFocusable=true;isClickable=true
                setPadding(dp(8),dp(4),dp(9),dp(4))
                background=GradientDrawable().apply {
                    setColor(VelarisDesign.color("surfaceAlt",0xFF201D2C.toInt()));cornerRadius=dp(18).toFloat()
                }
                setOnClickListener {
                    if(editProfilesMode)showProfileAvatarEditor(profile)
                    else activateJellyfinProfile(profile)
                }
                setOnFocusChangeListener{v,focused ->
                    highlightAvatar(picture,focused)
                    v.background=GradientDrawable().apply {
                        setColor(if(focused)0xFF353047.toInt() else VelarisDesign.color("surfaceAlt",0xFF201D2C.toInt()))
                        cornerRadius=dp(18).toFloat()
                        if(focused)setStroke(dp(2),Color.WHITE)
                    }
                }
            }
            tile.addView(picture,LinearLayout.LayoutParams(dp(76),dp(76)))
            tile.addView(TextView(this).apply {
                text=name;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;textSize=17f
                setTextColor(Color.WHITE)
                typeface=Typeface.DEFAULT_BOLD
                setPadding(dp(13),0,0,0)
            },LinearLayout.LayoutParams(0,-2,1f))
            tile.addView(editIcon,LinearLayout.LayoutParams(dp(32),dp(40)))
            list.addView(tile,LinearLayout.LayoutParams(-1,dp(96)).apply {
                bottomMargin=dp(12)
            })
            if(firstProfile==null)firstProfile=tile
        }
        if(profiles.length()<VelarisDesign.maxProfiles()) {
            val add=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(15),dp(5),dp(10),dp(5))
                isFocusable=true;isClickable=true
                setOnClickListener{showCreateProfile()}
                setOnFocusChangeListener{v,focused->
                    v.background=GradientDrawable().apply{
                        setColor(if(focused)0xFF302B48.toInt() else Color.TRANSPARENT)
                        cornerRadius=dp(12).toFloat()
                        if(focused)setStroke(dp(2),Color.WHITE)
                    }
                }
            }
            add.addView(TextView(this).apply {
                text="+";textSize=36f;gravity=Gravity.CENTER
                setTextColor(Color.WHITE)
            },LinearLayout.LayoutParams(dp(65),dp(60)))
            add.addView(TextView(this).apply {
                text="Profil hinzufügen";textSize=16f
                setTextColor(VelarisDesign.color("muted",0xFFB9B9C3.toInt()))
                setPadding(dp(13),0,0,0)
            })
            list.addView(add,LinearLayout.LayoutParams(-1,dp(75)))
            if(firstProfile==null)firstProfile=add
        }
        val editor=actionButton(if(editProfilesMode)"✓  Fertig" else "✎  Profile bearbeiten",false){}
        editor.setOnClickListener {
            editProfilesMode=!editProfilesMode
            editor.text=if(editProfilesMode)"✓  Fertig" else "✎  Profile bearbeiten"
            hint.text=if(editProfilesMode)"Profil wählen, um den Avatar zu ändern"
                else "Wähle dein Profil"
            editIndicators.forEach {
                it.visibility=if(editProfilesMode)View.VISIBLE else View.GONE
            }
        }
        rail.addView(editor,LinearLayout.LayoutParams(-1,dp(54)).apply {
            topMargin=dp(14)
        })
        homeVisible=false
        visibleDetail=null
        installScreen(scene)
        scene.post { firstProfile?.requestFocus() }
        loadProfileHeroCarousel(scene,hero)
    }

    private fun avatarFace(index:Int,initial:String):View {
        val avatars=intArrayOf(
            R.drawable.velaris_avatar_red,
            R.drawable.velaris_avatar_blue,
            R.drawable.avatar_seal_white,
            R.drawable.avatar_seal_gray
        )
        return ImageView(this).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            setImageResource(avatars[index.coerceIn(0,avatars.lastIndex)])
            clipToOutline=true
            outlineProvider=object:android.view.ViewOutlineProvider(){
                override fun getOutline(v:View,o:android.graphics.Outline){
                    o.setRoundRect(0,0,v.width.coerceAtLeast(1),v.height.coerceAtLeast(1),dp(16).toFloat())
                }
            }
            contentDescription=if(initial.isBlank()) "Avatar "+(index+1) else "Avatar "+initial
        }
    }

    private fun showCreateProfile() {
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
            setPadding(dp(80),dp(44),dp(80),dp(44))
            setBackgroundColor(VelarisDesign.color("background",VelarisDesign.color("background",0xFF08080D.toInt())))
        }
        root.addView(TextView(this).apply {
            text="Jellyfin-Profil hinzufügen";textSize=34f;setTextColor(Color.WHITE)
            typeface=Typeface.DEFAULT_BOLD
        },params(-2,-2,0))
        root.addView(TextView(this).apply {
            text="Melde einen weiteren Jellyfin-Benutzer an, damit Verlauf und Favoriten getrennt bleiben."
            textSize=16f;setTextColor(Color.LTGRAY)
        },params(-2,-2,14))
        val user=EditText(this).apply {
            hint="Jellyfin-Benutzername";setSingleLine();styleTvInput(this)
        }
        val pass=EditText(this).apply {
            hint="Passwort";setSingleLine()
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            styleTvInput(this)
        }
        root.addView(user,params(formWidth(520),62,22))
        root.addView(pass,params(formWidth(520),62,12))
        root.addView(TextView(this).apply {
            text="Avatar auswählen";textSize=18f;setTextColor(Color.LTGRAY)
        },params(-2,-2,22))
        val avatarChoices=LinearLayout(this).apply{
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER
            clipChildren=false;clipToPadding=false
        }
        var selected=0
        val choices=mutableListOf<FrameLayout>()
        for(i in 0..3) {
            val picture=avatarFrame(i,"").apply {
                isFocusable=true;isClickable=true
            }
            picture.setOnFocusChangeListener{_,focused->highlightAvatar(picture,focused,selected==i)}
            picture.setOnClickListener {
                selected=i
                choices.forEachIndexed { index,frame ->
                    highlightAvatar(frame,frame.hasFocus(),selected==index)
                }
            }
            choices.add(picture)
            avatarChoices.addView(picture,LinearLayout.LayoutParams(dp(90),dp(90)).apply{marginEnd=dp(10)})
        }
        highlightAvatar(choices.first(),false,true)
        root.addView(avatarChoices,params(-2,100,12))
        configureTvInput(user,pass)
        configureTvInput(pass,choices.first(),done=true)
        root.addView(actionButton("Jellyfin-Profil hinzufügen",true) {
            val username=user.text.toString().trim()
            val password=pass.text.toString()
            if(username.isBlank()) {
                toast("Jellyfin-Benutzername eingeben")
            } else {
                val requestedAvatar=selected
                val targetServer=server
                val ticket=routeTicket()
                scopedWork {
                    try {
                        val body=JSONObject().put("Username",username).put("Pw",password).toString()
                        val response=request("/Users/AuthenticateByName","POST",body,false)
                        val account=response.getJSONObject("User")
                        val newId=account.getString("Id")
                        val newToken=response.getString("AccessToken")
                        val newName=account.optString("Name",username)
                        runOnUiThread {
                            if(!isCurrent(ticket))return@runOnUiThread
                            if(targetServer!=server) {
                                toast("Server hat sich geändert. Bitte erneut anmelden.")
                            } else if(saveJellyfinProfile(server,newId,newToken,newName,requestedAvatar)) {
                                val list=readProfiles()
                                val next=(0 until list.length()).mapNotNull{list.optJSONObject(it)}
                                    .firstOrNull{it.optString("userId")==newId && it.optString("server")==server}
                                if(next!=null)activateJellyfinProfile(next) else showProfiles(true)
                            } else toast("Maximal ${VelarisDesign.maxProfiles()} Jellyfin-Profile")
                        }
                    } catch(e:Exception) {
                        runOnUiThread {if(isCurrent(ticket))toast("Anmeldung fehlgeschlagen: ${e.message ?: "Server nicht erreichbar"}")}
                    }
                }
            }
        },params(330,58,24))
        root.addView(actionButton("Zurück",false){showProfiles()},params(180,56,12))
        homeVisible=false
        visibleDetail=null
        installScreen(ScrollView(this).apply{
            isFillViewport=true;isVerticalScrollBarEnabled=false
            clipChildren=false;clipToPadding=false
            addView(root)
        })
        root.post{user.requestFocus()}
    }

    private fun setPlayed(id:String, played:Boolean, done:()->Unit) {
        if(id.isBlank()) return
        val ticket=routeTicket()
        scopedWork {
            try {
                request("/Users/$catalogUser/PlayedItems/$id", if(played) "POST" else "DELETE")
                runOnUiThread {homeCache.clear();if(!isCurrent(ticket))return@runOnUiThread; toast(if(played) "Als gesehen markiert" else "Als ungesehen markiert"); done() }
            } catch(e:Exception) { runOnUiThread { if(!isCurrent(ticket))return@runOnUiThread; toast("Wiedergabestatus konnte nicht geändert werden") } }
        }
    }

    private fun setFavorite(id:String, favorite:Boolean, done:()->Unit) {
        if(id.isBlank()) return
        val ticket=routeTicket()
        scopedWork {
            try {
                request("/Users/$catalogUser/FavoriteItems/$id", if(favorite) "POST" else "DELETE")
                runOnUiThread {homeCache.clear();if(!isCurrent(ticket))return@runOnUiThread; toast(if(favorite) "Zu Meine Liste hinzugefügt" else "Aus Meine Liste entfernt"); done() }
            } catch(e:Exception) { runOnUiThread { if(!isCurrent(ticket))return@runOnUiThread; toast("Meine Liste konnte nicht geändert werden") } }
        }
    }

    private fun <T:View> preloadOnFocus(view:T,id:String,ticks:Long):T {
        if(id.isBlank() || ticks!=0L)return view
        val before=view.onFocusChangeListener
        view.setOnFocusChangeListener { v,focused ->
            before?.onFocusChange(v,focused)
            if(focused) {
                preloadFocus?.takeIf{it!==v}?.let{TvPlaybackPreloader.release(it)}
                preloadFocus=v
                TvPlaybackPreloader.offer(this,v,catalogSession(),id,ticks)
            } else {
                TvPlaybackPreloader.release(v)
                if(preloadFocus===v)preloadFocus=null
            }
        }
        view.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View) {
                if(v.hasFocus()){
                    preloadFocus=v
                    TvPlaybackPreloader.offer(this@MainActivity,v,catalogSession(),id,ticks)
                }
            }
            override fun onViewDetachedFromWindow(v:View) {
                TvPlaybackPreloader.release(v)
                if(preloadFocus===v)preloadFocus=null
            }
        })
        return view
    }

    override fun onStop() {
        preloadFocus?.let{TvPlaybackPreloader.release(it)}
        preloadFocus=null
        super.onStop()
    }

    private fun playNative(id:String, startTicks:Long=0L, nextId:String="", resumeFromLibrary:Boolean=false, resumeAt:String="") {
        if(id.isBlank() || server.isBlank() || token.isBlank() || userId.isBlank() || destroyed || isFinishing) return toast("Wiedergabe kann nicht gestartet werden")
        if(playbackReturnSection != null) return
        preloadFocus?.let{TvPlaybackPreloader.handoff(this,it,catalogSession(),id,startTicks)}
        playbackReturnSection = activeSection
        playbackReturnCollection = activeCollectionId
        playbackReturnItem = id
        playbackReturnDetail=visibleDetail
        startActivityForResult(android.content.Intent(this, PlayerActivity::class.java).apply {
            putExtra("server",server)
            putExtra("token",token)
            putExtra("userId",userId)
            putExtra("itemId",id)
            putExtra("startTicks",startTicks)
            putExtra("resumeFromLibrary",resumeFromLibrary)
            putExtra("resumeAt",resumeAt)
            putExtra("nextItemId",nextId)
            putExtra("autoNext",true)
        }, playbackRequestCode)
    }

    private fun loadImage(view:ImageView,id:String,type:String,width:Int) {
        artwork.request(view,id,type,width)
    }

    private fun loadImageWithFallback(view:ImageView,id:String,type:String,width:Int,onMissing:()->Unit) {
        artwork.request(view,id,type,width,onMissing)
    }

    private fun request(path:String, method:String="GET", body:String?=null, auth:Boolean=true, account:TvCatalogSession?=null):JSONObject {
        if(method=="GET" && workerRevision.get()?.let{it!=screenRevision}==true)throw InterruptedException()
        val scoped=account ?: requestAccount()
        val origin=scoped.server
        val access=scoped.token
        if(origin.isBlank()) throw IllegalStateException("Kein Server konfiguriert")
        val conn=URL(origin+path).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects=false
            conn.requestMethod=method; conn.connectTimeout=8000; conn.readTimeout=12000
            conn.setRequestProperty("Accept","application/json")
            conn.setRequestProperty("Authorization", """MediaBrowser Client="Velaris TV", Device="Android TV", DeviceId="$deviceId", Version="$clientVersion"${if(auth && access.isNotBlank()) ", Token=\"$access\"" else ""}""")
            if(body!=null){ conn.doOutput=true; conn.setRequestProperty("Content-Type","application/json"); conn.outputStream.use{it.write(body.toByteArray())} }
            val code=conn.responseCode
            val text=(if(code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use{it.readText()}.orEmpty()
            val isLogin = path == "/Users/AuthenticateByName"
            if (isLogin || code !in 200..299) {
                android.util.Log.i("VelarisAuth", "$method ${if (isLogin) "AuthenticateByName" else "API"} HTTP $code (auth=$auth)")
            }
            if (isLogin && code == 401) throw SecurityException("Anmeldung von Jellyfin abgelehnt (HTTP 401). Benutzername und Passwort prüfen.")
            if (isLogin && code == 403) throw SecurityException("Jellyfin verweigert die Anmeldung (HTTP 403). Benutzer- und Gerätefreigabe prüfen.")
            if(code == 401 || code == 403) throw SecurityException("Sitzung abgelaufen oder Zugriff verweigert (HTTP $code)")
            if(code !in 200..299) throw IllegalStateException("Serverfehler HTTP $code")
            return if(text.trim().startsWith("[")) JSONObject().put("array",org.json.JSONArray(text)) else if(text.isBlank()) JSONObject() else JSONObject(text)
        } catch (e: Exception) {
            android.util.Log.w("VelarisAuth", "$method ${if (path == "/Users/AuthenticateByName") "AuthenticateByName" else "API"} failed: ${e.javaClass.simpleName}")
            throw e
        } finally { conn.disconnect() }
    }

    private fun showSettingsDialog() {
        rememberBack { showHome() }
        val root=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(52),dp(38),dp(52),dp(82))
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
            clipChildren=false;clipToPadding=false
        }
        root.addView(TextView(this).apply{text="Einstellungen";textSize=38f;setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD})
        root.addView(TextView(this).apply{
            text="Velaris TV · Version $clientVersion"
            textSize=16f;setTextColor(Color.GRAY)
            setPadding(0,dp(4),0,dp(24))
        })
        val playback=settingsCard("▶","Wiedergabe","Autoplay, Intro, Rückblick und Abspann"){showPlaybackSettings()}
        val appearance=settingsCard("◉","Darstellung","Farben, Highlights und Animationen"){showAppearanceSettings()}
        val homeRows=settingsCard("▤","Startseite anpassen","Reihen einblenden, ausblenden und sortieren"){showHomeRowSettings()}
        val profiles=settingsCard("●","Profile","Profile verwalten und wechseln"){showProfiles()}
        val serverCard=settingsCard("◉","Server",server.ifBlank{"Nicht verbunden"}){clearConnection();showServer()}
        val logout=settingsCard("↪","Abmelden","Jellyfin-Sitzung auf diesem TV beenden"){
            val profiles=readProfiles()
            val kept=org.json.JSONArray()
            for(i in 0 until profiles.length())profiles.optJSONObject(i)?.let{profile->
                if(profile.optString("server")!=server || profile.optString("userId")!=userId)kept.put(profile)
            }
            prefs.edit().putString("velaris_profiles",kept.toString()).remove("access_token").remove("user_id").remove("active_profile_name").apply()
            homeCache.clear();cancelHomeLoad();backStack.clear();categoryMembership.clear()
            token="";userId="";showLogin()
        }
        listOf(playback,appearance,homeRows,profiles,serverCard,logout).forEach{root.addView(it,LinearLayout.LayoutParams(-1,dp(86)).apply{bottomMargin=dp(12)})}
        val page=ScrollView(this).apply {
            isVerticalScrollBarEnabled=false
            isFillViewport=true
            clipChildren=false;clipToPadding=false
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
            addView(root)
        }
        showAppPage(page)
        page.post { playback.requestFocus() }
    }

    private fun settingsCard(icon:String,title:String,sub:String,click:()->Unit)=LinearLayout(this).apply{
        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(22),0,dp(22),0);isFocusable=true;isClickable=true
        background=GradientDrawable().apply{setColor(VelarisDesign.color("surface",0xFF18181E.toInt()));cornerRadius=dp(12).toFloat()}
        addView(TextView(this@MainActivity).apply{text=icon;textSize=26f;setTextColor(Color.WHITE);gravity=Gravity.CENTER},LinearLayout.LayoutParams(dp(54),dp(54)))
        addView(LinearLayout(this@MainActivity).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),0,0,0);addView(TextView(this@MainActivity).apply{text=title;textSize=20f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD});addView(TextView(this@MainActivity).apply{text=sub;textSize=14f;maxLines=if(resources.configuration.fontScale>1.1f)1 else 2;ellipsize=android.text.TextUtils.TruncateAt.END;setTextColor(Color.GRAY)})},LinearLayout.LayoutParams(0,-2,1f))
        addView(glassArrow("right","Öffnen"){click()}.apply{isFocusable=false;isClickable=false},LinearLayout.LayoutParams(dp(40),dp(40)))
        stateListAnimator=null
        setOnClickListener{click()}
        setOnFocusChangeListener{_,focused->
            background=GradientDrawable().apply{
                setColor(if(focused)VelarisDesign.color("surfaceAlt",0xFF202027.toInt()) else VelarisDesign.color("surface",0xFF18181E.toInt()))
                cornerRadius=dp(12).toFloat()
                if(focused)setStroke(dp(2),Color.WHITE)
            }
            // Borders provide focus feedback without scaling/cropping the full-width row.
            animate().scaleX(1f).scaleY(1f).setDuration(100).start()
        }
    }

    private fun showAppearanceSettings(refresh:Boolean=false) {
        if(!refresh)rememberBack { showSettingsDialog() }
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(52),dp(28),dp(52),dp(60))
            setBackgroundColor(VelarisDesign.color("background",0xFF0B1017.toInt()))
            clipChildren=false;clipToPadding=false
        }
        root.addView(TextView(this).apply {
            text="Design wählen";textSize=34f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(VelarisDesign.color("text",Color.WHITE))
        },params(-1,-2,8))
        root.addView(TextView(this).apply {
            text="Nur die Farben ändern sich. Alle Ansichten bleiben gleich."
            textSize=17f;setTextColor(VelarisDesign.color("muted",Color.LTGRAY))
        },params(-1,-2,16))
        val choices=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;clipChildren=false;clipToPadding=false}
        VelarisDesign.palettes.forEach { (key,option) ->
            val selected=key==VelarisDesign.selectedPalette()
            val card=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(12),dp(10),dp(12),dp(10))
                isFocusable=true;isClickable=true
                contentDescription=option.first+if(selected)" ausgewählt" else " auswählen"
                fun style(focused:Boolean) {
                    background=GradientDrawable().apply {
                        setColor(VelarisDesign.paletteColor(key,"surface",0xFF141D28.toInt()))
                        cornerRadius=dp(14).toFloat()
                        setStroke(dp(if(focused)3 else if(selected)2 else 1),if(focused||selected)Color.parseColor(option.second) else VelarisDesign.paletteColor(key,"border",Color.GRAY))
                    }
                }
                val preview=LinearLayout(this@MainActivity).apply {
                    orientation=LinearLayout.HORIZONTAL;setPadding(dp(5),dp(5),dp(5),dp(5))
                    background=GradientDrawable().apply { setColor(VelarisDesign.paletteColor(key,"background",Color.BLACK));cornerRadius=dp(5).toFloat() }
                    listOf("surface","surfaceAlt","accent").forEach { token ->
                        addView(View(this@MainActivity).apply {setBackgroundColor(VelarisDesign.paletteColor(key,token,Color.GRAY))},LinearLayout.LayoutParams(0,-1,1f).apply{marginEnd=dp(4)})
                    }
                }
                addView(preview,LinearLayout.LayoutParams(-1,dp(32)))
                addView(TextView(this@MainActivity).apply {
                    text=(if(selected)"✓ " else "")+option.first
                    setTextColor(VelarisDesign.paletteColor(key,"text",Color.WHITE));textSize=15f
                    typeface=Typeface.DEFAULT_BOLD;maxLines=2
                },params(-1,-2,7))
                if(key=="polar")addView(TextView(this@MainActivity).apply{text="Standard";textSize=12f;setTextColor(VelarisDesign.paletteColor(key,"muted",Color.LTGRAY))})
                style(false)
                setOnFocusChangeListener { _,focused -> style(focused) }
                setOnClickListener { VelarisDesign.setPalette(this@MainActivity,key);showAppearanceSettings(true) }
            }
            choices.addView(card,LinearLayout.LayoutParams(0,dp(118+textExtra(56)),1f).apply{marginEnd=dp(8)})
        }
        root.addView(choices,LinearLayout.LayoutParams(-1,dp(118+textExtra(56))).apply { bottomMargin=dp(16) })
        root.addView(settingsCard("◉","Akzentfarbe individuell anpassen",VelarisDesign.accents[VelarisDesign.selectedAccent(this)]?.first ?: "Palette") {
            val options=VelarisDesign.accents.toList()
            val current=options.indexOfFirst { it.first==VelarisDesign.selectedAccent(this) }
            AlertDialog.Builder(this).setTitle("Akzentfarbe").setSingleChoiceItems(options.map{it.second.first}.toTypedArray(),current){dialog,index->
                VelarisDesign.setAccent(this,options[index].first);dialog.dismiss();showAppearanceSettings(true)
            }.setNegativeButton("Abbrechen",null).show()
        },LinearLayout.LayoutParams(-1,dp(73)).apply { bottomMargin=dp(9) })
        root.addView(settingsCard(if(VelarisDesign.isOled())"●" else "○","OLED-Modus","Reines Schwarz als Hintergrund") {
            VelarisDesign.setOled(this,!VelarisDesign.isOled());showAppearanceSettings(true)
        },LinearLayout.LayoutParams(-1,dp(73)).apply { bottomMargin=dp(9) })
        val switches=listOf(
            Triple("Highlights automatisch wechseln","auto_hero",true),
            Triple("Sanfte Animationen","ui_animations",true),
            Triple("Poster-Vorschau bei Fokus","ui_preview",true)
        )
        switches.forEach { (label,key,default) ->
            val checked=prefs.getBoolean(key,default)
            root.addView(settingsCard(if(checked)"●" else "○",label,if(checked)"Ein" else "Aus") {
                prefs.edit().putBoolean(key,!checked).apply()
                showAppearanceSettings(true)
            },LinearLayout.LayoutParams(-1,dp(73)).apply { bottomMargin=dp(9) })
        }
        root.addView(settingsCard("↺","Weiterschauen wiederherstellen","Ausgeblendete Titel wieder einblenden") {
            prefs.edit().remove("hidden_resume_$userId").apply()
            toast("Ausgeblendete Titel werden wieder angezeigt.")
            showAppearanceSettings(true)
        },LinearLayout.LayoutParams(-1,dp(75)).apply{bottomMargin=dp(12)})
        root.addView(settingsCard("Aa","Untertitelgröße","Klein, Standard oder Groß"){showSubtitleSizeSettings()},
            LinearLayout.LayoutParams(-1,dp(75)).apply{bottomMargin=dp(12)})
        root.addView(actionButton("Zurück",false){showSettingsDialog()},params(190,54,13))
        showAppPage(ScrollView(this).apply {
            isVerticalScrollBarEnabled=false
            clipChildren=false
            clipToPadding=false
            addView(root)
        })
        root.post { choices.getChildAt(0)?.requestFocus() }
    }

    private fun showSubtitleSizeSettings(refresh:Boolean=false) {
        if(!refresh)rememberBack { showAppearanceSettings(true) }
        val options=listOf(
            "Klein" to 0.038f,
            "Standard" to 0.0533f,
            "Groß" to 0.070f
        )
        val current=prefs.getFloat("subtitle_scale",0.0533f)
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(52),dp(38),dp(52),dp(60))
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
        }
        root.addView(TextView(this).apply {
            text="Untertitelgröße";textSize=34f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        },params(-1,-2,18))
        options.forEach{(label,scale)->
            root.addView(settingsCard(if(kotlin.math.abs(scale-current)<0.001f)"✓" else "Aa",label,
                if(kotlin.math.abs(scale-current)<0.001f)"Ausgewählt" else "Untertitelgröße einstellen") {
                prefs.edit().putFloat("subtitle_scale",scale).apply()
                showSubtitleSizeSettings(true)
            },LinearLayout.LayoutParams(-1,dp(82)).apply {bottomMargin=dp(10)})
        }
        root.addView(actionButton("Zurück",false){onBackPressed()},params(180,54,16))
        showAppPage(ScrollView(this).apply { addView(root) })
    }

    private fun showPlaybackSettings(refresh:Boolean=false) {
        if(!refresh)rememberBack { showSettingsDialog() }
        val root=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(dp(52),dp(38),dp(52),dp(82))
            setBackgroundColor(VelarisDesign.color("background",0xFF08080D.toInt()))
            clipChildren=false;clipToPadding=false
        }
        root.addView(TextView(this).apply{text="Wiedergabe";textSize=36f;setTextColor(Color.WHITE);typeface=Typeface.DEFAULT_BOLD})
        val options=listOf("Automatisch nächste Folge" to "auto_next","Intro automatisch überspringen" to "auto_skip_intro","Rückblick automatisch überspringen" to "auto_skip_recap","Abspann automatisch überspringen" to "auto_skip_credits")
        options.forEachIndexed{i,(label,key)->
            val row=settingsCard(if(prefs.getBoolean(key,i==0))"●" else "○",label,if(prefs.getBoolean(key,i==0))"Ein" else "Aus"){
                val value=!prefs.getBoolean(key,i==0);prefs.edit().putBoolean(key,value).apply();showPlaybackSettings(true)
            }
            root.addView(row,LinearLayout.LayoutParams(-1,dp(82)).apply{topMargin=dp(10)})
        }
        val preload=prefs.getBoolean("player_preload",true)
        root.addView(settingsCard(if(preload)"●" else "○","Player-Preloading",
            if(preload)"Ein · Direct Play im nicht getakteten Netz" else "Aus"){
            prefs.edit().putBoolean("player_preload",!preload).apply()
            preloadFocus?.let{TvPlaybackPreloader.invalidate(it)}
            showPlaybackSettings(true)
        },LinearLayout.LayoutParams(-1,dp(82)).apply{topMargin=dp(10)})
        val rates=listOf(4_000_000,8_000_000,12_000_000,20_000_000)
        val selected=prefs.getInt("max_video_bitrate",8_000_000)
        root.addView(settingsCard("HD","Streamingqualität",
            "Maximal ${selected/1_000_000} Mbit/s · Jellyfin bestimmt das Format") {
            val index=rates.indexOf(selected).takeIf{it>=0}?:1
            prefs.edit().putInt("max_video_bitrate",rates[(index+1)%rates.size]).apply()
            showPlaybackSettings(true)
        },LinearLayout.LayoutParams(-1,dp(82)).apply{topMargin=dp(10)})
        root.addView(actionButton("Zurück",false){showSettingsDialog()},params(180,56,22))
        showAppPage(ScrollView(this).apply{
            isVerticalScrollBarEnabled=false;isFillViewport=true
            clipChildren=false;clipToPadding=false
            addView(root)
        })
        root.post{(root.getChildAt(1) as? View)?.requestFocus()}
    }


    private fun clearConnection(){
        homeCache.clear()
        cancelHomeLoad()
        backStack.clear()
        restoreMediaFocusId=""
        detailRestore=null
        currentSeasonId=""
        categoryMembership.clear()
        preloadFocus?.let{TvPlaybackPreloader.invalidate(it)}
        preloadFocus=null
        server="";token="";userId=""
        prefs.edit().remove("server_url").remove("access_token").remove("user_id")
            .remove("active_profile_name").remove("active_profile_avatar").apply()
    }
    private fun setupPage(title:String,sub:String,first:View)=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(dp(48),dp(24),dp(48),dp(24)); setBackgroundColor(Color.BLACK)
        addView(ImageView(this@MainActivity).apply{setImageResource(R.drawable.velaris_logo);scaleType=ImageView.ScaleType.FIT_CENTER},params(128,128,0))
        addView(TextView(this@MainActivity).apply{text=title;textSize=30f;setTextColor(Color.WHITE);gravity=Gravity.CENTER},params(-2,-2,12))
        addView(TextView(this@MainActivity).apply{text=sub;textSize=16f;setTextColor(Color.LTGRAY);gravity=Gravity.CENTER},params(-2,-2,8))
        addView(first,params(formWidth(600),62,22))
    }
    private fun styleNavButton(button:Button,focused:Boolean) {
        val selected=button.isSelected
        button.background=glassBackground(selected,focused)
        button.setTextColor(if(focused) Color.WHITE else if(selected) VelarisDesign.color("accent",0xFF7C5CFC.toInt()) else 0xCCDCDCE4.toInt())
        button.paint.isUnderlineText=false
        button.typeface=if(selected)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    /** Reserve the full label at the maximum header text size, including
     * the selected bold state, Android's actual SP conversion and padding. */
    private fun headerNavWidthPx(label:String,minimumDp:Int):Int {
        val paint=android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,15f,resources.displayMetrics)
            typeface=Typeface.DEFAULT_BOLD
        }
        return TvLayoutPolicy.headerChipWidthPx(paint.measureText(label),dp(minimumDp),dp(36))
    }

    private fun headerNavButton(label:String,click:()->Unit)=navButton(label,click).apply {
        // setSingleLine(true) also enables horizontal text scrolling on
        // TextView. A bounded one-line layout allows auto-size to fit instead.
        setSingleLine(false)
        maxLines=1
        setHorizontallyScrolling(false)
        ellipsize=android.text.TextUtils.TruncateAt.END
        gravity=Gravity.CENTER
        // The themed white focus border is the only focus highlight.
        defaultFocusHighlightEnabled=false
    }

    private fun navButton(label:String, click:()->Unit)=Button(this).apply {
        text=label;contentDescription=label;isAllCaps=false
        textSize=15f;setSingleLine(true);includeFontPadding=false
        setAutoSizeTextTypeUniformWithConfiguration(11,15,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        isFocusable=true;isClickable=true
        minWidth=0;minimumWidth=0
        setPadding(dp(14),0,dp(14),0)
        stateListAnimator=null;elevation=0f
        styleNavButton(this,false)
        setOnClickListener{click()}
        setOnFocusChangeListener { view,focused ->
            styleNavButton(this,focused)
            // Move the whole chip into view when navigating with the D-pad.
            if(focused)post {
                val strip=parent as? LinearLayout
                val scroll=strip?.parent as? HorizontalScrollView
                if(scroll!=null) {
                    val inset=dp(20)
                    val leftEdge=scroll.scrollX+scroll.paddingLeft+inset
                    val rightEdge=scroll.scrollX+scroll.width-scroll.paddingRight-inset
                    val maxX=(strip.width+scroll.paddingLeft+scroll.paddingRight-scroll.width)
                        .coerceAtLeast(0)
                    when {
                        right>rightEdge -> scroll.smoothScrollTo(
                            (right+scroll.paddingRight+inset-scroll.width).coerceIn(0,maxX),0)
                        left<leftEdge -> scroll.smoothScrollTo(
                            (left-scroll.paddingLeft-inset).coerceIn(0,maxX),0)
                    }
                }
            }
            view.animate().scaleX(if(focused)1.025f else 1f).scaleY(if(focused)1.025f else 1f).setDuration(100).start()
        }
    }

    private fun updateSeasonChoice(button:Button,selected:Boolean) {
        button.isSelected=selected
        button.background=glassBackground(selected,button.hasFocus()).apply {
            if(selected && !button.hasFocus())setStroke(dp(2),VelarisDesign.color("accent",0xFF7C5CFC.toInt()))
        }
        button.setTextColor(if(selected || button.hasFocus())Color.WHITE else VelarisDesign.color("muted",0xFFE0E0E8.toInt()))
        button.typeface=if(selected)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun seasonChoiceButton(label:String,click:()->Unit):Button=actionButton(label,false,click).apply {
        isFocusableInTouchMode=true
        updateSeasonChoice(this,false)
        setOnFocusChangeListener{_,focused->
            updateSeasonChoice(this,isSelected)
            animate().scaleX(if(focused)1.025f else 1f).scaleY(if(focused)1.025f else 1f).setDuration(110).start()
            if(focused)revealWhenFocused(this)
        }
    }

    /** Keep the complete focus target and its scaled border within the scroll viewport. */
    private fun revealWhenFocused(view:View,area:View=view) {
        area.post {
            if(view.isAttachedToWindow && view.hasFocus() && area.isShown && area.width>0 && area.height>0) {
                val inset=dp(8)
                area.requestRectangleOnScreen(android.graphics.Rect(-inset,-inset,area.width+inset,area.height+inset),true)
            }
        }
    }

    private fun actionButton(label:String,primary:Boolean,click:()->Unit)=Button(this).apply {
        text=label;contentDescription=label;isAllCaps=false
        textSize=17f;typeface=Typeface.DEFAULT_BOLD;includeFontPadding=false
        maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
        setAutoSizeTextTypeUniformWithConfiguration(12,17,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        gravity=Gravity.CENTER;minWidth=0;minimumWidth=0
        setPadding(dp(14),0,dp(14),0)
        stateListAnimator=null;elevation=0f
        isFocusable=true;isClickable=true
        fun style(focused:Boolean) {
            background=glassBackground(primary,focused)
            setTextColor(if(focused) Color.WHITE else if(primary) Color.WHITE else VelarisDesign.color("muted",0xFFE0E0E8.toInt()))
            paint.isUnderlineText=false
        }
        style(false)
        setOnClickListener{click()}
        setOnFocusChangeListener{v,focused->
            style(focused)
            // Focus ring, no overscan/cropped scaling at screen edges.
            v.animate().scaleX(if(focused)1.025f else 1f).scaleY(if(focused)1.025f else 1f).setDuration(110).start()
        }
    }

    private fun button(label:String,click:()->Unit)=Button(this).apply {
        text=label;contentDescription=label;isAllCaps=false
        textSize=17f;typeface=Typeface.DEFAULT_BOLD;includeFontPadding=false
        gravity=Gravity.CENTER
        minHeight=dp(48);setPadding(dp(16),0,dp(16),0)
        stateListAnimator=null;elevation=0f
        isFocusable=true;isClickable=true
        fun style(focused:Boolean) {
            background=glassBackground(false,focused)
            setTextColor(if(focused) Color.WHITE else VelarisDesign.color("muted",0xFFE0E0E8.toInt()))
            paint.isUnderlineText=false
        }
        style(false)
        setOnClickListener{click()}
        setOnFocusChangeListener{_,focused->style(focused)}
    }
    private fun params(w:Int,h:Int,top:Int)=LinearLayout.LayoutParams(if(w<0)w else dp(w),if(h<0)h else dp(h)).apply{topMargin=dp(top)}
    private fun normalize(raw:String):String? { var v=raw.trim();if(v.isBlank())return null;if(!v.contains("://"))v="http://$v";val u=runCatching{Uri.parse(v)}.getOrNull()?:return null;return if(u.host.isNullOrBlank() || (u.scheme!="http" && u.scheme!="https"))null else v.trimEnd('/') }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    /** Additional dp a fixed text line needs when Android enlarges the font. */
    private fun textExtra(lineDp:Int)=TvLayoutPolicy.textExtraDp(lineDp,resources.configuration.fontScale)
    private fun viewportWidth()=resources.configuration.screenWidthDp.coerceAtLeast(1)
    private fun heroHeight()=TvLayoutPolicy.heroHeight(resources.configuration.screenHeightDp,resources.configuration.fontScale)
    private fun heroCopyWidth(preferred:Int,inset:Int=52)=dp(TvLayoutPolicy.heroCopyWidth(viewportWidth(),inset,preferred))
    private fun formWidth(preferred:Int)=minOf(preferred,(viewportWidth()-112).coerceAtLeast(1))
    private fun scrollForm(root:LinearLayout)=ScrollView(this).apply{
        isFillViewport=true;isVerticalScrollBarEnabled=false
        clipChildren=false;clipToPadding=false;setBackgroundColor(Color.BLACK)
        addView(root)
    }
    private fun fitHeroActions(row:LinearLayout) {
        // Keep equal, non-overlapping hit targets inside the available copy area.
        for(i in 0 until row.childCount){
            val child=row.getChildAt(i)
            val lp=(child.layoutParams as LinearLayout.LayoutParams)
            lp.width=0;lp.weight=1f
            lp.marginEnd=if(i==row.childCount-1)0 else dp(12)
            child.layoutParams=lp
            val before=child.onFocusChangeListener
            child.setOnFocusChangeListener { v,focused ->
                before?.onFocusChange(v,focused)
                if(focused)revealWhenFocused(v,row)
            }
        }
        // A newly displayed detail page may already contain the focused action
        // before its parent scroll view finishes measuring.
        row.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
            row.findFocus()?.let { revealWhenFocused(it,row) }
        }
    }
    private fun immersive() {
        // Some Android/Google TV firmware exposes WindowInsetsController only after
        // the decor view has been attached. Defer immersive mode until then so
        // startup never depends on an unavailable DecorView.
        window.decorView.post {
            if (isFinishing || isDestroyed) return@post
            if (Build.VERSION.SDK_INT >= 30) {
                window.decorView.windowInsetsController?.apply {
                    hide(WindowInsets.Type.systemBars())
                    systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = 5894
            }
        }
    }
}
