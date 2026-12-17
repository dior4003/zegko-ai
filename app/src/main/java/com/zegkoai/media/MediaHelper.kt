package com.zegkoai.media

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.zegkoai.llm.MediaAttachment

object MediaHelper {
    private const val MAX_INLINE_BYTES = 12 * 1024 * 1024 // 12 MB safe inline limit

    fun readAttachment(context: Context, uri: Uri): Result<MediaAttachment> = runCatching {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        var fileName = "file"
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) fileName = cursor.getString(idx) ?: fileName
            }
        }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Faylni o'qib bo'lmadi")
        if (bytes.size > MAX_INLINE_BYTES) {
            error("Fayl hajmi katta (${bytes.size / (1024 * 1024)} MB). 12 MB dan kichik fayl tanlang.")
        }

        val isText = mime.startsWith("text/") ||
            mime.contains("json") ||
            mime.contains("xml") ||
            fileName.endsWith(".kt") ||
            fileName.endsWith(".py") ||
            fileName.endsWith(".js") ||
            fileName.endsWith(".ts") ||
            fileName.endsWith(".md") ||
            fileName.endsWith(".csv") ||
            fileName.endsWith(".yml") ||
            fileName.endsWith(".yaml")

        if (isText) {
            MediaAttachment(
                fileName = fileName,
                mimeType = mime,
                base64Data = "",
                textContent = bytes.toString(Charsets.UTF_8)
            )
        } else {
            MediaAttachment(
                fileName = fileName,
                mimeType = mime,
                base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP)
            )
        }
    }
}

object MediaCommandBuilder {
    fun trimVideo(inputPath: String, startSec: String, durationSec: String, outputPath: String): String =
        "ffmpeg -y -i \"$inputPath\" -ss $startSec -t $durationSec -c copy \"$outputPath\""

    fun extractAudioMp3(inputPath: String, outputPath: String): String =
        "ffmpeg -y -i \"$inputPath\" -vn -acodec libmp3lame -q:a 2 \"$outputPath\""

    fun resizeImage(inputPath: String, width: Int, outputPath: String): String =
        "ffmpeg -y -i \"$inputPath\" -vf scale=$width:-1 \"$outputPath\""
}
