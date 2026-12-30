<p align="center">
  <img src="docs/images/banner-zh.webp" width="100%" alt="Dayhare：口袋里的二次元画室。白发兔耳娘在向日葵田里挥手，身后是大大的太阳">
</p>

<p align="center">
  <a href="https://github.com/oldthiefofwf-sys/dayhare/releases/latest"><img src="https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD%E5%AE%89%E8%A3%85%E5%8C%85-APK-FFCB3D?style=for-the-badge&labelColor=17304F&logo=android&logoColor=white" alt="下载安装包"></a>
  <img src="https://img.shields.io/badge/%E5%AE%89%E5%8D%93-12%2B-3E9BE6?style=for-the-badge&labelColor=17304F" alt="安卓 12 以上">
  <img src="https://img.shields.io/badge/%E9%AA%81%E9%BE%99-NPU-3E9BE6?style=for-the-badge&labelColor=17304F" alt="骁龙 NPU">
  <a href="docs/支持的ComfyUI节点.md"><img src="https://img.shields.io/badge/ComfyUI_%E8%8A%82%E7%82%B9-159-3E9BE6?style=for-the-badge&labelColor=17304F" alt="159 个 ComfyUI 节点"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF%E8%AF%81-CC_BY--NC_4.0-3E9BE6?style=for-the-badge&labelColor=17304F" alt="许可证 CC BY-NC 4.0"></a>
</p>

<p align="center"><b>简体中文</b> · <a href="README.md">English</a></p>

<p align="center">
  在安卓手机上本地画二次元：不用电脑，不用注册，模型下载好以后断网也能画。<br>
  用法和 ComfyUI 一样，也能让电脑上的程序把手机当成一台 ComfyUI 来调用。
</p>

> [!IMPORTANT]
> **这是 AbrahamPaulJ 的 [Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile) 的修改版，不是官方版本，也不是原作者做的。**
> 引擎、模型的手机版和大部分代码都来自那个项目，以及它所依靠的项目。这个版本的问题请不要反馈给原作者。
> 改了什么写在 [NOTICE](NOTICE) 里。许可证和原作一样是 [CC BY-NC 4.0](LICENSE)：可以自由使用和修改，要注明出处，不能商用。

## 🐇 看着它从噪点里长出来

| 创作 | 对话 | LoRA |
|:---:|:---:|:---:|
| <img src="docs/images/drawing.webp" width="270" alt="真机录屏：坐在月亮上的兔耳娘从噪点里一步步变清楚"> | <img src="docs/images/phone-chat-zh.webp" width="270" alt="对话页：说一句话，大模型搭好流程并画出来"> | <img src="docs/images/phone-loras-zh.webp" width="270" alt="模型页的 LoRA：在线搜索、导入文件、下载进度"> |
| 填提示词，点生成。<br>就是 WebUI 的文生图 | 接上你自己的大模型，<br>说一句话就搭好流程 | 在线搜索、下载、导入，<br>几个叠在一起用也行 |

<p align="center"><sub>左边是小米 15 的真实录屏，加速播放，原速 34 秒；右边两张是示例界面。</sub></p>

## 🎨 都是手机画的

<p align="center">
  <img src="docs/images/gallery.webp" width="100%" alt="八张手机画的二次元图：月亮上的兔耳娘、夏日祭的浴衣少女、望着浮空岛的旅人、雪夜的热可可、海边列车上看书的女孩、夜晚的面包店、山丘上的风车、雨中打伞的兔耳娘">
</p>
<p align="center"><sub>模型：MiaoMiao Harem 的 Anime Coloring 2.0（Anima 2.9B）加加速 LoRA。<br>人物图都是 896×1152、8 步，小米 15 上每张 33 到 35 秒。</sub></p>

<details>
<summary>写实的也能画（Krea 2 Turbo）</summary>
<p align="center"><img src="docs/images/made-on-the-phone.jpg" alt="手机上画的三张图：雪地里的红狐狸、动漫风格的夜晚面包店、清晨的山中湖面"></p>
</details>

## 🧩 ComfyUI 的节点，搬到手机上

<p align="center">
  <img src="docs/images/nodes-zh.webp" width="100%" alt="手机上的 ComfyUI 流程：UNet、CLIP、VAE 分开加载，接 K采样器、VAE解码、保存图像">
</p>

- **159 个节点**，名字、端口、默认值都照 ComfyUI：UNet、CLIP、VAE 分开加载，还有 K采样器、LoRA、ControlNet、局部重绘、放大、视频和声音。
- **直接打开 ComfyUI 的工作流**：保存的 `.json` 文件和带工作流的图片都行。手机上没有的节点标成红色，并写明是哪个。
- **当成一台 ComfyUI 来调用**：`/prompt`、`/ws`、`/history`、`/view`、`/upload/image`、`/object_info` 都有，A1111 的 `/sdapi/v1/txt2img` 也能用。
- **照着照片的构图画**：ControlNet 在 Anima 2B 上也能用（深度、姿势；Anima 2.9B 不行），SD 1.5 和 SDXL 的 Swap 模型还多一种边缘。
- **立即完成**：看着差不多了就点，这一步画完直接出图。Krea 2、Anima 这类模型能用。
- **长时间生图不会丢**：通过接口开始的每一张都查得到进度和结果，断线或应用被关掉以后也找得到。
- **自己的模型直接导入**：`.safetensors` 和 GGUF 都行。int8、int8 ConvRot、fp8、mxfp8 和 16 位的 Anima 会在手机上转成 Q8_0，INT4 ConvRot 的转成 Q4_0。

