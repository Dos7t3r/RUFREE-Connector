package ca.rufree.android.ui.tools

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import ca.rufree.android.AppTab
import ca.rufree.android.SchoolSyncStore
import ca.rufree.android.forgetSchool
import ca.rufree.android.ui.Brand
import ca.rufree.android.ui.CalendarBackdrop
import ca.rufree.android.ui.CloseButton
import ca.rufree.android.ui.FilledButton
import ca.rufree.android.ui.LocalModel
import ca.rufree.android.ui.LocalPalette
import ca.rufree.android.ui.ToggleRow
import ca.rufree.android.ui.Type
import ca.rufree.android.ui.chipInk
import ca.rufree.android.ui.chrome
import ca.rufree.android.ui.glass
import ca.rufree.core.ReadingStage
import ca.rufree.core.SchoolConnect
import kotlinx.coroutines.delay
import android.view.ViewGroup
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import ca.rufree.android.SchoolStep
import ca.rufree.android.SchoolSyncJob
import ca.rufree.android.ui.LocalReduceMotion
import ca.rufree.android.ui.Segment
import ca.rufree.android.ui.SegmentStrip

private val SchoolStep.screen: Int
    get() = when (this) {
        SchoolStep.Consent -> 0
        SchoolStep.Acorn, SchoolStep.Quercus -> 1
        SchoolStep.Review -> 2
        SchoolStep.Confirm -> 3
        SchoolStep.Uploading, SchoolStep.Done -> 4
    }

/**
 * Connect school, by hand: sign in on the school's own pages, see what was read, then upload.
 * Nothing leaves the phone before "Upload" on the review step. [preview] plays it on made-up data.
 */
@Composable
fun SchoolSyncScreen(preview: SchoolStep? = null, onDismiss: () -> Unit) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val tint = chrome(AppTab.Calendar)
    val ink = chipInk(AppTab.Calendar)
    val job = remember { if (preview != null) SchoolSyncJob.demo(context, model, preview) else SchoolSyncJob.open(context, model) }
    DisposableEffect(job) {
        job.onScreen = true
        onDispose { SchoolSyncJob.close(job) }
    }
    val step = job.step
    var agreed by remember { mutableStateOf(false) }
    var showActivity by remember { mutableStateOf(false) }
    var cleaning by remember { mutableStateOf(false) }

    // A tick in the hand whenever the flow moves forward by itself.
    LaunchedEffect(step) { if (step == SchoolStep.Quercus || step == SchoolStep.Review || step == SchoolStep.Done) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    // Reads by itself once a school page has settled.
    LaunchedEffect(job.pagesFinished, step) {
        if (job.demo || (step != SchoolStep.Acorn && step != SchoolStep.Quercus)) return@LaunchedEffect
        delay(900)
        job.read(auto = true)
    }

    val uploading = step == SchoolStep.Uploading
    BackHandler { if ((step == SchoolStep.Acorn || step == SchoolStep.Quercus) && job.web?.canGoBack() == true) job.web?.goBack() else onDismiss() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // A dialog is its own window, so it does not inherit the app's dark or light status bar icons.
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !palette.dark
                    isAppearanceLightNavigationBars = !palette.dark
                }
            }
        }
        Box(Modifier.fillMaxSize().background(palette.base)) {
            CalendarBackdrop(Modifier.matchParentSize(), tint)
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.t("School sync", "学校同步") + if (job.demo) model.t(" (preview)", "（预览）") else "", style = Type.headline, color = palette.primary, modifier = Modifier.weight(1f))
                    CloseButton(onDismiss)
                }
                if (step != SchoolStep.Consent) StepTrail(
                    listOf("ACORN", "Quercus", model.t("Check", "核对"), model.t("Upload", "上传")),
                    when (step) { SchoolStep.Acorn -> 0; SchoolStep.Quercus -> 1; SchoolStep.Uploading, SchoolStep.Done -> 3; else -> 2 },
                    tint,
                )
                AnimatedVisibility(job.note.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).glass(14.dp, Brand.orange.copy(alpha = 0.14f)).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.ErrorOutline, null, tint = Brand.orange, modifier = Modifier.size(18.dp))
                        Text(job.note, style = Type.footnote, color = palette.primary)
                    }
                }
                AnimatedContent(
                    targetState = step.screen,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        (fadeIn(tween(260, delayMillis = 60)) + slideInHorizontally(spring(dampingRatio = 0.86f, stiffness = 320f)) { it / 5 }) togetherWith
                            (fadeOut(tween(140)) + slideOutHorizontally(tween(200)) { -it / 8 })
                    },
                    label = "syncStep",
                ) { screen ->
                    Column(Modifier.fillMaxSize()) {
                        when (screen) {
                            0 -> ConsentPage(agreed, { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); agreed = !agreed }, tint, ink, { showActivity = true }) { job.consent() }
                            1 -> SignInPage(job, tint, ink)
                            2 -> ReviewPage(job, tint, ink) { cleaning = true }
                            3 -> ConfirmPage(job, tint, ink)
                            else -> UploadPage(job, tint, ink, onDismiss, { showActivity = true }) { cleaning = true }
                        }
                    }
                }
            }
            if (cleaning) CleanupOverlay(tint, ink, onDismiss)
        }
    }
    if (showActivity) ActivityDialog { showActivity = false }
}

