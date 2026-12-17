/* Velaris startup intro: approved 3-second timeline, original synthesized sound. */
(()=>{
 const DURATION=3000;
 const host=document.createElement('div');
 host.id='velaris-intro';
 host.setAttribute('aria-hidden','true');
 host.style.cssText='position:fixed;inset:0;z-index:2147483647;background:#030305;display:grid;place-items:center;pointer-events:none';
 host.innerHTML='<svg viewBox="0 0 640 360" style="width:100%;height:100%;max-width:100vw;max-height:100vh"><defs><linearGradient id="vi-rainbow" x1="0%" y1="0%" x2="100%" y2="100%"><stop stop-color="#36cfff"/><stop offset=".25" stop-color="#416aff"/><stop offset=".48" stop-color="#be45ff"/><stop offset=".7" stop-color="#ff4277"/><stop offset="1" stop-color="#ffc74d"/></linearGradient><radialGradient id="vi-halo"><stop stop-color="#8038ed" stop-opacity=".15"/><stop offset="1" stop-color="#8038ed" stop-opacity="0"/></radialGradient></defs><ellipse id="vi-h" cx="320" cy="170" rx="200" ry="150" fill="url(#vi-halo)" opacity="0"/><g id="vi-v" opacity="0" style="transform-origin:320px 160px"><text x="320" y="215" text-anchor="middle" font-family="Arial, Helvetica, sans-serif" font-size="168" font-weight="800" fill="#8b45ed">V</text><text id="vi-c" x="320" y="215" text-anchor="middle" font-family="Arial, Helvetica, sans-serif" font-size="168" font-weight="800" fill="url(#vi-rainbow)">V</text></g><text id="vi-w" x="324.5" y="262" text-anchor="middle" font-size="27" font-family="Arial, Helvetica, sans-serif" font-weight="600" letter-spacing="9" fill="#fff" opacity="0">VELARIS</text><text id="vi-t" x="320" y="287" text-anchor="middle" font-size="12" font-family="Arial, Helvetica, sans-serif" font-weight="400" letter-spacing="1.15" fill="#b9b4c3" opacity="0">Dein Streaming. Deine Welt.</text></svg>';
 const pref=key=>{try{return localStorage.getItem(key)!=='off'}catch{return true}};
 if(!pref('velaris-intro-animation')||matchMedia('(prefers-reduced-motion: reduce)').matches)return;
 document.body.appendChild(host);
 let ctx=null;
 const finish=()=>{host.remove();if(ctx)ctx.close().catch(()=>{});ctx=null;};
 setTimeout(finish,DURATION);
 const animate=(id,frames,duration,delay=0)=>host.querySelector('#vi-'+id).animate(frames,{duration,delay,fill:'both',easing:'ease-in-out'});
 try{
 animate('v',[{opacity:0,transform:'scale(.94)'},{opacity:1,transform:'scale(1)'}],650);
 animate('c',[{opacity:1},{opacity:0}],1000,850);
 animate('w',[{opacity:0},{opacity:1}],650,1550);
 animate('t',[{opacity:0},{opacity:1}],550,2000);
 animate('h',[{opacity:0},{opacity:1}],1850);
 }catch{finish();return}
 if(!pref('velaris-intro-sound'))return;
 try{
 const Audio=window.AudioContext||window.webkitAudioContext;if(!Audio)return;
 ctx=new Audio();
 // Never wait for a gesture or delay startup if browser autoplay is blocked.
 if(ctx.state!=='running'){ctx.close().catch(()=>{});ctx=null;return}
 const now=ctx.currentTime,master=ctx.createGain();master.gain.value=.252;master.connect(ctx.destination);
 for(const [f,d,len,v,type] of [[48,0,.9,.4,'sine'],[96,.12,1.05,.21,'sine'],[144,.35,1.3,.12,'triangle'],[192,.85,1.55,.18,'sine'],[288,1.1,1.3,.13,'sine'],[384,1.25,1.2,.09,'triangle'],[576,1.4,.95,.055,'sine']]){
 const o=ctx.createOscillator(),g=ctx.createGain();o.type=type;o.frequency.value=f;g.gain.setValueAtTime(.0001,now+d);g.gain.exponentialRampToValueAtTime(v,now+d+.12);g.gain.exponentialRampToValueAtTime(.0001,now+d+len);o.connect(g);g.connect(master);o.start(now+d);o.stop(now+d+len+.02);
 }
 }catch{}
})();
