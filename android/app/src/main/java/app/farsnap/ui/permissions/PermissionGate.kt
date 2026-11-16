package app.farsnap.ui.permissions

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * A permission a screen wants, with the reason shown before Android's prompt.
 * [required] ones are explained every time they're missing; optional ones only until asked once.
 */
class PermissionNeed(
    val permission: String,
    val icon: ImageVector,
    @StringRes val title: Int,
    @StringRes val reason: Int,
    val required: Boolean = false,
)

/**
 * Shows a rationale before asking, then asks for every missing permission at once.
 * Once [settled], the screen runs with whatever was granted.
 */
@Stable
class PermissionGate internal constructor(
    private val activity: Activity,
    val needs: List<PermissionNeed>,
    private val settledState: MutableState<Boolean>,
) {
    private val prefs = activity.getSharedPreferences("permissions", Context.MODE_PRIVATE)
    internal var launcher: ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>>? = null

    var granted by mutableStateOf(emptySet<String>())
        private set

    /** The rationale was answered (or wasn't needed) for this visit. */
    val settled: Boolean get() = settledState.value

    val missing: List<PermissionNeed> get() = needs.filterNot { it.permission in granted }

    fun isGranted(permission: String) = permission in granted

    /** Denied for good: Android won't prompt again, only Settings can grant it. */
    fun isBlocked(permission: String) = permission !in granted &&
        permission in asked() && !activity.shouldShowRequestPermissionRationale(permission)

    /** Something worth explaining: a missing required permission, or an optional one never asked. */
    internal val needsRationale: Boolean get() = missing.any { it.required || it.permission !in asked() }

    fun request() {
        val ask = missing.map { it.permission }
        if (ask.isEmpty()) settledState.value = true else launcher?.launch(ask.toTypedArray())
    }

    /** Skips asking for this visit. */
    fun dismiss() {
        settledState.value = true
    }

    fun openSettings() {
        activity.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)),
        )
    }

    internal fun refresh() {
        granted = needs.map { it.permission }
            .filter { ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED }
            .toSet()
    }

    internal fun onResult(requested: Collection<String>) {
        prefs.edit { putStringSet(ASKED, asked() + requested) }
        refresh()
        settledState.value = true
    }

    private fun asked(): Set<String> = prefs.getStringSet(ASKED, emptySet()).orEmpty()

    private companion object {
        const val ASKED = "asked"
    }
}

/** [onSettled] runs once the gate settles: right away if nothing needs explaining, else after the prompt. */
@Composable
fun rememberPermissionGate(needs: List<PermissionNeed>, onSettled: () -> Unit = {}): PermissionGate {
    val activity = checkNotNull(LocalActivity.current) { "PermissionGate needs an Activity" }
    val settled = rememberSaveable { mutableStateOf(false) }
    val gate = remember {
        PermissionGate(activity, needs, settled).apply {
            refresh()
            if (!needsRationale) settled.value = true
        }
    }
    gate.launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        gate.onResult(it.keys)
    }
    LaunchedEffect(gate.settled) { if (gate.settled) onSettled() }
    // Back from Settings: pick up anything granted there, and drop the rationale if it's now moot.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        gate.refresh()
        if (!gate.needsRationale) settled.value = true
    }
    return gate
}
