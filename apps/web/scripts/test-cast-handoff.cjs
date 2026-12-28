const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const vm=require('node:vm');

function bridge(){
 const context=vm.createContext({
  document:{addEventListener(){}},
  window:{addEventListener(){}},
 });
 vm.runInContext(fs.readFileSync(path.join(__dirname,'../cast-bridge.js'),'utf8'),context);
 return vm.runInContext('VelarisCastBridge',context);
}
function player(paused=false){
 return {paused,currentTime:123.75,readyState:2,plays:0,dataset:{},addEventListener(){},
  pause(){this.paused=true;},play(){this.plays++;this.paused=false;return Promise.resolve();}};
}
test('handoff freezes the local position before casting',()=>{
 const video=player(), handoff=bridge().playerHandoff(video,{isConnected:true});
 assert.equal(handoff.take(),123.75);
 assert.equal(video.paused,true);
 assert.equal(video.dataset.velarisCastHandoff,'1');
 handoff.failed();
 assert.equal(video.plays,1);
 assert.equal(video.dataset.velarisCastHandoff,undefined);
});
test('failed handoff does not resume a previously paused video',()=>{
 const video=player(true), handoff=bridge().playerHandoff(video,{isConnected:true});
 handoff.take();handoff.failed();
 assert.equal(video.plays,0);
});
test('unready or removed players do not overwrite the saved position',()=>{
 const video=player();video.readyState=0;
 const handoff=bridge().playerHandoff(video,{isConnected:true});
 assert.equal(handoff.take(),null);
 const removed=bridge().playerHandoff(player(),{isConnected:false});
 assert.equal(removed.take(),null);
});
