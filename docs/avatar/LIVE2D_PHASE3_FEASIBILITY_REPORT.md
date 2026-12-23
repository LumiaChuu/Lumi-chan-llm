# Laporan Audit Kelayakan Phase 3 — Avatar Live2D Cubism Lumi

- **Tanggal audit awal:** 20 Desember 2026
- **Pembaruan verifikasi blocker:** 23 Desember 2026
- **Repositori:** `LumiaChuu/Lumi-chan-llm` (audit awal `main` commit `1be3272`; `origin/main` saat pembaruan `4413f4f`, 21 Desember 2026)
- **Lingkup:** Phase 3 — audit kelayakan SDK, lisensi, toolchain, arsitektur, risiko, dan keputusan GO/NO-GO; pembaruan 23 Desember 2026 mengklarifikasi istilah lisensi/distribusi, bukti SDK/toolchain, matriks blocker, kebijakan repo publik, dan jalur artwork/rigging desktop.
- **Di luar lingkup:** implementasi renderer, penambahan dependency, perubahan kode aplikasi, pembuatan model/aset Cubism, atau merge otomatis.
- **Status perubahan repositori saat pembaruan:** tidak ada perubahan kode aplikasi/dependency/aset/CI; pembaruan hanya pada dokumen di branch dokumentasi terpisah (`docs/avatar-musetalk-audit`) dari `origin/main` `4413f4f`. PR24/PR25 tidak diubah.
- **Revisi setelah Phase 4F.1 (23 Desember 2026):** snapshot di bawah mencatat PR25 gagal CI `build-debug` saat audit. Setelah perbaikan Phase 4F.1, run `51279864269` pada head `e8e393b` sukses untuk `build-debug` (unit test, build APK, native llama.cpp, verifikasi `extractNativeLibs=true`). Status ini hanya memperbarui fakta CI PR25; seluruh item UNVERIFIED/BLOCKED dan keputusan **NO-GO** tidak berubah (lihat catatan Bagian 9.1).

> **Keputusan Phase 3: NO-GO untuk memulai implementasi Live2D Cubism nyata saat ini (Phase 4 belum boleh dimulai).**
> Secara teknis integrasi **layak** dan Java R5 adalah kandidat utama, tetapi gerbang lisensi/distribusi, ketersediaan model rig-ready, dan validasi build/runtime nyata belum terpenuhi. Pembaruan 23 Desember 2026 **tidak mengubah keputusan NO-GO**. Status dapat dinaikkan menjadi **GO** setelah kriteria di Bagian 10 terpenuhi.

---

## 1. Ringkasan eksekutif

| Aspek | Temuan |
|---|---|
| SDK resmi terverifikasi | **Cubism 5 SDK for Java R5** (`5-r.5`, 2026-06-04) dan **Cubism 5 SDK for Native R5** (`5-r.5`, 2026-04-02). Keduanya kompatibel dengan model Cubism 5.3 menurut README resmi masing-masing. |
| Dukungan Android/ARM64 | Terdokumentasi resmi. Java Core `Live2DCubismCore.aar` mencantumkan Android ARM64, x86, x86_64; Native memakai `lib/android/${ANDROID_ABI}/libLive2DCubismCore.a`; sample sama-sama mendukung `arm64-v8a`. Tidak ada bukti runtime yang dijalankan pada audit ini. |
| Kesesuaian dengan aplikasi | Aplikasi memakai Kotlin + Jetpack Compose, `arm64-v8a`, compile/target SDK 36, minSdk 33, JDK 17, tanpa kode Live2D. Java R5 tidak memerlukan NDK/CMake untuk komponen SDK-nya dan lebih dekat dengan arsitektur repo. |
| Lisensi | SDK gratis diunduh/dikembangkan setelah menyetujui EULA, tetapi publikasi memerlukan **Cubism SDK Release License/Publication License Agreement** kecuali memenuhi pengecualian General User/Small-Scale Enterprise. Pengecualian tidak berlaku untuk **Expandable Applications**. Penggunaan sebagai antarmuka AI/chatbot secara eksplisit diarahkan ke pemeriksaan status Expandable Application. Status hukum aplikasi Lumi **belum ditentukan**. |
| Redistribusi & repo publik | Cubism Core bersifat proprietary; pada Java hanya `android/Live2DCubismCore.aar` yang tercantum di `RedistributableFiles.txt`, dengan syarat redistribusi. Repositori saat ini belum memiliki lisensi proyek dan bersifat publik; kompatibilitas lisensi serta cara distribusi artefak SDK harus diputuskan sebelum integrasi. |
| Aset | Belum ada PSD berlapis, `.moc3`, `.model3.json`, tekstur, expression, motion, physics, atau model rig-ready. Referensi PNG adalah acuan visual, bukan model Cubism siap pakai. |
| Toolchain lokal/CI | CI Ubuntu x86_64 dapat memasang NDK/CMake, tetapi belum pernah membangun SDK Live2D. Termux lokal `aarch64` tidak memiliki CMake/Ninja di Android SDK lokal, NDK lokal hanya berisi prebuilt `linux-x86_64`, dan tidak ada perangkat/emulator/KVM untuk uji GL. |
| Rekomendasi arsitektur | Adapter semantik terisolasi (`LumiAvatarState`, mapper, controller, renderer interface) + host Compose `AndroidView` berisi satu `GLSurfaceView`, opsional dan default off, fallback ke avatar statis yang sudah ada. ViewModel chat tetap menjadi pemilik state emosi dan tidak boleh mengenal tipe Cubism. |

**Kesimpulan:** desain teknis dapat dilanjutkan sebagai rencana, tetapi integrasi Cubism nyata belum boleh dikerjakan sampai keputusan lisensi/distribusi dan model Cubism valid tersedia serta lolos uji build dan perangkat.

### 1.1 Ringkasan pembaruan 23 Desember 2026

- Baseline `origin/main` kini `4413f4f` (Phase 4D validator sudah merged; PR20–PR23 merged). PR24 (`feat/avatar-package-import`) dan PR25 (`feat/avatar-saf-import`) masih **OPEN draft**; PR25 gagal CI `build-debug` dan belum menjadi dasar integrasi yang terverifikasi.
- Verifikasi resmi mengonfirmasi daftar Redistributable Core Java dan Native, termasuk Android ARM64, serta ketentuan publikasi AI/chatbot dan Expandable Application. Tidak ada SDK/Core proprietary yang diunduh atau di-commit.
- Kebijakan repo publik ditetapkan sebagai rekomendasi default aman: hanya kode/dokumen/tes integrasi karya proyek yang masuk repo publik; artefak SDK/Core/model berlisensi berada di luar version control atau pipeline privat/terotorisasi setelah review Live2D.
- Cubism Editor resmi **tidak tersedia di smartphone/tablet** dan hanya untuk Windows/macOS; jalur artwork/rigging harus desktop dan tidak bergantung pada Termux.
- Matriks VERIFIED/UNVERIFIED/BLOCKED, jalur artwork/rigging, dan roadmap Phase 4G–4K (tanpa membuka implementasi Cubism nyata) ditambahkan di Bagian 8.6, 9, dan 10. **Keputusan tetap NO-GO.**

---

## 2. Baseline repositori dan arsitektur yang diaudit

### 2.1 Versi dan konfigurasi aktual

Sumber: `app/build.gradle.kts`, `gradle/libs.versions.toml`, `settings.gradle.kts`, `README.md`, `.github/workflows/android-build.yml`, `app/src/main/AndroidManifest.xml`.

