const app=document.querySelector('#app');
const storageKey='velaris-web-session-v1';
// Jellyfin access tokens survive browser/PWA restarts on the same origin.
// Upgrade legacy sessionStorage logins once; never persist a password.
function restoreSessions(){
 try{
  const persistent=localStorage.getItem(storageKey);
  const legacy=sessionStorage.getItem(storageKey);
  const value=JSON.parse(persistent??legacy??'[]');
  const accounts=Array.isArray(value)?value.filter(x=>x&&typeof x.url==='string'&&typeof x.token==='string'&&typeof x.userId==='string').slice(0,5):[];
  if(accounts.length && persistent===null)localStorage.setItem(storageKey,JSON.stringify(accounts));
  sessionStorage.removeItem(storageKey);
  return accounts;
 }catch{return []}
}
const state={sessions:restoreSessions(),active:0,tab:'home',items:[],categories:{},catalogStatus:'',resume:[],favorites:[],series:[],filter:[],busy:false,detail:null,player:null,query:''};
const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const session=()=>state.sessions[state.active];
const deviceId=(()=>{
 try{
  let id=localStorage.getItem('velaris-device-id')||sessionStorage.getItem('velaris-device-id');
  if(!id)id=globalThis.crypto?.randomUUID?.()||'velaris-'+Date.now().toString(36);
  localStorage.setItem('velaris-device-id',id);
  sessionStorage.removeItem('velaris-device-id');
  return id;
 }catch{return globalThis.crypto?.randomUUID?.()||'velaris-'+Date.now().toString(36)}
})();
let heroTimer=null,heroIndex=0;
let viewRevision=0;
function activeView(revision,user){return revision===viewRevision&&session()?.userId===user&&!!app.querySelector('.shell')}
function stopHero(){if(heroTimer)clearInterval(heroTimer);heroTimer=null}
// Every view is rendered into the same scrolling document. Start new views at the
// top and return to the previous position when going back to a list.
let viewKey='';const viewScroll=new Map();
function resetViewScroll(){viewKey='';viewScroll.clear();window.scrollTo({top:0,behavior:'instant'})}
function enterView(inner){
 const name=(inner.match(/<main class="([^"]*)"/)||[])[1]||'home',key=state.tab+'|'+name;
 if(key===viewKey)return null;
 const [previousTab]=viewKey.split('|');
 if(viewKey)viewScroll.set(viewKey,window.scrollY);
 const target=previousTab===state.tab?viewScroll.get(key)||0:0;
 viewKey=key;
 return /^(home|page category-page|page search-page)$/.test(name)?target:0;
}
// Shorten at a word boundary and mark that text was left out.
function clip(text,max){const value=String(text||'');return value.length<=max?value:value.slice(0,max).replace(/\s+\S*$/,'')+' …'}
const glyphs={home:'⌂',movies:'▣',series:'▤',anime:'✦',animeMovies:'★',animation:'◈',cartoons:'✿',favorites:'♥',collections:'▦',youtube:'▶'};

