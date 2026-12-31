/*
 * Personal-build additions.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 */

package com.zs.gallery.files

import android.icu.text.AlphabeticIndex
import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import com.zs.core.store.MediaFile
import com.zs.core.store.sortedForTimeline
import java.util.Locale

/** File name without its extension. */
private val MediaFile.baseName: String
    get() = name.lastIndexOf('.').let { if (it > 0) name.substring(0, it) else name }

/**
 * Sorts the list for the grid and the viewer. Equal items stay newest first.
 *
 * @param by the file whose properties decide the place of each item; the viewer passes the file
 *   as it was when first shown, so a photo renamed there doesn't jump away under the finger.
 */
internal fun List<MediaFile>.arrangedBy(
    order: MediaOrder,
    by: (MediaFile) -> MediaFile = { it },
): List<MediaFile> = when (order) {
    MediaOrder.NEWEST -> sortedForTimeline()
    MediaOrder.OLDEST -> sortedBy { by(it).timelineDate }
    MediaOrder.LARGEST -> sortedByDescending { by(it).size }
    MediaOrder.NAME_ASC, MediaOrder.NAME_DESC -> {
        // The language's own alphabet, upper/lower case together, and numbers by value
        // (IMG_2 before IMG_10). Sort keys are made once per file, not once per comparison.
        val collator = Collator.getInstance(Locale.getDefault())
        (collator as? RuleBasedCollator)?.numericCollation = true
        val keyed = sortedForTimeline().map { collator.getCollationKey(by(it).baseName) to it }
        val sorted =
            if (order == MediaOrder.NAME_ASC) keyed.sortedBy { it.first }
            else keyed.sortedByDescending { it.first }
        sorted.map { it.second }
    }
}

/** Groups a list sorted by name under its first letters: "#", "0–9", "A", "B", ... */
internal fun List<MediaFile>.groupedByInitial(): Map<CharSequence, List<MediaFile>> {
    val index = AlphabeticIndex<Any>(Locale.getDefault())
        .addLabels(Locale.ENGLISH)
        .buildImmutableIndex()
    val result = LinkedHashMap<CharSequence, MutableList<MediaFile>>()
    for (file in this) {
        val bucket = index.getBucket(index.getBucketIndex(file.name))
        val label = when (bucket.labelType) {
            AlphabeticIndex.Bucket.LabelType.NORMAL -> bucket.label
            // Before the first letter: digits and symbols.
            AlphabeticIndex.Bucket.LabelType.UNDERFLOW ->
                if (file.name.firstOrNull()?.isDigit() == true) "0–9" else "#"
            // Other alphabets.
            else -> "…"
        }
        result.getOrPut(label) { ArrayList() } += file
    }
    return result
}
