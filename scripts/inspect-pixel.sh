#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 || ! $1 =~ ^(1080p-hevc|4k-av1|24p|idle|startup)$ ]]; then
  echo "Usage: inspect-pixel.sh 1080p-hevc|4k-av1|24p|idle|startup OUTPUT_DIRECTORY" >&2
  exit 2
fi
scenario=$1
dir=$2
pkg=ua.olex.tv
adb=${ADB:-adb}
model=$("$adb" shell getprop ro.product.model | tr -d '\r')
sdk=$("$adb" shell getprop ro.build.version.sdk | tr -d '\r')
[[ $model == 'Pixel 10 Pro' && $sdk == 37 ]] || { echo 'Use a Pixel 10 Pro on Android 17.' >&2;exit 2; }
[[ ! -e $dir ]] || { echo "Choose a new output directory." >&2;exit 2; }
mkdir -p "$dir"
{
  date -u +%FT%TZ
  printf 'Scenario: %s\nModel: %s\nSDK: %s\n' "$scenario" "$model" "$sdk"
  "$adb" shell getprop ro.build.fingerprint
  "$adb" shell pm path "$pkg"
} > "$dir/device.txt"
apk_path=$("$adb" shell pm path "$pkg" | sed -n 's/^package:\(.*\/base\.apk\).*/\1/p' | tr -d '\r')
[[ -n $apk_path ]] || { echo 'Install the TV candidate first.' >&2;exit 2; }
"$adb" shell sha256sum "$apk_path" > "$dir/installed-apk.sha256"
"$adb" shell dumpsys battery > "$dir/battery.txt"
"$adb" shell dumpsys batterystats "$pkg" > "$dir/batterystats.txt"
"$adb" shell dumpsys thermalservice > "$dir/thermal.txt"
"$adb" shell dumpsys gfxinfo "$pkg" framestats > "$dir/ui-frames.txt"
"$adb" shell dumpsys media.metrics > "$dir/media-metrics.txt"
"$adb" shell dumpsys display > "$dir/display.txt"
"$adb" shell dumpsys activity services "$pkg" > "$dir/services.txt"
"$adb" shell dumpsys jobscheduler "$pkg" > "$dir/jobs.txt"
"$adb" shell dumpsys power > "$dir/power.txt"
