// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ThemeProvider } from '../theme/ThemeProvider'
import { TimeRangeScrubber } from './TimeRangeScrubber'

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.restoreAllMocks()
})

function pointerEvent(
  type: string,
  init: {
    pointerId: number
    pointerType: string
    clientX: number
    button?: number
  },
): Event {
  const evt = new MouseEvent(type, {
    bubbles: true,
    cancelable: true,
    clientX: init.clientX,
    button: init.button ?? 0,
  })
  Object.defineProperty(evt, 'pointerId', { value: init.pointerId })
  Object.defineProperty(evt, 'pointerType', { value: init.pointerType })
  return evt
}

describe('TimeRangeScrubber (#4)', () => {
  it('renders 30m to 30d anchors with >=12px font and commits anchor selection', () => {
    const onChange = vi.fn()
    act(() => {
      root.render(
        <ThemeProvider>
          <TimeRangeScrubber value={1440} onChange={onChange} />
        </ThemeProvider>,
      )
    })

    for (const label of ['30m', '2h', '6h', '24h', '3d', '7d', '14d', '30d']) {
      expect(container.textContent).toContain(label)
    }
    expect(container.innerHTML).not.toMatch(/text-\[(?:9|10|11)px\]/)

    const btn30m = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '30m',
    )
    expect(btn30m).toBeDefined()
    act(() => btn30m?.click())
    expect(onChange).toHaveBeenCalledWith(30)

    const btn30d = Array.from(container.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === '30d',
    )
    act(() => btn30d?.click())
    expect(onChange).toHaveBeenCalledWith(43200)
  })

  it('tracks pointer drag 1:1 and commits on pointerup', () => {
    const onChange = vi.fn()
    const onLiveChange = vi.fn()
    act(() => {
      root.render(
        <ThemeProvider>
          <TimeRangeScrubber value={1440} onChange={onChange} onLiveChange={onLiveChange} />
        </ThemeProvider>,
      )
    })

    const slider = container.querySelector('[role="slider"]') as HTMLDivElement
    expect(slider).not.toBeNull()
    vi.spyOn(slider, 'getBoundingClientRect').mockReturnValue({
      left: 0,
      right: 400,
      top: 0,
      bottom: 32,
      width: 400,
      height: 32,
      x: 0,
      y: 0,
      toJSON: () => ({}),
    })

    act(() => {
      slider.dispatchEvent(
        pointerEvent('pointerdown', {
          pointerId: 1,
          pointerType: 'mouse',
          button: 0,
          clientX: 200,
        }),
      )
      slider.dispatchEvent(
        pointerEvent('pointermove', {
          pointerId: 1,
          pointerType: 'mouse',
          clientX: 0,
        }),
      )
      slider.dispatchEvent(
        pointerEvent('pointerup', {
          pointerId: 1,
          pointerType: 'mouse',
          clientX: 0,
        }),
      )
    })

    expect(onLiveChange).toHaveBeenCalledWith(30)
    expect(onChange).toHaveBeenLastCalledWith(30)
  })
})
