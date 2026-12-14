package com.notulensi.ai.ai

import com.google.gson.JsonObject
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import java.util.concurrent.TimeUnit

interface OpenAiApi {
    @Multipart
    @POST("v1/audio/transcriptions")
    suspend fun transcribe(
        @Header("Authorization") auth: String,
        @Part file: MultipartBody.Part,
        @Part("model") model: RequestBody,
        @Part("language") language: RequestBody,
        @Part("response_format") format: RequestBody,
        @Part("prompt") prompt: RequestBody,
        @Part("temperature") temperature: RequestBody
    ): JsonObject

    @POST("v1/chat/completions")
    suspend fun chat(@Header("Authorization") auth: String, @Body body: JsonObject): JsonObject
}

interface GeminiApi {
    @POST("v1beta/models/{model}:generateContent")
    suspend fun generate(
        @Header("x-goog-api-key") key: String,
        @Path("model") model: String,
        @Body body: JsonObject
    ): JsonObject
}

object OnlineClients {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.MINUTES)
        .readTimeout(5, TimeUnit.MINUTES)
        .build()

    private fun retrofit(base: String) = Retrofit.Builder()
        .baseUrl(base)
        .client(http)
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    val openAi: OpenAiApi by lazy { retrofit("https://api.openai.com/").create(OpenAiApi::class.java) }
    val gemini: GeminiApi by lazy { retrofit("https://generativelanguage.googleapis.com/").create(GeminiApi::class.java) }
}

/** Mengubah HttpException menjadi pesan yang bisa dibaca pengguna. */
fun Throwable.friendlyMessage(): String = when (this) {
    is HttpException -> {
        val body = runCatching { response()?.errorBody()?.string() }.getOrNull().orEmpty().take(300)
        when (code()) {
            401, 403 -> "API key ditolak (${code()}). Periksa API key di Pengaturan."
            429 -> "Kuota/limit API terlampaui (429)."
            else -> "Server menolak permintaan (${code()}): $body"
        }
    }
    is java.io.IOException -> "Gagal terhubung: ${message ?: javaClass.simpleName}"
    else -> message ?: javaClass.simpleName
}