function header(s){return {'X-Emby-Authorization':'MediaBrowser Client="Velaris Web", Device="Web PWA", DeviceId="'+deviceId+'", Version="5.0.0"'+(s?.token?', Token="'+s.token+'"':'')}}
function base(s){return s.url.replace(/\/+$/,'')}
async function api(path,options={},s=session()){const r=await fetch(base(s)+path,{...options,headers:{...header(s),...(options.headers||{})}});if(!r.ok)throw Error('Jellyfin HTTP '+r.status);if(r.status===204)return null;return r.json()}
function image(item,type='Primary',w=500){const s=session();if(!s||!item?.Id)return '';const tag=type==='Backdrop'?item.BackdropImageTags?.[0]:item.ImageTags?.[type]||(type==='Primary'?item.PrimaryImageTag:null);if(!tag)return '';return base(s)+'/Items/'+encodeURIComponent(item.Id)+'/Images/'+type+'?maxWidth='+w+'&quality=85&tag='+encodeURIComponent(tag)+'&api_key='+encodeURIComponent(s.token)}
// Jellyfin user images are account-wide, unlike local Velaris appearance settings.
const profileImages=new Map();
function profileImageKey(p){return JSON.stringify([p.url,p.userId,p.token])}
function profileAvatar(p,name=p?.name){
 if(!p)return '';
 const cached=profileImages.get(profileImageKey(p));
 return '<span class="velaris-profile-initial">'+esc(name?.slice(0,1).toUpperCase()||'?')+'</span><img class="velaris-profile-image" alt="" data-profile-image="'+esc(String(state.sessions.indexOf(p)))+'"'+(cached?.url?' src="'+esc(cached.url)+'"':' hidden')+'>';
}
function hydrateProfileImages(root=app){
 for(const img of root.querySelectorAll('img[data-profile-image]')){
  const p=state.sessions[Number(img.dataset.profileImage)];if(!p)continue;
  const key=profileImageKey(p);
  const show=url=>{if(img.isConnected&&state.sessions[Number(img.dataset.profileImage)]===p&&url){img.src=url;img.hidden=false}};
  let entry=profileImages.get(key);
  if(!entry||Date.now()-entry.checked>60000){
   const previous=entry;
   entry={checked:Date.now(),url:previous?.url};
   profileImages.set(key,entry);
   entry.promise=(async()=>{
    try{
     const user=await api('/Users/Me',{},p);
     const tag=user?.PrimaryImageTag;
     if(!tag){entry.url=null;return null}
     if(previous?.tag===tag&&previous.url){entry.tag=tag;return previous.url}
     const response=await fetch(base(p)+'/Users/'+encodeURIComponent(p.userId)+'/Images/Primary?maxWidth=256&quality=90&tag='+encodeURIComponent(tag),{headers:header(p)});
     if(!response.ok)throw Error('Profile image unavailable');
     const blob=await response.blob();if(!blob.type.startsWith('image/'))throw Error('Invalid profile image');
     entry.tag=tag;entry.url=URL.createObjectURL(blob);return entry.url;
    }catch{return entry.url||null}
   })();
  }
  if(entry.url)show(entry.url);
  void entry.promise?.then(url=>{if(url)show(url);else if(img.isConnected){img.hidden=true;img.removeAttribute('src')}});
  img.onerror=()=>{img.hidden=true};
 }
}
function save(){
 try{
  if(state.sessions.length)localStorage.setItem(storageKey,JSON.stringify(state.sessions));
  else localStorage.removeItem(storageKey);
  sessionStorage.removeItem(storageKey);
 }catch{
  // Browser privacy modes may block persistence; the current session still works.
 }
}
function safeURL(v){let u;try{u=new URL(v)}catch{throw Error('Bitte eine vollständige Server-Adresse mit https:// eingeben.')};if(!['https:','http:'].includes(u.protocol)||u.username||u.password||u.search||u.hash)throw Error('Ungültige Server-Adresse.');if(location.protocol==='https:'&&u.protocol!=='https:')throw Error('Auf dem iPhone muss Jellyfin über HTTPS erreichbar sein.');return u.origin+u.pathname.replace(/\/$/,'')}
function auth(){stopHero();viewRevision++;resetViewScroll();app.innerHTML='<main class="auth-wrap"><form class="auth" id="login"><div class="auth-emblem" aria-hidden="true">V</div><div class="logo"><span class="brand-wordmark">Velaris</span></div><div class="eyebrow">DEIN STREAMING. DEINE WELT.</div><h2>Willkommen zurück</h2><p class="hint">Verbinde deinen eigenen Jellyfin-Server. Auf dem iPhone benötigst du eine HTTPS-Adresse.</p><label>Server-Adresse<input name="server" required type="url" placeholder="https://jellyfin.example.ts.net" autocomplete="url"></label><label>Benutzername<input name="username" required autocomplete="username"></label><label>Passwort<input name="password" type="password" autocomplete="current-password"></label><div id="login-error" role="alert"></div><div class="auth-actions"><button class="secondary" type="button" id="login-back">Zurück</button><button class="primary" type="submit">Anmelden</button></div><p class="hint">Dein Passwort wird nicht dauerhaft gespeichert; deine Jellyfin-Anmeldung bleibt auf diesem Gerät gespeichert, bis du das Profil abmeldest oder die Websitedaten löschst.</p></form></main>';document.querySelector('#login-back').onclick=()=>{if(state.sessions.length){profilePicker()}else{const form=document.querySelector('#login');form.reset();document.querySelector('#login-error').textContent='';form.server.focus()}};document.querySelector('#login').onsubmit=async e=>{e.preventDefault();const f=e.target,b=f.querySelector('[type="submit"]');b.disabled=true;b.textContent='Verbinde …';try{const url=safeURL(f.server.value);const r=await fetch(url+'/Users/AuthenticateByName',{method:'POST',headers:{'Content-Type':'application/json',...header(null)},body:JSON.stringify({Username:f.username.value, Pw:f.password.value})});if(!r.ok)throw Error('Anmeldung fehlgeschlagen ('+r.status+').');const data=await r.json();if(!data.AccessToken||!data.User?.Id)throw Error('Ungültige Antwort des Servers.');const existing=state.sessions.findIndex(s=>s.url===url&&s.userId===data.User.Id);const s={url,token:data.AccessToken,userId:data.User.Id,name:data.User.Name};if(existing>=0){state.sessions[existing]=s;state.active=existing}else{if(state.sessions.length>=5)throw Error('Maximal fünf Profile pro Browser. Bitte zuerst ein Profil abmelden.');state.sessions.push(s);state.active=state.sessions.length-1}save();await load();}catch(err){const node=document.querySelector('#login-error');if(node)node.innerHTML='<div class="error">'+esc(err.message)+' – Prüfe Server, HTTPS und CORS.</div>'}finally{if(b.isConnected){b.disabled=false;b.textContent='Anmelden'}}}}
function profilePicker(){
 stopHero();viewRevision++;resetViewScroll();
 if(typeof p9FinishCastForAccount==='function')p9FinishCastForAccount();
 if(typeof VelarisCastBridge!=='undefined')VelarisCastBridge.leave(session());
 const featured=state.items.filter(item=>item.BackdropImageTags?.length).slice(0,5);
 const colors=['#7c5cfc','#46d369','#ff6fae','#7dd3fc','#ffd43b','#ff8a00'];
 const key=(p)=>'velaris-profile-appearance-'+encodeURIComponent(p.url)+'-'+encodeURIComponent(p.userId);
 const read=(p)=>{try{return JSON.parse(localStorage.getItem(key(p))||'{}')||{}}catch{return {}}};
 const cards=()=>state.sessions.map((p,i)=>{const saved=read(p),color=colors.includes(saved.color)?saved.color:colors[i%colors.length],name=(typeof saved.name==='string'&&saved.name.trim())?saved.name.trim().slice(0,30):p.name;return '<button class="profile" data-profile="'+i+'" style="--profile-color:'+color+'"><div class="avatar profile-avatar">'+profileAvatar(p,name)+'</div><span class="profile-name">'+esc(name)+'</span></button>'}).join('');
 app.innerHTML='<main class="auth-wrap profiles-screen profiles-cinematic-v42"><section class="profile-panel"><div class="logo"><span class="brand-wordmark">Velaris</span></div><div class="eyebrow">DEIN PROFIL. DEINE WELT.</div><h1>Wer schaut gerade?</h1><p class="hint" id="profile-hint">Wähle dein Jellyfin-Profil.</p><div class="profiles">'+cards()+'</div><div class="profile-editor" id="profile-editor" hidden></div><div class="profile-actions"><button id="edit-profile" class="secondary add-profile" type="button">✎ Profile bearbeiten</button><button id="add-profile" class="secondary add-profile" type="button">＋ Profil hinzufügen</button><button id="remove-profile" class="secondary add-profile" type="button">Aktuelles Profil abmelden</button></div></section></main>';
 let editing=false;
 hydrateProfileImages();
 const refresh=()=>{app.querySelector('.profiles').innerHTML=cards();hydrateProfileImages();app.querySelector('#profile-hint').textContent=editing?'Profil auswählen und bearbeiten':'Wähle dein Jellyfin-Profil.';app.querySelector('#edit-profile').textContent=editing?'✓ Fertig':'✎ Profile bearbeiten'};
 app.querySelector('.profiles').onclick=async event=>{
  const target=event.target.closest('[data-profile]');if(!target)return;
  const i=Number(target.dataset.profile),p=state.sessions[i];if(!p)return;
  if(!editing){state.active=i;viewRevision++;await load();return}
  const saved=read(p),name=(typeof saved.name==='string'&&saved.name.trim())?saved.name:p.name;
  const editor=app.querySelector('#profile-editor');editor.hidden=false;
  editor.innerHTML='<h2>Profil bearbeiten</h2><p class="hint">Anzeigename und Farbe gelten nur in dieser PWA. Das Profilbild wird zentral auf Jellyfin gespeichert.</p><label>Anzeigename<input id="profile-display-name" maxlength="30" value="'+esc(name)+'"></label><div class="profile-color-options">'+colors.map(color=>'<button type="button" class="profile-color-choice" data-color="'+color+'" style="background:'+color+'" aria-label="Farbe '+color+'"></button>').join('')+'</div><div class="profile-editor-actions"><button type="button" id="profile-save" class="primary">Speichern</button><button type="button" id="profile-cancel" class="secondary">Abbrechen</button></div>';
  const avatars=[['AvatarBlau','Blau'],['AvatarRot','Rot'],['AvatarRobbeGrau','Robbe Grau'],['AvatarRobbeWeiss','Robbe Weiß']];
  let selectedAvatar=null;
  const choices=document.createElement('div');choices.className='profile-avatar-options';
  choices.innerHTML='<p>Gemeinsames Profilbild (Jellyfin)</p><div style="display:flex;flex-wrap:wrap;gap:12px">'+avatars.map(([id,label])=>'<button type="button" class="secondary" data-avatar="'+id+'" aria-pressed="false" style="padding:6px;min-width:76px"><img src="./avatars/'+id+'.png" alt="" style="display:block;width:64px;height:64px;object-fit:cover;border-radius:50%;margin:auto"><span>'+label+'</span></button>').join('')+'</div>';
  editor.querySelector('.profile-editor-actions').before(choices);
  choices.onclick=e=>{const b=e.target.closest('[data-avatar]');if(!b)return;selectedAvatar=b.dataset.avatar;choices.querySelectorAll('[data-avatar]').forEach(el=>{const active=el===b;el.setAttribute('aria-pressed',String(active));el.style.outline=active?'3px solid currentColor':''})};
  async function saveAvatar(){
   if(!selectedAvatar)return;
   const response=await fetch('./avatars/'+selectedAvatar+'.png');if(!response.ok)throw Error('Avatar konnte nicht geladen werden');
   const blob=await response.blob();
   const bitmap=await createImageBitmap(blob);
   const canvas=document.createElement('canvas');canvas.width=canvas.height=512;
   const edge=Math.min(bitmap.width,bitmap.height);canvas.getContext('2d').drawImage(bitmap,(bitmap.width-edge)/2,(bitmap.height-edge)/2,edge,edge,0,0,512,512);bitmap.close();
   const encoded=canvas.toDataURL('image/jpeg',.9).split(',')[1];
   const result=await fetch(base(p)+'/Users/'+encodeURIComponent(p.userId)+'/Images/Primary',{method:'POST',headers:{...header(p),'Content-Type':'image/jpeg'},body:encoded});
   if(!result.ok)throw Error('Jellyfin HTTP '+result.status);
   profileImages.delete(profileImageKey(p));
  }
  let chosen=colors.includes(saved.color)?saved.color:colors[i%colors.length];
  const mark=()=>editor.querySelectorAll('[data-color]').forEach(el=>el.classList.toggle('selected',el.dataset.color===chosen));mark();
  editor.querySelector('.profile-color-options').onclick=e=>{const button=e.target.closest('[data-color]');if(button){chosen=button.dataset.color;mark()}};
  editor.querySelector('#profile-cancel').onclick=()=>{editor.hidden=true};
  editor.querySelector('#profile-save').onclick=async()=>{const value=editor.querySelector('#profile-display-name').value.trim().slice(0,30);if(!value)return;const b=editor.querySelector('#profile-save');b.disabled=true;try{await saveAvatar();try{localStorage.setItem(key(p),JSON.stringify({name:value,color:chosen}))}catch{}editor.hidden=true;refresh()}catch(error){alert('Profilbild konnte nicht gespeichert werden: '+error.message)}finally{b.disabled=false}};
 };
 app.querySelector('#edit-profile').onclick=()=>{editing=!editing;app.querySelector('#profile-editor').hidden=true;refresh()};
 app.querySelector('#add-profile').onclick=auth;
 const exit=app.querySelector('#remove-profile');if(exit)exit.onclick=logout
 const surface=app.querySelector('.profiles-cinematic-v42');
 const setBackdrop=media=>{if(surface?.isConnected)surface.style.setProperty('--profile-backdrop','url("'+image(media,'Backdrop',1920).replaceAll('"','%22')+'")')};
 const animateBackdrops=items=>{if(!items.length||!surface?.isConnected)return;setBackdrop(items[0]);if(items.length<2||window.matchMedia('(prefers-reduced-motion:reduce)').matches)return;let at=0;const timer=setInterval(()=>{if(!surface.isConnected){clearInterval(timer);return}if(document.hidden)return;at=(at+1)%items.length;setBackdrop(items[at])},8500)};
 if(featured.length)animateBackdrops(featured);
 else {const account=session();if(account)void api('/Users/'+encodeURIComponent(account.userId)+'/Items?Recursive=true&IncludeItemTypes=Movie,Series&SortBy=DateCreated&SortOrder=Descending&Limit=48&Fields=BackdropImageTags',{},account).then(result=>{if(surface?.isConnected)animateBackdrops((result.Items||[]).filter(media=>media.BackdropImageTags?.length).slice(0,5))}).catch(()=>{})}
}