@Composable
private fun ColumnScope.ConsentPage(agreed: Boolean, toggle: () -> Unit, tint: Color, ink: Color, openActivity: () -> Unit, next: () -> Unit) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    Page {
        Hero(Icons.Rounded.School, model.t("Bring your courses over", "把课程一次搬过来"), model.t("Sign in once. See everything before it uploads.", "登录一次学校账号，上传前先给你看"), tint)
        Column(Modifier.fillMaxWidth().glass(22.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(model.t("Read", "会读取"), style = Type.captionBold, color = Brand.green)
            Chips(listOf(model.t("Timetable", "课表"), model.t("Exam slots", "考试时段"), model.t("Announcements", "课程公告链接"), model.t("Due dates", "作业名称和截止时间"), model.t("Syllabus & schedule files", "大纲和进度表文件")), Brand.green, Icons.Rounded.Check)
            Text(model.t("Never read", "绝不读取"), style = Type.captionBold, color = Brand.red, modifier = Modifier.padding(top = 4.dp))
            Chips(listOf(model.t("Grades", "成绩"), model.t("Fees", "缴费"), model.t("Messages", "私信"), model.t("Your submissions", "你交的作业")), Brand.red, Icons.Rounded.Block)
        }
        Column(Modifier.fillMaxWidth().glass(22.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Point(Icons.Rounded.Lock, tint, model.t("Your password stays with the school", "密码只交给学校"), model.t("You type it on the school's page; RUFREE does not read or upload it. The sign-in stays on this phone until you sign out or disconnect.", "在学校自己的页面输入，RUFREE 不读取也不上传。登录状态只留在这部手机，退出 RUFREE 或点断开即清除。"))
            Point(Icons.Rounded.CloudUpload, tint, model.t("Uploads after you check", "核对后才上传"), model.t("Only to your account. Later, opening the app updates due dates, new links and new files by itself; timetable changes ask first.", "只传到你自己的账号。之后打开 App 会自动更新作业时间、新链接和新文件；课表变化先问你。"))
            Point(Icons.Rounded.People, tint, model.t("Announcements are shared", "公告默认分享给同课同学"), model.t("You can switch this off before uploading. Due dates and files stay yours.", "上传前可以关掉。作业时间和文件只有你能用。"))
            Point(Icons.Rounded.Code, tint, model.t("The code is public", "代码公开，可以自己检查"), model.t("What this reads and sends is open source. The Activity page lists every request it really makes.", "读取和上传的代码是公开的；活动记录页会列出它实际发出的每一个请求。"))
        }
        val uriHandler = LocalUriHandler.current
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = openActivity) { Text(model.t("Activity", "活动记录"), style = Type.footnote, color = tint) }
            TextButton(onClick = { uriHandler.openUri("https://docs.rufree.app/verify/") }) { Text(model.t("Check it yourself", "怎么自己验证"), style = Type.footnote, color = tint) }
            TextButton(onClick = { uriHandler.openUri("https://github.com/Dos7t3r/RUFREE-Connector") }) { Text(model.t("Source code", "源代码"), style = Type.footnote, color = tint) }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(model.t("Not affiliated with or endorsed by the University of Toronto. Using it is your choice; follow the university's rules. rufree.app/privacy", "与多伦多大学无关，未经学校认可。是否使用由你决定，请遵守学校规定。隐私政策 rufree.app/privacy"), style = Type.caption2, color = palette.secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().clip(CircleShape).clickable(onClick = toggle).padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(if (agreed) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, tint = if (agreed) tint else palette.secondary, modifier = Modifier.size(22.dp))
            Text(model.t("I have read this and agree", "我已阅读并同意"), style = Type.subheadlineBold, color = palette.primary, modifier = Modifier.padding(start = 8.dp))
        }
        FilledButton(model.t("Continue", "继续"), tint, ink, Modifier.fillMaxWidth(), enabled = agreed) {
            next()
        }
    }
}

