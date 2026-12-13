/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// During development Vite serves the app and forwards everything the Micronaut service owns to it: the JSON API and the
// server-side login redirects.
const backend = process.env.CREDROSTER_BACKEND ?? 'http://localhost:9091';
// Extra host names the dev server answers to (comma separated), for opening it from another machine.
const devHosts = (process.env.CREDROSTER_DEV_HOSTS ?? '')
  .split(',')
  .map((h) => h.trim())
  .filter(Boolean);

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    allowedHosts: devHosts,
    proxy: {
      '/api': backend,
      '/oauth': backend,
      '/login': backend,
    },
  },
  build: {
    outDir: 'dist',
    sourcemap: false,
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test/setup.ts'],
    css: false,
  },
});
