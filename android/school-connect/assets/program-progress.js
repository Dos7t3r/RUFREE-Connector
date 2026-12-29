// ACORN's estimate has no confirmed unit. Preserve the string, including leading zeros.
// This projection never reads studentID. A degree code can contain internal spaces.
((raw, report) => {
  "use strict"
  const check = report || (() => {})
  check("postAssessments")
  if (!raw || !Array.isArray(raw.postAssessments) || raw.postAssessments.length > 100) return null
  const result = { postAssessments: [] }
  check("lastUpdatedDate")
  if (raw.lastUpdatedDate != null) {
    const date = raw.lastUpdatedDate
    if (typeof date !== "string" || date.length > 80 || !/[0-9]/.test(date) ||
        !/^[a-zA-Z0-9 .,:+/-]+$/.test(date) || /[0-9]{7}/.test(date)) return null
    result.lastUpdatedDate = date
  }
  for (const row of raw.postAssessments) {
    check("postCode")
    if (!row || typeof row.postCode !== "string" || row.postCode.length > 32 ||
        !/^(?:ER(?:SPE|MAJ|MIN|CER|CIP)[0-9]{4}|ER +[A-Z][A-Z0-9]{1,11})$/.test(row.postCode) ) return null
    check("estimatedProgress")
    if (typeof row.estimatedProgress !== "string" || !/^-?[0-9]{1,6}$/.test(row.estimatedProgress)) return null
    const item = { postCode: row.postCode, estimatedProgress: row.estimatedProgress }
    check("requirementsSession")
    if (row.requirementsSession != null) {
      const term = row.requirementsSession
      if ((typeof term !== "string" && !Number.isInteger(term)) || !/^(?:19|20)[0-9]{2}[159]$/.test(String(term))) return null
      item.requirementsSession = String(term)
    }
    for (const key of ["postTitle", "postType", "postDesignation"]) {
      check(key)
      const label = row[key]
      if (label == null) continue
      if (typeof label !== "string" || !label.trim() || label.length > 160 ||
          !/^[\p{L}\p{M}0-9 .,'’“”"():;&/+–—_*\[\]-]+$/u.test(label) ||
          /[0-9]{7}|\b(?:[acs]?gpa|student|name|utorid|email|phone|address|grade|mark)\b/i.test(label)) return null
      item[key] = label
    }
    result.postAssessments.push(item)
  }
  return result
})