@Composable
private fun ColumnScope.SignInPage(job: SchoolSyncJob, tint: Color, ink: Color) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    val acorn = job.step == SchoolStep.Acorn
    val host = if (acorn) SchoolConnect.ACORN_HOST else SchoolConnect.QUERCUS_HOST
    var pageProgress by remember { mutableIntStateOf(0) }
    LaunchedEffect(job) {
        while (true) {
            pageProgress = job.web?.progress ?: 0
            delay(200)
        }
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Rounded.Lock, null, tint = palette.secondary, modifier = Modifier.size(13.dp))
        Text(job.address.ifEmpty { host }, style = Type.caption, color = palette.secondary, modifier = Modifier.weight(1f))
        if (!acorn && job.ics != null) {
            Icon(Icons.Rounded.CheckCircle, null, tint = Brand.green, modifier = Modifier.size(15.dp))
            Text(model.t("Timetable read", "课表已读到"), style = Type.captionBold, color = Brand.green)
        }
    }
    Box(Modifier.fillMaxWidth().height(2.dp)) {
        if (pageProgress in 1..99) LinearProgressIndicator({ pageProgress / 100f }, Modifier.fillMaxSize(), color = tint)
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        if (job.demo) Box(Modifier.fillMaxSize().padding(16.dp).glass(18.dp), contentAlignment = Alignment.Center) {
            Text(model.t("The school's sign-in page appears here", "这里是学校自己的登录页面"), style = Type.footnote, color = palette.secondary)
        } else AndroidView(
            factory = { job.page(host).also { (it.parent as? ViewGroup)?.removeView(it) } },
            modifier = Modifier.fillMaxSize(),
        )
        androidx.compose.animation.AnimatedVisibility(job.reading != null, enter = fadeIn(), exit = fadeOut()) {
            ReadingCard(acorn, job.reading, job.readingCount, job.downloads, tint)
        }
    }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(model.t("Sign in above. Reading starts by itself.", "在上面登录，登录好会自动开始读取"), style = Type.caption, color = palette.secondary, modifier = Modifier.padding(bottom = 6.dp))
        FilledButton(
            if (job.busy) model.t("Reading…", "读取中…") else model.t("Read now", "没自动开始？点这里读取"),
            tint, ink, Modifier.fillMaxWidth(), enabled = !job.busy,
        ) { job.read(auto = false) }
        if (!acorn) TextButton(onClick = { job.skipQuercus() }, enabled = !job.busy) { Text(model.t("Skip Quercus", "跳过 Quercus")) }
    }
}

@Composable
private fun ColumnScope.ReviewPage(job: SchoolSyncJob, tint: Color, ink: Color, disconnect: () -> Unit) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    val courses = job.courses
    val codes = job.ics?.let(SchoolConnect::courseCodes).orEmpty()
    Page {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Count(codes.size, model.t("in timetable", "课表里的课"), Modifier.weight(1f))
            Count(courses.sumOf { it.assignments?.size ?: 0 }, model.t("due dates", "作业时间"), Modifier.weight(1f))
            Count(courses.sumOf { it.files.size }, model.t("files", "课程文件"), Modifier.weight(1f))
        }
        if (codes.isNotEmpty()) Column(Modifier.fillMaxWidth().glass(22.dp).padding(16.dp)) { Chips(codes, tint, null) }
        courses.forEachIndexed { index, course ->
            Rise(index) {
                Column(Modifier.fillMaxWidth().glass(22.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(course.code, style = Type.headline, color = palette.primary, modifier = Modifier.weight(1f))
                        val count = course.assignments?.size
                        Text(
                            count?.let { model.t("$it due dates", "$it 个作业时间") } ?: model.t("Assignments unreadable", "作业没读到"),
                            style = Type.captionBold, color = if (count != null && count > 0) tint else palette.secondary,
                        )
                    }
                    FileLine(Icons.Rounded.Campaign, if (course.feedUrl != null) model.t("Announcements", "课程公告") else model.t("No announcement feed", "没有公告链接"), course.feedUrl != null, tint)
                    course.files.forEach { FileLine(Icons.Rounded.Description, it.name, true, tint) }
                }
            }
        }
        DisconnectButton(disconnect)
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (courses.isNotEmpty()) ToggleRow(model.t("Share announcements with classmates", "把课程公告分享给同课同学"), job.share, { job.share = it }, tint,
            detail = model.t("Only the posts; your name is not shown", "只分享公告内容，不显示你的名字"))
        FilledButton(model.t("Upload", "上传到 RUFREE"), tint, ink, Modifier.fillMaxWidth(), icon = Icons.Rounded.CloudUpload, enabled = !job.busy && (job.ics != null || courses.isNotEmpty())) { job.upload() }
    }
}

