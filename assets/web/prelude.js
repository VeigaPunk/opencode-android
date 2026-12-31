// Runs inside OpenCode's interface before anything else there: the app adds it to the top of the page.
// `app` holds the choices from the app's settings and `android` is the app itself.
;(function (app) {
  var family = "JetBrainsMonoNL Nerd Font Mono"

  // A choice is written once, so what is changed later in OpenCode's own settings stays.
  function once(key, value, apply) {
    try {
      if (localStorage.getItem(key) === value) return
      apply()
      localStorage.setItem(key, value)
    } catch (e) {}
  }
  once("android.theme", app.theme + ":" + app.scheme, function () {
    localStorage.setItem("opencode-color-scheme", app.scheme)
  })
  // Without a choice here, the theme picked in OpenCode stays.
  once("android.palette", app.palette, function () {
    if (!app.palette) return
    localStorage.setItem("opencode-theme-id", app.palette)
    // The colours OpenCode has saved belong to the theme before.
    localStorage.removeItem("opencode-theme-css-light")
    localStorage.removeItem("opencode-theme-css-dark")
  })
  once("android.font", [app.fontInterface, app.fontCode, app.fontTerminal].join(), function () {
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
    settings.appearance = Object.assign({}, settings.appearance, {
      sans: app.fontInterface ? family : "",
      mono: app.fontCode ? family : "",
      terminal: app.fontTerminal ? family : "",
    })
    localStorage.setItem("settings.v3", JSON.stringify(settings))
  })

  var faces = [["regular", 400, "normal"], ["bold", 700, "normal"], ["italic", 400, "italic"], ["bold_italic", 700, "italic"]]
  var css = ""
  faces.forEach(function (face) {
    css += '@font-face{font-family:"' + family + '";src:url(/android/font/' + face[0] + ");font-weight:" + face[1] +
      ";font-style:" + face[2] + ";font-display:block}"
  })
  // OpenCode's new layout takes its text font from these two variables, not from the setting.
  if (app.fontInterface) {
    var text = '"' + family + '",sans-serif!important'
    css += ":root{--font-family-text:" + text + ";--v2-font-family-sans:" + text + "}"
  }
  var style = document.createElement("style")
  style.textContent = css
  document.head.appendChild(style)
  var phone = document.createElement("link")
  phone.rel = "stylesheet"
  phone.href = "/android/phone.css"
  document.head.appendChild(phone)
  // The terminal draws on a canvas and cannot wait for a font, so have it ready.
  if (app.fontTerminal) document.fonts.load('14px "' + family + '"')

  // Tell the app the page's background whenever the theme changes, so the system bars match it.
  var root = document.documentElement
  var queued = false
  function report() {
    queued = false
    // The body has the colour of the chosen theme; the root has that of the default one.
    android.background(getComputedStyle(document.body || root).backgroundColor)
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
    // Where the page is now, without the server's address or its password, so a notification can reopen it
    // even after the page has reloaded and the onclick closure is gone.
    function route() {
      try {
        var url = new URL(location.href)
        var params = new URLSearchParams(url.search)
        params.delete("auth_token")
        var query = params.toString()
        return (url.pathname || "/") + (query ? "?" + query : "") + (url.hash || "")
      } catch (e) {
        return ""
      }
    }
    var routes = {}
    function rememberSession() {
      var found = location.pathname.match(/\/session\/([^/?#]+)/)
      if (found) routes[found[1]] = route()
    }
    rememberSession()
    var push = history.pushState
    history.pushState = function () {
      var result = push.apply(this, arguments)
      rememberSession()
      return result
    }
    var replace = history.replaceState
    history.replaceState = function () {
      var result = replace.apply(this, arguments)
      rememberSession()
      return result
    }
    window.addEventListener("popstate", rememberSession)
    function target(options) {
      var data = (options && options.data) || {}
      var session = data.sessionID || data.sessionId || data.session_id
      var tag = String((options && options.tag) || "").match(/ses_[A-Za-z0-9_-]+/)
      if (!session && tag) session = tag[0]
      if (session && routes[session]) return routes[session]
      var prefix = location.pathname.match(/^(.*)\/session(?:\/|$)/)
      if (session && prefix && /^[A-Za-z0-9_-]+$/.test(session)) return prefix[1] + "/session/" + session
      // Better no address than the one of another screen: the tap then only opens the app.
      return session ? "" : route()
    }
    var Alert = function (title, options) {
      this.onclick = null
      this.id = android.alert(String(title), String((options && options.body) || ""), target(options))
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
    // The app calls this when a notification is tapped. True when the live callback took care of it.
    window.androidAlert = function (id) {
      var alert = shown[id]
      delete shown[id]
      if (!alert || !alert.onclick) return false
      alert.onclick()
      return true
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
