/* Phase 6: receiver standby follows CAF state, never stops the Cast app on media end. */
(() => {
 const standby=document.getElementById('standby');
 const message=document.getElementById('standby-message');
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
  let loadingUntil=0,noticeUntil=0;
  function showIdle(notice=''){
   standby.hidden=false;
   message.textContent=notice;
   noticeUntil=notice?Date.now()+7000:0;
  }
  function hideIdle(){standby.hidden=true;message.textContent='';noticeUntil=0}
  function sync(){
   const state=manager.getPlayerState();
   if(state===framework.messages.PlayerState.IDLE){
    if(Date.now()<loadingUntil)return;
    standby.hidden=false;
    if(Date.now()>noticeUntil)message.textContent='';
   }else if(state){hideIdle()}
  }
  manager.setMessageInterceptor(framework.messages.MessageType.LOAD,request=>{
   loadingUntil=Date.now()+15000;hideIdle();return request;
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
