// Only ACT is an enrolment. Never copy sibling groups or arbitrary row properties.
((raw, report) => {
  "use strict"
  const check = report || (() => {})
  check("ACT")
  if (!raw || !Array.isArray(raw.ACT) || raw.ACT.length > 12) return null
  const ACT = []
  const codes = new Set()
  for (const row of raw.ACT) {
    check("code")
    if (!row || typeof row.code !== "string" || !/^ER(?:SPE|MAJ|MIN|CER|CIP)[0-9]{4}$/.test(row.code) ||
        codes.has(row.code)) return null
    codes.add(row.code)
    const selected = { code: row.code }
    check("status")
    if (row.status != null) {
      if (typeof row.status !== "string" || !/^(ACT|active)$/i.test(row.status)) return null
      selected.status = row.status
    }
    check("description")
    if (row.description != null) {
      const title = row.description
      if (typeof title !== "string" || !title.trim() || title.length > 160 ||
          !/^[\p{L}\p{M}0-9 .,'’“”"():;&/+–—_*\[\]-]+$/u.test(title) ||
          /[0-9]{7}|\b(?:[acs]?gpa|student|name|utorid|email|phone|address|grade|mark)\b/i.test(title)) return null
      selected.description = title
    }
    for (const key of ["startSessionCode", "requirementsSessionCode"]) {
      check(key)
      const term = row[key]
      if (term == null) continue
      if ((typeof term !== "string" && !Number.isInteger(term)) || !/^(?:19|20)[0-9]{2}[159]$/.test(String(term))) return null
      selected[key] = String(term)
    }
    ACT.push(selected)
  }
  return { ACT }
})
