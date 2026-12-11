package com.husky.album.ui.browse

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.husky.album.data.Api
import com.husky.album.data.Entry
import com.husky.album.data.Prefs
import com.husky.album.data.Session
import com.husky.album.data.TrashEntry
import com.husky.album.download.DownloadStore
import com.husky.album.download.DownloadTask
import com.husky.album.ui.picker.MediaPickerScreen
import com.husky.album.ui.viewer.ViewerScreen
import com.husky.album.upload.FolderScanner
import com.husky.album.upload.PickedFile
import com.husky.album.upload.ScanResult
import com.husky.album.upload.ScannedFile
import com.husky.album.upload.UploadStore
import com.husky.album.upload.UploadTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class ViewerRequest(val images: List<Entry>, val index: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScaffold(username: String) {
    val viewModel: BrowseViewModel = viewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var viewerRequest by remember { mutableStateOf<ViewerRequest?>(null) }
    var showDownloads by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf(false) }
    var showUploadSource by remember { mutableStateOf(false) }
    var showUploadQueue by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }
    var newDirVisible by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Entry?>(null) }
    var moveVisible by remember { mutableStateOf(false) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var showMediaPicker by remember { mutableStateOf(false) }
    var pendingFolderScan by remember { mutableStateOf<ScanResult?>(null) }

    // API 26-28 need WRITE_EXTERNAL_STORAGE at runtime to file downloads into
    // public media directories; API 29+ uses scoped storage and needs nothing.
    val storagePermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message -> snackbarHostState.showSnackbar(message) }
    }

    // System document picker: no storage permissions needed; one launcher for
    // both entries (photos/videos vs. any file), only the MIME filter differs.
    // In-app media picker needs the media-read permission; the system document
    // picker needed none. Granted once, remembered by the OS.
    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.any { it }) {
            showMediaPicker = true
        } else {
            viewModel.toast("未授予相册权限，无法浏览本地照片")
        }
    }

    // SAF tree picker: read access to an arbitrary folder, recursively.
    val folderTreeLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch {
                pendingFolderScan = FolderScanner.scan(context, uri)
            }
        }

    fun startFolderUpload(scan: ScanResult) {
        pendingFolderScan = null
        showUploadQueue = true
        val base = viewModel.state.value.path
        // Move-as-a-unit: the picked folder reappears under the current
        // directory with its structure intact (base/<name>/...), instead of
        // its contents being sprinkled into the current directory.
        val root = joinDir(base, scan.folderName)
        scope.launch {
            // The single-shot channel refuses missing target dirs (404), so
            // pre-create the whole chain; "already exists" failures are fine.
            // base may be the space root (""), which still accepts mkdir.
            if (scan.folderName.isNotEmpty()) {
                runCatching { Api.mkdir(base, scan.folderName) }
            }
            scan.files.map { it.relDir }.distinct().sorted().forEach { rel ->
                if (rel.isEmpty()) return@forEach
                var cur = root
                for (segment in rel.split('/')) {
                    runCatching { Api.mkdir(cur, segment) }
                    cur = joinDir(cur, segment)
                }
            }
            scan.files.groupBy { it.relDir }.forEach { (rel, group) ->
                UploadStore.enqueue(
                    group.map { PickedFile(it.uri, it.name, it.size, it.mtimeMs) },
                    joinDir(root, rel)
                )
            }
        }
    }

    fun openMediaPicker() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val granted = permissions.all {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (granted) showMediaPicker = true else mediaPermissionLauncher.launch(permissions)
    }

    val pickFilesLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (!uris.isNullOrEmpty()) {
                showUploadQueue = true
                val targetPath = viewModel.state.value.path
                scope.launch {
                    // Off the main thread: "select all" in the system picker can
                    // hand back thousands of URIs and each one costs a
                    // ContentResolver query — inline this blocked the main
                    // thread for minutes (the black-screen freezes).
                    val files = withContext(Dispatchers.IO) {
                        UploadStore.resolve(context, uris)
                    }
                    UploadStore.enqueue(files, targetPath)
                }
            }
        }

    BackHandler(enabled = state.selecting) { viewModel.clearSelection() }

    // Refresh the grid after uploads finish. Debounced so a batch of uploads
    // triggers one reload ~600ms after the last completion, not one per file.
    LaunchedEffect(Unit) {
        var pending: Job? = null
        UploadStore.completionEvents.collect {
            pending?.cancel()
            pending = launch {
                delay(600)
                viewModel.refresh()
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Breadcrumb(path = state.path, onSegmentClick = viewModel::navigateTo)
                },
                actions = {
                    if (!state.selecting) {
                        TextButton(onClick = viewModel::enterSelectionMode) { Text("Select") }
                    } else {
                        TextButton(onClick = viewModel::clearSelection) { Text("Cancel") }
                    }
                    // Everything else lives in the overflow menu: the action row
                    // used to eat so much width that deep breadcrumbs were
                    // clipped to an invisible sliver behind it.
                    IconButton(onClick = { moreMenuExpanded = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(
                        expanded = moreMenuExpanded,
                        onDismissRequest = { moreMenuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                            onClick = {
                                moreMenuExpanded = false
                                newDirVisible = true
                            },
                            text = { Text("New directory") },
                        )
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(Icons.Filled.Restore, contentDescription = null)
                            },
                            onClick = {
                                moreMenuExpanded = false
                                showTrash = true
                            },
                            text = { Text("Recycle bin") },
                        )
                        DropdownMenuItem(
                            leadingIcon = { DownloadQueueBadge() },
                            onClick = {
                                moreMenuExpanded = false
                                showDownloads = true
                            },
                            text = { Text("Download queue") },
                        )
                        // The queue sheet is dismissible by design; without this
                        // entry a dismissed sheet was gone for good (the upload
                        // keeps running in-process, the view was just unreachable).
                        DropdownMenuItem(
                            leadingIcon = { UploadQueueBadge() },
                            onClick = {
                                moreMenuExpanded = false
                                showUploadQueue = true
                            },
                            text = { Text("Upload queue") },
                        )
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(Icons.Filled.Settings, contentDescription = null)
                            },
                            onClick = {
                                moreMenuExpanded = false
                                showSettings = true
                            },
                            text = { Text("Settings") },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            if (!state.selecting) {
                FloatingActionButton(onClick = { showUploadSource = true }) {
                    Icon(Icons.Filled.CloudUpload, contentDescription = "Upload")
                }
            }
        },
        bottomBar = {
            if (state.selecting) {
                SelectionBar(
                    count = state.selectedCount,
                    onSelectAll = viewModel::selectAll,
                    onDownload = {
                        val selected = state.entries.filter { it.path in state.selected }
                        DownloadStore.enqueue(selected)
                        viewModel.clearSelection()
                    },
                    onMove = { moveVisible = true },
                    onRename = {
                        state.entries.firstOrNull { it.path in state.selected }
                            ?.let { renameTarget = it }
                    },
                    onDelete = { pendingDelete = true },
                    onCancel = viewModel::clearSelection,
                )
            }
        },
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding)) {
            when {
                state.error != null && state.entries.isEmpty() -> ErrorState(
                    message = state.error!!,
                    onRetry = viewModel::refresh,
                )

                state.entries.isEmpty() && state.loading -> Box(
                    Modifier.fillMaxSize(), contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }

                state.entries.isEmpty() -> Box(
                    Modifier.fillMaxSize(), contentAlignment = Alignment.Center
                ) {
                    Text("This directory is empty", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                else -> BrowseGrid(
                    state = state,
                    viewModel = viewModel,
                    onOpenViewer = { images, index -> viewerRequest = ViewerRequest(images, index) },
                )
            }
        }
    }

    viewerRequest?.let { request ->
        ViewerScreen(
            images = request.images,
            startIndex = request.index,
            onClose = { viewerRequest = null },
            onDownload = { entry ->
                DownloadStore.enqueue(listOf(entry))
            },
        )
    }

    if (showDownloads) {
        DownloadsSheet(onDismiss = { showDownloads = false })
    }

    if (showSettings) {
        SettingsDialog(
            username = username,
            onDismiss = { showSettings = false },
            onLogout = {
                showSettings = false
                Session.logout()
            },
        )
    }

    if (pendingDelete) {
        val count = state.selectedCount
        AlertDialog(
            onDismissRequest = { pendingDelete = false },
            title = { Text("Move $count items to the recycle bin?") },
            text = { Text("Items in the recycle bin are kept on the server and can be restored before they expire.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = false
                    viewModel.deleteSelected()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = false }) { Text("Cancel") }
            },
        )
    }

    if (newDirVisible) {
        NewDirDialog(
            onDismiss = { newDirVisible = false },
            onCreate = { name ->
                newDirVisible = false
                viewModel.createDir(name)
            },
        )
    }

    renameTarget?.let { entry ->
        RenameDialog(
            entry = entry,
            onDismiss = { renameTarget = null },
            onRename = { newName ->
                renameTarget = null
                viewModel.renameEntry(entry.path, newName)
            },
        )
    }

    if (moveVisible) {
        MoveDialog(
            count = state.selectedCount,
            onDismiss = { moveVisible = false },
            onConfirm = { dest ->
                moveVisible = false
                viewModel.moveEntries(dest)
            },
        )
    }

    if (showUploadSource) {
        UploadSourceSheet(
            targetPath = state.path,
            onPickMedia = {
                showUploadSource = false
                // In-app picker: the system picker's confirm path deadlocks the
                // window transition on MIUI (black screen), so bulk picking
                // stays inside our own UI.
                openMediaPicker()
            },
            onPickFiles = {
                showUploadSource = false
                scope.launch {
                    delay(350)
                    pickFilesLauncher.launch(arrayOf("*/*"))
                }
            },
            onPickFolder = {
                showUploadSource = false
                // Open at the user-facing Documents folder: the storage root is
                // not selectable (privacy) and its 40+ top-level dirs bury the
                // useful ones. Falls back to a normal start if this URI is unknown.
                folderTreeLauncher.launch(
                    android.net.Uri.parse(
                        "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
                    )
                )
            },
            onDismiss = { showUploadSource = false },
        )
    }

    pendingFolderScan?.let { scan ->
        val base = state.path
        val root = if (scan.folderName.isEmpty()) {
            if (base.isEmpty()) "根目录" else base
        } else {
            joinDir(if (base.isEmpty()) "" else base, scan.folderName)
        }
        AlertDialog(
            onDismissRequest = { pendingFolderScan = null },
            title = { Text("上传文件夹？") },
            text = {
                Text(
                    "扫描到 ${scan.files.size} 个文件，共 ${formatBytes(scan.files.sumOf { it.size })}。\n" +
                        (if (scan.folderName.isEmpty()) ""
                        else "会在当前位置新建同名目录「${scan.folderName}」，整目录搬入（子目录原样映射，缺失自动创建）。\n") +
                        "上传到：" + root
                )
            },
            confirmButton = {
                TextButton(onClick = { startFolderUpload(scan) }) { Text("开始上传") }
            },
            dismissButton = {
                TextButton(onClick = { pendingFolderScan = null }) { Text("取消") }
            },
        )
    }

    if (showUploadQueue) {
        UploadQueueSheet(
            targetPath = state.path,
            // Closing the sheet shows the up-to-date grid as well.
            onDismiss = {
                showUploadQueue = false
                viewModel.refresh()
            },
        )
    }

    if (showTrash) {
        TrashSheet(
            onDismiss = { showTrash = false },
            onMessage = { message -> scope.launch { snackbarHostState.showSnackbar(message) } },
            onRestored = { viewModel.refresh() },
        )
    }

    if (showMediaPicker) {
        MediaPickerScreen(
            onClose = { showMediaPicker = false },
            onConfirm = { picks ->
                showMediaPicker = false
                showUploadQueue = true
                val targetPath = state.path
                scope.launch {
                    // Metadata resolution off the main thread (thousands of
                    // ContentResolver queries would block it otherwise).
                    val files = withContext(Dispatchers.IO) {
                        UploadStore.resolve(context, picks.map { it.uri })
                    }
                    UploadStore.enqueue(files, targetPath)
                }
            },
        )
    }
}