| Item | Nilai terverifikasi |
|---|---|
| Branch / commit | `main` / `1be3272` (sama dengan `origin/main` saat audit) |
| Package | `dev.lumia.lumichan` |
| UI | Jetpack Compose + Material 3; `MainActivity` merender state dan meneruskan event |
| State holder | `LumiChatViewModel` (`AndroidViewModel`) memiliki `ChatUiState` sebagai `StateFlow` |
| SDK aplikasi | `compileSdk = 36`, `targetSdk = 36`, `minSdk = 33` |
| ABI aplikasi | Hanya `arm64-v8a` (`ndk.abiFilters`) |
| AGP / Kotlin / Gradle | AGP `8.13.2`, Kotlin `2.3.0`, Gradle `8.14.3` |
| Java | `sourceCompatibility`/`targetCompatibility` 17; `jvmToolchain(17)` |
| NDK / CMake proyek | NDK `29.0.13113456`, CMake `3.31.6` (dipakai juga oleh modul native llama.cpp) |
| Native packaging | `useLegacyPackaging = true`; CI memverifikasi `extractNativeLibs=true` untuk kebutuhan `dlopen()` backend GGML |
| Dependency Live2D | Tidak ada file/kode/dependency Live2D atau Cubism di repo |
| Lisensi proyek | Belum ada lisensi proyek; `THIRD_PARTY_NOTICES.md` baru mencantumkan llama.cpp |

### 2.2 Titik integrasi UI dan emosi yang sudah ada

- `MainActivity.kt` mendefinisikan `LumiAvatar(size, modifier, ringColor)` sebagai `Image(painterResource(R.drawable.lumi_avatar))` berbentuk lingkaran dengan border warna mood. Avatar statis ini dipakai di header (46 dp), kartu status (36 dp), dan gelembung pesan Lumi (34 dp).
- `LumiEmotion` memiliki 11 emosi: `CALM`, `HAPPY`, `EXCITED`, `PLAYFUL`, `SHY`, `AFFECTIONATE`, `CARING`, `SAD`, `WORRIED`, `PROUD`, `POUT`.
- `LumiMoodState` menyimpan `emotion`, `intensity` 0–100, `reason`, dan `updatedAtMillis`. `LumiEmotionEngine` melakukan transisi deterministik; mood dipulihkan dan disimpan melalui DataStore (`LumiPrefKeys.MOOD_*`).
- `ChatUiState` sudah mengekspos `mood`, `behaviorState`, `isGenerating`, perubahan `messages`, dan status lain. Streaming UI di-throttle sekitar 40 ms per flush. Mapping avatar sebaiknya hanya bereaksi pada perubahan semantik (emosi/aktivitas), bukan setiap token.
- `MainActivity` sudah memiliki observer lifecycle untuk notifikasi; pola `LifecycleEventObserver`/`DisposableEffect` tersedia untuk koordinasi pause/resume renderer.
- Tidak ditemukan pipeline audio/TTS pada jalur chat yang diaudit. Karena itu status `isSpeaking`, level suara, atau lip-sync berbasis audio **belum memiliki sumber data nyata** dan tidak boleh diklaim berfungsi.

### 2.3 Lingkungan build yang terverifikasi

- **Lokal Termux:** host `aarch64`; Android SDK lokal berisi platform `android-36`, build-tools `35.0.0` dan `36.0.0`, NDK `29.0.13113456`. Direktori `cmake` tidak ada, `cmake`/`ninja` tidak ditemukan di PATH, dan prebuilt NDK lokal hanya `linux-x86_64`. JDK 17 dan 21 tersedia. `adb` tersedia tetapi `adb devices` tidak menampilkan perangkat; `/dev/kvm` tidak ada.
- **CI GitHub Actions:** Ubuntu 24.04, JDK 17, memasang `platforms;android-36`, `build-tools;36.0.0`, `ndk;29.0.13113456`, `cmake;3.31.6`, menjalankan `:app:testDebugUnitTest` dan `:app:assembleDebug`, lalu memeriksa `extractNativeLibs=true`.
- **Konsekuensi:** build native/SDK dan rendering GL nyata tidak dapat diuji di Termux lokal pada audit ini; verifikasi harus melalui CI atau perangkat fisik.

---

## 3. Opsi SDK resmi dan versi yang terverifikasi

Sumber utama (diakses 20 Desember 2026):

- https://www.live2d.com/en/sdk/about/
- https://www.live2d.com/en/sdk/download/java/ dan `https://cubism.live2d.com/sdk-java/js/download.js`
- https://www.live2d.com/en/sdk/download/native/ dan `https://cubism.live2d.com/sdk-native/js/download.js`
- https://github.com/Live2D/CubismJavaSamples (tag `5-r.5`)
- https://github.com/Live2D/CubismJavaFramework (tag `5-r.5`)
- https://github.com/Live2D/CubismNativeSamples (tag `5-r.5`)
- https://github.com/Live2D/CubismNativeFramework (tag `5-r.5`)

| Kriteria | Cubism 5 SDK for Java R5 | Cubism 5 SDK for Native R5 |
|---|---|---|
| Versi terbaru resmi | `5-r.5`; daftar unduhan resmi bertanggal **2026-06-04**; file `CubismSdkForJava-5-r.5.zip` | `5-r.5`; daftar unduhan resmi bertanggal **2026-04-02**; file `CubismSdkForNative-5-r.5.zip` |
| Kompatibilitas model | README menyatakan kompatibel dengan Cubism 5.3 | README menyatakan kompatibel dengan Cubism 5.3 |
| Implementasi | Java; framework Android `CubismJavaFramework`; Core berupa `Live2DCubismCore.aar` | C++ (`CubismNativeFramework`) + `Live2DCubismCore` native; sampel Android memakai JNI dan OpenGL ES 2 |
| Renderer Android | `CubismRendererAndroid` (`android.opengl.GLES20`) dalam `com.live2d.sdk.cubism.framework.rendering.android` | `CubismRenderer_OpenGLES2` di `CubismNativeFramework/src/Rendering/OpenGL`; CMake mendefinisikan `CSM_TARGET_ANDROID_ES2` |
| Kebutuhan NDK/CMake | README resmi: tidak perlu NDK/CMake; Core disediakan sebagai AAR | Wajib NDK + CMake untuk membangun JNI/shared library aplikasi |
| Core di repo publik | Tidak disertakan; hanya README/lisensi/`RedistributableFiles.txt`; harus diunduh dari paket resmi | Tidak disertakan; CMake mengharapkan Core diunduh terpisah ke `Core/` |
| Contoh Android | `CubismJavaSamples/Sample/src/full` dan `minimum`; `GLSurfaceView` + `GLRenderer` | `CubismNativeSamples/Samples/OpenGL/Demo/proj.android.cmake/Full` dan `Minimum`; `GLSurfaceView` + `GLRenderer` + `JniBridgeJava`/`JniBridgeC` |
| Kecocokan dengan repo ini | Paling dekat: Kotlin/Compose, tanpa JNI tambahan, ABI `arm64-v8a` didukung AAR | Memungkinkan, tetapi menambah lapisan C++/JNI/CMake dan risiko lifecycle/packaging |

Catatan: halaman resmi **SDK About** untuk Java masih menampilkan “Android 5.0 (API 21) – Android 14.0 (API 34), targetSdkVersion API 34”, sedangkan README Java R5 menyatakan pengujian API 36 dan aplikasi sample memakai compile/target SDK 36. Perbedaan ini dicatat sebagai dokumentasi yang perlu diverifikasi ulang saat implementasi; bukan bukti bahwa aplikasi target SDK 36 pasti gagal.

---

## 4. Bukti dukungan Android dan ARM64

### 4.1 Cubism SDK for Java R5

Terverifikasi dari isi repo resmi tag `5-r.5`:

- `Core/README.md` mencantumkan daftar library Android dengan `Live2DCubismCore.aar` untuk **ARM64**, **x86**, dan **x86_64**; tidak ada baris `armeabi-v7a`.
- `Sample/gradle.properties` menetapkan `PROP_APP_ABI=arm64-v8a:x86:x86_64`, `PROP_MIN_SDK_VERSION=21`, `PROP_COMPILE_SDK_VERSION=36`, `PROP_TARGET_SDK_VERSION=36`.
- `README.md` menyatakan aplikasi berjalan di **Android API 21 atau lebih baru**, dengan tabel operasi API 36 untuk Pixel 9 (16 KB page size) dan Pixel 7a, serta emulator API 21/36.
- `Sample/src/main/AndroidManifest.xml` mendeklarasikan `android:glEsVersion="0x00020000"` (`required="true"`), yaitu OpenGL ES 2.0.
- `RedistributableFiles.txt` hanya mencantumkan `android/Live2DCubismCore.aar`.

