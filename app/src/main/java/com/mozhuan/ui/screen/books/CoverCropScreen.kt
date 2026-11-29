package com.mozhuan.ui.screen.books

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mozhuan.system.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 封面裁剪屏：用户从相册选图后进入此屏，在固定 3:4（600:800）的裁剪框内
 * 拖动平移 / 双指缩放调整构图，确认后输出 600×800 的 Bitmap。
 *
 * 不再要求原图必须是 600×800，任意尺寸图片都可裁剪后使用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverCropScreen(
    imageUri: Uri,
    onConfirm: (Bitmap) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var image by remember(imageUri) { mutableStateOf<Bitmap?>(null) }
    var loadError by remember(imageUri) { mutableStateOf<String?>(null) }
    // 用 State 对象而不是普通变量：手势回调在 pointerInput 里只捕获一次，
    // 必须读 State.current 才能拿到最新值，否则拖动/缩放会一直从初始值算。
    val scaleState = remember(imageUri) { mutableStateOf(1f) }
    val offsetState = remember(imageUri) { mutableStateOf(Offset.Zero) }
    var framePx by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(imageUri) {
        scaleState.value = 1f
        offsetState.value = Offset.Zero
        loadError = null
        val bmp = withContext(Dispatchers.IO) {
            runCatching { decodeSampled(context, imageUri, MAX_DECODE_DIM) }
                .onFailure { loadError = it.message ?: "无法读取所选图片" }
                .getOrNull()
        }
        image = bmp
    }

    BackHandler(onBack = onCancel)

    val surface = Color(0xFF101010)
    Column(modifier = Modifier.fillMaxSize().background(surface)) {
        TopAppBar(
            title = { Text("裁剪封面", color = Color.White) },
            navigationIcon = {
                IconButton(onClick = onCancel) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = surface),
        )

        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            // 真正的 3:4 裁剪框：宽度优先，屏幕不够高时按高度反推。
            val frameWidth = minOf(maxWidth * 0.88f, maxHeight * 0.94f * 0.75f)
            val frameHeight = frameWidth / 0.75f

            val error = loadError
            when {
                error != null -> Text(
                    text = error,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(32.dp),
                )
                image == null -> CircularProgressIndicator(color = Color.White)
                else -> CropCanvas(
                    bitmap = image!!,
                    scaleState = scaleState,
                    offsetState = offsetState,
                    onFrameSize = { framePx = it },
                    modifier = Modifier
                        .width(frameWidth)
                        .height(frameHeight)
                        .clip(RoundedCornerShape(2.dp)),
                )
            }
        }

        Text(
            text = "拖动调整位置，双指缩放裁剪范围",
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        )
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) { Text("取消", color = Color.White) }
            Button(
                onClick = {
                    val src = image ?: return@Button
                    if (framePx.width <= 0 || framePx.height <= 0) {
                        Toast.makeText(context, "裁剪区域还没准备好，请稍后重试", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    val cropped = runCatching {
                        cropToCover(src, framePx, scaleState.value, offsetState.value)
                    }.onFailure {
                        AppLog.error("裁剪封面失败：${it.javaClass.simpleName}: ${it.message}")
                        Toast.makeText(context, "裁剪失败：${it.message}", Toast.LENGTH_LONG).show()
                    }.getOrNull() ?: return@Button
                    AppLog.info("裁剪封面：输出 ${cropped.width}x${cropped.height}，提交保存")
                    onConfirm(cropped)
                },
                enabled = image != null,
            ) { Text("确认使用") }
        }
    }
}

/**
 * 裁剪画布：尺寸即裁剪框尺寸，内部按「铺满裁剪框」的基准缩放绘制，
 * 手指拖动改变偏移、双指捏合改变 [scaleState]，两者都会被限制在有效范围内。
 */
