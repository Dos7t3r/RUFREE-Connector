// Only the one-time, foreground grade flow passes true, once per navigation.
// Follow ACORN's own link. No inferred school route, form submission or data API.
(canOpen => {
  "use strict"
  if (self !== top || location.origin !== "https://acorn.utoronto.ca" ||
      document.visibilityState !== "visible" || !document.body ||
      document.querySelector('input[type="password"]')) return "signin"

  const clean = text => (text || "").trim().replace(/\s+/g, " ")
  const headings = document.querySelectorAll('h1,h2,h3,h4,caption,[role="heading"]')
  for (const section of headings) {
    if (!section.closest('a,nav,[role="navigation"],[role="link"]') && !section.querySelector('a,[role="link"]') &&
        section.getClientRects().length &&
        /^(?:(?:Recent|Complete) )?Academic History$/i.test(clean(section.innerText))) return "history"
  }

  // ACORN also uses plain blocks as section headings in the compact layout.
  const rendered = document.body.innerText || ""
  if (/^\s*(?:Recent|Complete)\s+Academic History\s*$/im.test(rendered) ||
      (/\bAcademic History\b/i.test(rendered) && /\bCrs\s*Code\s+Title\s+Wgt\s+Mrk\s+Grd\b/i.test(rendered))) {
    return "history"
  }
  if (!canOpen) return "waiting"

  // The mobile menu can be collapsed. Require its exact name and a matching
  // same-origin history destination, even when the link is not on screen.
  for (const link of document.querySelectorAll("a[href]")) {
    const label = clean(link.getAttribute("aria-label") || link.innerText || link.textContent)
    if (label.toLowerCase() !== "academic history" ||
        link.closest('form,[inert],[aria-disabled="true"]') || link.hasAttribute("download") ||
        (link.target && link.target.toLowerCase() !== "_self")) continue
    let url
    try { url = new URL(link.href) } catch { continue }
    if (url.origin !== location.origin || url.protocol !== "https:" || url.username || url.password ||
        !/history/i.test(url.pathname + url.hash.split("?")[0])) continue
    if (url.href === location.href) return "opening"
    link.click()
    return "opening"
  }
  return "waiting"
})
