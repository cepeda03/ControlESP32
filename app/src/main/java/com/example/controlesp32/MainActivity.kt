package com.example.controlesp32

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ESP32_NAME = "ESP32_Sensor"
private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

class MainActivity : ComponentActivity() {

    private var btSocket: BluetoothSocket? = null
    private var outStream: OutputStream? = null
    private var inStream: InputStream? = null

    private val requestPerms = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* no-op */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pedimos permisos en runtime (Android 12+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requestPerms.launch(
                arrayOf(
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN
                )
            )
        } else {
            // En Android < 12 normalmente basta con BLUETOOTH/ADMIN del manifest.
            // (Location sólo si hicieras scan, aquí NO escaneamos)
        }

        setContent {
            AppUI(
                onConnect = { onConnectPressed() },
                onDisconnect = { disconnect() },
                onArm = { sendLine("ARM") },
                onDisarm = { sendLine("DISARM") },
                onSetThreshold = { cm -> sendLine("TH=$cm") }
            )
        }
    }

    private fun onConnectPressed() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) {
            toast("Este teléfono no tiene Bluetooth")
            return
        }
        if (!adapter.isEnabled) {
            toast("Activa el Bluetooth y empareja primero con $ESP32_NAME")
            return
        }

        // Buscar dispositivo EMPAREJADO llamado ESP32_Sensor
        val device = adapter.bondedDevices.firstOrNull { it.name == ESP32_NAME }
        if (device == null) {
            toast("No encuentro '$ESP32_NAME' emparejado. Ve a Ajustes > Bluetooth y empareja.")
            return
        }

        // Conectar en hilo aparte (coroutine)
        connectToDevice(device, adapter)
    }

    private fun connectToDevice(device: BluetoothDevice, adapter: BluetoothAdapter) {
        // Permiso Android 12+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) {
                toast("Falta permiso BLUETOOTH_CONNECT (Android 12+)")
                return
            }
        }

        // Cerramos conexión previa si existía
        disconnect()

        Thread {
            try {
                adapter.cancelDiscovery()
                val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socket.connect()

                btSocket = socket
                outStream = socket.outputStream
                inStream = socket.inputStream

                runOnUiThread { toast("✅ Conectado a $ESP32_NAME") }

                // Opcional: escuchar mensajes del ESP32 (si tú mandas distancia por BT)
                listenIncoming()

            } catch (e: Exception) {
                runOnUiThread { toast("❌ Error conectando: ${e.message}") }
                disconnect()
            }
        }.start()
    }

    private fun listenIncoming() {
        val input = inStream ?: return
        val buffer = ByteArray(256)
        val sb = StringBuilder()

        try {
            while (btSocket?.isConnected == true) {
                val n = input.read(buffer)
                if (n > 0) {
                    val chunk = String(buffer, 0, n)
                    sb.append(chunk)

                    // Procesa líneas completas si el ESP32 manda \n
                    while (true) {
                        val idx = sb.indexOf("\n")
                        if (idx == -1) break
                        val line = sb.substring(0, idx).trim()
                        sb.delete(0, idx + 1)

                        // Aquí podrías mostrarlo en pantalla si quisieras
                        // (por ahora solo debug con Toast corto)
                        if (line.isNotEmpty()) {
                            runOnUiThread {
                                // Evita spamear: muestra solo si quieres
                                // toast("ESP32: $line")
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Se corta al desconectar
        }
    }

    private fun sendLine(text: String) {
        val out = outStream
        if (out == null) {
            toast("Primero conecta al ESP32")
            return
        }
        try {
            out.write((text + "\n").toByteArray())
            out.flush()
            toast("📤 Enviado: $text")
        } catch (e: Exception) {
            toast("❌ Error enviando: ${e.message}")
        }
    }

    private fun disconnect() {
        try { inStream?.close() } catch (_: Exception) {}
        try { outStream?.close() } catch (_: Exception) {}
        try { btSocket?.close() } catch (_: Exception) {}

        inStream = null
        outStream = null
        btSocket = null
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun AppUI(
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onArm: () -> Unit,
    onDisarm: () -> Unit,
    onSetThreshold: (Int) -> Unit
) {
    var thresholdText by remember { mutableStateOf("300") }

    MaterialTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("CONTROL SENSOR DE PROXIMIDAD", style = MaterialTheme.typography.titleLarge)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onConnect) { Text("CONECTAR") }
                OutlinedButton(onClick = onDisconnect) { Text("DESCONECTAR") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onArm) { Text("ARMAR") }
                Button(onClick = onDisarm) { Text("DESARMAR") }
            }

            OutlinedTextField(
                value = thresholdText,
                onValueChange = { thresholdText = it.filter { c -> c.isDigit() }.take(4) },
                label = { Text("Umbral (cm) - envía TH=...") }
            )

            Button(onClick = {
                val cm = thresholdText.toIntOrNull() ?: 300
                onSetThreshold(cm)
            }) {
                Text("ENVIAR UMBRAL")
            }

            Text(
                "Requisitos:\n" +
                        "1) Empareja el teléfono con '$ESP32_NAME' en Ajustes > Bluetooth\n" +
                        "2) Luego presiona CONECTAR\n" +
                        "3) ARMAR / DESARMAR envía comandos por Bluetooth (SPP)"
            )
        }
    }
}