@Composable
private fun ColumnScope.ConfirmPage(job: SchoolSyncJob, tint: Color, ink: Color) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    Page {
        Hero(Icons.Rounded.SwapHoriz, model.t("Your school timetable differs", "学校课表和现在的不一样"), model.t("Choose for each term. If you edited it yourself (e.g. alternating weeks), keep yours: the school's version would overwrite that.", "每个学期单独选。如果你自己改过（比如隔周的实验和辅导），请保留现在的，换成学校版本会覆盖掉。"), Brand.orange)
        job.staged.filter { it.needsConfirmation }.forEach { term ->
            val use = term.versionId in job.switching
            Column(Modifier.fillMaxWidth().glass(22.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(term.termName, style = Type.headline, color = palette.primary)
                SchoolConnect.sectionChanges(term.differences).forEach { change ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(change.course, style = Type.captionBold, color = palette.secondary)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val from = change.from
                            val to = change.to
                            when {
                                from == null -> Tag(model.t("New ", "新增 ") + to, Brand.green)
                                to == null -> Tag(model.t("Gone ", "没有了 ") + from, Brand.red)
                                from == to -> Tag(from + model.t(" time or room changed", " 时间或教室变了"), Brand.orange)
                                else -> {
                                    Tag(from, palette.secondary)
                                    Icon(Icons.Rounded.ArrowForward, null, tint = palette.secondary, modifier = Modifier.size(16.dp))
                                    Tag(to, Brand.orange)
                                }
                            }
                        }
                        if (change.detail.isNotEmpty()) Text(change.detail, style = Type.caption, color = palette.secondary)
                    }
                }
                SegmentStrip(
                    listOf(Segment(false, model.t("Keep mine", "保留现在的")), Segment(true, model.t("Use school's", "换成学校版"))),
                    use,
                    { choose ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        job.switching = if (choose) job.switching + term.versionId else job.switching - term.versionId
                    },
                    tint, ink, equalWidth = true,
                )
            }
        }
    }
    FilledButton(model.t("Continue upload", "继续上传"), tint, ink, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), enabled = !job.busy) { job.applyChoices() }
}

