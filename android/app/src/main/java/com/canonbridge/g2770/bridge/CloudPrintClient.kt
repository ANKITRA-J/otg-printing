package com.canonbridge.g2770.bridge

import android.content.Context
import android.net.Uri
import com.canonbridge.g2770.model.PrintOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Optional HTTP client allowing the Android app to also submit print jobs remotely
 * to our Docker / Oracle Cloud server when away from the USB printer.
 */
object CloudPrintClient {
    suspend fun submitToServer(
        context: Context,
        baseUrl: String,
        username: String,
        password: String,
        fileUri: Uri,
        fileName: String,
        options: PrintOptions
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = baseUrl.trim().trimEnd('/')
            require(cleanBase.startsWith("http://") || cleanBase.startsWith("https://")) {
                "Server URL must start with http:// or https://"
            }

            val cookieStore = HashMap<String, List<Cookie>>()
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .cookieJar(object : CookieJar {
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                        cookieStore[url.host] = cookies
                    }

                    override fun loadForRequest(url: HttpUrl): List<Cookie> {
                        return cookieStore[url.host] ?: emptyList()
                    }
                })
                .build()

            val loginJson = JSONObject()
                .put("username", username)
                .put("password", password)
                .toString()
            val loginReq = Request.Builder()
                .url("$cleanBase/api/login")
                .post(loginJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(loginReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Server login failed (HTTP ${resp.code})")
                }
            }

            val fileBytes = context.contentResolver.openInputStream(fileUri)?.use { input ->
                val out = ByteArrayOutputStream()
                input.copyTo(out)
                out.toByteArray()
            } ?: throw IllegalStateException("Cannot read selected file")

            val mimeType = context.contentResolver.getType(fileUri)
                ?: when (fileName.substringAfterLast('.', "").lowercase()) {
                    "pdf" -> "application/pdf"
                    "png" -> "image/png"
                    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    "doc" -> "application/msword"
                    "odt" -> "application/vnd.oasis.opendocument.text"
                    "rtf" -> "application/rtf"
                    "txt", "md", "csv" -> "text/plain"
                    else -> "image/jpeg"
                }

            val pageSetStr = when (options.pageSet) {
                com.canonbridge.g2770.model.PageSet.ALL -> "all"
                com.canonbridge.g2770.model.PageSet.ODD -> "odd"
                com.canonbridge.g2770.model.PageSet.EVEN -> "even"
            }
            val orderStr = if (options.pageOrder == com.canonbridge.g2770.model.PageOrder.REVERSE) "reverse" else "normal"

            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("page_size", options.paperSize.id)
                .addFormDataPart("media_type", options.mediaType.id)
                .addFormDataPart("color_mode", options.colorMode.id)
                .addFormDataPart("copies", options.copies.toString())
                .addFormDataPart("page_set", pageSetStr)
                .addFormDataPart("page_ranges", options.pageRanges.trim())
                .addFormDataPart("output_order", orderStr)
                .addFormDataPart("fit_to_page", if (options.fitToPage) "true" else "false")
                .addFormDataPart(
                    "file",
                    fileName,
                    fileBytes.toRequestBody(mimeType.toMediaType())
                )
                .build()

            val printReq = Request.Builder()
                .url("$cleanBase/api/print")
                .post(body)
                .build()

            client.newCall(printReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = runCatching { JSONObject(raw).optString("detail") }.getOrDefault(raw)
                    throw IllegalStateException("Print upload failed: ${detail.ifBlank { "HTTP ${resp.code}" }}")
                }
                val jobId = JSONObject(raw).optJSONObject("job")?.optString("job_id") ?: "queued"
                "Sent to server ($jobId)"
            }
        }
    }
}
