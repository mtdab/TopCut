package com.topcut.editor

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.topcut.editor.project.Project
import com.topcut.editor.account.AccountProfile
import com.topcut.editor.account.AccountProvider
import com.topcut.editor.effects.EffectSettings

enum class NativeDestination { HOME, PROJECTS, MEDIA, SETTINGS, EDITOR }
data class ImportedMedia(val uri: String, val name: String, val mimeType: String, val size: Long, val durationMs: Long)

private val Ink = Color(0xFF17243A)
private val Muted = Color(0xFF697894)
private val Blue = Color(0xFF2F66E8)
private val Canvas = Color(0xFFF3F7FF)

@Composable
fun TopCutNativeApp(
    projects: List<Project>, mediaItems: List<ImportedMedia>,
    currentAccount: AccountProfile, accounts: List<AccountProfile>, destination: NativeDestination,
    editorView: View, onNavigate: (NativeDestination) -> Unit,
    onCreateProject: (String) -> Unit, onOpenProject: (Project) -> Unit,
    onRenameProject: (Project, String) -> Unit, onDuplicateProject: (Project) -> Unit,
    onDeleteProject: (Project) -> Unit, onImportMedia: () -> Unit,
    onCreateGuestWorkspace: (String) -> Unit, onSwitchAccount: (String) -> Unit,
    onGoogleSignInRequest: () -> Unit,
    onClearCache: () -> Boolean, onCloseEditor: () -> Unit,
    editorProject: Project?, previewView: View,
    previewPositionMs: Long, previewDurationMs: Long,
    exportProgress: Int, exportStatus: String,
    onSaveEditorProject: (Project) -> Boolean,
    onPreviewTimeline: (Project) -> Boolean,
    onTogglePreview: (Boolean) -> Unit,
    onSeekPreview: (Long) -> Unit,
    onLoadClipEffect: (String) -> EffectSettings,
    onSaveClipEffect: (String, EffectSettings) -> Boolean,
    onApplyPreviewEffect: (EffectSettings) -> Unit,
    onExportProject: (Project, Int, Int, Int) -> Unit
) {
    var createDialog by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        // Keep WebView attached behind native screens so its local page can finish loading.
        AndroidView(factory = { editorView }, modifier = Modifier.fillMaxSize())
        if (destination == NativeDestination.EDITOR) {
            BackHandler { onCloseEditor() }
            val activeProject = editorProject
            if (activeProject != null) {
                NativeEditorScreen(
                    project = activeProject, mediaItems = mediaItems, previewView = previewView,
                    previewPositionMs = previewPositionMs, previewDurationMs = previewDurationMs,
                    exportProgress = exportProgress, exportStatus = exportStatus,
                    onBack = onCloseEditor, onImportMedia = onImportMedia,
                    onSaveProject = onSaveEditorProject, onPreviewTimeline = onPreviewTimeline,
                    onTogglePlayback = onTogglePreview, onSeek = onSeekPreview,
                    onLoadEffect = onLoadClipEffect, onSaveEffect = onSaveClipEffect,
                    onApplyEffect = onApplyPreviewEffect, onExport = onExportProject
                )
            } else {
                Box(Modifier.fillMaxSize().background(Color(0xFF101116)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Blue)
                }
            }
        } else {
            BackHandler(enabled = destination != NativeDestination.HOME) {
                onNavigate(NativeDestination.HOME)
            }
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = Canvas,
                bottomBar = {
                    NavigationBar(containerColor = Color.White) {
                        listOf(
                            Triple(NativeDestination.HOME, "⌂", "Home"),
                            Triple(NativeDestination.PROJECTS, "▤", "Projects"),
                            Triple(NativeDestination.MEDIA, "▧", "Media"),
                            Triple(NativeDestination.SETTINGS, "⚙", "Settings")
                        ).forEach { (page, symbol, label) ->
                            NavigationBarItem(
                                selected = destination == page,
                                onClick = { onNavigate(page) },
                                icon = { Text(symbol, fontSize = 18.sp) },
                                label = { Text(label, fontSize = 10.sp) }
                            )
                        }
                    }
                }
            ) { inset ->
                when (destination) {
                    NativeDestination.HOME -> HomeScreen(
                        Modifier.padding(inset), projects, mediaItems.size,
                        { createDialog = true }, onImportMedia, onOpenProject,
                        { onNavigate(NativeDestination.PROJECTS) },
                        { onNavigate(NativeDestination.MEDIA) }
                    )
                    NativeDestination.PROJECTS -> ProjectsScreen(
                        Modifier.padding(inset), projects, onOpenProject, onRenameProject,
                        onDuplicateProject, onDeleteProject, { createDialog = true }
                    )
                    NativeDestination.MEDIA -> MediaScreen(Modifier.padding(inset), mediaItems, onImportMedia)
                    NativeDestination.SETTINGS -> SettingsScreen(
                        Modifier.padding(inset), currentAccount, accounts,
                        onSwitchAccount, onCreateGuestWorkspace, onGoogleSignInRequest,
                        onClearCache
                    )
                    NativeDestination.EDITOR -> Unit
                }
            }
        }
    }
    if (createDialog) {
        var name by remember { mutableStateOf("Untitled Project") }
        AlertDialog(
            onDismissRequest = { createDialog = false },
            title = { Text("New Project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Give your project a name to get started.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(name, { name = it.take(80) }, label = { Text("Project name") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    createDialog = false
                    onCreateProject(name.trim().ifBlank { "Untitled Project" })
                }) { Text("Create", color = Blue) }
            },
            dismissButton = { TextButton(onClick = { createDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun HomeScreen(
    modifier: Modifier, projects: List<Project>, mediaCount: Int,
    onNew: () -> Unit, onImport: () -> Unit, onOpen: (Project) -> Unit,
    onAllProjects: () -> Unit, onAllMedia: () -> Unit
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("TOPCUT", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Black)
                Text("CREATIVE WORKSPACE", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
            }
            Surface(color = Color.White, shape = RoundedCornerShape(20.dp)) {
                Text("FREE EDITOR", Modifier.padding(horizontal = 11.dp, vertical = 8.dp), color = Blue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF3473F1), Color(0xFF244FC0))), RoundedCornerShape(23.dp)).padding(22.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("YOUR CREATIVE WORKSPACE", color = Color.White.copy(alpha = .82f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text("MAKE SOMETHING\nGREAT.", color = Color.White, fontSize = 37.sp, lineHeight = 39.sp, fontWeight = FontWeight.Black)
                Text("Everything starts here.", color = Color.White.copy(alpha = .9f), fontSize = 12.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            ActionTile(Modifier.weight(1f), "＋", "New Project", "Start editing", true, onNew)
            ActionTile(Modifier.weight(1f), "↗", "Import Media", "Photos, videos & audio", false, onImport)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent Projects", Modifier.weight(1f), color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = onAllProjects) { Text("SEE ALL", color = Blue, fontSize = 10.sp) }
        }
        if (projects.isEmpty()) EmptyCard("▤", "No projects yet", "Create a project and it will appear here.")
        else projects.sortedByDescending { it.updatedAt }.take(3).forEach { ProjectRow(it, { onOpen(it) }, {}, {}, {}, false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Media Library", Modifier.weight(1f), color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = onAllMedia) { Text("$mediaCount FILES", color = Muted, fontSize = 10.sp) }
        }
        if (mediaCount == 0) EmptyCard("▧", "No media imported", "Import photos, videos or audio to start a project.")
        else Surface(color = Color.White, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Text("$mediaCount media file(s) stored on this device", Modifier.padding(16.dp), color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ActionTile(modifier: Modifier, symbol: String, title: String, subtitle: String, primary: Boolean, onClick: () -> Unit) {
    val fg = if (primary) Color.White else Ink
    Surface(modifier.height(126.dp).clickable(onClick = onClick), color = if (primary) Blue else Color.White, shape = RoundedCornerShape(17.dp), shadowElevation = 2.dp) {
        Column(Modifier.fillMaxSize().padding(15.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(symbol, color = fg, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            Column {
                Text(title, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = fg.copy(alpha = .72f), fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun EmptyCard(symbol: String, title: String, body: String) {
    Surface(color = Color.White, shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(symbol, color = Blue, fontSize = 28.sp)
            Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(body, color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun ProjectsScreen(
    modifier: Modifier, projects: List<Project>, onOpen: (Project) -> Unit,
    onRename: (Project, String) -> Unit, onDuplicate: (Project) -> Unit,
    onDelete: (Project) -> Unit, onNew: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("recent") }
    val items = remember(projects, query, sort) {
        val found = projects.filter { it.name.contains(query.trim(), ignoreCase = true) }
        when (sort) {
            "name" -> found.sortedBy { it.name.lowercase() }
            "oldest" -> found.sortedBy { it.updatedAt }
            else -> found.sortedByDescending { it.updatedAt }
        }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Text("Projects", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text("${projects.size} PROJECT(S) ON THIS DEVICE", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search projects") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("recent" to "Recent", "oldest" to "Oldest", "name" to "A–Z").forEach { (value, label) ->
                FilterChip(sort == value, { sort = value }, label = { Text(label, fontSize = 10.sp) })
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onNew, colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("+") }
        }
        if (items.isEmpty()) EmptyCard("▤", "No matching projects", "Create a project or try a different search.")
        else items.forEach { p -> ProjectRow(p, { onOpen(p) }, { onRename(p, it) }, { onDuplicate(p) }, { onDelete(p) }, true) }
    }
}

@Composable
private fun ProjectRow(
    project: Project, onOpen: () -> Unit, onRename: (String) -> Unit,
    onDuplicate: () -> Unit, onDelete: () -> Unit, showActions: Boolean
) {
    var menu by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var deleteDialog by remember { mutableStateOf(false) }
    var name by remember(project.name) { mutableStateOf(project.name) }
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen), colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = Color(0xFFE8F0FF), shape = RoundedCornerShape(10.dp), modifier = Modifier.size(43.dp)) {
                Box(contentAlignment = Alignment.Center) { Text("▶", color = Blue, fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(project.name, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${project.width} × ${project.height} · ${project.frameRate} FPS · ${project.clips.size} clips", color = Muted, fontSize = 9.sp)
            }
            if (showActions) Box {
                TextButton(onClick = { menu = true }) { Text("⋮", color = Muted, fontSize = 20.sp) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Open") }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renameDialog = true })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; deleteDialog = true })
                }
            } else TextButton(onClick = onOpen) { Text("OPEN", color = Blue, fontSize = 10.sp) }
        }
    }
    if (renameDialog) AlertDialog(
        onDismissRequest = { renameDialog = false }, title = { Text("Rename project") },
        text = { OutlinedTextField(name, { name = it.take(80) }, label = { Text("Project name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (name.trim().isNotEmpty()) onRename(name.trim()); renameDialog = false }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { renameDialog = false }) { Text("Cancel") } }
    )
    if (deleteDialog) AlertDialog(
        onDismissRequest = { deleteDialog = false }, title = { Text("Delete project?") },
        text = { Text("The project and its saved edit data will be removed. Imported source media will stay in the Media Library.") },
        confirmButton = { TextButton(onClick = { deleteDialog = false; onDelete() }) { Text("Delete", color = Color(0xFFB42318)) } },
        dismissButton = { TextButton(onClick = { deleteDialog = false }) { Text("Cancel") } }
    )
}

@Composable
private fun MediaScreen(modifier: Modifier, mediaItems: List<ImportedMedia>, onImport: () -> Unit) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Text("Media Library", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text("${mediaItems.size} FILE(S) AVAILABLE TO YOUR PROJECTS", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Button(onClick = onImport, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("+  Import photos, videos or audio") }
        if (mediaItems.isEmpty()) EmptyCard("▧", "No media imported", "Choose photos, videos or audio from your device.")
        else mediaItems.forEach { item ->
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(13.dp)) {
                Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (item.mimeType.startsWith("video/")) "▶" else if (item.mimeType.startsWith("audio/")) "♫" else "▧", Modifier.padding(8.dp), color = Blue, fontSize = 20.sp)
                    Column(Modifier.weight(1f)) {
                        Text(item.name, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val duration = if (item.durationMs > 0) durationLabel(item.durationMs) else ""
                        Text(listOf(item.mimeType, sizeLabel(item.size), duration).filter { it.isNotBlank() }.joinToString(" · "), color = Muted, fontSize = 9.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    modifier: Modifier,
    currentAccount: AccountProfile,
    accounts: List<AccountProfile>,
    onSwitchAccount: (String) -> Unit,
    onCreateGuestWorkspace: (String) -> Unit,
    onGoogleSignInRequest: () -> Unit,
    onClearCache: () -> Boolean
) {
    var status by remember { mutableStateOf("") }
    var showAccountPicker by remember { mutableStateOf(false) }
    var showCreateWorkspace by remember { mutableStateOf(false) }
    var workspaceName by remember { mutableStateOf("Personal Workspace") }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text("TOPCUT · ACCOUNT & WORKSPACE", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)

        SettingsCard(
            "Active Workspace",
            "${currentAccount.displayName} · ${if (currentAccount.provider == AccountProvider.GUEST) "Guest workspace stored only on this device" else "Google account"}",
            "${if (currentAccount.provider == AccountProvider.GUEST) "GUEST" else "GOOGLE"} · ACTIVE"
        )
        OutlinedButton(
            onClick = { showAccountPicker = true },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Switch Account / Workspace") }
        Button(
            onClick = { workspaceName = "Personal Workspace"; showCreateWorkspace = true },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Blue)
        ) { Text("＋  Create Guest Workspace") }
        OutlinedButton(
            onClick = onGoogleSignInRequest,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Connect Google Account") }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(15.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Preferences", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("Temporary cache contains generated thumbnails and completed temporary export files. Projects and imported source media are preserved.", color = Muted, fontSize = 11.sp)
                Button(onClick = { status = if (onClearCache()) "Temporary cache cleared. Projects and source media were kept." else "Cache could not be cleared." }, colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("Clear temporary cache") }
                if (status.isNotBlank()) Text(status, color = if (status.startsWith("Temporary")) Color(0xFF147D4B) else Color(0xFFB42318), fontSize = 11.sp)
            }
        }
        SettingsCard("About TopCut", "Account data is separated into per-workspace project, media metadata, and effect storage. Existing pre-account data is copied into the original Guest workspace without deleting the source.")
    }

    if (showAccountPicker) {
        AlertDialog(
            onDismissRequest = { showAccountPicker = false },
            title = { Text("Switch account or workspace") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    accounts.forEach { account ->
                        val providerLabel = if (account.provider == AccountProvider.GUEST) "Guest · This device" else "Google"
                        OutlinedButton(
                            onClick = {
                                showAccountPicker = false
                                if (account.id != currentAccount.id) onSwitchAccount(account.id)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = account.id != currentAccount.id
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(account.displayName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (account.id == currentAccount.id) "Currently active" else providerLabel,
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                    if (accounts.isEmpty()) Text("No saved workspaces are available.", color = Muted)
                }
            },
            confirmButton = {
                TextButton(onClick = { showAccountPicker = false }) { Text("Done") }
            }
        )
    }

    if (showCreateWorkspace) {
        AlertDialog(
            onDismissRequest = { showCreateWorkspace = false },
            title = { Text("Create Guest Workspace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This creates a separate local workspace. Your current projects and media stay in their existing workspace.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = workspaceName,
                        onValueChange = { workspaceName = it.take(48) },
                        label = { Text("Workspace name") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val clean = workspaceName.trim()
                        if (clean.isNotEmpty()) {
                            showCreateWorkspace = false
                            onCreateGuestWorkspace(clean)
                        }
                    },
                    enabled = workspaceName.trim().isNotEmpty()
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateWorkspace = false }) { Text("Cancel") } }
        )
    }

}

@Composable
private fun SettingsCard(title: String, body: String, footer: String? = null) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(15.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(body, color = Muted, fontSize = 11.sp)
            if (footer != null) Text(footer, Modifier.background(Color(0xFFFFF3D9), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 5.dp), color = Color(0xFF845B13), fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun sizeLabel(bytes: Long): String = when {
    bytes <= 0 -> "Size unavailable"
    bytes >= 1024L * 1024L * 1024L -> "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
private fun durationLabel(ms: Long): String {
    val seconds = ms / 1000L
    return "%d:%02d".format(seconds / 60L, seconds % 60L)
}
