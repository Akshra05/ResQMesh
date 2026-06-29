# ResQMesh

ResQMesh is a decentralized communication and disaster recovery application designed to work without internet or cellular connectivity. It uses peer-to-peer (P2P) mesh networking to create a resilient communication grid during emergencies.

## 🚀 Key Features

- **P2P Mesh Networking**: Communicate with nearby devices using Bluetooth, BLE, and Wi-Fi Direct.
- **Multi-Hop Relay**: Messages can "hop" across up to 20 devices, reaching a theoretical range of ~2km (1.2 miles).
- **Emergency SOS**: Broadcast high-priority distress signals with your location to all nearby mesh nodes.
- **Offline Maps**: High-detail mapping with a "Download Area" feature to ensure navigation works even when the internet is out.
- **Resource Board**: Post and respond to requests for supplies, food, or medical assistance.
- **Missing Person Reports**: Broadcast reports with descriptions to help locate missing individuals within the mesh.
- **Background Persistence**: Runs as a Foreground Service to maintain the mesh network 24/7, even when the app is closed.

## 🛠 Tech Stack

- **Language**: Kotlin
- **UI**: Jetpack Compose
- **Networking**: Google Nearby Connections API
- **Maps**: MapLibre SDK for Android
- **Storage**: SharedPreferences (JSON-based packet storage)

## 📥 Getting Started

### Prerequisites
- Android device running Android 12 (API 31) or higher.
- Bluetooth and Location permissions granted.

### Installation
1. Clone the repository.
2. Build the project in Android Studio.
3. Deploy the `app-debug.apk` to multiple devices to test the mesh functionality.

### Important: Custom Sounds
To enable custom beep sounds for SOS and Missing Person alerts:
1. Create a folder: `app/src/main/res/raw`
2. Add your audio files: `sos_beep.mp3` and `missing_beep.mp3`

## 💡 How to Use

### Rapid Connectivity
The mesh is configured for **High Power** discovery. On first launch, the app will request to **"Ignore Battery Optimizations"**. Please allow this to ensure your device can relay messages while in your pocket.

### Using Offline Maps
1. Go to the **Missing Maps** section while online.
2. Zoom into the area you want to save.
3. Click the **"Download Area"** button.
4. Once complete, that area will remain fully detailed even without an internet connection.

### Relaying (Hopping)
You don't need to do anything! As long as the **"ResQMesh Active"** notification is visible, your phone is automatically helping the network by relaying messages from other users.

## 📝 License
This project is for emergency response and community safety coordination.
