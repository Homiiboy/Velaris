import { Tabs } from 'expo-router';
import { Text, type ColorValue } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { colors, design } from '@/theme';
import { useVelarisTheme } from '@/context/ThemeContext';

const Icon=({symbol,color,size=20}:{symbol:string;color:ColorValue;size?:number})=><Text style={{color,fontSize:size,fontWeight:'800'}} allowFontScaling={false}>{symbol}</Text>;

export default function TabLayout(){
 const {accentColor,colors}=useVelarisTheme();
 const safeArea=useSafeAreaInsets();
 return <Tabs screenOptions={{
  headerShown:false,
  tabBarStyle:{height:58+Math.max(6,safeArea.bottom),paddingTop:5,paddingBottom:Math.max(6,safeArea.bottom),borderRadius:0,backgroundColor:colors.surface,borderWidth:1,borderTopWidth:1,borderColor:'rgba(255,255,255,0.16)',shadowColor:'#000',shadowOffset:{width:0,height:9},shadowOpacity:0,shadowRadius:24,elevation:0,overflow:'hidden'},
  tabBarItemStyle:{borderRadius:20,marginHorizontal:0},
  tabBarActiveBackgroundColor:colors.surfaceAlt,tabBarInactiveBackgroundColor:'rgba(255,255,255,0.06)',
  tabBarActiveTintColor:accentColor,tabBarInactiveTintColor:colors.muted,
  // The bar has a fixed height, so enlarged system text would be cut off.
  tabBarAllowFontScaling:false,
  tabBarLabelStyle:{fontSize:10,fontWeight:'800',marginBottom:1},
  sceneStyle:{backgroundColor:colors.background}
 }}>
  <Tabs.Screen name="home" options={{title:'Start',tabBarActiveTintColor:accentColor,tabBarIcon:({color})=><Icon symbol="⌂" color={color} size={22}/>}}/>
  <Tabs.Screen name="categories" options={{title:'Kategorien',tabBarIcon:({color})=><Icon symbol="▦" color={color}/>}}/>
  <Tabs.Screen name="my-list" options={{title:'Meine Liste',tabBarActiveTintColor:accentColor,tabBarIcon:({color})=><Icon symbol="♥" color={color}/>}}/>
  <Tabs.Screen name="profile" options={{title:'Profil',tabBarIcon:({color})=><Icon symbol="◉" color={color}/>}}/>
  <Tabs.Screen name="movies" options={{title:design.navigation.movies,href:null}}/>
  <Tabs.Screen name="series" options={{title:design.navigation.series,href:null}}/>
  <Tabs.Screen name="anime" options={{title:design.navigation.anime,href:null}}/>
  <Tabs.Screen name="anime-movies" options={{title:design.navigation.animeMovies,href:null}}/>
  <Tabs.Screen name="animation" options={{title:design.navigation.animation,tabBarActiveTintColor:accentColor,href:null}}/>
  <Tabs.Screen name="cartoons" options={{title:design.navigation.cartoons,tabBarActiveTintColor:accentColor,href:null}}/>
  <Tabs.Screen name="search" options={{title:'Suche',href:null}}/>
 </Tabs>
}