### 4.2 Cubism SDK for Native R5

Terverifikasi dari isi repo resmi tag `5-r.5`:

- CMake sample Android mengimpor `${CORE_PATH}/lib/android/${ANDROID_ABI}/libLive2DCubismCore.a` dan mengompilasi framework dengan `CSM_TARGET_ANDROID_ES2`.
- Sample menggunakan `GLSurfaceView` dengan EGL context versi 2, `GLRenderer`, dan JNI (`JniBridgeJava` → `JniBridgeC`).
- README Native mencantumkan lingkungan pengembangan Android: NDK `29.0.14206865`, Android SDK `36.1.0`, CMake `4.1.2`, Android Studio Panda 2 `2025.3.2`; lingkungan operasi Android 16 (Pixel 9/Pixel 7a) dan Android 7.1.1 (Nexus 9), termasuk penanda 16 KB page size untuk Pixel 9.
- `app/build.gradle` sample Native justru menetapkan `ndkVersion "26.3.11579264"`, CMake `3.22.1`, AGP `8.9.1`, Gradle `8.11.1` — berbeda dari daftar alat README. Ini menunjukkan paket sample harus diadaptasi dan diverifikasi, bukan disalin mentah.
- Versi Core native tidak disertakan di repo GitHub. Pada pembaruan 23 Desember 2026, `Core/RedistributableFiles.txt` repo Native R5 terverifikasi dan mencantumkan file Android berikut sebagai Redistributable Code di bawah Live2D Proprietary Software License Agreement:
  - `dll/android/arm64-v8a/libLive2DCubismCore.so`, `dll/android/x86/libLive2DCubismCore.so`, `dll/android/x86_64/libLive2DCubismCore.so`;
  - `lib/android/arm64-v8a/libLive2DCubismCore.a`, `lib/android/x86/libLive2DCubismCore.a`, `lib/android/x86_64/libLive2DCubismCore.so`.
  `Core/README.md` Native juga mencantumkan Android ARM64/x86/x86_64 pada daftar library. File Core tetap tidak ada di repo dan tidak boleh di-commit.

### 4.3 Kesesuaian ABI dengan aplikasi

Aplikasi hanya memfilter `arm64-v8a`. Kedua SDK resmi mendukung `arm64-v8a` menurut dokumentasi/sample di atas. Namun belum ada pengujian pada perangkat ARM64 aplikasi ini, dan belum ada build APK yang menyertakan library Live2D. Klaim dukungan ARM64 pada laporan ini adalah **dukungan yang didokumentasikan**, bukan hasil uji runtime.

---

## 5. Lisensi, distribusi, dan implikasi repo publik

Sumber (diakses 20 Desember 2026):

- https://www.live2d.com/en/sdk/about/
- https://www.live2d.com/en/sdk/license/
- https://www.live2d.com/en/download/cubism-sdk/release-license/
- https://www.live2d.com/eula/live2d-open-software-license-agreement_en.html
- https://www.live2d.com/eula/live2d-proprietary-software-license-agreement_en.html
- `LICENSE.md` pada repo `CubismJavaFramework` dan `CubismNativeFramework` tag `5-r.5`, serta `Core/README.md` dan `Core/RedistributableFiles.txt` pada `CubismJavaSamples` dan `CubismNativeSamples` tag `5-r.5`

### 5.1 Ringkasan ketentuan yang relevan

1. **Pengembangan gratis, publikasi diatur terpisah.** Halaman resmi menyatakan SDK dapat diunduh dan digunakan untuk verifikasi/pengembangan tanpa biaya awal setelah menyetujui Live2D Open Software License Agreement dan Live2D Proprietary Software License Agreement. Untuk merilis konten, diperlukan **Cubism SDK Release License (Publication License Agreement)** kecuali pihak tersebut memenuhi pengecualian. Halaman Release License juga menyatakan perjanjian publikasi harus diselesaikan **paling lambat satu bulan sebelum rilis**.
2. **Pengecualian.** General Users (individu, pelajar, circle, organisasi privat dengan penjualan kurang dari 10 juta JPY) dan Small-Scale Enterprises (penjualan kurang dari 10 juta JPY) dapat dikecualikan dari perjanjian/biaya publikasi, tetapi **tidak berlaku untuk Expandable Applications**. Penentuan kualifikasi berada pada Live2D.
3. **Expandable Application.** EULA mendefinisikan sebagai karya dengan “significant expandability”, antara lain karya yang memakai/menghasilkan model dalam jumlah tak terbatas dengan menambah/menggabungkan file atau data (contoh: avatar, aplikasi live streaming, video generator), atau karya yang memuat/akses berbagai karya lain dalam satu judul. Untuk publikasi Expandable Application, pengguna harus mengajukan permohonan dan mendapatkan persetujuan Live2D **sebelum** menandatangani Publication License Agreement.
4. **Kategori AI/chatbot.** Halaman Release License secara eksplisit meminta pengguna yang mengintegrasikan SDK ke konten yang memakai Live2D sebagai antarmuka AI atau chatbot untuk memeriksa apakah kontennya termasuk Expandable Application dan menggunakan flowchart yang disediakan; kategori ini ditampilkan terpisah di antara “Game”, “VTuber”, “AI / Chatbot”, “Tool / Software”, dan “Other”. Jika termasuk Expandable Application, perlu review/approval dan perjanjian lisensi publikasi khusus sebelum rilis.
5. **Komponen proprietary vs open.** Cubism Core mengikuti Live2D Proprietary Software License Agreement; Cubism Components/framework mengikuti Live2D Open Software License Agreement. Core tidak dipublikasikan di GitHub. Pada Java R5, `Core/RedistributableFiles.txt` hanya mencantumkan `android/Live2DCubismCore.aar` sebagai Redistributable Code. Pada Native R5, daftar tersebut mencantumkan library Android `arm64-v8a`, `x86`, dan `x86_64` baik bentuk shared (`.so`) maupun static (`.a` untuk arm64/x86).
6. **Syarat redistribusi Core.** Proprietary EULA Bagian 5 mengizinkan redistribusi Redistributable Code hanya sebagai bagian dari Derivative Work/Output File untuk End User dengan syarat, termasuk: menambahkan fungsi utama yang memakai Redistributable Code; mewajibkan distributor/end user menyetujui ketentuan perlindungan yang setara; indemnifikasi Live2D; mendistribusikan Redistributable Code “as is”; tidak memakai merek dagang Live2D tanpa perjanjian publikasi; serta tidak menggabungkan dengan “excluded license”/lisensi yang tidak diizinkan Live2D. EULA juga melarang modifikasi/reverse engineering Core dan membatasi cara distribusi.
7. **Open Software License.** Framework sumber terbuka di bawah Live2D Open Software License, tetapi distribusinya dibatasi (antara lain harus terintegrasi dengan Runtime Software/major functions dan mematuhi ketentuan kombinasi lisensi). Detail penerapannya pada struktur repo ini belum diverifikasi secara hukum.

### 5.2 Implikasi khusus untuk Lumi dan kebijakan repo publik

