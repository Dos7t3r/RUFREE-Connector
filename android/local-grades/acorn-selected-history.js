// Evaluated once in an explicitly authorized, foreground school window.
// No argument preserves the standalone grades-only flow. With explicit course
// history consent the caller supplies the local UofTScale letters. A status-only
// request returns no names, course titles, credits, averages, marks or grades.
(request => {
  "use strict"
  if (self !== top || location.origin !== "https://acorn.utoronto.ca" ||
      document.visibilityState !== "visible" || !document.body) return null
  const historyOnly = request && !request.grades
  const text = document.body.innerText
  if (!text || text.length > 256000) return null
  const history = /\b(?:Recent|Complete)\s+Academic History\b/i.exec(text)
  const desktop = /\bAcademic History\b/i.test(text) && /\bCrs\s*Code\s+Title\s+Wgt\s+Mrk\s+Grd\b/i.test(text)
  // The general navigation menu also contains “Academic History”.
  if (!history && !desktop) return null

  const clean = s => s.trim().replace(/\s+/g, " ").replace(/−/g, "-")
  const start = desktop ? text.search(/\bAcademic History\b/i) : history.index
  const section = text.slice(start)
  const compact = clean(section)
  const session = /^(?:((?:19|20)\d{2}) (Fall|Winter|Summer)|(Fall|Winter|Summer) ((?:19|20)\d{2}))(?: (?:Session|Term))?(?: *[-:–—] *(.*))?$/i
  const boundary = /^(?:\d{4}|Fall|Spring|Winter|Summer|Session|Term|Registration History|Transfer Credits?|Credits Earned|(?:Recent |Complete )?Academic History)\b/i
  const course = /^[A-Z]{3}(?:\d{3}[HY][15]|[A-D]\d{2}[HY]3)$/
  const startsCourse = /^[A-Z]{3}[A-Z0-9]\d{2}[A-Z0-9]*(?: |$)/i
  const status = /\b(?:ADD|AEG|DNW|EXT|GWR|INC|IPR|LWD|NGA|SDF|WDR|XMP|SAC|FZ|AUD|PENDING|IN PROGRESS|INCOMPLETE|WITHHELD|WITHDRAWN|WITHDRAWAL|DEFERRED|NO GRADE|EXTRA COURSE|TRANSFER CREDITS?)\b/i
  const metadata = /\b(?:Student|Name|UTORid|Email|Date of Birth|DOB|Phone|Address|[ACS]?GPA|Sessional|Cumulative|Academic History|Crs Code|Credits Earned|N?CR|[A-Z]{3}[A-Z0-9]\d{2}[A-Z0-9]*)\b|\d{5}|\d\.\d|\b\d{1,3} (?:[A-D][+-]?|F)(?: |$)/i
  const sessions = new Map()
  let count = 0
  let ambiguous = false
  function termOf(line) {
    const match = session.exec(line)
    if (!match || status.test(match[5] || "") || /\b(?:Spring|Winter|Summer|Fall|\d{4})\b|\d\.\d/i.test(match[5] || "")) return null
    const season = match[2] || match[3]
    return (match[1] || match[4]) + " " + season[0].toUpperCase() + season.slice(1).toLowerCase()
  }
  function rowsFor(term) {
    if (!sessions.has(term)) sessions.set(term, new Map())
    return sessions.get(term)
  }

  function candidate(cells) {
    if (cells.length !== 6 || status.test(cells[1])) return null
    const [code, title] = cells
    const weight = cells[2].replace(/^Weight\s*:\s*/i, "")
    const mark = cells[3].replace(/^Mark\s*:\s*/i, "")
    const grade = cells[4].replace(/^Grade\s*:\s*/i, "")
    const average = cells[5].replace(/^Course Average\s*:\s*/i, "")
    if (average && !/^(?:[A-D][+-]?|F|\*)$/.test(average)) return null
    // Never shift a blank column or use the course average as an individual grade.
    if (!/^[\p{L}\p{M}0-9 .,'’&():;/+!?"-]{1,120}$/u.test(title) || !/\p{L}/u.test(title) ||
        metadata.test(title) || /\b(?:\d{4} (?:Fall|Winter|Summer)|(?:Fall|Winter|Summer) \d{4})\b/i.test(title)) return null
    if (code[6] === "H" ? !/^0\.50?$/.test(weight) : !/^1(?:\.00?)?$/.test(weight)) return null
    const single = mark && grade ? "" : mark || grade
    if (/^(?:IPR|In Progress|IN PROGRESS)$/.test(single)) return request ? { status: "in_progress" } : null
    const credit = /^N?CR$/.test(single)
    if (!credit && (!/^(?:100|\d{1,2})$/.test(mark) || !/^(?:[A-D][+-]?|F)$/.test(grade) ||
        (request && request.letters[Number(mark)] !== grade))) return null
    const outcome = (credit ? single === "NCR" : grade === "F") ? "failed" : "passed"
    if (historyOnly) return { status: outcome }
    const prefix = code + " " + title + (code[6] === "H" ? " 0.50 " : " 1.00 ")
    return { status: outcome, result: prefix + (credit ? single : Number(mark) + " " + grade) }
  }

  function record(rows, cells) {
    const code = cells[0]
    if (!course.test(code)) return null
    const row = candidate(cells)
    if (!rows.has(code)) {
      count++
      rows.set(code, row)
    } else {
      // Responsive copies can coexist. Conflicting outcomes invalidate the
      // whole history import. Different marks never become a guessed grade.
      const prior = rows.get(code)
      if (prior && row && prior.status !== row.status) ambiguous = true
      if (!prior || !row || prior.status !== row.status) rows.set(code, null)
      else if (prior.result !== row.result) rows.set(code, { status: prior.status })
    }
    return code
  }

  function rendered(node) {
    if (node.getClientRects && !node.getClientRects().length && getComputedStyle(node).display !== "contents") return false
    for (let el = node; el; el = el.parentElement) {
      if (el.hidden || el.getAttribute("aria-hidden") === "true") return false
      const style = getComputedStyle(el)
      if (style.display === "none" || style.visibility === "hidden" || style.visibility === "collapse" ||
          style.opacity === "0" || style.contentVisibility === "hidden") return false
    }
    return true
  }

  // A mobile session is a table with its own heading, a GPA row and a
  // nested course table. CSS-generated labels need not appear in innerText.
  // Work backwards within the enclosing table only. Responsive layouts may
  // add spacer/header rows or an extra icon cell next to the semester.
  function enclosingTerm(table) {
    const outer = table.parentElement.closest("table")
    if (!outer) return null
    const rows = Array.from(outer.rows)
    const owner = table.parentElement.closest("tr")
    for (let i = rows.indexOf(owner) - 1; i >= 0; i--) {
      // Never borrow the previous group's term when this heading has not
      // rendered yet, even if both groups share the same outer table.
      if (rows[i].querySelector("table")) return null
      const first = rows[i].cells[0]
      if (!first || !rendered(first)) continue
      const label = clean(first.innerText)
      if (/\b[ACS]?GPA\b/i.test(label)) continue
      if (boundary.test(label)) return compact.includes(label) ? termOf(label) : null
    }
    return null
  }

  if (document.querySelectorAll && Array.from(document.querySelectorAll('[aria-busy="true"]')).some(rendered)) return null
  const tables = document.querySelectorAll ? document.querySelectorAll("table") : []
  let nested = false
  let seenTable = false
  for (const table of tables) {
    if (!rendered(table)) {
      // aria-hidden and opacity do not necessarily remove text from innerText.
      // Never flatten a hidden six-column copy into a visible desktop fallback.
      if (table.parentElement.closest("table") && Array.from(table.rows).some(r => r.cells.length === 6)) seenTable = true
      continue
    }
    const term = enclosingTerm(table)
    if (!term) continue
    seenTable = true
    nested = true
    const rows = rowsFor(term)
    let previous = null
    for (const row of table.rows) {
      if (!rendered(row)) continue
      const cells = Array.from(row.cells)
      if (!cells.every(rendered)) continue
      const fields = cells.map(cell => clean(cell.innerText))
      if (previous && !startsCourse.test(fields[0]) && fields.some(c => status.test(c))) rows.set(previous, null)
      previous = record(rows, fields)
    }
  }

  // Keep tab-separated empty cells. Flattened text requires labelled mobile
  // fields or an unmistakable desktop row with a separate average column.
  const labelled = /^(\S+) (.+?) Weight\s*:\s*(.*?)\s*Mark\s*:\s*(.*?)\s*Grade\s*:\s*(.*?)\s*Course Average\s*:\s*(.*)$/i
  const flat = /^(\S+) (.+?) (0\.50?|1(?:\.00?)?) (?:(\d{1,3}) ([A-D][+-]?|F)|(N?CR|IPR|In Progress|IN PROGRESS)) ([A-D][+-]?|F|\*)$/
  // IPR itself is explicit even when a text-only renderer omits the final
  // empty cells. A blank mark/grade and a lone average still prove nothing.
  const progress = /^(\S+) (.+?) (0\.50?|1(?:\.00?)?) (IPR|In Progress|IN PROGRESS)$/
  if (!seenTable) {
    const lines = section.replace(/\f/g, "\nAcademic History\n").split(/[\r\n\u2028\u2029]+/)
    let rows = null
    let previous = null
    for (let i = 0; i < lines.length; i++) {
      let line = clean(lines[i])
      if (boundary.test(line)) {
        const term = termOf(line)
        rows = term ? rowsFor(term) : null
        previous = null
        continue
      }
      if (!rows || !line) continue
      if (previous && status.test(line) && !startsCourse.test(line)) rows.set(previous, null)
      previous = null
      const code = line.split(" ", 1)[0]
      if (!course.test(code)) continue
      let cells = lines[i].split("\t").map(clean)
      if (cells.length !== 6) {
        // Some mobile layouts render each labelled cell on its own line.
        for (let j = 0; j < 5 && i + 1 < lines.length && line.length <= 300; j++) {
          const next = clean(lines[i + 1])
          if (boundary.test(next) || startsCourse.test(next)) break
          if (line !== code && !/^(?:Weight|Mark|Grade|Course Average)\s*:/i.test(next)) break
          line += " " + next
          i++
        }
        const mobile = line.length <= 300 && labelled.exec(line)
        // Never flatten an incomplete tabular row into a different set of columns.
        const desk = cells.length === 1 && line.length <= 180 && flat.exec(line)
        const ongoing = request && cells.length === 1 && line.length <= 180 && progress.exec(line)
        if (mobile) cells = mobile.slice(1)
        else if (ongoing) cells = [code, ongoing[2], ongoing[3], ongoing[4], "", ""]
        else if (desk) cells = [code, desk[2], desk[3], desk[4] || "", desk[5] || desk[6], desk[7]]
        else cells = [code]
      }
      previous = record(rows, cells)
    }
  }

  if (!nested && !desktop && !count) return null
  if (request && ambiguous) return "ambiguous"
  if (count > 500) return ""
  const out = []
  const rows = []
  let skipped = 0
  for (const [name, courses] of sessions) {
    if (!historyOnly) out.push(name)
    const term = name.slice(0, 4) + "-" + name[5]
    for (const [code, row] of courses) {
      if (!row) skipped++
      else {
        if (row.result) out.push(row.result)
        if (request) rows.push({ code, term, status: row.status })
      }
    }
  }
  if (!request) return out.join("\n")
  const reply = { rows, skipped }
  if (request.grades) reply.grades = out.join("\n")
  return JSON.stringify(reply)
})(/*historyRequest*/)
