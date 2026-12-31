/*
 * Copyright 2025 Zakir Sheikh
 *
 * Created by Zakir Sheikh on 16-05-2025.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.zs.gallery.impl

import android.app.Activity
import android.util.Log
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.RotateLeft
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material.icons.twotone.Delete
import androidx.compose.material.icons.twotone.Star
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.zs.core.BuildConfig
import com.zs.core.store.MediaFile
import com.zs.gallery.common.FileOps
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import com.zs.core.store.MediaProvider
import com.zs.gallery.R
import com.zs.gallery.common.Action
import com.zs.gallery.common.EditInIntent
import com.zs.gallery.common.FallbackWallpaperIntent
import com.zs.gallery.common.GoogleLensIntent
import com.zs.gallery.common.NearByShareIntent
import com.zs.gallery.common.ShareFilesIntent
import com.zs.gallery.common.WallpaperIntent
import com.zs.gallery.common.debounceAfterFirst
import com.zs.gallery.common.icons.NearbyShare
import com.zs.gallery.files.MediaOrder
import com.zs.gallery.files.arrangedBy
import com.zs.gallery.files.RouteFiles.SOURCE_BIN
import com.zs.gallery.files.RouteFiles.SOURCE_TIMELINE
import com.zs.gallery.files.RouteFiles.SOURCE_FAV
import com.zs.gallery.files.RouteFiles.SOURCE_FOLDER
import com.zs.gallery.settings.Settings
import com.zs.gallery.viewer.MediaViewerViewState
import com.zs.gallery.viewer.RouteViewer
import com.zs.gallery.viewer.get
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "MediaViewerViewModel"


private val DELETE = Action(R.string.delete, Icons.TwoTone.Delete)
private val SHARE = Action(R.string.share, Icons.Outlined.Share)
private val STAR = Action(R.string.like, Icons.Outlined.StarBorder)
private val UN_STAR = Action(R.string.unlike, Icons.TwoTone.Star)
private val RESTORE = Action(R.string.restore, Icons.Outlined.Restore)
private val QUICK_SHARE = Action(R.string.beam, Icons.Filled.NearbyShare)
private val EDIT_IN = Action(R.string.edit_in, Icons.Outlined.Edit)
private val ROTATE_LEFT = Action(R.string.rotate_left, Icons.Outlined.RotateLeft)
private val ADD_TO_PERSON = Action(R.string.add_to_person, Icons.Outlined.PersonAdd)
private val SHOW_IN_PHOTOS = Action(R.string.show_in_photos, Icons.Outlined.GridView)
private val ROTATE_RIGHT = Action(R.string.rotate_right, Icons.Outlined.RotateRight)
private val USE_AS = Action(R.string.wallpaper, Icons.Outlined.Wallpaper)
private val GOOGLE_LENS = Action(R.string.lens, Icons.Outlined.DocumentScanner)
private val MOVE = Action(R.string.move_to, Icons.Outlined.DriveFileMove)
private val COPY = Action(R.string.copy_to, Icons.Outlined.ContentCopy)
private val RENAME = Action(R.string.rename, Icons.Outlined.DriveFileRenameOutline)

class MediaViewerViewModel(
    handle: SavedStateHandle,
    provider: MediaProvider,
) : StoreViewModel(provider), MediaViewerViewState {


    val _args = handle[RouteViewer]

    override var focused: Long by mutableLongStateOf(_args.second)
    private val source = _args.first

    private val sdf = SimpleDateFormat("d MMMM yyyy\nHH:mm", Locale.getDefault())
    override var data: List<MediaFile> by mutableStateOf(emptyList())
    override var details: MediaFile? by mutableStateOf(null)
    val current inline get() = data.find { it.id == focused }

    // Deleted from the viewer: drop it from the list at once (the next photo shows immediately).
    // Also remembered, so a library refresh that still lists it can't bring it back for a moment.
    private val removed = HashSet<Long>()
    override fun onRemoved(ids: LongArray) {
        removed.addAll(ids.toList())
        data = data.filterNot { it.id in removed }
    }
    override val title: CharSequence by derivedStateOf {
        sdf.format(Date(current?.timelineDate ?: return@derivedStateOf ""))
    }

    //
    override var showDetails: Boolean
        get() = details != null
        set(value) {
            details = when {
                value -> current
                else -> null
            }
        }

    //
    override val favourite: Boolean by derivedStateOf { favourites.contains(focused) }
    val favourites = mutableStateListOf<Long>().also { favourites ->
        // Observe changes to the favorite files preference
        preferences.observe(Settings.KEY_FAVOURITE_FILES)
            .onEach { value ->
                // Calculate the items to add and remove to efficiently update the favorites list
                val toAdd = value.filterNot { it in favourites }
                val toRemove = favourites.filterNot { it in value }

                // Update the favorites list with the calculated changes
                favourites.addAll(toAdd)
                favourites.removeAll(toRemove)
            }
            .launchIn(viewModelScope)
    }

    override fun onPerformAction(value: Action, resolver: Activity) {
        launch {
            when(value){
                RESTORE -> restore(resolver, focused)
                DELETE if (source == SOURCE_BIN) -> delete(resolver, focused)
                DELETE -> remove(resolver, focused)
                STAR -> toggleLike(focused)
                UN_STAR -> toggleLike(focused)
                GOOGLE_LENS -> {
                    val result = runCatching {
                        resolver.startActivity(GoogleLensIntent(current!!.mediaUri))
                    }
                    if (result.isFailure)
                        showPlatformToast(R.string.msg_viewer_scr_no_g_lens)
                }
                SHARE -> {
                    val res = runCatching {
                        resolver.startActivity(ShareFilesIntent(focused))
                    }
                    if (res.isFailure)
                        showPlatformToast(R.string.msg_error_sharing_files)
                }
                QUICK_SHARE -> {
                    val res = runCatching {
                        resolver.startActivity(NearByShareIntent(focused))
                    }
                    if (res.isFailure)
                        showPlatformToast(R.string.msg_files_quick_share_error)
                }
                USE_AS -> {
                    val res = runCatching {
                        resolver.startActivity(WallpaperIntent(current!!.mediaUri))
                    }
                    if (res.isFailure) resolver.startActivity(FallbackWallpaperIntent(current!!.mediaUri))
                }
                EDIT_IN -> resolver.startActivity(EditInIntent(current!!.mediaUri))
                RENAME -> FileOps.rename(resolver, current ?: return@launch)
                ROTATE_LEFT, ROTATE_RIGHT ->
                    FileOps.rotate(resolver, current ?: return@launch, clockwise = value == ROTATE_RIGHT)
                MOVE, COPY -> {
                    val file = current ?: return@launch
                    val folders = provider.fetchFolders()
                    FileOps.moveOrCopy(resolver, listOf(file), value == MOVE, folders)
                }
                else -> error("Action not supported")
            }
        }
    }

    @Suppress("BuildListAdds")
    override val actions: List<Action> by derivedStateOf {
        buildList {
            if (source == SOURCE_BIN) {
                this += RESTORE; this += DELETE
                return@buildList
            }
            // Shown as buttons (the viewer shows the first 3): like, edit, delete.
            this += if (favourite) UN_STAR else STAR
            val image = current?.isImage == true
            // Edit (pen): photos open M Gallery's own editor (crop + draw, handled by the viewer
            // screen); videos go to another app.
            this += if (image) com.zs.gallery.crop.CROP else EDIT_IN
            this += DELETE
            // In the "⋮" menu.
            // Opened from somewhere else (a person, folder, map...): jump to it in the Photos grid.
            if (source != SOURCE_TIMELINE) this += SHOW_IN_PHOTOS
            if (!image) this += ADD_TO_PERSON
            this += SHARE
            this += QUICK_SHARE
            if (image) {
                // Handled by the viewer screen (opens the "who is it?" sheet).
                this += ADD_TO_PERSON
                this += ROTATE_LEFT
                this += ROTATE_RIGHT
                // Wallpaper only makes sense for images.
                this += USE_AS
            }
            this += MOVE
            this += COPY
            this += RENAME
            if (image) this += EDIT_IN
        }
    }

    // The first list waits for the opening (shared-element) animation to finish; later updates
    // (files changed while viewing) apply immediately.
    private var firstUpdate = true
    val onRequestUpdate: suspend (List<MediaFile>) -> Unit = { values ->
        if (firstUpdate) {
            firstUpdate = false
            delay(350)
        }
        lastValues = values
        data = if (removed.isEmpty()) values else values.filterNot { it.id in removed }
    }
    private var lastValues: List<MediaFile> = emptyList()

    override fun hide(id: Long) {
        removed += id
        data = data.filterNot { it.id == id }
    }

    override fun unhide(id: Long) {
        if (!removed.remove(id)) return
        val source = lastValues.ifEmpty { return }
        data = source.filterNot { it.id in removed }
    }

    override fun deleteFile(activity: android.app.Activity, id: Long) {
        if (source == SOURCE_BIN) delete(activity, id) else remove(activity, id)
    }

    // Deleting was declined or failed: the photo comes back.
    override fun onRemoveFailed(ids: LongArray) = ids.forEach(::unhide)

    init {
        // Reuse the list the grid already loaded (same order) instead of querying the whole
        // library again; only a short delay so the opening animation can finish first.
        val entry = MediaListCache.get(source, _args.third)
            ?.takeIf { list -> list.files.any { it.id == focused } }
        val cached = entry?.files
        val order = entry?.order ?: MediaOrder.NEWEST
        // Files as they were when the viewer opened: they keep their place in the list, so
        // renaming (or resizing) the photo on screen doesn't swap it for another one.
        val opened = cached?.associateBy { it.id }.orEmpty()
        if (cached != null) {
            firstUpdate = false
            viewModelScope.launch {
                delay(300)
                if (data.isEmpty()) { data = cached; lastValues = cached }
            }
        }
        @Suppress("NewApi")
        provider.observer(MediaProvider.EXTERNAL_CONTENT_URI)
            .debounceAfterFirst(300)
            // With a cached list the initial "load everything" emission isn't needed; later
            // emissions (files changed) still reload. Favourites also react to their own list.
            .drop(if (cached != null && source != SOURCE_FAV) 1 else 0)
            .let { stream ->
                when (source) {
                    SOURCE_FAV -> stream.combine(
                        preferences.observe(Settings.KEY_FAVOURITE_FILES).debounceAfterFirst(300),
                        transform = { _, ids ->
                            provider.fetchFiles(
                                ids = ids.toLongArray(),
                                order = MediaProvider.COLUMN_DATE_MODIFIED,
                                ascending = false
                            )
                        }
                    )

                    SOURCE_BIN -> stream.map { provider.fetchTrashedFiles() }
                    // One place on the map (falls back to everything if the set is gone).
                    com.zs.gallery.files.RouteFiles.SOURCE_IDS -> stream.map {
                        val ids = com.zs.gallery.files.PhotoSets.get(_args.third)
                        if (ids == null) provider.fetchFiles(order = MediaProvider.COLUMN_DATE_MODIFIED, ascending = false)
                        else provider.fetchFiles(ids = ids, order = MediaProvider.COLUMN_DATE_MODIFIED, ascending = false)
                    }
                    SOURCE_FOLDER -> stream.map {
                        provider.fetchFilesFromDirectory(
                            _args.third!!,
                            order = MediaProvider.COLUMN_DATE_MODIFIED,
                            ascending = false
                        )
                    }

                    else -> stream.map {
                        provider.fetchFiles(
                            order = MediaProvider.COLUMN_DATE_MODIFIED,
                            ascending = false
                        )
                    }
                }
            }
            // Same order as the grid, except the bin (by expiry).
            .map { values ->
                if (source == SOURCE_BIN) values
                else values.arrangedBy(order) { opened[it.id] ?: it }
            }
            // Load the list off the main thread.
            .flowOn(Dispatchers.Default)
            .onEach(onRequestUpdate)
            .catch { exception ->
                Log.d(TAG, "provider: ${exception.stackTraceToString()}")
                val action = report(exception.message ?: getText(R.string.msg_unknown_error))
            }
            .launchIn(viewModelScope)
    }
}
