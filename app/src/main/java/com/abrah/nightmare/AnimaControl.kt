package com.abrah.nightmare

import android.content.Context

/**
 * ⭐⭐ Anima's ControlNet: one file that reads DEPTH, for a depth map and, drawn as a figure's depth ([com.abrah.nightmare.pose.DepthFigure]),
 * for a pose. The node has the Swap models' own knobs, panel and pictures; what differs stays in here.
 *
 * TaihoC's weights, non-commercial, so in the GitHub build alone, and fetched from the author's page at one revision, checked by
 * its SHA-256 ([ControlNetCatalog]). The engine takes them at launch ([ContextKey.control]) and a picture per render (interface 112).
 *
 * ⭐ Together with a character picture ([SnapRef]) and with a mask (the Inpaint node): both drawn on the S25, 2026-12-27.
 */
object AnimaControl {

    const val ID = "anima_control"

    /** ⚠ A picture sent to an engine launched without it fails; with it and no picture a render is what it was. */
    const val ENV = "NM_ANIMA_CONTROL"

    /** The author's own settings: how strongly, and for which share of the steps, from the first. */
    const val STRENGTH = "0.8"
    const val END = 0.5

    val inBuild: Boolean get() = !BuildConfig.PLAY

    /** ⭐ Whether an [family] node has it at all. ⚠ The NPU DiT only: the QNN Anima is a fixed graph. */
    fun takes(family: Family?, inBuild: Boolean = this.inBuild): Boolean = inBuild && family == Family.ANIMA_DIT

    /**
     * ⭐ Whether the file fits [spec]. It was made beside Anima 2B's 28 blocks, and the engine refuses it beside 2.9B's 40 ("does not
     * fit this model (4 blocks beside 40)", Xiaomi 15, 2026-12-30): asked here, before 568 MB are fetched for nothing.
     */
    fun fits(spec: ModelSpec?): Boolean = spec?.anima29 != true

    /** ⭐ The kinds [spec] can be steered by on this phone, the file installed or not. */
    fun kindsOn(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps(), hexAnima: Boolean = DitRoute.hexAnima(spec)): List<String> =
        if (takes(spec.family) && fits(spec) && runsOn(caps, hexAnima)) SwapInputs.kindsFor(spec.family) else emptyList()

    /** ⭐ What [node] is steered by, [SwapInputs.NONE] for nothing. ⚠ canny too: a kind this model does not read, left by another. */
    fun kind(family: Family?, node: Node): String =
        node.params[SdSampler.CONTROLNET]?.takeIf { takes(family) && it in SwapInputs.typesFor(family) && fits(modelOf(family, node)) } ?: SwapInputs.NONE

    /** ⚠ A node that names no model runs on the selected one ([SdSampler]). */
    private fun modelOf(family: Family?, node: Node): ModelSpec? =
        node.params["model"]?.let { ModelCatalog.byId(it) } ?: SelectedModel.spec.takeIf { node.params["model"] == null && it.family == family }

    fun on(family: Family?, node: Node): Boolean = kind(family, node) != SwapInputs.NONE

    /** ⭐ The chips SnapRef runs on, by the same rule: our own engine on an NPU it was measured on. */
    fun runsOn(caps: DeviceProbe.Caps, hexAnima: Boolean = false): Boolean = SnapRef.runsOn(caps, hexAnima)

    /** ⭐ Whether Run stops to offer the download. */
    fun asks(family: Family, node: Node, caps: DeviceProbe.Caps, installed: Boolean): Boolean =
        on(family, node) && runsOn(caps) && !installed

    fun env(context: Context): Map<String, String> = mapOf(ENV to SwapInputs.controlnetFile(context, ID).absolutePath)
}

/** ⭐ A depth picture for one Anima render: exactly the render's size, near is bright. */
class DepthControl(val png: ByteArray, val strength: Double, val end: Double = AnimaControl.END)
