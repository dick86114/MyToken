import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import '../ui/theme/tokens.css'
import { PopupApp } from './PopupApp'

const container = document.getElementById('root')
if (!container) throw new Error('popup root missing')

createRoot(container).render(
  <StrictMode>
    <PopupApp />
  </StrictMode>,
)
