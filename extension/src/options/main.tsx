import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import '../ui/theme/tokens.css'
import { OptionsApp } from './OptionsApp'

const container = document.getElementById('root')
if (!container) throw new Error('options root missing')

createRoot(container).render(
  <StrictMode>
    <OptionsApp />
  </StrictMode>,
)