@Composable
private fun ColumnScope.UploadPage(job: SchoolSyncJob, tint: Color, ink: Color, leave: () -> Unit, openActivity: () -> Unit, disconnect: () -> Unit) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    val done = job.step == SchoolStep.Done
    val total = job.courses.size + 1
    val finished = job.outcomes.size + if (job.timetableSent) 1 else 0
    Page {
        UploadRing(if (done) 1f else finished / total.toFloat(), done, tint)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (done) model.t("All set", "同步完成") else model.t("Uploading", "正在上传"), style = Type.title2, color = palette.primary)
            Text(
                if (done) model.t("Confirm what was found in course files in the library.", "课程文件识别出的内容，到资料库确认后才生效。")
                else model.t("You can leave; it carries on while the app is open.", "可以先去干别的，App 开着就会继续传。"),
                style = Type.footnote, color = palette.secondary, textAlign = TextAlign.Center,
            )
        }
        Column(Modifier.fillMaxWidth().glass(22.dp).padding(horizontal = 16.dp, vertical = 6.dp).animateContentSize()) {
            ProgressRow(model.t("Timetable", "课表"), null, finished = job.timetableSent, active = !job.timetableSent, failed = false, tint = tint)
            job.courses.forEachIndexed { index, course ->
                val result = job.outcomes.getOrNull(index)
                ProgressRow(
                    course.code,
                    result?.let {
                        if (!it.inTimetable) model.t("Not in your timetable, skipped", "不在课表里，已跳过") else listOfNotNull(
                            if (it.feed) model.t("Announcements", "公告已接上") else null,
                            model.t("${it.assignments} due dates", "${it.assignments} 个作业时间"),
                            if (it.files > 0) model.t("${it.files} files", "${it.files} 个文件") else null,
                            if (it.failed) model.t("some failed", "有些没传上，之后再同步一次") else null,
                        ).joinToString(" · ")
                    },
                    finished = result != null,
                    active = job.timetableSent && index == job.outcomes.size && !done,
                    failed = result?.failed == true,
                    tint = tint,
                )
            }
        }
        if (done) {
            TextButton(onClick = openActivity, modifier = Modifier.fillMaxWidth()) { Text(model.t("See what was requested and sent", "查看实际请求和上传了什么"), style = Type.footnote, color = tint) }
            DisconnectButton(disconnect)
        }
    }
    FilledButton(
        if (done) model.t("Close", "完成") else model.t("Run in the background", "放到后台"),
        if (done) tint else palette.primary.copy(alpha = 0.08f), if (done) ink else palette.primary,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    ) { leave() }
}

/** The big progress ring: it breathes while working and pops into a tick when done. */
@Composable
private fun UploadRing(part: Float, done: Boolean, tint: Color) {
    val palette = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val sweep by animateFloatAsState(part, spring(dampingRatio = 0.9f, stiffness = 70f), label = "ring")
    val color by animateColorAsState(if (done) Brand.green else tint, tween(400), label = "ringColor")
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(0f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Restart), label = "pulse")
    val pop = remember { Animatable(1f) }
    LaunchedEffect(done) {
        if (done) {
            pop.snapTo(0.7f)
            pop.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = 300f))
        }
    }
    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(200.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
            val stroke = 14.dp.toPx()
            val radius = size.minDimension / 2 - stroke * 1.5f
            if (!done && !reduce) drawCircle(color.copy(alpha = 0.18f * (1f - pulse)), radius + stroke * 1.5f * pulse)
            drawCircle(color.copy(alpha = 0.10f), radius - stroke)
            drawCircle(palette.primary.copy(alpha = 0.08f), radius, style = Stroke(stroke))
            drawArc(
                color, -90f, 360f * sweep, false,
                topLeft = Offset(center.x - radius, center.y - radius), size = Size(radius * 2, radius * 2),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        if (done) Icon(Icons.Rounded.Check, null, tint = color, modifier = Modifier.size(84.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value })
        else Text("${(sweep * 100).toInt()}%", style = Type.title2, color = palette.primary)
    }
}

/** Cards arrive one after another. */
@Composable
private fun Rise(index: Int, content: @Composable () -> Unit) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(60L * index)
        shown.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 260f))
    }
    Box(Modifier.graphicsLayer { alpha = shown.value.coerceIn(0f, 1f); translationY = (1f - shown.value) * 48f }) { content() }
}

@Composable
private fun FileLine(icon: ImageVector, text: String, found: Boolean, tint: Color) {
    val palette = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background((if (found) tint else palette.secondary).copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (found) tint else palette.secondary, modifier = Modifier.size(16.dp))
        }
        Text(text, style = Type.footnote, color = if (found) palette.primary else palette.secondary, maxLines = 2)
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(text, style = Type.footnoteBold, color = color, modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 5.dp))
}

@Composable
private fun ColumnScope.Page(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun Hero(icon: ImageVector, title: String, detail: String, tint: Color) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(68.dp).clip(RoundedCornerShape(22.dp)).background(Brush.verticalGradient(listOf(tint.copy(alpha = 0.75f), tint))), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(34.dp))
        }
        Text(title, style = Type.title2, color = palette.primary, textAlign = TextAlign.Center)
        Text(detail, style = Type.footnote, color = palette.secondary, textAlign = TextAlign.Center)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(labels: List<String>, color: Color, icon: ImageVector?) {
    val palette = LocalPalette.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEach { label ->
            Row(Modifier.clip(CircleShape).background(color.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (icon != null) Icon(icon, null, tint = color, modifier = Modifier.size(13.dp))
                Text(label, style = Type.caption, color = palette.primary)
            }
        }
    }
}

