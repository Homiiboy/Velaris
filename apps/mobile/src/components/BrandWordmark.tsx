import { Text, type TextStyle } from 'react-native';
import { design } from '@/theme';

/** Shared spectrum, independent of the selected UI palette. */
export function BrandWordmark({style}:{style?:TextStyle}) {
 return <Text accessibilityLabel="Velaris" numberOfLines={1} adjustsFontSizeToFit minimumFontScale={0.75} style={[{fontSize:25,fontWeight:'900',letterSpacing:-.5,paddingBottom:2},style]}>
  {'Velaris'.split('').map((letter,i)=><Text key={i} style={{color:design.brandSpectrum[i]}}>{letter}</Text>)}
 </Text>;
}
