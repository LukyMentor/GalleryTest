/*
 * Personal-build additions.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 */

package com.zs.gallery.viewer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.zs.compose.theme.AppTheme
import com.zs.compose.theme.Icon
import com.zs.compose.theme.text.Label
import com.zs.gallery.common.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.EnumMap
import kotlin.math.max

/**
 * QR codes, Data Matrix and barcodes in a photo: found on the phone (ZXing, no internet),
 * shown as a chip in the viewer; tap it to read / copy them.
 */
object Codes {

    /** One code found in a photo. [gs1]: "(01) 0123…  (17) 271231" when it's a GS1 code. */
    class Code(val format: String, val text: String, val gs1: String?)

    private val cache = object : android.util.LruCache<String, List<Code>>(300) {}

    fun cached(key: String): List<Code>? = cache.get(key)

    /** Bumped when codes are added by a long-press, so the viewer shows them. */
    var version by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** The photo whose codes sheet should open (after a long-press found something). */
    var openFor by androidx.compose.runtime.mutableStateOf<String?>(null)

    /**
     * Long-press on a zoomed-in photo: reads the area around the finger ([tapRect]) at full
     * resolution, then the whole visible part ([visibleRect]). Both are 0..1 fractions of the
     * photo as shown (upright). Found codes are added to the photo's list; returns the new ones.
     */
    suspend fun scanArea(
        context: Context, uri: Uri, key: String,
        tapRect: android.graphics.RectF, visibleRect: android.graphics.RectF,
    ): List<Code> {
        val found = withContext(Dispatchers.Default) {
            runCatching {
                for (area in listOf(tapRect, visibleRect)) {
                    val bitmap = region(context, uri, area) ?: continue
                    try {
                        var results = read(bitmap)
                        if (results.isEmpty()) {
                            val turned = Bitmap.createBitmap(
                                bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(90f) }, false
                            )
                            results = read(turned)
                            turned.recycle()
                        }
                        if (results.isNotEmpty()) return@runCatching results.distinctBy { it.text }.map(::toCode)
                    } finally {
                        bitmap.recycle()
                    }
                }
                emptyList()
            }.getOrDefault(emptyList())
        }
        if (found.isNotEmpty()) {
            val all = ((cache.get(key) ?: emptyList()) + found).distinctBy { it.text }
            cache.put(key, all)
            withContext(Dispatchers.Main) { version++ }
        }
        return found
    }

    /** Part of the photo ([area] as 0..1 of the upright photo), at full detail, upright. */
    private fun region(context: Context, uri: Uri, area: android.graphics.RectF): Bitmap? {
        val resolver = context.contentResolver
        val degrees = runCatching {
            resolver.openInputStream(uri)?.use { androidx.exifinterface.media.ExifInterface(it).rotationDegrees }
        }.getOrNull() ?: 0
        // Upright (as shown) -> as stored in the file.
        fun raw(u: Float, v: Float): Pair<Float, Float> = when (degrees) {
            90 -> v to 1f - u
            180 -> 1f - u to 1f - v
            270 -> 1f - v to u
            else -> u to v
        }
        val (ax, ay) = raw(area.left, area.top)
        val (bx, by) = raw(area.right, area.bottom)
        val rx0 = minOf(ax, bx).coerceIn(0f, 1f); val rx1 = maxOf(ax, bx).coerceIn(0f, 1f)
        val ry0 = minOf(ay, by).coerceIn(0f, 1f); val ry1 = maxOf(ay, by).coerceIn(0f, 1f)
        if (rx1 - rx0 <= 0f || ry1 - ry0 <= 0f) return null

        val decoded: Bitmap = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                @Suppress("DEPRECATION")
                val decoder = if (Build.VERSION.SDK_INT >= 31) android.graphics.BitmapRegionDecoder.newInstance(input)
                else android.graphics.BitmapRegionDecoder.newInstance(input, false)
                try {
                    val w = decoder!!.width; val h = decoder.height
                    val rect = android.graphics.Rect(
                        (rx0 * w).toInt(), (ry0 * h).toInt(),
                        (rx1 * w).toInt().coerceAtLeast((rx0 * w).toInt() + 1),
                        (ry1 * h).toInt().coerceAtLeast((ry0 * h).toInt() + 1)
                    )
                    var sample = 1
                    while (max(rect.width(), rect.height()) / sample > 2600) sample *= 2
                    decoder.decodeRegion(rect, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                } finally {
                    decoder?.recycle()
                }
            }
        }.getOrNull() ?: run {
            // Formats without region decoding: decode it all (upright) and cut the piece out.
            val full = decode(context, uri, 4000) ?: return null
            val x0 = (area.left.coerceIn(0f, 1f) * full.width).toInt()
            val y0 = (area.top.coerceIn(0f, 1f) * full.height).toInt()
            val x1 = (area.right.coerceIn(0f, 1f) * full.width).toInt().coerceAtLeast(x0 + 1).coerceAtMost(full.width)
            val y1 = (area.bottom.coerceIn(0f, 1f) * full.height).toInt().coerceAtLeast(y0 + 1).coerceAtMost(full.height)
            val piece = Bitmap.createBitmap(full, x0, y0, x1 - x0, y1 - y0)
            if (piece !== full) full.recycle()
            return upscaled(piece)
        }
        // Stored sideways: turn it upright (barcodes read best lying flat, as on screen).
        val upright = if (degrees == 0) decoded else Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(degrees.toFloat()) }, true
        ).also { if (it !== decoded) decoded.recycle() }
        return upscaled(upright)
    }

    /** Tiny crops read better a bit bigger. */
    private fun upscaled(b: Bitmap): Bitmap {
        val side = max(b.width, b.height)
        if (side >= 700) return b
        val f = (1000f / side).coerceAtMost(4f)
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt(), (b.height * f).toInt(), true)
            .also { if (it !== b) b.recycle() }
    }

    /** Codes in the photo at [uri] ([key] = id + modified time, for the cache). */
    suspend fun scan(context: Context, uri: Uri, key: String): List<Code> {
        cache.get(key)?.let { return it }
        val found = withContext(Dispatchers.Default) {
            runCatching { find(context, uri) }.getOrDefault(emptyList())
        }
        cache.put(key, found)
        return found
    }

    private fun find(context: Context, uri: Uri): List<Code> {
        // Most codes show up at a moderate size; small ones in big photos need more pixels.
        for (side in intArrayOf(1600, 2800)) {
            val bitmap = decode(context, uri, side) ?: return emptyList()
            try {
                var results = read(bitmap)
                // Barcodes (1D) are only read lying flat: try the photo turned too.
                if (results.isEmpty()) {
                    val turned = Bitmap.createBitmap(
                        bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(90f) }, false
                    )
                    results = read(turned)
                    turned.recycle()
                }
                if (results.isNotEmpty()) return results.distinctBy { it.text }.map(::toCode)
                // Already at full size: no point trying bigger.
                if (max(bitmap.width, bitmap.height) < side) break
            } finally {
                bitmap.recycle()
            }
        }
        return emptyList()
    }

    private fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = maxSide.toFloat() / max(w, h)
            if (scale < 1f) decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
        }
    }.getOrNull()

    private val hints: Map<DecodeHintType, Any> = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
        put(DecodeHintType.TRY_HARDER, true)
        put(DecodeHintType.ALSO_INVERTED, true)
        put(DecodeHintType.POSSIBLE_FORMATS, BarcodeFormat.entries.toList())
    }

    private fun read(bitmap: Bitmap): List<Result> {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels)))
        val out = ArrayList<Result>()
        // Several QR codes at once.
        runCatching { out += QRCodeMultiReader().decodeMultiple(image, hints) }
        // Everything else (and more than one): looks in parts of the photo too.
        runCatching {
            val reader = MultiFormatReader().apply { setHints(hints) }
            out += GenericMultipleBarcodeReader(reader).decodeMultiple(image, hints)
        }
        return out
    }

    private fun toCode(r: Result): Code {
        val id = r.resultMetadata?.get(ResultMetadataType.SYMBOLOGY_IDENTIFIER) as? String
        val isGs1 = id in setOf("]d2", "]Q3", "]C1", "]e0", "]J1") || r.text.contains('\u001D')
        val name = when (r.barcodeFormat) {
            BarcodeFormat.QR_CODE -> "QR"
            BarcodeFormat.DATA_MATRIX -> "Data Matrix"
            BarcodeFormat.AZTEC -> "Aztec"
            BarcodeFormat.PDF_417 -> "PDF417"
            BarcodeFormat.MAXICODE -> "MaxiCode"
            BarcodeFormat.EAN_13 -> "EAN-13"
            BarcodeFormat.EAN_8 -> "EAN-8"
            BarcodeFormat.UPC_A -> "UPC-A"
            BarcodeFormat.UPC_E -> "UPC-E"
            BarcodeFormat.CODE_128 -> "Code 128"
            BarcodeFormat.CODE_39 -> "Code 39"
            BarcodeFormat.CODE_93 -> "Code 93"
            BarcodeFormat.ITF -> "ITF"
            BarcodeFormat.CODABAR -> "Codabar"
            BarcodeFormat.RSS_14 -> "GS1 DataBar"
            BarcodeFormat.RSS_EXPANDED -> "GS1 DataBar Expanded"
            else -> r.barcodeFormat.name
        }
        val format = if (isGs1 && !name.startsWith("GS1")) "GS1 $name" else name
        return Code(format, r.text, if (isGs1) gs1(r.text) else null)
    }

    // ---------------------------------------------------------------------------------------------
    // GS1: "(01)09506000134352(17)271231(10)ABC" from the raw data (FNC1 = GS separators).
    // ---------------------------------------------------------------------------------------------

    /** How many digits the AI starting with these two digits has. */
    private fun aiLength(two: Int): Int = when (two) {
        in 0..2, in 10..30, 37, in 90..99 -> 2
        in 31..36, 43, in 70..72, in 80..82 -> 4
        in 40..42 -> 3
        else -> 2
    }

    /** Data length of AIs with a fixed length (by the AI's first two digits); null = variable. */
    private fun fixedLength(two: Int): Int? = when (two) {
        0 -> 18
        1, 2, 3 -> 14
        4 -> 16
        in 11..19 -> 6
        20 -> 2
        in 31..36 -> 6
        41 -> 13
        else -> null
    }

    private fun gs1(raw: String): String? = runCatching {
        val s = raw.trimStart('\u001D')
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\u001D') { i++; continue }
            val two = s.substring(i, i + 2).toInt()
            val aiLen = aiLength(two)
            val ai = s.substring(i, i + aiLen)
            require(ai.all { it.isDigit() })
            i += aiLen
            val fixed = fixedLength(two)
            val end = if (fixed != null) (i + fixed).coerceAtMost(s.length)
            else s.indexOf('\u001D', i).let { if (it < 0) s.length else it }
            out.append('(').append(ai).append(')').append(s, i, end)
            i = end
        }
        out.toString().takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun copy(context: Context, text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Code", text))
        // Android 13+ shows its own "Copied" bubble.
        if (Build.VERSION.SDK_INT < 33)
            Toast.makeText(context, tr("Copied", "Zkopírováno"), Toast.LENGTH_SHORT).show()
    }
}

