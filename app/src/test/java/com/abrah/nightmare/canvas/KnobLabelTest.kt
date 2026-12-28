package com.abrah.nightmare.canvas

import com.abrah.nightmare.NODE_TYPES
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ⭐ #7225: a knob with no string resource is drawn in English on every locale's card
 * ([knobLabel]'s fallback). Every built-in node's knob must have one. ⚠ But ComfyUI's nodes: their settings keep ComfyUI's names
 * in every language, which is what a workflow or a guide calls them.
 */
class KnobLabelTest {

    @Test
    fun everyBuiltInKnobIsTranslated() {
        val missing = NODE_TYPES.values.filter { !com.abrah.nightmare.api.comfy.ComfyCanvas.has(it.name) }
            .flatMap { t -> t.widgets.map { "${t.name}.${it.name}" to it.name } }
            .filter { (id, name) -> !hiddenKnob(com.abrah.nightmare.Node("n", id.substringBeforeLast('.')), name) }
            .filter { (_, name) -> name !in KNOB_RESOURCES }
            .map { it.first }
            .sorted()
        assertEquals(emptyList<String>(), missing)
    }
}
