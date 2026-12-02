package com.example.smarttraffic

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

class ControlActivity : AppCompatActivity() {

    private val auth by lazy { FirebaseAuth.getInstance() }
    private val db: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance().apply {
            // Desactiva la caché offline persistente redundante de Firestore para que OfflineDbHelper
            // cifrado (AES-256-GCM) sea la única fuente de verdad offline
            try {
                firestoreSettings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                    .build()
            } catch (_: IllegalStateException) {
                // La instancia ya fue inicializada previamente en esta sesión
            }
        }
    }
    private lateinit var offlineDb: OfflineDbHelper

    private var pollingJob: Job? = null
    private val isSyncing = AtomicBoolean(false)
    private var lastMcuBufCount = 0

    private lateinit var tvConnectionBadge: TextView
    private lateinit var ledRed: View
    private lateinit var ledYellow: View
    private lateinit var ledGreen: View
    private lateinit var tvModeBadge: TextView
    private lateinit var tvLightState: TextView
    private lateinit var tvFailSafe: TextView
    private lateinit var tvDistanceValue: TextView
    private lateinit var tvFlowTag: TextView
    private lateinit var tvCo2Value: TextView
    private lateinit var tvCloudTag: TextView
    private lateinit var etIp: EditText
    private lateinit var tvOfflineStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (auth.currentUser == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_control)
        offlineDb = OfflineDbHelper(applicationContext)
        bindViews()

        val prefs = getSharedPreferences("smarttraffic_prefs", Context.MODE_PRIVATE)
        etIp.setText(prefs.getString("arduino_ip", Config.DEFAULT_ARDUINO_IP))

        if (Config.API_TOKEN == "CONFIGURAR_EN_LOCAL_PROPERTIES") {
            Toast.makeText(
                this,
                "Configura SMARTTRAFFIC_API_TOKEN en local.properties",
                Toast.LENGTH_LONG
            ).show()
        }

        findViewById<ImageButton>(R.id.btnSalir).setOnClickListener {
            auth.signOut()
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }

        findViewById<ImageButton>(R.id.btnRefresh).setOnClickListener {
            saveCurrentIp()
            executeRequest("GET", "/status", "lectura_telemetria", logToCloud = true)
        }

        tvConnectionBadge.setOnClickListener {
            if (lastMcuBufCount > 0) {
                executeRequest("POST", "/buffer/clear", "lectura_telemetria", logToCloud = false)
                Toast.makeText(this, "Limpiando buffer SRAM del nodo IoT...", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnGreen).setOnClickListener {
            saveCurrentIp()
            executeRequest("POST", "/mode/green", "override_green", logToCloud = true)
        }

        findViewById<MaterialButton>(R.id.btnRed).setOnClickListener {
            saveCurrentIp()
            executeRequest("POST", "/mode/red", "override_red", logToCloud = true)
        }

        findViewById<MaterialButton>(R.id.btnRestart).setOnClickListener {
            saveCurrentIp()
            executeRequest("POST", "/mode/sequence", "auto_fsm", logToCloud = true)
        }

        findViewById<LinearLayout>(R.id.barOfflineStatus).setOnClickListener {
            syncOfflineEvents()
            Toast.makeText(this, "Intentando sincronizar respaldo local...", Toast.LENGTH_SHORT).show()
        }

        updateOfflineFooter()
        syncOfflineEvents()
    }

    override fun onDestroy() {
        pollingJob?.cancel()
        if (::offlineDb.isInitialized) {
            offlineDb.close()
        }
        super.onDestroy()
    }

    private fun bindViews() {
        tvConnectionBadge = findViewById(R.id.tvConnectionBadge)
        ledRed = findViewById(R.id.ledRed)
        ledYellow = findViewById(R.id.ledYellow)
        ledGreen = findViewById(R.id.ledGreen)
        tvModeBadge = findViewById(R.id.tvModeBadge)
        tvLightState = findViewById(R.id.tvLightState)
        tvFailSafe = findViewById(R.id.tvFailSafe)
        tvDistanceValue = findViewById(R.id.tvDistanceValue)
        tvFlowTag = findViewById(R.id.tvFlowTag)
        tvCo2Value = findViewById(R.id.tvCo2Value)
        tvCloudTag = findViewById(R.id.tvCloudTag)
        etIp = findViewById(R.id.etIp)
        tvOfflineStatus = findViewById(R.id.tvOfflineStatus)
    }

    override fun onResume() {
        super.onResume()
        startTelemetryPolling()
    }

    override fun onPause() {
        super.onPause()
        pollingJob?.cancel()
    }

    private fun startTelemetryPolling() {
        pollingJob?.cancel()
        pollingJob = lifecycleScope.launch {
            while (isActive) {
                executeRequest("GET", "/status", "lectura_telemetria", logToCloud = false)
                delay(Config.POLLING_INTERVAL_MS)
            }
        }
    }

    private fun saveCurrentIp() {
        val host = etIp.text.toString().trim()
        getSharedPreferences("smarttraffic_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("arduino_ip", host)
            .apply()
    }

    private fun hasInternetConnection(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun executeRequest(method: String, endpoint: String, accion: String, logToCloud: Boolean) {
        val host = etIp.text.toString().trim()
        if (!IntegrityUtils.isValidHost(host)) {
            setOfflineBadge("IP inválida")
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                val url = URI("http://$host$endpoint").toURL()
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    setRequestProperty("X-API-KEY", Config.API_TOKEN)
                    connectTimeout = 3000
                    readTimeout = 3000
                    if (method == "POST") {
                        doOutput = true
                        setFixedLengthStreamingMode(0)
                        outputStream.close()
                    }
                }

                val code = conn.responseCode
                val body = if (code in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else {
                    conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                }

                if (code == 200) {
                    if (!IntegrityUtils.verifyPayloadIntegrity(body)) {
                        withContext(Dispatchers.Main) {
                            setOfflineBadge("Integridad CRC inválida")
                        }
                        return@launch
                    }

                    val json = JSONObject(body)
                    withContext(Dispatchers.Main) {
                        updateDashboardUI(json)
                    }
                    if (logToCloud) {
                        saveToFirestoreOrCache(accion, body.trim())
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        setOfflineBadge("Rechazado ($code)")
                    }
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    setOfflineBadge("Offline • Sin señal")
                }
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun updateDashboardUI(json: JSONObject) {
        val mode = json.optInt("mode", 0)
        val light = json.optString("light", "GREEN")
        val distCm = json.optInt("dist_cm", 999)
        val co2 = json.optDouble("co2_g", 0.0)
        val remainingSec = json.optInt("remaining_s", 0)
        val mcuBuf = json.optInt("mcu_buf", 0)
        lastMcuBufCount = mcuBuf

        tvConnectionBadge.text = if (mcuBuf > 0) "● Online • MCU Buf: $mcuBuf" else "● Online • Wi-Fi"
        tvConnectionBadge.setBackgroundResource(R.drawable.bg_pill_green)
        tvConnectionBadge.setTextColor(ContextCompat.getColor(this, R.color.emerald_text))

        ledRed.setBackgroundResource(if (light == "RED") R.drawable.led_red_on else R.drawable.led_off)
        ledYellow.setBackgroundResource(if (light == "YELLOW") R.drawable.led_amber_on else R.drawable.led_off)
        ledGreen.setBackgroundResource(if (light == "GREEN") R.drawable.led_green_on else R.drawable.led_off)

        tvLightState.text = when (light) {
            "RED" -> "Luz Roja Activa"
            "YELLOW" -> "Luz Amarilla Activa"
            else -> "Luz Verde Activa"
        }

        if (mode == 0) {
            tvModeBadge.text = "MODO: AUTOMÁTICO (FSM)"
            tvModeBadge.setBackgroundResource(R.drawable.bg_pill_blue)
            tvModeBadge.setTextColor(ContextCompat.getColor(this, R.color.cobalt_primary))
            tvFailSafe.text = "Fail-Safe: Listo (${Config.OVERRIDE_FAILSAFE_SEC}s)"
        } else {
            tvModeBadge.text = if (mode == 2) "MODO: OVERRIDE VERDE" else "MODO: OVERRIDE ROJO"
            tvModeBadge.setBackgroundResource(R.drawable.bg_pill_amber)
            tvModeBadge.setTextColor(ContextCompat.getColor(this, R.color.amber_text))
            tvFailSafe.text = "Auto-retorno en ${remainingSec}s"
        }

        if (distCm >= 999) {
            tvDistanceValue.text = "-- cm"
            tvFlowTag.text = "Sin detección"
            tvFlowTag.setBackgroundResource(R.drawable.bg_pill_blue)
            tvFlowTag.setTextColor(ContextCompat.getColor(this, R.color.cobalt_primary))
        } else {
            tvDistanceValue.text = "$distCm cm"
            if (distCm < 25) {
                tvFlowTag.text = "Flujo Alto"
                tvFlowTag.setBackgroundResource(R.drawable.bg_pill_amber)
                tvFlowTag.setTextColor(ContextCompat.getColor(this, R.color.amber_text))
            } else {
                tvFlowTag.text = "Tránsito Fluido"
                tvFlowTag.setBackgroundResource(R.drawable.bg_pill_green)
                tvFlowTag.setTextColor(ContextCompat.getColor(this, R.color.emerald_text))
            }
        }

        tvCo2Value.text = String.format(Locale.US, "%.1f g", co2)
    }

    private fun setOfflineBadge(label: String) {
        lastMcuBufCount = 0
        tvConnectionBadge.text = "● $label"
        tvConnectionBadge.setBackgroundResource(R.drawable.bg_pill_red)
        tvConnectionBadge.setTextColor(ContextCompat.getColor(this, R.color.crimson_text))
    }

    private fun saveToFirestoreOrCache(accion: String, valor: String) {
        val uid = auth.currentUser?.uid ?: return

        if (!hasInternetConnection()) {
            cacheEventOffline(uid, accion, valor)
            return
        }

        val payload = hashMapOf(
            "uid" to uid,
            "accion" to accion,
            "valor" to valor.take(512),
            "fecha" to FieldValue.serverTimestamp()
        )
        db.collection("eventos").add(payload)
            .addOnSuccessListener {
                setCloudTag(synced = true)
                syncOfflineEvents()
            }
            .addOnFailureListener {
                cacheEventOffline(uid, accion, valor)
            }
    }

    private fun cacheEventOffline(uid: String, accion: String, valor: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            offlineDb.insertEvent(uid, accion, valor.take(512))
            val count = offlineDb.countPending()
            withContext(Dispatchers.Main) {
                setCloudTag(synced = false)
                tvOfflineStatus.text = "Respaldo local cifrado • $count eventos pendientes"
            }
        }
    }

    private suspend fun uploadEventToFirestore(ev: PendingEvent): Boolean =
        suspendCancellableCoroutine { cont ->
            val payload = hashMapOf(
                "uid" to ev.uid,
                "accion" to ev.accion,
                "valor" to ev.valor.take(512),
                "fecha" to FieldValue.serverTimestamp()
            )
            db.collection("eventos").add(payload)
                .addOnSuccessListener {
                    if (cont.isActive) cont.resume(true)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(false)
                }
        }

    private fun syncOfflineEvents() {
        if (!hasInternetConnection()) {
            updateOfflineFooter()
            return
        }
        if (!isSyncing.compareAndSet(false, true)) return

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val pending = offlineDb.getPendingEvents()
                if (pending.isEmpty()) {
                    withContext(Dispatchers.Main) { updateOfflineFooter() }
                    return@launch
                }

                var syncedAny = false
                for (ev in pending) {
                    if (!isActive || !hasInternetConnection()) break
                    val uploaded = uploadEventToFirestore(ev)
                    if (uploaded) {
                        offlineDb.deleteEvent(ev.id)
                        syncedAny = true
                    } else {
                        break
                    }
                }

                val remaining = offlineDb.countPending()
                withContext(Dispatchers.Main) {
                    if (syncedAny && remaining == 0) {
                        setCloudTag(synced = true)
                    }
                    tvOfflineStatus.text = "Respaldo local cifrado • $remaining eventos pendientes"
                }
            } finally {
                isSyncing.set(false)
            }
        }
    }

    private fun setCloudTag(synced: Boolean) {
        if (synced) {
            tvCloudTag.text = "Sincronizado (Cloud)"
            tvCloudTag.setBackgroundResource(R.drawable.bg_pill_green)
            tvCloudTag.setTextColor(ContextCompat.getColor(this, R.color.emerald_text))
        } else {
            tvCloudTag.text = "Respaldo Local"
            tvCloudTag.setBackgroundResource(R.drawable.bg_pill_amber)
            tvCloudTag.setTextColor(ContextCompat.getColor(this, R.color.amber_text))
        }
    }

    private fun updateOfflineFooter() {
        lifecycleScope.launch(Dispatchers.IO) {
            val count = offlineDb.countPending()
            withContext(Dispatchers.Main) {
                tvOfflineStatus.text = "Respaldo local cifrado • $count eventos pendientes"
            }
        }
    }
}