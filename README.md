<p align="center">
  <img src="docs/images/banner-en.webp" width="100%" alt="Dayhare, an anime studio in your pocket: a white-haired girl with hare ears waves in a field of sunflowers, a big sun behind her">
</p>

<p align="center">
  <a href="https://github.com/oldthiefofwf-sys/dayhare/releases/latest"><img src="https://img.shields.io/badge/Download-APK-FFCB3D?style=for-the-badge&labelColor=17304F&logo=android&logoColor=white" alt="Download the APK"></a>
  <img src="https://img.shields.io/badge/Android-12%2B-3E9BE6?style=for-the-badge&labelColor=17304F" alt="Android 12 or newer">
  <img src="https://img.shields.io/badge/Snapdragon-NPU-3E9BE6?style=for-the-badge&labelColor=17304F" alt="Snapdragon NPU">
  <a href="docs/支持的ComfyUI节点.md"><img src="https://img.shields.io/badge/ComfyUI_nodes-159-3E9BE6?style=for-the-badge&labelColor=17304F" alt="159 ComfyUI nodes"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licence-CC_BY--NC_4.0-3E9BE6?style=for-the-badge&labelColor=17304F" alt="Licence CC BY-NC 4.0"></a>
</p>

<p align="center"><b>English</b> · <a href="README.zh-CN.md">简体中文</a></p>

<p align="center">
  Draws anime on your Android phone itself: no computer, no account, and no network once a model is downloaded.<br>
  It works like ComfyUI, and programs on your computer can call the phone as if it were one.
</p>

> [!IMPORTANT]
> **This is a modified copy of [Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile) by AbrahamPaulJ, not a release of it, and not made by its author.**
> The engines, the models' phone builds and most of the code are that project's work and that of the projects it is built on. Please do not report problems of this copy there.
> What was changed is listed in [NOTICE](NOTICE). Licence: [CC BY-NC 4.0](LICENSE), as the original: free to use and change, with credit, not for sale.

## 🐇 Watch it come out of the noise

| Create | Chat | LoRA |
|:---:|:---:|:---:|
| <img src="docs/images/drawing.webp" width="270" alt="Screen recording: a girl with hare ears sitting on the moon takes shape out of the noise"> | <img src="docs/images/phone-chat-en.webp" width="270" alt="The chat page: one sentence, and a language model builds the workflow and draws it"> | <img src="docs/images/phone-loras-en.webp" width="270" alt="LoRAs on the Models page: search online, import a file, a download under way"> |
| Write a prompt, tap Generate:<br>the WebUI's txt2img | Bring your own language model:<br>one sentence, one workflow | Search, download, import,<br>and stack several |

<p align="center"><sub>Left: a real recording from a Xiaomi 15, sped up (34 seconds as it ran), with the app in Chinese; the other two show example screens.<br>The app speaks English, Chinese, Japanese, Korean and Russian.</sub></p>

## 🎨 All drawn on a phone

<p align="center">
  <img src="docs/images/gallery.webp" width="100%" alt="Eight anime pictures made on the phone: a girl with hare ears on the moon, a girl in a yukata at a summer festival, a traveller looking at floating islands, cocoa on a snowy night, a girl reading on a train by the sea, a bakery at night, a windmill on a hill, the hare girl under an umbrella in the rain">
</p>
<p align="center"><sub>Model: MiaoMiao Harem's Anime Coloring 2.0 (Anima 2.9B).<br>The characters: 896×1152, 8 steps with a turbo LoRA, 33 to 35 seconds each on a Xiaomi 15.</sub></p>

<details>
<summary>It does photographs, too (Krea 2 Turbo)</summary>
<p align="center"><img src="docs/images/made-on-the-phone.jpg" alt="Three pictures made on the phone: a red fox in snow, a bakery window at night drawn as anime, a lake in the mountains at dawn"></p>
</details>

## 🧩 ComfyUI's nodes, on the phone

<p align="center">
  <img src="docs/images/nodes-en.webp" width="100%" alt="A ComfyUI workflow on the phone: UNet, CLIP and VAE from loaders of their own into KSampler, VAE Decode and Save Image">
</p>

