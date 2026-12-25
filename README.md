# 🫧 Liquid Glass Patches (Morphe)

iOS 26-style Liquid Glass Morphe patches for **Instagram**, designed to be **100% compatible with [Piko](https://github.com/crimera/piko)**.

## ✨ Highlights

- **Real-time AGSL Liquid Glass (Android 13+)** with safe fallbacks for Android 9–12: real-time backdrop blur, liquid refraction, 3D specular rim, Fresnel edge glow, and 7-color full-spectrum chromatic aberration.
- **8 Independently Configurable Surfaces**: Bottom Navigation Bar (with native Floating Tab Bar capsule support), Top Header / Action Bar, DM Header, DM Message Composer, Comment & Story Reply Bar, Search Bar, Bottom Sheets, and Tab Bars / Floating Pills.
- **iOS 26-style Magnifier Lens**: Smooth touch & slide magnifying glass lens over the bottom navigation bar.
- **Live In-App Settings Panel**: Open anytime with a **3-finger tap anywhere** or **long-pressing the bottom navigation bar** — adjust all 8 optical parameters per surface in real time without repatching.
- **Zero Piko Conflicts**: Isolated extension namespace (`app.igliquidglass.extension`), isolated preferences (`ig_liquid_glass_prefs`), zero resource (`resources.arsc`) mutations, and untouched `ModalActivity` / `InstagramMainActivity` / `BasePrismColors` / MobileConfig reader hooks.

## 📲 How to use

Click the button below, or manually add this repository URL to Morphe Manager: `https://github.com/Himare4092/Liquid-Glass-patches`

<a href="https://morphe.software/add-source?github=Himare4092/Liquid-Glass-patches">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

## 🩹 Patches list

<!-- PATCHES_START -->
> **[v1.0.0-dev.1](https://github.com/Himare4092/Liquid-Glass-patches/releases/tag/v1.0.0-dev.1)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`dev`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**4 patches** across **1 app**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**Instagram**](PATCHES.md#instagram-cominstagramandroid) | 4 | `458.0.0.58.163` | [`com.instagram.android`](https://play.google.com/store/apps/details?id=com.instagram.android) |
<!-- PATCHES_END -->

## 🛠️ Building locally

```bash
./gradlew :patches:test :patches:buildAndroid :patches:generatePatchesList --no-daemon
```

The built `.mpp` bundle is emitted to `patches/build/libs/patches-*.mpp`.

## 📜 License

Licensed under the [GNU General Public License v3.0](LICENSE).
