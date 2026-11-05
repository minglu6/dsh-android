package dev.dsh.pocket.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.dsh.pocket.protocol.PocketError
import dev.dsh.pocket.protocol.Item
import dev.dsh.pocket.protocol.ToolStatus
import dev.dsh.pocket.protocol.get
import dev.dsh.pocket.protocol.str
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PocketSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = T.Sheet,
        containerColor = T.Surface,
        scrimColor = T.Scrim,
        tonalElevation = 0.dp,
        // Never inherit/set FLAG_SECURE — screenshots & recording stay allowed on every sheet.
        properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOff),
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 14.dp).size(40.dp, 4.dp).clip(CircleShape).background(T.Border)) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            content = content,
        )
    }
}

/**
 * Connection / pairing bottom sheet — same desktop sheet chrome as [PocketSheet]
 * (`--dsw-alias-bg-layer-1`, panel radius, mask scrim).
 */
@Composable
fun ConnSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    PocketSheet(onDismiss, content)

@Composable fun SheetTitle(t: String) = Text(t, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = T.Ink, modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
@Composable fun ConnSheetTitle(t: String) = SheetTitle(t)
@Composable fun SectionLabel(t: String) = Text(t, fontSize = 13.sp, color = T.Text3, modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 6.dp))
@Composable fun ConnSectionLabel(t: String) = SectionLabel(t)

@Composable
fun ConnOptionRow(
    title: String,
    desc: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit = {},
) = OptionRow(title = title, desc = desc, icon = icon, enabled = enabled, onClick = onClick)

@Composable
fun OptionRow(title: String, desc: String? = null, icon: ImageVector? = null, selected: Boolean = false, enabled: Boolean = true, trailing: String? = null, code: String? = null, onClick: () -> Unit = {}) {
    // Disabled = 0.45 via *color* alpha — not Modifier.alpha. Modifier.alpha creates a graphics layer
    // that some OEM GPUs (e.g. ColorOS without GMS) fail to composite, leaving an empty-looking sheet.
    val a = if (enabled) 1f else 0.45f
    Row(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(T.R12).background(if (selected) T.Fill2 else Color.Transparent)
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { Icon(it, null, tint = T.Ink.copy(alpha = a), modifier = Modifier.size(18.dp)); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 16.sp, color = T.Ink.copy(alpha = a))
                code?.let { Spacer(Modifier.width(10.dp)); Text(it, style = T.Mono.copy(color = T.Caption.copy(alpha = a))) }
                Spacer(Modifier.weight(1f))
                trailing?.let { Text(it, fontSize = 13.sp, color = T.Text3.copy(alpha = a), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            desc?.let { Text(it, fontSize = 13.sp, color = T.Text3.copy(alpha = a), lineHeight = 19.sp, modifier = Modifier.padding(top = 2.dp)) }
        }
        if (selected) { Spacer(Modifier.width(10.dp)); Icon(D.check, null, tint = T.Ink.copy(alpha = a), modifier = Modifier.size(18.dp)) }
    }
}

@Composable
fun ToolSheet(t: Item.Tool, onDismiss: () -> Unit) {
    val clip = LocalClipboardManager.current
    PocketSheet(onDismiss) {
        Row(Modifier.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(10.dp))
            val (label, color) = when (t.status) { ToolStatus.Preparing -> "准备中" to T.Accent; ToolStatus.Ok -> "成功" to T.Ok; ToolStatus.Error -> "失败" to T.Err; ToolStatus.AwaitingApproval -> "等待审批" to T.WarnText; ToolStatus.Running -> "运行中" to T.Accent }
            Text(label, fontSize = 12.sp, color = color, modifier = Modifier.clip(T.R4).background(color.copy(alpha = 0.1f)).padding(horizontal = 6.dp, vertical = 2.dp))
            if (t.startedAt != null && t.endedAt != null) { Spacer(Modifier.width(8.dp)); Text("${"%.1f".format((t.endedAt!! - t.startedAt!!) / 1000.0)}s", fontSize = 12.sp, color = T.Text3) }
        }
        SectionLabel("参数")
        CodeBox(prettyJson(t.arguments).ifBlank { "{}" })
        SectionLabel("结果")
        CodeBox(t.error?.let { e -> listOfNotNull(e, t.result).joinToString("\n") } ?: t.result ?: "—", maxLines = 40)
        Row(Modifier.padding(horizontal = 22.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({ clip.setText(AnnotatedString(t.result.orEmpty())) }, Modifier.weight(1f).height(48.dp), shape = T.R12, border = BorderStroke(1.dp, T.Border),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = T.Ink), enabled = t.result != null) { Text("复制结果") }
            OutlinedButton({ clip.setText(AnnotatedString(t.arguments)) }, Modifier.weight(1f).height(48.dp), shape = T.R12, border = BorderStroke(1.dp, T.Border),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = T.Ink)) { Text("复制参数") }
        }
    }
}

