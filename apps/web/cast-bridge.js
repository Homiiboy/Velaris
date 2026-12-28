/* Velaris Cast Bridge: iPhone PWA -> authenticated ZimaOS -> LAN Chromecast. */
const VelarisCastBridge=(()=>{
 const escText=value=>String(value??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
 async function call(account,path,data){
  const response=await fetch('/api/cast/'+path,{
   signal:typeof AbortSignal!=='undefined'&&typeof AbortSignal.timeout==='function'?AbortSignal.timeout(data?90000:15000):undefined,
   method:data?'POST':'GET',
   headers:{'X-Velaris-Jellyfin-Token':account.token,...(data?{'Content-Type':'application/json'}:{})},
   ...(data?{body:JSON.stringify(data)}:{})
  });
  const json=await response.json().catch(()=>({}));
  if(!response.ok){const error=Error(json.error||'Cast Bridge HTTP '+response.status);error.status=response.status;throw error;}
  return json;
 }
 const theme=()=>{try{const t=typeof p8Prefs==='function'?p8Prefs().theme:'purple';return t==='violet'?'purple':t}catch{return 'purple'}};
 const prefs=()=>{try{const p=typeof p9Prefs==='function'?p9Prefs():{};return {autoNext:p.autoNext===true,skipIntro:p.skipIntro===true,skipCredits:p.skipCredits===true}}catch{return {autoNext:false,skipIntro:false,skipCredits:false}}};
 const accountKey=a=>JSON.stringify([a.url,a.userId]);
 const selectedDevices=new Map();
 const pendingStatus=new Map();
 let watchedAccount=null,watchTimer=null,watchEpoch=0;
 let closeDialog=null;
 let mediaOwner=null;
 let lastRefresh=0,previousMedia=null;
 let lastMediaSignature='',latestMedia=null;
 function updateMediaSession(account,entry){
  if(!navigator.mediaSession)return;
  const active=entry?.itemId&&['PLAYING','PAUSED','BUFFERING'].includes(entry.state);
  if(!active){
   if(mediaOwner!==accountKey(account))return;
   mediaOwner=null;latestMedia=null;lastMediaSignature='';navigator.mediaSession.metadata=null;navigator.mediaSession.playbackState='none';
   for(const action of ['play','pause','seekbackward','seekforward','seekto','stop','nexttrack'])try{navigator.mediaSession.setActionHandler(action,null)}catch{}
   try{navigator.mediaSession.setPositionState()}catch{}
   return;
  }
  mediaOwner=accountKey(account);latestMedia=entry;
  const ms=navigator.mediaSession;
  try{
   const artwork=account.url.replace(/\/$/,'')+'/Items/'+encodeURIComponent(entry.itemId)+'/Images/Primary?maxWidth=640';
   const signature=JSON.stringify([mediaOwner,entry.itemId,entry.title,entry.subtitleText,artwork]);
   if(typeof MediaMetadata==='function'&&signature!==lastMediaSignature){ms.metadata=new MediaMetadata({title:entry.title||'Velaris',artist:entry.subtitleText||'',album:'Velaris',artwork:[{src:artwork}]});lastMediaSignature=signature;}
   ms.playbackState=entry.state==='PAUSED'?'paused':'playing';
   const duration=Number(entry.duration),position=Math.max(0,Number(entry.position)||0);
   if(Number.isFinite(duration)&&duration>0)ms.setPositionState({duration,position:Math.min(duration,position),playbackRate:1});
  }catch{}
  try{ms.setActionHandler('nexttrack',entry.nextEpisode?()=>send('nextEpisode'):null)}catch{}
  const send=(action,extra={})=>{if(mediaOwner!==accountKey(account)||!latestMedia)return;void call(account,'control',{deviceId:latestMedia.deviceId,action,...extra}).then(()=>current(account)).catch(()=>{})};
  for(const [action,handler] of Object.entries({play:()=>send('resume'),pause:()=>send('pause'),stop:()=>send('stop'),seekbackward:e=>send('seek',{position:Math.max(0,(entry.position||0)-(e.seekOffset||10))}),seekforward:e=>send('seek',{position:Math.min(entry.duration||86400,(entry.position||0)+(e.seekOffset||10))}),seekto:e=>{if(Number.isFinite(e.seekTime))send('seek',{position:e.seekTime})}}))try{ms.setActionHandler(action,handler)}catch{}
 }
 function markConnected(account,entry){
  if(entry)selectedDevices.set(accountKey(account),entry);else selectedDevices.delete(accountKey(account));
  const button=document.querySelector('#velaris-cast-home');
  if(button?.dataset.castAccount!==accountKey(account))return;
  if(button){const connected=!!entry&&entry.connected!==false;button.classList.toggle('cast-status-unknown',!!entry&&!connected);button.classList.toggle('cast-connected',connected);button.setAttribute('aria-pressed',String(connected));}
 }
 async function statusFor(account){
  const key=JSON.stringify([accountKey(account),account.token]);
  if(pendingStatus.has(key))return pendingStatus.get(key);
  const promise=call(account,'status').finally(()=>{if(pendingStatus.get(key)===promise)pendingStatus.delete(key)});
  pendingStatus.set(key,promise);return promise;
 }
 async function current(account){
  const result=await statusFor(account);
  const sessions=result.sessions||[];
  const previous=selectedDevices.get(accountKey(account));
  const entry=sessions.find(x=>x.deviceId===previous?.deviceId&&x.persistent)||sessions.find(x=>x.persistent)||null;
  markConnected(account,entry);const media=entry?.itemId?entry:sessions.find(x=>x.itemId)||null;updateMediaSession(account,media);if(watchedAccount&&accountKey(watchedAccount)===accountKey(account)){const key=media?.itemId||null;if((key||previousMedia)&&(key!==previousMedia||Date.now()-lastRefresh>=20000)){lastRefresh=Date.now();previousMedia=key;if(!document.hidden&&typeof refreshHomePlaybackRows==='function')refreshHomePlaybackRows();}}return entry;
 }
 function watch(account){
  if(account&&watchedAccount&&accountKey(account)===accountKey(watchedAccount)&&watchTimer)return;
  if(watchedAccount&&(!account||accountKey(account)!==accountKey(watchedAccount))){updateMediaSession(watchedAccount,null);previousMedia=null;lastRefresh=0;}
  watchedAccount=account||null;
  const epoch=++watchEpoch;
  if(watchTimer)clearTimeout(watchTimer);watchTimer=null;
  const poll=async()=>{
   if(epoch!==watchEpoch||!watchedAccount)return;
   if(!document.hidden||mediaOwner===accountKey(account)){
    try{await current(account)}catch{
     const button=document.querySelector('#velaris-cast-home');
     if(button?.dataset.castAccount===accountKey(account))button.classList.add('cast-status-unknown');
    }
   }
   if(epoch===watchEpoch)watchTimer=setTimeout(poll,10000);
  };
  if(account)void poll();
 }
 function refreshOnReturn(){if(watchedAccount){lastRefresh=0;void current(watchedAccount).catch(()=>{});}}
 document.addEventListener('visibilitychange',()=>{if(!document.hidden)refreshOnReturn()});
 window.addEventListener('pageshow',refreshOnReturn);
 window.addEventListener('focus',refreshOnReturn);
 window.addEventListener('online',()=>{if(watchedAccount)void current(watchedAccount).catch(()=>{})});
 function leave(account){closeDialog?.();watch(null);if(account){updateMediaSession(account,null);selectedDevices.delete(accountKey(account))}}
 async function disconnectAccount(account){
  const result=await call(account,'status');
  for(const entry of result.sessions||[])await call(account,'disconnect',{deviceId:entry.deviceId});
  leave(account);
 }
 async function playConnected(item,account){
  let entry;
  try{entry=await current(account)}catch(error){if(!selectedDevices.has(accountKey(account)))return false;throw error}
  if(!entry)return false;
  if(entry.connected===false)throw Error('Chromecast-Verbindung wird wiederhergestellt. Bitte kurz warten.');
  await call(account,'play',{deviceId:entry.deviceId,itemId:item.Id,theme:theme(),prefs:prefs()});watch(account);void current(account).catch(()=>{});return true;
 }
 function playerHandoff(video,root){
  let wasPlaying=false;
  return {
   take(){
    if(!root.isConnected)return null;
    const position=video.readyState>=1&&Number.isFinite(video.currentTime)?Math.max(0,video.currentTime):null;
    wasPlaying=!video.paused;
    video.dataset.velarisCastHandoff='1';
    video.addEventListener('play',()=>{delete video.dataset.velarisCastHandoff},{once:true});
    video.pause();return position;
   },
   failed(){delete video.dataset.velarisCastHandoff;if(root.isConnected&&wasPlaying)void video.play()?.catch(()=>{});}
  };
 }
 const icon='<svg class="velaris-cast-icon" viewBox="0 0 24 24" width="24" height="24" xmlns="http://www.w3.org/2000/svg" fill="none" stroke="#ffffff" stroke-width="2.5" stroke-linecap="square" stroke-linejoin="round" role="img" aria-label="Chromecast"><path d="M2 7V4a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2h-7"/><path d="M2 13a9 9 0 0 1 9 9"/><path d="M2 18a4 4 0 0 1 4 4"/><path d="M2 22h.01"/></svg>';
 function open(item,account,handoff){
  if(!account?.token)return;
  const hasMedia=!!item?.Id;
  closeDialog?.();
  // Keep this modal independently positioned even if an older PWA CSS file
  // is cached by iOS Safari. Scoped styles are installed once.
  if(!document.getElementById('velaris-cast-modal-styles')){
   const style=document.createElement('style');
   style.id='velaris-cast-modal-styles';
   style.textContent=`
    #velaris-cast-dialog{position:fixed!important;inset:0!important;z-index:2147483000!important;
      display:flex!important;align-items:center!important;justify-content:center!important;
      box-sizing:border-box!important;width:100vw!important;height:100dvh!important;
      margin:0!important;padding:calc(env(safe-area-inset-top) + 16px) 16px calc(env(safe-area-inset-bottom) + 16px)!important;
      background:rgba(3,3,10,.86)!important;overflow:hidden!important;overscroll-behavior:contain!important}
    #velaris-cast-dialog .velaris-cast-panel{position:relative!important;box-sizing:border-box!important;
      display:flex!important;flex-direction:column!important;gap:14px!important;
      width:min(100%,520px)!important;max-height:calc(100dvh - 48px)!important;
      min-width:0!important;margin:0!important;padding:20px!important;
      border:1px solid rgba(188,164,255,.4)!important;border-radius:20px!important;
      background:#171421!important;color:#fff!important;
      box-shadow:0 24px 80px rgba(0,0,0,.7)!important;
      overflow-y:auto!important;overscroll-behavior:contain!important;
      -webkit-overflow-scrolling:touch!important}
    #velaris-cast-dialog .velaris-cast-panel header{position:static!important;
      display:flex!important;flex-direction:row!important;align-items:center!important;
      justify-content:space-between!important;gap:12px!important;padding:0!important;
      background:transparent!important;min-height:0!important}
    #velaris-cast-dialog .velaris-cast-panel h2{font-size:19px!important;line-height:1.25!important;
      margin:0!important;color:#fff!important;letter-spacing:normal!important}
    #velaris-cast-dialog .velaris-cast-panel .hint{font-size:13px!important;line-height:1.45!important;
      color:#c9c3d7!important;margin:0!important}
    #velaris-cast-dialog #velaris-cast-feedback{font-size:14px!important;line-height:1.5!important;
      color:#dccfff!important;overflow-wrap:anywhere!important}
    #velaris-cast-dialog #velaris-cast-devices{display:grid!important;gap:8px!important}
    #velaris-cast-dialog #velaris-cast-devices button{width:100%!important;text-align:left!important}
    #velaris-cast-dialog #velaris-cast-controls:not([hidden]){display:flex!important;flex-wrap:wrap!important;gap:8px!important}
    #velaris-cast-dialog #velaris-cast-controls[hidden]{display:none!important}
    @media(max-width:440px){#velaris-cast-dialog .velaris-cast-panel{padding:16px!important}}
   `;
   document.head.appendChild(style);
  }
  const overlay=document.createElement('div');
  overlay.id='velaris-cast-dialog';
  overlay.className='velaris-cast-overlay';
  overlay.innerHTML='<section class="velaris-cast-panel" role="dialog" aria-modal="true" aria-labelledby="velaris-cast-title">'
   +'<header><h2 id="velaris-cast-title">'+(hasMedia?'Auf Chromecast abspielen':'Chromecast-Geräte')+'</h2><button type="button" id="velaris-cast-close" class="secondary">Schließen</button></header>'
   +'<p class="hint">'+(hasMedia?'Wähle einen Chromecast für '+escText(item.Name||'das Video')+'.':'Verbinde dein TV-Gerät und wähle anschließend einen Film oder eine Serie.')+'</p>'
   +'<div id="velaris-cast-feedback" role="status" aria-live="polite">Chromecast-Geräte werden gesucht …</div>'
   +'<div id="velaris-cast-devices"></div>'
   +'<div id="velaris-cast-controls" hidden><button id="velaris-cast-pause" class="secondary">Pause</button>'
   +'<button id="velaris-cast-resume" class="secondary">Weiter</button>'
   +'<button id="velaris-cast-back" class="secondary">−10 s</button>'
   +'<button id="velaris-cast-next" class="secondary">+10 s</button>'
   +'<button id="velaris-cast-stop" class="secondary">Stopp</button>'
   +'<p id="velaris-cast-now" class="hint"></p><p id="velaris-cast-position" class="hint"></p><progress id="velaris-cast-progress" max="1" value="0" style="width:100%;accent-color:var(--accent,#9875ff)"></progress><button id="velaris-cast-skip" class="secondary" hidden>Intro überspringen</button><button id="velaris-cast-episode-next" class="secondary" hidden>Nächste Folge</button><label id="velaris-cast-episodes-label" hidden>Episode <select id="velaris-cast-episodes" aria-label="Episode auswählen"></select></label><div id="velaris-cast-smart" style="display:flex;flex-direction:column;gap:6px;grid-column:1/-1"><label><input type="checkbox" data-cast-pref="autoNext"> Automatisch nächste Folge</label><label><input type="checkbox" data-cast-pref="skipIntro"> Intro automatisch überspringen</label><label><input type="checkbox" data-cast-pref="skipCredits"> Abspann automatisch überspringen</label></div><label>Audio <select id="velaris-cast-audio" aria-label="Audiospur"></select></label><label>Untertitel <select id="velaris-cast-subtitle" aria-label="Untertitel"></select></label></div>'
   +'<button id="velaris-cast-disconnect" class="secondary" hidden>Verbindung trennen</button>'
   +'<p class="hint">ZimaOS und Chromecast müssen im selben Netzwerk sein. Der Chromecast muss die lokale Jellyfin-Adresse erreichen können.</p>'
   +'</section>';
  const oldBodyOverflow=document.body.style.overflow;
  document.body.style.overflow='hidden';
  document.body.appendChild(overlay);
  const devices=overlay.querySelector('#velaris-cast-devices'),feedback=overlay.querySelector('#velaris-cast-feedback');
  const controls=overlay.querySelector('#velaris-cast-controls'),positionNode=overlay.querySelector('#velaris-cast-position');
  const audioSelect=overlay.querySelector('#velaris-cast-audio'),subtitleSelect=overlay.querySelector('#velaris-cast-subtitle');
  function trackOptions(select,tracks,type,value){
   const options=[{index:type==='Subtitle'?-1:'',name:type==='Subtitle'?'Aus':'Standard'},...tracks.filter(t=>t.type===type)];
   const signature=JSON.stringify(options);
   if(select.dataset.signature!==signature){select.replaceChildren(...options.map(t=>{const o=document.createElement('option');o.value=String(t.index);o.textContent=t.name;return o}));select.dataset.signature=signature}
   select.value=String(value??(type==='Subtitle'?-1:''));
   select.disabled=busy||!tracks.some(t=>t.type===type);
  }
  const disconnect=overlay.querySelector('#velaris-cast-disconnect');
  const nowNode=overlay.querySelector('#velaris-cast-now'),progressNode=overlay.querySelector('#velaris-cast-progress'),skipButton=overlay.querySelector('#velaris-cast-skip'),nextButton=overlay.querySelector('#velaris-cast-episode-next'),episodeSelect=overlay.querySelector('#velaris-cast-episodes'),episodeLabel=overlay.querySelector('#velaris-cast-episodes-label');
  const prefInputs=[...overlay.querySelectorAll('[data-cast-pref]')];
  let activeItemId=null,segmentKind=null;
  let duration=0;
  let selected=null,position=0,closed=false,interval=null,startPolls=0,confirmed=false,persistent=false,awaitingMedia=false,busy=false,polling=false;
  const info=value=>{if(!closed)feedback.textContent=value};
  const onKeyDown=event=>{if(event.key==='Escape')close()};
  const close=()=>{if(closed)return;closed=true;if(interval)clearInterval(interval);
   document.removeEventListener('keydown',onKeyDown);document.body.style.overflow=oldBodyOverflow;overlay.remove();if(closeDialog===close)closeDialog=null};
  closeDialog=close;
  document.addEventListener('keydown',onKeyDown);
  overlay.querySelector('#velaris-cast-close').focus();
  overlay.querySelector('#velaris-cast-close').onclick=close;
  overlay.onclick=event=>{if(event.target===overlay)close()};
  const updateStatus=async()=>{
   if(closed||!selected||busy||polling)return;
   polling=true;
   const requestedDevice=selected;
   try{
    const result=await statusFor(account);
    if(closed||busy||selected!==requestedDevice)return;
    const entry=result.sessions?.find(x=>x.deviceId===selected);
    if(!entry){controls.hidden=true;disconnect.hidden=true;selected=null;markConnected(account,null);info('Keine aktive Cast-Sitzung.');return}
    persistent=!!entry.persistent;disconnect.hidden=false;markConnected(account,entry);updateMediaSession(account,entry);
    position=entry.position||0;duration=entry.duration||0;activeItemId=entry.itemId;
    nowNode.textContent=[entry.title,entry.subtitleText].filter(Boolean).join(' · ');
    progressNode.max=duration||1;progressNode.value=Math.min(duration||1,position);
    segmentKind=entry.segment?.type||null;
    const active=!!entry.itemId&&['PLAYING','PAUSED'].includes(entry.state);
    skipButton.hidden=!active||!segmentKind;skipButton.style.display=skipButton.hidden?'none':'';skipButton.textContent=segmentKind==='credits'?'Abspann überspringen':'Intro überspringen';
    nextButton.hidden=!active||!entry.nextEpisode;nextButton.style.display=nextButton.hidden?'none':'';nextButton.textContent=entry.nextEpisode?'Nächste Folge · S'+entry.nextEpisode.season+' E'+entry.nextEpisode.episode:'Nächste Folge';
    const episodes=entry.episodes||[],signature=JSON.stringify(episodes);
    if(episodeSelect.dataset.signature!==signature){episodeSelect.replaceChildren(...episodes.map(ep=>{const option=document.createElement('option');option.value=ep.id;option.textContent='S'+ep.season+' E'+ep.episode+' · '+ep.name;return option}));episodeSelect.dataset.signature=signature;}
    episodeLabel.hidden=!active||!episodes.length;episodeLabel.style.display=episodeLabel.hidden?'none':'';episodeSelect.value=entry.itemId||'';
    for(const input of prefInputs){input.checked=entry.prefs?.[input.dataset.castPref]??prefs()[input.dataset.castPref];input.disabled=!entry.itemId;}
    trackOptions(audioSelect,entry.tracks||[],'Audio',entry.audio);trackOptions(subtitleSelect,entry.tracks||[],'Subtitle',entry.subtitle);
    const state=String(entry.state||'UNKNOWN').toUpperCase();
    const idle=String(entry.idleReason||'').toUpperCase();
    if(state==='RECONNECTING'){
     controls.hidden=true;
     info('Chromecast-Verbindung unterbrochen · Wiederverbindung läuft …');
     return;
    }
    startPolls++;
    if(state==='PLAYING'||state==='PAUSED'||state==='BUFFERING'){
     controls.hidden=false;
     if(!confirmed){
      confirmed=true;
      
      info(state==='PLAYING'?'Wiedergabe auf dem Fernseher gestartet.':'Chromecast hat das Video angenommen ('+state+').');
     }
    }else if(state==='IDLE'&&(idle==='ERROR'||(awaitingMedia&&!confirmed&&(idle==='CANCELLED'||startPolls>=4)))){
     info('Chromecast konnte den Videostream nicht starten'+(idle?' ('+idle+')':'')+'. Bitte LAN-Jellyfin-Adresse und Codec/Transcoding prüfen.');
     controls.hidden=true;awaitingMedia=false;confirmed=false;
    }else if(state==='IDLE'&&persistent&&(!awaitingMedia||confirmed)){
     awaitingMedia=false;confirmed=false;controls.hidden=true;info(idle==='FINISHED'?'Film beendet · Bereit zum Streamen.':idle==='CANCELLED'?'Wiedergabe beendet · Bereit zum Streamen.':'Verbunden · Bereit zum Streamen.');
    }else if(!confirmed){
     info('Chromecast-Verbindung steht – warte auf Videostart … ('+state+')');
    }
    positionNode.textContent=(entry.name||'Chromecast')+' · '+state+' · '+Math.floor(position/60)+':'+String(Math.floor(position%60)).padStart(2,'0')+' / '+Math.floor(duration/60)+':'+String(Math.floor(duration%60)).padStart(2,'0');
   }catch(error){info('Verbindung vorübergehend nicht erreichbar. Erneute Prüfung folgt.');}finally{polling=false}
  };
  async function changeTracks(key,value){
   if(!selected||busy)return;
   busy=true;audioSelect.disabled=true;subtitleSelect.disabled=true;
   try{await call(account,'tracks',{deviceId:selected,[key]:value===''?null:Number(value),theme:theme()});info('Spur wird gewechselt …');}
   catch(error){info('Spurwechsel fehlgeschlagen: '+error.message)}
   finally{busy=false;void updateStatus()}
  }
  audioSelect.onchange=()=>changeTracks('audio',audioSelect.value);
  subtitleSelect.onchange=()=>changeTracks('subtitle',subtitleSelect.value);
  const control=async(action,extra={})=>{
   if(!selected||busy)return;
   busy=true;
   try{
    const result=await call(account,'control',{deviceId:selected,action,...extra});
    if(action==='resume'&&result.state==='STARTING'){
     awaitingMedia=true;confirmed=false;startPolls=0;info('Stream wird an der letzten Position neu geladen …');
    }
    if(action==='nextEpisode'||action==='episode'){awaitingMedia=true;confirmed=false;startPolls=0;info('Episode wird gestartet …');}
    if(action==='stop'){awaitingMedia=false;confirmed=false;controls.hidden=true;if(!persistent){selected=null;disconnect.hidden=true;markConnected(account,null)}info(persistent?'Verbunden · Bereit zum Streamen.':'Cast-Wiedergabe beendet.')}
    }catch(error){info('Steuerung fehlgeschlagen: '+error.message)}finally{busy=false;void updateStatus()}
  };
  skipButton.onclick=()=>control(segmentKind==='credits'?'skipCredits':'skipIntro');
  nextButton.onclick=()=>control('nextEpisode');
  episodeSelect.onchange=()=>{if(episodeSelect.value&&episodeSelect.value!==activeItemId)void control('episode',{itemId:episodeSelect.value})};
  for(const input of prefInputs)input.onchange=()=>{const next=Object.fromEntries(prefInputs.map(x=>[x.dataset.castPref,x.checked]));if(typeof p9Save==='function'&&typeof p9Prefs==='function')p9Save({...p9Prefs(),...next});void control('prefs',{prefs:next})};
  overlay.querySelector('#velaris-cast-pause').onclick=()=>control('pause');
  overlay.querySelector('#velaris-cast-resume').onclick=()=>control('resume');
  overlay.querySelector('#velaris-cast-back').onclick=()=>control('seek',{position:Math.max(0,position-10)});
  overlay.querySelector('#velaris-cast-next').onclick=()=>control('seek',{position:Math.min(duration||Infinity,position+10)});
  overlay.querySelector('#velaris-cast-stop').onclick=()=>control('stop');
  disconnect.onclick=async()=>{
   if(!selected||busy)return;
   busy=true;disconnect.disabled=true;
   try{await call(account,'disconnect',{deviceId:selected});selected=null;persistent=false;awaitingMedia=false;controls.hidden=true;disconnect.hidden=true;markConnected(account,null);updateMediaSession(account,null);lastRefresh=0;void current(account).catch(()=>{});if(typeof refreshHomePlaybackRows==='function')refreshHomePlaybackRows();info('Chromecast getrennt.')}
   catch(error){info('Trennen fehlgeschlagen: '+error.message)}
   finally{busy=false;disconnect.disabled=false}
  };
  const loadDevices=async()=>{
   try{
    const result=await call(account,'devices');
    if(closed)return;
    devices.replaceChildren();
    if(!result.devices?.length){
     info('Kein Chromecast gefunden. Prüfe, ob Chromecast und ZimaOS im selben Heimnetz sind.');
     return;
    }
    if(!selected)info(result.devices.length+' Chromecast-Gerät(e) gefunden. Wähle eines aus.');
    for(const device of result.devices){
     const button=document.createElement('button');
     button.type='button';button.className='secondary velaris-cast-device';
     button.textContent=(device.name||'Chromecast')+(device.id===selected?' · Verbunden':'');
     button.onclick=async()=>{
      if(busy)return;
      busy=true;devices.querySelectorAll('button').forEach(b=>b.disabled=true);
      if(!hasMedia){
       info('Verbinde mit '+(device.name||'Chromecast')+' …');
       try{
        // Server serializes device switches for this Jellyfin account.
        const result=await call(account,'connect',{deviceId:device.id});
        if(closed)return;
        selected=device.id;persistent=true;awaitingMedia=false;confirmed=false;controls.hidden=true;disconnect.hidden=false;
        markConnected(account,{deviceId:device.id,persistent:true,name:result.device});
        info(result.customReceiver?'Verbunden · Bereit zum Streamen.':'Verbunden (Standard-Receiver).');
        if(!interval)interval=setInterval(updateStatus,2000);
       }catch(error){info('Verbindung fehlgeschlagen: '+error.message)}
       finally{busy=false;if(!closed)devices.querySelectorAll('button').forEach(b=>b.disabled=false);void updateStatus()}
       return;
      }
       info('Starte '+(item.Name||'Film')+' auf '+(device.name||'Chromecast')+' …');
      try{
       const handoffPosition=handoff?.take?.();
       const result=await call(account,'play',{deviceId:device.id,itemId:item.Id,theme:theme(),prefs:prefs(),
        ...(Number.isFinite(handoffPosition)?{position:handoffPosition}:{})});
       // Local playback was paused at the handoff position before LOAD.
       watch(account);void current(account).catch(()=>{});
       if(closed)return;
       selected=device.id;awaitingMedia=true;controls.hidden=false;disconnect.hidden=false;confirmed=false;startPolls=0;
       info('Wiedergabeauftrag an '+(result.device||device.name)+' gesendet. Warte auf den Player-Status …');
       await updateStatus();
       if(!interval)interval=setInterval(updateStatus,5000);
      }catch(error){
       // A network timeout can occur after the receiver accepted LOAD.
       // Keep local playback paused until the user can check the TV.
       if(error.status)handoff?.failed?.();
       if(!closed)info('Cast fehlgeschlagen: '+error.message);
      }finally{busy=false;if(!closed)devices.querySelectorAll('button').forEach(b=>b.disabled=false);void updateStatus()}
     };
     devices.appendChild(button);
    }
   }catch(error){if(!closed)info('Cast Bridge nicht erreichbar: '+error.message+'. Prüfe den Docker-Container velaris-cast-bridge.')}
  };
  void (async()=>{try{const entry=await current(account);if(!closed&&entry){selected=entry.deviceId;persistent=!!entry.persistent;disconnect.hidden=false;await updateStatus();if(!interval)interval=setInterval(updateStatus,5000)}}catch{}if(!closed)await loadDevices()})();
 }
 return {open,icon,current,playConnected,watch,leave,disconnectAccount,playerHandoff};
})();