@Composable
private fun Count(number: Int, label: String, modifier: Modifier) {
    val palette = LocalPalette.current
    val shown by animateFloatAsState(number.toFloat(), spring(stiffness = 60f), label = "count")
    Column(modifier.glass(20.dp).padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${Math.round(shown)}", style = Type.title2, color = palette.primary)
        Text(label, style = Type.caption, color = palette.secondary)
    }
}

@Composable
private fun Point(icon: ImageVector, tint: Color, title: String, detail: String) {
    val palette = LocalPalette.current
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Type.subheadlineBold, color = palette.primary)
            Text(detail, style = Type.caption, color = palette.secondary)
        }
    }
}

@Composable
private fun StepTrail(labels: List<String>, current: Int, tint: Color) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { index, label ->
            val fill by animateFloatAsState(if (index <= current) 1f else 0f, spring(stiffness = 200f), label = "trail$index")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(palette.primary.copy(alpha = 0.1f))) {
                    Box(Modifier.fillMaxWidth(fill).height(4.dp).background(tint))
                }
                Text(label, style = Type.caption2, color = if (index == current) palette.primary else palette.secondary)
            }
        }
    }
}

/** Covers the school page while it is being read, saying what is happening and for how long. */
@Composable
private fun ReadingCard(acorn: Boolean, stage: ReadingStage?, course: Int, downloads: Int, tint: Color) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            seconds += 1
        }
    }
    Box(Modifier.fillMaxSize().background(palette.base.copy(alpha = 0.92f)).clickable(enabled = true) {}, contentAlignment = Alignment.Center) {
        Column(Modifier.padding(28.dp).fillMaxWidth().glass(24.dp).padding(22.dp).animateContentSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(40.dp), color = tint, strokeWidth = 4.dp)
            Text(if (acorn) model.t("Reading your timetable", "正在读取课表") else model.t("Reading your courses", "正在读取课程"), style = Type.headline, color = palette.primary)
            Text(
                when (stage) {
                    ReadingStage.Announcements -> model.t("Course $course: announcements", "第 $course 门课：公告链接")
                    ReadingStage.Files -> model.t("Course $course: syllabus files", "第 $course 门课：大纲文件")
                    ReadingStage.Assignments -> model.t("Course $course: due dates", "第 $course 门课：作业时间")
                    ReadingStage.Downloading -> model.t("Downloading file $course of $downloads", "下载课程文件 $course / $downloads")
                    ReadingStage.CourseList -> model.t("Getting the course list", "获取课程列表")
                    else -> model.t("Asking ACORN", "向 ACORN 请求课表")
                },
                style = Type.subheadline, color = palette.secondary,
            )
            Text(model.t("$seconds s · usually under a minute", "已用 $seconds 秒 · 通常不到一分钟"), style = Type.caption, color = palette.secondary)
        }
    }
}

@Composable
private fun ProgressRow(title: String, detail: String?, finished: Boolean, active: Boolean, failed: Boolean, tint: Color) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            when {
                failed -> Icon(Icons.Rounded.ErrorOutline, null, tint = Brand.orange)
                finished -> Icon(Icons.Rounded.CheckCircle, null, tint = Brand.green)
                active -> CircularProgressIndicator(Modifier.size(18.dp), color = tint, strokeWidth = 2.dp)
                else -> Icon(Icons.Rounded.RadioButtonUnchecked, null, tint = palette.secondary.copy(alpha = 0.5f))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.subheadlineBold, color = palette.primary)
            if (detail != null) Text(detail, style = Type.caption, color = palette.secondary)
        }
    }
}

@Composable
private fun DisconnectButton(onClick: () -> Unit) {
    val model = LocalModel.current
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(model.t("Disconnect and forget the school sign-in", "断开并清除学校登录"), style = Type.footnote, color = Brand.red)
    }
}

