# Dayhare API 调用说明（给 agent 看）

你可以用这份说明，通过 HTTP 让一台安卓手机在本地生成图片。手机上装的是 **Dayhare**（Nightmare Mobile 的修改版）。它的接口和 ComfyUI 一样，会写 ComfyUI 工作流就会用。

- 地址：`http://<手机地址>:8821`
- 令牌：`<令牌>`

地址和令牌都在手机上：打开应用，进入 **设置 → 高级 → API**，打开「在局域网上监听」，下面会显示地址，令牌可以点「复制令牌」。调用方要和手机在同一个 Wi-Fi、热点或 Tailscale 里。调用方就在这台手机上时，`<手机地址>` 写 `127.0.0.1`。手机换了网络，地址会变，令牌不变。

端口看装的是哪一个：Dayhare 正式版是 8821，自己编译的调试版（版本号带 `-debug`）是 8822；官方版 Nightmare 是 8820，没有这份说明里的大部分功能。

先确认连得上。这一步不用令牌，有回答就说明地址对了：

```sh
curl --noproxy '*' http://<手机地址>:8821/info
# {"app":"nightmare","version":"1.6.492-dayhare.2","api":1,"comfyui":"0.50.0","busy":false}
```

`busy` 是 true 表示正在画图。回答里有 `comfyui` 这一项，就能用 ComfyUI 接口。

**连不上时**，按这个顺序查：

1. 电脑开着系统代理：绕过它，curl 加 `--noproxy '*'`。
2. 请用户看「在局域网上监听」是不是开着，应用有没有被系统关掉，两台设备是不是在同一个网络。
3. 一直没有回答、最后超时（不是马上拒绝）：安卓 17 起要给 Dayhare「附近的设备」权限，请用户在手机上允许。

**用哪一套接口：**

- **画图**：用下面的「ComfyUI 接口」，只看这一节就够。
- **搜索、下载 LoRA，或者不会写 ComfyUI 工作流**：看后面「应用自己的接口」。

---

# ComfyUI 接口

把手机当成一台 ComfyUI 服务器，地址是：

```
http://<手机地址>:8821/t/<令牌>/comfy
```

令牌已经在地址里，不用再加请求头。现成的 ComfyUI 客户端填这个地址就行，WebSocket 是 `ws://<手机地址>:8821/t/<令牌>/comfy/ws?clientId=<随便一个编号>`。

## 规矩

1. 工作流必须是 **API 格式**：`{"节点编号": {"class_type": "…", "inputs": {…}}}`。网页里普通保存的那种（有 `nodes`、`links`）会被拒绝。
2. 只写 ComfyUI 自带的常用节点，手机上没有任何第三方节点。拿不准就查一个：`GET /object_info/<节点名>`。不带节点名会列出全部 158 个，有 100 KB 以上，别整份读进来。
3. 模型和 LoRA 只写手机上有的，先查再写。
4. 被拒绝（400）时什么都没画。`error.message` 一次列出所有问题，每条后面的 `Use instead` 就是该换成什么。照着改完再发，不要猜。
5. 回答里的 `notes` 是「照做了，但有一点不一样」，例如尺寸换成了最近的一档。和用户有关的转告用户。
6. 超时或断线**不要重新提交**，图还在手机上继续画。用 `prompt_id` 去查。
7. 画图要几十秒到几分钟，见后面的时间表。不要因为等得久就取消或重发。

## 第一步：看手机上有什么

```sh
BASE=http://<手机地址>:8821/t/<令牌>
curl $BASE/models                          # 装了的模型，带每个模型推荐的步数、cfg、采样器
curl $BASE/comfy/models/diffusion_models   # 可以写进 unet_name 的名字
curl $BASE/comfy/models/loras              # 可以写进 lora_name 的名字
```

文件夹还有 `checkpoints`、`text_encoders`、`vae`、`controlnet`、`upscale_models`。

`/models`（没有 `comfy` 的那个）里每个模型有 `id`、`steps`、`cfg`、`ksampler`（直接照抄进 KSampler 的 `sampler_name` 和 `scheduler`）、`takes_loras`（能不能挂 LoRA）和 `lora_base`（能挂哪一类）。用户自己导入的模型也在里面，步数和 cfg 以这里为准。

