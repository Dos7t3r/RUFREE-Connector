// Runs on Degree Explorer only. Project the school's JSON here, before the
// Android boundary. Never return the raw report, comments or arbitrary details.
((raw, report) => {
  "use strict"
  const check = report || (() => {})
  const object = value => value !== null && typeof value === "object" && !Array.isArray(value)
  const valid = condition => { if (!condition) throw new Error("Invalid assessment") }
  const keyOf = value => {
    valid(typeof value === "string")
    return value.trim().replace(/^ER\s+(HBSC|HBA|BCOM|BBA)$/, "ER$1")
  }
  const statuses = ["Complete", "Incomplete", "Pending", "Partial", "Note", "N/A"]
  const statusOf = value => {
    valid(typeof value === "string")
    const result = statuses.find(status => status.toLowerCase() === value.trim().toLowerCase())
    valid(result)
    return result
  }
  const label = (value, requirement) => {
    valid(typeof value === "string")
    // Only a curriculum label is eligible. Drop GPA text in its entirety.
    const text = value.trim().replace(/\s+/g, " ")
    if (requirement && /\b(?:[acs]?gpa|grade point average)\b/i.test(text)) return "Cumulative GPA requirement"
    valid(text.length <= (requirement ? 1200 : 160) && /[A-Za-z]/.test(text) &&
      /^[A-Za-z0-9 .,'’“”"():;&/+–—_*[\]-]+$/.test(text) &&
      !/[0-9]{7}|\d{3}[ )-]+\d{3}[ -]+\d{4}/.test(text) &&
      !/\b[0-4]\.[0-9]{1,2}\b(?! (?:credits?|courses?)\b)/i.test(text) &&
      !/\b(?:[acs]?gpa|grade point average|student (?:name|number|no|id)|name|utorid|email|e-mail|phone|telephone|address|standing|marks?|grades?|mrk|grd|high school|comments?|academic history|exceptions?|filename|file name)\b/i.test(text) &&
      !/\b\d{1,5} .+ (?:street|avenue|road|drive|boulevard|lane)\b/i.test(text) &&
      !/\b[A-Z]{3}\d[UCMEO]\b/.test(text) &&
      !/(?:^|[ :])(?:[0-9]{1,2}|100|[A-DF][+-]?)$/.test(text) &&
      !/\b(?:[0-9]{1,2}|100) [A-DF][+-]?(?: |$)/.test(text))
    return text
  }
  const numeric = value => {
    valid(typeof value === "number" || (typeof value === "string" && /^\d{1,3}(?:\.\d+)?$/.test(value)))
    const n = Number(value)
    valid(Number.isFinite(n) && n >= 0 && n <= 100)
    return n
  }
  const courses = rows => {
    check("courseCode")
    valid(Array.isArray(rows) && rows.length <= 100)
    const codes = rows.map(row => {
      const code = object(row) ? row.courseCode : row
      valid(typeof code === "string" && /^[A-Z]{3}(?:\d{3}[HY][15]|[A-D]\d{2}[HY]3)$/.test(code))
      return code
    })
    valid(codes.length === new Set(codes).size)
    return codes
  }
  const rowOf = (row, programKey) => {
    // A requirement's displayText and description are curriculum labels.
    // 'details', original text and comments can include individual exceptions.
    check("requirement")
    const req = row.requirement
    valid(object(req))
    check("displayText")
    const text = label(req.displayText || req.description, true)
    check("shortIdentifier")
    const identifier = row.shortIdentifier ?? req.shortIdentifier ?? row.longIdentifier
    const match = /^(?:Req(?:uirement)?\s*)?([1-9]\d{0,2})(\*)?$/i.exec(String(identifier).trim())
    valid(match || (programKey === null && text === "Each program within a valid combination must be completed"))
    check("assessmentResultString")
    const result = {
      programKey, number: match ? Number(match[1]) : null, status: statusOf(row.assessmentResultString),
      text, exception: !!(match && match[2])
    }
    if (text === "Cumulative GPA requirement") return result
    if (row.completeCourses != null) result.completed = courses(row.completeCourses)
    if (row.inProgressCourses != null) result.inProgress = courses(row.inProgressCourses)
    if (row.stillRequiredCourses != null) result.other = courses(row.stillRequiredCourses)
    if (row.credits != null) {
      check("credits")
      valid(object(row.credits))
      const credits = {}
      for (const [src, dst] of [["totalCredits", "have"], ["requiredCredits", "need"], ["iprCredits", "inProgress"]]) {
        const v = row.credits[src]
        if (v == null || v === "N/A") continue
        const n = numeric(v)
        valid(n <= 60 && Number.isInteger(n * 4))
        credits[dst] = n
      }
      valid(!(credits.inProgress > credits.have))
      if (Object.keys(credits).length) result.credits = credits
    }
    return result
  }

  try {
    check("currentStatus")
    const current = raw.currentStatus
    if (current.reAssessRequired === true) return "refresh"
    valid(current.reAssessRequired === false || current.reAssessRequired === undefined)
    const actual = value => {
      valid(object(value) && (value.hypothetical === undefined || typeof value.hypothetical === "boolean"))
      return value.hypothetical !== true
    }
    check("degreeAssessments")
    const degrees = current.degreeAssessments.filter(actual)
    valid(degrees.length === 1)
    const degree = degrees[0]
    check("postCode")
    const degreeKey = keyOf(degree.postCode)
    valid(/^(?:ER)?(?:HBSC|HBA|BCOM|BBA)$/.test(degreeKey))
    check("allPostAssessments")
    const lists = [degree.allPostAssessments, current.allPostAssessments, raw.allPostAssessments].filter(v => v != null)
    valid(lists.length === 1 && Array.isArray(lists[0]))
    const programs = lists[0].filter(actual)
    valid(programs.length <= 12)
    const output = { programs: [], requirements: [], percentComplete: null, programPercentComplete: {} }
    const seen = new Set()
    const project = (entry, key) => {
      check("title")
      const target = { key: key || degreeKey, title: label(entry.title, false) }
      check("completionStatus")
      if (entry.completionStatus != null) target.result = statusOf(entry.completionStatus)
      if (entry.percentComplete != null) {
        check("percentComplete")
        const percent = numeric(entry.percentComplete)
        if (key) output.programPercentComplete[key] = percent
        else output.percentComplete = percent
      }
      // The assessment's sessionCode is not evidence of an enrolment start
      // or a course term. Only use an explicit, unambiguous startSessionCode.
      const starts = new Set()
      for (const posts of [raw.studentPosts, raw.registrationPosts]) {
        if (posts == null) continue
        valid(Array.isArray(posts))
        for (const post of posts) {
          if (!object(post) || typeof post.postCode !== "string" || keyOf(post.postCode) !== target.key ||
              post.startSessionCode == null) continue
          check("startSessionCode")
          const term = /^((?:19|20)\d{2})([159])$/.exec(String(post.startSessionCode))
          valid(term)
          starts.add(term[1] + "-" + ({1: "W", 5: "S", 9: "F"})[term[2]])
        }
      }
      if (starts.size === 1) target.startSession = [...starts][0]
      check("detailAssessments")
      valid(Array.isArray(entry.detailAssessments))
      const before = output.requirements.length
      const numbers = new Set()
      for (const row of entry.detailAssessments) {
        valid(object(row) && (row.visible === undefined || typeof row.visible === "boolean"))
        if (row.visible === false) continue
        const item = rowOf(row, key)
        valid(!numbers.has(item.number) && output.requirements.length < 500)
        numbers.add(item.number)
        output.requirements.push(item)
      }
      valid(output.requirements.length > before)
      return target
    }
    output.degree = project(degree, null)
    for (const item of programs) {
      check("postCode")
      const key = keyOf(item.postCode)
      valid(/^ER(?:SPE|MAJ|MIN|CER|CIP)\d{4}$/.test(key) && !seen.has(key))
      seen.add(key)
      output.programs.push(project(item, key))
    }
    return output
  } catch {
    return null
  }
})
