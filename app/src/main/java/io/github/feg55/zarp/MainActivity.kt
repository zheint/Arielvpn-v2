package io.github.feg55.zarp

import android.Manifest
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.app.AlertDialog
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import io.github.feg55.zarp.core.L
import io.github.feg55.zarp.ui.MainViewModel
import io.github.feg55.zarp.ui.ZarpRoot
import io.github.feg55.zarp.ui.ZarpTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private var afterVpnPermission: (() -> Unit)? = null

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val action = afterVpnPermission
        afterVpnPermission = null
        if (result.resultCode == RESULT_OK && VpnService.prepare(this) == null) {
            action?.invoke()
        } else {
            vm.log.write(L.t("log.vpnPermission"))
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ZarpTheme {
                ZarpRoot(vm = vm, withVpnPermission = ::withVpnPermission)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun maybeAskBatteryExemption(then: () -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) return false
        val prefs = getSharedPreferences("arielvpn", Context.MODE_PRIVATE)
        if (prefs.getBoolean("battery_asked", false)) return false
        AlertDialog.Builder(this)
            .setTitle("Battery ကို \"No restrictions\" ထားပေးပါ")
            .setMessage("ကျေးဇူးပြုပြီး Arielvpn-v2 ရဲ့ battery setting ကို \"No restrictions\" ထားပေးပါ။ မထားရင် ဖုန်းက battery သက်သာအောင် app ကို နောက်ကွယ်မှာ ပိတ်ပစ်နိုင်ပြီး connection ပြတ်သွားနိုင်ပါတယ်။ \"No restrictions\" ထားမှ connection မပြတ်ဘဲ တည်ငြိမ်ပါမယ်။")
            .setPositiveButton("ခွင့်ပေးမည်") { _, _ ->
                prefs.edit().putBoolean("battery_asked", true).apply()
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            }
            .setNegativeButton("နောက်မှ") { _, _ ->
                prefs.edit().putBoolean("battery_asked", true).apply()
                then()
            }
            .setCancelable(false)
            .show()
        return true
    }

    /** Connection actions can start the VPN. */
    private fun withVpnPermission(action: () -> Unit) {
        if (maybeAskBatteryExemption { withVpnPermission(action) }) return
        val intent = VpnService.prepare(this)
        if (intent == null) {
            action()
        } else {
            afterVpnPermission = action
            vpnPermission.launch(intent)
        }
    }

    override fun onDestroy() {
        if (isFinishing) (application as ZarpApp).engine.onUiClosed()
        super.onDestroy()
    }
}
