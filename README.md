# RUFREE Connector — source / 源代码

[English](#english) · [中文](#中文)

## English

This repository is the public source of **"Connect school"**, the one-tap import in the [RUFREE](https://rufree.app) browser extension and in the RUFREE Android app. It also has the code that reads study records and grades, on Android and, from extension 1.2.0, in the desktop extension, which runs only when you ask for it. It exists so that you can check, instead of just trust, what these features do with your school account. Changes are listed in [CHANGELOG.md](CHANGELOG.md).

**Scope.** This repository and its promises cover only this feature. It does not describe RUFREE's other features (accounts, chat, usage statistics, …); those are covered in the [privacy policy](https://rufree.app/privacy).

### Ordinary sync

- It runs **inside your own signed-in session** on the University of Toronto's ACORN and Quercus pages, sends only `GET` (read-only) requests, and reads your own timetable, exam slots, course announcement feed links, assignment names and due times, and course files named syllabus / outline / schedule.
- Ordinary sync never reads grades, fees, messages or your submissions. Its complete list of paths is the single file [`extension/collect.js`](extension/collect.js) (the Android app ships a byte-identical copy in [`android/school-connect/assets/collect.js`](android/school-connect/assets/collect.js); the export refuses to run if the two differ).
- Your school **password** is typed into the school's own page. Nothing in this code reads, stores or uploads it, and nothing uploads your school cookies. The extension sends data to RUFREE with `credentials: "omit"`.
- What it uploads, and when, is in [`extension/sync.js`](extension/sync.js) and the server routes in [`server/`](server/). Nothing is uploaded before you confirm a first import.
- Its **Activity** page (extension popup → Activity; Android → School sync → Activity) lists the requests and uploads of ordinary sync, so you can compare with this code. The study readings below are not fully listed there yet on Android.

### Study records and grades on Android (only if you select them)

From version 1.9.3 the Android app can also read the items below. Each is a separate choice, made again for every reading, in a school window you signed in to yourself. The automatic update never reads them. Every request is a `GET`; the scripts pick out the listed fields inside the school's page, and names, student numbers and the rest of the answer stay there.

| You select | Read from | What leaves the school's page | Code |
| --- | --- | --- | --- |
| Programs and certificates | ACORN `/sws/rest/subjectpost/subjectposts` | Program codes, names, status and start terms | [`programs.js`](android/school-connect/assets/programs.js) |
| (read together with programs) | ACORN `/sws/rest/dashboard/programProgress` | ACORN's own progress estimate. Unverified, for preview only, never saved to your account | [`program-progress.js`](android/school-connect/assets/program-progress.js) |
| Course history | ACORN `/sws/rest/history/academic/complete` or `/recent` | Course code, term, and passed / in progress / failed | [`academic-history.js`](android/school-connect/assets/academic-history.js) |
| Final results | The same two addresses, or the Academic History page you have open | Course code, name, term, mark and letter grade | [`academic-history.js`](android/school-connect/assets/academic-history.js), [`acorn-selected-history.js`](android/local-grades/acorn-selected-history.js) |
| Degree progress | Degree Explorer `/degreeExplorer/rest/dxStudent/getStudentRecord` | Requirement texts, status, credits, course codes, exception flags, percentages | [`assessment.js`](android/school-connect/assets/assessment.js) |
| Grade blind box (its own feature) | ACORN `/sws/rest/history/academic/complete` | Course code, name, term, credits, mark, letter grade, class average. The GPA your school calculated is not uploaded | [`grade-history.js`](android/grade-reveal/grade-history.js) |

[`SchoolWindow.kt`](android/school-connect/SchoolWindow.kt) holds the whole list of addresses, checks that each one was selected, and runs [`academic-read.js`](android/school-connect/assets/academic-read.js), which makes the request. [`AcademicHistoryProjection.kt`](android/school-connect/AcademicHistoryProjection.kt), [`AcornHistory.kt`](android/local-grades/AcornHistory.kt) and [`UtmAssessment.kt`](android/school-connect/core/UtmAssessment.kt) check the result again and refuse anything outside those fields. What is kept on the phone, what can go to your account and how you agree to it are in the [privacy policy](https://rufree.app/privacy).

### Study records and grades in the desktop extension (only if you select them)

From version 1.2.0 the extension has its own page, [`school.html`](extension/school.html), for the items below. Nothing is ticked by default, and the RUFREE website can only open the page, not choose or start a reading. The school page comes to the front, the extension sends `GET` requests only, and the result is held in browser memory for the one RUFREE page opened next (10 minutes at most, deleted once taken). Nothing is saved to your account until you press Save there.

| You select | Read from | What leaves the school's page |
| --- | --- | --- |
| Programs and certificates | ACORN `/sws/rest/subjectpost/subjectposts` | Program codes, names, status and start terms |
| Course history | ACORN `/sws/rest/history/academic/complete` or `/recent` | Course code, term, and passed / in progress / failed |
| Final grades | The same two addresses | Course code, name, term, mark and letter grade (the name is dropped before the hand-over to RUFREE) |
| Degree progress (asks for its own browser permission) | Degree Explorer `/degreeExplorer/rest/dxStudent/getStudentRecord` | Requirement texts, status, credits, course codes, exception flags, percentages (percentages are not saved) |

The code is [`school.js`](extension/school.js), [`academic.js`](extension/academic.js) and [`academic-page.js`](extension/academic-page.js). The last one holds the Android app's reading scripts, unchanged. The extension does not read the grade blind box or ACORN's progress estimate. The website code that previews and saves the result is part of the RUFREE app and is not published here.

`utm-link.js`, `utm-task.js` and `utm-history.js` are an earlier one-time reading flow. They ship in the package, and nothing in the popup or the website starts it.

### Versions

| Part | Version in this snapshot |
| --- | --- |
| Browser extension | **1.2.0** |
| Android app (reading code) | **1.9.5** (build 57) |
| Android code exported from | commit `e4692d423e`, 2026-12-28 |
| Extension code exported from | commit `8021b92cbc`, 2026-12-30 |
| Server code exported from | commit `8f020461df`, 2026-12-09 |

`SchoolSyncJob.kt` and `SchoolSyncScreen.kt` in `android/school-connect/` are still the 1.7.5 versions: later versions are mostly app screens and flow, which are not published. The scripts and `SchoolSync.kt`, which do the reading and uploading of ordinary sync, are from 1.9.5.

Extension 1.2.0 is downloadable from the RUFREE website; a store build of it has not been submitted.

Published versions and their tags or commits are listed on [docs.rufree.app/en/verify/source](https://docs.rufree.app/en/verify/source/). If you run an older version, the tag of that version shows what it did; **ordinary sync still reads the same as in 1.7.4**. If that ever has to change, the [privacy policy](https://rufree.app/privacy) and this code are updated first and you are asked for consent again.

### Check it yourself

See [docs.rufree.app/verify](https://docs.rufree.app/verify/): comparing the installed extension with `SHA256SUMS`, watching its network traffic in the browser's developer tools and, in newer versions, reading its Activity page.

### What is and is not here

- `extension/` is the complete extension as published.
- `android/` has only the parts of the Android app that read the school's pages: `school-connect/` for ordinary sync and study records, `local-grades/` for final results and `grade-reveal/` for the blind box's reader. The app's screens and its other source are not public. These files depend on the rest of the app, so they are for reading, not for building on their own.
- `server/` is the code that receives the extension's uploads. Also for reading: it depends on RUFREE's private server code. Server secrets and member-token signing are deliberately not included.

### Contact

Schools, security or privacy questions and complaints: **security@rufree.app**. Everything else: contact@rufree.app.

### License

GNU Affero General Public License v3.0 or later, with the additional terms in [NOTICE](NOTICE): you must keep the notices and credit RUFREE (https://rufree.app) as the origin of any work that uses this code. The names "RUFREE" and its logo are not licensed.

## 中文

这个仓库是 [RUFREE](https://rufree.app) 浏览器插件和 Android 应用里“**连接学校**”（一键导入）功能的公开源代码。这里也有读取学业资料和成绩的代码（Android，以及 1.2.0 起的桌面插件），只有你自己选择时才会运行。目的是让你可以自己检查这些功能对你的学校账号做了什么，而不只是听我们说。每次更新见 [CHANGELOG.md](CHANGELOG.md)。

**范围。** 本仓库和这里的所有说明只针对这一项功能，不涉及 RUFREE 的其他功能（账号、聊天、使用统计等），那些见 [隐私政策](https://rufree.app/privacy)。

### 普通同步

- 它在你**自己已登录的会话里**运行，对多伦多大学的 ACORN 和 Quercus 只发 `GET`（只读）请求，读取你自己的课表、考试时段、课程公告订阅链接、作业名称和截止时间，以及文件名带 syllabus / outline / schedule 的课程文件。
- 普通同步不读成绩、缴费、私信和你交的作业。它读取的全部路径就在一个文件里：[`extension/collect.js`](extension/collect.js)（Android 应用里是逐字节相同的副本 [`android/school-connect/assets/collect.js`](android/school-connect/assets/collect.js)；两份不一致时导出会直接失败）。
- 学校**密码**只输入在学校自己的页面。这里的代码不读取、不保存、不上传它，也不上传你在学校网站上的 cookie。插件向 RUFREE 发送数据时使用 `credentials: "omit"`。
- 上传什么、什么时候上传，见 [`extension/sync.js`](extension/sync.js) 和 [`server/`](server/) 里的服务器接口。你确认第一次导入之前，什么都不会上传。
- 它的**活动记录**页（插件弹窗 → 活动记录；Android：学校同步 → 活动记录）列出普通同步的请求和上传，可以拿来和这里的代码对照。下面的学业资料读取在 Android 上目前不会完整列在里面。

### Android 上的学业资料和成绩（自己选择才会读）

从 1.9.3 起，Android 应用还可以读下面这些内容。每一项都单独勾选，每次读取都要重新选，在你自己登录的学校窗口里进行。自动更新不会读它们。所有请求都是 `GET`；脚本在学校页面里只取出列出的字段，姓名、学号和其余内容留在学校页面。

| 你选择的内容 | 从哪里读 | 离开学校页面的内容 | 代码 |
| --- | --- | --- | --- |
| 专业与证书 | ACORN `/sws/rest/subjectpost/subjectposts` | 专业代码、名称、状态和起始学期 | [`programs.js`](android/school-connect/assets/programs.js) |
| （随专业一起读） | ACORN `/sws/rest/dashboard/programProgress` | ACORN 自己的进度估算。未经核实，只用来预览，不存到账号 | [`program-progress.js`](android/school-connect/assets/program-progress.js) |
| 修读记录 | ACORN `/sws/rest/history/academic/complete` 或 `/recent` | 课号、学期，以及通过、在读或未通过 | [`academic-history.js`](android/school-connect/assets/academic-history.js) |
| 课程总评 | 同上两个地址，或你打开的 Academic History 页面 | 课号、课名、学期、分数和等级 | [`academic-history.js`](android/school-connect/assets/academic-history.js)、[`acorn-selected-history.js`](android/local-grades/acorn-selected-history.js) |
| 学位进度 | Degree Explorer `/degreeExplorer/rest/dxStudent/getStudentRecord` | 毕业要求文字、状态、学分、课号、例外标记和百分比 | [`assessment.js`](android/school-connect/assets/assessment.js) |
| 成绩盲盒（单独的功能） | ACORN `/sws/rest/history/academic/complete` | 课号、课名、学期、学分、分数、等级、班级均分。学校计算的 GPA 不上传 | [`grade-history.js`](android/grade-reveal/grade-history.js) |

[`SchoolWindow.kt`](android/school-connect/SchoolWindow.kt) 里有全部地址，会先检查这一项是不是你选的，再用 [`academic-read.js`](android/school-connect/assets/academic-read.js) 发出请求。[`AcademicHistoryProjection.kt`](android/school-connect/AcademicHistoryProjection.kt)、[`AcornHistory.kt`](android/local-grades/AcornHistory.kt) 和 [`UtmAssessment.kt`](android/school-connect/core/UtmAssessment.kt) 会再核对一遍，超出这些字段的内容一律拒绝。哪些留在手机上、哪些可以存到账号、怎么征得你的同意，见[隐私政策](https://rufree.app/privacy)。

### 桌面插件里的学业资料和成绩（自己选择才会读）

从 1.2.0 起，插件有一个单独的页面 [`school.html`](extension/school.html) 读下面这些内容。默认一项都不勾；RUFREE 网站只能打开这个页面，不能替你勾选或开始读取。读取时学校页面切到前台，只发 `GET` 请求，结果暂存在浏览器内存里，只交给随后打开的那一个 RUFREE 页面（最长 10 分钟，取走即删）。你在那里按保存之前，什么都不会存进账号。

| 你选择的内容 | 从哪里读 | 离开学校页面的内容 |
| --- | --- | --- |
| 专业与证书 | ACORN `/sws/rest/subjectpost/subjectposts` | 专业代码、名称、状态和起始学期 |
| 修读记录 | ACORN `/sws/rest/history/academic/complete` 或 `/recent` | 课号、学期，以及通过、在读或未通过 |
| 课程总评 | 同上两个地址 | 课号、课名、学期、分数和等级（课名在交给 RUFREE 前丢掉） |
| 学位进度（浏览器另行请求授权） | Degree Explorer `/degreeExplorer/rest/dxStudent/getStudentRecord` | 毕业要求文字、状态、学分、课号、例外标记和百分比（百分比不保存） |

代码是 [`school.js`](extension/school.js)、[`academic.js`](extension/academic.js) 和 [`academic-page.js`](extension/academic-page.js)，最后一个里面是 Android 应用的读取脚本，原样未改。插件不读成绩盲盒和 ACORN 的进度估算。网页上预览和保存结果的代码属于 RUFREE 应用，没有放在这里。

`utm-link.js`、`utm-task.js`、`utm-history.js` 是更早的一次性读取流程，随安装包一起发，弹窗和网页都没有启动它的入口。

### 版本

| 部分 | 本快照的版本 |
| --- | --- |
| 浏览器插件 | **1.2.0** |
| Android 应用（读取部分） | **1.9.5**（build 57） |
| Android 代码导出自 | 提交 `e4692d423e`，2026-12-28 |
| 插件代码导出自 | 提交 `8021b92cbc`，2026-12-30 |
| 服务器代码导出自 | 提交 `8f020461df`，2026-12-09 |

`android/school-connect/` 里的 `SchoolSyncJob.kt` 和 `SchoolSyncScreen.kt` 仍是 1.7.5 的版本：之后的改动大多是应用界面和流程，不公开。普通同步真正负责读取和上传的脚本和 `SchoolSync.kt` 是 1.9.5 的。

插件 1.2.0 可以从 RUFREE 网站下载，还没有提交商店版。

公开过的版本和对应的 tag 或提交列在 [docs.rufree.app/verify/source](https://docs.rufree.app/verify/source/)。如果你用的是旧版本，对应 tag 能看到它当时做了什么；**普通同步读取的内容和 1.7.4 一样**。如果将来必须扩大，会先更新[隐私政策](https://rufree.app/privacy)和这里的代码，并重新征求你的同意。

### 自己验证

见 [docs.rufree.app/verify](https://docs.rufree.app/verify/)：把已安装的插件和 `SHA256SUMS` 对照、在浏览器开发者工具里看它的网络请求，以及（较新版本里）阅读它的活动记录页。

### 这里有什么、没有什么

- `extension/`：已发布的完整插件。
- `android/`：只有 Android 应用里读取学校页面的部分。`school-connect/` 是普通同步和学业资料，`local-grades/` 是课程总评，`grade-reveal/` 是盲盒的读取脚本。应用界面和其他源码不公开。这些文件依赖应用的其他部分，所以用来阅读，不能单独构建。
- `server/`：接收插件上传的服务器代码，同样用来阅读，它依赖 RUFREE 的私有服务器代码。服务器密钥和成员令牌的签发有意不放在这里。

### 联系

学校方面、安全或隐私上的疑问和投诉：**security@rufree.app**。其他事务：contact@rufree.app。

### 许可证

GNU Affero 通用公共许可证 v3.0 或更高版本，并附带 [NOTICE](NOTICE) 中的附加条款：使用本代码的任何作品必须保留版权声明，并注明来源于 RUFREE（https://rufree.app）。“RUFREE”名称和标志不在授权范围内。
