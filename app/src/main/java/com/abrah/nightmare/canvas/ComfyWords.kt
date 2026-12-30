package com.abrah.nightmare.canvas

import android.content.Context
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeName
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfySample
import com.abrah.nightmare.api.comfy.ComfyCanvasNode

/**
 * ⭐⭐ ComfyUI's nodes in Chinese, as a person who runs ComfyUI in Chinese knows them (the user, 2026-12-27). Every other language
 * keeps ComfyUI's English.
 *
 * ⚠ Drawn, never stored: ids, class names, input names, saved flows, `/object_info` and `/prompt` stay ComfyUI's own.
 * ⚠ Written for this app. ComfyUI's and its frontend's translation files are GPL-3.0: nothing may be copied from them.
 */
object ComfyWords {
    fun speaks(context: Context): Boolean = context.resources.configuration.locales[0].language == "zh"

    /** ⭐ What a node type is called: on the canvas, in the add-node list, in its panel. */
    fun title(context: Context, type: NodeType): String =
        (type as? ComfyCanvasNode)?.def?.cls?.takeIf { speaks(context) }?.let { TITLES[it] } ?: type.paletteName

    /** ⭐ A setting or a port. [name] as ComfyUI writes it; `images.image0` is called by its last part. */
    fun word(context: Context, name: String): String = name.substringAfterLast('.').let { if (speaks(context)) chinese(it) ?: it else it }

    internal fun chinese(name: String): String? {
        WORDS[name]?.let { return it }
        // ⭐ `image2`, `reference_image_3`, and the second of two outputs with one name (`IMAGE 2`).
        val n = Regex("""^(.*?[A-Za-z])[_ ]?(\d+)$""").matchEntire(name) ?: return null
        return WORDS[n.groupValues[1]]?.let { it + (if (it.last().code < 128) " " else "") + n.groupValues[2] }
    }

    /** ⭐ A part of ComfyUI's add-node menu, `model/loaders`. */
    fun menu(context: Context, path: String): String =
        path.split('/').joinToString(" › ") { if (speaks(context)) MENU[it] ?: it else it }

    /** ⭐ A node's name as drawn, or null where it is not this object's to say. ⚠ A name the person typed stays theirs. */
    fun nameOf(context: Context, node: Node, type: NodeType?): NodeName? {
        val t = type as? ComfyCanvasNode ?: return null
        if (!speaks(context)) return null
        val word = TITLES[t.def.cls] ?: return null
        val made = t.defaultId
        if (node.id == made) return NodeName(word, null)
        if (node.id.startsWith(made)) node.id.drop(made.length).trimStart('_', ' ').toIntOrNull()?.let { return NodeName("$word $it", null) }
        // ⭐ The ready-made flows' two prompts.
        if (t.def.cls == "CLIPTextEncode") when (node.id) {
            "Positive" -> return NodeName("$word 正面", null)
            "Positive 2" -> return NodeName("$word 正面 2", null)
            "Negative" -> return NodeName("$word 负面", null)
        }
        if (t.def.cls == "PrimitiveStringMultiline" && node.id == "Prompt") return NodeName("提示词", null)
        return NodeName(node.id, word)
    }

    /** "Turn Boolean 2 off and it runs without them", by the name [n] has on the canvas. */
    fun wayAround(context: Context, n: Node, on: Boolean): String = context.getString(
        if (on) com.abrah.nightmare.R.string.comfy_switch_on else com.abrah.nightmare.R.string.comfy_switch_off,
        nameOf(context, n, ComfyCanvas.of(n.type))?.primary ?: n.id,
    )