/** Every request this phone really made to the school and every upload to RUFREE, newest first. */
@Composable
private fun ActivityDialog(onDismiss: () -> Unit) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    val context = LocalContext.current
    val store = remember { SchoolSyncStore(context) }
    var entries by remember { mutableStateOf(store.activity()) }
    val format = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(palette.base)) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.t("Activity", "活动记录"), style = Type.headline, color = palette.primary, modifier = Modifier.weight(1f))
                    CloseButton(onDismiss)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        model.t(
                            "Every line is a request this phone really made. It stays on this phone and holds paths, counts and sizes, never content, file names, feed links or sign-in details. The school only receives read-only requests; uploads go to RUFREE, to your own account.",
                            "下面每一条都是这部手机真实发出的请求，只保存在本机，只记路径、数量和大小，不记内容、文件名、订阅链接和登录信息。对学校只发只读请求；上传只发给 RUFREE，传到你自己的账号。",
                        ),
                        style = Type.footnote, color = palette.secondary,
                    )
                    if (entries.isEmpty()) Text(model.t("Nothing yet. Entries appear after the first read or upload.", "还没有记录。第一次读取或上传之后会出现在这里。"), style = Type.subheadline, color = palette.secondary, modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), textAlign = TextAlign.Center)
                    entries.forEach { entry ->
                        Column(Modifier.fillMaxWidth().glass(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val site = if (entry.name == SchoolConnect.ACORN_HOST) "ACORN" else "Quercus"
                            Text(
                                if (entry.read) model.t("Read from $site (GET only)", "读取 $site（只读）") else model.t("Sent to RUFREE", "上传到 RUFREE"),
                                style = Type.subheadlineBold, color = palette.primary,
                            )
                            Text(format.format(java.util.Date(entry.at)), style = Type.caption, color = palette.secondary)
                            if (entry.read) entry.requests.forEach { (path, count) ->
                                Text(if (count > 1) "$path  × $count" else path, style = Type.caption, color = palette.secondary)
                            } else Text(
                                when (entry.name) {
                                    "timetable" -> model.t("Timetable calendar, ${entry.amount} characters", "课表日历，${entry.amount} 个字符")
                                    "feed" -> model.t("Announcement feed link, sharing ${if (entry.amount == 1) "on" else "off"}", "公告订阅链接，同课分享${if (entry.amount == 1) "开" else "关"}")
                                    "assignments" -> model.t("${entry.amount} assignment names and due times", "${entry.amount} 个作业名称和截止时间")
                                    else -> model.t("Course file, ${entry.amount} bytes", "课程文件，${entry.amount} 字节")
                                },
                                style = Type.caption, color = palette.secondary,
                            )
                        }
                    }
                    if (entries.isNotEmpty()) TextButton(onClick = { store.clearActivity(); entries = emptyList() }, modifier = Modifier.fillMaxWidth()) {
                        Text(model.t("Clear this list", "清空记录"), style = Type.footnote, color = Brand.red)
                    }
                }
            }
        }
    }
}

/**
 * Shown after "Disconnect": the school sign-in saved on this phone is removed, one line at a time so
 * it is visible that something is happening. Nothing here mentions a password: none is ever kept.
 */
@Composable
private fun CleanupOverlay(tint: Color, ink: Color, onDone: () -> Unit) {
    val model = LocalModel.current
    val palette = LocalPalette.current
    val context = LocalContext.current
    var shown by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        forgetSchool(context)
        delay(900)
        repeat(3) {
            shown = it + 1
            delay(800)
        }
    }
    val finished = shown >= 3
    Column(
        Modifier.fillMaxSize().background(palette.base).clickable(enabled = true) {}.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            if (finished) Icon(Icons.Rounded.CheckCircle, null, tint = Brand.green, modifier = Modifier.size(56.dp))
            else CircularProgressIndicator(Modifier.size(44.dp), color = tint, strokeWidth = 4.dp)
        }
        Text(
            if (finished) model.t("All cleared", "已清除完成") else model.t("Clearing…", "正在清除…"),
            style = Type.title2, color = palette.primary, modifier = Modifier.padding(top = 16.dp, bottom = 18.dp),
        )
        Column(Modifier.fillMaxWidth().glass(22.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
            listOf(
                model.t("Disconnected from the school", "已断开与学校的连接"),
                model.t("Removed the school sign-in saved on this phone", "已清除本机保存的学校登录状态"),
                model.t("Cleared cookies and sync history", "已清理 cookie 和同步记录"),
            ).forEachIndexed { index, line ->
                ProgressRow(line, null, finished = shown > index, active = shown == index, failed = false, tint = tint)
            }
        }
        if (finished) FilledButton(model.t("Done", "完成"), tint, ink, Modifier.fillMaxWidth().padding(top = 18.dp)) { onDone() }
    }
}
