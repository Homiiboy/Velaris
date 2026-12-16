import { useEffect, useRef, useState } from 'react';
import { Platform, Pressable, StyleSheet, Text, View } from 'react-native';
import { CastButton, MediaPlayerState, useMediaStatus, useRemoteMediaClient, useStreamPosition } from 'react-native-google-cast';
import { VideoAirPlayButton } from 'expo-video';
import type { VideoPlayer } from 'expo-video';
import type { JellyfinItem, JellyfinMediaSource, JellyfinPlaybackInfo, Session } from '@/types/jellyfin';
import { getPrimaryImageUrl, reportPlaybackProgress, reportPlaybackStart, reportPlaybackStopped } from '@/services/jellyfin';
import { colors } from '@/theme';
import { useVelarisTheme } from '@/context/ThemeContext';

const ticks=(seconds:number)=>Math.max(0,Math.floor(seconds*10_000_000));

type Props={
 session:Session; item:JellyfinItem; source?:JellyfinMediaSource; info:JellyfinPlaybackInfo|null;
 playbackUrl:string; player:VideoPlayer;
};

export function CastControls({session,item,source,info,playbackUrl,player}:Props){
 const {accent,accentColor}=useVelarisTheme();
 const client=useRemoteMediaClient(); const status=useMediaStatus(); const position=useStreamPosition(5); const loaded=useRef('');
 const positionRef=useRef<number|null>(null);
 const [error,setError]=useState('');
 const [trackMenu,setTrackMenu]=useState<'audio'|'text'|null>(null);
 const remoteTracks=status?.mediaInfo?.mediaTracks??[];
 const activeIds=status?.activeTrackIds??[];
 async function chooseTrack(kind:'audio'|'text',id:number|null){
  if(!client)return;
  try{const sameKind=remoteTracks.filter(t=>String(t.type).toLowerCase()===kind).map(t=>t.id);await client.setActiveMediaTracks([...activeIds.filter(i=>!sameKind.includes(i)),...(id===null?[]:[id])]);setTrackMenu(null);setError('')}
  catch{setError('Spurwechsel fehlgeschlagen.')}
 }
 const [attempt,setAttempt]=useState(0);
 const [idle,setIdle]=useState(false);
 const observedPlayback=useRef(false);
 const stoppedByUser=useRef(false);
 useEffect(()=>{setIdle(false);observedPlayback.current=false;stoppedByUser.current=false},[item.Id,client]);
 useEffect(()=>{
  const state=status?.playerState;
  if(state===MediaPlayerState.PLAYING||state===MediaPlayerState.PAUSED||state===MediaPlayerState.BUFFERING){observedPlayback.current=true;setIdle(false)}
  else if(state===MediaPlayerState.IDLE&&(observedPlayback.current||stoppedByUser.current)){setIdle(true)}
 },[status?.playerState]);
 useEffect(()=>{if(!client){loaded.current='';setError('')}},[client]);
 useEffect(()=>{player.allowsExternalPlayback=true},[player]);
 useEffect(()=>{positionRef.current=position},[position]);

 useEffect(()=>{
   if(!client||!playbackUrl||loaded.current===item.Id)return;
   let cancelled=false;
   loaded.current=item.Id; setError('');setIdle(false);observedPlayback.current=false;stoppedByUser.current=false;player.pause();
   const start=(item.UserData?.PlaybackPositionTicks||0)/10_000_000;
   const contentType=playbackUrl.includes('.m3u8')||playbackUrl.includes('TranscodingContainer=ts')?'application/x-mpegURL':'video/mp4';
   client.loadMedia({
     autoplay:true,startTime:start,
     mediaInfo:{
       contentUrl:playbackUrl,contentType,customData:{theme:accent},
       streamDuration:item.RunTimeTicks?item.RunTimeTicks/10_000_000:undefined,
       metadata:{
         type:'generic',
         title:item.Name,
         subtitle:item.SeriesName||item.ProductionYear?.toString(),
         images:[{url:getPrimaryImageUrl(session,item.Id,item.PrimaryImageTag)}]
       }
     }
   }).then(()=>{if(cancelled)return;return reportPlaybackStart(session,{ItemId:item.Id,MediaSourceId:source?.Id,PlaySessionId:info?.PlaySessionId,PositionTicks:ticks(start),PlayMethod:source?.TranscodingUrl?'Transcode':source?.DirectStreamUrl?'DirectStream':'DirectPlay'}).catch(()=>{})}).catch(()=>{if(!cancelled){loaded.current='';setError('Cast fehlgeschlagen. Prüfe, ob der Fernseher Jellyfin erreichen kann.')}});
   return()=>{cancelled=true};
 },[client,source?.Id,playbackUrl,item.Id,attempt]);

 useEffect(()=>{
   if(!client||position==null||loaded.current!==item.Id||idle||status?.playerState===MediaPlayerState.IDLE)return;
   reportPlaybackProgress(session,{ItemId:item.Id,MediaSourceId:source?.Id,PlaySessionId:info?.PlaySessionId,PositionTicks:ticks(position),IsPaused:status?.playerState===MediaPlayerState.PAUSED,PlayMethod:source?.TranscodingUrl?'Transcode':source?.DirectStreamUrl?'DirectStream':'DirectPlay'}).catch(()=>{});
 },[position,idle,status?.playerState]);

 useEffect(()=>()=>{const finalPosition=positionRef.current;if(client&&finalPosition!=null)reportPlaybackStopped(session,{ItemId:item.Id,MediaSourceId:source?.Id,PlaySessionId:info?.PlaySessionId,PositionTicks:ticks(finalPosition),PlayMethod:source?.TranscodingUrl?'Transcode':source?.DirectStreamUrl?'DirectStream':'DirectPlay'}).catch(()=>{})},[client,source?.Id]);

 return <View style={styles.wrap}>
   {!!error&&<View><Text style={styles.hint}>{error}</Text><Pressable accessibilityRole="button" onPress={()=>setAttempt(a=>a+1)}><Text style={styles.name}>Erneut versuchen</Text></Pressable></View>}
   {!!client&&idle&&<View style={styles.option}><Text style={styles.hint}>Verbunden · Bereit zum Streamen</Text></View>}
   {!!client&&!idle&&<View style={styles.option}>
    <Pressable accessibilityRole="button" accessibilityLabel="10 Sekunden zurück" onPress={()=>{void client.seek({position:Math.max(0,(position??0)-10)}).catch(()=>{})}}><Text style={styles.name}>↶ 10</Text></Pressable>
    <Pressable accessibilityRole="button" onPress={()=>{void (status?.playerState===MediaPlayerState.PAUSED?client.play():client.pause()).catch(()=>{})}}><Text style={styles.name}>{status?.playerState===MediaPlayerState.PAUSED?'▶ Weiter':'Ⅱ Pause'}</Text></Pressable>
    <Pressable accessibilityRole="button" accessibilityLabel="10 Sekunden vor" onPress={()=>{void client.seek({position:Math.min(item.RunTimeTicks?item.RunTimeTicks/10_000_000:Infinity,(position??0)+10)}).catch(()=>{})}}><Text style={styles.name}>10 ↷</Text></Pressable>
    <Pressable accessibilityRole="button" onPress={()=>{stoppedByUser.current=true;void client.stop().then(()=>setIdle(true)).catch(()=>{stoppedByUser.current=false;setError('Stopp fehlgeschlagen.')})}}><Text style={styles.name}>■ Stopp</Text></Pressable>
   </View>}
   {!!client&&!idle&&<View style={styles.option}>
    <Pressable accessibilityRole="button" onPress={()=>setTrackMenu(trackMenu==='audio'?null:'audio')}><Text style={styles.name}>Audio</Text></Pressable>
    <Pressable accessibilityRole="button" onPress={()=>setTrackMenu(trackMenu==='text'?null:'text')}><Text style={styles.name}>Untertitel</Text></Pressable>
   </View>}
   {!!client&&!idle&&!!trackMenu&&<View style={{gap:12,paddingHorizontal:14}}>
    {trackMenu==='text'&&<Pressable onPress={()=>void chooseTrack('text',null)}><Text style={styles.name}>Aus</Text></Pressable>}
    {remoteTracks.filter(t=>String(t.type).toLowerCase()===trackMenu).map(t=><Pressable key={t.id} accessibilityRole="button" onPress={()=>void chooseTrack(trackMenu,t.id)}><Text style={[styles.name,activeIds.includes(t.id)&&{color:accentColor}]}>{t.name||t.language||String(t.id)}</Text></Pressable>)}
    {!remoteTracks.some(t=>String(t.type).toLowerCase()===trackMenu)&&<Text style={styles.hint}>Keine separat auswählbare Cast-Spur verfügbar.</Text>}
   </View>}
   <View style={styles.option}><CastButton style={styles.cast}/><View><Text style={styles.name}>Chromecast / Google TV</Text><Text style={styles.hint}>{client?'Verbunden – Wiedergabe wird am TV gesteuert':'Tippen, um ein Cast-Gerät auszuwählen'}</Text></View></View>
   {Platform.OS==='ios'&&<View style={styles.option}><VideoAirPlayButton style={styles.airplay} tint="#fff" activeTint="#fff"/><View><Text style={styles.name}>AirPlay</Text><Text style={styles.hint}>{player.isExternalPlaybackActive?'AirPlay ist aktiv':'Apple TV oder AirPlay-Fernseher auswählen'}</Text></View></View>}
 </View>;
}
const styles=StyleSheet.create({wrap:{gap:10,marginTop:24},option:{minHeight:58,backgroundColor:'transparent',borderWidth:0,flexDirection:'row',alignItems:'center',paddingHorizontal:14,gap:13},cast:{width:44,height:44,tintColor:'#fff',backgroundColor:'transparent'},airplay:{width:44,height:44,backgroundColor:'transparent'},name:{color:colors.text,fontWeight:'800',fontSize:14},hint:{color:colors.muted,fontSize:11,marginTop:3}});
