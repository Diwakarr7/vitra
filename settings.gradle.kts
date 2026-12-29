pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Vitra"
include(":app")

// --- LiquidDroid integration (approved by divvu 2026-12-30; blocked on toolchain) ---
// LiquidDroid v0.4.0 (NiladriHazra/LiquidDroid, Apache-2.0) ships as a local
// vendor bundle, not a Maven Central artifact, and requires compileSdk 37.1+,
// minSdk 31+ for its controls, arm64-v8a. Vitra core targets minSdk 29, so
// LiquidDroid will be an enhancement tier behind GlassSurface, never a gate.
// To enable once the build toolchain reaches compileSdk 37.1 / AGP 9+:
//   1. Extract LiquidDroid-Compose-arm64.zip from the v0.4.0 GitHub release.
//   2. Copy vendor/liquiddroid/ beside this file (keep notices intact).
//   3. Uncomment below and add `implementation(liquiddroid.compose)` in
//      app/build.gradle.kts, then swap GlassSurface internals for
//      LiquidGlassHost/LiquidButton/LiquidSegments/LiquidSlider.
// apply(from = "vendor/liquiddroid/liquiddroid.settings.gradle")