- Aplikasi Lumi adalah aplikasi AI chat/companion yang menampilkan karakter Lumi sebagai antarmuka. Walaupun saat ini model yang direncanakan adalah **satu karakter tetap** dan bukan generator avatar dengan model tak terbatas, kategori AI/chatbot dan definisi Expandable Application tetap harus diperiksa. Adanya rencana impor paket model oleh pengguna (PR24/PR25) berpotensi memperkuat indikasi Expandable Application karena memungkinkan penambahan model tanpa membatasi jumlah. Audit ini **tidak** menyimpulkan bahwa Lumi pasti dikecualikan atau pasti termasuk Expandable Application; keputusan resmi perlu dikonfirmasi ke Live2D atau ditinjau oleh pihak berwenang sebelum rilis. Perjanjian publikasi juga perlu diselesaikan paling lambat satu bulan sebelum rilis.
- Repositori `LumiaChuu/Lumi-chan-llm` bersifat publik dan belum memiliki lisensi proyek. Menyalin source framework, AAR Core, atau paket SDK ke repo publik adalah tindakan distribusi/redistribusi yang harus memenuhi ketentuan Live2D dan tidak boleh dilakukan berdasarkan asumsi.
- **Kebijakan default aman untuk repo publik (rekomendasi audit):**
  1. **Boleh masuk repo publik:** kode integrasi yang ditulis proyek (antarmuka renderer, mapper, runtime reducer, host Compose yang tidak memuat SDK proprietary), dokumentasi, unit test JVM dengan fixture sintetis/non-proprietary, dan skrip verifikasi yang tidak menyematkan/mengunduh SDK secara otomatis tanpa dasar lisensi.
  2. **Dilarang masuk repo publik:** `Live2DCubismCore.aar`, `libLive2DCubismCore.a`/`.so`, salinan source `CubismJavaFramework`/`CubismNativeFramework` atau SDK resmi lain, model `.moc3`/`.model3.json`/PSD proprietary, file SDK di build output yang di-commit, serta aset/`body.data` dari MuseTalk-Body atau sampel berlisensi tidak jelas.
  3. **Lokasi artefak berlisensi:** SDK/Core dan paket model rig-ready disimpan di luar version control (mesin pengembang aman/pipeline privat) atau pipeline privat/terotorisasi yang telah direview terhadap syarat Live2D. Mekanisme unduh saat build ke CI publik belum disetujui dan tidak boleh diasumsikan; keputusan final tetap menunggu review lisensi.
  4. **Tanpa placeholder palsu:** jangan membuat `.moc3`/`.model3.json` atau renderer Cubism palsu untuk menyerupai integrasi nyata; validasi dan test harus jujur tentang batas SDK.
  5. **Lisensi dan notices:** jangan menerapkan lisensi open-source proyek pada komponen Live2D; pilih lisensi proyek dan perbarui `THIRD_PARTY_NOTICES.md` sebelum integrasi nyata. Lisensi proyek saat ini belum ada dan notices baru mencantumkan llama.cpp.
- Hak atas aset karakter Lumi, PSD/rig, dan model final harus dipastikan serta dicatat terpisah dari lisensi SDK; ini juga berlaku untuk hak suara bila kelak ada TTS.
- Referensi keputusan desain integrasi MuseTalk-Body (termasuk pemisahan lisensi kode/bobot/aset/suara) ada di `docs/avatar/MUSETALK_BODY_INTEGRATION_AUDIT.md`.

---

## 6. Kebutuhan native, NDK, dan kompatibilitas toolchain

### 6.1 Java R5 versus toolchain repo

| Aspek | Java R5 sample | Repo Lumi | Status |
|---|---|---|---|
| Bahasa SDK | Java; bisa dipanggil dari Kotlin | Kotlin/Compose | Cocok secara bahasa |
| NDK/CMake untuk SDK | README: tidak perlu | Repo sudah punya native llama.cpp | Tidak menambah kompleksitas native SDK |
| Compile/target SDK | 36 | 36 | Cocok |
| minSdk | 21 | 33 | Kompatibel jika library tidak memakai API yang diblokir |
| ABI | `arm64-v8a:x86:x86_64` | `arm64-v8a` | `arm64-v8a` tersedia |
| Gradle/AGP/JDK sample | README: Gradle 8.11.1, AGP 8.9.1, JDK 21.0.7; root sample AGP 8.9.1; framework root `build.gradle` tercatat AGP 8.6.1; sample `java.toolchain` 17 | Gradle 8.14.3, AGP 8.13.2, JDK 17 target/toolchain | **Belum diuji**; perlu adaptasi module/build dan uji CI |
| Blok Gradle sample | Ada `externalNativeBuild.ndk.abiFilters` di `defaultConfig` tanpa CMake; README menyatakan tidak butuh NDK | — | Efek terhadap build repo belum diverifikasi |
| Artefak Core | `Live2DCubismCore.aar` diunduh terpisah; hanya `android/Live2DCubismCore.aar` yang tercantum sebagai Redistributable Code | Tidak ada di repo | Perlu persetujuan lisensi dan mekanisme penyediaan artefak |

Karena Java R5 tidak memerlukan kompilasi C++ SDK, **risiko toolchain lebih rendah** dibanding Native. Namun belum ada build aktual dari source framework/AAR di repo ini, sehingga kompatibilitas Gradle/AGP/JDK dan pengemasan AAR tetap berstatus **belum terverifikasi**.

### 6.2 Native R5 versus toolchain repo

- Sample Native memerlukan CMake + NDK untuk membangun shared library JNI, static library Cubism Core, dan static library Native Framework. CMake sample memakai C++14 dan mendefinisikan `CSM_TARGET_ANDROID_ES2`.
- Repo sudah memiliki NDK `29.0.13113456` dan CMake `3.31.6` di CI untuk llama.cpp, sehingga secara prinsip dapat menambahkan target native lain. Namun versi yang tercantum di README/sample Native berbeda (NDK `29.0.14206865` dan CMake `4.1.2` di README; NDK `26.3.11579264` dan CMake `3.22.1` di `app/build.gradle` sample).
- Di Termux lokal, CMake/Ninja tidak tersedia dan prebuilt NDK hanya `linux-x86_64`; build native SDK tidak dapat dijalankan lokal. Di CI Ubuntu x86_64, toolchain tersedia, tetapi belum ada bukti build dengan Core/Live2D.
- Menambahkan native SDK akan memperbesar waktu build, ukuran/perawatan library, dan kebutuhan validasi JNI/ABI/16 KB page. Keuntungan performa Native dibanding Java tidak dapat dibuktikan untuk model Lumi tanpa pengukuran; halaman resmi Live2D justru menyatakan performa Java “not significantly inferior” dibanding Native.
- Untuk repo ini, Native R5 sebaiknya menjadi **fallback** hanya jika Java R5 gagal memenuhi kebutuhan rendering/kompatibilitas, atau jika ada kebutuhan native yang terukur.

### 6.3 Keterbatasan Termux/Android

- Termux/Android dapat menjalankan Git, Gradle, akses file, dan alat bantu teks, tetapi bukan lingkungan resmi Cubism Editor. Halaman unduhan resmi Live2D Cubism Editor menyatakan editor **tidak tersedia di smartphone atau tablet** (“Not available on smartphones or tablets. Please download it on a computer.”), hanya Windows dan macOS (Apple Silicon/Intel), dengan 42-day trial PRO. Produksi model berlapis dan rigging Cubism karenanya memerlukan alat desktop yang kompatibel; ini tetap menjadi blocker eksternal di luar Termux.
- Batas versi FREE Cubism Editor yang terverifikasi dari halaman Compare Features resmi (23 Desember 2026) antara lain: maksimal 1 file tekstur per model (hingga 2048 px), maksimal 100 ArtMesh, maksimal 30 Motion Parameters (termasuk Blend Shape Parameters), maksimal 3 Blend Shape Parameters, maksimal 50 Deformer, maksimal 30 Parts, maksimal 3 ArtPath, pembagian Warp Deformer maksimal 9×9 (PRO 100×100), dan Multi View maksimal 2. Penggunaan komersial FREE dibatasi untuk General Users/Small-Scale Enterprises dengan penjualan tahunan kurang dari 10 juta yen. Model Lumi yang kaya ekspresi/fisika mungkin memerlukan PRO atau penyesuaian cakupan rig; ini harus diputuskan sebelum produksi aset.
- Tidak ada perangkat Android terhubung, emulator, atau `/dev/kvm` pada lingkungan audit, sehingga rendering OpenGL, lifecycle `GLSurfaceView`, 16 KB page, dan konsumsi memori bersama llama.cpp tidak dapat diuji di sini.
- CI saat ini hanya menjalankan unit test JVM dan build APK debug; belum ada tugas yang mengunduh/memverifikasi paket Live2D atau menjalankan uji instrumentasi perangkat. PR25 (Phase 4F) juga sedang gagal CI `build-debug` dan tidak mengubah status verifikasi Phase 3.

