package app.farsnap.camera

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.StatFs
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

private const val STORAGE_POLL_MS = 30_000L

/** Camera phone battery and free storage; -1 = unknown. */
data class PhoneHealth(val battery: Int = -1, val charging: Boolean = false, val freeBytes: Long = -1)

/** Battery from the system's sticky broadcast, free space polled (it only moves when we save). */
fun phoneHealth(context: Context): Flow<PhoneHealth> =
    combine(battery(context), freeStorage(context)) { (level, charging), free -> PhoneHealth(level, charging, free) }
        .distinctUntilChanged()

private fun battery(context: Context): Flow<Pair<Int, Boolean>> = callbackFlow {
    fun send(intent: Intent?) {
        intent ?: return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        trySend(percent to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL))
    }
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = send(intent)
    }
    // Sticky: registering returns the current state right away.
    send(context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
    awaitClose { context.unregisterReceiver(receiver) }
}.distinctUntilChanged() // The broadcast also fires for voltage and temperature changes.

/** Photos and videos go to shared storage; the app's external dir sits on the same volume. */
private fun freeStorage(context: Context): Flow<Long> = flow {
    while (true) {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        emit(runCatching { StatFs(dir.path).availableBytes }.getOrDefault(-1L))
        delay(STORAGE_POLL_MS)
    }
}
