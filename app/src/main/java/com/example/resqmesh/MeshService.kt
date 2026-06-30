package com.example.resqmesh

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.*
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.util.*

class MeshService : Service() {

    private val binder = MeshBinder()
    private val gson = Gson()
    private val TAG = "MeshService"
    
    private val _allPackets = MutableStateFlow<List<MessagePacket>>(emptyList())
    val allPackets = _allPackets.asStateFlow()
    
    private val _connectedPeers = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeers = _connectedPeers.asStateFlow()

    private val seenIds = mutableSetOf<String>()
    private val peers = mutableSetOf<String>()
    
    // Unique ID for this device session to prevent connection collisions
    private val myEndpointId = UUID.randomUUID().toString()
    
    // Queue for SOS messages sent while offline
    private val pendingSOS = Collections.synchronizedList(mutableListOf<MessagePacket>())
    
    inner class MeshBinder : Binder() {
        fun getService(): MeshService = this@MeshService
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        startForeground(1, createForegroundNotification())
        loadFromDisk()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startMesh()
        return START_STICKY
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        
        val soundUri = Uri.parse("android.resource://$packageName/raw/sos_beep")
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .build()

        // SOS Channel - Changed ID to force refresh
        val sosChannel = NotificationChannel("SOS_ALERTS", "Emergency SOS", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Critical SOS alerts from mesh"
            enableLights(true)
            lightColor = android.graphics.Color.RED
            setSound(soundUri, audioAttributes)
        }
        
        // Missing Person Channel - Changed ID to force refresh
        val missingChannel = NotificationChannel("MISSING_REPORTS", "Missing Person", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Missing person reports from mesh"
            enableLights(true)
            lightColor = android.graphics.Color.YELLOW
            setSound(soundUri, audioAttributes)
        }
        
        // General Channel
        val generalChannel = NotificationChannel("GENERAL", "Mesh Notifications", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "General mesh traffic and resources"
        }
        
        nm.createNotificationChannels(listOf(sosChannel, missingChannel, generalChannel))
    }

    private fun createForegroundNotification(): Notification {
        return NotificationCompat.Builder(this, "GENERAL")
            .setContentTitle("ResQMesh Active")
            .setContentText("Mesh network is running in the background")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
    }

