# 支持的 ComfyUI 节点

一共 159 个，都是 ComfyUI 自带的常用节点，名字和输入跟 ComfyUI 一样（对照的是 ComfyUI 0.50.0）。手机上 `GET /comfy/object_info` 返回的就是这份清单，另外还带着手机上装了的模型和 LoRA。

不在清单里的节点会在开始画之前被拒绝，并说明是哪个节点、换成什么。

## 加载

| 节点 | 说明 |
|---|---|
| `CheckpointLoaderSimple` | 手机上每个模型都能用它加载，包括 Z-Image、FLUX、Qwen 这些 |
| `UNETLoader` | 只加载主模型。`weight_dtype` 没有作用，按文件本来的精度跑 |
| `CLIPLoader`、`DualCLIPLoader` | 单独的文本编码器，真的会换上。`DualCLIPLoader` 给 FLUX.1 用 |
| `VAELoader` | 单独的 VAE，真的会换上 |
| `LoraLoader`、`LoraLoaderModelOnly` | 一个 LoRA 只有一个强度，用 `strength_model` |
| `ControlNetLoader`、`SetUnionControlNetType` | SD 1.5 Swap 和 SDXL Swap 模型用 canny、depth、openpose；Anima 2B（Turbo 1.1、Turbo 1.2b）用 depth、openpose（同一个文件），Anima 2.9B 不能用 |
| `UpscaleModelLoader` | 放大模型 |

## 提示词和条件

| 节点 | 说明 |
|---|---|
| `CLIPTextEncode` | 里面写 `<lora:名字:0.8>` 也有效 |
| `CLIPTextEncodeSDXL`、`CLIPTextEncodeFlux` | 两个编码器用同一段提示词 |
| `ConditioningZeroOut`、`ConditioningConcat` | 空提示词；两段拼成一段 |
| `CLIPSetLastLayer` | 收下，但没有作用：手机上的 CLIP 固定读某一层 |
| `FluxGuidance` | 收下，但引擎把 FLUX.1 的引导固定在 3.5 |
| `ReferenceLatent`、`ReferenceMultiLatent` | 参考图，改图用，最多 4 张 |
| `FluxKontextImageScale`、`FluxKontextMultiReferenceLatentMethod` | 前者缩放参考图；后者没有作用 |
| `InpaintModelConditioning` | 局部重绘，能重绘的模型都能用 |
| `ControlNetApply`、`ControlNetApplyAdvanced` | 一次一个，强度 0 到 2。Anima 上 `end_percent` 有效（作者建议 0.5），`start_percent` 无效；别的模型每一步都生效 |
| `TextEncodeQwenImageEdit`、`TextEncodeQwenImageEditPlus`、`TextEncodeQwenImage21` | Qwen 的提示词加参考图 |
| `TextEncodeFibo2`、`MiniMaxH3ImageConditioning` | Fibo 2、MiniMax H3 Image 自己的提示词节点 |

## 采样

| 节点 | 说明 |
|---|---|
| `KSampler` | 一个就是一次生图。最多 60 步、一批 4 张 |
| `KSamplerAdvanced` | 能画完整的一次，或者从某一步开始重画一张图。前后两段接力的写法会被拒绝，只有 Wan 2.2 14B 的高噪、低噪两段可以 |
| `SamplerCustom`、`SamplerCustomAdvanced` | 高级采样 |
| `CFGGuider`、`BasicGuider`、`RandomNoise`、`KSamplerSelect` | 配合高级采样 |
| `SamplerEulerAncestral`、`SamplerDPMPP_2M_SDE`、`SamplerDPMPP_SDE`、`SamplerLCM`、`SamplerER_SDE` | 选采样器 |
| `BasicScheduler`、`Flux2Scheduler`、`Ideogram4Scheduler`、`SDTurboScheduler`、`KarrasScheduler`、`ExponentialScheduler`、`BetaSamplingScheduler`、`AlignYourStepsScheduler` | 步数和调度。模型没有的调度会用它自己的，并在 `notes` 里说明 |
| `ManualSigmas`、`SplitSigmas`、`SplitSigmasDenoise` | 手写的数值只用它的个数当步数；拆分只能用后半段 |
| `ModelSamplingAuraFlow`、`ModelSamplingSD3`、`ModelSamplingFlux` | 调 shift，会重新加载模型 |
| `ModelSamplingDiscrete`、`DifferentialDiffusion` | 收下；说明见手机的节点清单 |
| `RescaleCFG`、`CFGNorm`、`CFGZeroStar` | cfg 是 1.0 时放行（本来就没作用），大于 1.0 时拒绝 |
| `ModelAttentionBackend`、`TorchCompileModel`、`QwenImage21Cache`、`EasyCache`、`FluxKVCache` | 电脑上的加速设置，收下，没有作用 |