    internal val TITLES: Map<String, String> = mapOf(
        "CheckpointLoaderSimple" to "Checkpoint加载器", "UNETLoader" to "UNet加载器", "CLIPLoader" to "加载CLIP", "DualCLIPLoader" to "加载双CLIP",
        "VAELoader" to "加载VAE", "LoraLoader" to "加载LoRA（模型和CLIP）", "LoraLoaderModelOnly" to "加载LoRA", "ControlNetLoader" to "加载ControlNet",
        "SetUnionControlNetType" to "设置Union ControlNet类型", "UpscaleModelLoader" to "加载放大模型",
        "LoadBackgroundRemovalModel" to "加载去背景模型", "RemoveBackground" to "去除背景",
        "CLIPTextEncode" to "CLIP文本编码", "CLIPTextEncodeSDXL" to "CLIP文本编码（SDXL）", "CLIPTextEncodeFlux" to "CLIP文本编码（Flux）",
        "ConditioningZeroOut" to "条件清零", "ConditioningConcat" to "条件拼接", "FluxGuidance" to "Flux引导", "ReferenceLatent" to "参考Latent",
        "ReferenceMultiLatent" to "多张参考Latent", "FluxKontextMultiReferenceLatentMethod" to "多参考图方式",
        "TextEncodeQwenImageEdit" to "文本编码（Qwen图像编辑）", "TextEncodeQwenImageEditPlus" to "文本编码（Qwen图像编辑Plus）",
        "TextEncodeQwenImage21" to "文本编码（Qwen Image 2.1）", "TextEncodeFibo2" to "文本编码（Fibo 2）", "MiniMaxH3ImageConditioning" to "MiniMax H3图像条件",
        "InpaintModelConditioning" to "局部重绘条件", "ControlNetApply" to "应用ControlNet（旧版）", "ControlNetApplyAdvanced" to "应用ControlNet",
        "ModelSamplingAuraFlow" to "模型采样（AuraFlow）", "ModelSamplingSD3" to "模型采样（SD3）", "ModelSamplingFlux" to "模型采样（Flux）",
        "ModelSamplingDiscrete" to "模型采样（离散）", "DifferentialDiffusion" to "差异扩散", "CLIPSetLastLayer" to "CLIP停止层",
        "CFGNorm" to "CFG归一化", "CFGZeroStar" to "CFG Zero Star", "RescaleCFG" to "缩放CFG", "ModelAttentionBackend" to "模型注意力后端",
        "TorchCompileModel" to "Torch编译模型", "QwenImage21Cache" to "Qwen Image 2.1缓存", "EasyCache" to "EasyCache", "FluxKVCache" to "Flux KV缓存",
        "KSampler" to "K采样器", "KSamplerAdvanced" to "K采样器（高级）", "KSamplerSelect" to "选择K采样器", "RandomNoise" to "随机噪声",
        "DisableNoise" to "禁用噪声", "BasicScheduler" to "基础调度器", "Flux2Scheduler" to "Flux2调度器", "SDTurboScheduler" to "SD Turbo调度器",
        "KarrasScheduler" to "Karras调度器", "ExponentialScheduler" to "指数调度器", "BetaSamplingScheduler" to "Beta调度器",
        "AlignYourStepsScheduler" to "AlignYourSteps调度器", "Ideogram4Scheduler" to "Ideogram 4调度器", "ManualSigmas" to "手动Sigmas",
        "SplitSigmas" to "拆分Sigmas", "SplitSigmasDenoise" to "按降噪拆分Sigmas", "CFGGuider" to "CFG引导器", "BasicGuider" to "基础引导器",
        "SamplerEulerAncestral" to "采样器（Euler祖先）", "SamplerDPMPP_2M_SDE" to "采样器（DPM++ 2M SDE）", "SamplerDPMPP_SDE" to "采样器（DPM++ SDE）",
        "SamplerLCM" to "采样器（LCM）", "SamplerER_SDE" to "采样器（ER SDE）",
        "SamplerCustom" to "自定义采样器", "SamplerCustomAdvanced" to "自定义采样器（高级）",
        "EmptyLatentImage" to "空Latent图像", "EmptySD3LatentImage" to "空Latent图像（SD3）", "EmptyFlux2LatentImage" to "空Latent图像（Flux2）",
        "VAEEncode" to "VAE编码", "VAEEncodeTiled" to "VAE编码（分块）", "VAEDecode" to "VAE解码", "VAEDecodeTiled" to "VAE解码（分块）",
        "VAEEncodeForInpaint" to "VAE编码（局部重绘）", "SetLatentNoiseMask" to "设置Latent噪声遮罩", "LatentUpscale" to "放大Latent",
        "LatentUpscaleBy" to "按倍数放大Latent", "RepeatLatentBatch" to "重复Latent批次",
        "LoadImage" to "加载图像", "LoadImageOutput" to "加载图像（来自输出）", "LoadImageMask" to "加载图像（作为遮罩）", "SaveImage" to "保存图像",
        "PreviewImage" to "预览图像", "SaveImageAdvanced" to "保存图像（高级）", "ImageScale" to "缩放图像", "ImageScaleBy" to "按倍数缩放图像",
        "ImageScaleToTotalPixels" to "缩放图像到总像素", "ImageScaleToMaxDimension" to "缩放图像到最大边", "FluxKontextImageScale" to "缩放图像（Flux Kontext）",
        "ImageUpscaleWithModel" to "用模型放大图像", "ImagePadForOutpaint" to "外扩图像", "ImageInvert" to "反转图像颜色", "ImageCrop" to "裁剪图像",
        "EmptyImage" to "空图像", "ImageCompositeMasked" to "按遮罩合成图像", "GetImageSize" to "获取图像尺寸", "Canny" to "Canny边缘检测",
        "ImageBatch" to "图像组批（旧版）", "BatchImagesNode" to "图像组批", "ImageFromBatch" to "从批次取图像", "ImageStitch" to "拼接图像",
        "ImageFlip" to "翻转图像", "ImageRotate" to "旋转图像", "ImageBlur" to "模糊图像或遮罩", "ImageSharpen" to "锐化图像", "ImageBlend" to "混合图像",
        "ResizeAndPadImage" to "缩放并填充图像", "ResizeImageMaskNode" to "缩放图像或遮罩", "ImageCompare" to "对比图像",
        "ImageToMask" to "图像转遮罩", "MaskToImage" to "遮罩转图像", "InvertMask" to "反转遮罩", "GrowMask" to "扩展遮罩", "FeatherMask" to "羽化遮罩",
        "SolidMask" to "纯色遮罩", "CropMask" to "裁剪遮罩", "MaskComposite" to "合成遮罩", "ThresholdMask" to "遮罩阈值",
        "JoinImageWithAlpha" to "合并图像和透明通道", "SplitImageWithAlpha" to "拆出透明通道", "MaskPreview" to "预览遮罩",
        "StringConcatenate" to "连接文本", "StringReplace" to "替换文本", "InvertBooleanNode" to "布尔取反", "ComfyNumberConvert" to "数字转换",
        "ComfySwitchNode" to "条件切换", "ResolutionSelector" to "选择分辨率", "PreviewAny" to "预览为文本",
        "PrimitiveInt" to "整数", "PrimitiveFloat" to "浮点数", "PrimitiveString" to "文本", "PrimitiveStringMultiline" to "文本（多行）",
        "PrimitiveBoolean" to "布尔值",
        // Clips and songs.
        "EmptyHunyuanLatentVideo" to "空Latent视频（Hunyuan/Wan）", "Wan22ImageToVideoLatent" to "Wan 2.2图生视频Latent", "WanImageToVideo" to "Wan图生视频",
        "Wan22FunControlToVideo" to "Wan 2.2 Fun Control视频", "MiniMaxH3ImageToVideo" to "MiniMax H3图生视频", "MiniMaxH3ReferenceToVideo" to "MiniMax H3参考图生视频",
        "EmptyAceStep1.5LatentAudio" to "空Latent音频（ACE-Step 1.5）", "TextEncodeAceStepAudio1.5" to "歌曲文本编码（ACE-Step 1.5）",
        "TextEncodeAceMusicFlash" to "歌曲生成（ACE Music Flash）", "AceMusicFlashGenerateABC" to "生成ABC乐谱（ACE Music Flash）",
        "EmptyAceMusicFlashLatentAudio" to "空Latent音频（ACE Music Flash）", "SampleAceMusicFlash" to "采样器（ACE Music Flash，旧版）", "SeedNode" to "种子",
        "VAEDecodeAudio" to "VAE解码音频", "VAEDecodeAudioTiled" to "VAE解码音频（分块）", "LoadVideo" to "加载视频", "GetVideoComponents" to "获取视频内容",
        "CreateVideo" to "创建视频", "SaveVideo" to "保存视频", "SaveAudioAdvanced" to "保存音频", "SaveAudioMP3" to "保存音频（MP3，旧版）", "SaveAudioOpus" to "保存音频（Opus，旧版）",
        "SaveAudio" to "保存音频（FLAC，旧版）", "PreviewAudio" to "预览音频",
    )