## 第二步：写工作流

存成 `flow.json`。这是 Krea 2 Turbo 的文生图：

<!-- flow -->
```json
{
  "1": {"class_type": "UNETLoader", "inputs": {"unet_name": "krea2_turbo", "weight_dtype": "default"}},
  "2": {"class_type": "CLIPLoader", "inputs": {"clip_name": "qwen3vl_4b.safetensors", "type": "krea2"}},
  "3": {"class_type": "VAELoader", "inputs": {"vae_name": "qwen_image_vae.safetensors"}},
  "4": {"class_type": "CLIPTextEncode", "inputs": {"text": "a red fox in the snow, morning light", "clip": ["2", 0]}},
  "5": {"class_type": "ConditioningZeroOut", "inputs": {"conditioning": ["4", 0]}},
  "6": {"class_type": "EmptySD3LatentImage", "inputs": {"width": 1024, "height": 1024, "batch_size": 1}},
  "7": {"class_type": "KSampler", "inputs": {"model": ["1", 0], "positive": ["4", 0], "negative": ["5", 0], "latent_image": ["6", 0],
        "seed": 42, "steps": 8, "cfg": 1.0, "sampler_name": "euler", "scheduler": "simple", "denoise": 1.0}},
  "8": {"class_type": "VAEDecode", "inputs": {"samples": ["7", 0], "vae": ["3", 0]}},
  "9": {"class_type": "SaveImage", "inputs": {"images": ["8", 0], "filename_prefix": "fox"}}
}
```

**加 LoRA**：加一个节点，再把 KSampler 的 `model` 改接到它。几个 LoRA 就一个接一个串起来。

<!-- lora -->
```json
{
  "20": {"class_type": "LoraLoaderModelOnly", "inputs": {"model": ["1", 0], "lora_name": "<loras 里的名字>", "strength_model": 0.8}}
}
```

**二次采样（Hires. fix）**：先把 6 号的尺寸改成 896×1152，再加这两个节点，并让 8 号的 `samples` 改接 `["11", 0]`。成品是 1344×1728。

<!-- second -->
```json
{
  "10": {"class_type": "LatentUpscaleBy", "inputs": {"samples": ["7", 0], "upscale_method": "bicubic", "scale_by": 1.5}},
  "11": {"class_type": "KSampler", "inputs": {"model": ["1", 0], "positive": ["4", 0], "negative": ["5", 0], "latent_image": ["10", 0],
         "seed": 42, "steps": 4, "cfg": 1.0, "sampler_name": "euler", "scheduler": "simple", "denoise": 0.45}}
}
```

- 有 LoRA 时，11 号的 `model` 也要接到 LoRA 上。
- `denoise` 用 0.4 到 0.6。`steps` 写几步就跑几步，和 ComfyUI 一样，不会再乘 `denoise`（这点和 WebUI 不同）。
- 第二遍的长边最好不超过 2048。再大也能跑，但是按 2048 重画完再放大回去，`notes` 会说。

## 第三步：提交、等待、取图

这个 Python 脚本只用自带的库，把 `COMFY` 填好就能用：

<!-- script -->
```python
import json, sys, time, urllib.error, urllib.parse, urllib.request

COMFY = "http://<手机地址>:8821/t/<令牌>/comfy"
web = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # 不走系统代理

def call(path, body=None):
    data = None if body is None else json.dumps(body).encode()
    with web.open(urllib.request.Request(COMFY + path, data=data), timeout=60) as r:
        return r.read()

flow = json.load(open(sys.argv[1], encoding="utf-8"))
try:
    sent = json.loads(call("/prompt", {"prompt": flow}))
except urllib.error.HTTPError as e:
    sys.exit("被拒绝，什么都没画：\n" + json.loads(e.read())["error"]["message"])
for n in sent["notes"]:
    print("注意：", n["text"])
job = sent["prompt_id"]
print("编号：", job, flush=True)

while True:
    time.sleep(4)
    try:
        now = json.loads(call("/jobs/" + job))
    except urllib.error.HTTPError as e:
        if e.code == 404:
            sys.exit("这个任务没有了：应用中途被关掉过，要重新提交")
        raise
    except OSError:
        continue  # 网络断了一下，图还在画，接着问，不要重新提交
    if now["status"] not in ("pending", "in_progress"):
        break

if now["status"] != "completed":
    why = [m[1]["exception_message"] for m in now["execution_status"]["messages"] if m[0] == "execution_error"]
    sys.exit("没画成（%s）：%s" % (now["status"], "".join(why)))
for out in now["outputs"].values():
    for f in out.get("images", []) + out.get("audio", []):
        open(f["filename"], "wb").write(call("/view?" + urllib.parse.urlencode(f)))
        print("存好了：", f["filename"])
```