// ------------------------------------------------------------------ breadcrumb

@Composable
private fun Breadcrumb(path: String, onSegmentClick: (String) -> Unit) {
    val segments = path.split("/").filter { it.isNotEmpty() }
    Row(
        // Scroll instead of clipping: a deep path must stay reachable even when
        // the action buttons eat the title width (the last segment used to hide
        // behind them, which read as a phantom "Select" breadcrumb entry).
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = { onSegmentClick("") }) {
            Text(if (segments.isEmpty()) "Home" else "Home", maxLines = 1)
        }
        var accumulated = ""
        segments.forEach { segment ->
            accumulated = if (accumulated.isEmpty()) segment else "$accumulated/$segment"
            val target = accumulated
            Text("/", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { onSegmentClick(target) }) {
                Text(segment, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ----------------------------------------------------------------------- grid

@Composable
private fun BrowseGrid(
    state: BrowseViewModel.UiState,
    viewModel: BrowseViewModel,
    onOpenViewer: (images: List<Entry>, index: Int) -> Unit,
) {
    val images = remember(state.entries) {
        state.entries.filter { !it.is_dir && it.kind == "image" }
    }
    val gridState = rememberLazyGridState()

    // Trigger the next page slightly before the grid bottom is reached.
    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            state.entries.isNotEmpty() &&
                state.hasMore &&
                !state.loading &&
                !state.loadingMore &&
                lastVisible >= state.entries.size - 8
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadMore()
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 96.dp),
        contentPadding = PaddingValues(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(
            items = state.entries,
            key = { _, entry -> entry.path },
        ) { _, entry ->
            GridItem(
                entry = entry,
                selecting = state.selecting,
                selected = entry.path in state.selected,
                onClick = {
                    when {
                        state.selecting -> viewModel.toggle(entry.path)
                        entry.is_dir -> viewModel.navigateTo(entry.path)
                        entry.kind == "image" -> {
                            val imageIndex = images.indexOfFirst { it.path == entry.path }
                            if (imageIndex >= 0) onOpenViewer(images, imageIndex)
                        }
                        entry.kind == "video" ->
                            viewModel.toast("Video preview is not supported yet. Long-press to select and download")

                        else ->
                            viewModel.toast("This file type cannot be previewed. Long-press to select and download")
                    }
                },
                onLongClick = { viewModel.startSelection(entry.path) },
            )
        }
        if (state.loadingMore) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GridItem(
    entry: Entry,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        when {
            entry.is_dir -> FolderTile(entry.name)
            entry.thumb && (entry.kind == "image" || entry.kind == "video") -> AsyncImage(
                model = Api.thumbUrl(entry),
                contentDescription = entry.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            else -> FileTile(entry.name)
        }

        if (entry.kind == "video" && !entry.is_dir) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(18.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    .padding(2.dp),
            )
        }

        if (selecting) {
            if (selected) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                )
                Box(
                    Modifier
                        .matchParentSize()
                        .border(3.dp, MaterialTheme.colorScheme.primary, shape)
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape)
                        .padding(1.dp),
                )
            } else {
                // Empty ring, system-gallery style.
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .border(2.dp, Color.White.copy(alpha = 0.9f), CircleShape)
                        .background(Color.Black.copy(alpha = 0.3f)),
                )
            }
        }
    }
}

