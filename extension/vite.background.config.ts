import { defineConfig } from 'vite'
import { resolve } from 'node:path'

// MV3 service workers are fragile with dynamic chunks; emit one self-contained
// ES module at dist/background.js.
export default defineConfig({
  resolve: {
    alias: { '@': resolve(__dirname, 'src') },
  },
  build: {
    outDir: 'dist',
    emptyOutDir: false,
    target: 'chrome120',
    sourcemap: false,
    rollupOptions: {
      input: resolve(__dirname, 'src/background/index.ts'),
      output: {
        format: 'es',
        inlineDynamicImports: true,
        entryFileNames: 'background.js',
      },
    },
  },
})