```sh
python send.py flow.json
```

想先检查、不画图：提交时多带一个 `"check_only": true`，即 `{"prompt": …, "check_only": true}`，马上有结果。

自己写客户端时用到的调用，路径都接在 `…/comfy` 后面：

| 调用 | 作用 |
|---|---|
| `POST /prompt` | 提交 `{"prompt": <工作流>}`，回答 `prompt_id` 和 `notes` |
| `GET /jobs/<prompt_id>` | 查一个任务。`status` 是 `pending`（排队）、`in_progress`（在画）、`completed`、`failed`、`cancelled`；404 是没有这个任务，多半是应用被关过，要重新提交 |
| `GET /history/<prompt_id>` | 和 ComfyUI 一样，画完才有内容。没画完和任务已经丢了，回答都是 `{}`，所以判断有没有结束用 `/jobs` 更好 |
| `GET /view?filename=…&subfolder=…&type=…` | 取图，三个值照抄 `outputs` 里的 |
| `POST /upload/image` | 上传图片：`curl -F "image=@photo.png" -F "overwrite=true" …/upload/image`，回答里的 `name` 填进 `LoadImage` |
| `GET /queue`、`POST /interrupt` | 看排队；停掉正在画的 |
| `POST /queue` 加 `{"delete": ["<prompt_id>"]}` | 取消排队的 |
| `GET /ws?clientId=…` | WebSocket，每一步的进度，事件和 ComfyUI 一样。ACE-Music V1 Flash 写歌时数的是秒：`max` 是歌的长度，从头到尾只走一遍 |

- 一次只画一张，后面的排队，最多排 50 个。
- 任务记录留最近 100 次，应用关掉就清空。图片留最近 500 张，关掉应用也还在。
- 图不会出现在应用的「结果」页里，取回来以后要交给用户。这里的任务也不在 `/runs` 里。
- 在 Windows 上用 curl 发带中文的工作流，先存成 UTF-8 的文件，再用 `curl.exe --data-binary "@body.json"`。直接写在命令行里，中文可能变成乱码。

## 要等多久

在骁龙 8 Elite（小米 15）上量的，换了模型以后，第一张要先加载，会再慢一些：

| 画什么 | 大约 |
|---|---|
| Krea 2 Turbo，1024×1024，8 步 | 1 分半 |
| 同上，加一个 LoRA | 1 分 45 秒 |
| Krea 2 Turbo，896×1152 八步，再二次采样到 1344×1728 | 3 分半到 4 分多钟 |
| Krea 2 Turbo，1024×1536，12 步，四个 LoRA | 4 分半 |
| Anima 2.9B（比如导入的 Anime Coloring 2.0），1024×1024，28 步，cfg 4 | 3 分钟 |
| 同上，挂 Anima 2.9B 的加速 LoRA，8 步，cfg 1 | 35 秒 |
| ACE-Music V1 Flash，30 秒的歌 | 1 分半；先写谱 2 分 20 秒 |
| 同上，60 秒的歌，先写谱 | 4 分半 |
| 同上，180 秒的歌（最长），先写谱 | 约 12 分半 |

手机发热时会更慢。先用 1024×1024 看效果，满意了再画大的。

## 模型怎么加载

- **最省事**：`CheckpointLoaderSimple`，`ckpt_name` 写模型的 `id`。手机上装的**每个**图片模型都能这样加载，三个输出是它自己的 MODEL、CLIP、VAE，不用管配哪个 CLIP 和 VAE。
- **分开写**：`UNETLoader` + `CLIPLoader` + `VAELoader`（FLUX.1 用 `DualCLIPLoader`）。网上通用的文件名认得，会自动对应到手机上的同一个模型，不管是什么格式。

