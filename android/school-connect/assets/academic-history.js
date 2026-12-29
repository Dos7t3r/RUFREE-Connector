// Projection for one explicitly authorized foreground read. Only the caller
// chooses the endpoint. Raw history, including any average, stays in this page.
((raw, grades, history, letters, report) => {
  "use strict"
  const check = report || (() => {})
  if (typeof grades !== "boolean" || typeof history !== "boolean" || !(grades || history) ||
      !Array.isArray(letters) || letters.length !== 101) return null
  const codePattern = /^[A-Z]{3}(?:\d{3}[HY][15]|[A-D]\d{2}[HY]3)$/
  const letterPattern = /^(?:[A-D][+-]?|F)$/
  const heading = /^(?:((?:19|20)\d{2}) (Fall|Winter|Summer)|(Fall|Winter|Summer) ((?:19|20)\d{2}))(?: (?:Session|Term))?(?: *[-:–—] *(.*))?$/i
  const excluded = /\b(?:ADD|AEG|DNW|EXT|GWR|INC|LWD|NGA|SDF|WDR|XMP|SAC|FZ|AUD|PENDING|INCOMPLETE|WITHHELD|WITHDRAWN|WITHDRAWAL|DEFERRED|NO GRADE|EXTRA COURSE|TRANSFER CREDITS?)\b/i
  const metadata = /\b(?:Student|Name|UTORid|Email|E-mail|Date of Birth|DOB|Phone|Address|[ACS]?GPA|Sessional|Cumulative|Academic History|Crs Code|Credits Earned|Mark|Grade|Status|IPR|In Progress|N?CR|[A-Z]{3}[A-Z0-9]\d{2}[A-Z0-9]*)\b|\d{5}|\b\d{1,3} [A-DF][+-]?(?: |$)|\b\d{3}[ )-]+\d{3}[ -]+\d{4}\b/i
  const clean = value => value.trim().replace(/\s+/g, " ").replace(/−/g, "-")
  function termOf(text) {
    if (typeof text !== "string" || text.length > 512) return null
    const match = heading.exec(clean(text))
    if (!match || excluded.test(match[5] || "") ||
        /\b(?:\d{4}|Fall|Winter|Summer|Spring)\b|\d\.\d/i.test(match[5] || "")) return null
    return (match[1] || match[4]) + "-" + (match[2] || match[3])[0].toUpperCase()
  }

  function project(term, code, title, weight, mark, grade) {
    if (!codePattern.test(code) || !/^[\p{L}\p{M}0-9 .,'’&():;/+!?"-]{1,120}$/u.test(title) ||
        !/\p{L}/u.test(title) || metadata.test(title) || excluded.test(title)) return null
    if (!(code[6] === "H" ? /^0\.50?$/ : /^1(?:\.00?)?$/).test(weight)) return null
    const single = mark && grade ? "" : mark || grade
    if (/^(?:IPR|In Progress|IN PROGRESS)$/.test(single)) return { code, term, status: "in_progress" }
    const credit = /^N?CR$/.test(single)
    if (!credit && (!/^(?:100|\d{1,2})$/.test(mark) || !letterPattern.test(grade) ||
        letters[Number(mark)] !== grade)) return null
    const letter = credit ? single : grade
    const status = letter === "F" || letter === "NCR" ? "failed" : "passed"
    const row = { code, term, status }
    if (grades) row.result = { code, title, term, mark: credit ? "" : String(Number(mark)), letter }
    return row
  }

  const attempts = new Map()
  let count = 0
  let skipped = 0
  function accept(term, fields) {
    if (!term || ++count > 500) return false
    if (!fields || !codePattern.test(fields[0])) {
      skipped++
      return true
    }
    const key = term + "/" + fields[0]
    const item = project(term, ...fields)
    // Conflicting duplicates invalidate the whole import. No last-row wins.
    if (attempts.has(key)) return JSON.stringify(attempts.get(key)) === JSON.stringify(item)
    attempts.set(key, item)
    if (!item || (!history && !item.result)) skipped++
    return true
  }

  // Match the actual monospace columns. Splitting on whitespace would shift
  // CrsAvg into Grd whenever that course's individual grade is still blank.
  function layout(line) {
    const labels = /^Crs\s*Code +Title +(?:Wgt|Weight) +(?:Mrk|Mark) +(?:Grd|Grade) +(?:Crs\s*Avg|Course +Average) *$/i
    if (!labels.test(line) || line.includes("\t")) return null
    return [/Title/i, /Wgt|Weight/i, /Mrk|Mark/i, /Grd|Grade/i, /Crs\s*Avg|Course +Average/i]
      .map(pattern => line.search(pattern))
  }
  function cells(line, columns) {
    if (line.length > 512) return null
    let fields
    if (line.includes("\t")) {
      fields = line.split("\t").map(clean)
      if (fields.length !== 6) return null
    } else {
      if (!columns) return null
      const starts = [0, ...columns]
      fields = starts.map((start, i) => clean(line.slice(start, starts[i + 1])))
    }
    const average = fields.pop()
    if (average && average !== "*" && !letterPattern.test(average)) return null
    return fields
  }

  function complete(html) {
    if (!html || html.length > 2_000_000) return false
    // Detached template contents remain inert. Never insert the response into
    // the live school page or navigate to resources mentioned in the markup.
    check("coursesHeader")
    const fragment = document.createElement("template")
    fragment.innerHTML = html
    const blocks = fragment.content.querySelectorAll("h3, h4, div.courses")
    if (!blocks.length || blocks.length > 1500) return false
    let term = null
    let columns = null
    for (const block of blocks) {
      if (block.closest("[hidden], [aria-hidden=true]")) continue
      if (block.querySelector("script, style, template, iframe, form, div.courses")) return false
      for (const br of block.querySelectorAll("br")) br.replaceWith("\n")
      const lines = block.textContent.replace(/\u00a0/g, " ").split(/\r\n?|\n/)
      if (block.tagName !== "DIV") {
        columns = null
        const label = lines.find(line => line.trim()) || ""
        if (block.matches("h3.regHistoryHeader")) term = termOf(label)
        else if (block.matches("h4.coursesHeader")) {
          columns = layout(label)
          if (!columns) term = termOf(label)
        } else term = null
        continue
      }
      let pending = null
      for (const line of lines) {
        if (!line.trim()) continue
        if (pending) {
          if (excluded.test(line) && !/^[A-Z]{3}[0-9A-Z]\d{2}/.test(line)) pending = null
          if (!accept(term, pending)) return false
          pending = null
        }
        if (/^\s*Crs\s*Code\b/i.test(line)) {
          columns = layout(line)
          if (!columns && !line.includes("\t")) return false
        } else if (/^[A-Z]{3}[0-9A-Z]\d{2}/.test(line)) {
          if (!term || (!columns && !line.includes("\t"))) return false
          pending = cells(line, columns)
          if (!pending && !accept(term, null)) return false
        } else if (/^\s*(?:Credits Earned|Transfer Credits?|Registration History|\d{4}|Fall|Winter|Summer|Spring)\b/i.test(line)) {
          term = null
          columns = null
        }
      }
      if (pending && !accept(term, pending)) return false
    }
    return count > 0
  }

  function recent(data) {
    check("courses")
    const sessions = Array.isArray(data) ? data : [data]
    if (sessions.length > 500) return false
    for (const session of sessions) {
      check("description")
      const term = termOf(session?.description)
      if (!term) return false
      check("courses")
      if (!Array.isArray(session.courses)) return false
      for (const course of session.courses) {
        if (!course || typeof course.code !== "string" || typeof course.title !== "string" ||
            !["number", "string"].includes(typeof course.weight)) return false
        const { mark, grade } = course
        if ((mark != null && !["number", "string"].includes(typeof mark)) ||
            (grade != null && typeof grade !== "string")) return false
        if (!accept(term, [course.code, course.title, String(course.weight), String(mark ?? ""), grade ?? ""].map(clean))) return false
      }
    }
    return true
  }

  if (!(typeof raw === "string" ? complete(raw) : recent(raw))) return null
  const output = { skipped }
  if (history) output.rows = []
  if (grades) output.grades = []
  for (const item of attempts.values()) {
    if (!item) continue
    if (history) output.rows.push({ code: item.code, term: item.term, status: item.status })
    if (grades && item.result) output.grades.push(item.result)
  }
  return output
})
