package com.mobcore.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val Ink = Color(0xFF070B13)
private val CardInk = Color(0xFF121826)
private val Cyan = Color(0xFF7EE7FF)
private val Gold = Color(0xFFF6D36A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Cyan, background = Ink, surface = CardInk)) {
                MobCoreApp(this)
            }
        }
    }
}

private enum class Screen { SPLASH, WELCOME, AUTH, API, HOME, PERMISSIONS, DEVICE, SUPPORT, SETTINGS }

@Composable
private fun MobCoreApp(activity: Activity) {
    val store = remember { SecureStore(activity) }
    val api = remember { MobApi(BuildConfig.API_BASE_URL) }
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf(Screen.SPLASH) }
    var token by remember { mutableStateOf(store.get("token")) }
    var deviceId by remember { mutableStateOf(store.get("device_id")) }
    var credential by remember { mutableStateOf(store.get("credential")) }
    var apiKey by remember { mutableStateOf(store.get("api_key")) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var help by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<JSONObject?>(null) }
    var live by remember { mutableStateOf("Connecting") }

    LaunchedEffect(Unit) {
        delay(900)
        screen = if (apiKey.isNullOrBlank()) Screen.WELCOME else Screen.API
    }
    LaunchedEffect(credential) {
        val secret = credential ?: return@LaunchedEffect
        while (true) {
            runCatching {
                val status = api.heartbeat(secret, battery(activity), network(activity))
                live = if (status.optBoolean("ok")) "Live" else "Sync pending"
                val commands = api.commands(secret)
                val items = commands.optJSONArray("commands")
                if (items != null && items.length() > 0) pending = items.getJSONObject(0)
            }.onFailure { live = "Offline" }
            delay(8000)
        }
    }
    BackHandler(enabled = screen != Screen.AUTH && screen != Screen.SPLASH && screen != Screen.WELCOME) {
        screen = if (screen == Screen.API) Screen.HOME else Screen.API
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF102033), Ink)))) {
        when (screen) {
            Screen.SPLASH -> CenterText("MOB CORE", "One device. One identity.")
            Screen.WELCOME -> Welcome { screen = Screen.AUTH }
            Screen.AUTH -> Auth(register, email, password, message, { email = it }, { password = it }, { register = !register }) {
                scope.launch {
                    runCatching {
                        val access = if (register) api.register(email, password) else api.login(email, password)
                        val enrolled = api.enroll(access, Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE)
                        store.put("token", access); store.put("device_id", enrolled.getString("device_id"))
                        store.put("credential", enrolled.getString("device_credential")); store.put("api_key", enrolled.getString("api_key"))
                        token = access; deviceId = enrolled.getString("device_id"); credential = enrolled.getString("device_credential"); apiKey = enrolled.getString("api_key")
                        screen = Screen.API
                    }.onFailure { message = it.message }
                }
            }
            Screen.API -> ApiCenter(apiKey.orEmpty(), { help = true }, { activity.finish() }, { screen = Screen.HOME }) {
                copy(activity, "MOB_CORE_API=${BuildConfig.API_BASE_URL}/v1\nAuthorization: Bearer $apiKey")
                activity.finish()
            }
            Screen.HOME -> Home(live, { screen = Screen.API }, { screen = Screen.PERMISSIONS }, { screen = Screen.DEVICE }, { screen = Screen.SUPPORT }, { screen = Screen.SETTINGS })
            Screen.PERMISSIONS -> Permissions(activity) { screen = Screen.HOME }
            Screen.DEVICE -> DevicePage(deviceId.orEmpty(), live) { screen = Screen.HOME }
            Screen.SUPPORT -> Support(pending) { approved ->
                val command = pending
                pending = null
                if (command != null && credential != null) scope.launch { runCatching { api.result(credential!!, command.getString("id"), if (approved) "approved" else "rejected") } }
            }
            Screen.SETTINGS -> Settings({ screen = Screen.HOME }) {
                store.clear(); token = null; apiKey = null; credential = null; deviceId = null; screen = Screen.AUTH
            }
        }
    }
    if (help) AlertDialog(onDismissRequest = { help = false }, title = { Text("API help") }, text = { Text("This key is for your own enrolled device. It cannot bypass Android permissions. Sensitive actions need your approval on this phone.") }, confirmButton = { TextButton(onClick = { help = false }) { Text("Close") } })
}

@Composable private fun CenterText(title: String, subtitle: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        Text(title, color = Gold, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black)
        Text(subtitle, color = Cyan)
    }
}

@Composable private fun Welcome(onNext: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("MOB CORE", color = Gold, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black)
        Text("Your device. Your API. Your approval.", color = Color.White)
        Spacer(Modifier.height(18.dp))
        Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) { Text("Get started") }
    }
}