---

## 7. Permukaan API renderer dan kebutuhan model (terverifikasi dari source resmi)

### 7.1 Java R5

Yang terverifikasi dari source `CubismJavaFramework`/`CubismJavaSamples` tag `5-r.5`:

- Inisialisasi/terminasi global: `CubismFramework.startUp(option)`, `cleanUp()`, `initialize()`, `dispose()`; urutan dan lifecycle-nya didokumentasikan pada SDK Manual Java (`javainit`).
- Model dimuat dari `.model3.json` melalui `CubismModelSettingJson` dan class turunan `CubismUserModel`; file `.moc3` dimuat melalui `CubismMoc.create(...)` lalu `createModel()`; sample `LAppModel` mendemonstrasikan `loadAssets`, `setupModel`, `update`, `draw`, `setExpression`, `startMotion`, dan callback motion.
- Renderer Android: `CubismRendererAndroid` (turunan `CubismRenderer`) menggunakan `GLES20`; API yang terlihat di source antara lain `CubismRendererAndroid.create(width, height)`, `bindTexture(modelTextureIndex, glTextureIndex)`, `initialize(CubismModel, ...)`, `isPremultipliedAlpha(...)`, `setMvpMatrix(...)`, dan `drawModel()`.
- Sample UI memakai `GLSurfaceView` dengan `setEGLContextClientVersion(2)`, `RENDERMODE_CONTINUOUSLY`, `setPreserveEGLContextOnPause(true)`, serta `glSurfaceView.onResume()`/`onPause()` di lifecycle Activity.
- R5 menambahkan `CubismUpdateScheduler` dan updater per fitur (breath, expression, eye blink, lip sync, look, physics, pose). Ini berarti model dapat memiliki expression/motion/physics/pose, tetapi fitur tersebut hanya berfungsi jika file dan parameter model benar-benar ada.
- `CubismUserModel`/`LAppModel` adalah pola sample, bukan API domain aplikasi. Adapter harus membungkus detail ini.

### 7.2 Native R5

- Class renderer: `CubismRenderer_OpenGLES2` (dengan `CubismShader_OpenGLES2`, render target/offscreen manager) di `CubismNativeFramework`.
- Sample Android memakai `GLSurfaceView` + `GLRenderer` di Java, dengan method native JNI (`nativeOnStart`, `nativeOnPause`, `nativeOnStop`, `nativeOnDestroy`, `nativeOnSurfaceCreated`, `nativeOnSurfaceChanged`, `nativeOnDrawFrame`, event sentuh) yang diteruskan ke `JniBridgeC.cpp`; library dimuat via `System.loadLibrary`.
- Core native diimpor sebagai static library per ABI. Detail API C++ harus mengikuti header dan sample setelah paket SDK resmi diunduh; audit ini tidak mengklaim seluruh permukaan API Native telah diverifikasi.

### 7.3 Kebutuhan aset minimum

Mengikuti `docs/avatar/LUMI_LIVE2D_RIGGING_SPEC.md` dan dokumentasi model Java, paket produksi memerlukan:

- `.moc3` dan `.model3.json`;
- tekstur atlas PNG;
- physics3/pose3/expression3/motion3 hanya jika benar-benar di-author;
- manifest parameter/part ID yang final;
- PSD berlapis sumber dan preview;
- verifikasi model dengan runtime Cubism yang kompatibel.

Saat audit tidak ada satu pun file model tersebut. Dilarang membuat `.moc3`/`.model3.json` palsu atau mengklaim fitur rigging/blink/fisika/lip-sync tanpa model nyata.

---

## 8. Rekomendasi arsitektur

### 8.1 Pilihan SDK

**Utamakan Cubism 5 SDK for Java R5** dengan syarat lisensi dan validasi build terpenuhi:

1. Tidak menambah toolchain NDK/CMake untuk SDK; repo sudah memiliki beban native dari llama.cpp.
2. API tersedia langsung untuk Android/Kotlin melalui framework Java dan `Live2DCubismCore.aar`.
3. Sample resmi sudah menggunakan `GLSurfaceView`/OpenGL ES 2 yang cocok dengan host Compose `AndroidView`.
4. Native R5 tetap menjadi alternatif jika kebutuhan model/performansi tidak dapat dipenuhi Java, tetapi konsekuensi JNI/C++/CMake dan lifecycle harus dianggarkan.

### 8.2 Batas modul dan tanggung jawab

Jangan memasukkan tipe Cubism ke `LumiChatViewModel` atau `ChatUiState`. Gunakan batas semantik berikut (nama dapat disesuaikan saat implementasi):

```
ChatUiState (mood, isGenerating, status)
        │
        ▼
LumiAvatarStateMapper (pure Kotlin, deterministic)
        │  AvatarSemanticState { emotion, intensity, activity, ... }
        ▼
LumiAvatarController (state holder + lifecycle coordination)
        │
        ▼
LumiAvatarRenderer (interface, bebas dari tipe Cubism)
        ├── StaticAvatarFallbackRenderer (avatar PNG yang sudah ada)
        └── CubismJavaAvatarRenderer (adapter SDK Java R5)
```

- **`LumiAvatarState`/enum semantik:** minimal `emotion`, `intensity`, `isGenerating`/activity, `rendererStatus`, dan `isEnabled`. Tidak menyertakan tipe `CubismModel`, `CubismRenderer`, path `.moc3`, atau ID internal SDK.
- **Mapper:** fungsi murni dari `LumiMoodState`/`isGenerating` ke state semantik; unknown/null selalu `NEUTRAL`; tidak memanggil LLM kedua dan tidak membaca hidden reasoning.
- **Controller:** menyimpan status `Disabled/ModelMissing/Loading/Ready/Error`, menjamin satu render loop, meneruskan perubahan state secara thread-safe, dan mengabaikan event saat renderer tidak siap.
- **Renderer interface:** operasi semantik seperti `loadModel`, `applyState`, `setVisible`, `pause`, `resume`, `dispose`; implementasi Cubism menangkap semua exception dan melaporkan error tanpa melempar ke chat.
- **Asset repository:** memeriksa keberadaan/validitas manifest model sebelum memuat; tidak melakukan I/O di main thread; tidak membuat placeholder berformat Cubism.
- **Compose surface:** satu `AndroidView` yang membungkus `GLSurfaceView` khusus avatar penuh, bukan avatar kecil di setiap bubble. Avatar statis di header/kartu/bubble tetap dipertahankan sebagai fallback dan tidak membuat konteks GL tambahan.

### 8.3 Penempatan UI yang disarankan

- Tambahkan panel avatar opsional yang luas (misalnya panel yang dapat diperluas di atas area chat atau kartu avatar khusus) dengan rasio portrait sesuai kanvas rig, di luar `LazyColumn` pesan agar tidak ter-recycle atau membuat banyak surface GL.
- Avatar kecil yang sudah ada tetap memakai `R.drawable.lumi_avatar`; jangan mengganti ketiganya dengan `GLSurfaceView`.
- Sediakan setting aktif/nonaktif avatar (default **off** sampai lisensi dan aset siap). Saat nonaktif, tidak ada inisialisasi Cubism/GL.
- Status yang terlihat pengguna: model belum terpasang, gagal dimuat, atau fallback statis; jangan menampilkan klaim fitur yang tidak didukung model.

