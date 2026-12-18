import { StyleSheet, View } from 'react-native';
export function GlassArrow({direction='right',size=36}:{direction?:'left'|'right'|'up'|'down';size?:number}){
 const rotate={right:'45deg',left:'225deg',up:'315deg',down:'135deg'}[direction];
 return <View accessible={false} pointerEvents="none" style={[s.glass,{width:size,height:size,borderRadius:size/2}]}><View style={s.highlight}/><View style={[s.chevron,{transform:[{rotate}]}]}/></View>;
}
const s=StyleSheet.create({glass:{backgroundColor:'rgba(210,210,240,0.12)',borderWidth:1,borderColor:'rgba(255,255,255,0.25)',alignItems:'center',justifyContent:'center',overflow:'hidden'},highlight:{position:'absolute',top:1,left:5,right:5,height:12,borderTopWidth:1,borderColor:'rgba(255,255,255,0.22)',borderRadius:12,backgroundColor:'rgba(255,255,255,0.04)'},chevron:{width:11,height:11,borderTopWidth:3,borderRightWidth:3,borderColor:'#e1e1e7',borderRadius:1}});
