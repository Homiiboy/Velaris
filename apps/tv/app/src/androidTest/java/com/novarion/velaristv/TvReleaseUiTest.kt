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
        fixture=Fixture(video)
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

    /** Tiny HTTP fixture with real byte-range MP4 responses. */
    private class Fixture(private val video:ByteArray):AutoCloseable {
        companion object {
            val USER="1".repeat(32)
            val MOVIE="2".repeat(32)
            val SERIES="3".repeat(32)
            val SEASON="4".repeat(32)
            val EPISODE="5".repeat(32)
            val EPISODE2="6".repeat(32)
            val SEASON2="7".repeat(32)
        }
        private val server=ServerSocket(0,20,java.net.InetAddress.getByName("127.0.0.1"))
        private val worker=Executors.newCachedThreadPool()
        val url="http://127.0.0.1:${server.localPort}"
        val paths=CopyOnWriteArrayList<String>()
        val reports=CopyOnWriteArrayList<Pair<String,Long>>()
        init {
            worker.execute {
                while(!server.isClosed) {
                    val socket=runCatching{server.accept()}.getOrNull() ?: break
                    worker.execute{runCatching{serve(socket)};runCatching{socket.close()}}
                }
            }
        }
        private fun dto(id:String,type:String,name:String):JSONObject=JSONObject().put("Id",id).put("Type",type)
            .put("Name",name).put("SortName",name).put("RunTimeTicks",600_000_000L)
            .put("UserData",JSONObject().put("PlaybackPositionTicks",if(id==MOVIE)80_000_000L else 0L)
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
            if(path.startsWith("/Videos/") && path.contains("/stream.")){
                val range=headers["range"]
                val start=range?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                val end=(range?.substringAfter('-')?.toIntOrNull() ?: (video.size-1)).coerceAtMost(video.size-1)
                if(start !in 0..end){write(socket,416,byteArrayOf(),"application/octet-stream");return}
                val slice=video.copyOfRange(start,end+1)
                val extra=if(range!=null)"Content-Range: bytes $start-$end/${video.size}\r\n" else ""
                write(socket,if(range!=null)206 else 200,slice,"video/mp4","Accept-Ranges: bytes\r\n"+extra)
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
            val response=when {
                path.endsWith("/PlaybackInfo") -> JSONObject().put("PlaySessionId","fixture-session")
                    .put("MediaSources",JSONArray().put(JSONObject().put("Id",MOVIE).put("Container","mp4")
                        .put("SupportsDirectPlay",true).put("RunTimeTicks",600_000_000L).put("IsInfiniteStream",false)))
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
