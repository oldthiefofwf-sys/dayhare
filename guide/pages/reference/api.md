---
title: "Local API: your phone as an image server"
description: "Let other devices on your network make pictures on your phone. With an AUTOMATIC1111-style txt2img endpoint. Off by default."
---

# Local API

Another device on your Wi-Fi or tailnet (a script, a desktop app, an AI agent) can run your
flows on the phone through a small HTTP API. It is **off by default**.

## Turning it on

**Settings → Advanced → API → Listen on the local network.** The app shows the address to use
(`http://<phone>:8821`) and a **token**. While it listens, a notification says so; its **Stop**
turns the API off. **New token** cuts off every client that had the old one.

Only addresses on your own network are answered: home and office ranges, and Tailscale's
`100.64.x.x`–`100.127.x.x`. A connection that arrives over mobile data is refused; one
through a VPN such as Tailscale works on any network. Every call except `/info` needs the token:

```
Authorization: Bearer <token>
```

**From a web page.** A browser refuses to read another site's answers unless the server allows it.
Turn on **Allow browser pages** under the API switch: every answer then carries the CORS headers
(`Access-Control-Allow-Origin: *`), and a browser's `OPTIONS` preflight is answered without the token.
Every real call still needs it. `EventSource` cannot send headers, so give it `?token=<token>`.

**On Android 17 and newer** the phone asks to let Nightmare reach nearby devices when you turn the API
on. Allow it, or devices on your Wi-Fi get no answer: their calls time out. If you refused, the API
section shows **Allow access**. Tailscale and apps on the phone itself work without it.

## Calls