/** "QR", "Data Matrix", "3 codes" - the chip in the viewer. */
private fun chipLabel(codes: List<Codes.Code>): String = when (codes.size) {
    1 -> codes[0].format.let { if (it == "QR" || it == "GS1 QR") "$it ${tr("code", "kód")}" else it }
    in 2..4 -> tr("${codes.size} codes", "${codes.size} kódy")
    else -> tr("${codes.size} codes", "${codes.size} kódů")
}

@Composable
internal fun CodeChip(codes: List<Codes.Code>, visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = visible && codes.isNotEmpty(),
        enter = fadeIn() + scaleIn(initialScale = 0.85f),
        exit = fadeOut() + scaleOut(targetScale = 0.85f),
        modifier = modifier
    ) {
        val colors = AppTheme.colors
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                .clickable(onClick = onClick)
                .padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
        ) {
            Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
            Label(chipLabel(codes), color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** The codes in the photo, each with Copy (and Open for links, "(AI)" text for GS1). */
@Composable
internal fun CodesSheet(codes: List<Codes.Code>, visible: Boolean, onDismiss: () -> Unit) {
    if (visible) BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            )
        }
        AnimatedVisibility(
            visible,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val colors = AppTheme.colors
            var drag by remember { mutableFloatStateOf(0f) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationY = drag.coerceAtLeast(0f) }
                    .background(colors.background(2.dp), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .clickable(remember { MutableInteractionSource() }, indication = null) { }
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 12.dp)
            ) {
                // Grab handle: pull down to close.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = { if (drag > 120f) onDismiss(); drag = 0f },
                                onDragCancel = { drag = 0f },
                                onVerticalDrag = { _, dy -> drag += dy }
                            )
                        }
                        .padding(top = 10.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(width = 36.dp, height = 4.dp)
                            .background(colors.onBackground.copy(alpha = 0.3f), CircleShape)
                    )
                }
                Label(
                    if (codes.size == 1) tr("Code in this photo", "Kód na fotce") else tr("Codes in this photo", "Kódy na fotce"),
                    style = AppTheme.typography.title2, fontWeight = FontWeight.SemiBold,
                    color = colors.onBackground,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp)
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                ) {
                    for (code in codes) CodeCard(code, onCopy = { Codes.copy(context, it) })
                }
            }
        }
    }
}