const p8RowsData={resume:'Weiterschauen',top:'Top 10 für dich',popular:'Heute beliebt',hidden:'Verborgene Schätze',short:'Kurz und spannend',favorites:'Meine Liste',recent:'Kürzlich hinzugefügt',movies:'Filme',series:'Serien',collections:'Sammlungen'};
const p8Themes={violet:'#7c5cfc',green:'#42c977',yellow:'#ffcc32',red:'#f05163',orange:'#ff9448',blue:'#4d9df7'};
function p8Key(){return 'velaris-p8-'+encodeURIComponent(session().url)+'-'+encodeURIComponent(session().userId)}
function p8Prefs(){const defaults={order:Object.keys(p8RowsData),hidden:[],theme:'violet'};try{const x=JSON.parse(localStorage.getItem(p8Key())||'null');if(!x)return defaults;return {order:[...new Set([...(Array.isArray(x.order)?x.order:[]),...defaults.order])].filter(k=>defaults.order.includes(k)),hidden:(Array.isArray(x.hidden)?x.hidden:[]).filter(k=>defaults.order.includes(k)),theme:p8Themes[x.theme]?x.theme:'violet'}}catch{return defaults}}
function p8Save(x){localStorage.setItem(p8Key(),JSON.stringify(x))}
const categoryAccentsV2={home:'#7C5CFC',movies:'#46D369',series:'#7DD3FC',anime:'#FF8A00',animeMovies:'#FFD43B',animation:'#FF6FAE',cartoons:'#00D9C0',favorites:'#E8A0FF',collections:'#D9A86C',youtube:'#FF0033'};
function p8Theme(){VelarisAppearance.apply()}
function p8HomeRows(){const rated=state.items.filter(x=>Number(x.CommunityRating)>0).sort((a,b)=>b.CommunityRating-a.CommunityRating);const groups={resume:state.resume,top:rated.slice(0,10),popular:rated.slice(0,24),hidden:rated.filter(x=>!x.UserData?.Played&&x.CommunityRating>=7).slice(0,24),short:state.items.filter(x=>x.Type==='Movie'&&x.RunTimeTicks>0&&x.RunTimeTicks<=60000000000).slice(0,24),favorites:state.favorites,recent:state.items.slice(0,24),movies:state.items.filter(x=>x.Type==='Movie').slice(0,24),series:state.items.filter(x=>x.Type==='Series').slice(0,24),collections:state.collections||[]};const p=p8Prefs();return p.order.filter(k=>!p.hidden.includes(k)).map(k=>row(p8RowsData[k],groups[k]||[],k)).join('')}
function p8Logo(item){const url=image(item,'Logo',850);return url?'<img class="p8-logo" src="'+esc(url)+'" alt="'+esc(item.Name)+'" onerror="this.hidden=true;this.nextElementSibling.hidden=false"><h1 hidden>'+esc(item.Name)+'</h1>':'<h1>'+esc(item.Name)+'</h1>'}


function p8Customize(){stopHero();const v=p8Prefs();layout('<main class="page p8-customize"><button id="p8-return" class="pill"><span class="glass-arrow glass-left" aria-hidden="true"></span> Zurück</button><h1>Startseite anpassen</h1><p class="hint">Reihen ein-/ausblenden und sortieren · gilt nur für dieses Jellyfin-Profil.</p>'+v.order.map((k,i)=>'<div class="p8-option"><label><input type="checkbox" data-toggle="'+k+'" '+(!v.hidden.includes(k)?'checked':'')+'>'+esc(p8RowsData[k])+'</label><button data-move="'+k+'" data-dir="-1" '+(!i?'disabled':'')+' aria-label="Nach oben verschieben" class="glass-arrow glass-up"></button><button data-move="'+k+'" data-dir="1" '+(i===v.order.length-1?'disabled':'')+' aria-label="Nach unten verschieben" class="glass-arrow glass-down"></button></div>').join('')+'<h2>Darstellung</h2><p class="hint">Wähle eine Farbpalette für alle Bereiche.</p><button id="p8-appearance" class="secondary">Design wählen</button><button id="p8-reset" class="secondary">Zurücksetzen</button></main>');app.querySelector('#p8-return').onclick=render;app.querySelectorAll('[data-toggle]').forEach(el=>el.onchange=()=>{const v=p8Prefs();v.hidden=el.checked?v.hidden.filter(k=>k!==el.dataset.toggle):[...v.hidden,el.dataset.toggle];p8Save(v)});app.querySelectorAll('[data-move]').forEach(el=>el.onclick=()=>{const v=p8Prefs(),i=v.order.indexOf(el.dataset.move),j=i+Number(el.dataset.dir);if(i<0||j<0||j>=v.order.length)return;[v.order[i],v.order[j]]=[v.order[j],v.order[i]];p8Save(v);p8Customize()});app.querySelector('#p8-appearance').onclick=()=>VelarisAppearance.open();app.querySelector('#p8-reset').onclick=()=>{localStorage.removeItem(p8Key());p8Theme();p8Customize()}}
async function p8Collection(id){stopHero();state.origin=()=>p8Collection(id);const account=session();if(!account)return auth();layout('<main class="page">Sammlung wird geladen …</main>');const revision=viewRevision;try{const u=encodeURIComponent(account.userId),[item,members]=await Promise.all([api('/Users/'+u+'/Items/'+encodeURIComponent(id)),velarisPaged((start,limit)=>api('/Users/'+u+'/Items?'+new URLSearchParams({ParentId:String(id),Recursive:'true',SortBy:'ProductionYear',SortOrder:'Ascending',EnableTotalRecordCount:'true',StartIndex:String(start),Limit:String(limit)}),{},account))]);if(!activeView(revision,account.userId))return;const art=image(item,'Backdrop',1300)||image(item,'Primary',800);layout('<main class="p8-collection"><div class="p8-collection-hero" style="--art:url(&quot;'+esc(art)+'&quot;)"><button class="pill" id="p8-collection-back"><span class="glass-arrow glass-left" aria-hidden="true"></span> Zurück</button><div class="p8-collection-copy"><div class="eyebrow">VELARIS KOLLEKTION</div><h1>'+esc(item.Name)+'</h1><p>'+esc(clip(item.Overview,280))+'</p><b>'+members.length+' Titel · chronologisch</b></div></div><div class="page p42-collection-body"><div class="p42-collection-heading"><h2>Alle Titel</h2><span>'+members.length+' Medien</span></div>'+(members.length?'<div class="grid">'+members.map(post).join('')+'</div>':'<p class="empty">Diese Sammlung enthält noch keine Filme oder Serien.</p>')+'</div></main>');app.querySelector('#p8-collection-back').onclick=render;app.querySelectorAll('[data-item]').forEach(b=>b.onclick=()=>detail(b.dataset.item))}catch(e){if(!activeView(revision,account.userId))return;layout('<main class="page"><h1>Sammlung nicht verfügbar</h1><p>'+esc(e.message)+'</p><button id="p8-back" class="secondary">Zurück</button></main>');app.querySelector('#p8-back').onclick=render}}
function p8Preview(item){document.getElementById('p8-preview')?.remove();const art=image(item,'Backdrop',900)||image(item,'Primary',600),playable=['Movie','Episode'].includes(item.Type);app.insertAdjacentHTML('beforeend','<div id="p8-preview" class="p8-overlay"><div class="p8-dialog" role="dialog" aria-modal="true" aria-label="Schnellvorschau '+esc(item.Name)+'"><button class="p8-x">✕</button>'+(art?'<img src="'+esc(art)+'" alt="">':'')+'<div class="p8-dialog-copy"><div class="eyebrow">SCHNELLVORSCHAU</div><h2>'+esc(item.Name)+'</h2><p>'+esc([item.ProductionYear,item.CommunityRating?'★ '+Number(item.CommunityRating).toFixed(1):''].filter(Boolean).join(' · '))+'</p><p>'+esc(clip(item.Overview,190))+'</p><div class="actions">'+(playable?'<button class="primary" id="p8-play">▶ Abspielen</button>':'')+'<button class="secondary" id="p8-detail">Details</button>'+(item.Type!=='BoxSet'?'<button class="secondary" id="p8-fav">♡ Meine Liste</button>':'')+'</div></div></div></div>');const el=app.querySelector('#p8-preview'),escKey=e=>{if(e.key==='Escape')close()},close=()=>{el.remove();window.removeEventListener('keydown',escKey)};window.addEventListener('keydown',escKey);el.onclick=e=>{if(e.target===el)close()};el.querySelector('.p8-x').onclick=close;el.querySelector('#p8-detail').onclick=()=>{close();item.Type==='BoxSet'?p8Collection(item.Id):detail(item.Id)};el.querySelector('#p8-play')?.addEventListener('click',()=>{close();play(item)});el.querySelector('#p8-fav')?.addEventListener('click',async()=>{try{await api('/Users/'+encodeURIComponent(session().userId)+'/FavoriteItems/'+encodeURIComponent(item.Id),{method:item.UserData?.IsFavorite?'DELETE':'POST'});close();load()}catch(e){el.querySelector('#p8-fav').textContent='Fehler: '+e.message}});el.querySelector('.p8-x').focus()}
function p8Wire(){app.querySelectorAll('[data-item]').forEach(b=>{const item=[...state.items,...state.resume,...state.favorites,...(state.collections||[])].find(x=>x.Id===b.dataset.item);if(!item)return;let timer,opened=false;const warm=()=>{if(['Movie','Episode'].includes(item.Type))void p9Warmup(item).catch(()=>{})};b.addEventListener('pointerenter',warm,{once:true,passive:true});b.addEventListener('focus',warm,{once:true});b.onpointerdown=e=>{warm();if(e.pointerType==='mouse')return;opened=false;timer=setTimeout(()=>{opened=true;p8Preview(item)},550)};const cancel=()=>clearTimeout(timer);b.onpointerup=cancel;b.onpointerleave=cancel;b.onpointercancel=cancel;b.oncontextmenu=e=>{e.preventDefault();cancel();p8Preview(item)};b.onclick=e=>{if(opened){e.preventDefault();opened=false;return}item.Type==='BoxSet'?p8Collection(item.Id):detail(item.Id)}})}

