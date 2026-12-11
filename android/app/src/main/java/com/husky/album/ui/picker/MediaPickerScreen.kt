package com.husky.album.ui.picker

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as columnItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.husky.album.upload.PickedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One local media item shown in the in-app picker. */
data class MediaItem(
    val uri: Uri,
    val name: String,
    val mtimeMs: Long,
    val isVideo: Boolean,
    val bucketId: Long,
    val bucketName: String,
)

/** A gallery folder (MediaStore bucket) in the picker's first level. */
private data class Bucket(val id: Long, val name: String, val count: Int)

private const val ALL_BUCKET_ID = Long.MIN_VALUE

/**
 * In-app photo/video picker over MediaStore, with a folder-first layout:
 * the first level lists every gallery folder (bucket) with its item count,
 * entering one shows just that folder's media.
 *
 * The system document picker's confirm path deadlocks the window transition on
 * this MIUI device (black screen after confirming a selection), so bulk picking
 * happens inside our own UI instead: no external activity, no external
 * transition, nothing for the WM to get stuck on.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaPickerScreen(
    onClose: () -> Unit,
    onConfirm: (List<PickedFile>) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    var items by remember { mutableStateOf<List<MediaItem>?>(null) }
    var openBucket by remember { mutableStateOf<Bucket?>(null) }
    val selected = remember { mutableStateListOf<MediaItem>() }
    val selectedUris = remember { mutableStateListOf<Uri>() }

    LaunchedEffect(Unit) {
        items = withContext(Dispatchers.IO) { loadMedia(context) }
    }

    BackHandler { if (openBucket != null) openBucket = null else onClose() }

    val buckets = remember(items) {
        items.orEmpty().groupBy { it.bucketId }
            .map { (id, list) ->
                Bucket(id, list.first().bucketName.ifBlank { "未命名相册" }, list.size)
            }
            .sortedBy { it.name }
    }
    val viewItems = when {
        openBucket == null -> null
        openBucket!!.id == ALL_BUCKET_ID -> items.orEmpty()
        else -> items.orEmpty().filter { it.bucketId == openBucket!!.id }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (selectedUris.isEmpty()) {
                            openBucket?.name ?: "选择照片 / 视频"
                        } else {
                            "已选 ${selectedUris.size} 项"
                        }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (openBucket != null) openBucket = null else onClose()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = {
                        val all = viewItems.orEmpty()
                        selectedUris.clear()
                        selected.clear()
                        selectedUris.addAll(all.map { it.uri })
                        selected.addAll(all)
                    }) { Text("全选") }
                    TextButton(
                        onClick = {
                            val picks = selectedUris.mapNotNull { uri ->
                                selected.firstOrNull { it.uri == uri }?.let {
                                    PickedFile(uri = it.uri, name = it.name, size = -1, lastModifiedMs = it.mtimeMs)
                                }
                            }
                            if (picks.isNotEmpty()) onConfirm(picks)
                        },
                        enabled = selectedUris.isNotEmpty(),
                    ) { Text("上传") }
                },
            )
        },
    ) { innerPadding ->
        val current = items
        when {
            current == null -> Box(
                Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }

            openBucket == null -> FolderList(
                total = current.size,
                buckets = buckets,
                onOpen = { openBucket = it },
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            )

            else -> MediaGrid(
                list = viewItems.orEmpty(),
                selectedUris = selectedUris,
                selected = selected,
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            )
        }
    }
}

@Composable
private fun FolderList(
    total: Int,
    buckets: List<Bucket>,
    onOpen: (Bucket) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (total == 0 && buckets.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                "相册里没有照片或视频",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(modifier) {
        item {
            FolderRow(
                name = "全部媒体",
                count = total,
                onClick = { onOpen(Bucket(ALL_BUCKET_ID, "全部媒体", total)) },
            )
        }
        columnItems(buckets) { bucket ->
            FolderRow(name = bucket.name, count = bucket.count, onClick = { onOpen(bucket) })
        }
    }
}

@Composable
private fun FolderRow(name: String, count: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(14.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(
            "$count 项",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MediaGrid(
    list: List<MediaItem>,
    selectedUris: MutableList<Uri>,
    selected: MutableList<MediaItem>,
    modifier: Modifier = Modifier,
) {
    if (list.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                "这个文件夹里没有照片或视频",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 96.dp),
        contentPadding = PaddingValues(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier,
    ) {
        items(list, key = { it.uri.toString() }) { item ->
            val isSelected = item.uri in selectedUris
            Box(
                modifier = Modifier
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable {
                        if (isSelected) {
                            selectedUris.remove(item.uri)
                            selected.remove(item)
                        } else {
                            selectedUris.add(item.uri)
                            selected.add(item)
                        }
                    },
            ) {
                AsyncImage(
                    model = item.uri,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (item.isVideo) {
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
                if (isSelected) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    )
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
                }
            }
        }
    }
}

/** All local images + videos, newest first, tagged with their gallery folder. */
private fun loadMedia(context: Context): List<MediaItem> {
    val out = ArrayList<MediaItem>()
    val projection = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.DATE_TAKEN,
        MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.Files.FileColumns.BUCKET_ID,
        MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
    )
    for (isVideo in listOf(false, true)) {
        val collection = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        runCatching {
            context.contentResolver.query(
                collection, projection, null, null,
                "${MediaStore.MediaColumns.DATE_TAKEN} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val takenCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val modCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val bucketCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.BUCKET_ID)
                val bucketNameCol =
                    cursor.getColumnIndex(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val taken = if (takenCol >= 0 && !cursor.isNull(takenCol)) cursor.getLong(takenCol) else 0L
                    val modified = if (modCol >= 0 && !cursor.isNull(modCol)) cursor.getLong(modCol) else 0L
                    val bucketId =
                        if (bucketCol >= 0 && !cursor.isNull(bucketCol)) cursor.getLong(bucketCol) else 0L
                    val bucketName =
                        if (bucketNameCol >= 0 && !cursor.isNull(bucketNameCol)) {
                            cursor.getString(bucketNameCol) ?: ""
                        } else {
                            ""
                        }
                    out += MediaItem(
                        uri = android.content.ContentUris.withAppendedId(collection, id),
                        name = cursor.getString(nameCol) ?: "media_$id",
                        mtimeMs = if (taken > 0) taken else modified * 1000,
                        isVideo = isVideo,
                        bucketId = bucketId,
                        bucketName = bucketName,
                    )
                }
            }
        }
    }
    return out.sortedByDescending { it.mtimeMs }
}