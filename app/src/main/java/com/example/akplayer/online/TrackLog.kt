package com.example.akplayer.online

import android.util.Log

object TrackLog {
    private const val PREFIX = "Crimson"
    fun d(tag: String, message: String) {
        runCatching { Log.d("$PREFIX/$tag", message) }
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        runCatching { Log.w("$PREFIX/$tag", message, error) }
    }

    fun e(tag: String, message: String, error: Throwable? = null) {
        runCatching { Log.e("$PREFIX/$tag", message, error) }
    }
}
