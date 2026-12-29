// Wrap the pinned shared collector. A skipped category makes no requests, even during retries.
((slot, origin, mode) => {
  "use strict"
  if (self !== top || location.origin !== origin || document.visibilityState !== "visible") return false
  const controller = new AbortController()
  const checks = []
  let login = false
  window[slot] = null
  window[slot + "Cancel"] = () => {
    controller.abort()
    delete window[slot]
    delete window[slot + "Cancel"]
  }
  const fetch = async (url, options) => {
    const path = new URL(url, origin).pathname
    const route = path.endsWith("/export-iCalEvents") ? "Timetable" :
      path.endsWith("/courses") ? "Courses" : path.endsWith("/announcements") ? "Announcements" :
      path.endsWith("/assignments") ? "Assignments" : path.endsWith("/modules") ? "Modules" :
      path.includes("/files/") ? "File" : "Course"
    // The existing collector expects responses for all categories. Omit the personal calendar
    // and unused calls entirely. The Kotlin boundary also drops the unrequested category.
    if (path.endsWith("/users/self/profile") ||
        (mode === "files" && ["Announcements", "Assignments"].includes(route)) ||
        (mode === "feeds" && !["Courses", "Announcements", "Assignments"].includes(route))) {
      return new Response(null, {status: 204})
    }
    if (new URL(url, origin).origin !== origin) throw new Error("origin")
    const primary = route === "Timetable" || route === "Courses"
    const download = mode === "download" && !path.startsWith("/api/")
    let response
    try {
      response = await window.fetch(url, {...options, signal: controller.signal, cache: "no-store",
        ...(primary && {redirect: "manual", mode: "same-origin"})})
    } catch (error) {
      checks.push({route})
      if (primary || mode === "download") throw error
      return new Response(null, {status: 503})
    }
    const html = /text\/html/i.test(response.headers?.get("content-type") || "")
    const auth = response.type === "opaqueredirect" || response.status === 401 || (primary && response.status === 403) ||
      (response.redirected && new URL(response.url).origin !== origin && mode !== "download")
    const form = (primary || mode === "download") && response.ok && html &&
      /<input\b[^>]*\btype\s*=\s*["']?password\b/i.test(await response.clone().text())
    checks.push({route: download ? "Download" : route, http: response.status, login: auth || form})
    if ((auth || form) && (primary || mode === "download")) login = true
    // A sign-in page returned by the download host must never become a syllabus.
    if (mode === "download" && (auth || form || html)) throw new Error("unavailable")
    return response
  }
  /* collector */
  const finish = result => {
    if (controller.signal.aborted) return
    delete result.trail
    delete result.calendarUrl
    if (!result.ok && result.status == null && checks.length) result.status = checks[checks.length - 1].http
    window[slot] = JSON.stringify({...result, checks, login})
  }
  Promise.resolve(/* call */).then(finish, () => finish({ok:false}))
  return true
})
