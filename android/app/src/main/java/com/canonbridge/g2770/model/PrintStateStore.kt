package com.canonbridge.g2770.model

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject

data class PendingResumeCheckpoint(
    val file: File,
    val title: String,
    val isPdf: Boolean,
    val pageCount: Int,
    val sizeBytes: Long,
    val resumeRange: String,
    val statusMessage: String,
    val needsPrinterReset: Boolean,
    val paperSize: PaperSize,
    val mediaType: MediaType,
    val colorMode: ColorMode,
    val copies: Int,
    val pageOrder: PageOrder,
    val fitToPage: Boolean,
    val transport: TransportPreference,
    val fastPhotoMode: Boolean
) {
    fun toPrintOptions(): PrintOptions = PrintOptions(
        paperSize = paperSize,
        mediaType = mediaType,
        colorMode = colorMode,
        quality = QualityMode.HIGH_600,
        copies = copies,
        pageSet = PageSet.ALL,
        pageRanges = resumeRange,
        pageOrder = pageOrder,
        fitToPage = fitToPage,
        transport = transport,
        fastPhotoMode = fastPhotoMode
    )
}

/**
 * Persists job history and incomplete multi-page resume checkpoints in app storage so users can
 * reload paper or reopen the app later and still resume from remaining pages.
 */
object PrintStateStore {
    private const val PREFS_NAME = "canon_bridge_state"
    private const val KEY_HISTORY = "job_history_json"
    private const val KEY_RESUME_META = "pending_resume_json"
    private const val RESUME_DOC_NAME = "resume_checkpoint_doc"
    private const val MAX_HISTORY = 30

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun loadHistory(context: Context): List<PrintJobHistoryItem> {
        return decodeHistoryJson(prefs(context).getString(KEY_HISTORY, null).orEmpty())
    }

    @Synchronized
    fun appendHistory(context: Context, item: PrintJobHistoryItem): List<PrintJobHistoryItem> {
        val current = loadHistory(context).filterNot { it.id == item.id }
        val updated = (listOf(item) + current).take(MAX_HISTORY)
        prefs(context).edit().putString(KEY_HISTORY, encodeHistoryJson(updated)).apply()
        return updated
    }