## ⚡ 有多快

小米 15（骁龙 8 Elite，16 GB）上量的：

| 模型和设置 | 时间 |
|---|---|
| **Anime Coloring 2.0** 加加速 LoRA，896×1152，8 步 | **33 到 35 秒** |
| 同上，二次采样到 1344×1728（8 + 9 步） | 147 秒 |
| Anime Coloring 2.0，1024×1024，28 步，CFG 4 | 180 到 190 秒 |
| **Krea 2 Turbo**，1024×1024，8 步 | 89 到 101 秒 |
| 同上，一起用四个 LoRA | 110 到 121 秒 |
| Krea 2 Turbo，896×1152，Hires. fix 到 1344×1728（8 + 4 步） | 207 到 251 秒，看手机热不热 |

手机越凉越快。第一行装着外置散热器是 33 到 35 秒，不装散热器约 40 秒（1.6.492 重新量过）。

## 📱 手机要求

安卓 12 以上，带 Hexagon NPU 的骁龙芯片。哪种芯片能跑哪些模型，看原版的[表格](https://abrahampaulj.github.io/nightmare-mobile/features/#what-your-phone-needs)，应用里也会按你的手机显示。

**这个版本只在小米 15 上试过**，用的是 Krea 2 Turbo 和 Anima。用 ComfyUI 节点去背景、用 ACE-Music V1 Flash 写歌也在手机上试过。视频、ControlNet 和改图的 ComfyUI 节点只在电脑上测过，还没有在手机上真跑过。

## 🚀 安装

1. 从 [Releases](https://github.com/oldthiefofwf-sys/dayhare/releases/latest) 下载安装包，在手机上打开。它和 Nightmare Mobile 并排安装，互不影响。
2. 在“模型”页挑一个下载，或者点 **+** 导入自己的文件。第一次还会下载 NPU 运行库（36 到 38 MB）和引擎（23 MB），只下一次。
3. 回到“创作”页，写提示词，点 **生成**。

<details>
<summary>想和 Nightmare Mobile 共用模型</summary>

在两边的 **设置 → 模型** 里都选 `Download/Nightmare` 文件夹。选好后把应用划掉重开一次，它会自己下载引擎（只从电脑上调用时不会下载）。

不要同时用两个应用生图，内存放不下两个模型。
</details>

## 🔌 从电脑上调用

在 **设置 → 高级 → API** 里打开，那里会显示地址和令牌。ComfyUI 客户端填这个地址：

```
http://<手机地址>:8821/t/<令牌>/comfy
```

拿到令牌的人都能用你手机上的模型，不要发给别人；接口只在局域网里应答。

| 想看什么 | 在哪里 |
|---|---|
| 让 AI agent 来调用 | [给 agent 的调用说明](docs/给agent的调用说明.md) |
| 有哪些节点 | [支持的 ComfyUI 节点](docs/支持的ComfyUI节点.md) |
| 可以直接发的工作流 | [examples/comfyui](examples/comfyui) |
| 完整接口（英文） | [guide/pages/reference/api.md](guide/pages/reference/api.md) |

## 🔧 自己编译

看 [docs/BUILDING.md](docs/BUILDING.md)（英文）。最省事的办法是从原版发布的安装包里取现成的原生库，不用装 C++ 工具链。自己编的安装包用的是你自己的签名，不能直接覆盖 Releases 里的那个。

`guide/` 是原版的使用指南：讲模型和引擎的部分在这里也适用，讲界面的不适用。`.github/` 里的任务用来编译和测试引擎，在这个版本里只能手动启动。

## 💛 致谢

- **[Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile)**，作者 AbrahamPaulJ：这个应用就是在它的基础上改的。想支持背后的工作，可以[支持原作者](https://afdian.com/a/abrahampj)。
- **[Local Dream](https://github.com/xororz/local-dream)**，作者 xororz：推理服务、NPU 流程和引擎外壳。
- leejet 的 [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) 和 [happyyzy 的 Hexagon 改进](https://github.com/happyyzy/stable-diffusion.cpp)、[ggml](https://github.com/ggml-org/ggml)，以及 [NOTICE](NOTICE) 里写到的所有人。许可证原文在 [licenses](licenses/THIRD_PARTY.txt) 里，应用的“关于”里也能看。
- ComfyUI 的节点和接口是对照它的行为自己写的，没有用 ComfyUI 的代码，和 Comfy Org 没有关系。