| 模型 | `unet_name` | `clip_name` | `vae_name` | 步数、cfg、采样器 |
|---|---|---|---|---|
| Krea 2 Turbo | `krea2_turbo` | `qwen3vl_4b.safetensors` | `qwen_image_vae.safetensors` | 8，1.0，euler / simple |
| Anima Turbo | `anima_turbo_1_1` | `qwen_3_06b_base.safetensors` | `qwen_image_vae.safetensors` | 8 到 10，1.0，euler / simple |
| 自己导入的 Anima | `diffusion_models` 里的名字 | 同上 | 同上 | 28，4.0，euler / simple |
| Z-Image Turbo | `z_image_turbo` | `qwen_3_4b.safetensors` | `ae.safetensors` | 8，1.0，euler 或 res_multistep / simple |
| FLUX.2 Klein 4B | `flux2_klein_4b` | `qwen_3_4b.safetensors` | `flux2-vae.safetensors` | 4，1.0，euler / simple |
| FLUX.2 Klein 9B | `flux2_klein_9b` | `qwen_3_8b.safetensors` | `flux2-vae.safetensors` | 4，1.0，euler / simple |
| Qwen Image 2.1 Turbo | `qwen_image_2_1_turbo` | `qwen3vl_8b.safetensors` | `qwen_image_2.1_vae_bf16.safetensors` | 8，1.0，euler / simple |
| FLUX.1 dev | `flux1_dev` | `clip_l.safetensors` + `t5xxl_fp8_e4m3fn.safetensors` | `ae.safetensors` | 20，1.0，euler / simple |
| SD 1.5、SDXL | 用 `CheckpointLoaderSimple` | | | 20 到 30，5 到 7，dpmpp_2m / karras |

表里的模型不一定都装了，没装的会被拒绝，并列出手机上有的。

任务失败并说 `needs the DiT engine`：模型在，但手机上还没有推理引擎，API 不会替用户下载。请用户把应用划掉重开一次，它会自己下载（约 23 MB），再重新提交。

- cfg 是 1.0 时，负面提示词没有作用，用 `ConditioningZeroOut` 接上就行；大于 1.0 时，负面提示词另写一个 `CLIPTextEncode`。
- 种子只有 31 位，太大的会折算。同一个种子每次都是同一张图，但和电脑上的 ComfyUI 画出来的不一样。
- 用户自己放的 CLIP、VAE 文件也列在 `text_encoders`、`vae` 里，照着名字写就会真的换上。种类不对会被拒绝。

## 常见的几种做法

