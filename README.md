# AR Model Viewer — Android Project

A ready-to-build Android Studio project. Upload any `.glb` (glTF-Binary) model,
view it in an interactive 3D viewer with a **scale slider**, **auto-rotate**,
and **reset** controls, and launch **AR** on devices that support it (ARCore /
Scene Viewer / Quick Look / WebXR).

**Important — read this first:** I generated 100% of the source code, layouts,
icons, and the AR engine (Google's `model-viewer`, bundled locally so it works
offline) here for you. However, this sandbox does not have network access to
Google's Android SDK/Maven servers, so I could not run the actual Gradle build
to produce a signed `.apk`. Building it is one of the two very quick paths below.

---

## Why it works even without ARCore ("opens on any device")

- `AndroidManifest.xml` declares `android.hardware.camera.ar` and ARCore as
  **`required="false"`** — the app installs and launches fine on any phone,
  ARCore or not.
- The viewer is Google's `<model-viewer>` web component. It always shows a
  fully interactive 3D preview (drag to rotate, pinch/slider to scale, pan)
  regardless of AR support.
- After each model loads, the app checks `canActivateAR`. If **true**, the
  "View in AR" button appears. If **false** (no ARCore / no AR-capable
  camera), the button is hidden automatically and a small one-time banner
  explains that AR isn't available on this device — but the 3D viewer keeps
  working normally. The app never crashes or blocks on missing AR.

## Fool-proofing built in

- **Real file validation**: picked files are checked by binary "magic header"
  (`glTF` signature), not just by file extension, before being accepted.
- **Size guardrails**: files over 300 MB are rejected outright; files over
  150 MB show a non-blocking warning about possible slow loading.
- **Isolated storage**: uploaded models are copied into the app's private
  storage and served over a safe local `https://appassets.androidx.startup.local/`
  virtual domain via `WebViewAssetLoader` — no `file://` URLs, no cleartext
  traffic, no path traversal risk.
- **Error handling everywhere**: file-picker failures, IO errors, permission
  errors, and model parse errors all show a clear Toast instead of crashing.
- **Works offline**: the AR/3D rendering engine (`model-viewer.min.js`, ~1 MB)
  is bundled inside the app's assets — no internet connection is required to
  view or scale models. (Internet is only ever touched by AR mode itself for
  Google Play Services for AR/Scene Viewer on supported devices.)

## Features
| Feature | How |
|---|---|
| Upload `.glb` | Native file picker (Storage Access Framework) |
| Scale | On-screen slider, 0.10x–3.00x, live-updates the model |
| Rotate / Pan / Zoom | Built-in touch camera controls (always on) |
| Auto-rotate toggle | Button in the control bar |
| Reset view | Restores default camera angle + 1.00x scale |
| AR mode | "View in AR" button — shown only when the device supports it |

---

## Build it yourself (2 easy options)

### Option A — Android Studio (recommended, easiest)
1. Install **Android Studio** (free, from developer.android.com) if you don't have it.
2. Unzip the project folder I've provided.
3. In Android Studio: **File > Open** → select the unzipped `ARModelViewer` folder.
4. Let Gradle sync (Android Studio will auto-download the Gradle wrapper + SDK
   components it needs — first sync takes a few minutes).
5. Plug in a phone (USB debugging on) or start an emulator.
6. Click the green **Run ▶** button — or go to
   **Build > Build Bundle(s)/APK(s) > Build APK(s)** to get an installable
   `app-debug.apk` under `app/build/outputs/apk/debug/`.

### Option B — Command line (if you already have the Android SDK installed)
```bash
cd ARModelViewer
gradle wrapper          # generates gradlew if not present
./gradlew assembleDebug
# APK will be at: app/build/outputs/apk/debug/app-debug.apk
```

To install directly to a connected/USB-debug device:
```bash
./gradlew installDebug
```

To produce a **release** APK you'll need to sign it with your own keystore —
Android Studio's **Build > Generate Signed Bundle/APK** wizard walks through
creating a keystore and signing in a couple of clicks.

---

## Testing checklist before you call it "iron-clad"

- [ ] Test on at least one device **with** ARCore support and one **without**
      (older phone, budget device, or an emulator without Play Services).
- [ ] Test with a small (~1 MB) and a large (~100 MB+) `.glb` file.
- [ ] Test picking a non-GLB file (e.g., a `.jpg`) to confirm the validation
      message appears instead of a crash.
- [ ] Test rotating the device / backgrounding and returning to the app.
- [ ] Test with GLBs that include animations/textures/PBR materials to confirm
      rendering fidelity (model-viewer supports these natively).

## Project structure
```
ARModelViewer/
├── app/
│   ├── src/main/
│   │   ├── java/com/arviewer/glb/MainActivity.kt   # native logic, file picker, security
│   │   ├── assets/web/index.html                   # AR/3D viewer UI + controls
│   │   ├── assets/web/model-viewer.min.js           # bundled AR engine (offline-capable)
│   │   ├── res/                                    # layouts, icons, strings, themes
│   │   └── AndroidManifest.xml
│   └── build.gradle
├── build.gradle
└── settings.gradle
```

## Customizing
- App name / package: change `applicationId` in `app/build.gradle` and
  `com.arviewer.glb` package path if you want your own branding.
- Colors/theme: `app/src/main/res/values/colors.xml` and `themes.xml`.
- Max upload size: `maxFileSizeBytes` / `warnFileSizeBytes` in `MainActivity.kt`.
- Scale range: `min`/`max` on the `#scaleSlider` in `index.html` (currently 10–300 → 0.1x–3.0x).
