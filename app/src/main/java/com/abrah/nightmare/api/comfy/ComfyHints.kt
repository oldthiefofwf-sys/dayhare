package com.abrah.nightmare.api.comfy

/**
 * ⭐ What to say about a node this phone does not run: why, and what to write in its place. The names agents reach for most, ComfyUI's own
 * and the custom packs', each with the way that works here; a name nobody knows gets the nearest one there is.
 */
internal object ComfyHints {
    class Hint(val why: String, val instead: String)

    private const val CUSTOM = "is a custom node: the phone runs ComfyUI's common built-in nodes and no Python packs"
    private const val DROP = "nothing: take it out and wire its input straight to what it feeds"

    private fun custom(instead: String) = Hint(CUSTOM, instead)
    private fun core(why: String, instead: String) = Hint(why, instead)

    private const val VIDEO = "makes video or sound another way than the models here do"
    private const val VIDEO_INSTEAD = "Wan22ImageToVideoLatent, WanImageToVideo or MiniMaxH3ImageToVideo with a KSampler, CreateVideo and SaveVideo; for a song TextEncodeAceStepAudio1.5, EmptyAceStep1.5LatentAudio and SaveAudioAdvanced, or TextEncodeAceMusicFlash with ACE-Music V1 Flash"

    private val KNOWN: Map<String, Hint> = buildMap {
        // Loaders of the packs.
        for (n in listOf("UnetLoaderGGUF", "UnetLoaderGGUFAdvanced", "NunchakuFluxDiTLoader", "NunchakuQwenImageDiTLoader", "NunchakuZImageDiTLoader", "DiffusionModelLoaderKJ")) put(n, custom("UNETLoader with unet_name: it reads the phone's GGUF models too"))
        for (n in listOf("CLIPLoaderGGUF", "NunchakuTextEncoderLoader")) put(n, custom("CLIPLoader: it reads GGUF text encoders too"))
        for (n in listOf("DualCLIPLoaderGGUF", "TripleCLIPLoaderGGUF")) put(n, custom("DualCLIPLoader: it reads GGUF text encoders too"))
        put("TripleCLIPLoader", core("loads three text encoders for one model, and no model here reads three", "CLIPLoader, or DualCLIPLoader for FLUX.1"))
        put("QuadrupleCLIPLoader", core("loads four text encoders for one model, and no model here reads four", "CLIPLoader, or DualCLIPLoader for FLUX.1"))
        put("VaeGGUF", custom("VAELoader"))
        for (n in listOf("CheckpointLoader", "CheckpointLoaderNF4", "Checkpoint Loader (Simple)", "CheckpointLoader|pysssss", "unCLIPCheckpointLoader", "ImageOnlyCheckpointLoader", "DiffusersLoader")) put(n, core("is another way to load a checkpoint, which this phone does not have", "CheckpointLoaderSimple with ckpt_name"))
        for (n in listOf("Power Lora Loader (rgthree)", "Lora Loader Stack (rgthree)", "LoraLoader|pysssss", "LoRA Stacker", "CR LoRA Stack", "CR Apply LoRA Stack", "NunchakuFluxLoraLoader")) put(n, custom("one LoraLoaderModelOnly after another"))
        for (n in listOf("LoadLoraModel", "LoadLoraTextEncoder")) put(n, core("loads several LoRAs in one node, which is not done here", "one LoraLoaderModelOnly after another"))
        put("HypernetworkLoader", core("loads a hypernetwork, which the engine cannot", "a LoRA"))
        for (n in listOf("ModelMergeSimple", "ModelMergeBlocks", "CLIPMergeSimple", "ModelMergeSubtract", "ModelMergeAdd")) put(n, core("mixes the weights of two models, which the phone's compiled models cannot take", "one of the two models"))

        // Prompts.
        for (n in listOf("ConditioningCombine", "ConditioningAverage")) put(n, core("keeps two prompts apart through the whole render, and the engine reads one", "one CLIPTextEncode with both texts, or ConditioningConcat"))
        for (n in listOf("ConditioningSetArea", "ConditioningSetAreaPercentage", "ConditioningSetAreaStrength", "ConditioningSetMask")) put(n, core("gives a prompt to a part of the picture, which the engine cannot", "one prompt that says what is where; or a second KSampler with SetLatentNoiseMask that redraws the part"))
        for (n in listOf("ConditioningSetTimestepRange", "ConditioningSetDefaultCombine", "ConditioningSetProperties")) put(n, core("changes the prompt part way through the render, which the engine cannot", "one prompt for the whole render"))
        for (n in listOf("TextGenerate", "TextGenerateV2", "TextGenerateLTX2Prompt", "AILab_QwenVL")) put(n, core("writes a text with a language model, which is not done here", "the finished prompt written straight into CLIPTextEncode (you can write it yourself)"))
        for (n in listOf("CLIPTextEncodeSD3", "CLIPTextEncodeHunyuanDiT", "CLIPTextEncodeHiDream", "CLIPTextEncodePixArtAlpha", "CLIPTextEncodeLumina2", "CLIPTextEncodeControlnet", "CLIPTextEncodeSDXLRefiner", "BNK_CLIPTextEncodeAdvanced", "smZ CLIPTextEncode", "CLIPTextEncode (NSP)", "PCLazyTextEncode")) put(n, core("is a prompt node of its own that is not needed here", "CLIPTextEncode"))
        put("TextEncodeMOSSImageEdit", core("edits a picture with MOSS-Image, which this app only renders from text", "an edit model (FLUX.2 Klein, Qwen Image 2.1) with ReferenceLatent"))
        for (n in listOf("CLIPVisionLoader", "CLIPVisionEncode", "StyleModelLoader", "StyleModelApply", "unCLIPConditioning")) put(n, core("reads a picture for its style through CLIP vision, which is not done here", "an edit model (FLUX.2 Klein, Qwen Image 2.1) with ReferenceLatent"))
        for (n in listOf("IPAdapter", "IPAdapterAdvanced", "IPAdapterUnifiedLoader", "IPAdapterModelLoader", "IPAdapterStyleComposition")) put(n, custom("an edit model with ReferenceLatent; IP-Adapter itself is in the app's own API: POST /run, node setting ip_adapter"))
        put("GLIGENTextBoxApply", core("places objects by boxes, which the engine cannot", "a prompt that says what is where"))
        for (n in listOf("MOSSImageLayoutPrompt", "Flux3LayoutPrompt", "CreateBoundingBoxes", "BuildJsonPromptIdeogram", "Ideogram46MagicPrompt")) put(n, core("builds a layout prompt on ComfyUI's page, which is not done here", "the finished prompt in CLIPTextEncode"))

        // ControlNet and what feeds it.
        for (n in listOf("ControlNetApplySD3", "ControlNetInpaintingAliMamaApply", "QwenImageDiffsynthControlnet", "ModelPatchLoader", "DiffControlNetLoader", "ZImageFunControlnet", "AnimaLLLiteApply", "ACN_AdvancedControlNetApply", "ACN_AdvancedControlNetApply_v2", "MOSSImageControl")) put(n, core("steers a model this app has no ControlNet for", "ControlNetApplyAdvanced on an \"SD 1.5 Swap\" or \"SDXL Swap\" model; or an edit model with ReferenceLatent"))
        for (n in listOf("CannyEdgePreprocessor", "AIO_Preprocessor")) put(n, custom("Canny, or the photo itself: the phone finds the edges, the depth or the pose on its own"))
        for (n in listOf("DepthAnythingPreprocessor", "DepthAnythingV2Preprocessor", "MiDaS-DepthMapPreprocessor", "Zoe-DepthMapPreprocessor", "LeReS-DepthMapPreprocessor", "DownloadAndLoadDepthAnythingV2Model", "DepthAnything_V2", "DA3Inference", "LoadDA3Model", "DA3Render")) put(n, custom("the photo wired straight into ControlNetApplyAdvanced with the depth ControlNet: the phone finds the depth on its own"))
        for (n in listOf("OpenposePreprocessor", "DWPreprocessor")) put(n, custom("the photo wired straight into ControlNetApplyAdvanced with the openpose ControlNet: the phone finds the pose on its own"))
        for (n in listOf("LineArtPreprocessor", "AnimeLineArtPreprocessor", "HEDPreprocessor", "PiDiNetPreprocessor", "M-LSDPreprocessor", "ScribblePreprocessor")) put(n, custom("Canny with the canny ControlNet"))

        // Sampling.
        for (n in listOf("DisableNoise", "AddNoise", "FlipSigmas", "SetFirstSigma", "ExtendIntermediateSigmas")) put(n, core("works on the noise inside a render, which the engine keeps to itself", "one KSampler, with denoise below 1.0 to start from a picture"))
        for (n in listOf("DualCFGGuider", "DualModelGuider", "PerpNeg", "PerpNegGuider", "VideoLinearCFGGuidance", "VideoTriangleCFGGuidance", "CFGOverride")) put(n, core("guides a render by more than one prompt or strength, which the engine cannot", "CFGGuider, or KSampler"))
        for (n in listOf("GITSScheduler", "LTXVScheduler", "PolyexponentialScheduler", "VPScheduler", "LaplaceScheduler", "OptimalStepsScheduler", "KandinskyImageSRScheduler")) put(n, core("is a schedule the engine does not have", "BasicScheduler with simple, karras or beta"))
        for (n in listOf("SamplerDPMPP_3M_SDE", "SamplerDPMPP_2S_Ancestral", "SamplerDPMAdaptative", "SamplerEulerAncestralCFGPP", "SamplerEulerCFGpp", "SamplerLMS", "SamplerSASolver", "SamplerSEEDS2", "ClownsharKSampler_Beta", "ClownSampler_Beta")) put(n, core("is a sampler the engine does not have in this form", "KSamplerSelect"))
        for (n in listOf("KSampler (Efficient)", "KSampler Adv. (Efficient)", "KSampler //Inspire", "easy fullkSampler", "FaceDetailer", "UltimateSDUpscale", "UltimateSDUpscaleNoUpscale", "TiledDiffusion", "Tiled Diffusion")) put(n, custom(when {
            n.startsWith("Ultimate") || n.startsWith("Tiled") -> "UpscaleModelLoader + ImageUpscaleWithModel, then VAEEncode and a KSampler with denoise 0.2 to 0.4: SD 1.5 and SDXL redraw a large picture in tiles on their own"
            n == "FaceDetailer" -> "a KSampler with SetLatentNoiseMask over the face; or the app's own API: POST /run with fix_faces"
            else -> "KSampler"
        }))
        for (n in listOf("Efficient Loader", "Eff. Loader SDXL", "easy a1111Loader", "easy fullLoader")) put(n, custom("CheckpointLoaderSimple + CLIPTextEncode + EmptyLatentImage"))

        // Patches.
        for (n in listOf("SkipLayerGuidanceDiT", "SkipLayerGuidanceDiTSimple", "SkipLayerGuidanceSD3", "FreeU", "FreeU_V2", "PerturbedAttentionGuidance", "SelfAttentionGuidance", "HyperTile", "TomePatchModel", "PatchModelAddDownscale", "EpsilonScaling", "TemporalScoreRescaling", "ModelNoiseScale", "ScaleROPE", "Mahiro", "APG", "TCFG", "SLG", "ModelSamplingContinuousEDM", "ModelSamplingContinuousV", "ModelSamplingStableCascade", "ModelSamplingLTXV", "MiniMaxH3SigmaShift", "ModelComputeDtype", "RenormCFG", "UNetSelfAttentionMultiply", "ChromaRadianceOptions", "T5TokenizerOptions"))
            put(n, core("changes the model's inside while it renders, which the engine does not let anyone do", DROP))
        for (n in listOf("TeaCache", "WaveSpeed", "ApplyFBCacheOnModel", "Apply First Block Cache")) put(n, custom(DROP))

        // Latents.
        for (n in listOf("LatentComposite", "LatentCompositeMasked", "LatentBlend", "LatentAdd", "LatentSubtract", "LatentMultiply", "LatentInterpolate", "LatentCrop", "LatentRotate", "LatentFlip", "LatentConcat", "LatentCut", "LatentCutToBatch", "LatentBatch", "LatentBatchSeedBehavior", "LatentFromBatch", "RebatchLatents", "ReplaceVideoLatentFrames", "LatentApplyOperation", "LatentApplyOperationCFG", "LatentOperationSharpen", "InjectLatentNoise+"))
            put(n, core("works on latents, which the engine keeps to itself", "VAEDecode, the same on the picture (ImageCompositeMasked, ImageBlend, ImageCrop, ImageFlip, ImageFromBatch), then VAEEncode"))
        for (n in listOf("SaveLatent", "LoadLatent")) put(n, core("keeps a latent as a file, which the engine cannot give out", "SaveImage and LoadImage"))
        for (n in listOf("EmptyHiDreamO1LatentImage", "EmptyQwenImageLayeredLatentImage", "EmptyChromaRadianceLatentImage", "StableCascade_EmptyLatentImage", "EmptyHunyuanImageLatent", "SDXLEmptyLatentSizePicker+", "CR SDXL Aspect Ratio", "CR Aspect Ratio")) put(n, core("makes an empty latent of a kind that is not needed here", "EmptyLatentImage with width and height"))
        for (n in listOf("EmptyWanLatentVideo", "EmptyLTXVLatentVideo", "HunyuanImageToVideo", "EmptyAceStepLatentAudio", "TextEncodeAceStepAudio", "LoadAudio")) put(n, core(VIDEO, VIDEO_INSTEAD))
        for (n in listOf("YuE2EncodeAceMusicFlashAudioCodes", "EmptyYuE2LatentAudio", "SheetSage2AudioToABC", "AudioEncoderLoader"))
            put(n, core("is a part of YuE2's covers, which only the app's own Music node runs here", "TextEncodeAceMusicFlash for a song of its own; for a cover the app's Music flow, with YuE2 as its Model"))
        put("ReferenceTimbreAudio", core("sings in the voice of a recording, which the engine does not do", DROP))
        for (n in listOf("SaveWEBM", "SaveAnimatedWEBP", "SaveAnimatedPNG")) put(n, core("saves a clip in a format the phone does not write", "CreateVideo and SaveVideo: an MP4"))
        put("VHS_VideoCombine", custom("CreateVideo and SaveVideo"))
        for (n in listOf("VHS_LoadVideo", "VHS_LoadVideoPath")) put(n, custom("LoadVideo and GetVideoComponents"))
        for (n in listOf("WanFunControlToVideo", "WanAnimateToVideo", "WanVaceToVideo")) put(n, core("moves a picture by a video with a model that is not here", "Wan22FunControlToVideo with ref_image and control_video"))
        for (n in listOf("WanFirstLastFrameToVideo", "WanFunInpaintToVideo")) put(n, core("holds a clip's last frame, which no model here does", "WanImageToVideo with start_image"))

        // Pictures.
        for (n in listOf("ImageResize+", "ImageResizeKJ", "ImageResizeKJv2", "Image Resize", "CR Upscale Image", "ImageScaleDownBy")) put(n, custom("ImageScale or ImageScaleBy"))
        for (n in listOf("Image Save", "Save Image Extended", "SaveImageExtended", "SaveImageKJ", "ImageAndMaskPreview")) put(n, custom("SaveImage"))
        for (n in listOf("LoadImageFromUrl", "LoadImageFromURL", "Load Image From Url (mtb)", "ETN_LoadImageBase64", "easy loadImageBase64", "LoadImageBase64")) put(n, custom("POST /upload/image with the picture, then LoadImage with the name it answers"))
        for (n in listOf("ImageRemoveBackground+", "RMBG", "BRIA_RMBG_Zho", "Image Remove Background (rembg)")) put(n, custom("LoadBackgroundRemovalModel + RemoveBackground, then InvertMask and JoinImageWithAlpha"))
        for (n in listOf("SAMLoader", "SAM2Segment", "GroundingDinoSAMSegment (segment anything)", "CLIPSeg", "SAMModelLoader (segment anything)")) put(n, custom("a mask made by you, uploaded as a black and white picture and read with LoadImageMask"))
        for (n in listOf("ImageColorMatch+", "ColorMatch", "ColorTransfer")) put(n, core("matches the colours of two pictures, which is not done here", DROP))
        for (n in listOf("RepeatImageBatch", "RebatchImages", "SplitImageToTileList", "ImageMergeTileList", "ImageToImageList", "ImageListToImageBatch")) put(n, core("works on lists of pictures, which are not kept here", "BatchImagesNode, ImageFromBatch, or one run a picture"))
        for (n in listOf("ImageCropV2", "ImageCrop+")) put(n, core("takes its frame from a box, which is not done here", "ImageCrop with width, height, x and y"))

        // The page and the flow of values.
        put("PrimitiveNode", core("is a node of ComfyUI's page alone and never part of an API workflow", "the value itself in the input it was wired to, or PrimitiveInt / PrimitiveFloat / PrimitiveString"))
        for (n in listOf("Reroute", "Note", "MarkdownNote", "Reroute (rgthree)")) put(n, core("is a node of ComfyUI's page alone and never part of an API workflow", DROP))
        for (n in listOf("SetNode", "GetNode", "Anything Everywhere")) put(n, custom("a direct link"))
        for (n in listOf("Seed (rgthree)", "Seed Everywhere", "easy seed", "CR Seed")) put(n, custom("the number itself in KSampler's seed, or PrimitiveInt"))
        for (n in listOf("ComfyMathExpression", "MathExpression|pysssss", "SimpleMath+", "easy mathInt", "CustomCombo", "StringFormat", "RegexExtract", "RegexReplace", "RegexMatch", "JsonExtractString", "StartLoop", "EndLoop", "CreateList", "GetItemFromList")) put(n, core("works out a value while the workflow runs, which is not done here", "the finished value itself"))
        for (n in listOf("ShowText|pysssss", "Display Any (rgthree)", "easy showAnything")) put(n, custom("PreviewAny"))
    }

    /** ⚠ Pure. [have]: the classes there are, for a name that is only misspelt. */
    fun of(cls: String, have: Set<String>): Hint {
        fun said(h: Hint) = Hint("$cls ${h.why}", h.instead)
        KNOWN[cls]?.let { return said(it) }
        have.firstOrNull { it.equals(cls, ignoreCase = true) }?.let { return Hint("there is no node \"$cls\"", it) }
        if (Regex("(?i)video|audio|ltxv|hunyuan|wan2|music|3d|mesh|glb").containsMatchIn(cls)) return said(core(VIDEO, VIDEO_INSTEAD))
        val bare = cls.lowercase().filter { it.isLetterOrDigit() }
        val near = have.map { it to distance(bare, it.lowercase()) }.minByOrNull { it.second }?.takeIf { it.second <= maxOf(2, bare.length / 5) }
        return Hint("there is no node \"$cls\" on this phone, which runs ComfyUI's common built-in nodes and no custom ones",
            (near?.let { "${it.first}, if that is what was meant; " } ?: "") + "GET /object_info lists every node there is")
    }

    /** Edit distance, for names this short. */
    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
