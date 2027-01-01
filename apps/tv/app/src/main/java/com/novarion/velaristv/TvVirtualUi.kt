package com.novarion.velaristv

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Fixed-height outer slots keep ScrollView geometry stable. The actual views
 * exist only near the viewport. A focused slot is never evicted. */
internal class TvVirtualSlot(context: Context, private val manager: TvVirtualViewport,
                             private val create: () -> View) : FrameLayout(context) {
    private var mounted: View? = null
    private var railState: Parcelable? = null
    private var focusRequest = false
    init {
        clipChildren=false
        clipToPadding=false
        isFocusable=false
        descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        manager.register(this)
    }
    override fun onDetachedFromWindow() {
        manager.unregister(this)
        super.onDetachedFromWindow()
        unmount(force=true)
    }
    private fun recycler(view: View?): TvMediaRecycler? {
        if(view is TvMediaRecycler)return view
        if(view is ViewGroup)for(i in 0 until view.childCount)recycler(view.getChildAt(i))?.let{return it}
        return null
    }
    fun mount(): Boolean {
        if(mounted!=null || !isAttachedToWindow)return false
        val child=create()
        mounted=child
        addView(child,LayoutParams(-1,-1))
        recycler(child)?.layoutManager?.let { lm -> railState?.let { lm.onRestoreInstanceState(it) } }
        return true
    }
    fun unmount(force: Boolean = false): Boolean {
        val child=mounted ?: return false
        if(!force && (hasFocus() || focusRequest))return false
        recycler(child)?.let { rv ->
            railState=rv.layoutManager?.onSaveInstanceState()
            rv.stopScroll()
            rv.adapter=null
            rv.recycledViewPool.clear()
        }
        removeView(child)
        mounted=null
        return true
    }
    /** Called with an exact id when returning from Details or restoring a page. */
    fun focusMedia(id: String) {
        if(!isAttachedToWindow)return
        focusRequest=true
        mount()
        val rail=recycler(mounted)
        if(rail!=null) {
            rail.focusMedia(id) { focusRequest=false;manager.schedule() }
        } else {
            post {
                if(isAttachedToWindow) {
                    val card=findViewWithTag<View>("velaris_media_$id")
                    card?.requestFocus()
                }
                focusRequest=false
                manager.schedule()
            }
        }
        postDelayed({focusRequest=false;manager.schedule()},700L)
    }
}

/** At most two new vertical slots per frame. Far rows release their children
 * and bitmaps, but retain their logical place and horizontal scroll state. */
internal class TvVirtualViewport(private val activity: Activity) {
    private val slots=linkedSetOf<TvVirtualSlot>()
    private val handler=Handler(Looper.getMainLooper())
    private var scheduled=false
    private var closed=false
    private val decor get()=activity.window.decorView
    private val scroll=ViewTreeObserver.OnScrollChangedListener { schedule() }
    private val layout=ViewTreeObserver.OnGlobalLayoutListener { schedule() }
    private val scanTask=Runnable { scheduled=false;scan() }
    fun start() {
        decor.viewTreeObserver.addOnGlobalLayoutListener(layout)
        decor.viewTreeObserver.addOnScrollChangedListener(scroll)
    }
    fun register(slot:TvVirtualSlot){if(!closed){slots.add(slot);schedule()}}
    fun unregister(slot:TvVirtualSlot){slots.remove(slot)}
    fun schedule() {
        if(!closed && !scheduled && slots.isNotEmpty()){
            scheduled=true
            handler.postDelayed(scanTask,16L)
        }
    }
    private fun scan() {
        if(closed)return
        val h=decor.height
        if(h<=0)return
        val coords=IntArray(2)
        val nearby=mutableListOf<Pair<TvVirtualSlot,Int>>()
        slots.toList().forEach { slot ->
            if(!slot.isAttachedToWindow || slot.height<=0)return@forEach
            if(!slot.isShown){slot.unmount();return@forEach}
            slot.getLocationInWindow(coords)
            val distance=TvVirtualUiPolicy.verticalDistance(coords[1],slot.height,h)
            if(TvVirtualUiPolicy.shouldMount(distance,h) || slot.hasFocus())nearby.add(slot to distance)
            else if(TvVirtualUiPolicy.shouldEvict(distance,h))slot.unmount()
        }
        var mounted=0
        for((slot,_) in nearby.sortedBy{it.second}) {
            if(slot.mount() && ++mounted>=2){schedule();break}
        }
    }
    fun close() {
        closed=true
        handler.removeCallbacksAndMessages(null)
        val observer=decor.viewTreeObserver
        if(observer.isAlive){observer.removeOnScrollChangedListener(scroll);observer.removeOnGlobalLayoutListener(layout)}
        slots.toList().forEach{it.unmount(force=true)}
        slots.clear()
    }
}

