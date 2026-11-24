package com.example.task_app

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.json.JSONObject

internal object GyazoClient {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun upload(photo: File, token: String): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("imagedata", "photo.jpg", photo.asRequestBody("image/jpeg".toMediaType()))
            .build()
        val request = Request.Builder().url("https://upload.gyazo.com/api/upload")
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (it.code == 401 || it.code == 403) throw GyazoAuthenticationException()
                            if (!it.isSuccessful) throw IOException("Gyazo HTTP ${it.code}")
                            val source = it.body?.source() ?: throw IOException("Missing Gyazo response")
                            if (source.request(64 * 1024L)) throw IOException("Gyazo response too large")
                            gyazoMarkdown(JSONObject(source.readUtf8()))
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }
}

internal class GyazoAuthenticationException : IOException()

internal fun gyazoMarkdown(response: JSONObject): String {
    val url = response.optString("url").toHttpUrlOrNull()
    if (url == null || !url.isHttps || url.host != "i.gyazo.com" ||
        url.username.isNotEmpty() || url.password.isNotEmpty()
    ) {
        throw IOException("Invalid Gyazo image URL")
    }
    val destination = url.toString().replace("(", "%28").replace(")", "%29")
    return "![Gyazo]($destination)"
}