### 8.4 Mapping emosi awal (proposal, wajib ditinjau terhadap model nyata)

Rigging spec menetapkan 11 ID ekspresi semantik: `NEUTRAL, HAPPY, EXCITED, SHY, LAUGHING, SAD, THINKING, CONFUSED, SURPRISED, ANGRY, SLEEPY`. `LumiEmotion` juga memiliki 11 emosi, tetapi himpunannya tidak identik. Mapping berikut adalah kontrak awal yang deterministik; nama file/ID aktual harus dicocokkan dengan `.model3.json` final dan tidak boleh dikarang.

| Emosi Lumi | Target semantik awal | Catatan |
|---|---|---|
| `CALM` | `NEUTRAL` | Default |
| `HAPPY` | `HAPPY` | — |
| `EXCITED` | `EXCITED` | — |
| `PLAYFUL` | `LAUGHING` | Perlu keputusan apakah `LAUGHING` atau `HAPPY` lebih cocok |
| `SHY` | `SHY` | — |
| `AFFECTIONATE` | `HAPPY` | Nuansa kasih sayang dapat dibedakan lewat intensitas/parameter bila model mendukung; bukan preset baru yang dikarang |
| `CARING` | `NEUTRAL`* | Belum ada preset khusus; perlu keputusan rigging/desain ekspresi |
| `SAD` | `SAD` | — |
| `WORRIED` | `NEUTRAL`* | Belum ada preset khusus; jangan dipaksa menjadi `SURPRISED` tanpa desain |
| `PROUD` | `HAPPY` | Dapat divariasikan dengan intensitas |
| `POUT` | `ANGRY` | Pout manja; perlu verifikasi agar tidak terbaca sebagai marah keras |
| unknown/null | `NEUTRAL` | Fallback wajib |

`THINKING` dapat dipakai sebagai ekspresi/aktivitas tambahan saat `isGenerating` jika model menyediakan preset/motion-nya; `CONFUSED`, `SURPRISED`, dan `SLEEPY` belum memiliki pemicu langsung dari `LumiEmotion` saat ini. Jangan mengklaim ekspresi tersebut berfungsi sebelum ada file dan parameter nyata.

### 8.5 Lifecycle, performa, dan isolasi kegagalan

- **Satu render loop** untuk satu surface yang terlihat. Gunakan `GLSurfaceView` dengan OpenGL ES 2 sesuai sample, `AndroidView` di Compose, dan `RENDERMODE_CONTINUOUSLY` hanya saat surface aktif/terlihat; pause saat `ON_PAUSE`/`ON_STOP`/surface tidak terlihat, resume saat `ON_RESUME` dan avatar aktif.
- **Threading:** file I/O model di `Dispatchers.IO`; inisialisasi/operasi GL dan Cubism pada thread yang sesuai sample (GL thread untuk callback render/update); jangan memanggil API Cubism dari main thread atau beberapa thread sekaligus. `CubismFramework.startUp/initialize/dispose` harus dijalankan sekali dengan urutan yang benar dan tidak bocor antar-Activity.
- **Lifecycle Compose:** gunakan `DisposableEffect` + `LifecycleEventObserver` untuk memetakan `onResume`/`onPause`/`onDestroy` ke controller; `onDispose` harus menghentikan renderer dan melepas tekstur/handle native. Hindari dua `GLSurfaceView` atau loop frame ganda.
- **Tidak memblokir chat/inferensi:** renderer dimuat malas hanya saat panel avatar terlihat dan setting aktif. `LumiChatViewModel`, streaming, persistensi riwayat, memori, cloud API, dan utilitas tidak boleh menunggu renderer. Error model/GL harus ditangkap dan fallback ke avatar statis.
- **Streaming:** jangan memicu perubahan ekspresi per token; hanya transisi emosi semantik atau perubahan `isGenerating` yang di-debounce/dibatasi.
- **Audio/lip-sync:** karena belum ada data audio/TTS di jalur yang diaudit, jangan menambahkan klaim lip-sync. Jika nanti TTS ditambahkan, sediakan interface level/phoneme terpisah setelah ada data nyata.
- **Memori/performa:** ukuran atlas dan tekstur model full-body harus diukur bersama inferensi llama.cpp pada perangkat target 8 GB (POCO F5 atau setara). Hindari alokasi per frame, batasi delta time, dan ukur dampak terhadap memori/FPS sebelum mengaktifkan default.
- **Pengujian:** unit test murni untuk mapper (termasuk unknown/null), transisi state, fallback saat model tidak ada, dan isolasi error; uji lifecycle/GL serta 16 KB page memerlukan perangkat/emulator atau instrumentation yang belum tersedia.

### 8.6 Jalur artwork dan rigging Cubism di luar Termux

Produksi model Cubism **tidak dapat dilakukan di Termux/Android**: halaman resmi Live2D Cubism Editor menyatakan editor tidak tersedia di smartphone/tablet dan harus diunduh di komputer Windows/macOS. Karena itu jalur aset dipisahkan dari pekerjaan repo/string di Termux:

1. **Artwork sumber (desktop):** siapkan PSD berlapis sesuai `docs/avatar/LUMI_LIVE2D_RIGGING_SPEC.md` (layer tubuh/rambut/mata/mulut/alis/ekspresi, resolusi dan penamaan konsisten). Catat pembuat, hak cipta, dan izin distribusi aset Lumi. Jangan memakai wajah/latar/karakter sampel MuseTalk-Body.
2. **Rigging (desktop):** gunakan Cubism Editor di Windows/macOS (PRO 42-day trial atau lisensi berbayar; bila memakai FREE, patuhi batas FREE yang terverifikasi: 1 tekstur ≤2048 px, 100 ArtMesh, 30 parameter gerak, 3 Blend Shape, 50 deformer, 30 parts, 3 ArtPath, warp 9×9, multi-view 2, serta batas penggunaan komersial). Susun ArtMesh, parameter (termasuk angle/eye/mouth), deformer, expression/motion/physics/blink/breath hanya sesuai kebutuhan nyata model; jalankan konsistensi MOC3. Jika tidak dikerjakan sendiri, gunakan rigger berlisensi/berkontrak yang menyerahkan hak pakai yang jelas.
3. **Ekspor paket:** hasilkan `.moc3`, `.model3.json`, tekstur PNG, dan file opsional physics/pose/expression/motion yang benar-benar di-author. Jangan mengarang file/parameter/ID tanpa model nyata. Buat manifest pemetaan ID ekspresi model ke 11 ID semantik `LumiAvatarExpression` serta parameter mulut/blink/breath aktual; nama final mengikuti model.
4. **Validasi:** jalankan `LumiAvatarModelPackageValidator` (manifest, `.moc3`, tekstur, physics opsional, path/ukuran/ekstensi), importer/SAF setelah PR24/PR25 stabil, dan tinjauan SDK/runtime di lingkungan berizin setelah GO. Simpan bukti verifikasi (deskripsi model, daftar file, hasil uji, tidak ada file hilang).
5. **Penyimpanan dan pengiriman:** simpan paket model dan PSD di luar repo publik/version control sampai lisensi/distribusi jelas; kirim ke pipeline build privat/terotorisasi atau perangkat uji. Jangan meng-commit `.moc3`/PSD proprietary atau membuat placeholder palsu. Verifikasi model di runtime Cubism resmi tetap wajib sebelum menyatakan model siap.

**Kriteria keluar jalur aset:** PSD sumber + hak aset terdokumentasi; paket Cubism valid dan lolos validator; manifest ekspresi/parameter final; model dapat dimuat SDK di lingkungan berizin; tidak ada ketergantungan pada Termux untuk authoring.

---

## 9. Risiko, blocker, dan hal yang belum terverifikasi

### 9.1 Matriks blocker terverifikasi (pembaruan 23 Desember 2026)

