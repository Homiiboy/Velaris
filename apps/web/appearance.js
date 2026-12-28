/* Velaris 5.0: device-local palette preferences, independent of Jellyfin sessions. */
(function(){
 const {palettes,accents,defaultPalette}=window.VelarisPaletteData;
 const key='velaris-appearance-v5';
 const valid=(obj,k)=>Object.prototype.hasOwnProperty.call(obj,k);
 const normalize=value=>({palette:valid(palettes,value?.palette)?value.palette:defaultPalette,accent:valid(accents,value?.accent)?value.accent:'auto',oled:value?.oled===true});
 let prefs=normalize(null);
 try{prefs=normalize(JSON.parse(localStorage.getItem(key)||'null'))}catch{}
 function apply(){
  const p=palettes[prefs.palette], accent=accents[prefs.accent].color||p.accent;
  const root=document.documentElement;
  root.dataset.palette=prefs.palette;
  const tokens={background:prefs.oled?'#000000':p.background,surface:p.surface,'surface-raised':p.surfaceAlt,'text-primary':p.text,'text-secondary':p.muted,accent,'accent-contrast':p.onAccent,'on-accent':p.onAccent,focus:accent,border:p.border,progress:accent};
  for(const [name,value] of Object.entries(tokens))root.style.setProperty('--'+name,value);
  document.querySelector('meta[name=theme-color]')?.setAttribute('content',tokens.background);
 }
 function update(value){prefs=normalize({...prefs,...value});try{localStorage.setItem(key,JSON.stringify(prefs))}catch{}apply()}
 function open(){
  if(document.querySelector('#appearance-dialog'))return;
  const dialog=document.createElement('dialog');dialog.id='appearance-dialog';dialog.className='appearance-dialog';
  const render=()=>{
   dialog.innerHTML='<header><h2>Design wählen</h2><button type="button" class="appearance-close" aria-label="Schließen">✕</button></header><p>Nur die Farben ändern sich. Alle Ansichten bleiben gleich.</p><div class="appearance-grid">'+Object.entries(palettes).map(([id,p])=>'<button type="button" class="appearance-choice" data-palette-choice="'+id+'" aria-pressed="'+(prefs.palette===id)+'"><span class="appearance-preview" style="--preview-bg:'+p.background+';--preview-surface:'+p.surface+';--preview-raised:'+p.surfaceAlt+';--preview-accent:'+p.accent+'"><i></i><b></b><em></em></span><span>'+p.label+(id===defaultPalette?' <small>Standard</small>':'')+(prefs.palette===id?' ✓':'')+'</span></button>').join('')+'</div><details '+(prefs.accent!=='auto'?'open':'')+'><summary>Akzentfarbe individuell anpassen</summary><div class="appearance-accents">'+Object.entries(accents).map(([id,a])=>'<button type="button" data-accent-choice="'+id+'" aria-pressed="'+(prefs.accent===id)+'"><span style="background:'+(a.color||palettes[prefs.palette].accent)+'"></span>'+a.label+'</button>').join('')+'</div></details><label class="appearance-oled"><span>OLED-Modus<br><small>Reines Schwarz als Hintergrund</small></span><input type="checkbox" '+(prefs.oled?'checked':'')+'></label><button type="button" class="appearance-done">Fertig</button>';
   dialog.querySelectorAll('[data-palette-choice]').forEach(b=>b.onclick=()=>{update({palette:b.dataset.paletteChoice,accent:'auto'});render();dialog.querySelector('[aria-pressed=true]')?.focus()});
   dialog.querySelectorAll('[data-accent-choice]').forEach(b=>b.onclick=()=>{update({accent:b.dataset.accentChoice});render()});
   dialog.querySelector('input').onchange=e=>update({oled:e.target.checked});
   dialog.querySelector('.appearance-close').onclick=dialog.querySelector('.appearance-done').onclick=()=>dialog.close();
  };
  document.body.append(dialog);dialog.addEventListener('close',()=>dialog.remove());dialog.addEventListener('click',e=>{if(e.target===dialog)dialog.close()});render();dialog.showModal();
 }
 window.VelarisAppearance={apply,open,get prefs(){return {...prefs}},update};
 apply();
})();