@Composable
private fun CodeBox(s: String, maxLines: Int = 20) {
    SelectableOutput {
        Text(
            s.breakAnywhere(),
            style = T.Mono.copy(lineHeight = 20.sp),
            softWrap = true,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 22.dp).fillMaxWidth().clip(T.R12).background(T.Fill2).padding(14.dp),
        )
    }
}



@Composable
fun PresetSheet(cur: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val roster by Pocket.presetRoster.collectAsState()
    val active by Pocket.active.collectAsState()
    val status by Pocket.status.collectAsState()
    val online = status[active] == Dot.Online
    val avail = roster.filter { Pocket.prefs.showCodeWorkView || it["id"].str() !in setOf("minimal", "ptc") || it["id"].str() == cur }
    PocketSheet(onDismiss) {
        SheetTitle("Agent 预设")
        if (avail.isEmpty()) Text("主机未提供预设目录", color = T.Text3, modifier = Modifier.padding(22.dp))
        avail.forEach { preset ->
            val id = preset["id"].str() ?: return@forEach
            OptionRow(presetName(preset), presetDescription(preset), selected = cur == id, enabled = online) { onPick(id); onDismiss() }
        }
    }
}

@Composable
internal fun WorkspacePicker(cur: String?, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    val workspaces by Pocket.workspaces.collectAsState()
    val ops by Pocket.ops.collectAsState()
    val active by Pocket.active.collectAsState()
    val status by Pocket.status.collectAsState()
    val online = status[active] == Dot.Online
    val canAdd = "workspace.create" in ops
    val current = workspaces.firstOrNull { it.path == cur }
    var expanded by remember(active) { mutableStateOf(false) }
    var adding by remember(active) { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.testTag("workspacePicker").heightIn(min = 48.dp).clip(T.R8)
                .background(if (expanded) T.Fill2 else Color.Transparent)
                .clickable(role = Role.Button, enabled = workspaces.isNotEmpty() || canAdd && online) {
                    if (workspaces.isEmpty()) adding = true else expanded = !expanded
                }.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(D.folderOpen, null, Modifier.size(16.dp), tint = T.Ink)
            Text(cur?.let { workspaceDisplayTitle(current?.title, it) } ?: navText("选择工作区", "Choose workspace"),
                Modifier.weight(1f, fill = false), fontSize = 14.sp, color = T.Ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(D.chevronDown, null, Modifier.size(12.dp), tint = T.Caption)
        }
        if (expanded && workspaces.isNotEmpty()) HeaderPopup(280, 360, { expanded = false }) {
            Column(Modifier.padding(4.dp).testTag("workspacePickerMenu")) {
                LazyColumn(Modifier.weight(1f, fill = false).testTag("workspacePickerList")) {
                    items(workspaces, key = { it.workspaceId }) { workspace ->
                        WorkspacePickerRow(
                            workspaceDisplayTitle(workspace.title, workspace.path), D.folderClose,
                            Modifier.testTag("workspacePick:${workspace.workspaceId}"),
                            selected = workspace.workspaceId == current?.workspaceId,
                        ) {
                            onPick(workspace.path)
                            expanded = false
                        }
                    }
                }
                if (canAdd) {
                    HorizontalDivider(Modifier.padding(vertical = 3.dp), thickness = .5.dp, color = T.Border)
                    WorkspacePickerRow(L.addWorkspaceEllipsis(), D.plus, enabled = online) {
                        expanded = false
                        adding = true
                    }
                }
            }
        }
    }
    if (adding) WorkspaceDirectorySheet(
        onCreated = { onPick(it.path) },
        onDismiss = { adding = false },
    )
}

