import { useVelarisTheme } from '@/context/ThemeContext';
import { StyleSheet, View } from 'react-native';

const STEPS=96;
const hex=(alpha:number)=>Math.round(Math.max(0,Math.min(1,alpha))*255).toString(16).padStart(2,'0');

/**
 * Shared cinema scrim for the home hero, details and collections.
 * Many thin steps read as a smooth gradient; a few large layers left visible
 * hard edges running through the title. Core views only, no gradient dependency.
 */
export function CinematicShade({variant='home'}:{variant?:'home'|'details'}){
 const {colors}=useVelarisTheme();
 const top=variant==='details'?.34:.4;
 return <View style={StyleSheet.absoluteFill} pointerEvents="none" accessible={false}>
  {Array.from({length:STEPS},(_,i)=>{
   const y=i/(STEPS-1);
   const alpha=Math.max(top*(1-y/.4),y<.25?0:.92*Math.pow((y-.25)/.75,1.15),.14);
   return <View key={i} style={{flex:1,backgroundColor:colors.background+hex(alpha)}}/>;
  })}
 </View>;
}
