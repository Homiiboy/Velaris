import { BrandWordmark } from '@/components/BrandWordmark';
import { GlassArrow } from '@/components/GlassArrow';
import { Image, Pressable, StyleSheet, Text, View, useWindowDimensions } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { CastButton } from 'react-native-google-cast';
import { colors, design } from '@/theme';
import { useAuth } from '@/context/AuthContext';
import { useVelarisTheme, usePaletteStyles } from '@/context/ThemeContext';
import type { MediaLibraryKind } from '@/services/jellyfin';

export type SearchScope = MediaLibraryKind | 'collections' | 'favorites' | 'home';
type Props = { scope?: SearchScope; collectionId?: string; home?: boolean; overlay?: boolean; back?: boolean };
const AVATARS=[require('../../assets/AvatarRot.png'),require('../../assets/AvatarBlau.png'),require('../../assets/AvatarRobbeWeiss.png'),require('../../assets/AvatarRobbeGrau.png')];

export function VelarisHeader({scope='home',collectionId,overlay=false,back=false}:Props){
 const colors=useVelarisTheme().colors;
 const styles=usePaletteStyles(makeStyles);

 const {session,profiles}=useAuth();
 const {accentColor}=useVelarisTheme();
 const insets=useSafeAreaInsets();
 const {width}=useWindowDimensions();
 const profile=profiles.find(p=>p.id===session?.serverId+':'+session?.user.Id);
 const sectionAccent=colors.accent??accentColor;
 const sectionName=scope==='home'?'Velaris':design.navigation[scope];
 return <View style={[styles.header,overlay&&styles.overlay,{paddingTop:insets.top+6}]}>
  <View style={styles.top}>
   {back&&<Pressable accessibilityRole="button" accessibilityLabel="Zurück" style={styles.touch} onPress={()=>router.canGoBack()?router.back():router.replace('/(tabs)/home')}><GlassArrow direction="left"/></Pressable>}
   <Pressable style={styles.brandArea} onPress={()=>router.navigate('/(tabs)/home')} accessibilityLabel="Velaris Startseite">
    <BrandWordmark/>
    {scope!=='home'&&<Text numberOfLines={1} style={styles.section}>{sectionName}</Text>}
   </Pressable>
   <View style={styles.actions}>
    <CastButton accessibilityLabel="Chromecast" style={styles.touch} tintColor="#FFFFFF"/>
    <Pressable accessibilityRole="button" accessibilityLabel={'Suche in '+sectionName} style={styles.touch} onPress={()=>router.push({pathname:'/(tabs)/search',params:{scope,...(collectionId?{collectionId}:{})}})}><View style={styles.searchRing}/><View style={styles.searchHandle}/></Pressable>
    {width>=400&&!back&&<Pressable accessibilityRole="button" accessibilityLabel="Downloads" style={styles.touch} onPress={()=>router.push('/downloads')}><Text style={styles.glyph}>⇩</Text></Pressable>}
    <Pressable accessibilityRole="button" accessibilityLabel="Profile wechseln" style={styles.touch} onPress={()=>router.push('/profiles')}><Image source={profile?.photoUri?{uri:profile.photoUri}:AVATARS[(profile?.avatar??0)%AVATARS.length]} style={styles.avatar}/></Pressable>
   </View>
  </View>
 </View>
}
const makeStyles= (colors: typeof import("@/theme").colors)=>StyleSheet.create({
 header:{backgroundColor:colors.background,paddingBottom:8},
 overlay:{position:'absolute',top:0,left:0,right:0,zIndex:6,backgroundColor:colors.background+'F0'},
 top:{minHeight:48,paddingHorizontal:12,flexDirection:'row',alignItems:'center',gap:4},
 brandArea:{flex:1,minWidth:0,paddingVertical:4},brand:{fontSize:19,fontWeight:'900',letterSpacing:1},section:{color:colors.muted,fontSize:11,fontWeight:'700'},
 actions:{flexDirection:'row',alignItems:'center',flexShrink:0},touch:{width:44,height:44,alignItems:'center',justifyContent:'center',backgroundColor:'transparent'},
 back:{color:colors.text,fontSize:30},glyph:{color:colors.text,fontSize:24},
 searchRing:{width:17,height:17,borderRadius:9,borderWidth:2,borderColor:colors.text,marginRight:5,marginBottom:5},searchHandle:{position:'absolute',width:10,height:2,backgroundColor:colors.text,top:28,left:25,transform:[{rotate:'45deg'}]},
 avatar:{width:30,height:30,borderRadius:8}
});
