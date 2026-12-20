# Phase 4D — Gerbang Validasi Paket Model Cubism

## Tujuan

Mencegah runtime menganggap avatar siap hanya karena folder atau gambar preview tersedia. Sebelum adapter Android mengirim `SetModelAvailable(true)`, aplikasi harus membaca manifest `.model3.json`, menyelesaikan referensi asetnya, lalu memvalidasi seluruh file wajib.

## Implementasi

`LumiAvatarModelPackageValidator` memvalidasi descriptor yang sudah di-resolve dari manifest:

- manifest `.model3.json` wajib ada dan tidak kosong;
- model `.moc3` wajib ada dan tidak kosong;
- minimal satu tekstur `.png` wajib ada dan tidak kosong;
- file physics `.physics3.json` wajib ada jika manifest menyatakannya;
- path harus relatif terhadap satu root paket, tanpa path absolut, drive Windows, separator backslash, segmen kosong, `.`, atau `..`;
- file dengan ekstensi salah, hilang, atau berukuran nol ditolak.

Akses file diabstraksikan melalui `LumiAvatarModelFileAccess`. Implementasi Android mendatang harus mengikat akses tersebut ke direktori privat paket model yang sama, tidak boleh menerima path absolut dari manifest, dan harus memastikan hasil resolusi file (termasuk symlink) tetap berada di dalam root paket.

## Batasan yang disengaja

- Ini **bukan** parser Cubism, importer PSD, renderer, atau implementasi SDK.
- Descriptor hanya boleh dibuat setelah manifest dibaca dan semua path aset diselesaikan.
- Validasi ukuran dan ekstensi tidak membuktikan file valid secara internal; SDK Cubism tetap harus memuat model dan melaporkan sukses sebelum status runtime menjadi `READY`.
- PNG referensi desain Lumi bukan paket Cubism dan tidak akan lolos sebagai model.
- Tidak ada SDK/Core proprietary yang ditambahkan ke repository.

## Kriteria penerimaan

1. Paket lengkap dengan file non-kosong lolos.
2. File hilang/kosong, ekstensi salah, tekstur kosong, dan path traversal ditolak.
3. File physics opsional hanya diwajibkan jika dideklarasikan.
4. Semua tes validator berjalan pada CI JVM tanpa perangkat Android atau SDK Cubism.
5. Android host berikutnya hanya mengirim `SetModelAvailable(true)` setelah hasil validasi sukses.
