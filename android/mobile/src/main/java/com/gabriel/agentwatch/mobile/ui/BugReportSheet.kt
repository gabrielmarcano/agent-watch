package com.gabriel.agentwatch.mobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gabriel.agentwatch.mobile.R
import com.gabriel.agentwatch.network.BugReportAttachment
import com.gabriel.agentwatch.network.RelayRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/** In-memory screenshot captured when Android's ScreenCaptureCallback fires. */
data class CapturedScreenshot(
    val id: Long = System.nanoTime(),
    val bitmap: Bitmap
)

sealed interface BugReportMedia {
    val id: String

    data class ImageItem(
        override val id: String = UUID.randomUUID().toString(),
        val bitmap: Bitmap
    ) : BugReportMedia

    data class VideoItem(
        override val id: String = UUID.randomUUID().toString(),
        val uri: Uri,
        val displayName: String,
        val contentType: String,
        val sizeBytes: Long
    ) : BugReportMedia
}

private const val MAX_ATTACHMENTS = 3
private const val MAX_REPORT_BYTES = 24L * 1024L * 1024L // stay safely inside relay's 25 MiB cap
private const val MAX_IMAGE_DIM = 1600
private const val SCREENSHOT_BANNER_TIMEOUT_MS = 6_000L

/**
 * Binance-style floating prompt shown for 6 seconds when the owner takes a system screenshot
 * while the app is open. Tapping Report opens [BugReportSheet] with the screenshot pre-attached.
 */
