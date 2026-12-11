package com.husky.album

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Lightweight on-device diagnostics. The freeze/black-screen reports left
 * nothing in logcat, so the paths that matter (selection toggles, directory
 * refreshes, activity lifecycle/window focus) now leave timestamps behind.
 *
 * The watchdog pings the main looper and, when a ping takes too long, dumps
 * the main thread's own stack — on user builds `kill -3` and /data/anr are
 * out of reach, so the app has to report its own stalls.
 */
object Diag {
    const val TAG = "AlbumDiag"

    fun log(message: String) {
        Log.i(TAG, message)
    }

    @Volatile
    private var watchdogInstalled = false

    fun installMainThreadWatchdog(
        intervalMs: Long = 2000,
        stallMs: Long = 4000,
    ) {
        if (watchdogInstalled) return
        watchdogInstalled = true
        val mainThread = Looper.getMainLooper().thread
        thread(name = "album-watchdog", isDaemon = true) {
            var lastReportAt = 0L
            while (true) {
                Thread.sleep(intervalMs)
                val now = SystemClock.uptimeMillis()
                val latch = CountDownLatch(1)
                var dispatchedAt = 0L
                Handler(Looper.getMainLooper()).post {
                    dispatchedAt = SystemClock.uptimeMillis()
                    latch.countDown()
                }
                val dispatched = latch.await(stallMs * 2, TimeUnit.MILLISECONDS)
                val latency = if (dispatched) dispatchedAt - now else -1L
                val stalled = !dispatched || latency > stallMs
                if (stalled && now - lastReportAt > stallMs * 3) {
                    lastReportAt = now
                    Log.w(TAG, "MAIN THREAD STALLED dispatched=$dispatched latencyMs=$latency")
                    Log.w(
                        TAG,
                        "main thread stack:\n" +
                            mainThread.stackTrace.joinToString("\n") { "  at $it" }
                    )
                }
            }
        }
    }
}