    /** ⚠ `cfg`, `clip`, `vae`, `eta` and their like are the same word in Chinese: left out on purpose ([SAME]). */
    internal val WORDS: Map<String, String> = mapOf(
        // What wires carry, as outputs are named.
        "MODEL" to "模型", "CONDITIONING" to "条件", "LATENT" to "Latent", "IMAGE" to "图像", "MASK" to "遮罩", "SAMPLER" to "采样器", "SIGMAS" to "Sigmas",
        "GUIDER" to "引导器", "NOISE" to "噪声", "CONTROL_NET" to "ControlNet", "UPSCALE_MODEL" to "放大模型", "BACKGROUND_REMOVAL" to "去背景模型", "INT" to "整数", "FLOAT" to "浮点数",
        "STRING" to "文本", "BOOLEAN" to "布尔值",
        // Ports.
        "model" to "模型", "positive" to "正面条件", "negative" to "负面条件", "latent_image" to "Latent图像", "samples" to "Latent", "latent" to "Latent",
        "pixels" to "图像", "image" to "图像", "images" to "图片", "mask" to "遮罩", "conditioning" to "条件", "conditioning_to" to "条件（到）",
        "conditioning_from" to "条件（从）", "control_net" to "ControlNet", "upscale_model" to "放大模型", "noise" to "噪声", "guider" to "引导器",
        "sampler" to "采样器", "sigmas" to "Sigmas", "high_sigmas" to "高段Sigmas", "low_sigmas" to "低段Sigmas", "output" to "输出",
        "denoised_output" to "降噪输出", "empty_latent" to "空Latent", "alpha" to "透明通道", "source" to "来源", "destination" to "目标",
        "source_image" to "来源图像", "reference_image" to "参考图", "reference_images" to "参考图", "ref_image" to "参考图", "noise_mask" to "噪声遮罩",
        "input" to "输入", "on_true" to "为真时", "on_false" to "为假时", "resized" to "缩放后", "blurred" to "模糊后", "sharpened" to "锐化后",
        "bg_model" to "去背景模型", "bg_removal_model" to "去背景模型", "bg_removal_name" to "去背景模型文件",
        "image_a" to "图像A", "image_b" to "图像B", "original_image" to "原图",
        // Settings.
        "seed" to "种子", "noise_seed" to "噪声种子", ComfyCanvas.CONTROL to "生成后控制", "steps" to "步数", "sampler_name" to "采样器名称",
        "scheduler" to "调度器", "denoise" to "降噪", "ckpt_name" to "Checkpoint文件", "unet_name" to "UNet文件", "weight_dtype" to "数据类型",
        "clip_name" to "CLIP文件", "type" to "类型", "device" to "设备", "vae_name" to "VAE文件", "lora_name" to "LoRA文件", "strength_model" to "模型强度",
        "strength_clip" to "CLIP强度", "control_net_name" to "ControlNet文件", "model_name" to "模型文件", "model_type" to "模型类型", "width" to "宽度",
        "height" to "高度", "batch_size" to "批量大小", "text" to "文本", "text_g" to "文本G", "text_l" to "文本L", "prompt" to "提示词",
        "negative_prompt" to "负面提示词", "filename_prefix" to "文件名前缀", "tile_size" to "分块尺寸", "overlap" to "重叠", "temporal_size" to "时间尺寸",
        "temporal_overlap" to "时间重叠", "upscale_method" to "放大方法", "scale_method" to "缩放方法", "scale_by" to "缩放倍数", "crop" to "裁剪",
        "strength" to "强度", "start_percent" to "开始位置", "end_percent" to "结束位置", "guidance" to "引导", "add_noise" to "添加噪声",
        "start_at_step" to "开始步数", "end_at_step" to "结束步数", "return_with_leftover_noise" to "保留剩余噪声", "step" to "步",
        "amount" to "数量", "batch_index" to "批次序号", "length" to "长度", "megapixels" to "百万像素", "multiple" to "整除数", "multiple_of" to "整除数",
        "resolution_steps" to "尺寸步进", "resolution" to "分辨率", "aspect_ratio" to "宽高比", "targets" to "目标数", "target_width" to "目标宽度", "target_height" to "目标高度",
        "crop_w" to "裁剪X", "crop_h" to "裁剪Y", "left" to "左", "top" to "上", "right" to "右", "bottom" to "下", "feathering" to "羽化", "color" to "颜色",
        "channel" to "通道", "channels" to "通道数", "low_threshold" to "低阈值", "high_threshold" to "高阈值", "threshold" to "阈值", "expand" to "扩展",
        "tapered_corners" to "圆角", "grow_mask_by" to "遮罩扩展", "value" to "数值", "operation" to "运算", "blend_factor" to "混合系数",
        "blend_mode" to "混合模式", "blur_radius" to "模糊半径", "sharpen_radius" to "锐化半径", "sigma" to "Sigma", "rotation" to "旋转角度",
        "flip_method" to "翻转方式", "direction" to "方向", "match_image_size" to "匹配图像尺寸", "spacing_width" to "间隔宽度",
        "spacing_color" to "间隔颜色", "resize_source" to "缩放来源", "resize_type" to "缩放方式", "padding_color" to "填充颜色",
        "interpolation" to "插值", "longer_size" to "长边", "shorter_size" to "短边", "largest_size" to "最大边", "match" to "参照",
        "stop_at_clip_layer" to "停止层", "sampling" to "采样方式", "max_shift" to "最大偏移", "base_shift" to "基础偏移", "shift" to "偏移",
        "sigma_max" to "最大Sigma", "sigma_min" to "最小Sigma", "sharpness" to "锐度", "multiplier" to "倍数", "pre_cfg" to "在CFG之前",
        "attention" to "注意力", "backend" to "后端", "dtype" to "数据类型", "reuse_threshold" to "复用阈值", "verbose" to "详细日志",
        "reference_latents_method" to "参考方式", "string" to "文本", "string_a" to "文本A", "string_b" to "文本B", "delimiter" to "分隔符", "find" to "查找",
        "replace" to "替换为", "switch" to "开关", "boolean" to "布尔值", "format" to "格式", "bit_depth" to "位深", "quality" to "质量",
        "input_color_space" to "输入色彩空间", "solver_type" to "求解器类型", "noise_device" to "噪声设备", "max_stage" to "最大阶段", "order" to "阶数",
        "s_noise_end" to "s_noise终值", "noise_clip_std" to "噪声截断", "std" to "标准差", "enabled" to "启用",
        // Clips and songs.
        "VIDEO" to "视频", "AUDIO" to "音频", "video" to "视频", "audio" to "音频", "file" to "文件", "fps" to "帧率", "codec" to "编码格式", "color_space" to "色彩空间",
        "start_image" to "起始图像", "first_frame" to "第一帧", "last_frame" to "最后一帧", "ref_pad_image" to "填充参考图", "control_video" to "控制视频",
        "clip_vision_output" to "CLIP视觉输出", "ref_image_size" to "参考图尺寸", "audio_vae" to "音频VAE", "ref_video" to "参考视频", "ref_video_audio" to "参考视频的音频", "ref_audio" to "参考音频",
        "seconds" to "秒数", "tags" to "风格", "lyrics" to "歌词", "bpm" to "速度（BPM）", "duration" to "时长（秒）", "timesignature" to "拍号", "language" to "语言", "keyscale" to "调式",
        "generate_audio_codes" to "先规划旋律", "cfg_scale" to "规划CFG", "temperature" to "温度",
        "caption" to "风格描述", "use_abc" to "先写乐谱", "abc" to "ABC乐谱", "plan" to "歌曲规划", "plan_mode" to "规划方式", "max_abc_tokens" to "乐谱最大长度", "loop_depth" to "循环深度",
    ) + flashWords()

