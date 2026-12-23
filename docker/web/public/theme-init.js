// Avoid a white flash before the theme provider runs.
;(function () {
  try {
    var appearance = localStorage.getItem('mytoken.appearance') || 'system'
    var dark =
      appearance === 'dark' ||
      (appearance === 'system' &&
        window.matchMedia('(prefers-color-scheme: dark)').matches)
    var material = localStorage.getItem('mytoken.backgroundMaterial') || 'solid'
    var validMaterials = {
      solid: 1,
      cottonPaper: 1,
      brushedAluminum: 1,
      liquidGlass: 1,
      crumpledPaper: 1,
    }
    if (!validMaterials[material]) material = 'solid'
    var bgByMaterial = {
      solid: dark ? '#121418' : '#F5F6F8',
      cottonPaper: dark ? '#141519' : '#F3F0E9',
      brushedAluminum: dark ? '#14171D' : '#E9ECF1',
      liquidGlass: dark ? '#0D1017' : '#ECF1F9',
      crumpledPaper: dark ? '#14161A' : '#EFEFED',
    }
    document.documentElement.dataset.mode = dark ? 'dark' : 'light'
    document.documentElement.dataset.material = material
    document.documentElement.style.background = bgByMaterial[material]
    document.documentElement.style.colorScheme = dark ? 'dark' : 'light'
  } catch (error) {
    /* localStorage may be blocked; the default background still applies. */
  }
})()
