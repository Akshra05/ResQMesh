package com.example.resqmesh

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.resqmesh.ui.theme.ResQMeshTheme
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.*
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import kotlin.random.Random

private const val TAG = "ResQMesh"

class MainActivity : ComponentActivity() {

    private var meshService by mutableStateOf<MeshService?>(null)
    private var isBound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as MeshService.MeshBinder
            meshService = binder.getService()
            isBound = true
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            meshService = null
            isBound = false
        }
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        try {
            MapLibre.getInstance(this)
        } catch (e: Exception) {
            Log.e(TAG, "MapLibre Init Failed", e)
        }
        
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        val serviceIntent = Intent(this, MeshService::class.java)
        startForegroundService(serviceIntent)
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE)

        setContent {
            val context = LocalContext.current
            ResQMeshTheme {
                val currentService = meshService
                val allPackets by if (currentService != null) currentService.allPackets.collectAsState() else remember { mutableStateOf(emptyList<MessagePacket>()) }
                val peers by if (currentService != null) currentService.connectedPeers.collectAsState() else remember { mutableStateOf(emptySet<String>()) }

                MainView(
                    allPackets = allPackets,
                    peerCount = peers.size,
                    onSend = { packet ->
                        val service = meshService
                        if (service != null) {
                            service.sendPacket(packet)
                            if (peers.isEmpty()) {
                                android.widget.Toast.makeText(context, "Signal queued - will send when peers connect", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            android.widget.Toast.makeText(context, "Mesh service starting...", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                    onStart = { /* Service already handles start */ },
                    fusedLocationClient = fusedLocationClient
                )
            }
        }
        
        checkBatteryOptimizations()
    }

    private fun checkBatteryOptimizations() {
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (e: Exception) { Log.e(TAG, "Battery opt request failed", e) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isBound) {
            unbindService(connection)
            isBound = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainView(
    allPackets: List<MessagePacket>, 
    peerCount: Int, 
    onSend: (MessagePacket) -> Unit, 
    onStart: () -> Unit,
    fusedLocationClient: FusedLocationProviderClient
) {
    var tab by remember { mutableIntStateOf(0) }
    var showGlobalSos by remember { mutableStateOf(false) }
    var showMissingPersonPage by remember { mutableStateOf(false) }
    
    val context = LocalContext.current
    var userLocation by remember { mutableStateOf<Location?>(null) }

    val perms = mutableListOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    val launcher: ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>> = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.all { it.value }) {
            onStart()
            // Re-check location after permission granted
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                fusedLocationClient.lastLocation.addOnSuccessListener { loc -> userLocation = loc }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (perms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            onStart()
            fusedLocationClient.lastLocation.addOnSuccessListener { loc -> userLocation = loc }
        }
        else launcher.launch(perms)
    }

    Scaffold(
        topBar = { 
            TopAppBar(
                title = { 
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Hub, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("RESQMESH", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    }
                },
                actions = { 
                    Button(
                        onClick = { showGlobalSos = true }, 
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        shape = RoundedCornerShape(4.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text("SOS", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(16.dp))
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            ) 
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Home", style = MaterialTheme.typography.labelSmall) })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Map, null) }, label = { Text("Map", style = MaterialTheme.typography.labelSmall) })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Inventory, null) }, label = { Text("Resources", style = MaterialTheme.typography.labelSmall) })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Warning, null) }, label = { Text("Alerts", style = MaterialTheme.typography.labelSmall) })
            }
        }
    ) { p ->
        Box(Modifier.padding(p).background(MaterialTheme.colorScheme.background)) {
            if (showMissingPersonPage) {
                ReportMissingPersonScreen(
                    onBack = { showMissingPersonPage = false },
                    onReport = { packet ->
                        onSend(packet)
                        showMissingPersonPage = false
                        tab = 3 // Go to Alerts
                    }
                )
            } else {
                when (tab) {
                    0 -> HomeView(userLocation, peerCount, allPackets, onSend, 
                        onNavigateToMap = { tab = 1 }, 
                        onNavigateToResources = { tab = 2 },
                        onReportMissing = { showMissingPersonPage = true })
                    1 -> DisasterMap(fusedLocationClient)
                    2 -> ResourceView(allPackets.filter { it.type == PacketType.OFFER || it.type == PacketType.REQUEST || it.type == PacketType.FULFILLMENT }, onSend)
                    3 -> AlertsView(allPackets.filter { it.type == PacketType.SOS || it.type == PacketType.MISSING_PERSON })
                }
            }
        }
    }

    if (showGlobalSos) {
        SosDialog(
            onDismiss = { showGlobalSos = false },
            onSend = { description ->
                onSend(MessagePacket(
                    senderName = Build.MODEL,
                    content = description,
                    type = PacketType.SOS,
                    latitude = userLocation?.latitude,
                    longitude = userLocation?.longitude
                ))
                showGlobalSos = false
                tab = 3 // Navigate to Alerts to see own SOS
            }
        )
    }
}

@Composable
fun HomeView(
    userLocation: Location?, 
    peerCount: Int, 
    allPackets: List<MessagePacket>, 
    onSend: (MessagePacket) -> Unit,
    onNavigateToMap: () -> Unit,
    onNavigateToResources: () -> Unit,
    onReportMissing: () -> Unit
) {
    var showSosDialog by remember { mutableStateOf(false) }
    
    var lastPeerCount by remember { mutableIntStateOf(peerCount) }
    var transientMessage by remember { mutableStateOf("") }

    LaunchedEffect(peerCount) {
        val delta = peerCount - lastPeerCount
        if (delta > 0) {
            transientMessage = "+$delta New"
        } else if (delta < 0) {
            transientMessage = "${delta} Lost"
        }
        lastPeerCount = peerCount
        
        if (transientMessage.isNotEmpty()) {
            kotlinx.coroutines.delay(2000)
            transientMessage = ""
        }
    }

    var baseSignal by remember { mutableIntStateOf(-90) }
    LaunchedEffect(peerCount) {
        baseSignal = if (peerCount == 0) -110 else -80 + (peerCount * 2).coerceAtMost(20)
    }
    var dynamicSignal by remember { mutableIntStateOf(baseSignal) }
    LaunchedEffect(baseSignal) {
        while(true) {
            dynamicSignal = baseSignal + Random.nextInt(-2, 3)
            kotlinx.coroutines.delay(3000)
        }
    }

    val activityFeed = allPackets
        .filter { it.type == PacketType.SOS || it.type == PacketType.REQUEST || it.type == PacketType.MISSING_PERSON }
        .sortedByDescending { it.timestamp }
        .take(5)

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(8.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("NETWORK STATUS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Operational", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Wifi, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("MESH ACTIVE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
                
                Spacer(Modifier.height(16.dp))
                
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val statusText = if (transientMessage.isNotEmpty()) {
                        transientMessage
                    } else if (peerCount > 0) {
                        "Active"
                    } else {
                        "Waiting..."
                    }
                    StatusSmallCard("Active Nodes", "$peerCount", statusText, Modifier.weight(1f))
                    StatusSmallCard("Signal Strength", "$dynamicSignal dBm", "Icon", Modifier.weight(1f))
                }
            }
        }
        
        Spacer(Modifier.height(16.dp))
        
        val gridItems = listOf(
            GridItem("Report Missing Person", Icons.Default.PersonSearch, MaterialTheme.colorScheme.error),
            GridItem("Exchange Resources", Icons.Default.SwapHoriz, Color.Yellow),
            GridItem("Emergency SOS", Icons.Default.Emergency, MaterialTheme.colorScheme.error),
            GridItem("Missing Maps", Icons.Default.Map, Color.Yellow)
        )
        
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.height(220.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            userScrollEnabled = false
        ) {
            items(gridItems) { item ->
                Card(
                    modifier = Modifier.fillMaxSize().clickable { 
                        when(item.title) {
                            "Emergency SOS" -> showSosDialog = true 
                            "Missing Maps" -> onNavigateToMap()
                            "Exchange Resources" -> onNavigateToResources()
                            "Report Missing Person" -> onReportMissing()
                        }
                    },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = if (item.color != Color.Unspecified) BorderStroke(1.dp, item.color) else null
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(item.icon, null, tint = if(item.color != Color.Unspecified) item.color else MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(8.dp))
                        Text(item.title, style = MaterialTheme.typography.labelSmall, color = if(item.color != Color.Unspecified) item.color else MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        
        Spacer(Modifier.height(24.dp))
        
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text("NEARBY ACTIVITY", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("View All", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable {})
        }
        
        Spacer(Modifier.height(12.dp))
        
        if (activityFeed.isEmpty()) {
            ActivityItem("SYSTEM IDLE", "Waiting for mesh traffic...", "Now", MaterialTheme.colorScheme.onSurfaceVariant, Icons.Default.Info)
        } else {
            activityFeed.forEach { pkt ->
                val timeAgo = formatTimeAgo(pkt.timestamp)
                when(pkt.type) {
                    PacketType.SOS -> ActivityItem("CRITICAL ALERT", pkt.content, timeAgo, MaterialTheme.colorScheme.error, Icons.Default.Warning)
                    PacketType.REQUEST -> ActivityItem("RESOURCE REQUEST", pkt.content, timeAgo, MaterialTheme.colorScheme.primary, Icons.Default.Inventory)
                    PacketType.MISSING_PERSON -> ActivityItem("MISSING PERSON", "MISSING: ${pkt.personName}", timeAgo, Color.Yellow, Icons.Default.Person)
                    else -> {}
                }
            }
        }
    }

    if (showSosDialog) {
        SosDialog(
            onDismiss = { showSosDialog = false },
            onSend = { description ->
                onSend(MessagePacket(
                    senderName = Build.MODEL,
                    content = description,
                    type = PacketType.SOS,
                    latitude = userLocation?.latitude,
                    longitude = userLocation?.longitude
                ))
                showSosDialog = false
            }
        )
    }
}

@Composable
fun ReportMissingPersonScreen(onBack: () -> Unit, onReport: (MessagePacket) -> Unit) {
    var name by remember { mutableStateOf("") }
    var age by remember { mutableStateOf("") }
    var lastSeen by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    
    Surface(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) }
                Text("Report Missing Person", style = MaterialTheme.typography.headlineSmall)
            }
            
            Spacer(Modifier.height(16.dp))
            
            // Image Placeholder
            Box(
                Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface).clickable {},
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.AddAPhoto, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Upload or Capture Photo", style = MaterialTheme.typography.labelMedium)
                }
            }
            
            Spacer(Modifier.height(24.dp))
            
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Full Name") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(value = age, onValueChange = { age = it }, label = { Text("Approximate Age") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(value = lastSeen, onValueChange = { lastSeen = it }, label = { Text("Last Seen Location") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Detailed Description (Clothes, marks)") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            
            Spacer(Modifier.height(32.dp))
            
            Button(
                onClick = { 
                    if (name.isNotBlank()) {
                        onReport(MessagePacket(
                            senderName = Build.MODEL,
                            content = "MISSING PERSON REPORT: $name, Age: $age. $description",
                            type = PacketType.MISSING_PERSON,
                            personName = name,
                            personAge = age,
                            lastSeenLocation = lastSeen
                        ))
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Broadcast to Mesh", fontWeight = FontWeight.Bold)
            }
        }
    }
}

fun formatTimeAgo(timestamp: Long): String {
    val diff = System.currentTimeMillis() - timestamp
    return when {
        diff < 60000 -> "Just now"
        diff < 3600000 -> "${diff / 60000}m ago"
        else -> "${diff / 3600000}h ago"
    }
}

data class GridItem(val title: String, val icon: ImageVector, val color: Color)

@Composable
fun StatusSmallCard(title: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(4.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (subtitle != "Icon") {
                    Spacer(Modifier.width(4.dp))
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = Color.Yellow)
                } else {
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Default.BarChart, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
fun ActivityItem(title: String, content: String, time: String, color: Color, icon: ImageVector) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(4.dp)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Surface(color = color, shape = RoundedCornerShape(4.dp), modifier = Modifier.size(36.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color)
                    Text(time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Text(content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
fun SosDialog(onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var description by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = { Text("Emergency SOS") },
        text = {
            Column {
                Text("Provide details about the emergency (e.g., number of people, nature of problem).")
                Spacer(Modifier.height(8.dp))
                TextField(
                    value = description,
                    onValueChange = { description = it },
                    placeholder = { Text("Description (Optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.background,
                        unfocusedContainerColor = MaterialTheme.colorScheme.background,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSend(description.ifBlank { "Emergency SOS Signal" }) },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Text("SEND SOS", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
fun AlertsView(sosPackets: List<MessagePacket>) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Emergency Alerts", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        
        if (sosPackets.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No active emergency alerts", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn {
                items(sosPackets.reversed()) { pkt ->
                    val isMissingPerson = pkt.type == PacketType.MISSING_PERSON
                    val borderColor = if (isMissingPerson) Color.Yellow else MaterialTheme.colorScheme.error
                    
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, borderColor)
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(if(isMissingPerson) Icons.Default.Person else Icons.Default.Warning, contentDescription = null, tint = borderColor)
                                Spacer(Modifier.width(8.dp))
                                Text(if(isMissingPerson) "MISSING PERSON" else "SOS from ${pkt.senderName}", fontWeight = FontWeight.Bold, color = borderColor)
                            }
                            Spacer(Modifier.height(8.dp))
                            
                            if (isMissingPerson) {
                                Text("Name: ${pkt.personName}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                                Text("Age: ${pkt.personAge}", color = MaterialTheme.colorScheme.onSurface)
                                Text("Last Seen: ${pkt.lastSeenLocation}", color = MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.height(8.dp))
                            }
                            
                            Text(pkt.content, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            
                            if (pkt.latitude != null && pkt.longitude != null) {
                                Text(
                                    "Location: ${String.format("%.4f", pkt.latitude)}, ${String.format("%.4f", pkt.longitude)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = { 
                                        val uri = Uri.parse("geo:${pkt.latitude},${pkt.longitude}?q=${pkt.latitude},${pkt.longitude}(SOS: ${pkt.senderName})")
                                        val intent = Intent(Intent.ACTION_VIEW, uri)
                                        context.startActivity(intent)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = borderColor),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Icon(Icons.Default.LocationOn, null, tint = Color.Black)
                                    Spacer(Modifier.width(8.dp))
                                    Text("OPEN IN MAPS APP", color = Color.Black)
                                }
                            }
                            
                            Spacer(Modifier.height(8.dp))
                            Text(
                                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(pkt.timestamp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DisasterMap(fusedLocationClient: FusedLocationProviderClient) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var userLocation by remember { mutableStateOf<Location?>(null) }
    
    // Use remember across recompositions to avoid recreating the MapView object
    val mapView = remember { MapView(context) }
    var isMapInitialized by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            fusedLocationClient.lastLocation.addOnSuccessListener { loc: Location? -> 
                if (loc != null) userLocation = loc
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            try {
                when (event) {
                    Lifecycle.Event.ON_CREATE -> mapView.onCreate(null)
                    Lifecycle.Event.ON_START -> mapView.onStart()
                    Lifecycle.Event.ON_RESUME -> mapView.onResume()
                    Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                    Lifecycle.Event.ON_STOP -> mapView.onStop()
                    Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                    else -> {}
                }
            } catch (e: Exception) {
                Log.e(TAG, "MapView lifecycle error: ${event.name}", e)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(userLocation) {
        val loc = userLocation
        if (loc != null) {
            mapView.getMapAsync { map ->
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(loc.latitude, loc.longitude), 15.0))
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        var isDownloading by remember { mutableStateOf(false) }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { mapView },
            update = { mv ->
                if (!isMapInitialized) {
                    mv.getMapAsync { map ->
                        try {
                            val mbtilesName = "map.mbtiles"
                            val styleName = "style.json"
                            val assets = context.assets
                            val hasMbtiles = assets.list("")?.contains(mbtilesName) == true
                            val hasStyle = assets.list("")?.contains(styleName) == true

                            if (hasMbtiles && hasStyle) {
                                val destFile = File(context.filesDir, mbtilesName)
                                if (!destFile.exists()) {
                                    assets.open(mbtilesName).use { input ->
                                        FileOutputStream(destFile).use { output ->
                                            input.copyTo(output)
                                        }
                                    }
                                }
                                val styleJson = assets.open(styleName).bufferedReader().use { it.readText() }
                                    .replace("{mbtiles_path}", destFile.absolutePath)
                                
                                map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
                                    enableLocationComponent(map, style, context)
                                }
                            } else {
                                map.setStyle("https://tiles.openfreemap.org/styles/liberty") { style ->
                                    enableLocationComponent(map, style, context)
                                }
                            }
                            isMapInitialized = true
                        } catch (e: Exception) {
                            Log.e(TAG, "Map Init Failed", e)
                        }
                    }
                }
            }
        )
        
        // Download Button Overlay
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.End
        ) {
            Button(
                onClick = {
                    if (!isDownloading) {
                        isDownloading = true
                        downloadOfflineRegion(mapView, context) { 
                            isDownloading = false 
                        }
                    }
                },
                enabled = !isDownloading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if(isDownloading) Color.Gray else Color.Yellow,
                    contentColor = Color.Black
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                if (isDownloading) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.Black, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Download, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Download Area", fontWeight = FontWeight.Bold)
                }
            }
        }
        
        if (userLocation == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
                    Text("Locating via GPS...", Modifier.padding(16.dp))
                }
            }
        }
    }
}

@SuppressWarnings("MissingPermission")
private fun enableLocationComponent(map: MapLibreMap, style: Style, context: Context) {
    val locationComponent = map.locationComponent
    locationComponent.activateLocationComponent(
        LocationComponentActivationOptions.builder(context, style).build()
    )
    locationComponent.isLocationComponentEnabled = true
    locationComponent.cameraMode = CameraMode.TRACKING
    locationComponent.renderMode = RenderMode.COMPASS
}

private fun downloadOfflineRegion(mapView: MapView, context: Context, onComplete: () -> Unit) {
    mapView.getMapAsync { map ->
        val style = map.style
        if (style != null && style.isFullyLoaded) {
            val visibleBounds = map.projection.visibleRegion.latLngBounds
            val offlineManager = OfflineManager.getInstance(context)
            
            val definition = OfflineTilePyramidRegionDefinition(
                style.url,
                visibleBounds,
                10.0,
                16.0,
                context.resources.displayMetrics.density
            )
            
            val metadata = "{\"name\": \"Offline Area\"}".toByteArray(StandardCharsets.UTF_8)
            
            offlineManager.createOfflineRegion(definition, metadata, object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) {
                    offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
                    offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                        override fun onStatusChanged(status: OfflineRegionStatus) {
                            if (status.isComplete) {
                                Log.d("ResQMesh", "Offline download complete")
                                onComplete()
                            }
                        }
                        override fun onError(error: OfflineRegionError) {
                            Log.e("ResQMesh", "Offline download error: ${error.message}")
                            onComplete()
                        }
                        override fun mapboxTileCountLimitExceeded(limit: Long) {
                            Log.e("ResQMesh", "Tile limit exceeded")
                            onComplete()
                        }
                    })
                }
                override fun onError(error: String) {
                    Log.e("ResQMesh", "Error creating region: $error")
                    onComplete()
                }
            })
        } else {
            onComplete()
        }
    }
}

@Composable
fun ChatView(messages: List<MessagePacket>, onSend: (MessagePacket) -> Unit) {
    var text by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        LazyColumn(Modifier.weight(1f)) {
            items(messages.reversed()) { msg ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(8.dp)) {
                        Text(msg.senderName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(msg.content)
                    }
                }
            }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(value = text, onValueChange = { text = it }, Modifier.weight(1f), placeholder = { Text("Say something...") })
            IconButton(onClick = { if (text.isNotBlank()) { onSend(MessagePacket(senderName = Build.MODEL, content = text)); text = "" } }) {
                Icon(Icons.Default.Send, null)
            }
        }
    }
}

@Composable
fun ResourceView(packets: List<MessagePacket>, onSend: (MessagePacket) -> Unit) {
    var showPost by remember { mutableStateOf<PacketType?>(null) }
    var showReply by remember { mutableStateOf<MessagePacket?>(null) }
    
    Surface(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        border = BorderStroke(1.dp, Color.Yellow.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text("Resource Board", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Requests and offers from nearby mesh nodes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            
            Spacer(Modifier.height(16.dp))

            Box(Modifier.weight(1f)) {
                val resourcePackets = remember(packets) {
                    packets.filter { it.type == PacketType.OFFER || it.type == PacketType.REQUEST || it.type == PacketType.FULFILLMENT }
                }

                if (resourcePackets.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No resources posted yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(resourcePackets.reversed()) { pkt ->
                            ResourceCard(pkt, onFulfill = { showReply = pkt })
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { showPost = PacketType.REQUEST },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                ) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text("REQUEST", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { showPost = PacketType.OFFER },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Icon(Icons.Default.IosShare, null)
                    Spacer(Modifier.width(8.dp))
                    Text("OFFER", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    
    if (showPost != null) {
        PostDialog(showPost!!, onDismiss = { showPost = null }, onPost = { c, contact ->
            onSend(MessagePacket(senderName = Build.MODEL, content = c, type = showPost!!, contactInfo = contact))
            showPost = null
        })
    }

    if (showReply != null) {
        FulfillDialog(showReply!!, onDismiss = { showReply = null }, onFulfill = { note, contact ->
            onSend(MessagePacket(
                senderName = Build.MODEL, 
                content = note, 
                type = PacketType.FULFILLMENT, 
                relatedPacketId = showReply!!.id, 
                contactInfo = contact
            ))
            showReply = null
        })
    }
}

@Composable
fun ResourceCard(pkt: MessagePacket, onFulfill: () -> Unit) {
    val isFulfillment = pkt.type == PacketType.FULFILLMENT
    val isRequest = pkt.type == PacketType.REQUEST
    
    val cardColor = when(pkt.type) {
        PacketType.REQUEST -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.1f)
        PacketType.OFFER -> MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
        PacketType.FULFILLMENT -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.surface
    }

    val icon = when(pkt.type) {
        PacketType.REQUEST -> Icons.Default.ShoppingCart
        PacketType.OFFER -> Icons.Default.VolunteerActivism
        PacketType.FULFILLMENT -> Icons.Default.CheckCircle
        else -> Icons.Default.Inventory
    }

    val tint = when(pkt.type) {
        PacketType.REQUEST -> MaterialTheme.colorScheme.secondary
        PacketType.OFFER -> MaterialTheme.colorScheme.primary
        PacketType.FULFILLMENT -> Color.Green
        else -> MaterialTheme.colorScheme.onSurface
    }

    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, cardColor.copy(alpha = 0.5f))
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when(pkt.type) {
                        PacketType.REQUEST -> "REQUEST FROM ${pkt.senderName}"
                        PacketType.OFFER -> "OFFER FROM ${pkt.senderName}"
                        PacketType.FULFILLMENT -> "REPLY FROM ${pkt.senderName}"
                        else -> pkt.senderName
                    },
                    style = MaterialTheme.typography.labelMedium, 
                    fontWeight = FontWeight.Bold,
                    color = tint
                )
                Spacer(Modifier.weight(1f))
                if (isRequest) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text("URGENT", modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
            
            Spacer(Modifier.height(12.dp))
            if (isFulfillment) {
                Text("Re: ${pkt.relatedPacketId?.take(8)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
            }
            Text(pkt.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            
            if (!pkt.contactInfo.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text("Contact: ${pkt.contactInfo}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            Spacer(Modifier.height(12.dp))
            
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.NearMe, null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(" ${pkt.hopCount} Hops", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                
                if (!isFulfillment) {
                    Button(
                        onClick = onFulfill,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(4.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Text("REPLY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
fun PostDialog(type: PacketType, onDismiss: () -> Unit, onPost: (String, String) -> Unit) {
    var c by remember { mutableStateOf("") }
    var con by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("New ${type.name}") }, text = {
        Column {
            TextField(value = c, onValueChange = { c = it }, label = { Text("Details") })
            Spacer(Modifier.height(8.dp))
            TextField(value = con, onValueChange = { con = it }, label = { Text("Contact Info") })
        }
    }, confirmButton = { Button(onClick = { if (c.isNotBlank()) onPost(c, con) }) { Text("Post") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun FulfillDialog(target: MessagePacket, onDismiss: () -> Unit, onFulfill: (String, String) -> Unit) {
    var n by remember { mutableStateOf("") }
    var con by remember { mutableStateOf("") }
    
    val isOffer = target.type == PacketType.OFFER
    val titleText = if (isOffer) "Respond to Offer" else "Respond to Request"
    val promptText = if (isOffer) "What do you need?" else "How can you help?"

    AlertDialog(onDismissRequest = onDismiss, title = { Text(titleText) }, text = {
        Column {
            Text("${if(isOffer) "Offer" else "Request"}: ${target.content}", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            TextField(value = n, onValueChange = { n = it }, label = { Text(promptText) })
            Spacer(Modifier.height(8.dp))
            TextField(value = con, onValueChange = { con = it }, label = { Text("Your Contact Info") })
        }
    }, confirmButton = { Button(onClick = { if (n.isNotBlank()) onFulfill(n, con) }) { Text("Respond") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
