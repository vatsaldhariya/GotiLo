<div align="center">

# 🛡️ GotiLo

### Advanced Android Anti-Theft, Anti-Tamper & Remote Device Recovery Suite

[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com/)
[![Language](https://img.shields.io/badge/Language-Java%20%7C%20Kotlin-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](#tech-stack)
[![Backend](https://img.shields.io/badge/Backend-Firebase-FFCA28?style=for-the-badge&logo=firebase&logoColor=black)](#tech-stack)
[![UI](https://img.shields.io/badge/UI-Material%203-00E5FF?style=for-the-badge&logo=materialdesign&logoColor=black)](#screenshots)
[![License](https://img.shields.io/badge/License-MIT-8B5CF6?style=for-the-badge)](LICENSE)

*Built to stop thieves before they disable your phone — closing the gaps that standard device trackers leave open.*

[Features](#-key-features) • [Tech Stack](#-tech-stack) • [Screenshots](#-screenshots) • [Setup](#-getting-started) • [Permissions](#-permissions--security)

</div>

---

## 📖 Overview

Standard phone trackers fail the moment a thief powers off the device, toggles Airplane Mode, or swaps the SIM card. **GotiLo** is a proactive Android anti-theft security application designed to defend against tampering at the system level while keeping the device continuously trackable and remotely controllable.

Combining **Device Admin APIs**, **Accessibility Services**, **Foreground Services**, and **Firebase real-time messaging**, GotiLo protects lost or stolen devices from unauthorized shutdowns, data extraction, and SIM tampering—giving owners the tools to locate and recover their device quickly.

---

## ✨ Key Features

### 🔒 Anti-Tamper & Device Defense
* **Lock-Screen Anti-Tamper Shield** — Blocks unauthorized access to the power menu, quick settings toggles (Airplane Mode, Mobile Data), and shutdown attempts while locked.
* **USB Debugging & Data Blocker** — Prevents unauthorized PC connections, ADB tampering, and data extraction attempts.
* **Custom App Lock & Stealth Mode** — Locks sensitive apps and supports dial-code app hiding to keep the security engine discreet.
* **Two-Step Post-Restart Recovery** — Automatically re-engages protection and tracking immediately after a device reboot.

### 📍 Live Tracking & SIM Protection
* **Real-Time GPS & Network Tracking** — Continuous location updates via Fused Location Provider synced with the web tracking dashboard.
* **Automatic SIM-Swap Alerts** — Detects unauthorized SIM removal or replacement and triggers immediate SMS emergency alerts to trusted contacts.
* **Remote SMS & Cloud Commands** — Trigger lock, alarm, or tracking actions remotely via Firebase Cloud Messaging (FCM) or SMS fallback when offline.

### 📸 Remote Evidence & Recovery
* **Background Camera Capture** — Silently captures intruder photos using CameraX on unauthorized attempts or remote command.
* **Remote Audio Capture** — Records ambient audio clips to help identify the device's surroundings.
* **Emergency Siren Alarm** — Triggers a maximum-volume alarm even when the device is set to silent or vibrate mode.
* **Web Tracking Dashboard** — Centralized remote control and live device monitoring at `gotilomyphone.xyz`.

---

## 🛠️ Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Mobile App** | Android SDK (Java / Kotlin), XML Layouts, Material Components |
| **System & Security** | Device Policy Manager (Device Admin), Accessibility Services, Foreground Services, Broadcast Receivers |
| **Location & Media** | Fused Location Provider API, CameraX, MediaRecorder, Telephony & SMS Manager |
| **Backend & Cloud** | Firebase Realtime Database, Firebase Cloud Messaging (FCM), Retrofit / OkHttp |
| **Local Storage** | Room SQLite, Device-Protected SharedPreferences (Direct Boot) |
| **Tooling** | Android Studio, Gradle, Git & GitHub |

---

## 📱 Screenshots

> Replace the placeholder paths below with your app screenshots inside a `docs/screenshots/` folder.

<div align="center">

| Dashboard | Anti-Tamper Shield | Live Tracking | Remote Controls |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/dashboard.png" width="180" alt="Dashboard" /> | <img src="docs/screenshots/shield.png" width="180" alt="Anti-Tamper Shield" /> | <img src="docs/screenshots/tracking.png" width="180" alt="Live Tracking" /> | <img src="docs/screenshots/remote.png" width="180" alt="Remote Controls" /> |

</div>

---

## 🔐 Permissions & Security

Because GotiLo operates as an active anti-theft defense layer, it requires elevated Android permissions during onboarding:

* **Accessibility Service** — Detects and blocks unauthorized power-off dialogs, factory reset screens, and settings tampering.
* **Device Administrator** — Enforces immediate screen lock and resists unauthorized uninstallation.
* **Display Over Other Apps (`SYSTEM_ALERT_WINDOW`)** — Renders protective anti-tamper overlays on the lock screen.
* **Background Location** — Maintains continuous GPS tracking when the device is lost.
* **Camera, Microphone & SMS** — Powers remote intruder photo/audio capture and SIM-change emergency alerts.

---

## 🚀 Getting Started

### Prerequisites
* **Android Studio** (Hedgehog or newer recommended)
* **Android SDK** API 26+ (Android 8.0 Oreo or higher)
* A **Firebase Project** with Realtime Database and Cloud Messaging enabled

### Installation

1. **Clone the repository**
   ```bash
   git clone [https://github.com/vatsaldhariya/GotiLo.git](https://github.com/vatsaldhariya/GotiLo.git)
   cd GotiLo
   ```

2. **Add Firebase configuration**
    * Download your `google-services.json` from the Firebase Console.
    * Place it inside the `app/` directory (`app/google-services.json`).

3. **Open and build in Android Studio**
    * Open the project folder in Android Studio.
    * Let Gradle sync dependencies.
    * Connect a physical Android device (recommended over an emulator for SIM, CameraX, and Device Admin testing) and click **Run**.

---

## 📂 Project Structure

```text
GotiLo/
├── app/
│   ├── src/main/
│   │   ├── java/com/gotilo/simtool/
│   │   │   ├── activities/      # UI screens, onboarding & setup flows
│   │   │   ├── services/        # Accessibility, Foreground & FCM services
│   │   │   ├── receivers/       # Device Admin, Boot & SMS command receivers
│   │   │   └── utils/           # Tracking, permissions & security helpers
│   │   ├── res/                 # XML layouts, dark-mode themes & drawables
│   │   └── AndroidManifest.xml
│   └── google-services.json     # (Not committed to Git)
└── README.md
```

---

## 👨‍💻 Author

**Vatsal Dhariya**
* GitHub: [@vatsaldhariya](https://github.com/vatsaldhariya)
* Email: `vatsaldhariya03@gmail.com`

---

## 📄 License

This project is licensed under the MIT License — see the [LICENSE](LICENSE) file for details.

<div align="center">
  <sub>Built with focus on real-world mobile security. Star ⭐ this repo if you find it useful!</sub>
</div>