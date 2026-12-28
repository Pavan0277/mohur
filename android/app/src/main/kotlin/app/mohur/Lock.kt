package app.mohur

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** Optional lock with the phone's own fingerprint, face or PIN. Also hides Mohur among the recent apps while it is on. */
object Lock : DefaultLifecycleObserver {
    private var activity: ComponentActivity? = null
    private var asking = false
    var on = false; private set
    var locked by mutableStateOf(false); private set

    fun attach(to: ComponentActivity) {
        val fresh = activity == null; activity = to
        on = prefs(to).getBoolean("lock", false); if (fresh) locked = on
        hide(to); to.lifecycle.addObserver(this)
    }

    override fun onStop(owner: LifecycleOwner) { if (on && !asking && activity?.isChangingConfigurations == false) locked = true }
    override fun onResume(owner: LifecycleOwner) { if (locked) unlock() }

    fun unlock() = prove("Unlock Mohur") { if (it) locked = false }

    /** Turning it on asks once first, so nobody gets locked out by a phone with no screen lock. */
    fun set(want: Boolean, then: () -> Unit) = prove(if (want) "Turn on the lock" else "Turn off the lock") { yes ->
        activity?.let { a -> if (yes) { on = want; prefs(a).edit { putBoolean("lock", want) }; hide(a) } }
        then()
    }

    private fun prefs(c: Context) = c.getSharedPreferences("mohur", Context.MODE_PRIVATE)
    private fun hide(a: Activity) { if (Build.VERSION.SDK_INT >= 33) a.setRecentsScreenshotEnabled(!on) else if (on) a.window.addFlags(FLAG_SECURE) else a.window.clearFlags(FLAG_SECURE) }

    private fun prove(title: String, then: (Boolean) -> Unit) {
        val a = activity ?: return
        if (asking) return
        asking = true
        val prompt = BiometricPrompt.Builder(a).setTitle(title).apply { if (Build.VERSION.SDK_INT >= 30) setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) else @Suppress("DEPRECATION") setDeviceCredentialAllowed(true) }.build()
        prompt.authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { asking = false; then(true) }
            override fun onAuthenticationError(code: Int, why: CharSequence) {
                asking = false; then(false)
                if (code == BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL && !locked) Store.problem.value = "Set a screen lock on your phone first. Mohur uses the same one."
            }
        })
    }
}

/** A window of its own, so it also covers whatever sheet was open. */
@Composable fun LockCover() {
    if (Lock.locked) Dialog({ }, DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).clickable(null, null) {}, Arrangement.spacedBy(30.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Mark(96.dp); MainButton("Unlock", Modifier.width(180.dp)) { Lock.unlock() }
        }
    }
}
