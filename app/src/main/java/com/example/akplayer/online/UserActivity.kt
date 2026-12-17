package com.example.akplayer.online

import android.os.SystemClock

/** When the user last touched the screen, so background warm-up can wait for a quiet moment. */
object UserActivity {
    @Volatile
    private var lastTouch = 0L

    @JvmStatic
    fun touched() {
        lastTouch = SystemClock.uptimeMillis()
    }

    fun quietFor(ms: Long) = SystemClock.uptimeMillis() - lastTouch >= ms
}
