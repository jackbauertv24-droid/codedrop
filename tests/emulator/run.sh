#!/bin/bash
# Starts an emulated phone with the given Android API level and runs e2e.py on it.
set -euo pipefail
api=$1
here=$(cd "$(dirname "$0")" && pwd)
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
export ANDROID_AVD_HOME="$HOME/avd" # otherwise the tools disagree about the place
mkdir -p out "$ANDROID_AVD_HOME"
sudo chmod 666 /dev/kvm

list=$(sdkmanager --list 2>/dev/null | grep -oE "system-images;android-$api(\.0)?;[a-z0-9_]+;x86_64" | sort -u)
echo "$list"
image=""
for kind in google_apis default google_apis_ps16k; do
  image=$(grep ";$kind;" <<<"$list" | head -1 || true)
  [ -n "$image" ] && break
done
[ -n "$image" ] || { echo "::error::No emulator image for API $api"; exit 1; }
echo "Using $image"
(yes || true) | sdkmanager --install emulator platform-tools "$image" >/dev/null

# The Android 17 image crashes in its own graphics part with the usual setting.
gpu=swiftshader_indirect
[ "$api" -ge 37 ] && gpu=swangle_indirect

phone() { # a new, empty phone
  adb emu kill >/dev/null 2>&1 || true
  sleep 3
  echo no | avdmanager --silent create avd --force -n phone -k "$image" -d pixel_2 >/dev/null
  printf 'hw.ramSize=6144\nhw.keyboard=yes\ndisk.dataPartition.size=4G\n' >> "$ANDROID_AVD_HOME/phone.avd/config.ini"
  nohup emulator -avd phone -no-window -no-audio -no-boot-anim -no-snapshot -gpu "$gpu" -camera-back none -camera-front none >out/emulator.txt 2>&1 &
}

# Emulators fail now and then for reasons of their own: one second chance, on a fresh phone.
for attempt in 1 2; do
  phone
  if python3 "$here/e2e.py" "$api"; then exit 0; fi
  echo "::warning::API $api: attempt $attempt failed"
  [ "${ONE_TRY:-}" = 1 ] && break
done
exit 1