// Shared responsive navigation: desktop matches TV; mobile matches native Expo.
const VELARIS_CATEGORIES=[['home','Start'],['movies','Filme'],['series','Serien'],['anime','Anime'],['animeMovies','Anime Filme'],['animation','Animation'],['cartoons','Cartoons'],['favorites','Meine Liste'],['collections','Sammlungen'],['youtube','YouTube']];
const VELARIS_MOBILE_TABS=['home','categories','favorites','profile'];
function desktopNav(){
 const button=([id,label])=>'<button data-tab="'+id+'" type="button" aria-label="'+label+'" aria-current="'+(state.tab===id?'page':'false')+'" class="'+(state.tab===id?'selected':'')+'"><span class="cinema-nav-icon" aria-hidden="true">'+(glyphs[id]||'•')+'</span><span>'+label+'</span></button>';
 return '<nav class="tabs desktop-navigation" aria-label="Medienkategorien">'+VELARIS_CATEGORIES.map(button).join('')+'</nav>';
}
function mobileNav(){
 const mobile=[['home','Start'],['categories','Kategorien'],['favorites','Meine Liste'],['profile','Profil']];
 const tabButton=([id,label])=>'<button type="button" data-mobile-action="'+id+'" aria-label="'+label+'" '+(id==='categories'?'aria-haspopup="dialog" aria-expanded="false" ':'')+'class="'+((state.tab===id||(id==='categories'&&!VELARIS_MOBILE_TABS.includes(state.tab)))?'selected':'')+'"><b aria-hidden="true">'+({home:'⌂',categories:'▦',favorites:'♥',profile:'◉'}[id])+'</b><span>'+label+'</span></button>';
 return '<nav class="tabs mobile-navigation" aria-label="Hauptnavigation">'+mobile.map(tabButton).join('')+'</nav>';
}
function openMobileCategories(){
 if(document.querySelector('#mobile-category-dialog'))return;
 const overlay=document.createElement('div');
 overlay.id='mobile-category-dialog';overlay.className='velaris-category-overlay';
 overlay.innerHTML='<div class="velaris-category-panel" role="dialog" aria-modal="true" aria-label="Kategorien"><div class="velaris-category-panel-head"><h2>Kategorien</h2><button type="button" id="mobile-category-close" aria-label="Schließen">✕</button></div><div class="velaris-category-grid">'+VELARIS_CATEGORIES.map(([id,label])=>'<button type="button" data-category="'+id+'" class="'+(id===state.tab?'selected':'')+'" style="--category-color:var(--accent)"><span class="category-symbol" aria-hidden="true">'+glyphs[id]+'</span><span>'+label+'</span></button>').join('')+'</div></div>';
 document.body.appendChild(overlay);
 const close=()=>{document.removeEventListener('keydown',onKey);overlay.remove();document.querySelector('[data-mobile-action="categories"]')?.setAttribute('aria-expanded','false')};
 const onKey=e=>{if(e.key==='Escape')close()};
 document.addEventListener('keydown',onKey);
 overlay.addEventListener('click',e=>{if(e.target===overlay)close()});
 overlay.querySelector('#mobile-category-close').onclick=close;
 overlay.querySelectorAll('[data-category]').forEach(b=>b.onclick=()=>{const id=b.dataset.category;close();state.tab=id;render()});
 document.querySelector('[data-mobile-action="categories"]')?.setAttribute('aria-expanded','true');
 overlay.querySelector('#mobile-category-close').focus();
}

function layout(inner){const scrollTarget=enterView(inner);viewRevision++;const sectionNames={home:'',movies:'FILME',series:'SERIEN',anime:'ANIME',animeMovies:'ANIME FILME',animation:'ANIMATION',cartoons:'CARTOONS',favorites:'MEINE LISTE',collections:'SAMMLUNGEN',youtube:'YOUTUBE'};const suffix=sectionNames[state.tab]||'';app.innerHTML='<div class="shell"><header class="top"><div class="logo category-logo"><span class="brand-wordmark">Velaris</span>'+(suffix?' <span class="brand-section">'+suffix+'</span>':'')+'</div>'+desktopNav()+'<div class="top-actions"><button type="button" class="pill velaris-cast-home" id="velaris-cast-home" aria-label="Chromecast-Geräte öffnen" title="Mit Chromecast verbinden">'+(typeof VelarisCastBridge!=='undefined'?VelarisCastBridge.icon:'▣')+'</button><button class="pill p9-settings-trigger" id="p9-settings" aria-label="Wiedergabeeinstellungen">▶</button><button class="pill appearance-trigger" id="appearance-trigger" aria-label="Design wählen" title="Design wählen">◉</button><button class="pill p8-settings-trigger" id="p8-settings" aria-label="Startseite anpassen">⚙</button><button class="pill search-trigger" id="search" aria-label="Suche öffnen">⌕ <span>Suche</span></button><button class="avatar" id="profile" title="Profil wechseln">'+profileAvatar(session())+'</button></div></header>'+mobileNav()+inner+'</div>';app.querySelectorAll('[data-tab]').forEach(b=>b.onclick=()=>{state.tab=b.dataset.tab;render()});app.querySelectorAll('[data-mobile-action]').forEach(b=>b.onclick=()=>{const id=b.dataset.mobileAction;if(id==='categories')return openMobileCategories();if(id==='profile')return profilePicker();state.tab=id;render()});app.querySelector('#profile').onclick=()=>{state.active=Math.max(0,Math.min(state.active,state.sessions.length-1));profilePicker()};app.querySelector('#search').onclick=searchUI;app.querySelector('#p8-settings').onclick=p8Customize;app.querySelector('#appearance-trigger').onclick=()=>VelarisAppearance.open();app.querySelector('#p9-settings').onclick=p9Settings;app.querySelector('#velaris-cast-home').onclick=()=>{if(typeof VelarisCastBridge==='undefined')return alert('Cast Bridge ist nicht verfügbar.');VelarisCastBridge.open(null,session())};hydrateProfileImages();p8Theme();if(typeof VelarisCastBridge!=='undefined'&&session()){app.querySelector('#velaris-cast-home').dataset.castAccount=JSON.stringify([session().url,session().userId]);VelarisCastBridge.watch(session())}
 installDesktopAtmosphere(app.querySelector('.shell'));
 // UI-Pass 6: a newly selected desktop category should never be hidden in the horizontal rail.
 if(window.matchMedia('(min-width:850px)').matches){
  const nav=app.querySelector('.top .desktop-navigation');
  const active=nav?.querySelector('button.selected');
  // Scroll only the rail itself: scrollIntoView could move the whole page below the header.
  if(nav&&active){const left=active.offsetLeft,right=left+active.offsetWidth;if(right>nav.scrollLeft+nav.clientWidth)nav.scrollLeft=right-nav.clientWidth+12;else if(left<nav.scrollLeft)nav.scrollLeft=left-12}
 }
 if(scrollTarget!==null)window.scrollTo({top:scrollTarget,behavior:'instant'});
}
/* Pass 4.3: desktop-only header and artwork ambient light. */
let velarisDesktopAtmosphereBound=false;
function installDesktopAtmosphere(shell){
 if(!shell||!window.matchMedia('(min-width:850px)').matches)return;
 const glow=document.createElement('div');glow.className='desktop-ambient-v43';glow.setAttribute('aria-hidden','true');shell.insertBefore(glow,shell.firstChild);
 const featured=state.items.find(item=>item.BackdropImageTags?.length);
 const fallback=featured?image(featured,'Backdrop',900):'';
 let activeUrl='';
 const setArt=url=>{if(!url||url===activeUrl)return;activeUrl=url;glow.style.setProperty('--ambient-art','url("'+url.replaceAll('"','%22')+'")')};
 if(fallback)setArt(fallback);
 const mediaFromTarget=target=>{
  const card=target?.closest?.('[data-item]');
  if(!card||!shell.contains(card))return;
  const item=[...state.items,...state.resume,...state.favorites,...(state.collections||[])].find(media=>media.Id===card.dataset.item);
  if(item)setArt(image(item,item.BackdropImageTags?.length?'Backdrop':'Primary',900));
 };
 shell.addEventListener('pointerover',event=>mediaFromTarget(event.target));
 shell.addEventListener('focusin',event=>mediaFromTarget(event.target));
 shell.addEventListener('pointerleave',()=>{if(fallback)setArt(fallback)});
 if(!velarisDesktopAtmosphereBound){
  velarisDesktopAtmosphereBound=true;
  let scheduled=false;
  window.addEventListener('scroll',()=>{
   if(scheduled)return;scheduled=true;
   requestAnimationFrame(()=>{
    scheduled=false;
    const current=document.querySelector('.shell');
    if(current&&window.matchMedia('(min-width:850px)').matches)current.classList.toggle('desktop-nav-compact-v43',window.scrollY>72);
   });
  },{passive:true});
 }
 shell.classList.toggle('desktop-nav-compact-v43',window.scrollY>72);
}
function post(item,index=999){const src=image(item,'Primary',window.matchMedia('(max-width:849px)').matches?280:400);const prioritized=index<3;const progress=item.UserData?.PlayedPercentage;const kind=item.Type==='Series'?'SERIE':item.Type==='Episode'?'EPISODE':item.Type==='BoxSet'?'SAMMLUNG':'FILM';const meta=[kind,item.ProductionYear>0?item.ProductionYear:'',item.CommunityRating>0?'★ '+Number(item.CommunityRating).toFixed(1):''].filter(Boolean).join(' · ');return '<button class="poster" type="button" data-item="'+esc(item.Id)+'"><div class="poster-art">'+(src?'<img loading="'+(prioritized?'eager':'lazy')+'" '+(prioritized?'fetchpriority="high"':'fetchpriority="low"')+' decoding="async" src="'+esc(src)+'" alt="'+esc(item.Name)+'">':'<div class="placeholder">✦</div>')+(progress>0&&progress<100?'<div class="progress"><i style="width:'+Math.min(100,Math.max(0,progress))+'%"></i></div>':'')+'<div class="poster-focus-meta" aria-hidden="true">'+esc(meta)+'</div></div><span class="poster-title">'+esc(item.Name)+'</span></button>'}
function wireItems(){p8Wire()}
function resumeCard(item,index=999){
 const art=image(item,'Backdrop',window.matchMedia('(max-width:849px)').matches?520:720)||image(item,'Primary',400);
 const p=playbackPercent(item),remaining=remainingMinutes(item);
 const name=item.Type==='Episode'?[item.SeriesName,item.Name].filter(Boolean).join(' · '):item.Name;
 const ep=item.Type==='Episode'&&item.ParentIndexNumber!=null&&item.IndexNumber!=null?'S'+item.ParentIndexNumber+' · E'+item.IndexNumber:'Fortsetzen';
 return '<button class="poster resume-card" type="button" data-item="'+esc(item.Id)+'" aria-label="'+esc(name)+' fortsetzen"><span class="resume-art">'+(art?'<img loading="'+(index<2?'eager':'lazy')+'" '+(index<2?'fetchpriority="high"':'fetchpriority="low"')+' decoding="async" src="'+esc(art)+'" alt="'+esc(name)+'">':'<span class="resume-fallback">▶</span>')+'<span class="resume-play-icon" aria-hidden="true"></span>'+(p>0&&p<100?'<span class="resume-progress"><i style="width:'+p+'%"></i></span>':'')+'</span><span class="resume-title">'+esc(name)+'</span><span class="resume-details">'+esc(ep+(remaining!=null?' · Noch '+remaining+' Min.':''))+'</span></button>';
}
function row(title,items,key=''){
 if(!items.length)return '';
 const contents=items.map((item,i)=>key==='top'?'<div class="p8-ranked" aria-label="Platz '+(i+1)+'"><span class="p8-rank" aria-hidden="true">'+(i+1)+'</span>'+post(item,i)+'</div>':key==='resume'?'<div class="resume-pair"><div class="resume-desktop">'+resumeCard(item,i)+'</div><div class="resume-mobile">'+post(item,i)+'</div></div>':post(item,i)).join('');
 return '<section class="media-section"><h2 class="row-title">'+esc(title)+'<span class="row-arrow glass-arrow" aria-hidden="true"></span></h2><div class="rail'+(key==='resume'?' resume-rail':'')+'">'+contents+'</div></section>';
}

