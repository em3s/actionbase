import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [react()],
  server: { proxy: { '/v4': process.env.ACTIONBASE_URL ?? 'http://localhost:9300' } },
  build: { rolldownOptions: { input: ['index.html', 'social.html', 'commerce.html', 'gifting.html'] } },
});
