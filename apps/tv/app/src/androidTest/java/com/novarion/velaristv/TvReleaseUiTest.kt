package com.novarion.velaristv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.KeyEvent
import android.os.ParcelFileDescriptor
import android.view.ViewGroup
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Real Android view bounds and media playback, against a synthetic LAN server.
 * No external account, real media, or user library is used. */
@RunWith(AndroidJUnit4::class)
@UnstableApi
class TvReleaseUiTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private lateinit var fixture:Fixture

    @Before fun init() {
        val video=instrumentation.context.assets.open("silent-video.b64").bufferedReader().use{
            android.util.Base64.decode(it.readText(),android.util.Base64.DEFAULT)
        }
        val mediaZip=instrumentation.context.assets.open("silent-seek-fixtures.zip.b64").bufferedReader().use{
            android.util.Base64.decode(it.readText(),android.util.Base64.DEFAULT)
        }
        val seekMedia=mutableMapOf<String,ByteArray>()
        java.util.zip.ZipInputStream(mediaZip.inputStream()).use{zip->
            while(true){
                val entry=zip.nextEntry ?: break
                seekMedia[entry.name]=zip.readBytes()
                zip.closeEntry()
            }
        }
        seekMedia["silent-unindexed.mp4"]=instrumentation.context.assets.open("silent-unindexed.mp4.b64").bufferedReader().use{
            android.util.Base64.decode(it.readText(),android.util.Base64.DEFAULT)
        }
        fixture=Fixture(video,seekMedia)
        // The CI emulator is a phone profile. Exercise TV/D-pad focus, not
        // touchscreen mode (which makes a standard Button unfocusable).
        instrumentation.setInTouchMode(false)
        context.getSharedPreferences("velaris_tv",Context.MODE_PRIVATE).edit().clear()
            .putString("server_url",fixture.url).putBoolean("startup_animation",false)
            .putBoolean("ui_animations",false).putBoolean("auto_hero",false)
            .putBoolean("player_preload",false).commit()
        context.getSharedPreferences("velaris_tv_pending_progress",Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun close() {fixture.close()}

    private fun find(view:View,predicate:(View)->Boolean):View? {
        if(predicate(view))return view
        if(view is ViewGroup)for(i in 0 until view.childCount)find(view.getChildAt(i),predicate)?.let{return it}
        return null
    }
    private fun label(activity:Activity,text:String)=find(activity.window.decorView){
        it is TextView && it.text.toString()==text && it.visibility==View.VISIBLE
    }

    private fun <A:Activity> waitFor(scenario:ActivityScenario<A>,message:String,condition:(A)->Boolean) {
        val until=SystemClock.elapsedRealtime()+25_000
        while(SystemClock.elapsedRealtime()<until) {
            var satisfied=false
            scenario.onActivity{ satisfied=condition(it) }
            if(satisfied)return
            SystemClock.sleep(150)
        }
        fail(message)
    }

    private fun bounds(view:View):Rect {
        val point=IntArray(2)
        view.getLocationInWindow(point)
        return Rect(point[0],point[1],point[0]+view.width,point[1]+view.height)
    }

    private fun assertSeparated(activity:Activity,views:List<View>) {
        val window=bounds(activity.window.decorView)
        val rects=views.map{view->
            val rect=bounds(view)
            assertTrue("Empty bounds for ${view.contentDescription}",rect.width()>0 && rect.height()>0)
            assertTrue("Outside visible window: $rect vs $window",window.contains(rect))
            val visible=Rect()
            assertTrue("Not visible: ${view.contentDescription}",view.getGlobalVisibleRect(visible))
            assertTrue("Cropped control: $visible vs $rect",visible.width()>=rect.width()-2 && visible.height()>=rect.height()-2)
            rect
        }
        for(i in rects.indices)for(j in i+1 until rects.size)
            assertFalse("Overlapping controls: ${rects[i]} and ${rects[j]}",Rect.intersects(rects[i],rects[j]))
    }

    private fun assertHeaderLabelsFit(activity:Activity) {
        val decor=activity.window.decorView
        val tabs=decor.findViewWithTag<ViewGroup>("tv_header_tabs")
        val profile=decor.findViewWithTag<TextView>("tv_header_profile")
        val search=decor.findViewWithTag<TextView>("tv_header_search")
        val settings=decor.findViewWithTag<TextView>("tv_header_settings")
        assertTrue("Header category buttons not loaded",tabs.childCount>0)
        assertEquals("Profil",profile.text.toString())
        val labels=(0 until tabs.childCount).map{tabs.getChildAt(it) as TextView}+listOf(profile,search,settings)
        assertSeparated(activity,labels)
        for(view in labels) {
            val layout=checkNotNull(view.layout){"Missing text layout: ${view.text}"}
            val available=view.width-view.compoundPaddingLeft-view.compoundPaddingRight
            val required=android.text.Layout.getDesiredWidth(view.text,view.paint)
            assertTrue("Header text clipped: ${view.text}, width=$required vs $available",required<=available+0.5f)
            assertEquals("Multiple lines: ${view.text}",1,layout.lineCount)
            assertEquals("Ellipsized header label: ${view.text}",0,layout.getEllipsisCount(0))
            assertEquals("Missing label characters: ${view.text}",view.text.length,layout.getLineEnd(0))
        }
    }

    /** A fresh phone emulator can show Android's own full-screen onboarding
     * even if its secure setting was just changed. Acknowledge only that
     * SystemUI tutorial; never click an app dialog or bypass app controls. */
    private fun dismissFullscreenTutorial() {
        val automation=instrumentation.uiAutomation
        val root=automation.rootInActiveWindow ?: return
        val tutorial=root.findAccessibilityNodeInfosByText("Got it").firstOrNull {
            it.packageName?.toString()=="com.android.systemui" &&
                it.text?.toString()=="Got it"
        } ?: return
        if(tutorial.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
            SystemClock.sleep(350)
    }

    private fun snapshot(name:String) {
        dismissFullscreenTutorial()
        val shot=checkNotNull(instrumentation.uiAutomation.takeScreenshot()){"Screenshot unavailable: $name"}
        try {
            // The test app is uninstalled by AGP before artifact collection.
            // Stream the PNG to a shell-owned file via stdin; this avoids
            // shell redirection parsing and scoped-storage restrictions.
            val descriptors=instrumentation.uiAutomation.executeShellCommandRw(
                "dd of=/data/local/tmp/velaris-release-ui-$name.png"
            )
            ParcelFileDescriptor.AutoCloseOutputStream(descriptors[1]).use{
                check(shot.compress(Bitmap.CompressFormat.PNG,100,it)){"PNG encoding failed: $name"}
            }
            ParcelFileDescriptor.AutoCloseInputStream(descriptors[0]).use{it.readBytes()}
        } finally {shot.recycle()}
    }

    @Test fun loginButtonsAndKeyboardNavigationFitScreen() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor(scenario,"Login form missing"){label(it,"Anmelden")!=null}
            scenario.onActivity { a ->
                val login=label(a,"Anmelden")!!
                login.requestFocus()
            }
            SystemClock.sleep(500)
            scenario.onActivity { a ->
                val login=label(a,"Anmelden")!!
                val back=label(a,"Zurück")!!
                assertEquals(bounds(login).top,bounds(back).top)
                assertSeparated(a,listOf(login,back))
            }
            snapshot("login")
        }
    }

    @Test fun headerLabelsRemainFullyVisibleAtConfiguredFontScale() {
        context.getSharedPreferences("velaris_tv",Context.MODE_PRIVATE).edit()
            .putString("user_id",Fixture.USER).putString("access_token","test-token")
            .putString("active_profile_name","Testprofil").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor(scenario,"Profile did not load"){label(it,"Testprofil")!=null}
            scenario.onActivity { a ->
                var view:View?=label(a,"Testprofil")
                while(view!=null && !view.isClickable)view=view.parent as? View
                assertTrue(view?.performClick()==true)
            }
            waitFor(scenario,"Home hero not ready"){label(it,"Folgen ansehen")!=null}
            waitFor(scenario,"Header not laid out"){a->
                val profile=a.window.decorView.findViewWithTag<TextView>("tv_header_profile")
                val tabs=a.window.decorView.findViewWithTag<ViewGroup>("tv_header_tabs")
                profile?.layout!=null && tabs!=null && tabs.childCount>0 &&
                    (0 until tabs.childCount).all{(tabs.getChildAt(it) as? TextView)?.layout!=null}
            }
            scenario.onActivity{a->
                assertHeaderLabelsFit(a)
                assertTrue("Profile button is not focusable",a.window.decorView.findViewWithTag<View>("tv_header_profile").requestFocus())
            }
            waitFor(scenario,"Profile button lost D-pad focus"){a->
                a.window.decorView.findViewWithTag<View>("tv_header_profile")?.hasFocus()==true
            }
            SystemClock.sleep(250)
            scenario.onActivity{a->assertHeaderLabelsFit(a)}
            snapshot("header")
        }
    }

    @Test fun heroOpensSeriesAndEpisodeActionsFitScreen() {
        context.getSharedPreferences("velaris_tv",Context.MODE_PRIVATE).edit()
            .putString("user_id",Fixture.USER).putString("access_token","test-token")
            .putString("active_profile_name","Testprofil").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor(scenario,"Profile did not load"){label(it,"Testprofil")!=null}
            scenario.onActivity { a ->
                var view:View?=label(a,"Testprofil")
                while(view!=null && !view.isClickable)view=view.parent as? View
                assertTrue(view?.performClick()==true)
            }
            waitFor(scenario,"Hero must open series, not play Series ID"){label(it,"Folgen ansehen")!=null}
            scenario.onActivity{a->assertTrue("Hero action was not focusable",label(a,"Folgen ansehen")!!.requestFocus())}
            SystemClock.sleep(500)
            scenario.onActivity{a->
                val action=label(a,"Folgen ansehen")!!
                val row=action.parent as ViewGroup
                assertSeparated(a,(0 until row.childCount).map{row.getChildAt(it)})
            }
            snapshot("home")
            scenario.onActivity{a->label(a,"Folgen ansehen")!!.performClick()}
            waitFor(scenario,"Series detail / next episode not loaded"){label(it,"▶  Nächste Folge")!=null}
            scenario.onActivity{a->assertTrue("Next episode action was not focusable",label(a,"▶  Nächste Folge")!!.requestFocus())}
            SystemClock.sleep(500)
            scenario.onActivity{a->
                val next=label(a,"▶  Nächste Folge")!!
                val row=next.parent as ViewGroup
                assertSeparated(a,(0 until row.childCount).map{row.getChildAt(it)})
            }
            snapshot("series")
            scenario.onActivity{a->
                val selector=a.window.decorView.findViewWithTag<TextView>("season_selector")
                assertTrue("History selection must open season two",selector.text.toString().contains("Staffel 2"))
                assertTrue("Season selector is not marked selected",selector.isSelected)
                assertTrue("Season selector was not focusable",selector.requestFocus())
                assertSame("Selector is not the current focus",selector,a.currentFocus)
            }
            dismissFullscreenTutorial()
            waitFor(scenario,"Velaris window is not receiving D-pad input"){it.window.decorView.hasWindowFocus()}
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor(scenario,"Season menu did not open"){a->
                a.window.decorView.findViewWithTag<View>("season_option_1")?.isShown==true
            }
            waitFor(scenario,"Selected season did not receive menu focus"){a->
                val second=a.window.decorView.findViewWithTag<View>("season_option_1")
                val focus=a.currentFocus
                val focusDebug="focus=${focus?.tag} visible=${second?.isShown} size=${second?.width}x${second?.height} focusable=${second?.isFocusable} selected=${second?.isSelected}"
                android.util.Log.d("VelarisReleaseQA",focusDebug)
                second?.hasFocus()==true
            }
            scenario.onActivity{a->
                val first=a.window.decorView.findViewWithTag<View>("season_option_0")
                val second=a.window.decorView.findViewWithTag<View>("season_option_1")
                assertFalse(first.isSelected)
                assertTrue(second.isSelected)
                assertSeparated(a,listOf(first,second))
            }
            waitFor(scenario,"Velaris lost window focus while season menu is open"){it.window.decorView.hasWindowFocus()}
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
            waitFor(scenario,"D-pad did not move to the first season"){a->
                a.window.decorView.findViewWithTag<View>("season_option_0")?.hasFocus()==true
            }
            scenario.onActivity{a->
                val first=a.window.decorView.findViewWithTag<View>("season_option_0")
                val second=a.window.decorView.findViewWithTag<View>("season_option_1")
                assertTrue("Selection must persist while focus changes",second.isSelected)
                assertFalse(first.isSelected)
            }
            snapshot("season")
            scenario.onActivity{a->
                val first=a.window.decorView.findViewWithTag<View>("season_option_0")
                assertTrue("First season must be focused before selecting",first.hasFocus())
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor(scenario,"Manual season selection was not applied"){a->
                val selector=a.window.decorView.findViewWithTag<TextView>("season_selector")
                selector?.text.toString().contains("Staffel 1") && selector?.hasFocus()==true
            }
            scenario.onActivity{a->
                assertTrue(a.window.decorView.findViewWithTag<View>("season_option_0").isSelected)
                assertFalse(a.window.decorView.findViewWithTag<View>("season_option_1").isSelected)
            }
            assertFalse("Series object was passed to PlaybackInfo",fixture.paths.any{it.contains("/Items/${Fixture.SERIES}/PlaybackInfo")})
        }
    }

    @Test fun directPlayResumesAndFifteenSecondJumpDoesNotRestart() {
        val intent=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",Fixture.MOVIE).putExtra("startTicks",80_000_000L).putExtra("resumeFromLibrary",true)
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            waitFor(scenario,"No confirmed resume position reported"){fixture.reports.any{it.first.endsWith("/Playing") && it.second>=75_000_000L}}
            scenario.onActivity{a->
                val player=find(a.window.decorView){it is PlayerView} as PlayerView
                player.showController()
            }
            waitFor(scenario,"Forward button not shown"){label(it,"15s ↷")!=null}
            scenario.onActivity{a->
                val forward=label(a,"15s ↷")!!
                val row=forward.parent as ViewGroup
                assertSeparated(a,(0 until row.childCount).map{row.getChildAt(it)})
                forward.performClick()
            }
            waitFor(scenario,"Seek was not confirmed at the new position"){fixture.reports.any{it.second>=220_000_000L}}
            scenario.onActivity{a->(find(a.window.decorView){it is PlayerView} as PlayerView).showController()}
            snapshot("player")
            assertFalse("Resume/seek reported start at zero",fixture.reports.any{it.second<70_000_000L})
        }
    }

    private fun playerView(a:Activity)=find(a.window.decorView){it is PlayerView} as PlayerView
    private fun timeBar(a:Activity)=playerView(a).findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)

    @Test fun directPlayMovieTimelineIsReachableWithoutPressingJump() {
        exerciseRemoteSeek(Fixture.MOVIE)
    }

    @Test fun hlsEpisodeTimelineAndJumpsKeepTheSamePlaybackSession() {
        exerciseRemoteSeek(Fixture.EPISODE)
        assertTrue("HLS chunks were never requested",fixture.paths.any{it.contains("/hls/chunk-")})
    }

    @Test fun compatibleMatroskaEpisodePlaysDirectlyEvenWithTranscodeAvailable() {
        exerciseRemoteSeek(Fixture.EPISODE2)
        assertTrue("Matroska source was not used",fixture.paths.any{it.contains("/stream.mkv")})
        assertFalse("Unexpected transcode for confirmed compatible MKV",fixture.paths.any{it.contains("/hls/")})
    }

    /** A realistic MP4 episode: eight-second GOP, moov at the end,
     * HTTP range requests, non-keyframe resume and repeated seeks while
     * actually playing. No substitute stream may be negotiated mid-session. */
    @Test fun directPlayEpisodeResumesAndRepeatedPlayingSeeksDoNotRestart() {
        val id=Fixture.MP4_EPISODE
        fixture.resumeId=id
        fixture.resumeMs=43_500L
        fun intent(start:Long)=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",id).putExtra("startTicks",start*10_000L).putExtra("resumeFromLibrary",true)
        fun negotiations()=fixture.paths.count{it.substringBefore('?')=="/Items/$id/PlaybackInfo"}
        ActivityScenario.launch<PlayerActivity>(intent(43_500L)).use { scenario ->
            waitFor(scenario,"MP4 episode did not resume at the saved non-keyframe position"){
                val exo=playerView(it).player!!
                exo.isPlaying && exo.currentPosition in 43_000L..49_000L &&
                    fixture.reports.any{(path,ticks)->path.endsWith("/Playing") && ticks>=430_000_000L}
            }
            dismissFullscreenTutorial()
            waitFor(scenario,"MP4 player window not focused"){it.window.decorView.hasWindowFocus()}
            for(key in listOf(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,KeyEvent.KEYCODE_MEDIA_REWIND)){
                var before=0L
                scenario.onActivity{before=playerView(it).player!!.currentPosition}
                val expected=before+(if(key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)15_000L else -15_000L)
                val started=SystemClock.elapsedRealtime()
                instrumentation.sendKeyDownUpSync(key)
                waitFor(scenario,"MP4 episode jump during playback was not ready"){
                    val exo=playerView(it).player!!
                    exo.isPlaying && exo.currentPosition in (expected-1_000L)..(expected+4_000L)
                }
                waitFor(scenario,"MP4 episode seek was not confirmed by Jellyfin progress"){
                    fixture.reports.any{(path,ticks)->path.endsWith("/Progress") && ticks in ((expected-1_000L)*10_000L)..((expected+4_000L)*10_000L)}
                }
                assertEquals("Routine MP4 seek renegotiated the playback session",1,negotiations())
                assertTrue("Local MP4 seek took longer than 10 seconds",SystemClock.elapsedRealtime()-started<10_000)
            }
        }
        // A second visit must resume at the position confirmed on exit, not
        // the earlier card value or the start of the episode.
        val until=SystemClock.elapsedRealtime()+5_000L
        while(SystemClock.elapsedRealtime()<until && fixture.reports.none{it.first.endsWith("/Stopped")})
            SystemClock.sleep(100)
        val stopped=fixture.reports.lastOrNull{it.first.endsWith("/Stopped")}
        assertNotNull("No episode checkpoint on exit",stopped)
        val resume=stopped!!.second/10_000L
        assertTrue("Exit stored a default/incorrect position",resume>45_000L)
        fixture.resumeMs=resume
        ActivityScenario.launch<PlayerActivity>(intent(43_500L)).use { scenario ->
            waitFor(scenario,"Second visit failed to use the latest episode progress"){
                val exo=playerView(it).player!!
                exo.isPlaying && exo.currentPosition in (resume-1_000L)..(resume+5_000L)
            }
            assertEquals("Unexpected compatible fallback during second resume",2,negotiations())
        }
        assertFalse("MP4 playback was replaced by HLS",fixture.paths.any{it.contains("/hls/")})
        assertFalse("Episode progress reset to zero",fixture.reports.any{it.second<420_000_000L})
    }

    /** Isolate the persistence filter from real native media playback.
     * Inject only an unresolved checkpoint (not a fake player state or seek)
     * and play longer than the old corrective watchdog. Neither the source,
     * timeline/time label, transport nor real playback may follow that
     * rejected checkpoint. The next genuine remote jump must still work. */
    @Test fun unresolvedCheckpointNeverInterruptsNativePlaybackOrTransport() {
        val id=Fixture.MOVIE
        val intent=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",id).putExtra("startTicks",80_000_000L).putExtra("resumeFromLibrary",true)
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            waitFor(scenario,"Movie did not resume and report progress"){
                val exo=playerView(it).player!!
                exo.isPlaying && exo.isCurrentMediaItemSeekable && exo.currentPosition in 7_000L..14_000L &&
                    fixture.reports.any{(path,ticks)->path.endsWith("/Playing") && ticks>=75_000_000L}
            }
            dismissFullscreenTutorial()
            waitFor(scenario,"Player window not focused"){it.window.decorView.hasWindowFocus()}
            var before=0L
            scenario.onActivity{a->
                val exo=playerView(a).player!!
                before=exo.currentPosition
                // Test-only injection into the passive reporting object.
                // ExoPlayer still reads the real, seekable synthetic movie.
                val field=PlayerActivity::class.java.getDeclaredField("playbackCheckpoint").apply{isAccessible=true}
                val checkpoint=field.get(a) as TvPlaybackCheckpoint
                checkpoint.request(55_000L,SystemClock.elapsedRealtime())
            }
            waitFor(scenario,"Playback stalled or jumped to the unconfirmed checkpoint"){
                val exo=playerView(it).player!!
                exo.isPlaying && exo.currentPosition in (before+10_000L)..(before+15_000L)
            }
            assertEquals("Unconfirmed checkpoint initiated a new source",1,fixture.negotiations.count{it.first==id})
            assertFalse("Unconfirmed playback position was sent to Jellyfin",
                fixture.reports.any{(_,ticks)->ticks in ((before+4_000L)*10_000L)..((before+16_000L)*10_000L)})
            scenario.onActivity{a->playerView(a).showController()}
            waitFor(scenario,"Time label did not reflect the live native timeline"){
                val exo=playerView(it).player!!
                val time=it.window.decorView.findViewWithTag<TextView>("player_playback_time")
                val seconds=exo.currentPosition/1000L
                time!=null && time.isShown && (seconds-1L..seconds+1L).any{second->
                    time.text.toString().startsWith("%02d:%02d /".format(second/60L,second%60L))
                }
            }
            var actual=0L
            scenario.onActivity{a->
                assertTrue("Unexpected dialog took the playback focus",a.window.decorView.hasWindowFocus())
                actual=playerView(a).player!!.currentPosition
            }
            val expected=actual+15_000L
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            waitFor(scenario,"Native forward jump followed stale checkpoint instead of actual position"){
                val exo=playerView(it).player!!
                exo.isPlaying && exo.currentPosition in (expected-1_000L)..(expected+4_000L)
            }
            waitFor(scenario,"Real seek did not reestablish a confirmed checkpoint"){
                fixture.reports.any{(path,ticks)->path.endsWith("/Progress") &&
                    ticks in ((expected-1_000L)*10_000L)..((expected+4_000L)*10_000L)}
            }
            assertEquals("Native jump renegotiated the playback session",1,fixture.negotiations.count{it.first==id})
        }
    }

    /** A finite fragmented MP4 with no sidx/mfra seek index can render a
     * frame yet ignore resume. Recover once with a VOD HLS stream allowing
     * stream copy; subsequent native seeks must never renegotiate. */
    @Test fun nonSeekableDirectEpisodeRecoversToSeekableStreamAtSavedPosition() {
        val id=Fixture.UNINDEXED_EPISODE
        fixture.resumeId=id
        fixture.resumeMs=18_000L
        val intent=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",id).putExtra("startTicks",180_000_000L).putExtra("resumeFromLibrary",true)
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            waitFor(scenario,"Nonseekable MP4 did not recover at the saved position"){
                val exo=playerView(it).player!!
                exo.isPlaying && exo.isCurrentMediaItemSeekable && exo.currentPosition in 17_000L..24_000L &&
                    fixture.reports.any{(path,ticks)->path.endsWith("/Playing") && ticks>=170_000_000L}
            }
            assertTrue("Direct MP4 was not attempted",fixture.paths.any{it.contains("/$id/stream.mp4")})
            val requests=fixture.negotiations.filter{it.first==id}.map{JSONObject(it.second)}
            assertEquals("Expected one direct and one server-stream negotiation",2,requests.size)
            assertTrue(requests.first().getBoolean("EnableDirectPlay"))
            assertFalse(requests.last().getBoolean("EnableDirectPlay"))
            assertEquals(id,requests.last().getString("MediaSourceId"))
            for(flag in listOf("EnableTranscoding","EnableDirectStream","AllowVideoStreamCopy","AllowAudioStreamCopy"))
                assertTrue(flag,requests.last().getBoolean(flag))
            assertTrue("HLS manifest not requested",fixture.paths.any{it.startsWith("/hls/stream.m3u8")})
            dismissFullscreenTutorial()
            waitFor(scenario,"Player window not focused"){it.window.decorView.hasWindowFocus()}
            for(key in listOf(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,KeyEvent.KEYCODE_MEDIA_REWIND)){
                var before=0L
                scenario.onActivity{before=playerView(it).player!!.currentPosition}
                val expected=before+(if(key==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)15_000L else -15_000L)
                instrumentation.sendKeyDownUpSync(key)
                waitFor(scenario,"Native HLS jump did not settle after fallback"){
                    val exo=playerView(it).player!!
                    exo.isPlaying && exo.currentPosition in (expected-1_000L)..(expected+4_000L)
                }
                waitFor(scenario,"Fallback seek progress not confirmed"){
                    fixture.reports.any{(path,ticks)->path.endsWith("/Progress") && ticks in ((expected-1_000L)*10_000L)..((expected+4_000L)*10_000L)}
                }
                assertEquals("Routine seek renegotiated the stream",2,fixture.negotiations.count{it.first==id})
            }
            assertFalse("Unconfirmed zero position was reported",fixture.reports.any{it.second<160_000_000L})
        }
    }

    /** Real MP4 plus Jellyfin SRT sidecars: only German Forced is automatic.
     * Off and Auto change native tracks without restarting the video source. */
    @Test fun germanForcedSubtitleIsSelectedAndManualOffIsRespected() {
        fixture.withSubtitles=true
        val id=Fixture.MOVIE
        val intent=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",id)
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            fun selectedGermanForced(a:PlayerActivity):Boolean {
                val exo=playerView(a).player!!
                return exo.currentTracks.groups.any{g->g.type==C.TRACK_TYPE_TEXT &&
                    (0 until g.length).any{i->g.isTrackSelected(i) &&
                        TvSubtitlePolicy.german(g.getTrackFormat(i).language,g.getTrackFormat(i).label) &&
                        TvSubtitlePolicy.forced(g.getTrackFormat(i).selectionFlags and C.SELECTION_FLAG_FORCED!=0,g.getTrackFormat(i).label)}}
            }
            waitFor(scenario,"German forced SRT not selected during playback"){
                playerView(it).player!!.isPlaying && selectedGermanForced(it)
            }
            waitFor(scenario,"German forced subtitle was selected but not rendered"){
                playerView(it).player!!.currentCues.cues.any{cue->cue.text?.toString()=="Deutscher Forced-Test"}
            }
            assertTrue("Wrong source-specific SRT URL",fixture.paths.any{it.contains("/$id/$id/Subtitles/4/Stream.srt")})
            fun selectMenu(index:Int) {
                scenario.onActivity{a->
                    PlayerActivity::class.java.getDeclaredMethod("showTrackMenu").apply{isAccessible=true}.invoke(a)
                    val dialog=PlayerActivity::class.java.getDeclaredField("trackDialog").apply{isAccessible=true}.get(a) as android.app.AlertDialog
                    val list=dialog.listView
                    list.performItemClick(list.getChildAt(index),index,list.adapter.getItemId(index))
                    dialog.dismiss()
                }
            }
            selectMenu(1)
            waitFor(scenario,"Manual subtitles off was overridden"){
                val exo=playerView(it).player!!
                exo.isPlaying && !exo.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)
            }
            selectMenu(0)
            waitFor(scenario,"Automatic German forced selection was not restored"){selectedGermanForced(it)}
            assertEquals("Subtitle selection renegotiated the video",1,fixture.negotiations.count{it.first==id})
        }
    }

    @Test fun missingExternalSrtDoesNotInterruptVideo() {
        fixture.withSubtitles=true
        fixture.refuseSubtitle=true
        val id=Fixture.MOVIE
        val intent=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",id)
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            waitFor(scenario,"Missing external subtitle stalled the video"){
                val exo=playerView(it).player!!
                exo.isPlaying && exo.currentPosition>=3_000L
            }
            assertTrue(fixture.paths.any{it.contains("/Subtitles/")})
            assertEquals("Missing subtitle caused new PlaybackInfo",1,fixture.negotiations.count{it.first==id})
        }
    }

    /** The server may refuse a transcode. The unindexed file still plays, so
     * neither its position nor its source may be lost over the attempt. */
    @Test fun refusedSeekableStreamKeepsDirectPlaybackRunning() {
        val id=Fixture.UNINDEXED_EPISODE
        fixture.refuseSeekable=true
        val intent=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",id)
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            waitFor(scenario,"No seekable stream was requested"){fixture.negotiations.count{it.first==id}==2}
            var before=0L
            scenario.onActivity{before=playerView(it).player!!.currentPosition}
            waitFor(scenario,"Direct playback stopped after the refused fallback"){
                val exo=playerView(it).player!!
                exo.isPlaying && exo.currentPosition>=before+3_000L
            }
            dismissFullscreenTutorial()
            waitFor(scenario,"An error dialog covers working playback"){it.window.decorView.hasWindowFocus()}
            scenario.onActivity{assertTrue("Screen may sleep during playback",playerView(it).keepScreenOn)}
            assertEquals("Fallback was requested repeatedly",2,fixture.negotiations.count{it.first==id})
            assertFalse("Unexpected stopped session",fixture.reports.any{it.first.endsWith("/Stopped")})
        }
    }

    /** Media3's previous button restarts the title. Progress reporting must
     * follow it instead of holding on to the earlier position. */
    @Test fun nativeRestartIsReportedAsNewProgress() {
        val intent=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",Fixture.MOVIE).putExtra("startTicks",300_000_000L)
        fixture.resumeId=Fixture.MOVIE
        fixture.resumeMs=30_000L
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            waitFor(scenario,"No confirmed resume position reported"){fixture.reports.any{it.first.endsWith("/Playing") && it.second>=290_000_000L}}
            scenario.onActivity{a->
                playerView(a).showController()
                assertTrue(playerView(a).findViewById<View>(androidx.media3.ui.R.id.exo_prev).performClick())
            }
            waitFor(scenario,"Restart was not reported to Jellyfin"){
                fixture.reports.any{(path,ticks)->path.endsWith("/Progress") && ticks in 0L..50_000_000L}
            }
        }
    }

    /** Exercise real D-pad input, not a programmatic click on a jump button.
     * Pause after confirmed resume so one-second and 15-second targets can
     * be checked exactly, independent of how fast the CI emulator renders. */
    private fun exerciseRemoteSeek(id:String) {
        fixture.resumeId=id
        val intent=Intent(context,PlayerActivity::class.java)
            .putExtra("server",fixture.url).putExtra("userId",Fixture.USER).putExtra("token","test-token")
            .putExtra("itemId",id).putExtra("startTicks",80_000_000L)
        ActivityScenario.launch<PlayerActivity>(intent).use { scenario ->
            waitFor(scenario,"No confirmed resume position reported"){fixture.reports.any{it.first.endsWith("/Playing") && it.second>=75_000_000L}}
            dismissFullscreenTutorial()
            waitFor(scenario,"Player window not focused"){it.window.decorView.hasWindowFocus()}
            val scrubbed=CopyOnWriteArrayList<Long>()
            scenario.onActivity{a->
                playerView(a).player!!.pause()
                timeBar(a).addListener(object:TimeBar.OnScrubListener{
                    override fun onScrubStart(timeBar:TimeBar,position:Long){scrubbed.add(position)}
                    override fun onScrubMove(timeBar:TimeBar,position:Long){scrubbed.add(position)}
                    override fun onScrubStop(timeBar:TimeBar,position:Long,canceled:Boolean){}
                })
                playerView(a).hideController()
            }
            waitFor(scenario,"Controller did not reach hidden state"){!playerView(it).isControllerFullyVisible}
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            var focusState=""
            waitFor(scenario,"First Down did not focus the timeline without a jump"){
                val bar=timeBar(it)
                val state="controller=${playerView(it).isControllerFullyVisible} barShown=${bar.isShown} barEnabled=${bar.isEnabled} barFocusable=${bar.isFocusable} barFocused=${bar.hasFocus()} focus=${it.currentFocus?.javaClass?.simpleName} playerSeekable=${playerView(it).player?.isCurrentMediaItemSeekable}"
                if(state!=focusState){focusState=state;android.util.Log.d("VelarisReleaseQA",state)}
                bar.isShown && bar.hasFocus()
            }
            // Up to the center transport, then directly back down without a click.
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
            waitFor(scenario,"Up did not return to Play/Pause"){
                playerView(it).findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.hasFocus()==true
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            waitFor(scenario,"Down from Play/Pause did not focus the timeline"){timeBar(it).hasFocus()}
            if(id==Fixture.EPISODE)snapshot("timeline")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertTrue("D-pad did not produce two scrub positions",scrubbed.size>=2)
            assertEquals("Timeline must advance by exactly one second",1000L,scrubbed[1]-scrubbed[0])
            val desired=scrubbed.last()
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor(scenario,"Timeline seek never became ready"){
                val exo=playerView(it).player!!
                exo.playbackState==Player.STATE_READY && kotlin.math.abs(exo.currentPosition-desired)<=350L
            }
            waitFor(scenario,"Timeline seek was not confirmed by playback reporting"){
                fixture.reports.any{(_,ticks)->kotlin.math.abs(ticks-desired*10_000L)<=3_500_000L}
            }
            // Hardware transport keys share the exact same guarded path as
            // the two visible ±15s controls. Check both directions and ensure
            // a routine seek never negotiates a new Jellyfin session.
            fun jump(key:Int,expected:Long){
                val started=SystemClock.elapsedRealtime()
                instrumentation.sendKeyDownUpSync(key)
                waitFor(scenario,"15s jump did not become ready"){
                    val exo=playerView(it).player!!
                    exo.playbackState==Player.STATE_READY && kotlin.math.abs(exo.currentPosition-expected)<=350L
                }
                waitFor(scenario,"15s jump was not reported"){
                    fixture.reports.any{(_,ticks)->kotlin.math.abs(ticks-expected*10_000L)<=3_500_000L}
                }
                val duration=SystemClock.elapsedRealtime()-started
                android.util.Log.i("VelarisReleaseQA","fixture seek ready in ${duration}ms")
                assertTrue("Local fixture seek took too long: ${duration}ms",duration<10_000L)
            }
            jump(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,desired+15_000L)
            jump(KeyEvent.KEYCODE_MEDIA_REWIND,desired)
            assertEquals("Routine seeks renegotiated the playback URL",1,
                fixture.paths.count{it.substringBefore('?')=="/Items/$id/PlaybackInfo"})
            assertFalse("Resume/seek reported start at zero",fixture.reports.any{it.second<70_000_000L})
        }
    }

    /** Tiny HTTP fixture with real byte-range MP4/MKV and VOD HLS responses. */

    private class Fixture(private val video:ByteArray,private val seekMedia:Map<String,ByteArray>):AutoCloseable {
        companion object {
            val USER="1".repeat(32)
            val MOVIE="2".repeat(32)
            val SERIES="3".repeat(32)
            val SEASON="4".repeat(32)
            val EPISODE="5".repeat(32)
            val EPISODE2="6".repeat(32)
            val SEASON2="7".repeat(32)
            val MP4_EPISODE="8".repeat(32)
            val UNINDEXED_EPISODE="9".repeat(32)
        }
        private val server=ServerSocket(0,20,java.net.InetAddress.getByName("127.0.0.1"))
        private val worker=Executors.newCachedThreadPool()
        val url="http://127.0.0.1:${server.localPort}"
        val paths=CopyOnWriteArrayList<String>()
        val reports=CopyOnWriteArrayList<Pair<String,Long>>()
        val negotiations=CopyOnWriteArrayList<Pair<String,String>>()
        @Volatile var resumeId=""
        @Volatile var resumeMs=8_000L
        @Volatile var refuseSeekable=false
        @Volatile var withSubtitles=false
        @Volatile var refuseSubtitle=false
        init {
            worker.execute {
                while(!server.isClosed) {
                    val socket=runCatching{server.accept()}.getOrNull() ?: break
                    worker.execute{runCatching{serve(socket)};runCatching{socket.close()}}
                }
            }
        }
        private fun dto(id:String,type:String,name:String):JSONObject=JSONObject().put("Id",id).put("Type",type)
            .put("Name",name).put("SortName",name).put("RunTimeTicks",if(id==MP4_EPISODE)1_200_000_000L else 600_000_000L)
            .put("UserData",JSONObject().put("PlaybackPositionTicks",if(id==resumeId)resumeMs*10_000L else if(id==MOVIE)80_000_000L else 0L)
                .put("Played",false).put("LastPlayedDate","2026-01-01T10:00:00Z"))
        private fun page(vararg items:JSONObject)=JSONObject().put("Items",JSONArray(items.toList())).put("TotalRecordCount",items.size)
        private fun serve(socket:Socket) {
            socket.soTimeout=5000
            val input=socket.getInputStream().bufferedReader()
            val first=input.readLine() ?: return
            val requested=first.split(" ").getOrNull(1) ?: return
            paths.add(requested)
            val path=requested.substringBefore('?')
            val headers=mutableMapOf<String,String>()
            while(true){val line=input.readLine() ?: break;if(line.isEmpty())break
                headers[line.substringBefore(':').lowercase()]=line.substringAfter(':').trim()}
            val length=headers["content-length"]?.toIntOrNull() ?: 0
            val chars=CharArray(length)
            var offset=0
            while(offset<length){val n=input.read(chars,offset,length-offset);if(n<0)break;offset+=n}
            val body=String(chars,0,offset)
            if(path.startsWith("/hls/")){
                val data=seekMedia[path.removePrefix("/")]
                if(data==null){write(socket,404,byteArrayOf(),"application/octet-stream");return}
                write(socket,200,data,if(path.endsWith(".m3u8"))"application/vnd.apple.mpegurl" else "video/mp2t");return
            }
            if(path.contains("/Subtitles/") && path.endsWith("/Stream.srt")){
                if(refuseSubtitle){write(socket,404,byteArrayOf(),"text/plain");return}
                val cue=if(path.endsWith("/4/Stream.srt"))"Deutscher Forced-Test" else "Andere Spur"
                val subtitle="1\n00:00:00,000 --> 00:00:12,000\n$cue\n\n"
                write(socket,200,subtitle.toByteArray(Charsets.UTF_8),"application/x-subrip");return
            }
            if(path.startsWith("/Videos/") && path.contains("/stream.")){
                val bytes=when {
                    path.contains("/$MP4_EPISODE/")->seekMedia.getValue("series-long-gop.mp4")
                    path.contains("/$UNINDEXED_EPISODE/")->seekMedia.getValue("silent-unindexed.mp4")
                    path.endsWith(".mkv")->seekMedia.getValue("silent.mkv")
                    else->video
                }
                if(path.contains("/$MP4_EPISODE/"))Thread.sleep(150L)
                val range=headers["range"]
                val start=range?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                val end=(range?.substringAfter('-')?.toIntOrNull() ?: (bytes.size-1)).coerceAtMost(bytes.size-1)
                if(start !in 0..end){write(socket,416,byteArrayOf(),"application/octet-stream");return}
                val slice=bytes.copyOfRange(start,end+1)
                val extra=if(range!=null)"Content-Range: bytes $start-$end/${bytes.size}\r\n" else ""
                write(socket,if(range!=null)206 else 200,slice,if(path.endsWith(".mkv"))"video/x-matroska" else "video/mp4","Accept-Ranges: bytes\r\n"+extra)
                return
            }
            if(path.startsWith("/Sessions/Playing")){
                val position=runCatching{JSONObject(body).optLong("PositionTicks",-1)}.getOrDefault(-1)
                reports.add(path to position)
                write(socket,204,byteArrayOf(),"application/json");return
            }
            if(path.contains("/Images/")){write(socket,404,byteArrayOf(),"application/json");return}
            val series=dto(SERIES,"Series","Sehr langer Serientitel für die Prüfung der Velaris-Oberfläche")
            val movie=dto(MOVIE,"Movie","Stummer Testfilm")
            val season=dto(SEASON,"Season","Staffel 1").put("IndexNumber",1)
            val season2=dto(SEASON2,"Season","Staffel 2").put("IndexNumber",2)
            val ep=dto(EPISODE,"Episode","Eine sehr lange Episodenbezeichnung für den UI-Test")
                .put("SeasonId",SEASON).put("SeriesId",SERIES).put("ParentIndexNumber",1).put("IndexNumber",1).apply{
                    optJSONObject("UserData")?.remove("LastPlayedDate")
                }
            val ep2=dto(EPISODE2,"Episode","Zweite Folge").put("SeasonId",SEASON2).put("SeriesId",SERIES)
                .put("ParentIndexNumber",2).put("IndexNumber",1).apply{
                    optJSONObject("UserData")?.put("Played",true)?.put("LastPlayedDate","2026-12-30T16:00:00Z")
                }
            val mp4Episode=dto(MP4_EPISODE,"Episode","MP4 Lang-GOP Testfolge")
                .put("SeasonId",SEASON2).put("SeriesId",SERIES).put("ParentIndexNumber",2).put("IndexNumber",2)
            val unindexedEpisode=dto(UNINDEXED_EPISODE,"Episode","MP4 ohne Seek-Index")
                .put("SeasonId",SEASON2).put("SeriesId",SERIES).put("ParentIndexNumber",2).put("IndexNumber",3)
            val response=when {
                path.endsWith("/PlaybackInfo") -> {
                    val playing=path.removeSuffix("/PlaybackInfo").substringAfterLast('/')
                    negotiations.add(playing to body)
                    val request=JSONObject(body)
                    val unindexedFallback=playing==UNINDEXED_EPISODE && !request.optBoolean("EnableDirectPlay",true) && !refuseSeekable
                    val source=JSONObject().put("Id",playing)
                        .put("Container",if(playing==EPISODE2)"mkv" else "mp4")
                        .put("SupportsDirectPlay",playing!=EPISODE && !unindexedFallback)
                        .put("RunTimeTicks",if(playing==MP4_EPISODE)1_200_000_000L else 600_000_000L).put("IsInfiniteStream",false)
                    if(playing==MOVIE && withSubtitles) {
                        fun subtitle(index:Int,language:String,forced:Boolean,title:String)=JSONObject()
                            .put("Type","Subtitle").put("Codec","subrip").put("Index",index)
                            .put("Language",language).put("IsExternal",true).put("IsForced",forced).put("Title",title)
                        source.put("MediaStreams",JSONArray()
                            .put(subtitle(2,"deu",false,"Deutsch komplett"))
                            .put(subtitle(3,"eng",true,"English Forced"))
                            .put(subtitle(4,"deu",true,"Deutsch Forced")))
                    }
                    if(playing==EPISODE || playing==EPISODE2 || unindexedFallback)
                        source.put("TranscodingUrl","/hls/stream.m3u8")
                    JSONObject().put("PlaySessionId","fixture-session").put("MediaSources",JSONArray().put(source))
                }
                path.endsWith("/Seasons")->page(season,season2)
                path.endsWith("/Episodes")->page(ep,ep2)
                path.endsWith("/Resume")->page()
                path.endsWith("/Latest")->JSONArray().put(series)
                path.endsWith("/Views")->page()
                path.endsWith("/Me")->JSONObject().put("Id",USER)
                path.startsWith("/MediaSegments/")->JSONArray()
                path.endsWith("/$MOVIE")->movie
                path.endsWith("/$SERIES")->series
                path.endsWith("/$EPISODE")->ep
                path.endsWith("/$EPISODE2")->ep2
                path.endsWith("/$MP4_EPISODE")->mp4Episode
                path.endsWith("/$UNINDEXED_EPISODE")->unindexedEpisode
                path.endsWith("/Similar")->page()
                else->page(series)
            }
            write(socket,200,response.toString().toByteArray(Charsets.UTF_8),"application/json")
        }
        private fun write(socket:Socket,status:Int,body:ByteArray,type:String,extra:String="") {
            val reason=when(status){200->"OK";206->"Partial Content";204->"No Content";404->"Not Found";else->"Range Not Satisfiable"}
            val output=socket.getOutputStream()
            output.write(("HTTP/1.1 $status $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n"+extra+"\r\n").toByteArray())
            output.write(body);output.flush()
        }
        override fun close(){server.close();worker.shutdownNow()}
    }
}