- **159 nodes** with ComfyUI's names, ports and defaults: UNet, CLIP and VAE from loaders of their own, KSampler, LoRA, ControlNet, inpainting, upscaling, video and sound.
- **Opens ComfyUI's workflows**: the `.json` files it saves and the pictures that carry one. A node the phone does not have is shown in red and named.
- **Answers like a ComfyUI**: `/prompt`, `/ws`, `/history`, `/view`, `/upload/image`, `/object_info` and the rest, and AUTOMATIC1111's `/sdapi/v1/txt2img` too.
- **Holds a photo's layout**: ControlNet works on Anima 2B too (depth and pose; not on Anima 2.9B); the Swap models of SD 1.5 and SDXL also take edges.
- **Finish now**: tap it when the picture looks right, and it is saved after the step it is on. For Krea 2, Anima and their kind.
- **Long renders are not lost**: every one started over the API can be followed and found again, also after the connection or the app was cut off.
- **Takes your own models**: `.safetensors` and GGUF. int8, int8 ConvRot, fp8 and mxfp8 files, and 16-bit Anima ones, become Q8_0 on the phone; INT4 ConvRot files become Q4_0.

## ⚡ How fast

Measured on a Xiaomi 15 (Snapdragon 8 Elite, 16 GB):

| Model and settings | Time |
|---|---|
| **Anime Coloring 2.0** with a turbo LoRA, 896×1152, 8 steps | **33 to 35 s** |
| the same, second pass to 1344×1728 (8 + 9 steps) | 147 s |
| Anime Coloring 2.0, 1024×1024, 28 steps, CFG 4 | 180 to 190 s |
| **Krea 2 Turbo**, 1024×1024, 8 steps | 89 to 101 s |
| the same with four LoRAs at once | 110 to 121 s |
| Krea 2 Turbo, 896×1152, Hires. fix to 1344×1728 (8 + 4 steps) | 207 to 251 s, by how warm the phone is |

The cooler the phone, the faster. The first row is 33 to 35 s with a clip-on cooler and about 40 s without one (measured again with 1.6.492).

## 📱 What your phone needs

Android 12 or newer and a Snapdragon with a Hexagon NPU. Which models run on which chip is in the original's [table](https://abrahampaulj.github.io/nightmare-mobile/features/#what-your-phone-needs); the app shows it for your phone.

**This copy has been tried on a Xiaomi 15 only**, with Krea 2 Turbo and Anima. Background removal through the ComfyUI nodes works there too. Songs by ACE-Music V1 Flash work there as well. The ComfyUI nodes for video, ControlNet and editing have run in tests on a computer, not on a phone yet.

## 🚀 Installing

1. Download the APK from [Releases](https://github.com/oldthiefofwf-sys/dayhare/releases/latest) and open it on the phone. It installs beside Nightmare Mobile and does not touch it.
2. On the Models page pick a model and download it, or import a file of yours with **+**. The first time, the NPU runtime for your chip (36 to 38 MB) and the engine (23 MB) come along, once.
3. Back on Create, write a prompt and tap **Generate**.

<details>
<summary>Sharing models with Nightmare Mobile</summary>

In **Settings → Models** choose the folder `Download/Nightmare` in both apps, then close this one and open it again: it fetches the engine by itself (a call from a computer alone does not).

Do not render in both apps at the same time: there is not enough memory for two models.
</details>

## 🔌 Calling it from a computer

Turn it on in **Settings → Advanced → API**, which shows the address and the token. For a ComfyUI client the address is

```
http://<phone>:8821/t/<token>/comfy
```

Anyone who has the token can use the phone's models, so keep it to yourself; the API answers on the local network only.

| Looking for | It is in |
|---|---|
| instructions to hand to an AI agent (Chinese) | [docs/给agent的调用说明.md](docs/给agent的调用说明.md) |
| the list of nodes (Chinese) | [docs/支持的ComfyUI节点.md](docs/支持的ComfyUI节点.md) |
| workflows ready to send | [examples/comfyui](examples/comfyui) |
| the whole API | [guide/pages/reference/api.md](guide/pages/reference/api.md) |

## 🔧 Building it

[docs/BUILDING.md](docs/BUILDING.md). The short way takes the native libraries out of the original's published APK, so that no C++ toolchain is needed. A build of your own is signed with your own key and cannot be installed over the APK from Releases.

`guide/` is the original's user guide: its pages about models and engines hold here too, those about the screens do not. The workflows in `.github/` build and test the engines; in this copy they start by hand only.

## 💛 Credits

- **[Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile)** by AbrahamPaulJ: the app this one is made from. If you want to support the work underneath, [support its author](https://buymeacoffee.com/abrahampaulj).
- **[Local Dream](https://github.com/xororz/local-dream)** by xororz: the inference server, the NPU pipelines and the engine wrapper.
- [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) by leejet with [happyyzy's Hexagon work](https://github.com/happyyzy/stable-diffusion.cpp), [ggml](https://github.com/ggml-org/ggml), and everyone else named in [NOTICE](NOTICE). The licence texts are in [licenses](licenses/THIRD_PARTY.txt) and in the app under About.
- The ComfyUI nodes and API were written for this app from how ComfyUI behaves; it holds no code of ComfyUI, and is not connected with Comfy Org.
