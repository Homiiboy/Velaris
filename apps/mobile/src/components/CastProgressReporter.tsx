import { useEffect, useRef } from 'react';
import { AppState } from 'react-native';
import { MediaPlayerState, useMediaStatus, useRemoteMediaClient, useStreamPosition } from 'react-native-google-cast';
import { useAuth } from '@/context/AuthContext';
import { reportPlaybackStart, reportPlaybackProgress, reportPlaybackStopped } from '@/services/jellyfin';
import type { Session } from '@/types/jellyfin';

type Report = Parameters<typeof reportPlaybackStart>[1];
type Active = { session:Session; event:Report; last:number; paused:boolean; sent:number };
let queue=Promise.resolve();
function send(fn:()=>Promise<unknown>){queue=queue.catch(()=>{}).then(async()=>{await fn()}).catch(()=>{});}
export function CastProgressReporter(){
 const {session}=useAuth();
 const client=useRemoteMediaClient(), status=useMediaStatus(), position=useStreamPosition(5);
 const active=useRef<Active|null>(null);
 function finish(){
  const old=active.current;
  if(!old)return;
  active.current=null;
  send(()=>reportPlaybackStopped(old.session,{...old.event,PositionTicks:old.last,IsPaused:old.paused}));
 }
 useEffect(()=>{
  const data=status?.mediaInfo?.customData as {velarisPlayback?:{itemId:string;userId:string;serverId:string;mediaSourceId?:string;playSessionId?:string;playMethod?:Report['PlayMethod']}}|undefined;
  const meta=data?.velarisPlayback;
  if(!client||!session||!meta||meta.userId!==session.user.Id||meta.serverId!==session.serverId){finish();return}
  const playing=status?.playerState===MediaPlayerState.PLAYING||status?.playerState===MediaPlayerState.PAUSED||status?.playerState===MediaPlayerState.BUFFERING;
  if(!playing){if(status?.playerState===MediaPlayerState.IDLE)finish();return}
  if(position==null||!Number.isFinite(position))return;
  const ticks=Math.max(0,Math.floor(position*10000000));
  const paused=status?.playerState===MediaPlayerState.PAUSED;
  if(active.current&&(active.current.event.ItemId!==meta.itemId||active.current.event.PlaySessionId!==meta.playSessionId))finish();
  if(!active.current){
   const event:Report={ItemId:meta.itemId,MediaSourceId:meta.mediaSourceId,PlaySessionId:meta.playSessionId,PlayMethod:meta.playMethod,PositionTicks:ticks,IsPaused:paused};
   active.current={session,event,last:ticks,paused,sent:Date.now()};
   send(()=>reportPlaybackStart(session,event));
  }else{
   const a=active.current, changed=a.paused!==paused;
   a.last=ticks;a.paused=paused;
   if(changed||Date.now()-a.sent>=5000){a.sent=Date.now();send(()=>reportPlaybackProgress(a.session,{...a.event,PositionTicks:ticks,IsPaused:paused}));}
  }
 },[client,session,status,position]);
 useEffect(()=>{const sub=AppState.addEventListener('change',()=>{const a=active.current;if(a)send(()=>reportPlaybackProgress(a.session,{...a.event,PositionTicks:a.last,IsPaused:a.paused}));});return()=>sub.remove()},[]);
 return null;
}
