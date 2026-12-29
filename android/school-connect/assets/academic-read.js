// Project inside the signed-in page. Only the projection is ever returned to the app.
// The caller supplies a constant endpoint and a bundled function, never a URL from the page.
((slot, origin, path, project, complete) => {
  "use strict"
  const active = () => self === top && location.origin === origin &&
    document.visibilityState === "visible" && !Array.from(document.querySelectorAll('input[type=password],input[autocomplete=one-time-code]'))
      .some(element => element.getClientRects().length > 0 && getComputedStyle(element).visibility !== "hidden")
  if (!active()) return false
  let http = null
  let field = "response"
  const checked = new Set()
  const checking = name => {
    if (field && name !== field) checked.add(field)
    field = name
  }
  const finish = (status, value = null, at = null) => {
    if (!window[slot + "Cancel"]) return
    window[slot] = JSON.stringify(active() ? { status, value, at, http, field, checked: Array.from(checked).filter(name => name !== field) } : {status:"login"})
  }
  window[slot] = null
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 18000)
  window[slot + "Cancel"] = () => {
    clearTimeout(timer)
    controller.abort()
    delete window[slot]
    delete window[slot + "Cancel"]
  }
  fetch(path, { method: "GET", mode: "same-origin", credentials: "same-origin",
    cache: "no-store", redirect: "manual", signal: controller.signal })
    .then(async response => {
      http = response.status
      if (!active() || response.type === "opaqueredirect" || [401,403].includes(response.status)) return finish("login")
      if (!response.ok || response.url !== origin + path) return finish("unavailable")
      const raw = await response.text()
      const at = Date.now()
      if (!active() || /<input\b[^>]*\btype\s*=\s*["']?password\b/i.test(raw)) return finish("login")
      if (!raw.trim()) return finish("empty")
      if (raw.length > 4000000) return finish("capacity")
      if (!complete && /^\s*</.test(raw)) return finish("invalid")
      let data = raw
      if (!complete) {
        checking("json")
        try { data = JSON.parse(raw) } catch { return finish("invalid") }
      }
      checking("projection")
      let value
      try { value = project(data, checking) } catch { return finish("invalid") }
      if (value === "refresh") return finish("refresh")
      if (!value || typeof value !== "object") return finish("invalid")
      if (JSON.stringify(value).length > 512000) return finish("capacity")
      checking(null)
      finish("ok", value, at)
    })
    .catch(() => finish("unavailable"))
    .finally(() => clearTimeout(timer))
  return true
})