| call | what it does |
|---|---|
| `GET /info` | the app, its version, whether it is rendering |
| `GET /models` | installed checkpoints and video models: id, family, native size, steps / CFG / scheduler, `ksampler` (the same sampler as ComfyUI's KSampler names it: `sampler_name` and `scheduler`), `takes_loras`, and `lora_base`, the kind of LoRA that fits |
| `GET /flows` | the recipes (`comfy_parts`, `comfy_i2i`, `comfy_t2v`, … of ComfyUI's nodes; `txt2img`, `img2img`, `inpaint`, … of the app's own, with `legacy` true where a ComfyUI one does the same), your saved flows (`saved:<name>`) `current`, which is what is on the phone's canvas, and `api`, which is on the [API's own](#the-chats-tools) |
| `GET /flows/<id>` | a flow's nodes with every setting each one takes |
| `POST /run` | runs a flow as described below |
| `GET /runs/<run>` | how far a run is, and what it made, see [Long renders](#long-renders) |
| `GET /runs/last`, `GET /runs` | the newest run; the newest 30 |
| `GET /results/<run>/<file>` | a result picture (PNG) or clip (MP4) |
| `GET /loras` | the installed LoRAs: the name to use, the model family each fits, its trigger words |
| `GET /tools` | the chat's tools as function schemas, see [below](#the-chats-tools) |
| `POST /tools/<name>` | calls one, with its arguments as the JSON body |
| `POST /cancel` | stops the API's render, or its LoRA download |
| `POST /describe` | asks the phone's vision model about a picture ([below](#asking-about-a-picture)); `POST /vlm` is the same call |

## Apps that speak Automatic1111's API

Apps made for the Stable Diffusion WebUI (Automatic1111), such as Layla, can use the phone as their image
server. Give them `http://<phone>:8821` as the WebUI address and the token as the password (any user
name; it goes as HTTP Basic). An app with no password field takes `http://<phone>:8821/t/<token>` as the address.

| call | what it does |
|---|---|
| `POST /sdapi/v1/txt2img` | text to image: `prompt`, `negative_prompt`, `steps`, `cfg_scale`, `width`, `height`, `seed`, `sampler_name`, `batch_size` (up to 4 pictures). Answers `{"images": [<base64 PNG>], "parameters", "info"}` |
| `GET /sdapi/v1/sd-models` | your installed image models |
| `GET`, `POST /sdapi/v1/options` | `sd_model_checkpoint`: the model the next picture uses (the app's selected one until set) |
| `GET /sdapi/v1/samplers` | the sampler names |
| `GET /sdapi/v1/loras` | the installed LoRAs, by the name a `<lora:name:0.8>` in the prompt takes |
| `GET /sdapi/v1/progress` | how far the current picture is: `progress`, `eta_relative` (seconds), and `state` with the step and, as `job`, the run |
| `POST /sdapi/v1/interrupt` | stops what is being drawn, as `POST /cancel` |
| `POST /sdapi/v1/skip` | **Finish now**: the picture ends after the step that runs and is kept, the rest of a batch goes on. DiT models only (Krea 2, Anima, FLUX.2 …); nothing happens on SD 1.5 and SDXL |

The app's own defaults are not errors here: a sampler the model does not have keeps the model's own, and
a size becomes the nearest one the model renders (SDXL and Anima: the nearest shape). `info` says what ran, and its
`warnings` what was left out, such as a LoRA that is not installed. An app that gave up on a slow picture finds it with
`GET /runs/last`.

## Programs that speak ComfyUI's API

A program or agent written for ComfyUI can send its workflow to the phone. Give it `http://<phone>:8821/t/<token>/comfy` as the
server's address (a program that can send the `Authorization` header may leave `/t/<token>` out). The workflow is ComfyUI's;
the picture is made by the app's own engine.

| call | what it does |
|---|---|
| `POST /prompt` | a workflow in the **API format** (in ComfyUI: Workflow → Export (API)), queued behind what already waits; answers `prompt_id` |
| `GET /ws?clientId=…` | the events of the run over a WebSocket: `executing`, `progress`, `executed`, and the previews of `SaveImageWebsocket` |
| `GET /history/<prompt_id>`, `GET /view?filename=…` | what came of it, and the pictures |
| `GET /jobs/<prompt_id>` | where it stands: `pending`, `in_progress`, `completed`, `failed` or `cancelled`. `404` is a run this phone no longer knows, as after the app was closed; `/history` answers `{}` both then and while it still renders |
| `POST /upload/image`, `POST /upload/mask` | a picture for `LoadImage`, or a video (`.mp4`) for `LoadVideo` |
| `GET /queue`, `POST /queue`, `POST /interrupt`, `POST /history` | what runs and waits; stop, delete, clear |
| `GET /object_info`, `GET /models/<folder>` | the nodes that work here, with this phone's models, text encoders, VAEs and LoRAs as their choices |

**What works.** About 150 of ComfyUI's built-in nodes: the loaders (checkpoint, or diffusion model, CLIP and VAE one by one), LoRAs,
the prompt nodes, `KSampler` and the custom samplers, image to image, inpainting and outpainting, reference pictures, ControlNet on the
SD 1.5 Swap and SDXL Swap models and, by depth or pose, on Anima, upscaling, background removal, and the nodes that crop, scale and join pictures and masks. Video with Wan 2.2 (5B, 14B image to video, Fun Control) and
MiniMax H3 (`Wan22ImageToVideoLatent`, `WanImageToVideo`, `Wan22FunControlToVideo`, `MiniMaxH3ImageToVideo`, … into `CreateVideo` and
`SaveVideo`), and songs with ACE-Step 1.5 and ACE-Music V1 Flash, saved as the FLAC, MP3 or Opus the save node names.
`GET /object_info` is the list.

**What does not.** Custom nodes; a render stopped half way and finished by another sampler (but for the two of Wan 2.2 14B); other
video and audio models; a sound of your own under a clip; anything that changes
the model's inside. A workflow is checked whole before anything runs: the `400` names every node that is in the way and, in `use_instead`,
what to write in its place. What has no equal but does no harm (a schedule the engine lacks, a size the model does not render) runs,
and `notes` in the answer says what was done instead. `"check_only": true` beside `"prompt"` checks and renders nothing.

**Names.** The usual file names are understood: `z_image_turbo_bf16.safetensors`, `qwen_3_4b.safetensors` or `ae.safetensors` mean the
phone's copy of the same model, text encoder or VAE, whatever its format.

**A text encoder or VAE of your own** goes in the folder `_text_encoders` (`.gguf`, Q4_0 or Q8_0) or `_vae` (`.safetensors`) of the models
folder, and `CLIPLoader` and `VAELoader` list it. A file of another kind than the model reads is refused. Video and music models run with
their own files.

A workflow and `/run` share one engine: each waits for, or is told of, the other. The history lasts as long as the app is open.

## Running a flow

```sh
curl -H "Authorization: Bearer $TOKEN" -X POST http://192.168.0.4:8821/run -d '{
  "flow": "txt2img",
  "model": "absolutereality",
  "prompt": "a lighthouse on a cliff at sunset",
  "seed": 42, "steps": 20
}'
```

The answer lists the results: `{"run": "…", "results": [{"url": "/results/…/output.png", …}]}`.
Add `"stream": true` to follow the render as server-sent events: each node, the step count and
the run log's lines, ending in a `done` (or `error`) event with the same answer.

What you can set:

- **`flow`**: a recipe id, `saved:<name>`, `current` or `api`; or **`graph`**, a whole flow as the `.json` the app
  shares (Flows → Saved → share).
- **`model`**: every generate node switches to it, with its steps, CFG and scheduler.
- **`prompt`**, **`negative`**: every prompt node.
- **`seed`**, **`subseed`**, **`subseed_strength`**, **`steps`**, **`cfg`**, **`denoise`**, **`scheduler`**, **`width`**, **`height`**, **`aspect`**, **`loras`**: every image or inpaint node that has the setting. For a video or music node use `params`, as in `{"video": {"seed": "42"}}` (`GET /flows/<id>` gives the node's name).
- **`params`**: any setting of any node: `{"generate": {"controlnet": "canny"}}`. `"keep_body": "true"` with a ready pose on Anima keeps the person's own build. A frame is `x`, `y`, `w`, `h`
  as fractions of the picture, and may hang off it: `{"inpaint": {"x": "-0.2", "y": "-0.2", "w": "1.4", "h": "1.4"}}`
  outpaints a border all round (the editor stops at about 1.41 times the picture per side). On the DiT models
  (FLUX.2, Z-Image, MOSS-Image and the rest) a frame sent without `width` / `height` renders in the frame's shape
  with the node's pixel count, as the editor would; send a size to choose it yourself.
- **`images`**: a picture for an image node, base64: `{"image": "<base64>"}`.
- **`videos`**: a clip for a video node, base64 MP4: `{"clip": "<base64>"}` (Motion transfer's driving video, `flow: "motion"`).

A name the flow does not have, or a value it does not accept, is refused with a sentence saying
which. Nothing runs. An empty picture is skipped the way the Run button skips it (a warning in
`warnings`). One render at a time: while the app itself is rendering, `/run` answers `409`.

Results are kept for the last 20 runs. They are not added to the app's Results.

## Long renders

A big picture on a big model takes minutes, longer than most programs wait for an answer. The render does not stop when the
caller gives up, so **do not send it again**. Start it, then ask:

```sh
curl -H "Authorization: Bearer $TOKEN" -X POST http://192.168.0.4:8821/run -d '{"flow": "txt2img", "prompt": "a lighthouse", "wait": 0}'
curl -H "Authorization: Bearer $TOKEN" "http://192.168.0.4:8821/runs/<run>?wait=60"
```

- **`"wait"`** on `/run`: the most seconds to wait for the end. The answer has the `run` id and its `state`; `0` answers at
  once. Ended in time, it has the results too. Without `wait` the call answers at the end, as it always did.
- **`GET /runs/<run>`**: `state` is `starting` (the model loads), `running`, `done`, `error` or `cancelled`. While it runs there
  are `step`, `total`, `step_ms` and `eta_ms`, the time the steps left take (the decode comes after them). Once done, `results`.
  **`?wait=60`** holds the answer until the run ends, 60 seconds at most (up to 300): keep it below your program's own limit.
  **`?log=1`** adds the run's log: where the model runs, and whether it fits in memory whole.
- **Lost the answer?** `GET /runs/last` is the newest run, however it was started, over or not. A `409` because the API is
  rendering names that run in `run`.

With `"stream": true` the head and a `start` event with the run id come at once, and a comment line (`: …`) every ten seconds
while nothing else happens. A program that collects the whole answer before it shows any of it sees nothing until the end:
`curl` needs `-N`.

An app the phone closes takes its render with it; the run then says `error`. Keep Nightmare in the recent apps, and allow
**Keep rendering in the background** in its settings.

## LoRAs

A model takes LoRAs when `GET /models` says `"takes_loras": true`: the SD 1.5 and SDXL **Swap** models and the DiT
models. The LoRAs that fit are those whose `base` in `GET /loras` is its `lora_base`. Then either way works on `/run`:

```sh
curl -H "Authorization: Bearer $TOKEN" -X POST http://192.168.0.4:8821/run -d '{
  "flow": "swap_t2i", "model": "<id>",
  "prompt": "fox style, a fox in the snow",
  "loras": "fox.safetensors@0.8"
}'
```

- **`loras`**: `file@strength`, several with a comma between them. A name that is not installed is an error.
- **In the prompt**: `<lora:fox:0.8>`, as in the app; the A1111 calls take this one. A name that is not installed is
  skipped, the picture is made without it, and `warnings` says so.

Put a LoRA's `trigger` words in the prompt too: many do little without them.

**How many.** On a DiT model the NPU's fast path takes three LoRAs, two on a model with a LoRA of its own (MOSS-Image, Anima
2.9B, Ideogram 4) or an fp8 file with scaled weights, one on a model that is both. With more of them, the smallest are joined into one file before the
render, which adds the same to the picture; the log says so. It takes seconds once for each set of strengths, and the space of
the files in the app's cache. LoRAs that cannot be joined (LoKr, LoHa, DoRA, or made with other layer names) still work, at the
slow path's speed, and `warnings` says so.

## The chat's tools

Everything the app's chat can do is a call here, so an agent of yours can search for a LoRA, download it, build a flow and
render it. `GET /tools` lists the tools in the shape the `tools` array of a chat completion takes. `POST /tools/<name>`
calls one:

```sh
curl -H "Authorization: Bearer $TOKEN" -X POST http://192.168.0.4:8821/tools/search_loras -d '{"query": "pixel art", "model": "<id>"}'
curl -H "Authorization: Bearer $TOKEN" -X POST http://192.168.0.4:8821/tools/download_lora -d '{"source": "civitai", "id": "<id>", "version": "<version>", "model": "<id>"}'
```

| tool | what it does |
|---|---|
| `list_models`, `list_flows` | what is installed, what can be opened |
| `list_loras`, `search_loras`, `download_lora`, `delete_lora` | the LoRAs on the phone, and on CivitAI or Hugging Face |
| `civitai_settings` | what a checkpoint's best-liked CivitAI pictures used: sampler, steps, CFG, size, trigger words |
| `list_nodes`, `node_info` | ComfyUI's nodes that work here; what one takes and gives |
| `set_workflow` | puts a whole workflow in ComfyUI's API format on the canvas, checked first |
| `new_flow`, `get_canvas`, `set_params`, `add_node`, `connect`, `disconnect`, `remove_node` | build and edit a flow |
| `run` | renders it: the same answer, events and errors as `/run`, and its `wait` |
| `run_status` | what `GET /runs/<run>` says: `{"run": "…", "wait": 60}`; the newest render without `run` |
| `save_flow` | puts it in Flows → Saved, for you to open in the app |

**The API has a canvas of its own.** These tools never touch the one on the phone's screen. `new_flow` with
`{"flow": "current"}` opens a copy of yours. When the API's canvas has edits that are not saved, `new_flow` needs
`"unsaved": "discard"` or `"save"`, and answers `409` without it. `"flow": "api"` on `/run` renders that canvas with other
settings, without changing it.

**Pictures** go into an image node with `set_params`: `"images": {"image": "<base64>"}`, or
`"input_images": {"image": "/results/<run>/<file>"}` for an earlier result. A call cannot name a file on the phone.

**What only you can allow.** Deleting a LoRA, replacing a saved flow the API did not write, and a LoRA of 512 MB or more are
asked about in a notification on the phone. The call waits up to two minutes for your tap; no tap, or notifications turned
off, is a no (`403`). The program that calls cannot answer for you.

`"stream": true` on `run` and `download_lora` sends server-sent events: the render's as on `/run`, a download's
`progress`, then `done` or `error`. One LoRA downloads at a time. `"wait"` works on both, with an id for `run_status`.

## Asking about a picture

`POST /describe` puts a question about a picture to Qwen3-VL 4B, the model behind **Describe**, and answers with text.
Download it in the app first (**Models → Tools**); the API never starts a download.

```sh
curl -H "Authorization: Bearer $TOKEN" -X POST http://192.168.0.4:8821/describe -d '{
  "image": "/results/<run>/output.png",
  "prompt": "Is the face sharp, and how many fingers does each hand show?",
  "max_tokens": 200
}'
```

The answer is `{"text": "…", "ms": 1830}`.

- **`image`**: a PNG or JPEG in base64, or the `url` of a result picture of this API, so it need not be downloaded and sent back.
  A clip is not read: send one of its frames.
- **`prompt`**: your question; or **`style`**: what Describe writes, `prose`, `tags`, `layout` (MOSS-Image) or `flaws` (a negative prompt). One of the two.
- **`max_tokens`**: the longest answer, 1 to 1024. A question gets 256 unless you say otherwise.
- **`unload`**: `true` ends the model after this answer, which frees about 4 GB for the next render. Otherwise it stays loaded for 90 seconds.

| answer | why |
|---|---|
| `400` | the body, the prompt or the picture cannot be used; the sentence says what is wrong |
| `401` | no token, or a wrong one |
| `404` | no such result |
| `409` | not now: a picture or a song is being made and there is no memory for both, or another answer is being written. Try again later |
| `503` | the model is not installed, or cannot run on this phone |

A `/run` that arrives while an answer is being written waits for it, then renders.
