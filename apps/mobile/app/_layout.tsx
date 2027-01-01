import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { View } from 'react-native';
import { AuthProvider, useAuth } from '@/context/AuthContext';
import { ThemeProvider, useVelarisTheme } from '@/context/ThemeContext';
import { CastProgressReporter } from '@/components/CastProgressReporter';
import { SafeFrame } from '@/components/SafeFrame';
import { StartupIntro } from '@/components/StartupIntro';

function AppStack(){
 const {colors}=useVelarisTheme();
 const {loading}=useAuth();
 // Screens redirect to /connect without a session. Wait for the stored one first.
 if(loading)return <View style={{flex:1,backgroundColor:colors.background}}/>;
 return <SafeFrame backgroundColor={colors.background}><Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: colors.background } }} /></SafeFrame>;
}

export default function RootLayout() {
  return (
    <ThemeProvider>
    <AuthProvider>
      <StatusBar style="light" />
      <CastProgressReporter />
      <AppStack />
      <StartupIntro />
    </AuthProvider>
    </ThemeProvider>
  );
}
