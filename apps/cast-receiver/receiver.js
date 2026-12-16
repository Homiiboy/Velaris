/* Phase 6: receiver standby follows CAF state, never stops the Cast app on media end. */
(() => {
 const standby=document.getElementById('standby');
 const message=document.getElementById('standby-message');
 const chrome=document.getElementById('playback-chrome');
 const byId=id=>document.getElementById(id);
 const format=t=>{const n=Number.isFinite(Number(t))?Math.max(0,Math.floor(Number(t))):0;return (n>=3600?Math.floor(n/3600)+':':'')+String(Math.floor(n/60)%60).padStart(n>=3600?2:1,'0')+':'+String(n%60).padStart(2,'0')};
 const accents={purple:'#a88aff',green:'#56d990',yellow:'#f6d54a',red:'#ff6464',orange:'#ff9d43',blue:'#64a8ff'};
 const fallback=()=>{
  standby.hidden=true;
  document.getElementById('preview').hidden=false;
  document.querySelector('cast-media-player').style.display='none';
 };
 if(new URLSearchParams(location.search).get('preview')==='1'||!window.cast?.framework){fallback();return}
 try{
  const framework=cast.framework;
  const context=framework.CastReceiverContext.getInstance();
  const manager=context.getPlayerManager();
  const events=framework.events.EventType;
  let loadingUntil=0,noticeUntil=0,chromeUntil=0,lastState='',lastTime=null;
  function refreshChrome(state){
   const media=manager.getMediaInformation()||{};
   const now=Number(manager.getCurrentTimeSec())||0;
   const rawDuration=Number(manager.getDurationSec());
   const duration=Number.isFinite(rawDuration)?rawDuration:0;
   if(state!==lastState||(lastTime!==null&&Math.abs(now-lastTime)>3))chromeUntil=Date.now()+10000;
   lastState=state;lastTime=now;
   const paused=state===framework.messages.PlayerState.PAUSED;
   const buffering=state===framework.messages.PlayerState.BUFFERING;
   chrome.hidden=!(paused||buffering||Date.now()<chromeUntil);
   if(chrome.hidden)return;
   byId('media-title').textContent=media.metadata?.title||'Velaris';
   byId('media-subtitle').textContent=media.metadata?.subtitle||'';
   byId('media-state').textContent=paused?'Ⅱ':buffering?'Wird geladen …':'';
   byId('media-elapsed').textContent=format(now);
   byId('media-duration').textContent=duration>0?format(duration):'–';
   byId('media-progress').style.width=(duration>0?Math.max(0,Math.min(100,now/duration*100)):0)+'%';
  }
  function showIdle(notice=''){
   standby.hidden=false;chrome.hidden=true;
   message.textContent=notice;
   noticeUntil=notice?Date.now()+7000:0;
  }
  function hideIdle(){standby.hidden=true;message.textContent='';noticeUntil=0}
  function sync(){
   const state=manager.getPlayerState();
   if(state===framework.messages.PlayerState.IDLE){
    if(Date.now()<loadingUntil)return;
    standby.hidden=false;chrome.hidden=true;lastState='';lastTime=null;
    if(Date.now()>noticeUntil)message.textContent='';
   }else if(state){loadingUntil=0;hideIdle();refreshChrome(state)}
  }
  manager.setMessageInterceptor(framework.messages.MessageType.LOAD,request=>{
   loadingUntil=Date.now()+15000;chromeUntil=Date.now()+10000;lastTime=null;hideIdle();
   document.documentElement.style.setProperty('--velaris-accent',Object.prototype.hasOwnProperty.call(accents,request.media?.customData?.theme)?accents[request.media.customData.theme]:accents.purple);
   return request;
  });
  const listen=(name,fn)=>{if(events[name])manager.addEventListener(events[name],fn)};
  for(const name of ['PLAYING','PAUSE','BUFFERING','PLAYER_LOAD_COMPLETE','MEDIA_STATUS'])
   listen(name,sync);
  listen('MEDIA_FINISHED',()=>{loadingUntil=0;setTimeout(sync,150)});
  listen('ERROR',()=>{loadingUntil=0;setTimeout(()=>{if(manager.getPlayerState()===framework.messages.PlayerState.IDLE)showIdle('Wiedergabe fehlgeschlagen – bitte erneut auswählen.');else sync()},150)});
  // Poll the authoritative state as a fallback for STOP and firmware event differences.
  const timer=setInterval(sync,500);
  window.addEventListener('pagehide',()=>clearInterval(timer),{once:true});
  const options=new framework.CastReceiverOptions();
  // Keep the ordinary SDK shutdown policy for sessions with no connected senders.
  context.start(options);
  showIdle();
 }catch{
  fallback();document.getElementById('preview-note').textContent='Cast Receiver konnte nicht gestartet werden.';
 }
})();
