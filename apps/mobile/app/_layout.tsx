import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { AuthProvider } from '@/context/AuthContext';
import { ThemeProvider } from '@/context/ThemeContext';
import { CastProgressReporter } from '@/components/CastProgressReporter';
import { StartupIntro } from '@/components/StartupIntro';
import { colors } from '@/theme';

export default function RootLayout() {
  return (
    <ThemeProvider>
    <AuthProvider>
      <StatusBar style="light" />
      <CastProgressReporter />
      <Stack screenOptions={{ headerShown: false, contentStyle: { backgroundColor: colors.background } }} />
      <StartupIntro />
    </AuthProvider>
    </ThemeProvider>
  );
}