@Composable
private fun FolderTile(name: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Folder,
            contentDescription = null,
            modifier = Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

@Composable
private fun FileTile(name: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
            contentDescription = null,
            modifier = Modifier.size(36.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

// --------------------------------------------------------------- selection bar

@Composable
private fun SelectionBar(
    count: Int,
    onSelectAll: () -> Unit,
    onDownload: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$count selected",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            TextButton(onClick = onSelectAll) { Text("All") }
            IconButton(onClick = onDownload) {
                Icon(Icons.Filled.Download, contentDescription = "Download")
            }
            IconButton(onClick = onMove) {
                Icon(Icons.Filled.Folder, contentDescription = "Move")
            }
            if (count == 1) {
                IconButton(onClick = onRename) {
                    Icon(Icons.Filled.Create, contentDescription = "Rename")
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

// ------------------------------------------------------------------ error state

@Composable
private fun ErrorState(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onRetry) { Text("Retry") }
    }
}

// --------------------------------------------------------------------- sheets

/**
 * Queue badges for the menu items. Collects the task flow INSIDE these small
 * composables so per-chunk progress updates never recompose the whole scaffold
 * (that froze the grid during large batch downloads).
 */
@Composable
private fun UploadQueueBadge() {
    val progress by UploadStore.progress.collectAsStateWithLifecycle()
    val active = (progress.total - progress.finished - progress.failed).coerceAtLeast(0)
    BadgedBox(
        badge = {
            if (active > 0) {
                Badge { Text(active.toString()) }
            }
        }
    ) {
        Icon(Icons.Filled.CloudUpload, contentDescription = null)
    }
}

@Composable
private fun DownloadQueueBadge() {
    val tasks by DownloadStore.tasks.collectAsStateWithLifecycle()
    val active = tasks.count {
        it.status == DownloadTask.Status.Queued || it.status == DownloadTask.Status.Downloading
    }
    BadgedBox(
        badge = {
            if (active > 0) {
                Badge { Text(active.toString()) }
            }
        }
    ) {
        Icon(Icons.Filled.Download, contentDescription = null)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadsSheet(onDismiss: () -> Unit) {
    val tasks by DownloadStore.tasks.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Downloads",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                val hasFinished = tasks.any {
                    it.status == DownloadTask.Status.Done || it.status is DownloadTask.Status.Failed
                }
                if (hasFinished) {
                    TextButton(onClick = DownloadStore::clearFinished) { Text("Clear finished") }
                }
            }
            if (tasks.isEmpty()) {
                Text(
                    text = "No download tasks yet",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                // Lazy: a batch download of thousands of files must not compose
                // thousands of rows at once.
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                ) {
                    items(tasks, key = { it.id }) { task -> DownloadTaskRow(task) }
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskRow(task: DownloadTask) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (val status = task.status) {
            DownloadTask.Status.Queued -> Icon(
                Icons.Filled.Download,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            DownloadTask.Status.Downloading -> CircularProgressIndicator(
                modifier = Modifier.size(22.dp), strokeWidth = 2.dp
            )

            DownloadTask.Status.Done -> Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )

            is DownloadTask.Status.Failed -> Icon(
                Icons.Filled.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = task.entry.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = when (val status = task.status) {
                DownloadTask.Status.Queued -> "Waiting…"
                DownloadTask.Status.Downloading -> buildString {
                    append(formatBytes(task.transferred))
                    if (task.declaredTotal > 0) {
                        append(" / ${formatBytes(task.declaredTotal)}")
                        task.fraction?.let { append(" · ${(it * 100).toInt()}%") }
                    }
                }
                DownloadTask.Status.Done -> "Saved to phone"
                is DownloadTask.Status.Failed -> status.message
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SettingsDialog(
    username: String,
    onDismiss: () -> Unit,
    onLogout: () -> Unit,
) {
    var serverUrl by remember { mutableStateOf(Prefs.baseUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            Column {
                Text("Logged in as: $username", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("Server address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "The new address takes effect from the next request; logging out clears the local session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Prefs.baseUrl = serverUrl.trim().ifEmpty { Prefs.DEFAULT_BASE_URL }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onLogout) {
                    Text("Log out", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

// --------------------------------------------------------------- upload UI

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UploadSourceSheet(
    targetPath: String,
    onPickMedia: () -> Unit,
    onPickFiles: () -> Unit,
    onPickFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = "上传",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Text(
                text = "上传到：" + if (targetPath.isEmpty()) "根目录" else targetPath,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(8.dp))
            UploadSourceRow(
                icon = Icons.Filled.PhotoLibrary,
                title = "照片 / 视频",
                subtitle = "应用内浏览相册，多选后直接上传",
                onClick = onPickMedia,
            )
            UploadSourceRow(
                icon = Icons.AutoMirrored.Filled.InsertDriveFile,
                title = "任意文件",
                subtitle = "浏览全部文件",
                onClick = onPickFiles,
            )
            UploadSourceRow(
                icon = Icons.Filled.Folder,
                title = "上传文件夹",
                subtitle = "授权一个目录，整目录递归上传（含子目录）",
                onClick = onPickFolder,
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun UploadSourceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UploadQueueSheet(targetPath: String, onDismiss: () -> Unit) {
    val tasks by UploadStore.tasks.collectAsStateWithLifecycle()
    val progress by UploadStore.progress.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("上传队列", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "目标目录：" + if (targetPath.isEmpty()) "根目录" else targetPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val hasFinished = tasks.any {
                    it.status == UploadTask.Status.Done ||
                        it.status == UploadTask.Status.Skipped ||
                        it.status is UploadTask.Status.Failed
                }
                if (hasFinished) {
                    TextButton(onClick = UploadStore::clearFinished) { Text("清除已完成") }
                }
            }
            if (tasks.isNotEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    LinearProgressIndicator(
                        progress = {
                            if (progress.total > 0) {
                                progress.finished.toFloat() / progress.total
                            } else {
                                0f
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                    )
                    Text(
                        text = buildString {
                            append("已完成 ${progress.finished}/${progress.total}")
                            if (progress.speedBytesPerSec >= 1.0) {
                                append(" · ${formatSpeed(progress.speedBytesPerSec)}")
                            }
                            progress.etaSeconds?.let { append(" · 预计剩余 ${formatDuration(it)}") }
                            if (progress.failed > 0) append(" · 失败 ${progress.failed}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (tasks.isEmpty()) {
                Text(
                    text = "暂无上传任务",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                ) {
                    items(tasks, key = { it.id }) { task -> UploadTaskRow(task) }
                }
            }
        }
    }
}

@Composable
private fun UploadTaskRow(task: UploadTask) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (task.status) {
            UploadTask.Status.Queued -> Icon(
                Icons.Filled.CloudUpload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            UploadTask.Status.Verifying, UploadTask.Status.Uploading ->
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)

            UploadTask.Status.Done -> Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )

            UploadTask.Status.Skipped -> Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            is UploadTask.Status.Failed -> Icon(
                Icons.Filled.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = task.file.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = when (val status = task.status) {
                UploadTask.Status.Queued -> "等待中…"
                UploadTask.Status.Verifying -> buildString {
                    append("校验中 ")
                    append(formatBytes(task.transferred))
                    if (task.file.size > 0) append(" / ${formatBytes(task.file.size)}")
                }

                UploadTask.Status.Uploading -> buildString {
                    append(formatBytes(task.transferred))
                    if (task.file.size > 0) {
                        append(" / ${formatBytes(task.file.size)}")
                        task.fraction?.let { append(" · ${(it * 100).toInt()}%") }
                    }
                }

                UploadTask.Status.Done -> "已上传"
                UploadTask.Status.Skipped -> "已跳过（服务器已有相同内容）"
                is UploadTask.Status.Failed -> status.message
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (task.status is UploadTask.Status.Failed) {
            TextButton(onClick = { UploadStore.retry(task.id) }) { Text("重试") }
        }
    }
}

// ------------------------------------------------------- management dialogs

@Composable
private fun NewDirDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建目录") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("目录名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onCreate(name.trim()) },
                enabled = name.isNotBlank(),
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun RenameDialog(
    entry: Entry,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember { mutableStateOf(entry.name) }
    val changed = name.isNotBlank() && name != entry.name
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("新名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (changed) onRename(name.trim()) }, enabled = changed) {
                Text("重命名")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Browse-only directory picker used as the move destination. */
@Composable
private fun MoveDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var browsePath by remember { mutableStateOf("") }
    var dirs by remember { mutableStateOf<List<Entry>?>(null) }

    LaunchedEffect(browsePath) {
        dirs = null
        dirs = runCatching {
            Api.list(browsePath, offset = 0, limit = 500).entries.filter { it.is_dir }
        }.getOrDefault(emptyList())
    }

    val segments = browsePath.split("/").filter { it.isNotEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("将 $count 项移动到：") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { browsePath = "" }) { Text("根目录") }
                    var accumulated = ""
                    segments.forEach { segment ->
                        accumulated =
                            if (accumulated.isEmpty()) segment else "$accumulated/$segment"
                        val target = accumulated
                        Text("/", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { browsePath = target }) {
                            Text(segment, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                val list = dirs
                when {
                    list == null -> Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }

                    else -> {
                        if (browsePath.isNotEmpty()) {
                            TextButton(onClick = {
                                browsePath = browsePath.substringBeforeLast('/', "")
                            }) { Text("… 返回上一级") }
                        }
                        if (list.isEmpty()) {
                            Text(
                                text = "此目录下没有子目录，可直接「移动到此处」",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp),
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .heightIn(max = 260.dp)
                            ) {
                                list.forEach { dir ->
                                    TextButton(
                                        onClick = { browsePath = dir.path },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(
                                            Icons.Filled.Folder,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = dir.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(browsePath) }) { Text("移动到这里") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// --------------------------------------------------------------- recycle bin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrashSheet(
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
    onRestored: () -> Unit,
) {
    var entries by remember { mutableStateOf<List<TrashEntry>?>(null) }
    var retentionDays by remember { mutableIntStateOf(15) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var pendingPurge by remember { mutableStateOf<TrashEntry?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reloadTick) {
        runCatching { Api.trashList() }
            .onSuccess { (list, days) ->
                entries = list
                retentionDays = days
            }
            .onFailure { entries = emptyList() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = "回收站 · 保留 $retentionDays 天",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            val list = entries
            when {
                list == null -> Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }

                list.isEmpty() -> Text(
                    text = "回收站是空的",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )

                else -> Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .heightIn(max = 420.dp)
                ) {
                    list.forEach { entry ->
                        TrashRow(
                            entry = entry,
                            onRestore = {
                                scope.launch {
                                    runCatching { Api.trashRestore(listOf(entry.id)) }
                                        .onSuccess {
                                            onMessage("已恢复「${entry.name}」")
                                            reloadTick++
                                            onRestored()
                                        }
                                        .onFailure { onMessage("恢复失败：${it.message}") }
                                }
                            },
                            onPurge = { pendingPurge = entry },
                        )
                    }
                }
            }
        }
    }

    pendingPurge?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingPurge = null },
            title = { Text("彻底删除？") },
            text = { Text("「${target.name}」将从服务器永久移除，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingPurge = null
                    scope.launch {
                        runCatching { Api.trashDelete(listOf(target.id)) }
                            .onSuccess {
                                onMessage("已彻底删除")
                                reloadTick++
                            }
                            .onFailure { onMessage("删除失败：${it.message}") }
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingPurge = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun TrashRow(
    entry: TrashEntry,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector =
                if (entry.is_dir) Icons.Filled.Folder
                else Icons.AutoMirrored.Filled.InsertDriveFile,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.name.ifEmpty { entry.path },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val deletedText =
                if (entry.deleted_at > 0) formatTrashTime(entry.deleted_at) else "时间未知"
            val daysLeft = if (entry.purge_after > 0) {
                val seconds = entry.purge_after - System.currentTimeMillis() / 1000
                if (seconds <= 0) "待清理" else "${(seconds + 86399) / 86400} 天后清除"
            } else ""
            Text(
                text = buildString {
                    if (entry.size_bytes > 0) append(formatBytes(entry.size_bytes)).append(" · ")
                    append("删除于 $deletedText")
                    if (daysLeft.isNotEmpty()) append(" · $daysLeft")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onRestore) { Text("恢复") }
        TextButton(onClick = onPurge) {
            Text("删除", color = MaterialTheme.colorScheme.error)
        }
    }
}

private fun formatTrashTime(epochSeconds: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochSeconds * 1000))

private fun joinDir(a: String, b: String): String = when {
    a.isEmpty() -> b
    b.isEmpty() -> a
    else -> "$a/$b"
}

private fun formatSpeed(bytesPerSec: Double): String = when {
    bytesPerSec >= 1024 * 1024 -> String.format("%.1f MB/s", bytesPerSec / (1024 * 1024))
    bytesPerSec >= 1024 -> String.format("%.0f KB/s", bytesPerSec / 1024)
    else -> String.format("%.0f B/s", bytesPerSec)
}

private fun formatDuration(seconds: Long): String = when {
    seconds >= 3600 -> "${seconds / 3600} 小时 ${(seconds % 3600) / 60} 分"
    seconds >= 60 -> "${seconds / 60} 分 ${seconds % 60} 秒"
    else -> "$seconds 秒"
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}