import { createContext, useContext, type PropsWithChildren } from 'react';
import { View } from 'react-native';
import { SafeAreaInsetsContext, useSafeAreaInsets, type EdgeInsets } from 'react-native-safe-area-context';

const WindowInsetsContext=createContext<EdgeInsets>({top:0,right:0,bottom:0,left:0});

/**
 * Keeps every screen clear of the notch and the side navigation bar in
 * landscape. Screens below only see top/bottom insets, so nothing pads twice.
 */
export function SafeFrame({children,backgroundColor}:PropsWithChildren<{backgroundColor:string}>){
 const insets=useSafeAreaInsets();
 return <WindowInsetsContext.Provider value={insets}>
  <SafeAreaInsetsContext.Provider value={{...insets,left:0,right:0}}>
   <View style={{flex:1,backgroundColor,paddingLeft:insets.left,paddingRight:insets.right}}>{children}</View>
  </SafeAreaInsetsContext.Provider>
 </WindowInsetsContext.Provider>;
}
/** Insets of the whole window, for full-screen modals outside SafeFrame's padding. */
export const useWindowInsets=()=>useContext(WindowInsetsContext);