- **LoRA**：`LoraLoaderModelOnly`（或 `LoraLoader`）。模型的 `takes_loras` 要是 true，LoRA 要和模型同一类，触发词写进提示词。触发词和类别在 `GET /loras`（没有 `comfy` 的那个）里。
- **图生图**：`LoadImage` → `VAEEncode` → `KSampler` 的 `latent_image`，`denoise` 0.4 到 0.8。写 1.0 等于没给图。
- **改图**（FLUX.2 Klein、Qwen Image 2.1、FLUX.3 Klein、Fibo 2、MiniMax H3 Image）：`LoadImage` → `VAEEncode` → `ReferenceLatent` 接在提示词后面，`denoise` 1.0，最多 4 张参考图。提示词直接写要改什么。
- **局部重绘**：把要重画的地方在 PNG 里擦成透明，`LoadImage` 的第二个输出就是遮罩，接 `VAEEncodeForInpaint` 或 `SetLatentNoiseMask`。或者另传一张黑白图，用 `LoadImageMask`，`channel` 写 `red`，白色是要重画的地方。遮罩外面保持原图。
- **放大**：`UpscaleModelLoader` + `ImageUpscaleWithModel`，结果最长边 4096。
- **去背景**：`LoadBackgroundRemovalModel` + `RemoveBackground`，再接 `InvertMask` 和 `JoinImageWithAlpha`。要先在“模型”页装 BiRefNet（182 MB，几秒一张）或 RMBG 3.0，不知道装了哪个就写 `birefnet.safetensors`，手机会用有的那个。
- **ControlNet**：SD 1.5 Swap 和 SDXL Swap 模型能用 canny、depth、openpose 三种，Anima 2B（Turbo 1.1、Turbo 1.2b）能用 depth 和 openpose（一个文件，568 MB，在“模型”页下载），Anima 2.9B（包括 Anime Coloring 2.0）不能用，一次一个，用 `ControlNetApplyAdvanced`。深度和姿势可以直接给照片，手机自己会算。Anima 上 `end_percent` 有效，作者建议 `strength` 0.8、`end_percent` 0.5；别的模型每一步都生效。
- **视频**（要先装视频模型）：Wan 2.2 5B 用 `Wan22ImageToVideoLatent`（接 `start_image` 就是图生视频），Wan 2.2 14B 用 `WanImageToVideo`，MiniMax H3 用 `MiniMaxH3ImageToVideo`（自带声音）；后面都是 `KSampler` → `VAEDecode` → `CreateVideo` → `SaveVideo`。成品在 `outputs.<节点编号>.images` 里。
- **动作迁移**：视频先用 `/upload/image` 传上来（字段名还是 `image`），`LoadVideo` → `GetVideoComponents` → `Wan22FunControlToVideo` 的 `control_video`。
- **歌**（要先装 ACE-Step 1.5）：`TextEncodeAceStepAudio1.5` + `EmptyAceStep1.5LatentAudio` → `KSampler` → `VAEDecodeAudio` → `SaveAudioAdvanced`，`KSampler` 用 8 步、`cfg` 1。成品在 `outputs.<节点编号>.audio` 里，格式是 `format` 里选的 flac、mp3 或 opus。
- **歌，用 ACE-Music V1 Flash**（要先装它，只在骁龙 8 Elite、8 Elite Gen 5、8 Gen 5 上能跑）：`CheckpointLoaderSimple`（`ace_music_v1_flash`）→ `TextEncodeAceMusicFlash`（`caption` 写风格、速度、调式和用什么语言唱，`lyrics` 写歌词，`duration` 是秒数）→ `EmptyAceMusicFlashLatentAudio`（`seconds` 接上一个节点的第二个输出）→ `KSampler`（15 步，`cfg` 1，`ab3`）→ `VAEDecodeAudio` → `SaveAudioAdvanced`。`use_abc` 写 `true` 会先写谱再唱。不收 LoRA，也不收自己写的 ABC 谱。

拿得到源码的话，`examples/comfyui/` 里每一种都有能直接发的工作流，`docs/支持的ComfyUI节点.md` 是全部节点的清单。

**做不到的，别写：** 第三方节点（ComfyUI-Impact、KJNodes、rgthree 等）、上面没写的视频和声音模型、给视频另配声音、IP-Adapter、把一次采样拆给两个 `KSamplerAdvanced`（Wan 2.2 14B 的高低噪两段除外）、除了放大以外直接处理潜空间的节点（先解码成图再处理）、分区域提示词、混合模型权重、一次超过 4 张。

---

# 应用自己的接口

不用写工作流，一个请求就能出图；搜索和下载 LoRA 也在这里。下面的例子用这两个变量，每个请求都要带 `Authorization` 头：

```sh
PHONE=http://<手机地址>:8821
AUTH="Authorization: Bearer <令牌>"
```

请求和回答都是 JSON。出错时状态码是 4xx 或 5xx，回答是 `{"error": "原因"}`，照原因改了再试。

**最重要的三条规矩：**

1. 生图一律「先提交，再查进度」：提交时带 `"wait": 0`，马上拿到任务编号，再用 `GET /runs/<编号>?wait=60` 查。
2. 超时或断线了，**不要重新提交**。图还在手机上继续画，先查 `GET /runs/last`，它就是最近那张。
3. 收到 409，回答里的 `run` 就是正在画的那个任务。先跟着它查完，再提交新的。

---

## 一、最快的用法：带 LoRA 生成一张图

**1. 看有哪些模型**

```sh
curl -H "$AUTH" $PHONE/models
```

每个模型里要看三项：

- `id`：后面请求里用它。
- `takes_loras`：`true` 才能挂 LoRA。
- `lora_base`：这个模型能用哪一类 LoRA。

普通的 SD 1.5 模型不能挂 LoRA。能挂的是 SD 1.5 Swap、SDXL Swap，以及 FLUX.2、Z-Image、Anima 这类 DiT 模型。别猜，以 `takes_loras` 为准。

**2. 看装了哪些 LoRA**