@Composable
private fun WorkspacePickerRow(
    title: String, icon: ImageVector, modifier: Modifier = Modifier,
    selected: Boolean? = null, enabled: Boolean = true, onClick: () -> Unit,
) {
    val color = T.Ink.copy(alpha = if (enabled) 1f else .45f)
    Row(
        modifier.fillMaxWidth().clip(T.R8)
            .then(if (selected != null) Modifier.selectable(selected, role = Role.RadioButton, enabled = enabled, onClick = onClick)
                else Modifier.clickable(role = Role.Button, enabled = enabled, onClick = onClick))
            .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = color)
        Text(title, Modifier.weight(1f), fontSize = 14.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (selected == true) Icon(D.check, null, Modifier.size(16.dp), tint = color)
    }
}


@Composable
fun MoreSheet(chat: ChatState?, onDismiss: () -> Unit, onFeedback: () -> Unit, onExport: () -> Unit) {
    val active by Pocket.active.collectAsState()
    val status by Pocket.status.collectAsState()
    val ops by Pocket.ops.collectAsState()
    val online = status[active] == Dot.Online
    val export = "session.export" in ops
    val inChat = chat != null
    PocketSheet(onDismiss) {
        // Official dsh Session Header ⋯ (dsh-session-log-export HeaderAction): download always listed;
        // feedback when that path is available. Need a session → disable (never hide into an empty sheet).
        OptionRow("下载 Session 日志", icon = D.download, enabled = online && export && inChat) { onExport(); onDismiss() }
        if ("sessionFeedback.record" in ops) OptionRow("反馈", icon = D.paperPlane, enabled = online && inChat) { onFeedback() }
    }
}

@Composable
fun GoalBar(chat: ChatState, onEdit: () -> Unit) {
    val goal = chat.goal ?: return
    if (goal["phase"].str() == "complete") return
    val activation by Pocket.goalActivation.collectAsState()
    val active by Pocket.active.collectAsState()
    val status by Pocket.status.collectAsState()
    val online = status[active] == Dot.Online
    LaunchedEffect(chat.sessionId, goal["revision"], chat.running, online) {
        if (!online) return@LaunchedEffect
        try { Pocket.getGoal(chat.sessionId) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Pocket.errors.tryEmit(e.message ?: "目标状态读取失败") }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onEdit).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(D.goal, null, tint = T.Text3, modifier = Modifier.size(16.dp))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(goalPhaseLabel(goal["phase"].str(), activation), color = T.Text3, fontSize = 12.sp)
            Text(goal["objective"].str().orEmpty(), color = T.Text2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(D.chevronRight, "编辑目标", tint = T.Text3, modifier = Modifier.size(16.dp))
    }
}

private fun goalPhaseLabel(phase: String?, activation: String?): String = when (phase) {
    "active" -> if (activation == "disarmed") "已暂停的目标" else "进行中的目标"
    "paused" -> "已暂停的目标"
    "blocked" -> "受阻的目标"
    "complete" -> "已完成的目标"
    else -> "目标状态未知"
}

