package app.screensort

import android.util.Log

/** All decisions are logged under one tag: `adb logcat -s ScreenSort`. */
object L {
    const val TAG = "ScreenSort"
    fun d(msg: String) = Log.d(TAG, msg)
    fun i(msg: String) = Log.i(TAG, msg)
    fun w(msg: String, t: Throwable? = null) = Log.w(TAG, msg, t)
    fun e(msg: String, t: Throwable? = null) = Log.e(TAG, msg, t)
}
