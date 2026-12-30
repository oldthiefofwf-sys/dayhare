#!/usr/bin/env bash
# Put the prebuilt native files a build needs into the tree, all out of ONE published release: v1.6.492, the version this
# modified copy is level with, whose native sources are the same. For a build without the C++ backend's toolchain (Rust,
# Ninja, NDK 27.2) and without Qualcomm's headers, whose download is refused on some networks.
#
#   bash tools/stage_from_release.sh                 # downloads it from GitHub, 31 MB
#   bash tools/stage_from_release.sh some.apk        # no download: any APK that holds the same files, such as the one on
#                                                    # a phone (adb shell pm path com.abrah.nightmare, adb pull <path>)
#
#   lib/arm64-v8a/libstable_diffusion_core.so   the backend; its sha256 is the one app/backend-core.txt names
#   lib/arm64-v8a/libnmqnn.so                   the NPU runner, packaged as it is when app/src/main/cpp/include/QNN is missing
#   assets/ditlibs/*, assets/npu/*              the DiT engine's DSP skels and the NPU canary
#
# The music engines are not here: since 1.6.489 the app downloads them at the first use of Music. Delete the ones an older run
# of this script left (jniLibs/arm64-v8a/lib{ace,yue,flash}_*.so): Gradle stops when they are not the pinned ones.
#
# With Qualcomm's headers fetched (python backend/fetch_qairt.py --app-headers) Gradle builds libnmqnn.so itself: delete the
# staged one then, or two files of one name stop the packaging. Everything written here is gitignored.
# Runs in Git Bash on Windows too. The files keep their own licences (NOTICE); they are not ours to publish again.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
URL="https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/v1.6.492/nightmare-1.6.492.apk"

# Every file is checked by itself, so it does not matter which APK it came out of.
FILES="
e85f4a5336bbebe4dd5dacfd989694237a35b5d504e8b90586cc7dc42915c760  lib/arm64-v8a/libnmqnn.so
128502103d586a7d348c6669e77e3bfbe60f536b048722c2eae625872a146d07  lib/arm64-v8a/libstable_diffusion_core.so
1b5c49a95859c64a8993503e183d36055dffd66557c0fd39cf404d0c7fcb5a11  assets/ditlibs/libggml-htp-v69.so
987771210cb5f6923fa77614709aea73f9a72fc8182eea9b8d0ea3eed4f62d2c  assets/ditlibs/libggml-htp-v73.so
c5ee60b3e5cfec59e7a7d3ff00e3aeb901588796eb456e8f6e078f54c3a3274d  assets/ditlibs/libggml-htp-v75.so
c9e9f2ec210c414466794ad023fc9e34b047649dff8c8c590c6f44cc8fe403bb  assets/ditlibs/libggml-htp-v79.so
08a8bc87d544dbefe1512a643a65d3e1a23e16e4fc794dac1047456c7b93e45f  assets/ditlibs/libggml-htp-v81.so
dea5f1af5972ab8426a419d1e41aaa63ebc2a330b78999f6715a8ccebf64eadc  assets/ditlibs/libggml-htp-v85.so
efd3a47179d8d477ffeb8776c5b491bd97d07aaf49957d0278334a323ee3fe0a  assets/npu/canary_in.raw
7aaa9490f0b57b72316de594968d3f3db88a9b5e2d057e3627b94e992503e284  assets/npu/canary_ref.raw
fdcdec00c2d16909eca2090eeab79fcf32ddb5c7045d9ef79f4924a6f5fc3a8d  assets/npu/canary_v79.bin
"

for t in curl unzip sha256sum; do command -v "$t" >/dev/null || { echo "!! $t is not on PATH" >&2; exit 1; }; done
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

APK="${1:-}"
if [ -z "$APK" ]; then
    APK="$TMP/app.apk"
    echo "downloading $URL (31 MB)"
    curl -fL --retry 3 -o "$APK" "$URL"
fi
unzip -oq "$APK" 'lib/arm64-v8a/*' 'assets/ditlibs/*' 'assets/npu/*' -d "$TMP/x"
(cd "$TMP/x" && sed '/^$/d' <<< "$FILES" | sha256sum -c --quiet -) || { echo "!! $APK does not hold these files (see above)" >&2; exit 1; }
grep -q "$(sha256sum < "$TMP/x/lib/arm64-v8a/libstable_diffusion_core.so" | cut -d' ' -f1)" "$HERE/app/backend-core.txt" ||
    { echo "!! app/backend-core.txt names another backend: this script is for v1.6.492's" >&2; exit 1; }

MAIN="$HERE/app/src/main"
mkdir -p "$MAIN/jniLibs/arm64-v8a" "$MAIN/assets"
while read -r _ f; do case "$f" in lib/*) cp "$TMP/x/$f" "$MAIN/jniLibs/arm64-v8a/" ;; esac; done <<< "$FILES"
cp -r "$TMP/x/assets/ditlibs" "$TMP/x/assets/npu" "$MAIN/assets/"
# A fresh mtime: an APK's files are dated 1981, and Gradle's merges go by that.
touch "$MAIN"/jniLibs/arm64-v8a/*.so "$MAIN"/assets/ditlibs/* "$MAIN"/assets/npu/*
if [ -f "$MAIN/cpp/include/QNN/QnnBackend.h" ]; then
    rm "$MAIN/jniLibs/arm64-v8a/libnmqnn.so"
    echo "QNN headers are here: Gradle builds libnmqnn.so, the staged one was left out"
fi
echo "staged $(ls "$MAIN/jniLibs/arm64-v8a" | wc -l) libraries, $(ls "$MAIN/assets/ditlibs" | wc -l) skels and the canary"