```sh
curl -H "$AUTH" $PHONE/loras
```

```json
{"loras": [{"name": "fox.safetensors", "base": "SDXL", "trigger": "fox style", "note": "fox style\n…"}]}
```

- `name`：LoRA 的名字，照抄，包括 `.safetensors`。
- `base`：要和模型的 `lora_base` 一样才合适。
- `trigger`：触发词。有就写进 `prompt`，不写的话很多 LoRA 几乎没效果。没有这一项就是没有记录触发词。

**3. 提交**

```sh
curl -H "$AUTH" -X POST $PHONE/run -d '{
  "flow": "txt2img",
  "model": "<模型 id>",
  "prompt": "fox style, a fox in the snow, detailed fur",
  "negative": "blurry, low quality",
  "loras": "fox.safetensors@0.8",
  "seed": 42,
  "wait": 0
}'
```

马上就会回答，图在后台画：

```json
{"run": "r…", "state": "starting", "stage": "loading the model", "status": "/runs/r…"}
```

- `loras` 的写法是 `文件名@强度`，几个之间用英文逗号隔开：`a.safetensors@0.8, b.safetensors@0.5`。强度一般 0.6 到 1。
- 名字写错会直接报错，不会悄悄漏掉。
- `flow` 用 `txt2img` 就行，换模型时会自动换成适合那个模型的节点。`GET /flows` 里它标着 `legacy`，意思是手机的界面上不再推荐，接口照样能用。
- 步数、CFG、采样器不写就用模型推荐的值。要改就加 `steps`、`cfg`、`scheduler`、`width`、`height`、`aspect`。
- `seed` 写 0 是每次随机。
- `wait` 是最多等几秒。写 `0` 立刻回答；写 `25` 就等 25 秒，这期间画完了会直接带上结果。不写 `wait` 会一直等到画完，大图容易超时，别这样用。

**4. 查进度**

```sh
curl -H "$AUTH" "$PHONE/runs/<编号>?wait=60"
```

`?wait=60` 的意思是：画完就立刻回答，没画完最多等 60 秒再告诉你进度。这个数要比你自己的 HTTP 超时短。没画完就接着查，不用另外 sleep。

```json
{"run": "r…", "state": "running", "step": 5, "total": 12, "step_ms": 21000, "eta_ms": 147000}
```

| `state` | 意思 |
|---|---|
| `starting` | 在加载模型，大模型可能要一分钟以上 |
| `running` | 在画，`step` / `total` 是第几步，`eta_ms` 是剩下的步数大约还要多久（之后还有解码） |
| `done` | 画好了，看 `results` |
| `error` | 没成，看 `error`，回答里会带上日志 `log` |
| `cancelled` | 被停掉了 |

**5. 取图**

```json
{"run": "r…", "state": "done", "ms": 21000, "warnings": [], "results": [{"kind": "image", "url": "/results/r…/output.png", "w": 1024, "h": 1024}]}
```

```sh
curl -H "$AUTH" -o out.png $PHONE/results/<编号>/output.png
```

`url` 照抄。手机只留最近 20 次的结果，要用就及时下载。先看 `error` 和 `warnings`，里面会写哪里没成或漏了什么。

### 找回超时的那张图

```sh
curl -H "$AUTH" $PHONE/runs/last      # 最近一次，不管画完没有
curl -H "$AUTH" $PHONE/runs           # 最近 30 次，最新的在前
```

每条都带 `prompt`，可以对一下是不是你要的那张。不管当初是怎么提交的（`/run`、`/tools/run`、`/sdapi`），都能在这里找到。如果写着「the app was closed while this ran」，就是手机把应用关掉了，这张才需要重新提交。括号里是安卓给的原因；写着「to free memory」是内存不够，先请用户关掉别的应用，或者换小一点的图，再重新提交。

### 画得很慢时

先看日志，知道慢在哪里再跟用户说：

```sh
curl -H "$AUTH" "$PHONE/runs/<编号>?log=1"
```

