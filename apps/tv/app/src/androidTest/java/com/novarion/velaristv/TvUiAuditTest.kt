package com.novarion.velaristv

import android.content.Context
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/** Opens every menu of the TV app with long titles, scrolls through it and
 * reports text that is cut off, controls outside the screen and overlapping
 * elements. Findings are also written for the CI script, see RELEASE_QA.md. */
@RunWith(AndroidJUnit4::class)
class TvUiAuditTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private lateinit var server:CatalogServer
    private val findings=linkedSetOf<String>()

    @Before fun init() {
        server=CatalogServer()
        instrumentation.setInTouchMode(false)
        val profiles=JSONArray((1..5).map{index->
            JSONObject().put("id","p$index").put("server",server.url).put("userId",if(index==1)USER else "$index".repeat(32))
                .put("token","test-token").put("name",if(index==2)"Maximilian-Alexander der Große" else "Profil $index").put("avatar",index%4)
        })
        context.getSharedPreferences("velaris_tv",Context.MODE_PRIVATE).edit().clear()
            .putString("server_url",server.url).putString("user_id",USER).putString("access_token","test-token")
            .putString("active_profile_name","Profil 1").putString("velaris_profiles",profiles.toString())
            .putString("search_history_$USER","Dune|$LONG")
            .putBoolean("startup_animation",false).putBoolean("ui_animations",false)
            .putBoolean("auto_hero",false).putBoolean("player_preload",false).commit()
    }

    @After fun close() {server.close()}

    private fun views(root:View):Sequence<View> = sequence {
        yield(root)
        if(root is ViewGroup)for(i in 0 until root.childCount)yieldAll(views(root.getChildAt(i)))
    }

    private fun ancestors(view:View):Sequence<View> = generateSequence(view.parent as? View){it.parent as? View}

    private fun opaque(view:View)=view.isShown && view.alpha>.05f && ancestors(view).all{it.alpha>.05f}

    private fun visible(view:View):Rect? = Rect().takeIf{view.getGlobalVisibleRect(it) && it.width()>1 && it.height()>1}

    private fun name(view:View):String {
        val text=(view as? TextView)?.text?.toString().orEmpty().ifBlank{view.contentDescription?.toString().orEmpty()}
        return "${view.javaClass.simpleName.ifBlank{"View"}} „${text.replace('\n',' ').take(44)}“"
    }

    private fun inspect(screen:String,root:View) {
        val window=Rect(0,0,root.width,root.height)
        val items=views(root).filter{opaque(it) && it.width>0 && it.height>0 &&
            (it.isFocusable && it !is RecyclerView && it !is ScrollView && it !is HorizontalScrollView ||
                it is TextView && it.text.isNotBlank())}.toList()
        for(view in items) {
            if(visible(view)==null)continue
            if(view is TextView && view.text.isNotBlank()) {
                val layout=view.layout ?: continue
                val lines=minOf(layout.lineCount,view.maxLines.takeIf{it>0} ?: layout.lineCount).coerceAtLeast(1)
                val needed=layout.getLineBottom(lines-1)-layout.getLineTop(0)
                val available=view.height-view.compoundPaddingTop-view.compoundPaddingBottom
                if(needed>available+2)findings.add("$screen: Text in der Höhe abgeschnitten ($needed statt $available px): ${name(view)}")
                val ellipsis=(0 until lines).any{layout.getEllipsisCount(it)>0}
                // Titles and search terms may be shortened, fixed labels may not.
                if(view is Button && ellipsis && view.text.length<=40)findings.add("$screen: Beschriftung gekürzt: ${name(view)}")
                if(!ellipsis && layout.getLineEnd(lines-1)<view.text.length && view.ellipsize==null)
                    findings.add("$screen: Text endet ohne Auslassungspunkte: ${name(view)}")
            }
            val scrolls=ancestors(view).any{it is ScrollView || it is RecyclerView || it is HorizontalScrollView}
            val place=IntArray(2).also{view.getLocationInWindow(it)}
            val bounds=Rect(place[0],place[1],place[0]+view.width,place[1]+view.height)
            val sideways=ancestors(view).any{it is RecyclerView || it is HorizontalScrollView}
            if(!sideways && (bounds.left< -1 || bounds.right>window.right+1))
                findings.add("$screen: seitlich außerhalb des Bildschirms: ${name(view)}")
            if(!scrolls && (bounds.top< -1 || bounds.bottom>window.bottom+1))
                findings.add("$screen: oben oder unten außerhalb des Bildschirms: ${name(view)}")
        }
        val header=root.findViewWithTag<View>("tv_header")
        fun inHeader(view:View)=header!=null && (view===header || ancestors(view).any{it===header})
        // A poster card draws its own badge and caption on top of the artwork.
        fun card(view:View)=(sequenceOf(view)+ancestors(view)).lastOrNull{it.isFocusable && it !is ScrollView && it !is RecyclerView && it !is HorizontalScrollView}
        val rects=items.mapNotNull{view->visible(view)?.let{Triple(view,it,card(view))}}
        for(i in rects.indices)for(j in i+1 until rects.size) {
            val (a,ra,cardA)=rects[i];val (b,rb,cardB)=rects[j]
            if(cardA!=null && cardA===cardB)continue
            // Home content is meant to slide below the translucent header.
            if(inHeader(a)!=inHeader(b))continue
            if(ancestors(a).any{it===b} || ancestors(b).any{it===a})continue
            val width=minOf(ra.right,rb.right)-maxOf(ra.left,rb.left)
            val height=minOf(ra.bottom,rb.bottom)-maxOf(ra.top,rb.top)
            if(width>3 && height>3)findings.add("$screen: Überlappung ${width}x$height px: ${name(a)} mit ${name(b)}")
        }
    }

    private fun waitFor(scenario:ActivityScenario<MainActivity>,message:String,condition:(MainActivity)->Boolean) {
        val until=SystemClock.elapsedRealtime()+25_000
        while(SystemClock.elapsedRealtime()<until) {
            var done=false
            scenario.onActivity{done=condition(it)}
            if(done)return
            SystemClock.sleep(120)
        }
        // Keep going, so that one run reports every page that has a problem.
        findings.add("Seite nicht geladen: $message")
    }

    private fun hasText(activity:MainActivity,text:String)=
        views(activity.window.decorView).any{it is TextView && it.isShown && it.text.contains(text)}

    /** Inspect the page at the top and after every screenful. */
    private fun audit(scenario:ActivityScenario<MainActivity>,screen:String) {
        instrumentation.waitForIdleSync();SystemClock.sleep(350)
        var position=0
        for(step in 0 until 14) {
            var more=false
            scenario.onActivity{activity->
                val content=activity.findViewById<ViewGroup>(android.R.id.content)
                inspect(screen,content)
                val scroll=views(content).filterIsInstance<ScrollView>().filter{it.isShown && it.canScrollVertically(1)}
                    .maxByOrNull{it.width*it.height}
                if(scroll!=null) {
                    position=scroll.scrollY+scroll.height*3/4
                    scroll.scrollTo(0,position)
                    more=true
                }
            }
            if(!more)return
            instrumentation.waitForIdleSync();SystemClock.sleep(260)
        }
    }

    private fun open(scenario:ActivityScenario<MainActivity>,method:String,vararg args:Any) = scenario.onActivity{activity->
        val target=MainActivity::class.java.declaredMethods.first{it.name==method && it.parameterTypes.size>=args.size}
        target.isAccessible=true
        target.invoke(activity,*(args.toList()+target.parameterTypes.drop(args.size).map{if(it==Boolean::class.javaPrimitiveType)false else null}).toTypedArray())
    }

    private fun publish() {
        val descriptors=instrumentation.uiAutomation.executeShellCommandRw("dd of=/data/local/tmp/velaris-ui-audit.txt")
        ParcelFileDescriptor.AutoCloseOutputStream(descriptors[1]).use{
            it.write(findings.joinToString("\n").ifBlank{"OK"}.toByteArray())
        }
        ParcelFileDescriptor.AutoCloseInputStream(descriptors[0]).use{it.readBytes()}
    }

    @Test fun everyMenuShowsCompleteAndSeparatedContent() {
        // Publish what was found so far even if a later page does not open.
        try {walkThroughMenus()} catch(error:Throwable) {
            findings.add("Prüfung abgebrochen: $error (${error.stackTrace.filter{it.className.contains("velaris")}.take(3).joinToString()})")
            throw error
        } finally {publish()}
        assertTrue(findings.joinToString("\n"),findings.isEmpty())
    }

    private fun walkThroughMenus() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor(scenario,"Profiles did not load"){hasText(it,"Maximilian-Alexander")}
            audit(scenario,"Profilauswahl")
            open(scenario,"showHome")
            waitFor(scenario,"Home did not finish"){activity->
                views(activity.window.decorView).any{it.tag=="velaris_home_complete"}
            }
            audit(scenario,"Startseite")
            open(scenario,"showLibrary","Filme","Movie")
            waitFor(scenario,"Library did not load"){hasText(it,"Seite 1/")}
            audit(scenario,"Filme")
            open(scenario,"showLibrary","Sammlungen","BoxSet")
            waitFor(scenario,"Collections did not load"){hasText(it,"Seite 1/")}
            audit(scenario,"Sammlungen")
            open(scenario,"showCollection",BOX)
            waitFor(scenario,"Collection did not load"){hasText(it,"Nach Erscheinungsjahr")}
            audit(scenario,"Sammlung")
            open(scenario,"showFavorites")
            waitFor(scenario,"Favorites did not load"){hasText(it,"Seite 1/")}
            audit(scenario,"Meine Liste")
            open(scenario,"showDetails",id(2))
            waitFor(scenario,"Details did not load"){hasText(it,"AUF VELARIS")}
            audit(scenario,"Filmdetails")
            open(scenario,"showSeries",id(1))
            waitFor(scenario,"Series did not load"){hasText(it,"Zufällige Folge")}
            audit(scenario,"Serie")
            open(scenario,"showSearch")
            waitFor(scenario,"Search did not open"){hasText(it,"ZULETZT GESUCHT")}
            audit(scenario,"Suche")
            scenario.onActivity{activity->
                views(activity.window.decorView).filterIsInstance<android.widget.EditText>().first().setText("Dune")
            }
            waitFor(scenario,"Suggestions did not load"){hasText(it,"VORSCHLÄGE")}
            audit(scenario,"Suchvorschläge")
            for((method,label) in listOf("showSettingsDialog" to "Einstellungen","showAppearanceSettings" to "Darstellung",
                "showHomeRowSettings" to "Startseite anpassen","showPlaybackSettings" to "Wiedergabe",
                "showSubtitleSizeSettings" to "Untertitelgröße","showCreateProfile" to "Profil hinzufügen",
                "showLogin" to "Anmeldung","showServer" to "Serveradresse")) {
                open(scenario,method)
                audit(scenario,label)
            }
        }
    }

    companion object {
        private val USER="1".repeat(32)
        private val BOX="b".repeat(32)
        private const val LONG="Die außergewöhnlich lange Donaudampfschifffahrtsgesellschaft und der geheimnisvolle Kapitänsmützenfund"
        private fun id(index:Int)="%032x".format(index+4096)
    }

    private class CatalogServer:AutoCloseable {
        private val socket=ServerSocket(0,20,java.net.InetAddress.getByName("127.0.0.1"))
        private val worker=Executors.newCachedThreadPool()
        val url="http://127.0.0.1:${socket.localPort}"
        init {
            worker.execute {
                while(!socket.isClosed) {
                    val client=runCatching{socket.accept()}.getOrNull() ?: break
                    worker.execute{runCatching{serve(client)};runCatching{client.close()}}
                }
            }
        }
        private val overview="Ein ausführlicher Beschreibungstext, der über mehrere Zeilen läuft und zeigt, wie sich die Oberfläche verhält. ".repeat(4)
        private fun item(index:Int,type:String=if(index%3==1)"Series" else "Movie",key:String=id(index)):JSONObject {
            val title=listOf("Alien",LONG,"Dune","Der Herr der Ringe: Die Gefährten","Heat")[index%5]
            return JSONObject().put("Id",key).put("Type",type).put("Name",title).put("SortName","%02d".format(index))
                .put("ProductionYear",2000+index).put("CommunityRating",8.4).put("RunTimeTicks",85_200_000_000L).put("Overview",overview)
                .put("Genres",JSONArray(listOf("Science-Fiction","Abenteuer","Action")))
                .put("UserData",JSONObject().put("Played",index%4==3).put("IsFavorite",index%2==0)
                    .put("PlaybackPositionTicks",if(index%4==2)36_000_000_000L else 0L))
                .put("MediaSources",JSONArray().put(JSONObject().put("MediaStreams",JSONArray()
                    .put(JSONObject().put("Type","Video").put("Width",3840).put("Height",2160).put("VideoRangeType","DolbyVision"))
                    .put(JSONObject().put("Type","Audio").put("Channels",6)).put(JSONObject().put("Type","Subtitle")))))
        }
        private fun episode(season:Int,index:Int)=item(index,"Episode",id(season*100+index)).put("SeriesName",LONG)
            .put("SeriesId",id(1)).put("SeasonId",id(900+season)).put("ParentIndexNumber",season).put("IndexNumber",index)
        private fun page(items:List<JSONObject>,query:String):JSONObject {
            val start=Regex("StartIndex=(\\d+)").find(query)?.groupValues?.get(1)?.toInt() ?: 0
            return JSONObject().put("Items",JSONArray(items.drop(start))).put("TotalRecordCount",items.size)
        }
        private fun serve(client:Socket) {
            client.soTimeout=5000
            val input=client.getInputStream().bufferedReader()
            val requested=input.readLine()?.split(" ")?.getOrNull(1) ?: return
            while(true)if(input.readLine().isNullOrEmpty())break
            val path=requested.substringBefore('?');val query=requested.substringAfter('?',"")
            val catalog=(0 until 24).map{item(it)}
            val last=path.substringAfterLast('/')
            val body:String?=when {
                path.contains("/Images/") -> null
                path.endsWith("/Me") -> JSONObject().put("Id",USER).toString()
                path.endsWith("/Views") -> page(emptyList(),query).toString()
                path.endsWith("/Genres") -> page(listOf("Action","Science-Fiction").map{JSONObject().put("Id",it).put("Name",it)},query).toString()
                path.endsWith("/Latest") -> JSONArray(catalog).toString()
                path.endsWith("/Resume") -> page(listOf(episode(1,2),catalog[2],catalog[6]),query).toString()
                path.endsWith("/Seasons") -> page((1..3).map{item(it,"Season",id(900+it)).put("Name","Staffel $it").put("IndexNumber",it)},query).toString()
                path.endsWith("/Episodes") -> page((1..3).flatMap{season->(1..5).map{episode(season,it)}},query).toString()
                last==BOX -> item(1,"BoxSet",BOX).toString()
                catalog.any{it.optString("Id")==last} -> catalog.first{it.optString("Id")==last}.toString()
                query.contains("IncludeItemTypes=BoxSet") -> page((1..7).map{item(it,"BoxSet",if(it==1)BOX else id(800+it))},query).toString()
                query.contains("IncludeItemTypes=Movie&") -> page(catalog.filter{it.optString("Type")=="Movie"},query).toString()
                else -> page(catalog,query).toString()
            }
            val bytes=body.orEmpty().toByteArray()
            client.getOutputStream().apply {
                write(("HTTP/1.1 ${if(body==null)"404 Not Found" else "200 OK"}\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
                write(bytes);flush()
            }
        }
        override fun close(){socket.close();worker.shutdownNow()}
    }
}
