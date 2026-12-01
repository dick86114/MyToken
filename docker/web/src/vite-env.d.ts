/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_MOCK?: string
  readonly VITE_API_BASE?: string
  readonly VITE_DISABLE_SW?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
