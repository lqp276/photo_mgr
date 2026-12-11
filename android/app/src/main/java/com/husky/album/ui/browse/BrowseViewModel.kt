package com.husky.album.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.husky.album.Diag
import com.husky.album.data.Api
import com.husky.album.data.ApiException
import com.husky.album.data.Entry
import com.husky.album.data.UnauthorizedException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Drives the directory grid and the gallery-style selection mode.
 * Selection semantics follow the web spec §9 but tuned for touch:
 * long-press enters selection mode with that item picked, taps toggle,
 * deselecting the last item exits the mode.
 */
class BrowseViewModel : ViewModel() {

    data class UiState(
        val path: String = "",
        val parent: String? = null,
        val entries: List<Entry> = emptyList(),
        val total: Int = 0,
        val hasMore: Boolean = false,
        val loading: Boolean = false,
        val loadingMore: Boolean = false,
        val error: String? = null,
        val selecting: Boolean = false,
        val selected: Set<String> = emptySet(),
    ) {
        val selectedCount: Int get() = selected.size
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Invalidates in-flight requests when the user navigates away mid-load. */
    private var generation = 0

    init {
        refresh()
    }

    // ------------------------------------------------------------- directory

    fun refresh() {
        val requestGeneration = ++generation
        val startedAt = System.nanoTime()
        val path = _state.value.path
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val result = Api.list(path, offset = 0)
                if (requestGeneration != generation) return@launch
                _state.update {
                    it.copy(
                        path = result.path,
                        parent = result.parent,
                        entries = result.entries,
                        total = result.total,
                        hasMore = result.has_more,
                        loading = false,
                        loadingMore = false,
                        error = null,
                    )
                }
                Diag.log(
                    "refresh done path=${result.path} entries=${result.entries.size} " +
                        "hasMore=${result.has_more} ms=${(System.nanoTime() - startedAt) / 1_000_000}"
                )
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (requestGeneration != generation) return@launch
                _state.update { it.copy(loading = false, error = failure.friendlyMessage()) }
                Diag.log("refresh failed path=$path: ${failure.message}")
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        if (!current.hasMore || current.loading || current.loadingMore) return
        val requestGeneration = generation
        val offset = current.entries.size
        viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            try {
                val result = Api.list(current.path, offset = offset)
                if (requestGeneration != generation) return@launch
                _state.update {
                    it.copy(
                        entries = it.entries + result.entries,
                        hasMore = result.has_more,
                        loadingMore = false,
                    )
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (requestGeneration != generation) return@launch
                _state.update { it.copy(loadingMore = false, error = failure.friendlyMessage()) }
            }
        }
    }

    fun navigateTo(path: String) {
        if (path == _state.value.path && _state.value.entries.isNotEmpty()) return
        generation++
        _state.update {
            it.copy(
                path = path,
                entries = emptyList(),
                hasMore = false,
                error = null,
                selecting = false,
                selected = emptySet(),
            )
        }
        refresh()
    }

    fun up() {
        _state.value.parent?.let(::navigateTo)
    }

    // ------------------------------------------------------------- selection

    /** Top-bar "select" button: enter selection mode without picking anything yet. */
    fun enterSelectionMode() {
        Diag.log("enterSelectionMode entries=${_state.value.entries.size}")
        _state.update { it.copy(selecting = true) }
    }

    /** Long-press: enter selection mode with the pressed item already picked. */
    fun startSelection(path: String) {
        Diag.log("startSelection path=$path entries=${_state.value.entries.size}")
        _state.update { it.copy(selecting = true, selected = setOf(path)) }
    }

    fun toggle(path: String) {
        val startedAt = System.nanoTime()
        _state.update { current ->
            val selected = current.selected.toMutableSet()
            if (!selected.remove(path)) selected.add(path)
            // Deselecting the last item exits the mode (web spec §9 behaviour).
            current.copy(selecting = selected.isNotEmpty(), selected = selected)
        }
        Diag.log(
            "toggle path=$path selected=${_state.value.selected.size} " +
                "ms=${(System.nanoTime() - startedAt) / 1_000_000}"
        )
    }

    fun selectAll() {
        val startedAt = System.nanoTime()
        val entries = _state.value.entries
        _state.update { it.copy(selected = entries.map { entry -> entry.path }.toSet()) }
        Diag.log(
            "selectAll entries=${entries.size} selected=${_state.value.selected.size} " +
                "ms=${(System.nanoTime() - startedAt) / 1_000_000}"
        )
    }

    fun clearSelection() {
        Diag.log("clearSelection was=${_state.value.selected.size}")
        _state.update { it.copy(selecting = false, selected = emptySet()) }
    }

    /** Fire-and-forget message for the snackbar host. */
    fun toast(message: String) {
        _messages.tryEmit(message)
    }

    // -------------------------------------------------------------- actions

    /** Create a subdirectory in the current directory (spec §6.5). */
    fun createDir(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            try {
                Api.mkdir(_state.value.path, trimmed)
                _messages.emit("Folder \"$trimmed\" created")
                refresh()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                _messages.emit("Create failed: ${failure.friendlyMessage()}")
            }
        }
    }

    /** Rename one entry in place. */
    fun renameEntry(path: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            try {
                Api.rename(path, trimmed)
                clearSelection()
                refresh()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                _messages.emit("Rename failed: ${failure.friendlyMessage()}")
            }
        }
    }

    /** Move the current selection into [dest] (relative dir, "" = space root). */
    fun moveEntries(dest: String) {
        val paths = _state.value.selected.toList()
        if (paths.isEmpty()) return
        viewModelScope.launch {
            try {
                Api.move(paths, dest)
                _messages.emit("Moved ${paths.size} items")
                clearSelection()
                refresh()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                _messages.emit("Move failed: ${failure.friendlyMessage()}")
            }
        }
    }

    /** Batch delete into the recycle bin; the server keeps items for N days. */
    fun deleteSelected() {
        val paths = _state.value.selected.toList()
        if (paths.isEmpty()) return
        viewModelScope.launch {
            try {
                val retentionDays = Api.delete(paths)
                _messages.emit("Moved ${paths.size} items to the recycle bin (kept for $retentionDays days)")
                clearSelection()
                refresh()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                _messages.emit("Delete failed: ${failure.friendlyMessage()}")
            }
        }
    }
}

private fun Throwable.friendlyMessage(): String = when (this) {
    is UnauthorizedException -> "Login has expired. Please sign in again"
    is ApiException -> message ?: "Request failed (${code})"
    else -> message ?: "Network error"
}