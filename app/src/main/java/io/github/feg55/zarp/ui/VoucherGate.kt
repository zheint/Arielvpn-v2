package io.github.feg55.zarp.ui

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Voucher login gate: online auth, 1 device / 30 days, 48h offline grace. */
object VoucherAuth {
    private val hosts = listOf("https://auth.cloudgateapp.top", "https://api2.cloudgateapp.top")
    private const val GRACE_MS = 48L * 60 * 60 * 1000

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("voucher", Context.MODE_PRIVATE)

    fun daysRemaining(ctx: Context): Long? {
        val exp = prefs(ctx).getLong("expires_at_ms", 0L)
        if (exp <= 0L) return null
        val ms = exp - System.currentTimeMillis()
        return if (ms <= 0) 0 else (ms + 86_399_999) / 86_400_000
    }

    private fun deviceId(ctx: Context): String {
        // Android Keystore EC key: private key never leaves the phone.
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!ks.containsAlias("ariel_device")) {
                val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
                gen.initialize(
                    KeyGenParameterSpec.Builder("ariel_device", KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build()
                )
                gen.generateKeyPair()
            }
            val pub = ks.getCertificate("ariel_device").publicKey.encoded
            val hash = MessageDigest.getInstance("SHA-256").digest(pub)
            return hash.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            val p = prefs(ctx)
            var id = p.getString("install_id", null)
            if (id == null) {
                id = UUID.randomUUID().toString()
                p.edit().putString("install_id", id).apply()
            }
            return id
        }
    }

    private fun post(path: String, body: JSONObject): JSONObject? {
        for (host in hosts) {
            try {
                val conn = URL(host + path).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.readText() ?: continue
                return JSONObject(text)
            } catch (e: Exception) {
                // try fallback host
            }
        }
        return null
    }

    private fun save(ctx: Context, json: JSONObject) {
        val p = prefs(ctx).edit()
        json.optString("token").takeIf { it.isNotEmpty() }?.let { p.putString("token", it) }
        val expMs = when {
            json.has("expires_at_ms") -> json.optLong("expires_at_ms")
            json.has("expires_at") -> {
                val v = json.opt("expires_at")
                when (v) {
                    is Number -> if (v.toLong() < 10_000_000_000L) v.toLong() * 1000 else v.toLong()
                    is String -> runCatching { java.time.Instant.parse(v).toEpochMilli() }.getOrDefault(0L)
                    else -> 0L
                }
            }
            json.has("days_remaining") ->
                System.currentTimeMillis() + json.optLong("days_remaining") * 86_400_000
            json.has("days_left") ->
                System.currentTimeMillis() + json.optLong("days_left") * 86_400_000
            else -> 0L
        }
        if (expMs > 0) p.putLong("expires_at_ms", expMs)
        p.putLong("last_ok_ms", System.currentTimeMillis())
        p.apply()
    }

    /** Returns Burmese error, or null on success. */
    suspend fun redeem(ctx: Context, code: String): String? = withContext(Dispatchers.IO) {
        val body = JSONObject().put("code", code.trim().uppercase()).put("device_id", deviceId(ctx))
        val json = post("/api/redeem", body)
            ?: return@withContext "အင်တာနက် ချိတ်မရပါ။ ပြန်စမ်းပါ။"
        if (json.optBoolean("ok")) {
            save(ctx, json)
            null
        } else errorText(json.optString("error"))
    }

    /** True when a stored token is valid (online check, 48h offline grace). */
    suspend fun checkValid(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val p = prefs(ctx)
        val token = p.getString("token", null) ?: return@withContext false
        val json = post("/api/status", JSONObject().put("token", token).put("device_id", deviceId(ctx)))
        when {
            json == null -> {
                val lastOk = p.getLong("last_ok_ms", 0L)
                val exp = p.getLong("expires_at_ms", 0L)
                System.currentTimeMillis() - lastOk < GRACE_MS && (exp == 0L || exp > System.currentTimeMillis())
            }
            json.optBoolean("ok") -> {
                save(ctx, json)
                true
            }
            else -> false
        }
    }

    fun errorText(error: String): String = when (error) {
        "invalid_code" -> "Code မှားနေပါတယ်။ ပြန်စစ်ပြီး ထည့်ပါ။"
        "device_mismatch" -> "ဒီ code က တခြားဖုန်းမှာ သုံးထားပြီးပါပြီ။"
        "expired" -> "သက်တမ်း ကုန်သွားပါပြီ။ Code အသစ် ဝယ်ပါ။"
        "disabled", "revoked" -> "ဒီ code ကို ပိတ်ထားပါတယ်။ ရောင်းသူကို ဆက်သွယ်ပါ။"
        "rate_limited" -> "အကြိမ်များများ မှားထည့်ထားလို့ ခဏ စောင့်ပါ။"
        else -> "ဝင်မရပါ။ ပြန်စမ်းပါ။"
    }
}

@Composable
fun VoucherScreen(onValid: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().background(Zc.Back).padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Arielvpn-v2", color = Zc.Text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Voucher code ထည့်ပြီး ဝင်ပါ\nဖုန်း ၁ လုံး · ၃၀ ရက်",
            color = Zc.TextDim, fontSize = 15.sp, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase(); error = null },
            label = { Text("Voucher code") },
            placeholder = { Text("XXXX-XXXX-XXXX-XXXX") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Zc.Text, unfocusedTextColor = Zc.Text,
                focusedBorderColor = Zc.Accent, unfocusedBorderColor = Zc.Border,
                focusedLabelColor = Zc.Accent, unfocusedLabelColor = Zc.TextDim,
                cursorColor = Zc.Accent,
            ),
        )
        error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = Zc.Bad, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                if (code.isBlank() || busy) return@Button
                busy = true
                scope.launch {
                    val err = VoucherAuth.redeem(ctx, code)
                    busy = false
                    if (err == null) onValid() else error = err
                }
            },
            enabled = !busy && code.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Zc.Accent),
        ) {
            if (busy) CircularProgressIndicator(color = Zc.Back, modifier = Modifier.height(22.dp))
            else Text("ဝင်မည်", fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}
