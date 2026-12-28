import { useVelarisTheme, usePaletteStyles } from '@/context/ThemeContext';
import { StyleSheet, View } from 'react-native';

/**
 * Shared multi-layer cinema scrim for both the home hero and media details.
 * Uses core React Native views, so it renders on Android, iOS and Expo Go
 * without introducing a native gradient dependency.
 */
export function CinematicShade({variant='home'}:{variant?:'home'|'details'}){
 const colors=useVelarisTheme().colors;
 const styles=usePaletteStyles(makeStyles);

 return <View style={StyleSheet.absoluteFill} pointerEvents="none" accessible={false}>
  <View style={[styles.top,variant==='details'&&styles.detailsTop]}/>
  <View style={styles.middle}/>
  <View style={styles.lower}/>
  <View style={styles.bottom}/>
 </View>;
}
const makeStyles= (colors: typeof import("@/theme").colors)=>StyleSheet.create({
 top:{position:'absolute',top:0,left:0,right:0,height:'36%',backgroundColor:colors.background+'66'},
 detailsTop:{backgroundColor:colors.background+'57'},
 middle:{position:'absolute',bottom:0,left:0,right:0,height:'74%',backgroundColor:colors.background+'2E'},
 lower:{position:'absolute',bottom:0,left:0,right:0,height:'49%',backgroundColor:colors.background+'61'},
 bottom:{position:'absolute',bottom:0,left:0,right:0,height:'25%',backgroundColor:colors.background+'BD'}
});