@Composable
fun GoalSheet(onDismiss: () -> Unit) {
    val chat by Pocket.chat.collectAsState()
    val activation by Pocket.goalActivation.collectAsState()
    val active by Pocket.active.collectAsState()
    val status by Pocket.status.collectAsState()
    val online = status[active] == Dot.Online
    val goal = chat?.goal
    var text by remember(goal?.get("id")) { mutableStateOf(goal?.get("objective").str().orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun mutate(action: String) {
        val st = chat ?: return
        val current = goal ?: return
        if (busy || !online) return
        val ref = buildJsonObject {
            current["id"]?.let { put("id", it) }
            current["revision"]?.let { put("revision", it) }
        }
        busy = true; error = null
        scope.launch {
            try {
                Pocket.mutateGoal(st.sessionId, action, ref, if (action == "edit") text.trim() else null)
                onDismiss()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "目标修改失败" }
            finally { busy = false }
        }
    }
    PocketSheet({ if (!busy) onDismiss() }) {
        SheetTitle("目标")
        goal?.let {
            SectionLabel(goalPhaseLabel(it["phase"].str(), activation))
            it["blockedReason"]["message"].str()?.let { reason -> Text(reason, color = T.WarnText, modifier = Modifier.padding(horizontal = 22.dp)) }
        }
        OutlinedTextField(text, { text = it }, enabled = !busy, placeholder = { Text("长期任务目标") }, shape = T.R12,
            modifier = Modifier.padding(horizontal = 22.dp).fillMaxWidth(), minLines = 3)
        error?.let { Text(it, color = T.Err, modifier = Modifier.padding(22.dp)) }
        if (goal != null) {
            val phase = goal["phase"].str()
            if (phase == "active" && activation == "armed") OptionRow("暂停目标", enabled = online && !busy) { mutate("pause") }
            if (phase == "paused" || (phase == "active" && activation == "disarmed")) OptionRow("恢复目标", enabled = online && !busy) { mutate("resume") }
            OptionRow("清除目标", icon = D.trash, enabled = online && !busy) { mutate("clear") }
        }
        Button({
            if (goal != null) mutate("edit")
            else {
                val id = chat?.sessionId ?: return@Button
                busy = true; error = null
                scope.launch {
                    try {
                        val command = Pocket.commandCatalog(id).firstOrNull { builtinCommandName(it["definitionId"].str()) == "goal" }
                            ?: throw IllegalStateException("主机没有提供目标指令")
                        Pocket.executeCommand("/${command["name"].str()} ${text.trim()}") { success ->
                            busy = false
                            if (success) onDismiss() else error = "目标创建失败，内容已保留"
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { busy = false; error = e.message }
                }
            }
        }, Modifier.padding(22.dp).fillMaxWidth().heightIn(min = 48.dp), enabled = online && !busy && text.isNotBlank() && chat != null,
            shape = T.R12, colors = PrimaryColors()) { Text(if (busy) "提交中…" else if (goal == null) "设置目标" else "保存目标") }
    }
}

@Composable
fun FeedbackSheet(onDismiss: () -> Unit) {
    FeedbackDialog(onDismiss) { category, note, complete ->
        Pocket.recordSessionFeedback(category, note, complete)
    }
}



/** Desktop TodoPanel: one dock card, with details expanding in place above the composer. */
@Composable
internal fun TodoPanel(sessionKey: String, todos: List<dev.dsh.pocket.protocol.TodoItem>) {
    var expanded by rememberSaveable(sessionKey) { mutableStateOf(false) }
    if (todos.isEmpty()) return
    val language = Pocket.prefs.language
    val progress = remember(todos, language) { todoProgressLabel(todos, language) }
    val action = if (expanded) navText("收起任务", "Collapse tasks") else navText("展开任务", "Expand tasks")
    Column(
        Modifier.padding(horizontal = 22.dp, vertical = 4.dp).fillMaxWidth().testTag("todoPanel")
            .shadow(2.dp, T.R16).clip(T.R16).background(ThemeState.colors.Specificmenu)
            .border(0.5.dp, ThemeState.colors.BorderL1, T.R16).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().testTag("todoHeader").semantics {
                stateDescription = if (expanded) navText("已展开", "Expanded") else navText("已收起", "Collapsed")
            }.clickable(role = Role.Button, onClickLabel = action) { expanded = !expanded }
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(D.checklist, null, tint = T.Text3, modifier = Modifier.size(14.dp))
            Text(navText("任务", "To-dos"), color = T.Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(progress, color = T.Text3, fontSize = 13.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
            // Rotating the official down-chevron 180° gives its exact up-chevron geometry.
            Icon(D.chevronDown, action, tint = T.Text3, modifier = Modifier.size(14.dp).rotate(if (expanded) 0f else 180f))
        }
        if (expanded) {
            SelectableOutput {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 180.dp).testTag("todoItems").verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    todos.forEach { item ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TodoStatusIndicator(item.status)
                            Text(item.content, fontSize = 13.sp, lineHeight = 20.sp, color = T.Text2,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TodoStatusIndicator(status: String) {
    val label = todoStatusLabel(status, Pocket.prefs.language)
    Box(Modifier.size(16.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        if (status == "in_progress") {
            SidebarActivityIndicator(SidebarActivity.Running, Modifier.size(14.dp).clearAndSetSemantics {})
        } else {
            val color = if (status == "completed") T.Ok else ThemeState.colors.StateIdlePrimary
            Canvas(Modifier.size(10.dp)) { drawCircle(color, radius = size.minDimension * 0.3f) }
        }
    }
}





/** The shared desktop command source: both the + launcher and slash typing use this menu. */
@Composable
fun CommandPopupSheet(
    onDismiss: () -> Unit,
    onFile: () -> Unit,
    onGoal: () -> Unit,
    onPlan: () -> Unit,
    onFeedback: () -> Unit,
    onCompact: () -> Unit,
    onPerm: () -> Unit,
    onModel: () -> Unit,
    onExport: () -> Unit,
    initialQuery: String = "",
    leading: Boolean = true,
    consumeSlash: Boolean = true,
) {
    val chat by Pocket.chat.collectAsState()
    val active by Pocket.active.collectAsState()
    val status by Pocket.status.collectAsState()
    val ops by Pocket.ops.collectAsState()
    val sessions by Pocket.sessions.collectAsState()
    val subagent = sessions.firstOrNull { it.sessionId == chat?.sessionId }?.origin == "subagent"
    val online = status[active] == Dot.Online
    val sessionReady = chat?.loaded == true
    var query by remember(active, chat?.sessionId) { mutableStateOf(initialQuery) }
    var commands by remember(active, chat?.sessionId) { mutableStateOf<List<JsonObject>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(active, chat?.sessionId, sessionReady, attempt, online, ops, subagent) {
        if (!online || !sessionReady) { loading = online && !sessionReady; return@LaunchedEffect }
        loading = true; error = null
        try {
            val id = chat?.sessionId
            commands = if (id == null || subagent || "commands.list" !in ops) emptyList() else Pocket.commandCatalog(id)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "无法加载指令" }
        finally { loading = false }
    }
    val candidates = buildList {
        addAll(commands)
        if (sessionReady && "attachments.upload" in ops) add(buildJsonObject { put("name", "file"); put("client", "file") })
        if (sessionReady && !subagent && "models.catalog" in ops) add(buildJsonObject { put("name", "model"); put("client", "model") })
    }
    val collision = candidates.groupingBy { it["name"].str() }.eachCount().entries.firstOrNull { it.value > 1 }?.key
    val rows = if (collision == null) commandMenuRows(candidates, query, leading) else emptyList()
    fun consume() { if (consumeSlash) Pocket.consumeComposerSlash() }
    PocketSheet(onDismiss) {
        OutlinedTextField(query, { query = it }, placeholder = { Text(commandMenuText("搜索…", "Search…")) }, singleLine = true,
            modifier = Modifier.padding(horizontal = 22.dp).fillMaxWidth())
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = T.Err, modifier = Modifier.padding(22.dp)); TextButton({ attempt++ }, enabled = online) { Text("重试") } }
        collision?.let { Text("Command contribution /$it collides with a host command", color = T.Err, modifier = Modifier.padding(22.dp)) }
        if (!loading && error == null && rows.isEmpty()) Text(L.noOptions(), color = T.Text3, modifier = Modifier.padding(22.dp))
        if (query.isNotEmpty() && rows.isNotEmpty()) SectionLabel(L.sectionCommands())
        var lastSection: String? = null
        rows.forEach { command ->
            val name = command["name"].str() ?: return@forEach
            val builtin = builtinCommandName(command["definitionId"].str())
            val client = command["client"].str()
            if (query.isEmpty()) {
                val section = if (name in commandAddNames) L.sectionAdd() else L.sectionCommands()
                if (section != lastSection) SectionLabel(section)
                lastSection = section
            }
            val label = commandMenuLabel(command)
            val icon = when (client ?: builtin) {
                "file" -> D.paperclip
                "model" -> D.data
                "goal" -> D.goal
                "plan" -> D.plan
                "feedback" -> D.paperPlane
                "compact" -> D.compact
                "permission" -> D.permission("danger-full-access")
                "export" -> D.download
                else -> null
            }
            val available = when (client ?: builtin) {
                "file" -> "attachments.upload" in ops
                "model" -> "models.catalog" in ops
                "feedback" -> "sessionFeedback.record" in ops
                "export" -> "session.export" in ops
                "permission" -> "permissions.catalog" in ops
                else -> "commands.execute" in ops
            }
            OptionRow(label ?: name, commandMenuDescription(command), icon,
                code = name.takeIf { label != null && !label.equals(name, ignoreCase = true) },
                enabled = online && sessionReady && available) {
                when (client ?: builtin) {
                    "file" -> { consume(); onDismiss(); onFile() }
                    "model" -> { consume(); onModel() }
                    "goal" -> { consume(); onGoal() }
                    "plan" -> { consume(); if (name == "plan") onPlan() else Pocket.executeCommand("/$name"); onDismiss() }
                    "feedback" -> { consume(); onFeedback() }
                    "compact" -> { consume(); if (name == "compact") onCompact() else Pocket.executeCommand("/$name"); onDismiss() }
                    "permission" -> { consume(); onPerm() }
                    "export" -> { consume(); onExport(); onDismiss() }
                    else -> {
                        if (command["input"] is JsonObject) Pocket.insertComposer("/$name")
                        else { consume(); Pocket.executeCommand("/$name") }
                        onDismiss()
                    }
                }
            }
        }
    }
}

private val commandAddNames = listOf("file", "goal", "plan", "feedback")
private val commandOrderedNames = commandAddNames + listOf("compact", "permission", "model", "export")
private fun commandMenuText(zh: String, en: String) = if (Pocket.prefs.language == AppLanguage.En) en else zh

internal fun commandMenuLabel(command: JsonObject): String? = when (command["client"].str() ?: builtinCommandName(command["definitionId"].str())) {
    "file" -> L.file()
    "model" -> commandMenuText("模型", "Model")
    "goal" -> commandMenuText("目标", "Goal")
    "plan" -> commandMenuText("计划", "Plan")
    "feedback" -> commandMenuText("反馈", "Feedback")
    "compact" -> commandMenuText("压缩", "Compact")
    "permission" -> commandMenuText("权限", "Permission")
    "export" -> commandMenuText("下载日志", "Export")
    else -> null
}

private fun commandMenuDescription(command: JsonObject): String? = when (command["client"].str() ?: builtinCommandName(command["definitionId"].str())) {
    "model" -> commandMenuText("选择本会话使用的模型", "Select the model for this conversation")
    "goal" -> commandMenuText("设置或查看长期任务目标", "Set or view the goal for a long-running task")
    "plan" -> commandMenuText("进入或退出计划模式", "Enter or leave plan mode")
    "feedback" -> commandMenuText("发送关于当前会话的反馈", "Record feedback about this session")
    "compact" -> commandMenuText("压缩以上对话内容", "Compact older conversation history")
    "permission" -> commandMenuText("切换权限预设（沙箱模式与审批策略）", "Switch the permission preset (sandbox mode + approval policy)")
    "export" -> commandMenuText("将当前会话内容导出为 ZIP", "Download this Session log as a ZIP archive")
    else -> command["description"].str()
}

/** ui-commands sectionRows + ui-primitives rankByName; names, not builtin identities, set section order. */
internal fun commandMenuRows(commands: List<JsonObject>, query: String, leading: Boolean): List<JsonObject> {
    val visible = commands.filter { leading || it["input"]["hint"].str() == null }
    if (query.isEmpty()) {
        val byName = visible.associateBy { it["name"].str() }
        return commandOrderedNames.mapNotNull(byName::get) + visible.filter { it["name"].str() !in commandOrderedNames }
    }
    val lowerQuery = query.lowercase(java.util.Locale.ROOT)
    data class Match(val row: JsonObject, val index: Int, val prefix: Boolean, val score: Int)
    return visible.mapIndexedNotNull { index, row ->
        var best: Int? = null
        var prefix = false
        for (key in listOfNotNull(row["name"].str(), commandMenuLabel(row))) {
            val name = key.lowercase(java.util.Locale.ROOT)
            val score = commandAlignmentScore(name, lowerQuery) ?: continue
            prefix = prefix || name.startsWith(lowerQuery)
            best = best?.let { maxOf(it, score) } ?: score
        }
        best?.let { Match(row, index, prefix, it) }
    }.sortedWith(compareByDescending<Match> { it.prefix }.thenByDescending { it.score }.thenBy { it.index }).map { it.row }
}

private fun commandAlignmentScore(name: String, query: String): Int? {
    if (query.length > name.length) return null
    val none = Int.MIN_VALUE
    fun boundary(index: Int) = if (index == 0 || name[index - 1] == '-' || name[index - 1] == '_') 8 else 0
    var previous = IntArray(name.length) { index -> if (name[index] == query[0]) 1 + boundary(index) - index else none }
    var current = IntArray(name.length)
    for (queryIndex in 1 until query.length) {
        current.fill(none)
        var left = none
        var leftLeft = none
        var bestGapped = none
        for (index in name.indices) {
            val prior = previous[index]
            if (leftLeft != none) bestGapped = maxOf(bestGapped, leftLeft + index - 2)
            if (name[index] == query[queryIndex]) {
                val bonus = 1 + boundary(index)
                var score = if (left == none) none else left + bonus + 4
                if (bestGapped != none) score = maxOf(score, bestGapped + bonus + 1 - index)
                current[index] = score
            }
            leftLeft = left
            left = prior
        }
        val swap = previous
        previous = current
        current = swap
    }
    return previous.maxOrNull()?.takeIf { it != none }
}

internal fun builtinCommandName(definitionId: String?): String? = when (definitionId) {
    "@deepseek-ai/dsh-command-goal" -> "goal"
    "@deepseek-ai/dsh-plan-mode" -> "plan"
    "@deepseek-ai/dsh-command-feedback" -> "feedback"
    "@deepseek-ai/dsh-command-compact" -> "compact"
    "@deepseek-ai/dsh-permission-presets" -> "permission"
    "@deepseek-ai/dsh-session-log-export" -> "export"
    else -> null
}

/** Shared session/message feedback form, matching the desktop feedback dialog. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedbackDialog(onDismiss: () -> Unit, onSubmit: (category: String?, note: String, complete: (Result<Unit>) -> Unit) -> Unit) {
    val active by Pocket.active.collectAsState()
    val status by Pocket.status.collectAsState()
    val online = status[active] == Dot.Online
    var category by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var accepting by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var failureSequence by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val dismiss = {
        accepting = false
        onDismiss()
    }
    DisposableEffect(Unit) {
        onDispose { accepting = false }
    }
    LaunchedEffect(failure, failureSequence) {
        if (failure != null) {
            delay(6000)
            failure = null
        }
    }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOff),
    ) {
        Column(Modifier.widthIn(max = 488.dp).fillMaxWidth().padding(16.dp)) {
            Surface(modifier = Modifier.weight(1f, fill = false), shape = T.R20, color = T.Surface) {
                Column(
                    Modifier.testTag("feedbackDialog").verticalScroll(rememberScrollState()).padding(20.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(L.submitFeedback(), color = T.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(dismiss, Modifier.testTag("feedbackClose")) {
                            Icon(D.close, L.feedbackClose(), tint = T.Text2, modifier = Modifier.size(16.dp))
                        }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().semantics { contentDescription = L.feedbackCategory() },
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        L.feedbackCategories().forEach { (id, label) ->
                            val selected = category == id
                            // The visible chip is compact; its transparent touch area stays 48dp high.
                            Box(
                                Modifier.heightIn(min = 48.dp)
                                    .testTag("feedbackCategory:$id")
                                    .toggleable(selected, enabled = !busy, role = Role.Checkbox) {
                                        category = if (selected) null else id
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    color = (if (selected) T.OnPrimary else T.Ink).copy(alpha = if (busy) 0.4f else 1f),
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    modifier = Modifier.clip(T.R8)
                                        .background(if (selected) T.PrimaryButton.copy(alpha = if (busy) 0.4f else 1f) else Color.Transparent)
                                        .border(0.5.dp, if (selected) T.PrimaryButton else T.BorderStrong, T.R8)
                                        .padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    OutlinedTextField(
                        note, { note = it },
                        readOnly = busy,
                        placeholder = { Text(L.feedbackHint(), fontSize = 14.sp, lineHeight = 22.sp) },
                        shape = T.R12,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)
                            .testTag("feedbackDetail")
                            .semantics { contentDescription = L.feedbackDetail() },
                        minLines = 3,
                        maxLines = 10,
                        textStyle = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = T.Ink,
                            unfocusedTextColor = T.Ink,
                            focusedBorderColor = T.Border,
                            unfocusedBorderColor = T.BorderStrong,
                            focusedPlaceholderColor = T.Caption,
                            unfocusedPlaceholderColor = T.Caption,
                            cursorColor = T.Ink,
                        ),
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(
                        {
                            if (online && !busy && accepting) {
                                busy = true
                                failure = null
                                onSubmit(category, note.trim()) { result ->
                                    scope.launch {
                                        // A closed/disposed form must not dismiss a subsequently opened one.
                                        if (!accepting || !busy) return@launch
                                        busy = false
                                        if (result.isSuccess) dismiss()
                                        else {
                                            failureSequence++
                                            failure = L.feedbackFailure((result.exceptionOrNull() as? PocketError)?.code)
                                        }
                                    }
                                }
                            }
                        },
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("feedbackSubmit"),
                        enabled = online && !busy,
                        shape = T.R12,
                        colors = PrimaryColors(),
                    ) { Text(if (busy) L.feedbackSubmitting() else L.feedbackSubmit()) }
                }
            }
            failure?.let { message ->
                // Keep the warning in this window, below the form so retry remains reachable.
                Snackbar(
                    modifier = Modifier.padding(top = 8.dp)
                        .testTag("feedbackFailure")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    containerColor = T.Surface2,
                    contentColor = T.Ink,
                    shape = T.R12,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(D.warning, null, tint = T.Text2, modifier = Modifier.size(20.dp))
                        Text(message)
                    }
                }
            }
        }
    }
}

/** Black primary button; label/progress always white (also under OEM force-dark). */
@Composable
fun PrimaryColors() = ButtonDefaults.buttonColors(containerColor = T.PrimaryButton, contentColor = T.OnPrimary, disabledContainerColor = T.Caption, disabledContentColor = T.OnPrimary)
