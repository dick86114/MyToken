export function openOptions(section?: string): void {
  if (typeof chrome === 'undefined') return
  const suffix = section ? `?section=${encodeURIComponent(section)}` : ''
  const url = chrome.runtime.getURL(`options.html${suffix}`)
  if (chrome.tabs?.create) {
    void chrome.tabs.create({ url })
    return
  }
  void chrome.runtime.openOptionsPage()
}
