import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { AuthProvider } from '@/context/AuthContext';
import { ThemeProvider, useVelarisTheme } from '@/context/ThemeContext';
import { CastProgressReporter } from '@/components/CastProgressReporter';
import { StartupIntro } from '@/components/StartupIntro';

function AppStack(){
 const {colors}=useVelarisTheme();
 return <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: colors.background } }} />;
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