@Composable private fun Auth(register: Boolean, email: String, password: String, message: String?, onEmail: (String) -> Unit, onPassword: (String) -> Unit, onMode: () -> Unit, onSubmit: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (register) "Create account" else "Sign in", color = Gold, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
        OutlinedTextField(email, onEmail, label = { Text("Email") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(password, onPassword, label = { Text("Password") }, modifier = Modifier.fillMaxWidth())
        if (message != null) Text(message, color = Color(0xFFFF8A80))
        Button(onClick = onSubmit, modifier = Modifier.fillMaxWidth()) { Text(if (register) "Create and enroll" else "Sign in") }
        TextButton(onClick = onMode) { Text(if (register) "I already have an account" else "Create a new account") }
    }
}

@Composable private fun ApiCenter(key: String, onHelp: () -> Unit, onClose: () -> Unit, onBack: () -> Unit, onCopy: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("YOUR DEVICE API", color = Cyan, fontWeight = FontWeight.Bold)
        Text("MOB CORE", color = Gold, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black)
        Card(colors = CardDefaults.cardColors(containerColor = CardInk), shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text("One-time · scoped · revocable", color = Color(0xFFB7C0D0))
                Text(key.take(12) + "••••••••", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        Button(onClick = onCopy, modifier = Modifier.fillMaxWidth()) { Text("COPY API") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onHelp) { Text("?") }
            OutlinedButton(onClick = onClose) { Text("×") }
            OutlinedButton(onClick = onBack) { Text("Back") }
        }
    }
}

@Composable private fun Home(live: String, onApi: () -> Unit, onPermissions: () -> Unit, onDevice: () -> Unit, onSupport: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Home", color = Gold, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
        Text("Real-time status: $live", color = Cyan)
        Tile("API Center", "Copy your scoped device API", onApi)
        Tile("Permissions", "Real Android permission status", onPermissions)
        Tile("Device", "Model, battery, network", onDevice)
        Tile("Support", "Approve a live request", onSupport)
        Tile("Settings", "Account and deletion", onSettings)
    }
}

@Composable private fun Tile(title: String, subtitle: String, onClick: () -> Unit) {
    Card(onClick = onClick, colors = CardDefaults.cardColors(containerColor = CardInk), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { Text(title, color = Color.White, fontWeight = FontWeight.Bold); Text(subtitle, color = Color(0xFFB7C0D0)) }
    }
}

@Composable private fun Permissions(context: Context, onBack: () -> Unit) {
    val items = listOf("Camera" to Manifest.permission.CAMERA, "Microphone" to Manifest.permission.RECORD_AUDIO, "Location" to Manifest.permission.ACCESS_COARSE_LOCATION, "Notifications" to Manifest.permission.POST_NOTIFICATIONS)
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("Permission Center", color = Gold, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
        items.forEach { (label, permission) ->
            val granted = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            Card(colors = CardDefaults.cardColors(containerColor = CardInk)) { Text("$label · ${if (granted) "Granted" else "Not granted"}", Modifier.padding(14.dp), color = if (granted) Cyan else Color.White) }
        }
    }
}

@Composable private fun DevicePage(id: String, live: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("Device", color = Gold, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
        Text("ID: $id", color = Color.White)
        Text("${Build.MANUFACTURER} ${Build.MODEL}", color = Color.White)
        Text("Android ${Build.VERSION.RELEASE}", color = Color.White)
        Text(live, color = Cyan)
    }
}

@Composable private fun Support(pending: JSONObject?, onDecision: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Live support", color = Gold, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
        if (pending == null) Text("No request waiting. Sensitive actions never start without your approval.", color = Color.White)
        else {
            Text("Request: ${pending.optString("type")}", color = Cyan)
            Button(onClick = { onDecision(true) }, modifier = Modifier.fillMaxWidth()) { Text("Approve") }
            OutlinedButton(onClick = { onDecision(false) }, modifier = Modifier.fillMaxWidth()) { Text("Reject") }
        }
    }
}

@Composable private fun Settings(onBack: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("Settings", color = Gold, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
        Text("MOB CORE only controls this enrolled device. Nothing runs hidden.", color = Color.White)
        OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) { Text("Delete local account session") }
    }
}

private fun copy(context: Context, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("MOB CORE API", value))
    Toast.makeText(context, "API copied", Toast.LENGTH_SHORT).show()
}

private fun battery(context: Context): Int? = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it >= 0 }
private fun network(context: Context): String = if (context.getSystemService(Context.CONNECTIVITY_SERVICE) != null) "connected" else "unknown"

private class SecureStore(context: Context) {
    private val prefs = context.getSharedPreferences("mobcore", Context.MODE_PRIVATE)
    fun get(key: String) = prefs.getString(key, null)
    fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()
    fun clear() = prefs.edit().clear().apply()
}

private class MobApi(base: String) {
    private val root = base.trimEnd('/')
    private val client = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val json = "application/json".toMediaType()
    fun register(email: String, password: String) = post("/v1/auth/register", JSONObject().put("email", email).put("password", password)).getString("access_token")
    fun login(email: String, password: String) = post("/v1/auth/login", JSONObject().put("email", email).put("password", password)).getString("access_token")
    fun enroll(token: String, maker: String, model: String, version: String) = post("/v1/devices/enroll", JSONObject().put("manufacturer", maker).put("model", model).put("android_version", version), token)
    fun heartbeat(credential: String, battery: Int?, network: String) = post("/v1/devices/heartbeat", JSONObject().put("battery_percent", battery ?: JSONObject.NULL).put("network_type", network), device = credential)
    fun commands(credential: String) = get("/v1/devices/commands", device = credential)
    fun result(credential: String, id: String, type: String) = post("/v1/commands/$id/result", JSONObject().put("type", type), device = credential)
    private fun post(path: String, body: JSONObject, token: String? = null, device: String? = null) = call("POST", path, body, token, device)
    private fun get(path: String, device: String) = call("GET", path, null, null, device)
    private fun call(method: String, path: String, body: JSONObject?, token: String?, device: String?): JSONObject {
        val request = Request.Builder().url(root + path).method(method, body?.toString()?.toRequestBody(json)).apply {
            if (token != null) header("Authorization", "Bearer $token")
            if (device != null) header("X-Device-Credential", device)
        }.build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val parsed = if (text.isBlank()) JSONObject() else JSONObject(text)
            if (!response.isSuccessful) throw IllegalStateException(parsed.optString("detail", "Request failed"))
            return parsed
        }
    }
}