function section(items,title){layout('<main class="page category-page"><header class="category-heading"><h1>VELARIS '+esc(title.toLocaleUpperCase('de-DE'))+'</h1><p>Entdecke '+esc(title)+' in deiner Mediathek</p></header>'+(items.length?'<div class="grid">'+items.map(post).join('')+'</div>':'<div class="empty">Hier sind noch keine Medien vorhanden.</div>')+'</main>');wireItems()}
function cinemaNextPanel(item){
 if(!item)return '';
 const progress=playbackPercent(item),src=image(item,'Backdrop',600)||image(item,'Primary',360),minutes=remainingMinutes(item)??runtimeMinutes(item);
 const subtitle=[item.Type==='Episode'?item.SeriesName:item.Type==='Series'?'Serie':'Film',item.Type==='Episode'&&item.ParentIndexNumber!=null&&item.IndexNumber!=null?'S'+item.ParentIndexNumber+' · E'+item.IndexNumber:item.ProductionYear].filter(Boolean).join(' · ');
 return '<aside class="cinema-next"><h2>Dein nächster Titel</h2><button type="button" class="cinema-next-art" data-next-action="play" aria-label="'+esc(item.Name)+' abspielen">'+(src?'<img src="'+esc(src)+'" alt="" loading="lazy">':'')+'<span aria-hidden="true">▶</span></button><div class="cinema-next-copy"><h3>'+esc(item.Name)+'</h3><p>'+esc(subtitle)+'</p><div class="cinema-next-track"><i style="width:'+Math.max(0,Math.min(100,progress))+'%"></i></div><div class="cinema-next-time"><span>'+Math.round(progress)+'% gesehen</span><span>'+(minutes==null?'':minutes+' Min.')+'</span></div></div><button type="button" class="cinema-next-play" data-next-action="play">▶ '+(progress>0?'Fortsetzen':'Abspielen')+'</button></aside>';
}
function render(){stopHero();state.origin=null;if(!session())return auth();
 const categoryLabels={movies:'Filme',series:'Serien',anime:'Anime',animeMovies:'Anime Filme',animation:'Animation',cartoons:'Cartoons'};
 if(state.tab==='youtube')return globalThis.VelarisYouTube.show();
 if(state.tab==='favorites')return section(state.favorites,'Meine Liste');
 if(state.tab==='collections')return section(state.collections||[],'Sammlungen');
 if(categoryLabels[state.tab])return section(state.categories[state.tab]||[],categoryLabels[state.tab]);
 const featured=state.items.filter(i=>i.BackdropImageTags?.length).slice(0,6);if(!featured.length&&state.items[0])featured.push(state.items[0]);heroIndex=Math.min(heroIndex,Math.max(0,featured.length-1));const h=featured.length?'<section class="hero-stage" aria-label="Im Rampenlicht"><div id="hero-mount"></div><div class="hero-dots" id="hero-dots" role="group" aria-label="Highlights"></div></section>':'<main class="page"><h1>Willkommen bei Velaris</h1><p>Jellyfin hat für diese Anmeldung keine Filme oder Serien an Velaris zurückgegeben.</p><p class="hint" id="catalog-status">'+esc(state.catalogStatus||'API-Abfrage ohne Treffer')+'</p><button type="button" class="primary" id="catalog-retry">Mediathek erneut laden</button></main>';const visibleResume=p8Prefs().hidden.includes('resume')?[]:state.resume;const nextTitle=visibleResume.find(item=>item.Id!==featured[heroIndex]?.Id)||visibleResume[0]||featured[1]||featured[0];const homeContent=featured.length?'<div class="cinema-greeting"><h1>Hallo, '+esc(session().name||"Velaris")+'</h1></div><div class="cinema-hero-grid">'+h+cinemaNextPanel(nextTitle)+'</div>':h;layout(homeContent+'<div class="rows">'+p8HomeRows()+'</div><div class="install">Tipp: In Safari über Teilen → Zum Home-Bildschirm hinzufügen kannst du Velaris wie eine App starten.</div>');wireItems();if(!featured.length){const retry=app.querySelector('#catalog-retry');if(retry)retry.onclick=load;return;}const mount=app.querySelector('#hero-mount'),dots=app.querySelector('#hero-dots');const heroAction=async(action,item)=>{
 if(action==='details')return detail(item.Id);
 if(action!=='play')return;
 if(item.Type!=='Series')return play(item);
 // A series itself is not playable: resolve its next unfinished episode.
 const account=session();
 if(!account)return auth();
 const query='/Shows/'+encodeURIComponent(item.Id)+'/Episodes?UserId='+encodeURIComponent(account.userId)+'&EnableUserData=true&IsMissing=false';
 const data=await api(query,{},account);
 if(session()?.userId!==account.userId||session()?.url!==account.url)return;
 const episodes=(data.Items||[]).filter(ep=>ep.Type==='Episode'&&!ep.IsMissing);
 const episode=episodes.find(ep=>Number(ep.UserData?.PlaybackPositionTicks)>0&&!ep.UserData?.Played)
  ||episodes.find(ep=>!ep.UserData?.Played)||episodes[0];
 if(!episode)return detail(item.Id);
 return play(episode);
};
const safeHeroAction=(action,item)=>{
 stopHero();
 try{
  const result=heroAction(action,item);
  if(result&&typeof result.catch==='function')result.catch(error=>showHeroError(error));
 }catch(error){showHeroError(error)}
};
app.querySelectorAll('[data-next-action]').forEach(button=>button.onclick=()=>{if(nextTitle)safeHeroAction('play',nextTitle)});
const showHeroError=error=>{
 console.error('Velaris hero action failed',error);
 const target=mount.querySelector('#hero-action-error');
 if(target)target.textContent='Aktion fehlgeschlagen: '+(error?.message||'Unbekannter Fehler');
};
const showHero=()=>{
 const item=featured[heroIndex],src=image(item,'Backdrop',window.matchMedia('(max-width:849px)').matches?1100:1920);
 const heroMeta=[item.ProductionYear,item.Type==='Series'?'SERIE':item.Type==='Movie'?'FILM':'',Number(item.CommunityRating)>0?'★ '+Number(item.CommunityRating).toFixed(1):''].filter(Boolean).join(' · ');
 const heroGenres=Array.isArray(item.Genres)?item.Genres.slice(0,3).join(' · '):'';
 mount.innerHTML='<div class="hero hero-cinematic-v41" style="--hero:url(&quot;'+esc(src)+'&quot;)"><div class="hero-copy"><div class="eyebrow">✦ IM RAMPENLICHT</div>'+p8Logo(item)+(heroMeta?'<div class="velaris-hero-meta">'+esc(heroMeta)+'</div>':'')+(heroGenres?'<div class="velaris-hero-genres">'+esc(heroGenres)+'</div>':'')+'<p>'+esc(clip(item.Overview||'Entdecke deine Mediathek.',260))+'</p><div class="actions"><button type="button" class="primary" data-hero-action="play">▶ Abspielen</button><button type="button" class="secondary" data-hero-action="details">ⓘ Mehr Infos</button></div><p id="hero-action-error" class="hero-action-error" role="alert"></p></div></div>';
 if(window.matchMedia('(min-width:850px)').matches){const ambient=app.querySelector('.desktop-ambient-v43');if(ambient)ambient.style.setProperty('--ambient-art','url("'+src.replaceAll('"','%22')+'")')}
 dots.innerHTML=featured.map((x,i)=>'<button type="button" class="hero-dot '+(i===heroIndex?'active':'')+'" data-slide="'+i+'" aria-label="Highlight '+(i+1)+': '+esc(x.Name)+'" aria-pressed="'+(i===heroIndex)+'"></button>').join('');
};
mount.onclick=event=>{
 const button=event.target.closest('button[data-hero-action]');
 if(!button||!mount.contains(button))return;
 event.preventDefault();
 safeHeroAction(button.dataset.heroAction,featured[heroIndex]);
};
dots.onclick=event=>{
 const button=event.target.closest('button[data-slide]');
 if(!button||!dots.contains(button))return;
 heroIndex=Number(button.dataset.slide);
 showHero();scheduleHero();
};
const scheduleHero=()=>{
 stopHero();
 if(featured.length<=1||window.matchMedia('(prefers-reduced-motion: reduce)').matches)return;
 heroTimer=setInterval(()=>{
  const interacting=mount.matches(':hover')||mount.contains(document.activeElement)||dots.matches(':hover')||dots.contains(document.activeElement);
  if(!document.hidden&&!interacting){heroIndex=(heroIndex+1)%featured.length;showHero()}
 },6500);
};
showHero();scheduleHero()}
async function load(){
 stopHero();const account=session();if(!account)return auth();
 layout('<main class="page skeleton-page"><div class="skeleton skeleton-banner"></div><div class="skeleton skeleton-heading"></div><div class="skeleton-rail">'+Array(6).fill('<div class="skeleton skeleton-poster"></div>').join('')+'</div><p class="hint">Deine Mediathek wird geladen …</p></main>');
 const revision=viewRevision,u=encodeURIComponent(account.userId),root='/Users/'+u+'/Items';
 const owned=()=>session()?.userId===account.userId&&session()?.url===account.url;
 // Jellyfin 10.11.x may return zero for /Users/{id}/Items?Recursive=true
 // even when the same authenticated user can browse their libraries.
 // Retry through /Items using the same user's access token; keep that
 // endpoint for subsequent pages once it has returned media.
 let globalItemsFallback=false;
 const page=async(extra,start,limit)=>{
  const query=new URLSearchParams({...extra,EnableTotalRecordCount:'true',StartIndex:String(start),Limit:String(limit)});
  query.set('UserId',account.userId);
  const globalPath='/Items?'+query;
  if(globalItemsFallback)return api(globalPath,{},account);
  const primary=await api(root+'?'+query,{},account);
  if(start!==0||(primary.Items||[]).length)return primary;
  try{
   const alternative=await api(globalPath,{},account);
   if((alternative.Items||[]).length){
    globalItemsFallback=true;
    console.info('Velaris: Jellyfin user-scoped item query returned no results; using authenticated /Items fallback');
    return alternative;
   }
  }catch(error){console.warn('Velaris Jellyfin catalog fallback unavailable',error)}
  return primary;
 };
 try{
  // Show the first results immediately. Never hold the entire interface behind
  // all Jellyfin libraries, favorites and optional home-row requests.
  const first=await page({Recursive:'true',IncludeItemTypes:'Movie,Series',SortBy:'DateCreated',SortOrder:'Descending',Fields:'Overview,Genres,Tags'},0,VELARIS_PAGE_SIZE);
  if(!activeView(revision,account.userId))return;
  let initial=first.Items||[];
  let initialLibraries=[];
  state.catalogStatus='Globale Suche: '+initial.length+' Treffer.';
  if(!initial.length){
   // Folder-first browsing is the same approach Jellyfin's own UI uses.
   // A broken recursive global query must not hide an otherwise accessible library.
   try{
    const views=await api('/Users/'+u+'/Views',{},account);
    if(!activeView(revision,account.userId))return;
    const folders=(views.Items||[]).filter(v=>v.Id&&['movies','tvshows'].includes(v.CollectionType)||v.Id&&velarisLibraryKind(v));
    state.catalogStatus+=' Bibliotheken: '+folders.length+'.';
    const results=await Promise.allSettled(folders.map(async v=>{
     const extra={ParentId:v.Id,Recursive:'true',IncludeItemTypes:'Movie,Series',Fields:'Overview,Genres,Tags',SortBy:'DateCreated',SortOrder:'Descending'};
     // Explicit userId in /Items and ParentId reduce Jellyfin 10.11 query failures.
     const data=await api('/Items?'+new URLSearchParams({...extra,UserId:account.userId,StartIndex:'0',Limit:String(VELARIS_PAGE_SIZE)}),{},account);
     return {kind:velarisLibraryKind(v),items:data.Items||[],total:data.TotalRecordCount};
    }));
    if(!activeView(revision,account.userId))return;
    const success=results.filter(x=>x.status==='fulfilled').map(x=>x.value);
    const unique=new Map();
    for(const entry of success)for(const item of entry.items)if(item?.Id&&['Movie','Series'].includes(item.Type))unique.set(String(item.Id),item);
    initial=Array.from(unique.values());
    initialLibraries=success;
    state.catalogStatus+=' Bibliotheksabfrage: '+initial.length+' Titel; '+(results.length-success.length)+' Fehler.';
   }catch(error){
    state.catalogStatus+=' Bibliotheksabfrage fehlgeschlagen: '+(error?.message||'Unbekannt');
   }
  }
  state.items=initial;
  state.categories=velarisBuildCategories(initial,initialLibraries);
  state.resume=[];state.favorites=[];state.collections=[];
  render();
  // render() advances viewRevision; do not reset a page the user opens during
  // background refreshes. Data still updates for later navigation.
  let firstViewRevision=viewRevision;
  const updateVisible=()=>{if(owned()&&viewRevision===firstViewRevision&&state.tab==='home'){render();firstViewRevision=viewRevision}};
  void (async()=>{
   try{
    const all=await velarisPaged((start,limit)=>start===0?Promise.resolve(first):page({Recursive:'true',IncludeItemTypes:'Movie,Series',SortBy:'DateCreated',SortOrder:'Descending',Fields:'Overview,Genres,Tags'},start,limit));
    if(!owned())return;
    const combined=new Map(state.items.map(item=>[String(item.Id),item]));
    for(const item of all)if(item?.Id)combined.set(String(item.Id),item);
    state.items=Array.from(combined.values());
    state.categories=velarisBuildCategories(state.items,initialLibraries);
    updateVisible();
    const views=await api('/Users/'+u+'/Views',{},account).catch(error=>{console.warn('Velaris library views unavailable',error);return {Items:[]}});
    if(!owned())return;
    const recognized=(views.Items||[]).map(v=>({...v,kind:velarisLibraryKind(v)})).filter(v=>v.kind&&v.Id);
    const memberships=await Promise.allSettled(recognized.map(async library=>({
     kind:library.kind,
     items:await velarisPaged((start,limit)=>page({ParentId:library.Id,Recursive:'true',IncludeItemTypes:'Movie,Series',Fields:'Genres,Tags'},start,limit))
    })));
    if(!owned())return;
    const libraries=memberships.filter(x=>x.status==='fulfilled').map(x=>x.value);
    state.categories=velarisBuildCategories(state.items,[...initialLibraries,...libraries]);
    updateVisible();
   }catch(error){console.warn('Velaris background catalog refresh failed',error)}
  })();
  void (async()=>{
   const optional=await Promise.allSettled([
    api('/Users/'+u+'/Items/Resume?Limit=40&Fields=Overview',{},account),
    velarisPaged((start,limit)=>page({Recursive:'true',Filters:'IsFavorite',IncludeItemTypes:'Movie,Series'},start,limit)),
    velarisPaged((start,limit)=>page({Recursive:'true',IncludeItemTypes:'BoxSet'},start,limit))
   ]);
   if(!owned())return;
   const [resume,favs,collections]=optional.map(result=>result.status==='fulfilled'?result.value:[]);
   state.resume=resume?.Items||[];state.favorites=favs||[];state.collections=collections||[];
   updateVisible();
  })().catch(error=>console.warn('Velaris optional home rows failed',error));
 }catch(e){
  if(!activeView(revision,account.userId))return;
  layout('<main class="page"><h1>Verbindung fehlgeschlagen</h1><p>'+esc(e.message)+'</p><button id="retry" class="primary">Erneut versuchen</button> <button class="secondary" id="logout">Abmelden</button></main>');
  app.querySelector('#retry').onclick=load;app.querySelector('#logout').onclick=logout;
 }
}
// Returning from playback can reuse existing catalog/posters immediately.
function refreshHomePlaybackRows(){
 const account=session();if(!account)return;
 const uid=account.userId,server=account.url,revision=viewRevision;
 void api('/Users/'+encodeURIComponent(uid)+'/Items/Resume?Limit=40&Fields=Overview',{},account).then(result=>{
  if(session()?.userId!==uid||session()?.url!==server)return;
  state.resume=result.Items||[];
  if(viewRevision===revision&&state.tab==='home'&&app.querySelector('.shell'))render();
 }).catch(error=>console.warn('Velaris playback row refresh failed',error));
}
function searchUI(){
 stopHero();state.origin=searchUI;
 layout('<main class="page search-page"><div class="eyebrow">VELARIS ENTDECKEN</div><h1>Was möchtest du ansehen?</h1><div class="search-box"><span aria-hidden="true">⌕</span><input aria-label="Filme und Serien suchen" id="query" type="search" autocomplete="off" placeholder="Filme, Serien, Schauspieler …"></div><p id="search-count" class="hint"></p><div id="results" class="grid search-results"></div></main>');
 const q=app.querySelector('#query'),results=app.querySelector('#results'),count=app.querySelector('#search-count');
 q.value=state.query;
 // The catalog does not carry cast lists, so people are looked up on the server.
 const account=session(),revision=viewRevision;
 let peopleTerm='',peopleIds=new Set(),peopleTimer=null;
 const findPeople=term=>{
  clearTimeout(peopleTimer);
  if(term===peopleTerm)return;
  peopleTerm=term;peopleIds=new Set();
  if(term.length<3||!account)return;
  peopleTimer=setTimeout(async()=>{
   try{
    const people=await api('/Persons?'+new URLSearchParams({searchTerm:term,UserId:account.userId,Limit:'5'}),{},account);
    const ids=(people.Items||[]).filter(p=>p.Name?.toLocaleLowerCase('de').includes(term)).map(p=>p.Id);
    if(!ids.length)return;
    const found=await api('/Users/'+encodeURIComponent(account.userId)+'/Items?'+new URLSearchParams({Recursive:'true',IncludeItemTypes:'Movie,Series',PersonIds:ids.join(','),Limit:'200'}),{},account);
    if(peopleTerm!==term||!activeView(revision,account.userId)||!results.isConnected)return;
    peopleIds=new Set((found.Items||[]).map(item=>String(item.Id)));
    update();
   }catch(error){console.warn('Velaris person search failed',error)}
  },300);
 };
 const update=()=>{
  state.query=q.value;
  const term=q.value.trim().toLocaleLowerCase('de');
  findPeople(term);
  const matches=state.items.filter(i=>!term||i.Name?.toLocaleLowerCase('de').includes(term)||peopleIds.has(String(i.Id))||(i.Genres||[]).some(g=>g.toLocaleLowerCase('de').includes(term)));
  count.textContent=term?matches.length+' Treffer':'Deine gesamte Mediathek';
  results.innerHTML=matches.length?matches.map(post).join(''):'<div class="search-empty"><span>⌕</span><h2>Keine Treffer</h2><p>Versuche es mit einem anderen Titel oder Genre.</p></div>';
  wireItems();
 };
 q.oninput=update;update();
 if(window.matchMedia('(min-width: 850px)').matches)q.focus();
}
function runtimeMinutes(item){return item.RunTimeTicks?Math.round(item.RunTimeTicks/600000000):null}
function playbackPercent(item){const p=item?.UserData?.PlayedPercentage;const ticks=item?.UserData?.PlaybackPositionTicks||0;return Math.min(100,Math.max(0,Number.isFinite(p)?p:item?.RunTimeTicks?ticks/item.RunTimeTicks*100:0))}
function remainingMinutes(item){const total=runtimeMinutes(item);const elapsed=(item?.UserData?.PlaybackPositionTicks||0)/600000000;return total!=null&&elapsed>0?Math.max(0,Math.ceil(total-elapsed)):null}
function itemBadges(item){const streams=item.MediaSources?.[0]?.MediaStreams||[];const video=streams.find(x=>x.Type==='Video'),audio=streams.find(x=>x.Type==='Audio');const badges=[];if(video?.Width>=3800)badges.push('4K');else if(video?.Height>=1080)badges.push('Full HD');else if(video?.Height>=720)badges.push('HD');if(/dolbyvision/i.test(video?.VideoRangeType||''))badges.push('Dolby Vision');else if(video?.VideoRange&&video.VideoRange.toUpperCase()!=='SDR')badges.push('HDR');if(audio?.Channels>=6)badges.push('5.1 Audio');if(streams.some(x=>x.Type==='Subtitle'))badges.push('Untertitel');return badges}
function episodeStatus(ep){if(ep.UserData?.Played)return {kind:'watched',label:'✓ Gesehen'};const p=playbackPercent(ep);if(p>0&&p<100)return {kind:'resume',label:'Fortsetzen'};return null}
function episodeCard(ep,index){const picture=image(ep,'Primary',520);const p=playbackPercent(ep),status=episodeStatus(ep),mins=runtimeMinutes(ep),remaining=remainingMinutes(ep);return '<button class="episode-card" type="button" data-episode="'+esc(ep.Id)+'" aria-label="'+esc(ep.Name)+' abspielen"><span class="episode-art">'+(picture?'<img loading="lazy" alt="" src="'+esc(picture)+'">':'<span class="episode-art-empty">▶</span>')+'<span class="episode-play">▶</span>'+(status?'<span class="episode-status '+status.kind+'">'+esc(status.label)+'</span>':'')+(p>0&&p<100?'<span class="episode-progress"><i style="width:'+p+'%"></i></span>':'')+'</span><span class="episode-body"><strong>'+esc((ep.IndexNumber??index+1)+'. '+(ep.Name||'Episode'))+'</strong><span class="episode-meta">'+esc(['S'+String(ep.ParentIndexNumber??1).padStart(2,'0')+' · E'+String(ep.IndexNumber??index+1).padStart(2,'0'),remaining!=null?'Noch '+remaining+' Min.':mins!=null?mins+' Min.':''].filter(Boolean).join(' · '))+'</span><span class="episode-overview">'+esc(ep.Overview||'Keine Beschreibung verfügbar.')+'</span></span><span class="episode-arrow glass-arrow" aria-hidden="true"></span></button>'}
async function detail(id){
 stopHero();const account=session();if(!account)return auth();layout('<main class="page skeleton-page"><div class="skeleton skeleton-banner"></div><div class="skeleton skeleton-heading"></div></main>');
 const revision=viewRevision;
 try{
  const item=await api('/Users/'+encodeURIComponent(account.userId)+'/Items/'+encodeURIComponent(id));
  if(!activeView(revision,account.userId))return;
  state.detail=item;
  const backdrop=image(item,'Backdrop',1400)||image(item,'Primary',950),canPlay=['Movie','Episode'].includes(item.Type),fav=!!item.UserData?.IsFavorite;
  const played=!!item.UserData?.Played,remaining=remainingMinutes(item),quality=itemBadges(item),people=(item.People||[]).filter(p=>p.Name).slice(0,12);
  const meta=[item.ProductionYear,item.Type==='Series'?'Serie':item.Type==='Episode'?'Episode':'Film',item.Type!=='Series'&&runtimeMinutes(item)?runtimeMinutes(item)+' Min.':'',item.OfficialRating,item.CommunityRating?'★ '+Number(item.CommunityRating).toFixed(1):''].filter(Boolean);
  layout('<main class="details-screen"><div class="detail-hero">'+(backdrop?'<img class="detail-back" src="'+esc(backdrop)+'" alt="">':'')+'<button class="detail-return pill" id="back" type="button"><span class="glass-arrow glass-left" aria-hidden="true"></span> Zurück</button></div><div class="detail-content"><div class="eyebrow">'+esc(item.Type==='Series'?'SERIE AUF VELARIS':item.Type==='Episode'?'EPISODE AUF VELARIS':'FILM AUF VELARIS')+'</div><h1>'+esc(item.Name)+'</h1>'+(played?'<div class="watched-banner">✓ Bereits gesehen</div>':'')+'<div class="detail-meta">'+esc(meta.join(' · '))+'</div>'+(quality.length?'<div class="quality-row">'+quality.map(q=>'<span class="quality-badge">'+esc(q)+'</span>').join('')+'</div>':'')+'<div class="detail-actions">'+(canPlay?'<button class="primary detail-play" id="play" type="button">▶ '+(remaining!=null?'Fortsetzen':'Abspielen')+'</button>':'')+'<button class="secondary" id="velaris-cast-open" type="button">▣ Auf TV abspielen</button><button class="secondary detail-favorite" id="fav" type="button" aria-pressed="'+fav+'"><span class="favorite-symbol">'+(fav?'♥':'♡')+'</span><span>Meine Liste</span></button></div>'+(remaining!=null?'<p class="resume-hint">▶ Fortsetzen · Noch '+remaining+' Min.</p>':'')+(item.Genres?.length?'<p class="genres">'+esc(item.Genres.slice(0,5).join(' · '))+'</p>':'')+(people.length?'<section class="cast-section"><h2 class="section-kicker">CAST & CREW</h2><div class="cast-scroll">'+people.map(p=>'<button class="cast-person" type="button" data-person="'+esc(p.Name)+'"><strong>'+esc(p.Name)+'</strong><span>'+esc(p.Role||p.Type||'Mitwirkende')+'</span></button>').join('')+'</div></section>':'')+(item.Overview?'<section class="story-section"><h2 class="section-kicker">HANDLUNG</h2><p>'+esc(item.Overview)+'</p></section>':'')+(item.Type==='Series'?'<section class="series-section p42-series-section"><div class="series-title"><h2>Episoden</h2><span id="season-count"></span></div><label class="season-label" for="season-select">Staffel auswählen</label><select id="season-select" class="season-select" aria-label="Staffel auswählen"></select><div id="episode-list" class="episode-list" aria-live="polite"><p class="hint">Staffeln werden geladen …</p></div></section>':'')+'</div></main>');
  // layout() increments viewRevision; follow-up season requests belong to the new detail view.
  const detailRevision=viewRevision;
  const onDetailPage=()=>activeView(detailRevision,account.userId)&&!!app.querySelector('.details-screen');
  // Prepare only playable detail items; this request does not start transcoding.
  if(canPlay)void p9Warmup(item,account).catch(()=>{});
  app.querySelector('#back').onclick=()=>(state.origin||render)();
  if(canPlay)app.querySelector('#play').onclick=event=>{
    event.preventDefault();
    try{play(item)}catch(err){
      console.error('Velaris player start failed',err);
      const button=app.querySelector('#play');
      if(button?.isConnected)button.insertAdjacentHTML('afterend','<p class="error" role="alert">Player konnte nicht gestartet werden: '+esc(err.message||'Unbekannter Fehler')+'</p>');
    }
  };
  const castButton=app.querySelector('#velaris-cast-open');
  if(castButton){
   castButton.onclick=event=>{
    event.preventDefault();
    const fail=message=>{
     const existing=app.querySelector('#velaris-cast-error');
     if(existing)existing.remove();
     castButton.insertAdjacentHTML('afterend','<p id="velaris-cast-error" class="error" role="alert">'+esc(message)+'</p>');
    };
    try{
     if(!canPlay)return fail('Bitte zuerst einen Film oder eine Episode auswählen.');
     if(typeof VelarisCastBridge==='undefined'||typeof VelarisCastBridge.open!=='function'){
      return fail('Cast Bridge nicht geladen. Bitte Velaris aktualisieren (Version 4.5.0).');
     }
     VelarisCastBridge.open(item,account);
    }catch(error){
     console.error('Velaris Cast Bridge dialog failed',error);
     fail('Cast-Fenster konnte nicht geöffnet werden: '+(error?.message||'Unbekannter Fehler'));
    }
   };
  }
  app.querySelector('#fav').onclick=async()=>{
   const button=app.querySelector('#fav');if(!button)return;button.disabled=true;
   try{await api('/Users/'+encodeURIComponent(session().userId)+'/FavoriteItems/'+encodeURIComponent(item.Id),{method:fav?'DELETE':'POST'});await load();await detail(id)}
   catch(err){button.disabled=false;button.insertAdjacentHTML('afterend','<p class="error" role="alert">'+esc(err.message)+'</p>')}
  };
  app.querySelectorAll('[data-person]').forEach(b=>b.onclick=()=>{state.query=b.dataset.person;searchUI()});
  if(item.Type==='Series'){
   const select=app.querySelector('#season-select'),panel=app.querySelector('#episode-list');
   try{
    const data=await api('/Shows/'+encodeURIComponent(id)+'/Seasons?UserId='+encodeURIComponent(session().userId));
    if(!onDetailPage()||!select.isConnected)return;
    const seasons=data.Items||[];
    app.querySelector('#season-count').textContent=seasons.length+' '+(seasons.length===1?'Staffel':'Staffeln');
    if(!seasons.length){panel.innerHTML='<p class="empty">Keine Staffeln vorhanden.</p>';select.hidden=true;return}
    select.innerHTML=seasons.map((x,i)=>'<option value="'+esc(x.Id)+'">'+esc(x.Name||'Staffel '+(i+1))+'</option>').join('');
    const initial=seasons.find(x=>x.IndexNumber===1)||seasons.find(x=>x.IndexNumber>0)||seasons[0];
    select.value=initial.Id;
    let revision=0;
    const showSeason=async()=>{
     const version=++revision,seasonId=select.value;
     panel.innerHTML='<p class="hint">Episoden werden geladen …</p>';
     try{
      const result=await api('/Shows/'+encodeURIComponent(id)+'/Episodes?UserId='+encodeURIComponent(session().userId)+'&SeasonId='+encodeURIComponent(seasonId)+'&Fields=Overview&EnableUserData=true&IsMissing=false');
      if(version!==revision||!onDetailPage()||!panel.isConnected)return;
      const episodes=result.Items||[];
      panel.innerHTML=episodes.length?episodes.map(episodeCard).join(''):'<p class="empty">Keine Episoden vorhanden.</p>';
      // Keep the native browser user gesture: a network await before play()
      // causes Safari/iOS to reject autoplay and makes episode taps appear inert.
      const episodesById=new Map(episodes.map(ep=>[String(ep.Id),ep]));
      panel.querySelectorAll('[data-episode]').forEach(b=>{
       // Warm only the episode the user is about to play; avoid an entire season of requests.
       const warm=()=>{const ep=episodesById.get(b.dataset.episode);if(ep)void p9Warmup(ep,account).catch(()=>{})};
       b.addEventListener('pointerenter',warm,{once:true});
       b.addEventListener('focus',warm,{once:true});
       b.onclick=event=>{
       event.preventDefault();
       if(!onDetailPage())return;
       const ep=episodesById.get(b.dataset.episode);
       if(!ep)return;
       try{play(ep)}
       catch(err){
        console.error('Velaris episode player failed',err);
        if(panel.isConnected)panel.insertAdjacentHTML('beforeend','<p class="error" role="alert">Folge konnte nicht gestartet werden: '+esc(err.message||'Unbekannter Fehler')+'</p>');
       }
       };
      });
     }catch(err){if(version===revision&&onDetailPage()&&panel.isConnected)panel.innerHTML='<p class="error" role="alert">Episoden konnten nicht geladen werden: '+esc(err.message)+'</p>'}
    };
    select.onchange=showSeason;
    await showSeason();
   }catch(err){if(onDetailPage()&&panel.isConnected)panel.innerHTML='<p class="error" role="alert">Staffeln konnten nicht geladen werden: '+esc(err.message)+'</p>'}
  }
 }catch(err){if(!activeView(revision,account.userId))return;layout('<main class="page"><h1>Details nicht erreichbar</h1><p>'+esc(err.message)+'</p><button id="detail-retry" class="primary">Erneut versuchen</button><button id="detail-back" class="secondary">Zurück</button></main>');app.querySelector('#detail-retry').onclick=()=>detail(id);app.querySelector('#detail-back').onclick=()=>(state.origin||render)()}
}

