# Official ComfyUI templates, as test cases

Ten image templates of [Comfy-Org/workflow_templates](https://github.com/Comfy-Org/workflow_templates) (package `comfyui-workflow-templates-json` 0.1.168),
MIT License, Copyright (c) 2023-present Comfy Org: see `LICENSE`. Changed: turned from the editor's format into the API format (subgraphs
opened out, so node ids read `30:10`), and in `image_krea2_turbo_t2i`, `image_fibo2_edit_turbo_pe` and `image_moss_image_t2i` the switch of
the prompt enhancer is off, since `TextGenerateV2` does not exist here.

`ComfyExamplesTest` checks that each one is translated to one render of the right model.

`web/` has the same ten as the editor saves them. Changed: what only draws the page is left out (places, sizes, colours, groups).
`ComfyImportTest` checks that they come to the same as the API files.