- **LoRA 数量**：FLUX.2、Z-Image、Anima 这类 DiT 模型，NPU 的快速通道最多同时用 3 个 LoRA。自带 LoRA 的模型（MOSS-Image、Anima 2.9B、Ideogram 4）和部分 fp8 模型是 2 个，两样都占的只有 1 个。超出时应用会先把较小的几个合成一个再画，效果一样，日志里有 `joined … into one LoRA`。合成要几秒，同样的文件和强度只合一次，所以别每张都改强度。合不了的（LoKr、LoHa、DoRA，或者层名写法不同）照样能用，但会慢，`warnings` 里会写。
- **尺寸**：1024×1536 的像素是 1024×1024 的 1.5 倍，每步至少慢这么多。先用 1024×1024 看效果，满意了再画大的。
- **内存**：日志里有 `streamed, … GiB at a time`，说明空闲内存不够，模型是一块一块读进来的，会慢很多。请用户关掉别的应用。
- **模型文件的格式**：K 量化的 GGUF（文件名带 `Q4_K_M`、`Q5_K`、`Q6_K` 这类）会跑在 CPU 上，慢十倍左右。请用户换成 Q8_0、Q4_0 或 fp8 版本。日志里写着 `running on the CPU` 或 `GPU` 时，也是没用上 NPU。
- **应用在后台**：读提示词和最后出图会变慢，手机还可能把应用关掉。请用户让 Dayhare 留在屏幕上或分屏，打开「在后台继续生成」，不要从最近任务里划掉。

---

## 二、没有合适的 LoRA：搜索并下载

```sh
curl -H "$AUTH" -X POST $PHONE/tools/search_loras -d '{"query": "pixel art", "model": "<模型 id>"}'
```

`model` 决定搜哪一类 LoRA，写上你准备用的那个模型。回答里每个 `hits` 有 `source`、`id`、`name` 和 `versions`（每个版本有 `id`、`mb`、`trigger`）。然后下载：

```sh
curl -H "$AUTH" -X POST $PHONE/tools/download_lora -d '{
  "source": "civitai", "id": "<hits 里的 id>", "version": "<versions 里的 id>", "model": "<模型 id>"
}'
```

回答里的 `installed` 就是新文件的名字，`trigger` 是触发词。直接拿去第一节第 3 步用。

文件大或网慢时也加上 `"wait": 0`，一样会拿到编号，用 `GET /runs/<编号>?wait=60` 查。下完后上面这些内容在 `result` 里。

- 默认搜 CivitAI，搜不通会自动换 Hugging Face。也可以自己写 `"source": "huggingface"`。
- 一次只能下载一个。
- 512 MB 以上的文件会先在手机上问用户，见第五节。
- 有些 LoRA 要 CivitAI 密钥才能下，这个密钥只能由用户在应用的设置里填。

---

## 三、图生图、局部重画

把图片转成 base64，放进图片节点：

```sh
curl -H "$AUTH" -X POST $PHONE/run -d '{
  "flow": "img2img", "model": "<模型 id>",
  "prompt": "watercolor painting", "denoise": 0.6,
  "images": {"image": "<图片的 base64>"},
  "loras": "watercolor.safetensors@0.8",
  "wait": 0
}'
```

`images` 里的 `image` 是节点的名字。别的流程先看 `GET /flows/<流程 id>`，里面有每个节点的名字、能改的设置和取值范围。所有流程在 `GET /flows`。

请求里不能写手机上的文件路径，会被拒绝。

---

## 四、自己搭流程（对话模式的全部功能）

`GET /tools` 会列出 20 个工具和参数，格式和大模型的 function calling 一样，可以直接放进你的 `tools`。每个工具这样调用：

```sh
curl -H "$AUTH" -X POST $PHONE/tools/<工具名> -d '{…参数…}'
```

| 工具 | 作用 |
|---|---|
| `list_models`、`list_flows` | 列出模型、流程 |
| `list_loras`、`search_loras`、`download_lora`、`delete_lora` | 列出、搜索、下载、删除 LoRA |
| `civitai_settings` | 查某个底模在 CivitAI 上最受欢迎的图用了什么参数、触发词 |
| `list_nodes`、`node_info` | 能用的 ComfyUI 节点；某个节点有哪些输入、输出、选项 |
| `set_workflow` | 把一整个 ComfyUI 工作流（API 格式）放到画布上，先检查，有错就一处都不改 |
| `new_flow` | 打开一个流程放到画布上。`comfy_` 开头的是 ComfyUI 节点搭的，优先用；`legacy` 为 true 的是旧的 |
| `get_canvas` | 看画布上现在有什么，改之前先看 |
| `set_params` | 改提示词、模型、LoRA、步数等，也能放图片 |
| `add_node`、`connect`、`disconnect`、`remove_node` | 加节点、连线、断开、删节点 |
| `run` | 渲染画布，回答和 `/run` 一样，也要带 `"wait": 0` |
| `run_status` | 查任务，和 `GET /runs/<编号>` 一样：`{"run": "<编号>", "wait": 60}`。不写 `run` 就是最近一次 |
| `save_flow` | 存成流程，用户能在应用的「流程 → 已保存」里打开 |

