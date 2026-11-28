package com.onsite.app.core

import android.util.Log
import com.onsite.app.data.remote.FirebaseProvider

object L {
    private const val TAG = "OnSite"
    fun d(msg: String) = Log.d(TAG, msg)
    fun i(msg: String) = Log.i(TAG, msg)
    fun w(msg: String, t: Throwable? = null) {
        Log.w(TAG, msg, t)
        FirebaseProvider.crashlytics()?.log("W: $msg")
    }
    fun e(msg: String, t: Throwable? = null) {
        Log.e(TAG, msg, t)
        FirebaseProvider.crashlytics()?.let { c ->
            c.log("E: $msg")
            if (t != null) c.recordException(t)
        }
    }
}