@Composable
fun ScreenshotReportBanner(
    captured: CapturedScreenshot?,
    visible: Boolean,
    onReport: (CapturedScreenshot) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(captured?.id, visible) {
        if (captured != null && visible) {
            delay(SCREENSHOT_BANNER_TIMEOUT_MS)
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = captured != null && visible,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = modifier
    ) {
        val shot = captured ?: return@AnimatedVisibility
        val imageBitmap = remember(shot.id) { shot.bitmap.asImageBitmap() }
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 36.dp, height = 52.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.bug_report_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.bug_report_banner_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(onClick = { onReport(shot) }) {
                    Text(stringResource(R.string.bug_report_banner_action))
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.cancel_prompt),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BugReportSheet(
    initialScreenshot: Bitmap?,
    contextJsonProvider: () -> String,
    onDismiss: () -> Unit,
    onSubmitted: (String) -> Unit
) {
    val context = LocalContext.current
    val mediaErrorText = stringResource(R.string.bug_report_media_error)
    val sendFailedText = stringResource(R.string.bug_report_send_failed)
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var note by remember { mutableStateOf("") }
    var attachments by remember {
        mutableStateOf<List<BugReportMedia>>(
            if (initialScreenshot != null) listOf(BugReportMedia.ImageItem(bitmap = initialScreenshot)) else emptyList()
        )
    }
    var annotatingId by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACHMENTS)
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        errorText = null
        scope.launch {
            val remaining = MAX_ATTACHMENTS - attachments.size
            if (remaining <= 0) return@launch
            val added = withContext(Dispatchers.IO) {
                uris.take(remaining).mapNotNull { uri -> loadPickedMedia(context, uri) }
            }
            if (added.isEmpty()) {
                errorText = mediaErrorText
            } else {
                attachments = (attachments + added).take(MAX_ATTACHMENTS)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!submitting) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.bug_report_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            // Attachments strip (tap image to annotate, x to remove, + to pick image/video)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                attachments.forEach { item ->
                    when (item) {
                        is BugReportMedia.ImageItem -> {
                            val img = remember(item.id, item.bitmap) { item.bitmap.asImageBitmap() }
                            Box(
                                modifier = Modifier
                                    .size(width = 76.dp, height = 96.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                    .clickable(enabled = !submitting) { annotatingId = item.id }
                            ) {
                                Image(
                                    bitmap = img,
                                    contentDescription = stringResource(R.string.bug_report_annotate_hint),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(4.dp)
                                        .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                                        .padding(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Edit,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.65f))
                                        .clickable(enabled = !submitting) {
                                            attachments = attachments.filterNot { it.id == item.id }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        is BugReportMedia.VideoItem -> {
                            Box(
                                modifier = Modifier
                                    .size(width = 76.dp, height = 96.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(6.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Videocam,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = item.displayName,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.65f))
                                        .clickable(enabled = !submitting) {
                                            attachments = attachments.filterNot { it.id == item.id }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (attachments.size < MAX_ATTACHMENTS) {
                    Box(
                        modifier = Modifier
                            .size(width = 76.dp, height = 96.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .clickable(enabled = !submitting) {
                                mediaPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Filled.AddPhotoAlternate,
                                contentDescription = stringResource(R.string.bug_report_add_media),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.bug_report_add_media),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (attachments.any { it is BugReportMedia.ImageItem }) {
                Text(
                    text = stringResource(R.string.bug_report_annotate_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text(stringResource(R.string.bug_report_note_label)) },
                placeholder = { Text(stringResource(R.string.bug_report_note_placeholder)) },
                enabled = !submitting,
                minLines = 2,
                maxLines = 5,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    autoCorrectEnabled = true,
                    keyboardType = KeyboardType.Text
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = stringResource(R.string.bug_report_context_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (errorText != null) {
                Text(
                    text = errorText!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss, enabled = !submitting) {
                    Text(stringResource(R.string.cancel_prompt))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = !submitting && (note.isNotBlank() || attachments.isNotEmpty()),
                    onClick = {
                        submitting = true
                        errorText = null
                        scope.launch {
                            val prepared = withContext(Dispatchers.IO) {
                                prepareAttachments(context, attachments)
                            }
                            if (prepared.isFailure) {
                                submitting = false
                                errorText = prepared.exceptionOrNull()?.message ?: mediaErrorText
                                return@launch
                            }
                            val ctxJson = contextJsonProvider()
                            val res = RelayRepository.submitBugReport(
                                note = note.trim(),
                                contextJson = ctxJson,
                                attachments = prepared.getOrThrow()
                            )
                            submitting = false
                            res.fold(
                                onSuccess = { resp -> onSubmitted(resp.id) },
                                onFailure = { err ->
                                    errorText = err.message ?: sendFailedText
                                }
                            )
                        }
                    }
                ) {
                    if (submitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.bug_report_send))
                }
            }
        }
    }

    val targetImage = attachments.filterIsInstance<BugReportMedia.ImageItem>().find { it.id == annotatingId }
    if (targetImage != null) {
        ImageAnnotationDialog(
            bitmap = targetImage.bitmap,
            onDismiss = { annotatingId = null },
            onSave = { edited ->
                attachments = attachments.map { item ->
                    if (item.id == targetImage.id) BugReportMedia.ImageItem(id = item.id, bitmap = edited) else item
                }
                annotatingId = null
            }
        )
    }
}

/**
 * Lightweight native Compose freehand annotation editor: draw red circles/arrows directly on a
 * screenshot with Undo and Save (strokes are baked into a copy of the bitmap).
 */
@Composable
private fun ImageAnnotationDialog(
    bitmap: Bitmap,
    onDismiss: () -> Unit,
    onSave: (Bitmap) -> Unit
) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var activeStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val aspect = remember(bitmap) { bitmap.width.toFloat() / max(1, bitmap.height).toFloat() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color.Black,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.cancel_prompt), color = Color.White)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) },
                            enabled = strokes.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.bug_report_undo),
                                tint = if (strokes.isNotEmpty()) Color.White else Color.Gray
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Button(
                            onClick = {
                                val baked = bakeStrokesOnBitmap(bitmap, strokes.toList())
                                onSave(baked)
                            }
                        ) {
                            Text(stringResource(R.string.bug_report_done))
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .aspectRatio(aspect)
                            .onSizeChanged { canvasSize = it }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        if (canvasSize.width > 0 && canvasSize.height > 0) {
                                            activeStroke = listOf(
                                                Offset(
                                                    (offset.x / canvasSize.width).coerceIn(0f, 1f),
                                                    (offset.y / canvasSize.height).coerceIn(0f, 1f)
                                                )
                                            )
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        if (canvasSize.width > 0 && canvasSize.height > 0) {
                                            val pt = Offset(
                                                (change.position.x / canvasSize.width).coerceIn(0f, 1f),
                                                (change.position.y / canvasSize.height).coerceIn(0f, 1f)
                                            )
                                            activeStroke = activeStroke + pt
                                        }
                                    },
                                    onDragEnd = {
                                        if (activeStroke.size >= 2) {
                                            strokes.add(activeStroke)
                                        }
                                        activeStroke = emptyList()
                                    },
                                    onDragCancel = { activeStroke = emptyList() }
                                )
                            }
                    ) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                            val strokeWidth = max(4f, size.minDimension * 0.012f)
                            val all = if (activeStroke.size >= 2) strokes + listOf(activeStroke) else strokes
                            all.forEach { pts ->
                                val path = androidx.compose.ui.graphics.Path().apply {
                                    moveTo(pts.first().x * size.width, pts.first().y * size.height)
                                    pts.drop(1).forEach { p ->
                                        lineTo(p.x * size.width, p.y * size.height)
                                    }
                                }
                                drawPath(
                                    path = path,
                                    color = Color(0xFFFF3B30),
                                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun bakeStrokesOnBitmap(source: Bitmap, normalizedStrokes: List<List<Offset>>): Bitmap {
    if (normalizedStrokes.isEmpty()) return source
    val copy = source.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(copy)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(255, 59, 48)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = max(6f, minOf(copy.width, copy.height) * 0.012f)
    }
    normalizedStrokes.forEach { pts ->
        if (pts.size < 2) return@forEach
        val path = Path().apply {
            moveTo(pts.first().x * copy.width, pts.first().y * copy.height)
            pts.drop(1).forEach { p -> lineTo(p.x * copy.width, p.y * copy.height) }
        }
        canvas.drawPath(path, paint)
    }
    return copy
}

private fun loadPickedMedia(context: Context, uri: Uri): BugReportMedia? {
    val mime = context.contentResolver.getType(uri)?.lowercase() ?: return null
    if (mime.startsWith("image/")) {
        val stream = context.contentResolver.openInputStream(uri) ?: return null
        val bmp = stream.use { BitmapFactory.decodeStream(it) } ?: return null
        return BugReportMedia.ImageItem(bitmap = downscaleBitmap(bmp, MAX_IMAGE_DIM))
    }
    if (mime == "video/mp4" || mime == "video/webm") {
        var name = "video.mp4"
        var size = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) c.getString(nameIdx)?.let { name = it }
                if (sizeIdx >= 0) size = c.getLong(sizeIdx)
            }
        }
        return BugReportMedia.VideoItem(
            uri = uri,
            displayName = name,
            contentType = mime,
            sizeBytes = size
        )
    }
    return null
}

private fun downscaleBitmap(bmp: Bitmap, maxDim: Int): Bitmap {
    val longest = max(bmp.width, bmp.height)
    if (longest <= maxDim) return bmp
    val scale = maxDim.toFloat() / longest.toFloat()
    return Bitmap.createScaledBitmap(
        bmp,
        max(1, (bmp.width * scale).roundToInt()),
        max(1, (bmp.height * scale).roundToInt()),
        true
    )
}

private fun prepareAttachments(context: Context, items: List<BugReportMedia>): Result<List<BugReportAttachment>> {
    val out = mutableListOf<BugReportAttachment>()
    var totalBytes = 0L
    items.take(MAX_ATTACHMENTS).forEachIndexed { idx, item ->
        when (item) {
            is BugReportMedia.ImageItem -> {
                val scaled = downscaleBitmap(item.bitmap, MAX_IMAGE_DIM)
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                val bytes = baos.toByteArray()
                totalBytes += bytes.size
                if (totalBytes > MAX_REPORT_BYTES) {
                    return Result.failure(IllegalArgumentException("Attachments exceed 25 MiB limit"))
                }
                out += BugReportAttachment(
                    filename = "image-${idx + 1}.jpg",
                    contentType = "image/jpeg",
                    bytes = bytes
                )
            }

            is BugReportMedia.VideoItem -> {
                if (item.sizeBytes > MAX_REPORT_BYTES) {
                    return Result.failure(IllegalArgumentException("Video exceeds 25 MiB limit"))
                }
                val bytes = context.contentResolver.openInputStream(item.uri)?.use { it.readBytes() }
                    ?: return Result.failure(IllegalArgumentException("Could not read selected video"))
                totalBytes += bytes.size
                if (totalBytes > MAX_REPORT_BYTES) {
                    return Result.failure(IllegalArgumentException("Attachments exceed 25 MiB limit"))
                }
                val ext = if (item.contentType == "video/webm") "webm" else "mp4"
                out += BugReportAttachment(
                    filename = "video-${idx + 1}.$ext",
                    contentType = item.contentType,
                    bytes = bytes
                )
            }
        }
    }
    return Result.success(out)
}
