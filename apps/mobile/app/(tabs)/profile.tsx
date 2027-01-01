import { GlassArrow } from '@/components/GlassArrow';
import { useEffect, useState } from 'react';
import { Alert, Image, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { Redirect, router } from 'expo-router';
import { useAuth } from '@/context/AuthContext';
import { updateProfileAvatar } from '@/services/session';
import { VelarisHeader } from '@/components/VelarisHeader';
import { colors, profileLimit } from '@/theme';
import { accentOptions, paletteOptions, useVelarisTheme, usePaletteStyles } from '@/context/ThemeContext';
import { clearHiddenResume } from '@/services/continueVisibility';

const AVATARS=[{image:require('../../assets/AvatarRot.png'),label:'Rot'},{image:require('../../assets/AvatarBlau.png'),label:'Blau'},
 {image:require('../../assets/AvatarRobbeWeiss.png'),label:'Weiße Robbe'},
 {image:require('../../assets/AvatarRobbeGrau.png'),label:'Graue Robbe'}];

export default function ProfileScreen(){
 const colors=useVelarisTheme().colors;
 const styles=usePaletteStyles(makeStyles);

 const {palette,accent,accentColor,oled,display,setPalette,setAccent,setOled,setDisplay}=useVelarisTheme();
 const {session,profiles,switchProfile,refreshProfiles}=useAuth();const[avatar,setAvatar]=useState(0);const[photoUri,setPhotoUri]=useState<string|undefined>();const[saving,setSaving]=useState(false);
 useEffect(()=>{const p=profiles.find(p=>p.id===session?.serverId+':'+session?.user.Id);setAvatar(p?.avatar??0);setPhotoUri(p?.photoUri)},[session,profiles]);
 if(!session)return <Redirect href="/connect"/>;
 const activeId=session.serverId+':'+session.user.Id;
 async function saveAvatar(i:number){if(saving)return;setSaving(true);try{await updateProfileAvatar(activeId,i);await refreshProfiles()}catch(e){Alert.alert('Profilbild',e instanceof Error?e.message:'Speichern fehlgeschlagen')}finally{setSaving(false)}}
 return <View style={{flex:1,backgroundColor:colors.background}}><VelarisHeader back/><ScrollView style={styles.page} contentContainerStyle={styles.content}><Text style={styles.title}>Profile</Text>
 <View style={styles.current}><View style={styles.avatar}>{photoUri?<Image source={{uri:photoUri}} style={styles.photo}/>:<Image source={AVATARS[avatar%AVATARS.length].image} style={styles.photo}/>}</View><View style={{flex:1,minWidth:0}}><Text numberOfLines={2} style={styles.name}>{session.user.Name}</Text><Text numberOfLines={2} style={styles.server}>{session.serverUrl}</Text></View></View>
 <Text style={styles.section}>Profilbild</Text><Text style={styles.or}>{saving?'Bild wird gespeichert …':'Wähle einen Velaris-Avatar aus.'}</Text><View style={styles.avatars}>{AVATARS.map((a,i)=><Pressable key={a.label} disabled={saving} onPress={()=>saveAvatar(i)} style={[styles.avatarChoice,avatar===i&&styles.selected]}><Image source={a.image} style={styles.choiceImage}/><Text numberOfLines={2} style={styles.choiceLabel}>{a.label}</Text></Pressable>)}</View>
 <Text style={styles.section}>Darstellung</Text>
 <Text style={styles.settingsSub}>Design wählen – nur die Farben ändern sich.</Text>
 <View style={styles.paletteChoices}>{paletteOptions.map(choice=><Pressable key={choice.key}
  accessibilityRole="radio" accessibilityState={{selected:palette===choice.key}} accessibilityLabel={choice.label}
  onPress={()=>{void setPalette(choice.key)}} style={[styles.paletteChoice,{borderColor:palette===choice.key?choice.accent:colors.border}]}>
  <View style={[styles.palettePreview,{backgroundColor:choice.background}]}><View style={{flex:1,borderRadius:4,backgroundColor:choice.surface}}/><View style={{flex:2,gap:5}}><View style={{flex:1,borderRadius:4,backgroundColor:choice.surfaceAlt}}/><View style={{height:9,width:'55%',borderRadius:3,backgroundColor:choice.accent}}/></View></View>
  <Text style={{color:colors.text,fontWeight:'800',fontSize:13}}>{choice.label}{palette===choice.key?' ✓':''}</Text>
  {choice.key==='polar'&&<Text style={styles.settingsSub}>Standard</Text>}
 </Pressable>)}</View>
 <Text style={styles.settingsSub}>Akzentfarbe individuell anpassen</Text>
 <View style={styles.accentChoices}>{accentOptions.map(choice=><Pressable key={choice.key}
   accessibilityRole="radio" accessibilityState={{selected:accent===choice.key}}
   accessibilityLabel={`Theme ${choice.label}`}
   onPress={()=>{void setAccent(choice.key)}}
   style={[styles.accentChoice,{borderColor:accent===choice.key?(choice.color??colors.accent):colors.border}]}>
   <View style={[styles.accentSwatch,{backgroundColor:choice.color??colors.accent}]}>{accent===choice.key&&<Text style={styles.accentTick}>✓</Text>}</View>
   <Text style={styles.accentLabel}>{choice.label}</Text>
 </Pressable>)}</View>
 <Pressable accessibilityRole="switch" accessibilityState={{checked:oled}} onPress={()=>{void setOled(!oled)}} style={styles.displayRow}><Text style={styles.settingsTitle}>OLED-Modus</Text><Text style={{color:accentColor}}>{oled?"AN":"AUS"}</Text></Pressable>
 {([
   ['autoHero','Highlights automatisch wechseln'],
   ['animations','Sanfte Animationen'],
   ['previews','Poster-Vorschau bei Fokus']
 ] as const).map(([key,label])=><Pressable key={key}
   accessibilityRole="switch" accessibilityState={{checked:display[key]}}
   onPress={()=>{void setDisplay({...display,[key]:!display[key]})}}
   style={styles.displayRow}><Text style={styles.settingsTitle}>{label}</Text>
   <Text style={[styles.displayState,{color:display[key]?accentColor:colors.muted}]}>{display[key]?'AN':'AUS'}</Text>
 </Pressable>)}
 <Text style={styles.section}>Einstellungen</Text>
 <Pressable style={[styles.settingsRow,{marginBottom:9}]} onPress={()=>router.push('/home-customize')}>
  <View style={{flex:1,minWidth:0}}><Text style={styles.settingsTitle}>Startseite anpassen</Text><Text style={styles.settingsSub}>Reihen anzeigen, ausblenden und sortieren</Text></View>
  <GlassArrow/>
 </Pressable>
 <Pressable style={[styles.settingsRow,{marginBottom:9}]} onPress={()=>{
   Alert.alert('Weiterschauen', 'Ausgeblendete Titel auf diesem Gerät wieder anzeigen?', [
     {text:'Abbrechen',style:'cancel'},
     {text:'Wiederherstellen',onPress:()=>void clearHiddenResume(session)}
   ]);
 }}><View style={{flex:1,minWidth:0}}><Text style={styles.settingsTitle}>Weiterschauen zurücksetzen</Text>
   <Text style={styles.settingsSub}>Ausgeblendete Titel wieder anzeigen</Text></View><GlassArrow/>
 </Pressable><Pressable style={[styles.settingsRow,{marginBottom:9}]} onPress={()=>router.push('/downloads')}><View style={{flex:1,minWidth:0}}><Text style={styles.settingsTitle}>Downloads</Text><Text style={styles.settingsSub}>Offline gespeicherte Filme und Episoden</Text></View><GlassArrow/></Pressable><Pressable style={styles.settingsRow} onPress={()=>router.push('/plugins')}><View style={{flex:1,minWidth:0}}><Text style={styles.settingsTitle}>Plugins</Text><Text style={styles.settingsSub}>Intro Skipper, Credits, Autoplay und Cast</Text></View><GlassArrow/></Pressable><Text style={styles.section}>Profile auf diesem Gerät</Text>{profiles.map(p=><Pressable key={p.id} onPress={async()=>{await switchProfile(p.id);router.replace('/(tabs)/home')}} style={[styles.profile,p.id===activeId&&styles.profileActive]}><View style={styles.smallAvatar}>{p.photoUri?<Image source={{uri:p.photoUri}} style={styles.smallPhoto}/>:<Image source={AVATARS[p.avatar%AVATARS.length].image} style={styles.smallPhoto}/>}</View><View style={{flex:1}}><Text style={styles.profileName}>{p.name}</Text><Text numberOfLines={1} style={styles.profileServer}>{p.session.serverUrl}</Text></View>{p.id===activeId&&<Text style={styles.activeText}>Aktiv</Text>}</Pressable>)}
 {profiles.length<profileLimit&&<Pressable style={styles.add} onPress={()=>router.push({pathname:'/login',params:{serverUrl:session.serverUrl,serverName:'Jellyfin',addingProfile:'1'}})}><Text style={styles.addPlus}>＋</Text><Text style={styles.addText}>Neues Profil hinzufügen</Text></Pressable>}
 <Text style={styles.limit}>{profiles.length}/{profileLimit} Profile</Text></ScrollView></View>
}
const makeStyles= (colors: typeof import("@/theme").colors)=>StyleSheet.create({paletteChoices:{flexDirection:'row',flexWrap:'wrap',gap:10,marginVertical:12},paletteChoice:{width:'47%',minHeight:100,backgroundColor:colors.surface,borderWidth:1,borderRadius:14,padding:10},palettePreview:{height:43,flexDirection:'row',gap:6,padding:6,borderRadius:9,marginBottom:8},page:{flex:1,backgroundColor:colors.background},content:{padding:18,paddingTop:14,paddingBottom:24},brand:{color:'#FFFFFF',fontWeight:'900',letterSpacing:5},title:{color:colors.text,fontSize:30,fontWeight:'900',marginTop:18},current:{flexDirection:'row',alignItems:'center',gap:16,marginTop:30},avatar:{width:78,height:78,borderRadius:8,backgroundColor:colors.surface,borderWidth:2,borderColor:'#FFFFFF',overflow:'hidden',alignItems:'center',justifyContent:'center'},avatarIcon:{fontSize:38},name:{color:'#fff',fontSize:22,fontWeight:'900'},server:{color:colors.muted,fontSize:12,marginTop:5,maxWidth:230},section:{color:'#fff',fontSize:17,fontWeight:'900',marginTop:32,marginBottom:13},avatars:{gap:10,flexDirection:'row',flexWrap:'wrap',justifyContent:'center'},avatarChoice:{width:92,height:112,alignItems:'center',justifyContent:'center',padding:7,backgroundColor:'rgba(255,255,255,0.09)',borderColor:'rgba(255,255,255,0.24)',borderWidth:1,borderRadius:28},selected:{borderColor:'#FFFFFF',borderWidth:2},choiceIcon:{fontSize:35},choiceImage:{width:64,height:64,borderRadius:8},choiceLabel:{color:'#ddd',fontSize:10,textAlign:'center',marginTop:8},profile:{height:70,padding:10,marginBottom:9,flexDirection:'row',alignItems:'center',gap:12,backgroundColor:'rgba(255,255,255,0.09)',borderColor:'rgba(255,255,255,0.24)',borderWidth:1,borderRadius:28},profileActive:{borderColor:'#FFFFFF'},smallAvatar:{width:48,height:48,borderRadius:10,backgroundColor:colors.surfaceAlt,alignItems:'center',justifyContent:'center'},smallIcon:{fontSize:24},profileName:{color:'#fff',fontSize:15,fontWeight:'800'},profileServer:{color:colors.muted,fontSize:10,marginTop:4},activeText:{color:'#FFFFFF',fontSize:11,fontWeight:'800'},add:{height:60,flexDirection:'row',alignItems:'center',justifyContent:'center',gap:8,marginTop:4,backgroundColor:'rgba(255,255,255,0.09)',borderColor:'rgba(255,255,255,0.24)',borderWidth:1,borderRadius:28},addPlus:{color:'#fff',fontSize:25},addText:{color:'#fff',fontWeight:'700'},limit:{color:colors.muted,fontSize:11,textAlign:'center',marginTop:12},accentChoices:{flexDirection:'row',flexWrap:'wrap',gap:9,marginTop:12,marginBottom:13},accentChoice:{width:96,paddingVertical:9,paddingHorizontal:6,alignItems:'center',backgroundColor:'rgba(255,255,255,0.09)',borderColor:'rgba(255,255,255,0.24)',borderWidth:1,borderRadius:28},accentSwatch:{width:34,height:34,borderRadius:17,alignItems:'center',justifyContent:'center'},accentTick:{fontSize:21,fontWeight:'900',color:'#101016'},accentLabel:{color:colors.text,fontSize:11,fontWeight:'800',marginTop:6},displayRow:{minHeight:49,paddingVertical:10,gap:12,paddingHorizontal:14,marginTop:7,flexDirection:'row',alignItems:'center',justifyContent:'space-between',backgroundColor:'rgba(255,255,255,0.09)',borderColor:'rgba(255,255,255,0.24)',borderWidth:1,borderRadius:28},displayState:{fontSize:12,fontWeight:'900'},settingsRow:{minHeight:68,paddingVertical:12,gap:10,paddingHorizontal:15,flexDirection:'row',alignItems:'center',justifyContent:'space-between',backgroundColor:'rgba(255,255,255,0.09)',borderColor:'rgba(255,255,255,0.24)',borderWidth:1,borderRadius:28},settingsTitle:{flexShrink:1,color:'#fff',fontSize:15,fontWeight:'800'},settingsSub:{color:colors.muted,fontSize:10,marginTop:4},chevron:{color:'#fff',fontSize:28},photo:{width:'100%',height:'100%'},smallPhoto:{width:'100%',height:'100%',borderRadius:9},photoButton:{height:48,alignItems:'center',justifyContent:'center',backgroundColor:'rgba(255,255,255,0.09)',borderColor:'rgba(255,255,255,0.24)',borderWidth:1,borderRadius:28},photoButtonText:{color:'#fff',fontWeight:'800'},or:{color:colors.muted,fontSize:11,textAlign:'center',marginVertical:13}});