**采样器：** SD 类模型有 `euler`、`euler_ancestral`、`dpmpp_2m`、`dpmpp_2m_sde`、`dpmpp_3m_sde`、`dpmpp_sde`、`lcm`、`ddim`；DiT 类模型有 `euler`、`euler_ancestral`、`heun`、`dpmpp_2m`、`dpmpp_2m_sde`、`lcm`、`ipndm`、`res_multistep`、`er_sde`、`ddim`。各个模型略有不同，写了没有的会被拒绝，并给出相近的一个。图片模型没有 `uni_pc`。

**调度器：** `simple`、`sgm_uniform`、`karras`、`exponential`、`beta`、`normal`、`linear_quadratic`、`ddim_uniform`，另外 DiT 类模型还有 `beta57`、`bong_tangent`。

## 潜空间

| 节点 | 说明 |
|---|---|
| `EmptyLatentImage`、`EmptySD3LatentImage`、`EmptyFlux2LatentImage` | 尺寸取模型支持的最近一档，不一样时 `notes` 会说 |
| `VAEEncode`、`VAEEncodeTiled`、`VAEEncodeForInpaint` | 图片进来；分块由手机自己决定 |
| `VAEDecode`、`VAEDecodeTiled` | 图片出去 |
| `SetLatentNoiseMask` | 局部重绘 |
| `LatentUpscale`、`LatentUpscaleBy` | 在图片上放大，两遍采样用 |
| `RepeatLatentBatch` | 一批几张 |

## 图片

| 节点 | 说明 |
|---|---|
| `LoadImage`、`LoadImageOutput`、`LoadImageMask` | 先上传再用；透明的地方就是遮罩 |
| `SaveImage`、`SaveImageAdvanced`、`PreviewImage`、`SaveImageWebsocket`、`ImageCompare` | 输出。`SaveImageAdvanced` 只存 8 位 PNG |
| `ImageScale`、`ImageScaleBy`、`ImageScaleToTotalPixels`、`ImageScaleToMaxDimension`、`ResizeAndPadImage`、`ResizeImageMaskNode` | 缩放 |
| `ImageUpscaleWithModel` | 用模型放大，结果最长边 4096 |
| `ImageCrop`、`ImagePadForOutpaint`、`ImageStitch`、`ImageFlip`、`ImageRotate` | 裁剪、扩图、拼接、翻转、旋转 |
| `ImageBlur`、`ImageSharpen`、`ImageBlend`、`ImageInvert`、`Canny` | 滤镜和线稿 |
| `ImageCompositeMasked`、`JoinImageWithAlpha`、`SplitImageWithAlpha` | 合成、透明通道 |
| `EmptyImage`、`GetImageSize`、`ImageBatch`、`BatchImagesNode`、`ImageFromBatch` | 空白图、取尺寸、成批 |

## 去背景

| 节点 | 说明 |
|---|---|
| `LoadBackgroundRemovalModel`、`RemoveBackground` | 要先装 BiRefNet（快，什么手机都行）或 RMBG 3.0（更细，约一分钟）。得到的遮罩里白色是主体，接 `InvertMask` 和 `JoinImageWithAlpha` 就是抠好的图 |