internal object TvVirtualUiPolicy {
    fun verticalDistance(top: Int, height: Int, viewport: Int)=maxOf(0,-top-height,top-viewport)
    fun shouldMount(distance:Int,viewport:Int)=viewport>0 && distance<=viewport
    // Hysteresis prevents rebuilding a row repeatedly around one boundary.
    fun shouldEvict(distance:Int,viewport:Int)=viewport>0 && distance>viewport*2
}

/** Native horizontal RecyclerView supplies focusSearch beyond mounted
 * children. Only individual visible/nearby cards are bound. */
internal class TvMediaRecycler(context:Context, private val ids:List<String>,
                               cardWidth:Int,cardHeight:Int,gap:Int,
                               private val factory:(Int)->View):RecyclerView(context) {
    private class Holder(val frame:FrameLayout):RecyclerView.ViewHolder(frame)
    /** Cards may grow upwards and downwards on focus, but must not slide
     * below the arrow buttons at both ends of the row. */
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        clipBounds=android.graphics.Rect(0,-h,w,2*h)
    }

    init {
        layoutManager=LinearLayoutManager(context,HORIZONTAL,false).apply{initialPrefetchItemCount=2}
        itemAnimator=null
        overScrollMode=View.OVER_SCROLL_NEVER
        isHorizontalScrollBarEnabled=false
        clipToPadding=false;clipChildren=false
        descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
        isFocusable=false
        setPreserveFocusAfterLayout(true)
        setHasFixedSize(true)
        setItemViewCacheSize(2)
        recycledViewPool.setMaxRecycledViews(0,4)
        isNestedScrollingEnabled=false
        adapter=object:RecyclerView.Adapter<Holder>() {
            init {setHasStableIds(true)}
            override fun getItemId(position:Int)=position.toLong()
            override fun getItemCount()=ids.size
            override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):Holder {
                return Holder(FrameLayout(parent.context).apply{
                    layoutParams=RecyclerView.LayoutParams(cardWidth+gap,cardHeight)
                    clipChildren=false;clipToPadding=false
                    isFocusable=false
                })
            }
            override fun onBindViewHolder(holder:Holder,position:Int){
                holder.frame.removeAllViews()
                holder.frame.addView(factory(position),FrameLayout.LayoutParams(cardWidth,cardHeight))
            }
            override fun onViewRecycled(holder:Holder){holder.frame.removeAllViews()}
        }
    }
    fun focusMedia(id:String,onDone:()->Unit) {
        val position=ids.indexOf(id)
        if(position<0){onDone();return}
        fun focusIfBound():Boolean {
            val child=findViewHolderForAdapterPosition(position)?.itemView?.findViewWithTag<View>("velaris_media_$id")
            return child!=null && child.requestFocus()
        }
        if(focusIfBound()){onDone();return}
        scrollToPosition(position)
        val task=object:Runnable {
            var attempts=0
            override fun run(){
                if(!isAttachedToWindow || focusIfBound() || ++attempts>=8){onDone();return}
                postDelayed(this,35L)
            }
        }
        postOnAnimation(task)
    }
}
