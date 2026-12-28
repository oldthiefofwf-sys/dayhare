package com.abrah.nightmare

import java.util.concurrent.atomic.AtomicReference

/**
 * ⭐⭐ One render at a time in this process — the canvas's Run (`HarnessViewModel.run`) and the
 * API's `/run` (`api/NightmareApi.kt`) share one backend with one generation mutex, and a
 * second graph landing mid-render would also relaunch it for another checkpoint.
 *
 * ⚠ A try-lock, never a wait: whoever loses is told who holds it ("the API is rendering"),
 * which beats a Run button that sits there for a minute for no visible reason.
 */
object RunLock {
    private val holder = AtomicReference<String?>(null)

    /** Who holds it ("canvas", "api"), or null. */
    val heldBy: String? get() = holder.get()

    /**
     * ⭐ Who waits for its turn (a ComfyUI workflow), or null. The API's next `/run` is refused meanwhile: the one that waits looks
     * every 0.4 s, so a call that came right as a render ended went first, and a caller that keeps calling kept the workflow out
     * (Xiaomi 15, 2026-12-26). ⚠ The person's own Run and the chat still go first.
     */
    @Volatile var next: String? = null

    /**
     * ⚠ [reentrant] for the canvas only: its own `busy` flag already stops a second Run, and a
     * view model whose run job never finished (a JVM test) must not lock out the next one.
     * The API and the agent are NOT reentrant — two `/run`s at once must be refused.
     */
    fun tryAcquire(who: String, reentrant: Boolean = false): Boolean =
        !(who == "api" && next != null) && holder.compareAndSet(null, who) || (reentrant && holder.get() == who)

    fun release(who: String) {
        holder.compareAndSet(who, null)
    }
}
