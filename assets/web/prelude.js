// Runs inside OpenCode's interface before anything else there: the app adds it to the top of the page.
// `app` holds the choices from the app's settings and `android` is the app itself.
;(function (app) {
  var family = "JetBrainsMonoNL Nerd Font Mono"

  // A choice is written once, so what is changed later in OpenCode's own settings stays.
  function once(key, value, apply) {
    if (localStorage.getItem(key) === value) return
    apply()
    localStorage.setItem(key, value)
  }
  once("android.theme", app.theme + ":" + app.scheme, function () {
    localStorage.setItem("opencode-color-scheme", app.scheme)
  })
  once("android.font", app.font, function () {
    var saved = localStorage.getItem("settings.v3")
    var settings = {}
    try {
      settings = JSON.parse(saved) || {}
    } catch (e) {}
    // OpenCode takes saved settings as the mark of someone who used an older version, and tells them what
    // changed since. On a new install there are none yet, so add what it would have worked out for itself.
    if (saved === null) {
      settings.general = { layoutTransitionEligible: false, agentVisibilityInitialized: true, showCustomAgents: false }
    }
    var mono = app.font === "system" ? "" : family
    var sans = app.font === "all" ? family : ""
    settings.appearance = Object.assign({}, settings.appearance, { mono: mono, terminal: mono, sans: sans })
    localStorage.setItem("settings.v3", JSON.stringify(settings))
  })

  var faces = [["Regular", 400, "normal"], ["Bold", 700, "normal"], ["Italic", 400, "italic"], ["BoldItalic", 700, "italic"]]
  var css = ""
  faces.forEach(function (face) {
    css += '@font-face{font-family:"' + family + '";src:url(/android/font/JetBrainsMonoNLNerdFontMono-' + face[0] +
      ".ttf);font-weight:" + face[1] + ";font-style:" + face[2] + "}"
  })
  // OpenCode's new layout takes its text font from these two variables, not from the setting.
  if (app.font === "all") {
    var text = '"' + family + '",sans-serif!important'
    css += ":root{--font-family-text:" + text + ";--v2-font-family-sans:" + text + "}"
  }
  var style = document.createElement("style")
  style.textContent = css
  document.head.appendChild(style)
  // The terminal draws on a canvas and cannot wait for a font, so have it ready.
  if (app.font !== "system") document.fonts.load('14px "' + family + '"')

  // Tell the app the page's background whenever the theme changes, so the system bars match it.
  var root = document.documentElement
  var queued = false
  function report() {
    queued = false
    android.background(getComputedStyle(root).backgroundColor)
  }
  function queue() {
    if (queued) return
    queued = true
    requestAnimationFrame(report)
  }
  new MutationObserver(queue).observe(root, { attributes: true })
  new MutationObserver(queue).observe(document.head, { childList: true, characterData: true, subtree: true })
})
