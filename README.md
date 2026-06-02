# ArkPlayer

**ArkPlayer** is a high-fidelity (Hi-Fi) audiophile audio player for Android. It is designed to offer bit-perfect audio playback, low-latency, and native support for high-resolution formats, integrating cloud storage and streaming services.

---

## 🚀 Key Features

### 🔊 Native Audio Engine (JNI / C++)
The heart of ArkPlayer features a custom-built decoder implemented in C++ through the Android NDK and integrated with the **FFmpeg** library, ensuring optimized processing and decoding of complex formats:
*   **Native DSD Decoding (D2P):** Bit-Perfect expansion of 1-bit DSD audio to 32-bit Float at 2.8MHz/5.6MHz operating directly on the native audio layer.
*   **Dynamic Low-Pass Filter (LPF):** Ultra-steep Kaiser filter (β=16) for decimation transition and elimination of high-frequency noise above 24kHz/30kHz/50kHz.
*   **ITU-R BS.775 Downmix:** Integrated manual downmix of surround channels (e.g., 5.1ch) to stereo (2ch) operating directly on the 2.8MHz native wave.
*   **Bypass Shield:** Intelligent detection of external USB DACs (such as HiBy devices) with the ability to bypass default Android audio processing limitations.

### 📁 Broad Format Support
*   **Audiophile Formats:** DSF, DFF (DSD64/DSD128), FLAC, AIFF, ALAC, and WAV.
*   **Advanced Formats:** Support for decoding TrueHD, MLP, EAC3, and AC3.
*   **Robust Metadata:** Native extraction of album art and ID3 tags from local audio files using the JAudioTagger library.

### ☁️ Cloud & Streaming Integration
*   **Microsoft OneDrive:** Browse, play, and manage your audio library stored in the OneDrive cloud with automatic download token renewal via the Microsoft Graph API.
*   **Tidal Streaming:** Connect your Tidal account to search for tracks, albums, and playlists directly in the player with high-resolution audio streaming.

### 🎨 Modern Interface (Jetpack Compose)
*   **Minimalist Design:** UI entirely built in Jetpack Compose with an intuitive tab-based navigation.
*   **Spectrum Visualizer:** Integrated real-time animated audio spectrum analyzer in the main player and queue view, reacting dynamically to music frequencies.

---

## 🛠️ Architecture & Project Structure

*   `/app/src/main/cpp`: Native C++ processing layer (audio decoding, resampler, and JNI bridge to the player).
*   `/app/src/main/java`:
    *   `com.arkplayer.playback`: Low-latency audio playback engine and services based on ExoPlayer (Media3).
    *   `com.arkplayer.auth`: Authentication modules and connections for OneDrive (AppAuth) and Tidal (OAuth Device Flow).
    *   `com.arkplayer.ui`: Jetpack Compose screens and components (Spectrum visualizer, main player, and explorers).
*   `/app/src/main/jniLibs`: Precompiled FFmpeg shared libraries (`.so`) for the `arm64-v8a` architecture.

---

## ⚙️ Configuration & Build

### Environment Requirements
*   Android Studio Koala or newer.
*   Android SDK (API level 36).
*   Android NDK r26b.

---

## 📄 License

This project is proprietary. All rights are reserved to Adrian Borges. No part of this software may be copied, modified, or distributed without explicit written consent. See the [LICENSE](LICENSE) file for full details.

*Note: Please refer to integrated third-party licenses for dependencies like FFmpeg and JAudioTagger.*