例子：

```sh
curl -H "$AUTH" -X POST $PHONE/tools/new_flow   -d '{"flow": "comfy_parts", "model": "<模型 id>", "unsaved": "discard"}'
curl -H "$AUTH" -X POST $PHONE/tools/set_params -d '{"prompt": "fox style, a fox", "loras": "fox.safetensors@0.8"}'
curl -H "$AUTH" -X POST $PHONE/tools/run        -d '{"wait": 0}'
curl -H "$AUTH" -X POST $PHONE/tools/run_status -d '{"wait": 60}'
curl -H "$AUTH" -X POST $PHONE/tools/save_flow  -d '{"name": "fox"}'
```

- 这是 API 自己的画布，不会动用户手机屏幕上的那张。想在用户的基础上改，用 `{"flow": "current"}` 打开一份副本。
- 画布上有没保存的改动时，`new_flow` 要带 `"unsaved"`：`"discard"` 丢掉，`"save"` 先存起来。不带会得到 409。
- `set_params` 放图片：`"images": {"image": "<base64>"}`；放之前的结果：`"input_images": {"image": "/results/…/output.png"}`。

---

## 五、要用户在手机上点头的事

这几件事你不能替用户答应，手机会弹出一条带按钮的通知：

- 删除 LoRA
- 覆盖一个不是由 API 存的流程
- 下载 512 MB 或更大的 LoRA

请求会等最多 2 分钟。用户点了同意才会做，点了取消、没有理会或关掉了通知权限，都会得到 403。收到 403 就告诉用户，不要反复重试。

---

## 六、其他

- **流式**：`/run`、`/tools/run`、`/tools/download_lora` 也可以加 `"stream": true`（和 `wait` 二选一），用 server-sent events 一步步告诉你，最后一条是 `done` 或 `error`。第一条 `start` 就带任务编号，记下来。没有动静时每 10 秒会来一行以 `:` 开头的注释，说明还活着，忽略它就好。用 curl 要加 `-N`，不然看不到中间的输出。你的工具如果要等命令结束才给输出，就别用流式，用上面的「先提交，再查进度」。
- **停下**：`POST /cancel`，停掉正在画的图或正在下的 LoRA。
- **提前收尾**：`POST /sdapi/v1/skip`，正在画的这张画完当前一步就出图，后面的照常画。Krea 2、Anima 这类 DiT 模型才行，SD 1.5 和 SDXL 上没有作用。
- **看图提问**：`POST /describe`，body 是 `{"image": "<base64 或 /results/ 地址>", "prompt": "问题"}`，手机上的 Qwen3-VL 4B 用文字回答。要先在“模型”页装它。
- **409 正在渲染**：一次只能画一张。回答里有 `run` 就跟着它查；没有就是用户自己在应用里画图，或者有 ComfyUI 工作流在画、在排队（`GET /queue` 看得到），等一会儿再试。
- **只会 Stable Diffusion WebUI 接口的程序**：地址填 `http://<手机地址>:8821/t/<令牌>`，用 `/sdapi/v1/txt2img`。只有文生图，没有 Hires. fix（`enable_hr` 不起作用）和图生图，要这两样就用 ComfyUI 接口。LoRA 写在提示词里：`<lora:fox:0.8>`（名字不带 `.safetensors`）。这种写法里名字写错会被跳过，图照画，`info` 里的 `warnings` 会写出来。LoRA 列表在 `/sdapi/v1/loras`，进度在 `/sdapi/v1/progress`，停下用 `POST /sdapi/v1/interrupt`，超时了用 `GET /runs/last` 找回那张图。
