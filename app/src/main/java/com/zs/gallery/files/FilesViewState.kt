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

package com.zs.gallery.files

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.app.Activity
import android.net.Uri
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.tween
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.SavedStateHandle
import com.zs.compose.theme.sharedElement
import com.zs.core.store.MediaFile
import com.zs.gallery.common.Action
import com.zs.gallery.common.Mapped
import com.zs.gallery.common.Route
import com.zs.gallery.common.SelectionTracker
import com.zs.gallery.files.RouteFiles.SOURCE_TIMELINE

fun RouteFolder(path: String) = RouteFiles(RouteFiles.SOURCE_FOLDER, path)
fun RouteLiked() = RouteFiles(RouteFiles.SOURCE_FAV)
fun RouteBin() = RouteFiles(RouteFiles.SOURCE_BIN)

/** All photos, to pick some and move/copy them into the new folder [relativePath]. */
fun RoutePickInto(relativePath: String) = RouteFiles(RouteFiles.SOURCE_PICK, relativePath)

private const val PARAM_ARG = "param_path"
private const val PARAM_SOURCE = "param_source"

object RouteFiles : Route {

    const val SOURCE_BIN = "source_bin"
    const val SOURCE_FAV = "source_fav"
    const val SOURCE_TIMELINE = "source_timeline"
    const val SOURCE_FOLDER = "source_folder"
    const val SOURCE_PICK = "source_pick"
    /** A fixed set of photos (e.g. one place on the map), see [PhotoSets]. */
    const val SOURCE_IDS = "source_ids"

    override val route: String = "$domain/{$PARAM_SOURCE}/{$PARAM_ARG}"

    /** Navigates to files of folder identified by [source] providing args*/
    operator fun invoke(source: String, key: String = ""): String =
        "$domain/${source}/${Uri.encode(key)}"

    @OptIn(ExperimentalSharedTransitionApi::class)
    private val DefaultBoundsTransform = BoundsTransform { _, _ -> tween(200) }

    /**
     * Generates a unique key for shared element transitions based on the given ID.
     * @param id ID to generate the key from.
     * @return The generated shared frame key.
     */
    @ExperimentalSharedTransitionApi
    fun sharedElement(id: Long) =
        Modifier.sharedElement("shared_frame_$id", boundsTransform = DefaultBoundsTransform, zIndexInOverlay = 0.1f)
}

operator fun SavedStateHandle.get(route: RouteFiles) =
// FixMe: This is a workaround for a potential issue where navigation arguments
//       might not be null as expected when navigating without explicit arguments.
//       Investigate why the arguments are sometimes populated with keys
//       instead of being null. This `takeIf` ensures that we only use the
//       arguments if they don't seem to be the default placeholder keys.
//       A more robust solution would be to understand and fix the root cause
    //       of this behavior in the navigation logic.
    (get<String>(PARAM_SOURCE)?.takeIf { it.contains(PARAM_SOURCE) == false }
        ?: SOURCE_TIMELINE) to get<String>(PARAM_ARG)?.takeIf { it.contains(PARAM_ARG) == false }

/**
 * Represents the state of the files screen.
 * @property meta title and icon of the screen.
 *
 */
/** What the grid shows. */
enum class MediaFilter { ALL, PHOTOS, VIDEOS, SCREENSHOTS }

/** How the grid is ordered (and grouped). */
enum class MediaOrder {
    NEWEST, OLDEST, LARGEST, NAME_ASC, NAME_DESC;

    /** Sections are days (rather than sizes or first letters). */
    val byDate get() = this == NEWEST || this == OLDEST
}

interface FilesViewState : SelectionTracker {

    /** The main Photos grid (not a folder, favourites, ...). */
    val isTimeline: Boolean get() = false

    /** Picking photos for a new folder: a tap selects instead of opening the photo. */
    val pickMode: Boolean get() = false

    /** Whether this screen offers the filter/sort bar (not in the recycle bin). */
    val supportsFilters: Boolean

    /** Current filter / order; changing them regroups the grid. */
    var filter: MediaFilter
    var order: MediaOrder

    /** The order the shown [data] is really in; follows [order] once the list is rearranged. */
    val shownOrder: MediaOrder

    /** If icon is null use app icon. */
    val meta: Pair<ImageVector?, CharSequence>

    /**
     * Represents the data associated with this screen.
     */
    val data: Mapped<MediaFile>?

    /** The list of actions supported by screen.*/
    val actions: List<Action>

    /** Executes the [value] using the [resolver]*/
    fun onRequest(value: Action, resolver: Activity)

    /** @return the navigation route for the [id]*/
    fun direction(id: Long): String

    /** Number of selected items (cheap; doesn't copy the selection). */
    val selectedCount: Int

    /** O(1) check whether the item with [id] is selected. */
    /** Whether the photo is liked (shows a small yellow star on its tile). */
    fun isFavourite(id: Long): Boolean = false

    fun isSelected(id: Long): Boolean

    /** Selects ([value] = true) or deselects all [ids] in one go; used by drag-to-select. */
    fun setSelected(ids: Collection<Long>, value: Boolean)
}


/**
 * Sets of photo ids handed to the viewer (e.g. one place on the map), so swiping stays within
 * that set instead of running into the rest of the timeline.
 */
object PhotoSets {
    private val sets = HashMap<String, LongArray>()
    fun put(ids: LongArray): String {
        val key = "${ids.firstOrNull() ?: 0}_${ids.size}_${ids.contentHashCode()}"
        synchronized(sets) { sets[key] = ids }
        return key
    }
    fun get(key: String?): LongArray? = key?.let { synchronized(sets) { sets[it] } }
}


/** "Show in Photos" from the viewer: the Photos grid scrolls to this photo and marks it. */
object TimelineJump {
    var target by androidx.compose.runtime.mutableStateOf<Long?>(null)
    var highlight by androidx.compose.runtime.mutableStateOf<Long?>(null)
}