@Composable
private fun CodeCard(code: Codes.Code, onCopy: (String) -> Unit) {
    val colors = AppTheme.colors
    val context = LocalContext.current
    // FNC1 / GS separators made visible.
    val shown = code.text.replace("\u001D", "⟨GS⟩")
    val link = code.text.trim().takeIf {
        it.startsWith("http://", true) || it.startsWith("https://", true)
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background(4.dp), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Label(code.format, style = AppTheme.typography.label3, color = colors.accent, fontWeight = FontWeight.SemiBold)
        SelectionContainer {
            Label(
                code.gs1 ?: shown,
                color = colors.onBackground,
                style = if (code.gs1 != null) AppTheme.typography.body1.copy(fontFamily = FontFamily.Monospace)
                else AppTheme.typography.body1,
                maxLines = 12
            )
        }
        if (code.gs1 != null)
            Label(
                shown, style = AppTheme.typography.label3.copy(fontFamily = FontFamily.Monospace),
                color = colors.onBackground.copy(alpha = 0.55f), maxLines = 4
            )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (code.gs1 != null) {
                com.zs.gallery.files.FilterChip(tr("Copy (AI)", "Kopírovat (AI)"), true) { onCopy(code.gs1) }
                com.zs.gallery.files.FilterChip(tr("Copy raw", "Kopírovat surově"), false) { onCopy(code.text) }
            } else
                com.zs.gallery.files.FilterChip(tr("Copy", "Kopírovat"), true) { onCopy(code.text) }
            if (link != null)
                com.zs.gallery.files.FilterChip(tr("Open link", "Otevřít odkaz"), false) {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(link))
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
        }
        Spacer(Modifier.size(0.dp))
    }
}