@Composable
private fun CropCanvas(
    bitmap: Bitmap,
    scaleState: MutableState<Float>,
    offsetState: MutableState<Offset>,
    onFrameSize: (IntSize) -> Unit,
    modifier: Modifier = Modifier,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val frameState = remember { mutableStateOf(IntSize.Zero) }

    /** 把偏移限制在「图片始终盖满裁剪框」的范围内。 */
    fun clampOffset(o: Offset, s: Float, frame: IntSize): Offset {
        if (frame.width <= 0 || frame.height <= 0 || bitmap.width <= 0 || bitmap.height <= 0) {
            return Offset.Zero
        }
        val base = maxOf(
            frame.width.toFloat() / bitmap.width,
            frame.height.toFloat() / bitmap.height,
        )
        val total = base * s
        val maxX = maxOf(0f, (bitmap.width * total - frame.width) / 2f)
        val maxY = maxOf(0f, (bitmap.height * total - frame.height) / 2f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    Canvas(
        modifier = modifier
            .onSizeChanged {
                frameState.value = it
                onFrameSize(it)
            }
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    // 关键：在事件发生时从 State 读取最新值，才能正确累积。
                    val newScale = (scaleState.value * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                    scaleState.value = newScale
                    offsetState.value = clampOffset(
                        offsetState.value + pan,
                        newScale,
                        frameState.value,
                    )
                }
            },
    ) {
        val frame = frameState.value
        val frameW = frame.width.toFloat()
        val frameH = frame.height.toFloat()
        val s = scaleState.value
        val o = offsetState.value

        drawRect(Color(0xFF101010))

        val base = maxOf(frameW / image.width, frameH / image.height)
        val total = base * s
        clipRect(0f, 0f, frameW, frameH) {
            withTransform({
                translate(frameW / 2f + o.x, frameH / 2f + o.y)
                scale(total, total)
                translate(-image.width / 2f, -image.height / 2f)
            }) {
                drawImage(image)
            }
        }

        // 裁剪框边框 + 三分线辅助构图。
        drawRect(
            color = Color.White.copy(alpha = 0.9f),
            topLeft = Offset.Zero,
            size = Size(frameW, frameH),
            style = Stroke(width = 2f),
        )
        listOf(1f / 3f, 2f / 3f).forEach { f ->
            drawLine(
                color = Color.White.copy(alpha = 0.3f),
                start = Offset(frameW * f, 0f),
                end = Offset(frameW * f, frameH),
                strokeWidth = 1f,
            )
            drawLine(
                color = Color.White.copy(alpha = 0.3f),
                start = Offset(0f, frameH * f),
                end = Offset(frameW, frameH * f),
                strokeWidth = 1f,
            )
        }
    }
}

/** 按最长边 ~[maxDim] 采样解码，避免大图 OOM；输出供裁剪的 Bitmap。 */
private fun decodeSampled(context: Context, uri: Uri, maxDim: Int): Bitmap {
    val resolver = context.contentResolver
    AppLog.info("裁剪封面：开始读取 uri=$uri, type=${resolver.getType(uri)}")

    // 1) 先把图片复制到私有缓存：部分相册/云盘提供的 URI 流不可重复读取，
    //    直接解码容易得到空结果，复制后再按文件解码最稳妥。
    val cache = File(context.cacheDir, "cover_pick_${System.currentTimeMillis()}")
    try {
        val copied = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                cache.outputStream().use { output -> input.copyTo(output) }
            }
        }.getOrElse {
            AppLog.error("裁剪封面：读取图片流失败 uri=$uri, ${it.javaClass.simpleName}: ${it.message}")
            throw IllegalStateException("无法读取所选图片（${it.message}）")
        }
        if (copied == null || !cache.isFile || cache.length() == 0L) {
            AppLog.error("裁剪封面：图片流为空 uri=$uri")
            throw IllegalStateException("无法读取所选图片（图片流为空）")
        }
        AppLog.info("裁剪封面：已复制到缓存 ${cache.length()} 字节")

        // 2) 优先用 ImageDecoder（支持 HEIC/动画等更多格式），按最长边采样。
        val decoded = runCatching { decodeWithImageDecoder(cache, maxDim) }
            .onFailure { AppLog.error("裁剪封面：ImageDecoder 失败，回退 BitmapFactory，${it.message}") }
            .getOrNull()
            ?: runCatching { decodeWithBitmapFactory(cache, maxDim) }
                .onFailure {
                    AppLog.error("裁剪封面：BitmapFactory 解码失败 uri=$uri, ${it.message}")
                    throw IllegalStateException("图片解码失败（${it.message}）")
                }
                .getOrThrow()

        AppLog.info("裁剪封面：解码成功 ${decoded.width}x${decoded.height}")
        return decoded
    } finally {
        runCatching { cache.delete() }
    }
}

private fun decodeWithImageDecoder(file: File, maxDim: Int): Bitmap {
    val source = ImageDecoder.createSource(file)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val longest = maxOf(info.size.width, info.size.height)
        var sample = 1
        while (longest / (sample * 2) >= maxDim) sample *= 2
        decoder.setTargetSampleSize(sample)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
}

private fun decodeWithBitmapFactory(file: File, maxDim: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        throw IllegalStateException("无法识别的图片格式")
    }
    var sample = 1
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    while (longest / (sample * 2) >= maxDim) sample *= 2
    return BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: throw IllegalStateException("图片解码失败")
}

/** 把当前裁剪框映射回源位图坐标，裁出区域并缩放到 600×800。 */
private fun cropToCover(src: Bitmap, framePx: IntSize, userScale: Float, offset: Offset): Bitmap {
    val fw = framePx.width.toFloat()
    val fh = framePx.height.toFloat()
    val base = maxOf(fw / src.width, fh / src.height)
    val total = base * userScale
    val cx = src.width / 2f
    val cy = src.height / 2f
    // 屏幕裁剪框 → 源位图坐标（见 Canvas 中的逆变换）。
    val left = cx + (-fw / 2f - offset.x) / total
    val top = cy + (-fh / 2f - offset.y) / total
    val right = cx + (fw / 2f - offset.x) / total
    val bottom = cy + (fh / 2f - offset.y) / total
    val l = left.coerceIn(0f, src.width.toFloat()).toInt()
    val t = top.coerceIn(0f, src.height.toFloat()).toInt()
    val r = right.coerceIn(0f, src.width.toFloat()).toInt()
    val b = bottom.coerceIn(0f, src.height.toFloat()).toInt()
    val w = (r - l).coerceAtLeast(1)
    val h = (b - t).coerceAtLeast(1)
    val cropped = Bitmap.createBitmap(src, l, t, w, h)
    val out = Bitmap.createScaledBitmap(cropped, COVER_OUT_WIDTH, COVER_OUT_HEIGHT, true)
    if (cropped != out) cropped.recycle()
    return out
}

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 5f
private const val MAX_DECODE_DIM = 2048
private const val COVER_OUT_WIDTH = 600
private const val COVER_OUT_HEIGHT = 800