let castPlayPending=false;
async function play(item){
 if(!['Movie','Episode'].includes(item?.Type)||typeof VelarisCastBridge==='undefined')return p9Play(item);
 if(castPlayPending)return;
 const account=session();
 castPlayPending=true;
 try{
  if(await VelarisCastBridge.playConnected(item,account)){VelarisCastBridge.open(null,account);return}
 }catch(error){alert('Cast-Verbindung konnte nicht geprüft oder der Film nicht übertragen werden: '+error.message+' — bitte Cast-Verbindung prüfen.');return}
 finally{castPlayPending=false}
 if(session()===account)return p9Play(item)
}
function p9LegacyPlayer(item){stopHero();if(item.Type==='Series')return detail(item.Id);const s=session();const id=encodeURIComponent(item.Id);const token=encodeURIComponent(s.token);const source=base(s)+'/Videos/'+id+'/master.m3u8?api_key='+token+'&VideoCodec=h264&AudioCodec=aac&TranscodingContainer=ts';app.insertAdjacentHTML('beforeend','<div class="video-wrap" id="player"><div class="player-top"><button class="secondary video-close" id="close-player">‹ Zurück</button><div class="player-title">'+esc(item.Name)+'</div></div><video controls playsinline autoplay preload="metadata" aria-label="Videoplayer: '+esc(item.Name)+'"></video><div class="player-note" id="player-note" role="status">Stream wird geladen …</div></div>');const node=app.querySelector('#player'),video=node.querySelector('video');video.addEventListener('playing',()=>{const note=node.querySelector('#player-note');if(note)note.textContent=''});video.src=source;const resumeSeconds=(item.UserData?.PlaybackPositionTicks||0)/10000000;let didResume=false;video.addEventListener('loadedmetadata',()=>{if(!didResume&&resumeSeconds>10&&Number.isFinite(video.duration)&&resumeSeconds<video.duration-15){didResume=true;video.currentTime=resumeSeconds}});let timer=0;const report=async event=>{if(!Number.isFinite(video.currentTime)||video.currentTime<0)return;const body={ItemId:item.Id,PositionTicks:Math.floor(video.currentTime*10000000),IsPaused:video.paused,PlayMethod:'Transcode'};try{await api('/Sessions/Playing/'+event,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)})}catch{}};video.addEventListener('playing',()=>report(''));video.addEventListener('timeupdate',()=>{if(video.currentTime-timer>15){timer=video.currentTime;report('Progress')}});video.addEventListener('ended',()=>report('Stopped'));const close=()=>{report('Stopped');video.pause();video.removeAttribute('src');video.load();node.remove();load()};node.querySelector('#close-player').onclick=close;video.addEventListener('error',()=>{const note=node.querySelector('#player-note');if(note)note.textContent=video.dataset.fallback?'Wiedergabe fehlgeschlagen. Bitte Jellyfin-Streaming und HTTPS prüfen.':'Alternativen Stream versuchen …';if(video.dataset.fallback)return;video.dataset.fallback='1';video.src=base(s)+'/Videos/'+id+'/stream.mp4?static=false&api_key='+token+'&VideoCodec=h264&AudioCodec=aac';video.load()})}
async function logout(){if(typeof p9FinishCastForAccount==='function')p9FinishCastForAccount();if(state.sessions.length&&typeof VelarisCastBridge!=='undefined'){try{await VelarisCastBridge.disconnectAccount(session())}catch{if(!confirm('Cast-Verbindung konnte nicht getrennt werden. Trotzdem abmelden?'))return;VelarisCastBridge.leave(session())}}stopHero();viewRevision++;if(!state.sessions.length)return auth();state.sessions.splice(state.active,1);state.active=0;state.items=[];state.categories={};state.catalogStatus='';state.resume=[];state.favorites=[];state.query='';save();state.sessions.length?profilePicker():auth()}
if('serviceWorker' in navigator&&location.protocol==='https:')navigator.serviceWorker.register('./sw.js').catch(()=>{});
if(state.sessions.length)profilePicker();else auth();
