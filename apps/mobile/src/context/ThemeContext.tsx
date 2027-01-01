import { design, colors as baseColors } from '@/theme';
import { createContext, useContext, useEffect, useMemo, useState, type PropsWithChildren } from 'react';
import * as SecureStore from 'expo-secure-store';

/** Readable text color on top of an accent surface. */
export function onAccent(color:string):string{
 const value=/^#([0-9a-f]{6})/i.exec(color)?.[1];
 if(!value)return '#FFFFFF';
 const [r,g,b]=[0,2,4].map(i=>parseInt(value.slice(i,i+2),16));
 return r*.299+g*.587+b*.114>150?'#101016':'#FFFFFF';
}
export type PaletteKey = keyof typeof design.palettes;
export type AccentKey = keyof typeof design.accentOptions;
export const paletteOptions = Object.entries(design.palettes).map(([key, palette])=>({key:key as PaletteKey,...palette}));
export const accentOptions = Object.entries(design.accentOptions).map(([key, value])=>({key:key as AccentKey,label:value.label,color:'color' in value?value.color:undefined}));
const APPEARANCE_KEY='velaris.theme.appearance.v5';
const DISPLAY_KEY='velaris.theme.display.v1';
export type DisplayPreferences={autoHero:boolean;animations:boolean;previews:boolean};
const defaults:DisplayPreferences={autoHero:true,animations:true,previews:true};
type Appearance={palette:PaletteKey;accent:AccentKey;oled:boolean};
const defaultAppearance:Appearance={palette:'polar',accent:'auto',oled:false};
const normalize=(value:Partial<Appearance>|null):Appearance=>({
 palette:paletteOptions.some(p=>p.key===value?.palette)?value!.palette!:'polar',
 accent:accentOptions.some(p=>p.key===value?.accent)?value!.accent!:'auto',
 oled:value?.oled===true
});
type ThemeValue=Appearance & {
 colors:typeof baseColors; accentColor:string; display:DisplayPreferences;
 setPalette:(next:PaletteKey)=>Promise<void>;setAccent:(next:AccentKey)=>Promise<void>;
 setOled:(next:boolean)=>Promise<void>;setDisplay:(next:DisplayPreferences)=>Promise<void>;
};
const ThemeContext=createContext<ThemeValue|null>(null);
export function ThemeProvider({children}:PropsWithChildren){
 const [appearance,setAppearance]=useState<Appearance>(defaultAppearance);
 const [display,changeDisplay]=useState<DisplayPreferences>(defaults);
 useEffect(()=>{
  let active=true;
  Promise.all([SecureStore.getItemAsync(APPEARANCE_KEY),SecureStore.getItemAsync(DISPLAY_KEY)]).then(([stored,prefs])=>{
   if(!active)return;
   try{if(stored)setAppearance(normalize(JSON.parse(stored)))}catch{}
   try{if(prefs){const parsed=JSON.parse(prefs) as Partial<DisplayPreferences>;changeDisplay({
    autoHero:typeof parsed.autoHero==='boolean'?parsed.autoHero:true,
    animations:typeof parsed.animations==='boolean'?parsed.animations:true,
    previews:typeof parsed.previews==='boolean'?parsed.previews:true
   })}}catch{}
  }).catch(()=>{});
  return()=>{active=false};
 },[]);
 const value=useMemo<ThemeValue>(()=>{
  const palette=design.palettes[appearance.palette];
  const accentColor=accentOptions.find(a=>a.key===appearance.accent)?.color??palette.accent;
  const colors={...baseColors,...palette,background:appearance.oled?'#000000':palette.background,accent:accentColor,accentPressed:accentColor,focus:accentColor,progress:accentColor};
  const save=async(next:Appearance)=>{setAppearance(next);try{await SecureStore.setItemAsync(APPEARANCE_KEY,JSON.stringify(next))}catch{}};
  return {...appearance,colors,accentColor,display,
   setPalette:next=>save(normalize({...appearance,palette:next,accent:'auto'})),
   setAccent:next=>save(normalize({...appearance,accent:next})),
   setOled:next=>save({...appearance,oled:next}),
   setDisplay:async next=>{changeDisplay(next);await SecureStore.setItemAsync(DISPLAY_KEY,JSON.stringify(next))}
  };
 },[appearance,display]);
 return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}
export function useVelarisTheme(){const value=useContext(ThemeContext);if(!value)throw new Error('useVelarisTheme must be used inside ThemeProvider');return value}
export function usePaletteStyles<T>(factory:(colors:typeof baseColors)=>T):T{
 const {colors}=useVelarisTheme();return useMemo(()=>factory(colors),[factory,colors]);
}
