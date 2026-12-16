const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const source=fs.readFileSync(require('node:path').join(__dirname,'receiver.js'),'utf8');
function harness(){
 const nodes=new Map(), listeners={}, style={}, player={style:{}};
 const node=id=>{if(!nodes.has(id))nodes.set(id,{hidden:false,textContent:'',style:{}});return nodes.get(id)};
 let state='IDLE',time=0,clock=1000,load,tick;
 const manager={getPlayerState:()=>state,getMediaInformation:()=>({metadata:{title:'Test'}}),getCurrentTimeSec:()=>time,getDurationSec:()=>100,setMessageInterceptor:(_,fn)=>load=fn,addEventListener:(event,fn)=>listeners[event]=fn};
 const events=Object.fromEntries(['PLAYING','PAUSE','BUFFERING','PLAYER_LOAD_COMPLETE','MEDIA_STATUS','MEDIA_FINISHED','ERROR'].map(x=>[x,x]));
 vm.runInNewContext(source,{URLSearchParams,location:{search:''},document:{getElementById:node,querySelector:()=>player,documentElement:{style:{setProperty:(k,v)=>style[k]=v}}},window:{cast:{framework:true},addEventListener(){}},cast:{framework:{CastReceiverContext:{getInstance:()=>({getPlayerManager:()=>manager,start(){}})},CastReceiverOptions:class{},events:{EventType:events},messages:{PlayerState:{IDLE:'IDLE',PLAYING:'PLAYING',PAUSED:'PAUSED',BUFFERING:'BUFFERING'},MessageType:{LOAD:'LOAD'}}}},Date:{now:()=>clock},setInterval:fn=>{tick=fn;return 1},clearInterval(){},setTimeout:fn=>fn()});
 return {node,style,load:r=>load(r),state:s=>{state=s;tick()},advance:n=>{clock+=n;tick()},time:n=>{time=n;tick()},listeners};
}
test('idle, load, playback, pause, finish',()=>{
 const h=harness();
 assert.equal(h.node('standby').hidden,false);
 h.load({media:{customData:{theme:'green'}}});
 assert.equal(h.node('standby').hidden,true);
 assert.equal(h.style['--velaris-accent'],'#56d990');
 h.state('PLAYING');h.time(25);
 assert.equal(h.node('media-progress').style.width,'25%');
 h.advance(11000);assert.equal(h.node('playback-chrome').hidden,true);
 h.state('PAUSED');assert.equal(h.node('playback-chrome').hidden,false);
 h.state('IDLE');assert.equal(h.node('standby').hidden,false);
});
test('unknown theme falls back and error returns to standby',()=>{
 const h=harness();h.load({media:{customData:{theme:'constructor'}}});
 assert.equal(h.style['--velaris-accent'],'#a88aff');
 h.listeners.ERROR();
 assert.equal(h.node('standby').hidden,false);
 assert.match(h.node('standby-message').textContent,/fehlgeschlagen/);
});