Kategori: **VERIFIED** = fakta yang sudah dicek dari sumber resmi/repo; **UNVERIFIED** = belum ada bukti/uji; **BLOCKED** = tidak dapat dikerjakan atau disimpulkan sampai input/izin yang wajib tersedia.

| Status | Item | Bukti/status faktual | Dampak/syarat penutupan |
|---|---|---|---|
| **VERIFIED** | Versi & dukungan SDK resmi | Cubism 5 SDK Java R5 (`5-r.5`) dan Native R5 (`5-r.5`) resmi; kompatibel Cubism 5.3; Java API 21+, sampel API 36 Pixel 9/Pixel 7a + emulator 21/36; Java Core AAR Android ARM64/x86/x86_64; Native Core Android ARM64/x86/x86_64; sampel GLES2. | Bukan bukti build/runtime proyek; menjadi dasar rencana. |
| **VERIFIED** | Redistributable Core dan lisensi publikasi | Java `Core/RedistributableFiles.txt`: hanya `android/Live2DCubismCore.aar`. Native: shared `.so` Android arm64/x86/x86_64 dan static `.a` arm64/x86. EULA proprietary/open + Release License: publikasi AI/chatbot perlu cek Expandable Application; approval/review khusus; perjanjian paling lambat 1 bulan sebelum rilis; Core proprietary. | Wajib review lisensi dan kebijakan artefak repo publik sebelum integrasi. |
| **VERIFIED** | Toolchain resmi & batas Termux | Java README: Android Studio Panda 4 2025.3.4 Patch 1, Gradle 8.11.1, AGP 8.9.1, JDK 21.0.7, SDK 36, tanpa NDK/CMake untuk SDK; sampel Java memiliki blok `externalNativeBuild.ndk.abiFilters` tanpa CMake. Native README: NDK 29.0.14206865, SDK 36.1.0, CMake 4.1.2; build.gradle sampel memakai NDK 26.3.11579264/CMake 3.22.1/AGP 8.9.1/Gradle 8.11.1 (berbeda). Cubism Editor desktop-only Windows/macOS, 42-day trial PRO, tidak tersedia di smartphone/tablet; batas FREE terverifikasi. | Termux tidak bisa authoring/rigging atau uji GL penuh; versi sampel harus diadaptasi; build proyek tetap perlu dibuktikan. |
| **VERIFIED** | Baseline Lumi & batas audit | `origin/main` `4413f4f`; PR20–23 merged; PR24/25 OPEN draft (PR25 CI `build-debug` gagal); tidak ada Live2D/Cubism, TTS/audio, atau model rig-ready di repo; `LumiEmotion`/`LumiAvatarExpressionMapper`/`LumiAvatarRuntimeReducer`/validator ada. | Pekerjaan avatar harus mempertahankan fondasi ini; PR25 belum build-clean. |
| **UNVERIFIED** | Kompatibilitas build SDK di repo | Belum ada build aktual Java R5/Native R5 dengan AGP 8.13.2, Gradle 8.14.3, Kotlin 2.3.0, JDK 17, NDK 29.0.13113456, CMake 3.31.6; artefak SDK belum pernah dimuat. | Perlu build proof di lingkungan berizin; pastikan APK, packaging, 16 KB page, dan llama.cpp tetap bekerja. |
| **UNVERIFIED** | Klasifikasi hukum & jalur distribusi | Status Lumi sebagai Expandable Application/pengecualian belum dikonfirmasi; pipeline CI/publik untuk artefak berlisensi belum disetujui; lisensi proyek dan notices belum final. | Perlu dasar tertulis/konfirmasi Live2D; kebijakan default aman sudah direkomendasikan tetapi bukan izin hukum. |
| **UNVERIFIED** | Runtime Android ARM64 | Tidak ada perangkat/emulator terhubung, `/dev/kvm` tidak ada; belum ada uji GL/lifecycle/16 KB page/performansi bersama llama.cpp di POCO F5 atau perangkat setara. | Perlu uji perangkat ARM64 nyata dan anggaran memori/FPS/panas. |
| **UNVERIFIED** | Aset, model, dan hak suara | Belum ada PSD berlapis, `.moc3`, `.model3.json`, tekstur, expression/motion/physics, atau manifest final; hak aset Lumi/voice belum didokumentasikan lengkap. | Perlu paket Cubism divalidasi, hak aset tercatat, dan verifikasi di runtime resmi. |
| **BLOCKED** | Model rig-ready | Hanya PNG referensi statis; produksi butuh desktop Cubism Editor/rigger berlisensi; Termux tidak dapat authoring. | Serahkan paket model Cubism valid + PSD + manifest; verifikasi runtime setelah GO. |
| **BLOCKED** | Lisensi/distribusi/repo publik | Repo publik belum berlisensi; artefak SDK proprietary tidak boleh di-commit tanpa dasar; AI/chatbot perlu keputusan Expandable Application. | Putuskan dasar lisensi/distribusi tertulis; bila perlu approval Live2D; finalisasi kebijakan artefak dan notices. |
| **BLOCKED** | Build SDK berlisensi di CI/proyek | Belum ada artefak resmi yang diperoleh/disetujui untuk build; CI belum pernah membangun SDK; PR25 sendiri gagal build debug. | Setelah lisensi disetujui, buktikan build di lingkungan terotorisasi tanpa meng-commit artefak proprietary. |
| **BLOCKED** | Uji runtime perangkat ARM64 | Tidak ada perangkat/emulator/KVM di Termux lokal; instrumentasi CI tidak tersedia. | Uji pada perangkat target dan/atau emulator/perangkat API 36 yang relevan setelah build berhasil. |

**Status keputusan:** seluruh item BLOCKED pada gerbang GO (model, lisensi/distribusi, build proof, runtime) masih terbuka; karena itu **NO-GO tetap berlaku**.

**Catatan revisi setelah Phase 4F.1 (23 Desember 2026):** baris baseline di atas mencatat kondisi saat audit dilakukan (`build-debug` PR25 gagal karena kuota penyimpanan artefak GitHub). Run `51279864269` pada head `e8e393b` kini sukses untuk `build-debug`; unit test, build APK, native llama.cpp, dan verifikasi `extractNativeLibs=true` lolos. Kegagalan upload artefak tetap tercatat di log sebagai best-effort karena kuota akun belum diubah. Fakta ini tidak menutup satu pun item UNVERIFIED/BLOCKED dan tidak mengubah keputusan **NO-GO**.

### 9.2 Risiko lain

- **Ambiguitas Expandable Application:** aplikasi companion AI dengan avatar bisa dipandang perlu review khusus; jangan menganggap pengecualian individu otomatis berlaku. Karena PR24/PR25 menambahkan impor paket model oleh pengguna, kemampuan menambah model tak terbatas dapat memperkuat risiko klasifikasi Expandable Application; ini harus diklarifikasi sebelum rilis.
- **Integrasi MuseTalk-Body tidak direkomendasikan:** `body.data` opaque dan tidak berlisensi jelas, iframe tanpa sandbox, pipeline TTS server/web, dan aset sampel tidak boleh diadopsi. Konsep yang layak diambil hanya kontrak semantik/fallback/envelope; lihat `docs/avatar/MUSETALK_BODY_INTEGRATION_AUDIT.md`.
- **Konflik lisensi repo:** belum ada lisensi proyek; menambahkan komponen Live2D dan kemudian merilis seluruh repo dengan lisensi open-source umum berpotensi melanggar ketentuan kombinasi lisensi Live2D.
- **Kompleksitas dan bobot:** model full-body beresolusi tinggi menambah ukuran APK/aset, memori GPU/CPU, waktu muat, dan konsumsi baterai; belum ada pengukuran.
- **Perbedaan versi/dokumentasi:** halaman About Java (API 34) versus README R5 (API 36), serta versi alat di README Native versus `build.gradle` sample. Perlu verifikasi saat implementasi.
- **Ketergantungan pada SDK proprietary:** Core tidak open-source dan tidak boleh dimodifikasi/di-reverse-engineer; pembaruan SDK harus melalui Live2D.
- **Fitur yang belum didukung data:** TTS/audio/lip-sync, gaze tracking berbasis sensor/kamera, dan ekspresi yang tidak ada di model tidak boleh diklaim.

