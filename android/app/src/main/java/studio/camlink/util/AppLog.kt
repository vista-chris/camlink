package studio.camlink.util

import android.util.Log

/**
 * Small tag-scoped logger. Never log broadcaster keys, passwords, viewer
 * tokens or SDP contents: those are secrets and can contain IP addresses.
 */
object AppLog {
    private const val TAG = "CamLink"

    fun d(message: String) {
        Log.d(TAG, message)
    }

    fun i(message: String) {
        Log.i(TAG, message)
    }

    fun w(message: String, error: Throwable? = null) {
        if (error == null) Log.w(TAG, message) else Log.w(TAG, message, error)
    }

    fun e(message: String, error: Throwable? = null) {
        if (error == null) Log.e(TAG, message) else Log.e(TAG, message, error)
    }
}