    private val connectionCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            Nearby.getConnectionsClient(this@MeshService).acceptConnection(id, payloadCallback)
        }
        override fun onConnectionResult(id: String, res: ConnectionResolution) {
            if (res.status.statusCode == ConnectionsStatusCodes.STATUS_OK) {
                peers.add(id)
                _connectedPeers.value = peers.toSet()
                flushPendingSOS()
            }
        }
        override fun onDisconnected(id: String) {
            peers.remove(id)
            _connectedPeers.value = peers.toSet()
        }
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            if (payload.type == Payload.Type.BYTES) {
                val bytes = payload.asBytes() ?: return
                try {
                    val json = String(bytes, StandardCharsets.UTF_8)
                    val packet = gson.fromJson(json, MessagePacket::class.java) ?: return
                    if (!seenIds.contains(packet.id)) {
                        processAndRelay(packet, id)
                        showNotificationForPacket(packet)
                    }
                } catch (e: Exception) { Log.e(TAG, "Parse error", e) }
            }
        }
        override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) {}
    }

    fun sendPacket(packet: MessagePacket) {
        if (packet.type == PacketType.SOS && peers.isEmpty()) {
            pendingSOS.add(packet)
            Log.d(TAG, "No peers connected. SOS queued for delivery.")
        }
        processAndRelay(packet, null)
    }

    private fun flushPendingSOS() {
        if (pendingSOS.isNotEmpty()) {
            Log.d(TAG, "New connection established. Flushing ${pendingSOS.size} pending SOS messages.")
            synchronized(pendingSOS) {
                val iterator = pendingSOS.iterator()
                while (iterator.hasNext()) {
                    val pkt = iterator.next()
                    broadcast(pkt, null)
                    iterator.remove()
                }
            }
        }
    }

    private fun processAndRelay(packet: MessagePacket, sourceId: String?) {
        if (seenIds.contains(packet.id)) return
        seenIds.add(packet.id)
        val currentList = _allPackets.value.toMutableList()
        currentList.add(packet)
        _allPackets.value = currentList
        saveToDisk()
        if (packet.hopCount < packet.maxHops) {
            broadcast(packet.copy(hopCount = packet.hopCount + 1), sourceId)
        }
    }

    private fun broadcast(packet: MessagePacket, excludeId: String?) {
        val targets = peers.filter { it != excludeId }
        if (targets.isEmpty()) return
        val json = gson.toJson(packet)
        val payload = Payload.fromBytes(json.toByteArray(StandardCharsets.UTF_8))
        Nearby.getConnectionsClient(this).sendPayload(targets, payload)
    }

    private fun showNotificationForPacket(packet: MessagePacket) {
        val nm = getSystemService(NotificationManager::class.java)
        val channelId = when(packet.type) {
            PacketType.SOS -> "SOS_ALERTS"
            PacketType.MISSING_PERSON -> "MISSING_REPORTS"
            else -> "GENERAL"
        }
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle(when(packet.type) {
                PacketType.SOS -> "🚨 EMERGENCY SOS"
                PacketType.MISSING_PERSON -> "👤 MISSING PERSON"
                PacketType.REQUEST -> "📦 RESOURCE REQUEST"
                PacketType.OFFER -> "🤝 RESOURCE OFFER"
                else -> "New Mesh Message"
            })
            .setContentText(packet.content)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        nm.notify(packet.id.hashCode(), notification)
    }

    private fun startMesh() {
        val client = Nearby.getConnectionsClient(this)
        val name = Build.MODEL
        client.stopAllEndpoints()
        
        // High power options for rapid connectivity
        val advOptions = AdvertisingOptions.Builder()
            .setStrategy(Strategy.P2P_CLUSTER)
            .setLowPower(false) 
            .build()
        val discOptions = DiscoveryOptions.Builder()
            .setStrategy(Strategy.P2P_CLUSTER)
            .setLowPower(false)
            .build()

        client.startAdvertising(name, "com.example.resqmesh.ULTRA_FAST_MESH_V3", connectionCallback, advOptions)
        client.startDiscovery("com.example.resqmesh.ULTRA_FAST_MESH_V3", object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
                // Rule: Smaller ID initiates connection to avoid collisions
                if (myEndpointId < id) {
                    Log.d(TAG, "Found endpoint $id. Initiating connection...")
                    client.requestConnection(name, id, connectionCallback)
                } else {
                    Log.d(TAG, "Found endpoint $id. Waiting for them to initiate.")
                }
            }
            override fun onEndpointLost(id: String) {}
        }, discOptions)
    }

    private fun saveToDisk() {
        val json = gson.toJson(_allPackets.value)
        getSharedPreferences("mesh_storage", Context.MODE_PRIVATE).edit().putString("saved_packets", json).apply()
    }

    private fun loadFromDisk() {
        val prefs = getSharedPreferences("mesh_storage", Context.MODE_PRIVATE)
        val json = prefs.getString("saved_packets", null) ?: return
        try {
            val type = object : TypeToken<List<MessagePacket>>() {}.type
            val list: List<MessagePacket> = gson.fromJson(json, type)
            val now = System.currentTimeMillis()
            val filtered = list.filter { now - it.timestamp < 7 * 24 * 60 * 60 * 1000L }
            filtered.forEach { seenIds.add(it.id) }
            _allPackets.value = filtered
        } catch (e: Exception) { Log.e(TAG, "Load error", e) }
    }

    override fun onDestroy() {
        super.onDestroy()
        Nearby.getConnectionsClient(this).stopAllEndpoints()
    }
}