    /** ⭐ What ACE Music Flash's writers are sampled with: the five numbers of each of the three things they write. */
    private fun flashWords(): Map<String, String> = listOf("music" to "歌曲", "abc" to "乐谱", "plan" to "规划").flatMap { (w, zh) ->
        listOf("temperature" to "温度", "top_k" to "top_k", "top_p" to "top_p", "repetition_penalty" to "重复惩罚", "penalty_window" to "惩罚范围").map { (k, v) -> "${w}_$k" to "$zh$v" }
    }.toMap()

    /** ⚠ The same in Chinese. */
    internal val SAME: Set<String> = setOf(
        "CLIP", "VAE", "clip", "vae", "cfg", "clip_l", "t5xxl", "x", "y", "eta", "rho", "s_noise", "beta", "mu", "zsnr", "r", "alphas", "top_p", "top_k", "min_p",
    )

    /** ⭐ The lines of explanation under a node and its settings, by the English they are written in ([com.abrah.nightmare.api.comfy.ComfyNodes]). */
    fun note(context: Context, text: String): String = if (speaks(context)) NOTES[text] ?: text else text

    // ⚠ What a setting is called in here is what [WORDS] calls it.
    internal val NOTES: Map<String, String> = mapOf(
        "The same seed gives the same result." to
            "种子相同，结果就相同。",
        "1.0 on the distilled models (Z-Image Turbo, FLUX.2 Klein, Krea 2 Turbo…) and for a song, about 7 on SD 1.5 and 5 on SDXL." to
            "蒸馏模型（Z-Image Turbo、FLUX.2 Klein、Krea 2 Turbo 等）和做歌时用 1.0，SD 1.5 大约 7，SDXL 大约 5。",
        "1.0 makes a new picture. 0.4 to 0.8 keeps that much less of the one it starts from." to
            "1.0 是全新的图。0.4 到 0.8 会保留原图，数值越大保留得越少。",
        "Text encoders on the phone: a model's own (\"model id/file\") or a loose .gguf in the models folder's _text_encoders." to
            "手机上的文本编码器：模型自带的（“模型编号/文件名”），或模型文件夹里 _text_encoders 下单独的 .gguf。",
        "The models installed on the phone, with their own text encoder and VAE." to
            "手机上装好的模型，带着各自的文本编码器和 VAE。",
        "Lists every installed picture model, the DiT ones too (Z-Image, FLUX, Qwen…), and ACE-Music V1 Flash: its CLIP and VAE outputs are the model's own." to
            "列出手机上所有的生图模型（DiT 类的也在内）和 ACE-Music V1 Flash。输出的 CLIP 和 VAE 是模型自带的。",
        "weight_dtype does nothing: the phone runs the file in the precision it has." to
            "“数据类型”没有作用：文件是什么精度，手机就按什么精度跑。",
        "The text encoder really is swapped for the one named, when it is the same network in another file. type is not needed: the file says what it is." to
            "会真的换成选中的文本编码器，前提是和模型要的是同一种。“类型”不用管，文件里写明了是什么。",
        "Frames. A clip is as long as its model makes them: the nearest length is used, and said." to
            "帧数。每个模型能做的长度是固定的几种：会用最接近的那个，并告诉你。",
        "An empty clip for a video model that starts from a text: Wan 2.2 5B, Wan 2.1." to
            "给从文字开始的视频模型用的空视频：Wan 2.2 5B、Wan 2.1。",
        "Wan 2.2 5B: a clip from a text, or from start_image as its first frame." to
            "Wan 2.2 5B：从文字生成视频；接了起始图像，就从这张图开始。",
        "Wan 2.2 14B: a clip that starts from start_image." to
            "Wan 2.2 14B：从起始图像开始的视频。",
        "Wan 2.2 Fun Control: ref_image moves like control_video. Give it the video as it is: the phone finds the pose in it by itself." to
            "Wan 2.2 Fun Control：让参考图照着控制视频动。视频直接接进来就行，姿势由手机自己识别。",
        "Frames, 24 a second." to
            "帧数，每秒 24 帧。",
        "MiniMax H3: a clip with sound from a text, or from first_frame. The phone turns a plain prompt into the layout H3 reads." to
            "MiniMax H3：带声音的视频，从文字开始，或从第一帧开始。普通的提示词会由手机整理成 H3 要的格式。",
        "MiniMax H3 Reference: what is on a picture, in a new scene, with sound. One picture here, and no reference videos or sounds." to
            "MiniMax H3 Reference：把图片里的主体放进新场景，带声音。这里只收一张参考图，不收参考视频和音频。",
        "An empty song of so many seconds: 5 to 180 here." to
            "一首空的歌，设定秒数：这里可以是 5 到 180 秒。",
        "The style: genre, instruments, mood, voice." to
            "风格：流派、乐器、情绪、人声。",
        "The words, with [verse] and [chorus] between them. [Instrumental] for none." to
            "歌词，用 [verse]、[chorus] 分段。没有人声就写 [Instrumental]。",
        "ACE-Step 1.5: the style, the words, the tempo and the key. generate_audio_codes false leaves the planner out: faster, and less true to the words." to
            "ACE-Step 1.5：风格、歌词、速度和调式。关掉“先规划旋律”会快一些，但歌词唱得没那么准。",
        "A song, or the sound MiniMax H3 makes with its clip." to
            "一首歌，或 MiniMax H3 随视频一起生成的声音。",
        "ACE-Music V1 Flash: the style and the words, in 30 languages. It plans the tempo and the key itself: say them in the caption. Made with ACE Music, https://acemusic.ai" to
            "ACE-Music V1 Flash：写风格描述和歌词，能唱 30 种语言。速度和调式由它自己规划，想指定就写进风格描述里。",
        "Wire abc into TextEncodeAceMusicFlash: the song then gets a score before its notes. The engine writes both in one run and keeps the score to itself, so there is no text of it to read or change." to
            "把 ABC乐谱 接到“歌曲生成（ACE Music Flash）”，就会先写谱再唱。引擎一次写完，不会把乐谱交出来，所以看不到也改不了。",
        "An empty song of so many seconds: wire the seconds of TextEncodeAceMusicFlash in." to
            "一首空的歌：把“歌曲生成（ACE Music Flash）”的秒数接进来。",
        "KSampler does the same." to "用 K采样器 也一样。",
        "One seed for several nodes." to "给几个节点共用的一个种子。",
        "Writes a score first and sings from it: slower." to "先写一份乐谱，再照着唱，会慢一些。",
        "The style: genre, instruments, tempo, key, mood, voice and the language it sings in." to "风格：曲风、乐器、速度、调式、情绪、人声，还有用什么语言唱。",
        "The words, with [Verse] and [Chorus] between them. Empty for an instrumental." to "歌词，用 [Verse] 和 [Chorus] 分段。留空就是纯音乐。",
        "Seconds, 5 to 180 here. The song can end a little earlier." to "秒数，这里可以是 5 到 180。歌可能会提前一点结束。",
        "A video of the phone's, or one sent with POST /upload/image." to
            "手机里的视频，或用 POST /upload/image 上传的视频。",
        "images go to Wan22FunControlToVideo or CreateVideo; a single frame cannot be taken out." to
            "图像接到 Wan22FunControlToVideo 或“创建视频”；这里不能单独取出一帧。",
        "A clip out of a video model's frames, at the rate its model makes; with its own sound, or the driving video's." to
            "把视频模型生成的帧合成视频，帧率跟着模型；可以带它自己的声音，或控制视频的声音。",
        "MP4, H.264." to
            "保存为 MP4（H.264）。",
        "In the app the song's clip goes to Results and this file to the phone's Music folder. V0 is an even 256 kbit/s here." to
            "在应用里，歌会存进“结果”，按所选格式保存的文件放在手机的 Music 文件夹。这里的 V0 是固定 256 kbps。",
        "For FLUX.1: its T5 and its CLIP-L, in either order. For ACE-Step: its text encoder and its planner." to
            "FLUX.1 用：T5 和 CLIP-L，顺序不限。ACE-Step 用：文本编码器和规划模型。",
        "VAEs on the phone: a model's own (\"model id/file\") or a loose .safetensors in the models folder's _vae." to
            "手机上的 VAE：模型自带的（“模型编号/文件名”），或模型文件夹里 _vae 下单独的 .safetensors。",
        "The VAE really is swapped for the one named, when it has the layout the model's latents need." to
            "会真的换成选中的 VAE，前提是它和模型的潜空间对得上。",
        "One strength for the whole LoRA, strength_model: the engine does not set the text encoder's apart." to
            "整个 LoRA 只用一个强度，就是“模型强度”；引擎不能单独调文本编码器那部分。",
        "canny, depth or openpose; a file name that says one of them is taken for it." to
            "canny、depth 或 openpose。文件名里带着其中一个词，就当作那一种。",
        "\"SD 1.5 Swap\" and \"SDXL Swap\" models take canny, depth and openpose; Anima takes depth and openpose, from one file." to
            "“SD 1.5 Swap”和“SDXL Swap”模型能用 canny、depth、openpose；Anima 能用 depth 和 openpose，是同一个文件。",
        "<lora:name:0.8> in the text also works." to
            "文字里也可以写 <lora:名字:0.8>。",
        "One prompt for both encoders. The size hints are the engine's own." to
            "两个编码器用同一段提示词。尺寸提示由引擎自己定。",
        "One prompt for both encoders: t5xxl." to
            "两个编码器用同一段提示词，取 t5xxl 那一段。",
        "An empty prompt." to
            "空的提示词。",
        "The two prompts joined into one text." to
            "把两段提示词连成一段。",
        "The engine keeps FLUX.1's guidance at 3.5; no other model here reads one." to
            "引擎把 FLUX.1 的引导固定为 3.5，这里的其他模型都不看这个值。",
        "Pictures to edit or to borrow from, for the edit models (FLUX.2, Qwen Image 2.1, FLUX.3, Fibo 2, MiniMax H3 Image): up to 4. On Anima the character of one or two pictures, on MOSS-Image (8 Elite or newer) of one, with SnapRef installed." to
            "要修改或参考的图片，给编辑模型用（FLUX.2、Qwen Image 2.1、FLUX.3、Fibo 2、MiniMax H3 Image），最多 4 张。用 Anima 时是一两张图里的角色，用 MOSS-Image（骁龙 8 至尊版或更新）时是一张图里的角色，都要先装 SnapRef。",
        "The engine places reference pictures its own way." to
            "参考图怎么摆放由引擎自己决定。",
        "Works with every model that can inpaint here, not only the inpainting ones." to
            "这里能局部重绘的模型都可以用，不限于专门的重绘模型。",
        "One ControlNet a render; strength 0 to 2." to
            "一次生图只能用一个 ControlNet，强度 0 到 2。",
        "One ControlNet a render; strength 0 to 2. On Anima end_percent counts (its author suggests strength 0.8 and end_percent 0.5); the SD models have it on every step." to
            "一次生图只能用一个 ControlNet，强度 0 到 2。用 Anima 时“结束位置”有效（作者建议强度 0.8、结束位置 0.5）；SD 模型每一步都起作用。",
        "A PC's speed setting: the phone's engine decides this itself." to
            "电脑上用来提速的设置，手机的引擎会自己决定。",
        "Let through at cfg 1.0, where it does nothing; refused above." to
            "cfg 为 1.0 时可以留着，但没有作用；大于 1.0 会报错。",
        "The model's flow shift, up to 20. Changing it reloads the model." to
            "模型的 flow shift，最大 20。改了以后要重新加载模型。",
        "eps and lcm change nothing; what a model predicts is read from its own files." to
            "选 eps 和 lcm 没有区别；模型预测的是什么，从它自己的文件里读。",
        "A soft mask is blended at its edge; it does not set how much each place changes." to
            "柔和的遮罩只在边缘做过渡，不能控制每个地方改多少。",
        "The phone's CLIP is compiled with the layer it reads: no effect." to
            "手机上的 CLIP 用哪一层是编译时定好的，改了没有作用。",
        "One render of the phone's own engine. The next KSampler starts from this one's picture. At most ${ComfySample.STEPS_MAX} steps and ${ComfySample.BATCH_MAX} pictures a batch. A song: 8 steps with ACE-Step 1.5, 15 with ACE-Music V1 Flash and the sampler ab3, both at cfg 1." to
            "用手机自己的引擎画一次。后面再接一个 K采样器，会从这次画好的图开始。最多 ${ComfySample.STEPS_MAX} 步，一批最多 ${ComfySample.BATCH_MAX} 张。做歌时：ACE-Step 1.5 用 8 步，ACE-Music V1 Flash 用 15 步、采样器 ab3，CFG 都是 1。",
        "4 on FLUX.2 Klein, 8 on the Turbo models, 20 to 30 on the others. For a song 8 with ACE-Step 1.5, 15 with ACE-Music V1 Flash." to
            "FLUX.2 Klein 用 4 步，Turbo 模型 8 步，其他 20 到 30 步。做歌时 ACE-Step 1.5 用 8 步，ACE-Music V1 Flash 用 15 步。",
        "For a song by ACE-Music V1 Flash ab3, or euler." to
            "用 ACE-Music V1 Flash 做歌时选 ab3，或 euler。",
        "A whole render, or its last steps on a picture (start_at_step above 0). A render split over two samplers with leftover noise is refused." to
            "完整画一次，或者只在一张图上跑最后几步（“开始步数”大于 0）。不能把一次采样拆给两个采样器、中间留着噪声。",
        "The model's own schedule." to
            "用模型自己的调度。",
        "Only their number is used, as steps on the model's own schedule." to
            "只取个数当步数，调度还是用模型自己的。",
        "low_sigmas is the last steps, for a second pass on a picture. high_sigmas cannot be rendered on its own." to
            "“低段Sigmas”是最后几步，用来在一张图上再画一遍。“高段Sigmas”不能单独拿来画。",
        "The render takes the nearest size the model has, and the answer's notes say when that is another one." to
            "会用模型支持的最接近的尺寸；和填的不一样时会有提示。",
        "Done on the picture: the engine keeps its latents to itself." to
            "在图片上处理：引擎不把潜空间交出来。",
        "MASK is what is transparent in the picture." to
            "“遮罩”输出的是图片里透明的部分。",
        "White (1) is what gets redrawn." to
            "白色（1）是要重画的地方。",
        "The phone cuts its own tiles when it needs them." to
            "需要分块时，手机会自己决定怎么分。",
        "PNG, 8 bits a channel." to
            "PNG 格式，每个通道 8 位。",
        "The result's long side is at most 4096: a larger picture is enlarged less than 4 times." to
            "结果的长边最大 4096，原图较大时放大不到 4 倍。",
        "BiRefNet (seconds, any phone) or RMBG 3.0 (finer, about a minute), installed in the app under Models." to
            "BiRefNet（几秒一张，什么手机都行）或 RMBG 3.0（更细，约一分钟），在“模型”页下载。",
        "White is the subject. To cut it out: InvertMask, then JoinImageWithAlpha." to
            "白色是主体。要抠出来，后面接“反转遮罩”，再接“合并图像和透明通道”。",
        "The new area takes the picture's edge colours, which the engine fills better than grey." to
            "多出来的地方先用图片边缘的颜色填上，引擎补画的效果比填灰色好。",
        "Only the branch taken is run." to
            "只运行选中的那一路。",
    )

    private val MENU: Map<String, String> = mapOf(
        "model" to "模型", "loaders" to "加载器", "conditioning" to "条件", "transform" to "变换", "patch" to "补丁", "sampling" to "采样", "samplers" to "采样器",
        "schedulers" to "调度器", "sigmas" to "Sigmas", "guiders" to "引导器", "custom" to "自定义", "noise" to "噪声", "latent" to "Latent", "batch" to "批次",
        "image" to "图像", "upscaling" to "缩放", "color" to "颜色", "compositing" to "合成", "filters" to "滤镜", "background removal" to "去背景", "mask" to "遮罩", "text" to "文本",
        "utilities" to "工具", "logic" to "逻辑", "primitive" to "基础类型", "video" to "视频", "audio" to "音频", "hunyuan video" to "Hunyuan视频", "wan" to "Wan", "fun control" to "Fun Control", "minimax" to "MiniMax", "ace" to "ACE-Step", "advanced" to "高级", "guidance" to "引导", "experimental" to "实验",
    )
}
