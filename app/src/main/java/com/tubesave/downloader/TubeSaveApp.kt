package com.tubesave.downloader

import android.app.Application
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class TubeSaveApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initDeferred = CompletableDeferred<Result<Unit>>()

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            val result = runCatching {
                YoutubeDL.getInstance().init(this@TubeSaveApp)
                FFmpeg.getInstance().init(this@TubeSaveApp)
            }.onFailure { error ->
                Log.e(TAG, "Failed to initialize yt-dlp / FFmpeg", error)
            }
            initDeferred.complete(result)
        }
    }

    suspend fun awaitEngineReady(): Result<Unit> = initDeferred.await()

    companion object {
        private const val TAG = "TubeSaveApp"
    }
}
