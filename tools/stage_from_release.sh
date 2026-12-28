#!/usr/bin/env bash
# Put the prebuilt native files a build needs into the tree, all out of ONE published release: v1.6.487, the version this
# modified copy started from, whose native sources are the same. For a build without the C++ backend's toolchain (Rust,
# Ninja, NDK 27.2) and without Qualcomm's headers, whose download is refused on some networks.
#
#   bash tools/stage_from_release.sh                 # downloads it from GitHub, 42 MB
#   bash tools/stage_from_release.sh some.apk        # no download: any APK that holds the same files, such as the one on
#                                                    # a phone (adb shell pm path com.abrah.nightmare, adb pull <path>)
#
#   lib/arm64-v8a/libstable_diffusion_core.so   the backend; its sha256 is the one app/backend-core.txt names
#   lib/arm64-v8a/libnmqnn.so                   the NPU runner, packaged as it is when app/src/main/cpp/include/QNN is missing
#   lib/arm64-v8a/lib{ace,yue,flash}_*.so       the music engines
#   assets/ditlibs/*, assets/npu/*              the DiT engine's DSP skels and the NPU canary
#
# With Qualcomm's headers fetched (python backend/fetch_qairt.py --app-headers) Gradle builds libnmqnn.so itself: delete the
# staged one then, or two files of one name stop the packaging. Everything written here is gitignored.
# Runs in Git Bash on Windows too. The files keep their own licences (NOTICE); they are not ours to publish again.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
URL="https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/v1.6.487/nightmare-1.6.487.apk"

# Every file is checked by itself, so it does not matter which APK it came out of.
FILES="
fbad3966e5d719e49c9cdd2066560251e4d13b4554babf5cc60317aab0b3a958  lib/arm64-v8a/libace_ggml-htp-v73.so
b0daf0c699093e41faa0ad16f7e191bec1b5f8bea2dcc10547ac2f5850e6b7c7  lib/arm64-v8a/libace_ggml-htp-v75.so
c4f254eb37e06b2f7c610ce2abd07dea7f4d6bd7ad3ccf618daba020d11f95e0  lib/arm64-v8a/libace_ggml-htp-v79.so
fe4ee4731a28001567cb28347bad4385b8bb8782f762e7f873553fc6df931679  lib/arm64-v8a/libace_ggml-htp-v81.so
3bf52fdd7b642d421d1008c02d55b75cdff76816ff4d689b49f16da5cc287723  lib/arm64-v8a/libace_lm.so
0b1b49986ffd8f8d5715a6c964aa53f75d067ebcf1d713801e16a10a92c739a1  lib/arm64-v8a/libace_synth.so
eade229367e044baf94bd1a482d33d2d0bdd17726718d515a27cb875aae8cc21  lib/arm64-v8a/libflash_cli.so
0f77bc78ae61aaa80ba389e6adde82fa0653b8bc8de052193469c1ff1e30e1a6  lib/arm64-v8a/libflash_ggml-htp-v73.so
3dbd76012158a9faf3acdb99a63025d17ae625c6af640f6419eb845e179332ad  lib/arm64-v8a/libflash_ggml-htp-v75.so
cdf78b43203cb233d8179b8656682f91753bd049dbb6056f37dda0e3b696d158  lib/arm64-v8a/libflash_ggml-htp-v79.so
f96ea1862e7d3b15c60d9b79678f041de31f67b6482cefab494546092442402a  lib/arm64-v8a/libflash_ggml-htp-v81.so
b0b507bb9e89360304272ba335d5fb2f6661f88842c2b3c749474cb7b8acda76  lib/arm64-v8a/libflash_omp.so
84e3a6061092cbeb5c5715ff2972d6fa4495374ae463faa71ee80e632be88a44  lib/arm64-v8a/libnmqnn.so
849d487a078fceed1730c56c3bed3c4709c089943372c19e7134d4c23aa7ebfd  lib/arm64-v8a/libstable_diffusion_core.so
d45de54b157159844de63f9601faf59629e8fdc38df5546f89d26d1a78e1b987  lib/arm64-v8a/libyue_synth.so
5ed4861b41ed3495de22b3b3a9418ec491823c7189a1e563cfc54ce58789259b  lib/arm64-v8a/libyue_transcribe.so
c6b8584115474bc35d777d977f5cf46c1a20c801ba7160b8943f943c8a7f831b  assets/ditlibs/libggml-htp-v69.so
f22762cd5210489a25dfde1945dd768ad4bc29d16704122be48eedd4fda706df  assets/ditlibs/libggml-htp-v73.so
bfcce929051ee4ecfce8f95c6c70bad728e0a0cbb479bb02ce0eb6f00847876b  assets/ditlibs/libggml-htp-v75.so
7c8ebd95803af85fe39b2153810fe5f57375cf02487cc1be640b845f56a414f2  assets/ditlibs/libggml-htp-v79.so
758b35732070f6132864bc3b9707be9abd4069c846761be04ad56ea239d7f08b  assets/ditlibs/libggml-htp-v81.so
589ca1c488ffee629fca343200e0114af3e301e173317514a2606484a74a4b67  assets/ditlibs/libggml-htp-v85.so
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
    echo "downloading $URL (42 MB)"
    curl -fL --retry 3 -o "$APK" "$URL"
fi
unzip -oq "$APK" 'lib/arm64-v8a/*' 'assets/ditlibs/*' 'assets/npu/*' -d "$TMP/x"
(cd "$TMP/x" && sed '/^$/d' <<< "$FILES" | sha256sum -c --quiet -) || { echo "!! $APK does not hold these files (see above)" >&2; exit 1; }
grep -q "$(sha256sum < "$TMP/x/lib/arm64-v8a/libstable_diffusion_core.so" | cut -d' ' -f1)" "$HERE/app/backend-core.txt" ||
    { echo "!! app/backend-core.txt names another backend: this script is for v1.6.487's" >&2; exit 1; }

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
