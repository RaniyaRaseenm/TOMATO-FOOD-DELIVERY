import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.tomato.delivery',
  appName: 'TOMATO',
  webDir: 'dist',
  server: {
    // Serve bundled web assets over HTTPS origin (https://localhost) inside Android WebView.
    // Never enable cleartext HTTP here; configure VITE_API_BASE_URL to an HTTPS backend at build time.
    androidScheme: 'https',
    cleartext: false,
  },
  android: {
    allowMixedContent: false,
  },
};

export default config;

