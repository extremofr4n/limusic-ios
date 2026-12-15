package com.simohypers.limusic.ui.screen.library

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.simohypers.limusic.domain.data.type.PlaylistType
import com.simohypers.limusic.domain.library.LibraryOrganization
import com.simohypers.limusic.domain.library.PlaylistFolder
import com.simohypers.limusic.domain.library.SmartPlaylist
import com.simohypers.limusic.domain.library.SmartRule
import com.simohypers.limusic.domain.library.SmartRuleType
import com.simohypers.limusic.domain.library.SmartSort
import com.simohypers.limusic.domain.library.organizationKey
import com.simohypers.limusic.domain.library.organizationName
import com.simohypers.limusic.viewModel.LibraryViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun LibraryOrganizationHeader(
    viewModel: LibraryViewModel,
    organization: LibraryOrganization,
    playlists: List<PlaylistType>,
    activeFolder: Long?,
    selectFolder: (Long?) -> Unit,
) {
    var manageFolders by remember { mutableStateOf(false) }
    var manageSmart by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            FilterChip(selected = activeFolder == null, onClick = { selectFolder(null) }, label = { Text("All playlists") })
            organization.folders.forEach { folder ->
                FilterChip(selected = activeFolder == folder.id, onClick = { selectFolder(folder.id) },
                    label = { Text(folder.name) }, modifier = Modifier.padding(start = 6.dp))
            }
        }
        Row {
            TextButton(onClick = { manageFolders = true }) { Text("Playlist folders") }
            TextButton(onClick = { manageSmart = true }) { Text("Smart playlists") }
        }
    }
    if (manageFolders) FolderEditor(viewModel, organization.folders, playlists) { manageFolders = false }
    if (manageSmart) SmartPlaylistEditor(viewModel, organization.smartPlaylists) { manageSmart = false }
}

@Composable
private fun FolderEditor(
    viewModel: LibraryViewModel,
    folders: List<PlaylistFolder>,
    playlists: List<PlaylistType>,
    close: () -> Unit,
) {
    var editing by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }
    val chosen = folders.firstOrNull { it.id == editing }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Playlist folders") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("Folder name") }, singleLine = true)
                TextButton(enabled = name.isNotBlank(), onClick = {
                    viewModel.saveFolder(chosen?.id, name)
                    name = ""
                    editing = null
                }) { Text(if (chosen == null) "Create folder" else "Rename folder") }
                folders.forEachIndexed { index, folder ->
                    Row {
                        FilterChip(
                            selected = chosen?.id == folder.id,
                            onClick = { editing = folder.id; name = folder.name },
                            label = { Text(folder.name) },
                        )
                        TextButton(enabled = index > 0, onClick = { viewModel.moveFolder(folder.id, -1) }) { Text("Up") }
                        TextButton(enabled = index < folders.lastIndex, onClick = { viewModel.moveFolder(folder.id, 1) }) { Text("Down") }
                    }
                }
                if (chosen != null) {
                    Text("Select playlists for ${chosen.name}")
                    for (playlist in playlists) {
                        val key = playlist.organizationKey() ?: continue
                        val title = playlist.organizationName() ?: continue
                        val inFolder = key in chosen.members
                        FilterChip(selected = inFolder, onClick = { viewModel.movePlaylist(key, chosen.id.takeUnless { inFolder }) },
                            label = { Text(title) })
                    }
                    TextButton(onClick = { viewModel.deleteFolder(chosen.id); editing = null; name = "" }) {
                        Text("Delete folder")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
    )
}

@Composable
private fun SmartPlaylistEditor(viewModel: LibraryViewModel, lists: List<SmartPlaylist>, close: () -> Unit) {
    var draft by remember { mutableStateOf<SmartPlaylist?>(null) }
    var matching by remember { mutableStateOf<List<String>?>(null) }
    var preview by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val active = draft
    fun choose(value: SmartPlaylist?) {
        preview?.cancel()
        matching = null
        draft = value
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text("Smart playlists") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (active == null) {
                    for (list in lists) {
                        Text(list.name)
                        Row {
                            TextButton(onClick = { viewModel.playSmartPlaylist(list); close() }) { Text("Play") }
                            TextButton(onClick = { choose(list) }) { Text("Edit") }
                        }
                    }
                    TextButton(onClick = { choose(SmartPlaylist(0, "", listOf(SmartRule(SmartRuleType.FAVORITE)))) }) {
                        Text("New smart playlist")
                    }
                } else {
                    OutlinedTextField(active.name, { choose(active.copy(name = it.take(80))) }, label = { Text("Name") }, singleLine = true)
                    Row {
                        TextButton(onClick = { choose(active.copy(matchAny = !active.matchAny)) }) {
                            Text(if (active.matchAny) "Match any rule" else "Match all rules")
                        }
                        TextButton(onClick = { choose(active.copy(sort = SmartSort.entries[(active.sort.ordinal + 1) % SmartSort.entries.size])) }) {
                            Text(active.sort.label())
                        }
                    }
                    OutlinedTextField(active.limit.toString(), { input ->
                        input.toIntOrNull()?.let { choose(active.copy(limit = it)) }
                    }, label = { Text("Track limit") }, singleLine = true)
                    active.rules.forEachIndexed { index, rule ->
                        fun updateRule(value: SmartRule) = choose(active.copy(rules = active.rules.toMutableList().apply { set(index, value) }))
                        Row {
                            TextButton(onClick = { updateRule(SmartRule(SmartRuleType.entries[(rule.type.ordinal + 1) % SmartRuleType.entries.size])) }) {
                                Text(rule.type.label())
                            }
                            TextButton(enabled = active.rules.size > 1, onClick = {
                                choose(active.copy(rules = active.rules.filterIndexed { position, _ -> position != index }))
                            }) { Text("Remove") }
                        }
                        if (rule.type in setOf(SmartRuleType.ARTIST, SmartRuleType.ALBUM, SmartRuleType.MIN_PLAYS,
                                SmartRuleType.MAX_SECONDS, SmartRuleType.ADDED_SINCE, SmartRuleType.PLAYED_WITHIN_DAYS,
                                SmartRuleType.MIN_LISTENING_MINUTES)) {
                            val label = if (rule.type == SmartRuleType.ADDED_SINCE) "YYYY-MM-DD" else "Value"
                            OutlinedTextField(rule.value, { updateRule(rule.copy(value = it.take(120))) },
                                label = { Text(label) }, singleLine = true)
                        }
                    }
                    TextButton(enabled = active.rules.size < 8, onClick = {
                        choose(active.copy(rules = active.rules + SmartRule(SmartRuleType.DOWNLOADED)))
                    }) { Text("Add rule") }
                    TextButton(enabled = active.isValid() && preview?.isActive != true, onClick = {
                        preview = scope.launch { matching = viewModel.previewSmartPlaylist(active).map { it.title } }
                    }) { Text("Preview") }
                    matching?.let { matches ->
                        Text("${matches.size} matching tracks")
                        matches.take(8).forEach { Text(it) }
                    }
                    TextButton(enabled = active.isValid(), onClick = { viewModel.saveSmartPlaylist(active); choose(null) }) { Text("Save") }
                    if (active.id > 0) TextButton(onClick = { viewModel.deleteSmartPlaylist(active.id); choose(null) }) { Text("Delete") }
                    TextButton(onClick = { choose(null) }) { Text("Back") }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Done") } },
    )
}

private fun Enum<*>.label(): String = name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