### 9.3 Daftar hal yang secara eksplisit belum terverifikasi

1. Isi aktual paket ZIP SDK Java/Native R5 dan kompilasi `Live2DCubismCore.aar`/`libLive2DCubismCore.a` pada proyek ini.
2. Kompatibilitas build Java R5 dengan AGP `8.13.2`, Gradle `8.14.3`, Kotlin `2.3.0`, dan JDK 17 repo tanpa perubahan.
3. Kompatibilitas build Native R5 dengan NDK `29.0.13113456` dan CMake `3.31.6` repo. (Daftar `RedistributableFiles.txt` Native sudah diverifikasi; kompilasi/pengemasan aktual belum.)
4. Rendering ARM64, dukungan 16 KB page, perilaku lifecycle `GLSurfaceView` di Compose, dan konsumsi memori/FPS di perangkat nyata bersama llama.cpp.
5. Status hukum aplikasi sebagai Expandable Application/pengecualian publikasi, serta cara yang diizinkan untuk menaruh artefak SDK di repo/CI publik (kebijakan default aman sudah direkomendasikan, tetapi belum menjadi izin hukum).
6. Ketersediaan model, nama ID ekspresi/motion/parameter aktual, serta hasil verifikasi model dengan runtime Cubism resmi.
7. Hak cipta aset Lumi, PSD/rig, dan (bila ada) suara; verifikasi model pada PR24/PR25 setelah perbaikan CI.

---

## 10. Kriteria naik ke GO dan keputusan akhir

Phase 4 hanya dapat dimulai setelah **semua** kriteria berikut terpenuhi atau disetujui eksplisit oleh pemilik proyek:

1. **Lisensi/distribusi:** ada dasar tertulis yang jelas untuk penggunaan SDK, publikasi aplikasi AI/chatbot (termasuk hasil pemeriksaan Expandable Application bila relevan), lisensi proyek/notices, dan cara penyediaan artefak SDK/Core tanpa melanggar syarat repo publik. Kebijakan default aman Bagian 5.2 dapat dijadikan dasar, tetapi keputusan/konfirmasi resmi tetap wajib.
2. **Aset valid:** tersedia paket model Cubism yang sah, berlapis/rig-ready dari jalur desktop Bagian 8.6, lengkap dengan `.moc3`, `.model3.json`, tekstur, manifest parameter/ekspresi, hak aset terdokumentasi, dan sudah diverifikasi di runtime resmi.
3. **Bukti build:** build CI dengan SDK Java R5 (atau Native R5 bila dipilih) di lingkungan berizin/terotorisasi berhasil bersama dependency repo, tanpa meng-commit artefak proprietary ke repo publik dan tanpa merusak build native llama.cpp atau pengecekan `extractNativeLibs`.
4. **Bukti runtime:** uji pada perangkat ARM64 Android target, termasuk API 33+ dan target 36, memastikan model tampil, lifecycle aman, fallback bekerja, dan tidak ada regresi chat/inferensi.
5. **Anggaran performa:** pengukuran memori, waktu muat, dan frame rate pada perangkat target (POCO F5 Snapdragon 7+ Gen 2, 8 GB RAM atau setara) menunjukkan avatar dapat dijalankan tanpa mengganggu inferensi; jika belum, avatar tetap default off.

**Keputusan akhir Phase 3 (diperbarui 23 Desember 2026):** **NO-GO untuk implementasi Live2D Cubism nyata saat ini.** Pembaruan verifikasi tidak mengubah kode aplikasi, dependency, aset, konfigurasi build, maupun CI. Pekerjaan yang boleh berjalan hanya Phase 4G (keputusan lisensi/kebijakan/desain/kontrak dan penyiapan aset desktop); implementasi SDK/Cubism nyata (Phase 4H ke atas) menunggu penutupan seluruh blocker serta persetujuan pemilik proyek. Integrasi MuseTalk-Body juga tidak direkomendasikan; lihat `docs/avatar/MUSETALK_BODY_INTEGRATION_AUDIT.md`.

---

## 11. Referensi audit

Semua sumber diakses 20 Desember 2026 dan diverifikasi ulang untuk pembaruan blocker pada 23 Desember 2026:

- Live2D Cubism SDK — About: https://www.live2d.com/en/sdk/about/
- Live2D Cubism SDK — Release License: https://www.live2d.com/en/download/cubism-sdk/release-license/
- Live2D Cubism SDK — License: https://www.live2d.com/en/sdk/license/
- Live2D Cubism Editor — Download (desktop-only/42-day trial): https://www.live2d.com/en/cubism/download/editor/
- Live2D Cubism Editor — Compare Features FREE vs PRO: https://www.live2d.com/en/cubism/comparison/
- Unduhan Java dan metadata versi: https://www.live2d.com/en/sdk/download/java/ ; https://cubism.live2d.com/sdk-java/js/download.js
- Unduhan Native dan metadata versi: https://www.live2d.com/en/sdk/download/native/ ; https://cubism.live2d.com/sdk-native/js/download.js
- Live2D Open Software License Agreement: https://www.live2d.com/eula/live2d-open-software-license-agreement_en.html
- Live2D Proprietary Software License Agreement: https://www.live2d.com/eula/live2d-proprietary-software-license-agreement_en.html
- SDK Manual — Cubism SDK for Java: https://docs.live2d.com/en/cubism-sdk-manual/cubism-sdk-for-java/
- SDK Manual — Java notes / init / model: https://docs.live2d.com/en/cubism-sdk-manual/point-to-note-java/ ; https://docs.live2d.com/en/cubism-sdk-manual/framework-init-close-java/ ; https://docs.live2d.com/en/cubism-sdk-manual/model-java/
- SDK Manual — Platform support status: https://docs.live2d.com/en/cubism-sdk-manual/platform/
- GitHub `Live2D/CubismJavaSamples` tag `5-r.5`: https://github.com/Live2D/CubismJavaSamples/tree/5-r.5
- GitHub `Live2D/CubismJavaFramework` tag `5-r.5`: https://github.com/Live2D/CubismJavaFramework/tree/5-r.5
- GitHub `Live2D/CubismNativeSamples` tag `5-r.5`: https://github.com/Live2D/CubismNativeSamples/tree/5-r.5
- GitHub `Live2D/CubismNativeFramework` tag `5-r.5`: https://github.com/Live2D/CubismNativeFramework/tree/5-r.5
- File repo yang diaudit: `app/build.gradle.kts`, `gradle/libs.versions.toml`, `.github/workflows/android-build.yml`, `app/src/main/AndroidManifest.xml`, `app/src/main/java/dev/lumia/lumichan/MainActivity.kt`, `app/src/main/java/dev/lumia/lumichan/LumiChatViewModel.kt`, `app/src/main/java/dev/lumia/lumichan/LumiEmotion.kt`, `app/src/main/java/dev/lumia/lumichan/avatar/*.kt`, `app/src/main/java/dev/lumia/lumichan/data/LumiPreferences.kt`, `THIRD_PARTY_NOTICES.md`, `docs/avatar/LUMI_LIVE2D_RIGGING_SPEC.md`, `docs/avatar/AGENTIC_CODE_IMPLEMENTATION_PROMPT.md`, `docs/avatar/PHASE4D_MODEL_PACKAGE_VALIDATION.md`, `docs/avatar/MUSETALK_BODY_INTEGRATION_AUDIT.md`.
- Pembaruan 23 Desember 2026 juga meninjau `origin/main` `4413f4f`, PR20–PR25 (read-only), dan daftar `Core/RedistributableFiles.txt`/`Core/README.md` pada `Live2D/CubismJavaSamples` serta `Live2D/CubismNativeSamples` tag `5-r.5`.
