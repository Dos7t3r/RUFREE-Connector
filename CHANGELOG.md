# Changelog / 更新日志

Dates are release or export dates. / 日期为发布或导出日期。

## Extension 1.2.0 — 2026-12-30

**English**

- Added an opt-in page that reads programs and certificates, course history, final grades and degree progress from ACORN and Degree Explorer. Nothing is ticked by default; it reads only when you press Read, and nothing is saved until you confirm on RUFREE.
- Degree Explorer is an optional browser permission, asked for only when you tick degree progress.
- Everyone is asked to agree again, and automatic updates pause until then. What ordinary sync reads did not change.
- The package now also includes the dormant `utm-*.js` files.

**中文**

- 新增一个需要自己勾选的读取页：从 ACORN 和 Degree Explorer 读专业与证书、修读记录、课程总评、学位进度。默认一项不勾，按读取才读，在 RUFREE 上确认后才保存。
- Degree Explorer 是可选的浏览器权限，勾选学位进度时才请求。
- 所有用户需要重新同意一次，同意前自动更新暂停。普通同步读取的内容没有变化。
- 安装包里另外带有未启用的 `utm-*.js` 文件。

## Android 1.9.5 — 2026-12-29

**English**

- Added the Android code that reads study records and grades from ACORN and Degree Explorer: programs and certificates, course history, final results, degree progress, and the grade blind box's reader. In the app since 1.9.3; it runs only when you select it.
- Updated `SchoolSync.kt` and `SchoolConnect.kt` to 1.9.5. The school window now loads only HTTPS pages and saves no form data. Ordinary sync asks the school for the same data as before; `collect.js` is unchanged.
- The README now describes ordinary sync and the separately selected readings apart, with every address and the fields each script keeps.
- App screens, account saving code and other Android source are not included. The extension and server code are unchanged.

**中文**

- 新增 Android 从 ACORN 和 Degree Explorer 读取学业资料和成绩的代码：专业与证书、修读记录、课程总评、学位进度，以及成绩盲盒的读取脚本。应用从 1.9.3 起带有，只有你自己选择时才会运行。
- `SchoolSync.kt` 和 `SchoolConnect.kt` 更新到 1.9.5。学校窗口现在只加载 HTTPS 页面，也不保存表单内容。普通同步向学校读取的内容和以前一样，`collect.js` 没有变化。
- README 分开说明普通同步和另外选择的读取，列出全部地址和每个脚本保留的字段。
- 不包含应用界面、账号保存代码和其他 Android 源码。插件和服务器代码没有变化。

## Android 1.7.5 — 2026-12-09

- Activity record and disconnect clean-up screen. What is read did not change. / 新增活动记录和断开清除页，读取范围不变。

## Android 1.7.4, extension 1.1.0 — 2026-12-09

- First public snapshot of the school-connect source. / 首次公开学校连接的源代码。
