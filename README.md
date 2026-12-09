# RUFREE Connector — source / 源代码

[English](#english) · [中文](#中文)

## English

This repository is the public source of **"Connect school"**, the one-tap import in the [RUFREE](https://rufree.app) browser extension and in the RUFREE Android app. It exists so that you can check, instead of just trust, what the feature does with your school account.

**Scope.** This repository and its promises cover only this feature. It does not describe RUFREE's other features (accounts, chat, usage statistics, …); those are covered in the [privacy policy](https://rufree.app/privacy).

### What it does

- It runs **inside your own signed-in session** on the University of Toronto's ACORN and Quercus pages, sends only `GET` (read-only) requests, and reads your own timetable, exam slots, course announcement feed links, assignment names and due times, and course files named syllabus / outline / schedule.
- It never reads grades, fees, messages or your submissions. The complete list of paths is the single file [`extension/collect.js`](extension/collect.js) (the Android app ships a byte-identical copy in [`android/school-connect/assets/collect.js`](android/school-connect/assets/collect.js); the export refuses to run if the two differ).
- Your school **password** is typed into the school's own page. Nothing in this code reads, stores or uploads it, and nothing uploads your school cookies. The extension sends data to RUFREE with `credentials: "omit"`.
- What it uploads, and when, is in [`extension/sync.js`](extension/sync.js) and the server routes in [`server/`](server/). Nothing is uploaded before you confirm a first import.
- Its **Activity** page (extension popup → Activity; Android → School sync → Activity) lists every request it really made and every upload, so you can compare with this code.

### Versions

| Part | Version in this snapshot |
| --- | --- |
| Browser extension | **1.1.0** |
| Android app (school sync part) | **1.7.5** |
| Exported from | commit `8f020461df`, 2026-12-09 |

The extension source in this snapshot already contains the Activity page; the store build of extension 1.1.0 does not have it yet, it arrives with the next extension release. The Android 1.7.5 app has it.

Every release gets a tag. If you run an older version, the tag of that version shows what it did; **updates only change other features and never widen what is read**. If that ever has to change, the [privacy policy](https://rufree.app/privacy) and this code are updated first and you are asked for consent again.

### Check it yourself

See [docs.rufree.app/verify](https://docs.rufree.app/verify/): comparing the installed extension with `SHA256SUMS`, watching its network traffic in the browser's developer tools and, in newer versions, reading its Activity page.

### What is and is not here

- `extension/` is the complete extension as published.
- `android/school-connect/` is the school-connect part of the Android app. It depends on the rest of the app, so it is for reading, not for building on its own.
- `server/` is the code that receives the extension's uploads. Also for reading: it depends on RUFREE's private server code. Server secrets and member-token signing are deliberately not included.

### Contact

Schools, security or privacy questions and complaints: **security@rufree.app**. Everything else: contact@rufree.app.

### License

GNU Affero General Public License v3.0 or later, with the additional terms in [NOTICE](NOTICE): you must keep the notices and credit RUFREE (https://rufree.app) as the origin of any work that uses this code. The names "RUFREE" and its logo are not licensed.

## 中文

这个仓库是 [RUFREE](https://rufree.app) 浏览器插件和 Android 应用里“**连接学校**”（一键导入）功能的公开源代码。目的是让你可以自己检查它对你的学校账号做了什么，而不只是听我们说。

**范围。** 本仓库和这里的所有说明只针对这一项功能，不涉及 RUFREE 的其他功能（账号、聊天、使用统计等），那些见 [隐私政策](https://rufree.app/privacy)。

### 它做什么

- 它在你**自己已登录的会话里**运行，对多伦多大学的 ACORN 和 Quercus 只发 `GET`（只读）请求，读取你自己的课表、考试时段、课程公告订阅链接、作业名称和截止时间，以及文件名带 syllabus / outline / schedule 的课程文件。
- 不读成绩、缴费、私信和你交的作业。读取的全部路径就在一个文件里：[`extension/collect.js`](extension/collect.js)（Android 应用里是逐字节相同的副本 [`android/school-connect/assets/collect.js`](android/school-connect/assets/collect.js)；两份不一致时导出会直接失败）。
- 学校**密码**只输入在学校自己的页面。这里的代码不读取、不保存、不上传它，也不上传你在学校网站上的 cookie。插件向 RUFREE 发送数据时使用 `credentials: "omit"`。
- 上传什么、什么时候上传，见 [`extension/sync.js`](extension/sync.js) 和 [`server/`](server/) 里的服务器接口。你确认第一次导入之前，什么都不会上传。
- 它的**活动记录**页（插件弹窗 → 活动记录；Android：学校同步 → 活动记录）列出它实际发出的每一个请求和每一次上传，可以拿来和这里的代码对照。

### 版本

| 部分 | 本快照的版本 |
| --- | --- |
| 浏览器插件 | **1.1.0** |
| Android 应用（学校同步部分） | **1.7.5** |
| 导出自 | 提交 `8f020461df`，2026-12-09 |

本快照里的插件源码已经带有活动记录页；商店里的插件 1.1.0 还没有，会在下一个插件版本发布。Android 1.7.5 已经带有。

每个发布版本都有 tag。如果你用的是旧版本，对应 tag 能看到它当时做了什么；**更新只改其他功能，不会扩大读取范围**。如果将来必须扩大，会先更新[隐私政策](https://rufree.app/privacy)和这里的代码，并重新征求你的同意。

### 自己验证

见 [docs.rufree.app/verify](https://docs.rufree.app/verify/)：把已安装的插件和 `SHA256SUMS` 对照、在浏览器开发者工具里看它的网络请求，以及（较新版本里）阅读它的活动记录页。

### 这里有什么、没有什么

- `extension/`：已发布的完整插件。
- `android/school-connect/`：Android 应用中的学校连接部分。它依赖应用的其他部分，所以用来阅读，不能单独构建。
- `server/`：接收插件上传的服务器代码，同样用来阅读，它依赖 RUFREE 的私有服务器代码。服务器密钥和成员令牌的签发有意不放在这里。

### 联系

学校方面、安全或隐私上的疑问和投诉：**security@rufree.app**。其他事务：contact@rufree.app。

### 许可证

GNU Affero 通用公共许可证 v3.0 或更高版本，并附带 [NOTICE](NOTICE) 中的附加条款：使用本代码的任何作品必须保留版权声明，并注明来源于 RUFREE（https://rufree.app）。“RUFREE”名称和标志不在授权范围内。
