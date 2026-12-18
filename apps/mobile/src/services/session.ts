import * as SecureStore from 'expo-secure-store';
import { Asset } from 'expo-asset';
import { File } from 'expo-file-system';
import { jellyfinAuthorizationHeader } from '@/lib/device';
import type { Session } from '@/types/jellyfin';
import { profileLimit } from '@/theme';

export type VelarisProfile={id:string;name:string;avatar:number;photoUri?:string;accentColor?:string;session:Session};
const PROFILES_KEY='velaris.profiles.v1';
const ACTIVE_KEY='velaris.activeProfile.v1';
const LEGACY_KEY='velaris.jellyfin.session';
const PICKER_KEY='velaris.profilePicker.v1';
async function readProfiles():Promise<VelarisProfile[]>{const raw=await SecureStore.getItemAsync(PROFILES_KEY);if(!raw)return [];try{return JSON.parse(raw) as VelarisProfile[]}catch{return []}}
async function persistProfiles(p:VelarisProfile[]){await SecureStore.setItemAsync(PROFILES_KEY,JSON.stringify(p))}
export async function addProfile(session:Session,avatar=0){const profiles=await readProfiles();const id=session.serverId+':'+session.user.Id;const i=profiles.findIndex(p=>p.id===id);const next={id,name:session.user.Name,avatar,session};if(i>=0)profiles[i]={...profiles[i],session};else{if(profiles.length>=profileLimit)throw new Error('Es können maximal 5 Profile angelegt werden.');profiles.push(next)}await persistProfiles(profiles);await SecureStore.setItemAsync(ACTIVE_KEY,id);await SecureStore.setItemAsync(LEGACY_KEY,JSON.stringify(session));return next}
export async function updateProfileAccent(id:string,accentColor:string){const profiles=await readProfiles();const profile=profiles.find(p=>p.id===id);if(profile&&/^#[0-9a-fA-F]{6}$/.test(accentColor)){profile.accentColor=accentColor;await persistProfiles(profiles)}}
export async function updateProfileName(id:string,name:string){const profiles=await readProfiles();const profile=profiles.find(p=>p.id===id);const trimmed=name.trim().slice(0,30);if(profile&&trimmed){profile.name=trimmed;await persistProfiles(profiles)}}
const AVATARS=[require('../../assets/AvatarRot.png'),require('../../assets/AvatarBlau.png'),require('../../assets/AvatarRobbeWeiss.png'),require('../../assets/AvatarRobbeGrau.png')];
const imageHeaders=(s:Session)=>({'X-Emby-Token':s.accessToken,Authorization:jellyfinAuthorizationHeader()});
async function uploadProfileImage(s:Session,uri:string){
 let encoded:string;
 if(uri.startsWith('file:')||uri.startsWith('content:')){
  const file=new File(uri);
  if(file.size>8*1024*1024)throw new Error('Profilbild zu groß.');
  encoded=await file.base64();
 }else{
  const response=await fetch(uri);
  const buffer=await response.arrayBuffer();
  if(buffer.byteLength>8*1024*1024)throw new Error('Profilbild zu groß.');
  const bytes=new Uint8Array(buffer);
  let binary='';
  for(let i=0;i<bytes.length;i+=8192)binary+=String.fromCharCode(...bytes.subarray(i,i+8192));
  encoded=btoa(binary);
 }
 const mime=encoded.startsWith('iVBOR')?'image/png':encoded.startsWith('/9j/')?'image/jpeg':null;
 if(!mime)throw new Error('Bitte ein PNG- oder JPEG-Bild auswählen.');
 if(!encoded)throw new Error('Profilbild konnte nicht gelesen werden.');
 const result=await fetch(s.serverUrl+'/Users/'+encodeURIComponent(s.user.Id)+'/Images/Primary',{method:'POST',headers:{...imageHeaders(s),'Content-Type':mime},body:encoded});
 if(!result.ok)throw new Error('Jellyfin konnte das Profilbild nicht speichern ('+result.status+').');
}
async function sharedProfile(p:VelarisProfile):Promise<VelarisProfile>{
 try{
  const response=await fetch(p.session.serverUrl+'/Users/Me',{headers:imageHeaders(p.session)});
  if(!response.ok)return p;
  const user=await response.json();
  if(!user.PrimaryImageTag)return {...p,photoUri:undefined};
  return {...p,photoUri:p.session.serverUrl+'/Users/'+encodeURIComponent(p.session.user.Id)+'/Images/Primary?maxWidth=256&tag='+encodeURIComponent(user.PrimaryImageTag)+'&api_key='+encodeURIComponent(p.session.accessToken)};
 }catch{return p}
}
export async function loadProfiles(){return Promise.all((await readProfiles()).map(sharedProfile))}
export async function updateProfileAvatar(id:string,avatar:number){const p=await readProfiles();const x=p.find(v=>v.id===id);if(x){if(!Number.isInteger(avatar)||avatar<0||avatar>=AVATARS.length)throw new Error('Avatar nicht verfügbar');const asset=Asset.fromModule(AVATARS[avatar]);await asset.downloadAsync();if(!asset.localUri)throw new Error('Avatar konnte nicht geladen werden');await uploadProfileImage(x.session,asset.localUri);x.avatar=avatar;delete x.photoUri;await persistProfiles(p)}}
export async function updateProfilePhoto(id:string,photoUri:string){const p=await readProfiles();const x=p.find(v=>v.id===id);if(x){await uploadProfileImage(x.session,photoUri);delete x.photoUri;await persistProfiles(p)}}
export async function removeProfile(id:string){const p=(await readProfiles()).filter(v=>v.id!==id);await persistProfiles(p);const a=await SecureStore.getItemAsync(ACTIVE_KEY);if(a===id)await SecureStore.deleteItemAsync(ACTIVE_KEY)}
export async function loadSession():Promise<Session|null>{const p=await readProfiles();const a=await SecureStore.getItemAsync(ACTIVE_KEY);const x=p.find(v=>v.id===a);if(x)return x.session;const raw=await SecureStore.getItemAsync(LEGACY_KEY);if(!raw)return null;try{return JSON.parse(raw) as Session}catch{return null}}
export async function getActiveProfile(){const p=await readProfiles();const a=await SecureStore.getItemAsync(ACTIVE_KEY);const found=p.find(v=>v.id===a);return found?sharedProfile(found):null}
export async function shouldShowProfilePicker(){return (await SecureStore.getItemAsync(PICKER_KEY))!=='0'}
export async function setProfilePickerEnabled(enabled:boolean){await SecureStore.setItemAsync(PICKER_KEY,enabled?'1':'0')}
export async function switchProfile(id:string){const p=await readProfiles();const x=p.find(v=>v.id===id);if(!x)throw new Error('Profil nicht gefunden.');await SecureStore.setItemAsync(ACTIVE_KEY,id);await SecureStore.setItemAsync(LEGACY_KEY,JSON.stringify(x.session));return x.session}
export async function saveSession(session:Session){await addProfile(session)}
export async function clearSession(){await SecureStore.deleteItemAsync(LEGACY_KEY);await SecureStore.deleteItemAsync(ACTIVE_KEY)}
