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

  // A page behind another app still says that it has the focus. OpenCode stays silent about a session for as
  // long as it does, so the app says whether it is really in front.
  var focus = document.hasFocus
  document.hasFocus = function () {
    return android.visible() && focus.call(document)
  }

  // Android's WebView has no notifications of its own, so OpenCode would never say that a session has finished
  // or is waiting for an answer. This is the part of that API which OpenCode uses, on the app's notifications.
  if (!("Notification" in window)) {
    var shown = {}
    var Alert = function (title, options) {
      this.onclick = null
      this.id = android.alert(String(title), String((options && options.body) || ""))
      if (this.id) shown[this.id] = this
    }
    Alert.prototype.close = function () {
      if (!this.id) return
      delete shown[this.id]
      android.dismiss(this.id)
    }
    Object.defineProperty(Alert, "permission", {
      get: function () {
        return android.alerts() ? "granted" : "denied"
      },
    })
    Alert.requestPermission = function () {
      return Promise.resolve(Alert.permission)
    }
    window.Notification = Alert
    // The app calls this when a notification is tapped.
    window.androidAlert = function (id) {
      var alert = shown[id]
      delete shown[id]
      if (alert && alert.onclick) alert.onclick()
    }
  }

  // The app calls this for the phone's Back. The dialog or the menu on top closes as it does for Escape on a
  // computer. Nothing else gets that key: in the prompt it would stop a working session. One that stays open
  // is not asked twice, so that Back always leads somewhere.
  var asked
  window.androidBack = function (press) {
    var open = document.querySelectorAll('[role="dialog"],[role="alertdialog"],[role="menu"]')
    var top = open[open.length - 1]
    if (!top || top === asked || !top.getClientRects().length) return false
    // A page that was slow to answer finds that the app has already gone back.
    if (!android.back(press)) return true
    asked = top
    top.dispatchEvent(
      new KeyboardEvent("keydown", { key: "Escape", code: "Escape", keyCode: 27, which: 27, bubbles: true, cancelable: true }),
    )
    return true
  }

  // A WebView cannot download what a page made itself, such as an exported session: the click does nothing.
  // The app asks where to save it instead.
  var click = HTMLAnchorElement.prototype.click
  HTMLAnchorElement.prototype.click = function () {
    if (!this.hasAttribute("download") || !/^(blob|data):/.test(this.href)) return click.call(this)
    var name = this.download || "download"
    fetch(this.href)
      .then(function (response) {
        return response.blob()
      })
      .then(function (blob) {
        var reader = new FileReader()
        reader.onload = function () {
          android.save(name, blob.type, reader.result.slice(reader.result.indexOf(",") + 1))
        }
        reader.readAsDataURL(blob)
      })
  }
})
