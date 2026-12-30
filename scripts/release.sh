#!/bin/bash
# One-command Vitra release build: bump version, build Rust core + APK with
# pinned signing, verify cert fingerprint + native lib + SHA-256.
# Usage: scripts/release.sh <versionCode> <versionName>
# Env overrides: JAVA_HOME, ANDROID_HOME, GRADLE_USER_HOME,
#   VITRA_DEBUG_KEYSTORE (default ~/workspace/private/vitra-debug.keystore),
#   VITRA_TOOLCHAINS (default ~/workspace/toolchains, local sandbox layout;
#   unset/ignore on a normal dev machine with gradle/cargo on PATH).
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION_CODE="${1:?usage: release.sh <versionCode> <versionName>}"
VERSION_NAME="${2:?usage: release.sh <versionCode> <versionName>}"
EXPECTED_CERT="35237db3073cb4e188308635615bbf42e5efb546568b4fe8d496a0f317281d5a"

# Bump version in app/build.gradle.kts
python3 - "$VERSION_CODE" "$VERSION_NAME" <<'PY'
import pathlib, re, sys
p = pathlib.Path("app/build.gradle.kts"); s = p.read_text()
s = re.sub(r"versionCode = \d+", f"versionCode = {sys.argv[1]}", s)
s = re.sub(r'versionName = "[^"]*"', f'versionName = "{sys.argv[2]}"', s)
p.write_text(s)
print(f"version -> code {sys.argv[1]} name {sys.argv[2]}")
PY

TC="${VITRA_TOOLCHAINS:-$HOME/workspace/toolchains}"
if [ -d "$TC/jdk21" ]; then export JAVA_HOME="${JAVA_HOME:-$TC/jdk21}"; fi
if [ -d "$TC/android-sdk" ]; then export ANDROID_HOME="${ANDROID_HOME:-$TC/android-sdk}"; fi
[ -n "${JAVA_HOME:-}" ] && export PATH="$JAVA_HOME/bin:$PATH"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$TC/.gradle}"
export VITRA_DEBUG_KEYSTORE="${VITRA_DEBUG_KEYSTORE:-$HOME/workspace/private/vitra-debug.keystore}"
export GRADLE_OPTS="${GRADLE_OPTS:-} -Djava.net.preferIPv4Stack=true"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY ALL_PROXY all_proxy || true

# Rust core -> jniLibs (16 KB page-size aligned)
if [ -d "$TC/cargo/bin" ]; then export PATH="$TC/cargo/bin:$PATH" RUSTUP_HOME="$TC/rustup" CARGO_HOME="$TC/cargo"; fi
NDK_BIN="$(ls -d "$TC"/android-ndk-*/toolchains/llvm/prebuilt/*/bin 2>/dev/null | head -1 || true)"
if [ -n "$NDK_BIN" ] && command -v cargo >/dev/null; then
  (cd core && cargo test --offline)
  export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK_BIN/aarch64-linux-android29-clang"
  export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
  (cd core && cargo build --release --offline --target aarch64-linux-android)
  mkdir -p app/src/main/jniLibs/arm64-v8a
  cp core/target/aarch64-linux-android/release/libvitra_core.so app/src/main/jniLibs/arm64-v8a/
else
  echo "WARN: NDK/cargo not found under $TC — using existing jniLibs .so" >&2
fi

# APK
GRADLE="$TC/gradle-8.9/bin/gradle"; [ -x "$GRADLE" ] || GRADLE=gradle
INIT_ARGS=(); [ -f "$TC/local.init.gradle.kts" ] && INIT_ARGS=(-I "$TC/local.init.gradle.kts")
"$GRADLE" --offline --no-daemon "${INIT_ARGS[@]}" assembleDebug
APK=app/build/outputs/apk/debug/app-debug.apk
cp "$APK" vitra-debug.apk

# Verify: native lib packaged, cert fingerprint pinned, hash
echo "--- verify ---"
unzip -l vitra-debug.apk | grep "lib/arm64-v8a/libvitra_core.so" || { echo "FAIL: libvitra_core.so missing from APK"; exit 1; }
APKSIGNER="$(ls "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)"
CERT="$("$APKSIGNER" verify --print-certs vitra-debug.apk | grep -i "SHA-256 digest" | head -1 | awk '{print $NF}')"
echo "cert SHA-256: $CERT"
[ "$CERT" = "$EXPECTED_CERT" ] || { echo "FAIL: cert != pinned $EXPECTED_CERT (in-place update would break)"; exit 1; }
AAPT2="$(ls "$ANDROID_HOME"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)"
"$AAPT2" dump badging vitra-debug.apk | grep -E "^package" || true
sha256sum vitra-debug.apk
ls -lh vitra-debug.apk
echo "OK: vitra-debug.apk v$VERSION_NAME ($VERSION_CODE), pinned cert, core packaged"