## 视频

要先装对应的视频模型，而且只能用它自己配套的 CLIP 和 VAE。

| 节点 | 说明 |
|---|---|
| `EmptyHunyuanLatentVideo` | 空的片段，Wan 2.2 5B、Wan 2.1 文生视频用 |
| `Wan22ImageToVideoLatent` | Wan 2.2 5B：文生视频；接上 `start_image` 就是图生视频 |
| `WanImageToVideo` | Wan 2.2 14B：图生视频 |
| `Wan22FunControlToVideo` | 动作迁移：`ref_image` 里的人照着 `control_video` 动。视频直接给，姿势由手机自己找 |
| `MiniMaxH3ImageToVideo` | MiniMax H3：带声音的视频，从文字或第一帧开始 |
| `MiniMaxH3ReferenceToVideo` | MiniMax H3 Reference：图上的东西放进新场景，只收一张图 |
| `LoadVideo`、`GetVideoComponents` | 先用 `/upload/image` 上传。不能单独取出某一帧 |
| `CreateVideo`、`SaveVideo` | 存成 MP4（H.264） |

## 声音

| 节点 | 说明 |
|---|---|
| `TextEncodeAceStepAudio1.5`、`EmptyAceStep1.5LatentAudio` | ACE-Step 1.5 写歌：风格、歌词、速度、调；长度 5 到 180 秒 |
| `TextEncodeAceMusicFlash`、`EmptyAceMusicFlashLatentAudio` | ACE-Music V1 Flash 写歌：风格描述、歌词；长度 5 到 180 秒。速度和调写进风格描述里。模型用 `CheckpointLoaderSimple` 加载，`KSampler` 选 `ab3` 或 `euler` |
| `AceMusicFlashGenerateABC` | 让 ACE-Music V1 Flash 先写谱再唱。只能接到上面那个节点，乐谱的文字看不到，自己写的 ABC 谱也接不进去 |
| `SampleAceMusicFlash` | ACE-Music V1 Flash 的旧采样器，新流程用 `KSampler` |
| `VAEDecodeAudio`、`VAEDecodeAudioTiled` | 歌，或者 MiniMax H3 视频自带的声音 |
| `SaveAudioAdvanced`、`SaveAudio`、`SaveAudioMP3`、`SaveAudioOpus`、`PreviewAudio` | 输出，选 flac、mp3、opus 就存成那一种，音质也照选的来（mp3 的 `V0` 在这里是固定 256 kbps）。`PreviewAudio` 和 ComfyUI 一样存成临时的 flac |

歌是从引擎出来的原始声音直接转成这些格式的。同一首歌过后再存一次，原始声音可能已经清掉（只留最新 3 首），那就从应用里的 AAC 转，任务的 `warnings` 里会说明。

## 遮罩

`ImageToMask`、`MaskToImage`、`InvertMask`、`GrowMask`、`FeatherMask`、`SolidMask`、`CropMask`、`MaskComposite`、`ThresholdMask`、`MaskPreview`

## 文字、数字、开关

`PrimitiveInt`、`PrimitiveFloat`、`PrimitiveBoolean`、`PrimitiveString`、`PrimitiveStringMultiline`、`SeedNode`、`StringConcatenate`、`StringReplace`、`ComfyNumberConvert`、`ResolutionSelector`、`ComfySwitchNode`、`InvertBooleanNode`、`PreviewAny`

## 不支持的

- 第三方节点（要跑 Python）。
- 上面没写的视频和声音模型、给视频另配声音、3D。
- 改模型内部的节点（注意力补丁、FreeU、PAG、模型融合等）。
- 分区域提示词、两段提示词分时间生效、IP-Adapter、CLIP Vision。
- 两个采样器接力画同一张图（SDXL 的 base 加 refiner 就是这种；Wan 2.2 14B 除外）。
- 用语言模型写提示词的节点：让 agent 自己写好就行。
