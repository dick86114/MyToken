package ai.routin.mytoken.feature.home

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.WriterException
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File

internal object UsageShareBitmapFactory {
    const val DEFAULT_QR_CONTENT = "https://mytoken.idickies.cc/"

    /**
     * 编码二维码；内容超出 QR 容量（ZXing `WriterException`）时依次回退默认站点，
     * 仍失败则返回 null 让绘制层跳过二维码区域，而不是让预览/导出崩溃。
     */
    fun qrCode(
        size: Int,
        content: String = DEFAULT_QR_CONTENT,
    ): Bitmap? {
        val candidate = content.trim().ifEmpty { DEFAULT_QR_CONTENT }
        val matrix = encodeQr(candidate, size)
            ?: (if (candidate != DEFAULT_QR_CONTENT) encodeQr(DEFAULT_QR_CONTENT, size) else null)
            ?: return null
        val white = Color.WHITE
        val black = Color.BLACK
        return Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565).also { bitmap ->
            for (x in 0 until size) {
                for (y in 0 until size) {
                    bitmap.setPixel(x, y, if (matrix[x, y]) black else white)
                }
            }
        }
    }

    private fun encodeQr(content: String, size: Int) = try {
        QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            size,
            size,
        )
    } catch (_: WriterException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal fun renderUsageShareBitmap(
    card: UsageShareRenderedCard,
    context: Context,
    density: Float = context.resources.displayMetrics.density,
): Bitmap {
    val width = (UsageShareCardRenderer.CANVAS_WIDTH * density).toInt()
    val height = UsageShareCardRenderer.height(card, width)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        UsageShareCardRenderer.draw(Canvas(bitmap), card, width, context)
    } catch (cause: Throwable) {
        // 绘制失败时回收已分配 bitmap，避免把半成品留到 GC 或泄漏 native 内存。
        bitmap.recycle()
        throw cause
    }
    return bitmap
}

/** 生成并导出分享图；返回给编辑器展示的操作结果文案。 */
internal suspend fun exportUsageShareImage(
    context: Context,
    card: UsageShareRenderedCard,
    action: UsageShareAction,
    targetPackage: String? = null,
): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    var bitmap: Bitmap? = null
    try {
        val renderedBitmap = renderUsageShareBitmap(card, context).also { bitmap = it }
        when (action) {
            UsageShareAction.Copy -> {
                val uri = cacheShareUri(context, card, renderedBitmap)
                val clipData = ClipData(
                    ClipDescription("MyToken 分享图", arrayOf("image/png")),
                    ClipData.Item(uri),
                )
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(clipData)
                "已复制到剪贴板"
            }

            UsageShareAction.Save -> {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, UsageShareContentBuilder.fileName(card, java.time.Instant.now()))
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MyToken")
                }
                val collection = android.provider.MediaStore.Images.Media.getContentUri(
                    android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY,
                )
                val targetUri = context.contentResolver.insert(collection, values)
                    ?: return@withContext "保存失败"
                val saved = context.contentResolver.openOutputStream(targetUri)?.use { output ->
                    renderedBitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                } ?: false
                if (saved) "已保存到 Pictures/MyToken" else "保存失败"
            }

            UsageShareAction.Share -> {
                val uri = cacheShareUri(context, card, renderedBitmap)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_TITLE, "MyToken 用量分享图")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    targetPackage?.let(::setPackage)
                }
                if (targetPackage == null) {
                    context.startActivity(Intent.createChooser(intent, "分享用量"))
                } else {
                    runCatching { context.startActivity(intent) }.onFailure {
                        context.startActivity(Intent.createChooser(intent, "分享用量"))
                    }
                }
                null
            }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        when (action) {
            UsageShareAction.Copy -> "复制失败"
            UsageShareAction.Save -> "保存失败"
            UsageShareAction.Share -> "分享失败"
        }
    } finally {
        runCatching { bitmap?.recycle() }
    }
}

internal const val MAX_SHARE_CACHE_FILES = 8

/** 清理 cache/share 旧图片（保留最新 [keep] 个及当前文件），避免分享缓存无限累积。 */
internal fun pruneShareCacheFiles(
    directory: File,
    keep: Int = MAX_SHARE_CACHE_FILES,
    preserve: File? = null,
) {
    if (keep < 0 || !directory.isDirectory) return
    val files = directory.listFiles { file -> file.isFile && file.name.endsWith(".png") }
        ?.sortedWith(
            compareByDescending<File> { it.lastModified() }
                .thenByDescending { it.name }
        )
        ?: return
    val retained = LinkedHashSet<File>()
    preserve?.let(retained::add)
    files.asSequence()
        .filter { it !in retained }
        .take(keep)
        .forEach(retained::add)
    files.filterNot { it in retained }.forEach { stale ->
        runCatching { stale.delete() }
    }
}

private fun cacheShareUri(context: Context, card: UsageShareRenderedCard, bitmap: Bitmap) : android.net.Uri {
    val directory = File(context.cacheDir, "share").apply { mkdirs() }
    val file = File(directory, UsageShareContentBuilder.fileName(card, java.time.Instant.now()))
    file.outputStream().use { output ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
    }
    pruneShareCacheFiles(directory, preserve = file)
    return FileProvider.getUriForFile(
        context,
        "${context.packageName}.update.fileprovider",
        file,
    )
}
