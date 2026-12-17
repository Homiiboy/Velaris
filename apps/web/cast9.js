/* Velaris Web Google Cast sender — registered Velaris custom receiver. */
const P9_CAST_RECEIVER_ID='8D3B0BB9';
// The Google Cast Web Sender SDK is not supported by Safari/iOS PWA.
// Never put this third-party script in the critical path of local playback.
function p9CastClientEligible(){
 const ua=navigator.userAgent||'';
 return !/iPad|iPhone|iPod|Android/i.test(ua)
  &&/(Chrome|Chromium|Edg)\//i.test(ua)
  &&!!window.isSecureContext;
}
function p9LoadCastSdk(){
 if(!p9CastClientEligible())return;
 const script=document.createElement('script');
 script.src='https://www.gstatic.com/cv/js/sender/v1/cast_sender.js?loadCastFramework=1';
 script.async=true;
 script.onerror=()=>console.warn('Velaris Cast SDK unavailable; local playback unaffected');
 document.head.appendChild(script);
}

let p9CastAvailable=false;
let p9MediaOwner=null;
let p9ActiveCast=null;
function p9FinishCastForAccount(){p9ActiveCast?.finish();}
const p9CastReadyListeners=new Set();
function p9CastNotifyReady(){for(const callback of p9CastReadyListeners){try{callback()}catch{}}}
window.__onGCastApiAvailable=isAvailable=>{
 p9CastAvailable=!!isAvailable;
 if(p9CastAvailable&&window.cast?.framework&&window.chrome?.cast){
  try{
   window.cast.framework.CastContext.getInstance().setOptions({
    receiverApplicationId:P9_CAST_RECEIVER_ID,
    autoJoinPolicy:window.chrome.cast.AutoJoinPolicy.ORIGIN_SCOPED
   });
  }catch(error){p9CastAvailable=false;console.warn('Velaris Cast initialisation failed',error?.message)}
 }
 p9CastNotifyReady();
};
function p9CastSupported(){
 return p9CastAvailable&&!!window.cast?.framework&&!!window.chrome?.cast;
}
function p9CastController({item,account,getUrl,getStart,getPlaybackInfo,onStatus,onStarted,onPosition,onStopped,onReceiverFailed}){
 let closed=false,active=false,hasLoaded=false,loading=false,lastTime=0,reportTimer=null;
 let remote=null,controller=null,castContext=null,stateListener=null,remoteListener=null;
 let lastReport=0,loadedUrl='',reportInfo=null,reportQueue=Promise.resolve(),seenPlaying=false;
 const reportRemote=(type,pos)=>{const body={ItemId:item.Id,PositionTicks:Math.floor(Math.max(0,pos)*10000000),IsPaused:!!remote?.isPaused,MediaSourceId:reportInfo?.MediaSources?.[0]?.Id,PlaySessionId:reportInfo?.PlaySessionId,PlayMethod:reportInfo?.MediaSources?.[0]?.TranscodingUrl?'Transcode':'DirectStream'};reportQueue=reportQueue.catch(()=>{}).then(()=>api('/Sessions/Playing'+(type?'/'+type:''),{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)},account)).then(()=>{if(typeof refreshHomePlaybackRows==='function'&&session()?.userId===account.userId&&session()?.url===account.url)refreshHomePlaybackRows()}).catch(()=>{});};
 const canUse=()=>!closed&&p9CastSupported();
 const status=message=>{if(!closed)onStatus(message)};
 const connected=()=>!!castContext?.getCurrentSession();
 const cleanTimer=()=>{if(reportTimer){clearInterval(reportTimer);reportTimer=null}};
 const currentTime=()=>remote&&Number.isFinite(remote.currentTime)?Math.max(0,remote.currentTime):lastTime;
 const notifyPosition=()=>{
  if(!active)return;
  lastTime=currentTime();if(!closed)onPosition(lastTime);
  if(Date.now()-lastReport>=10000){lastReport=Date.now();reportRemote('Progress',lastTime);}
  const ms=navigator.mediaSession;if(!ms)return;
  try{
   ms.playbackState=remote?.isPaused?'paused':'playing';
   const duration=remote?.duration||item.RunTimeTicks/10000000;
   if(Number.isFinite(duration)&&duration>0)ms.setPositionState({duration,position:Math.min(duration,lastTime),playbackRate:1});
  }catch{}
 };
 const clearMediaSession=()=>{const ms=navigator.mediaSession;if(!ms||p9MediaOwner!==controller)return;p9MediaOwner=null;ms.metadata=null;ms.playbackState='none';for(const a of ['play','pause','seekbackward','seekforward','seekto','stop'])try{ms.setActionHandler(a,null)}catch{}try{ms.setPositionState()}catch{}};
 const publishMediaSession=(metadata,artwork)=>{
  const ms=navigator.mediaSession;if(!ms)return;p9MediaOwner=controller;
  try{ms.metadata=new MediaMetadata({title:metadata.title,artist:metadata.subtitle,album:'Velaris',artwork:[{src:artwork}]})}catch{}
  const jump=value=>{if(!active||!remote)return;remote.currentTime=Math.max(0,Math.min(remote.duration||Infinity,value));controller.seek()};
  for(const [a,fn] of Object.entries({play:()=>{if(active&&remote.isPaused)controller.playOrPause()},pause:()=>{if(active&&!remote.isPaused)controller.playOrPause()},seekbackward:e=>jump(currentTime()-(e.seekOffset||10)),seekforward:e=>jump(currentTime()+(e.seekOffset||10)),seekto:e=>{if(Number.isFinite(e.seekTime))jump(e.seekTime)},stop:()=>stop()}))try{ms.setActionHandler(a,fn)}catch{}
  notifyPosition();
 };
 const disconnected=()=>{
  if(!active&&!hasLoaded)return;
  const position=lastTime;
  reportRemote('Stopped',position);
  cleanTimer();clearMediaSession();active=false;hasLoaded=false;loading=false;
  if(p9ActiveCast?.finish===disconnected)p9ActiveCast=null;
  if(!closed)onStopped(position);
  if(closed)detach();
  status('Chromecast getrennt. Lokale Wiedergabe kann fortgesetzt werden.');
 };
 const handleRemoteChange=()=>{
  if(closed&&!active)return;
  if(active){
   if(!connected()){disconnected();return}
   if(remote?.playerState==='PLAYING'||remote?.playerState==='PAUSED')seenPlaying=true;
   if(seenPlaying&&remote?.playerState==='IDLE'){if(remote?.mediaInfo?.idleReason==='FINISHED')lastTime=remote.duration||lastTime;disconnected();return}
   if(remote?.mediaInfo?.contentId&&remote.mediaInfo.contentId!==loadedUrl){disconnected();return}
   notifyPosition();
   status('Wiedergabe auf '+(castContext?.getCurrentSession()?.getCastDevice()?.friendlyName||'Chromecast')
    +(remote?.isPaused?' · pausiert':''));
  }else if(!connected()&&hasLoaded)disconnected();
 };
 const handleSessionChange=()=>{
  if(closed&&!active)return;
  if(!connected()){disconnected();return}
  if(loading||active)return;
  status('Chromecast verbunden. Tippe auf „Cast“, um den Film zu übertragen.');
 };
 const ready=()=>{
  if(!canUse()||castContext)return;
  try{
   castContext=window.cast.framework.CastContext.getInstance();
   remote=new window.cast.framework.RemotePlayer();
   controller=new window.cast.framework.RemotePlayerController(remote);
   stateListener=()=>handleSessionChange();
   remoteListener=()=>handleRemoteChange();
   castContext.addEventListener(window.cast.framework.CastContextEventType.SESSION_STATE_CHANGED,stateListener);
   controller.addEventListener(window.cast.framework.RemotePlayerEventType.ANY_CHANGE,remoteListener);
   status('Chromecast verfügbar');
  }catch(error){status('Chromecast konnte nicht initialisiert werden: '+(error?.message||'Fehler'))}
 };
 p9CastReadyListeners.add(ready);
 ready();
 const castStart=async()=>{
  if(!canUse()){status('Google Cast ist in diesem Browser nicht verfügbar. Nutze Chrome auf einem kompatiblen Gerät.');return false}
  ready();
  if(loading)return false;
  loading=true;
  try{
   // requestSession must be invoked from the actual Cast button click.
   if(!connected()){
    try{await castContext.requestSession()}catch(error){
     const code=String(error?.code||error||'').toLowerCase();
     if(!closed&&!/cancel/.test(code)&&!connected()&&onReceiverFailed){
      status('Direkter Cast nicht verfügbar. Verwende die Velaris Cast Bridge.');
      onReceiverFailed();
      return false;
     }
     throw error;
    }
   }
   const session=castContext.getCurrentSession();
   if(!session)throw Error('Kein Chromecast verbunden.');
   const url=getUrl();
   if(!url||!/^https?:\/\//i.test(url))throw Error('Kein gültiger Jellyfin-Stream vorhanden.');
   // The receiver must reach Jellyfin itself, and cannot borrow the sender's Tailscale tunnel.
   if(/\.ts\.net(?::\d+)?\//i.test(url))status('Der Fernseher benötigt ebenfalls Zugriff auf dein Tailscale-Netz.');
   const isHls=/\.m3u8(?:\?|$)/i.test(url);
   const media=new window.chrome.cast.media.MediaInfo(url,isHls?'application/x-mpegURL':'video/mp4');
   media.streamType=window.chrome.cast.media.StreamType.BUFFERED;
   const metadata=new window.chrome.cast.media.GenericMediaMetadata();
   metadata.title=item.SeriesName||item.Name||'Velaris';
   metadata.subtitle=item.SeriesName?'S'+(item.ParentIndexNumber??'–')+' E'+(item.IndexNumber??'–')+' · '+item.Name:String(item.ProductionYear||'');
   const artwork=account.url.replace(/\/$/,'')+'/Items/'+encodeURIComponent(item.Id)+'/Images/Primary?maxWidth=640';
   metadata.images=[new window.chrome.cast.Image(artwork)];
   media.metadata=metadata;
   if(Number.isFinite(item.RunTimeTicks))media.duration=item.RunTimeTicks/10000000;
   const request=new window.chrome.cast.media.LoadRequest(media);
   request.autoplay=true;
   request.currentTime=Math.max(0,Number(getStart())||0);
   p9ActiveCast?.finish();
   reportInfo=getPlaybackInfo?.();
   await session.loadMedia(request);
   loadedUrl=url;seenPlaying=false;
   active=true;hasLoaded=true;lastTime=request.currentTime;lastReport=Date.now();
   p9ActiveCast={finish:disconnected};reportRemote('',lastTime);
   if(!closed)onStarted(lastTime);
   publishMediaSession(metadata,artwork);
   status('Wiedergabe auf '+(session.getCastDevice()?.friendlyName||'Chromecast'));
   cleanTimer();
   reportTimer=setInterval(notifyPosition,5000);
   return true;
  }catch(error){
   if(!closed)status('Cast fehlgeschlagen: '+(error?.message||error||'Verbindung prüfen')+'. Prüfe, ob der Fernseher Jellyfin selbst erreichen kann.');
   return false;
  }finally{loading=false}
 };
 const toggle=()=>{
  if(!active||!controller)return;
  controller.playOrPause();
 };
 const seek=offset=>{
  if(!active||!controller||!remote)return;
  remote.currentTime=Math.max(0,currentTime()+offset);
  controller.seek();
 };
 const stop=()=>{
  if(!active)return;
  lastTime=currentTime();
  disconnected();
  try{controller?.stop()}catch{}
  status('Chromecast-Wiedergabe beendet');
 };
 const detach=()=>{
  cleanTimer();clearMediaSession();p9CastReadyListeners.delete(ready);
  if(castContext&&stateListener)castContext.removeEventListener(window.cast.framework.CastContextEventType.SESSION_STATE_CHANGED,stateListener);
  if(controller&&remoteListener)controller.removeEventListener(window.cast.framework.RemotePlayerEventType.ANY_CHANGE,remoteListener);
 };
 const close=()=>{if(closed)return;closed=true;p9CastReadyListeners.delete(ready);if(!active)detach()};
 return {start:castStart,toggle,seek,stop,close,isCasting:()=>active,currentTime,remotePaused:()=>!!remote?.isPaused,available:canUse};
}

// Load after the independent Jellyfin player scripts have started.
p9LoadCastSdk();