    internal fun encodeHistoryJson(items: List<PrintJobHistoryItem>): String {
        val arr = JSONArray()
        for (entry in items) {
            arr.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("title", entry.title)
                    .put("transportUsed", entry.transportUsed)
                    .put("summary", entry.summary)
                    .put("bytesSent", entry.bytesSent)
                    .put("status", entry.status)
                    .put("detail", entry.detail)
                    .put("timestampMs", entry.timestampMs)
            )
        }
        return arr.toString()
    }

    internal fun decodeHistoryJson(raw: String): List<PrintJobHistoryItem> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val title = o.optString("title")
                    if (id.isBlank() || title.isBlank()) continue
                    add(
                        PrintJobHistoryItem(
                            id = id,
                            title = title,
                            transportUsed = o.optString("transportUsed"),
                            summary = o.optString("summary"),
                            bytesSent = o.optLong("bytesSent", 0L),
                            status = o.optString("status", "done"),
                            detail = o.optString("detail"),
                            timestampMs = o.optLong("timestampMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveResumeCheckpoint(
        context: Context,
        sourceFile: File?,
        fallbackUri: Uri,
        title: String,
        isPdf: Boolean,
        pageCount: Int,
        sizeBytes: Long,
        options: PrintOptions,
        resumeRange: String,
        statusMessage: String,
        needsPrinterReset: Boolean
    ) {
        val appCtx = context.applicationContext
        val dest = File(appCtx.filesDir, RESUME_DOC_NAME)
        val sameLocalDest = runCatching {
            val f = if (sourceFile != null) sourceFile else if (fallbackUri.scheme == "file") fallbackUri.path?.let(::File) else null
            f != null && f.canonicalPath == dest.canonicalPath && dest.isFile && dest.length() > 0L
        }.getOrDefault(false)
        val copied = sameLocalDest || runCatching {
            if (sourceFile != null && sourceFile.isFile && sourceFile.length() > 0L) {
                sourceFile.inputStream().use { inp ->
                    FileOutputStream(dest).use { out -> inp.copyTo(out) }
                }
            } else {
                appCtx.contentResolver.openInputStream(fallbackUri)?.use { inp ->
                    FileOutputStream(dest).use { out -> inp.copyTo(out) }
                }
            }
            dest.isFile && dest.length() > 0L
        }.getOrDefault(false)

        if (!copied) {
            clearResumeCheckpoint(appCtx)
            return
        }

        val obj = JSONObject()
            .put("title", title)
            .put("isPdf", isPdf)
            .put("pageCount", pageCount)
            .put("sizeBytes", sizeBytes.coerceAtLeast(dest.length()))
            .put("resumeRange", resumeRange)
            .put("statusMessage", statusMessage)
            .put("needsPrinterReset", needsPrinterReset)
            .put("paper", options.paperSize.id)
            .put("media", options.mediaType.id)
            .put("color", options.colorMode.name)
            .put("copies", options.copies)
            .put("order", options.pageOrder.name)
            .put("fit", options.fitToPage)
            .put("transport", options.transport.name)
            .put("fastPhoto", options.fastPhotoMode)
        prefs(appCtx).edit().putString(KEY_RESUME_META, obj.toString()).apply()
    }

    @Synchronized
    fun loadResumeCheckpoint(context: Context): PendingResumeCheckpoint? {
        val appCtx = context.applicationContext
        val raw = prefs(appCtx).getString(KEY_RESUME_META, null).orEmpty()
        if (raw.isBlank()) return null
        val docFile = File(appCtx.filesDir, RESUME_DOC_NAME)
        if (!docFile.isFile || docFile.length() <= 0L) {
            clearResumeCheckpoint(appCtx)
            return null
        }
        return runCatching {
            val o = JSONObject(raw)
            val range = o.optString("resumeRange").trim()
            val title = o.optString("title").trim()
            if (range.isBlank() || title.isBlank()) {
                clearResumeCheckpoint(appCtx)
                return null
            }
            PendingResumeCheckpoint(
                file = docFile,
                title = title,
                isPdf = o.optBoolean("isPdf", true),
                pageCount = o.optInt("pageCount", 1).coerceAtLeast(1),
                sizeBytes = o.optLong("sizeBytes", docFile.length()),
                resumeRange = range,
                statusMessage = o.optString("statusMessage"),
                needsPrinterReset = o.optBoolean("needsPrinterReset", true),
                paperSize = PaperSize.fromId(o.optString("paper")),
                mediaType = MediaType.fromId(o.optString("media")),
                colorMode = runCatching { ColorMode.valueOf(o.optString("color")) }.getOrDefault(ColorMode.COLOR),
                copies = o.optInt("copies", 1).coerceIn(1, 20),
                pageOrder = runCatching { PageOrder.valueOf(o.optString("order")) }.getOrDefault(PageOrder.NORMAL),
                fitToPage = o.optBoolean("fit", true),
                transport = runCatching { TransportPreference.valueOf(o.optString("transport")) }.getOrDefault(TransportPreference.AUTO),
                fastPhotoMode = o.optBoolean("fastPhoto", false)
            )
        }.getOrNull()
    }

    @Synchronized
    fun updateResumeBannerMessage(context: Context, statusMessage: String, needsPrinterReset: Boolean) {
        val raw = prefs(context).getString(KEY_RESUME_META, null).orEmpty()
        if (raw.isBlank()) return
        runCatching {
            val o = JSONObject(raw)
            o.put("statusMessage", statusMessage)
            o.put("needsPrinterReset", needsPrinterReset)
            prefs(context).edit().putString(KEY_RESUME_META, o.toString()).apply()
        }
    }

    @Synchronized
    fun clearResumeCheckpoint(context: Context) {
        val appCtx = context.applicationContext
        prefs(appCtx).edit().remove(KEY_RESUME_META).apply()
        runCatching { File(appCtx.filesDir, RESUME_DOC_NAME).delete() }
    }
}
