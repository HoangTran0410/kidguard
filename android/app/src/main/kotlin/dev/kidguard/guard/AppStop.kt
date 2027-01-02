package dev.kidguard

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** What to do with an app that must stop. Android-free, unit-tested (AppStopTest). */
object AppStopLogic {
    /** A blocked app that is still on screen in a small window this long after we closed it gets a real force-stop (when adb is there). */
    const val CHECK_MS = 1_500L
    /** At most one automatic force-stop per app in this time: an app that restarts itself must not keep our adb busy. */
    const val FORCE_GAP_MS = 60_000L

    /** Null = may stop it, else the answer for the parent. Same guard as clearData: never the system, phone, keyboard, launcher, KidGuard. */
    fun refusal(pkg: String, self: String, never: Set<String>, installed: Boolean): String? = when {
        !Debloat.validPkg(pkg) -> "bad pkg"
        !Debloat.canClear(pkg, self, never) -> "protected"
        !installed -> "not installed"
        else -> null
    }

    fun forceCmd(pkg: String): String? = if (Debloat.validPkg(pkg)) "am force-stop --user 0 $pkg && echo done" else null

    /** Small windows to close: the ones of a blocked app. */
    fun left(pips: Collection<String>, blocked: Set<String>, prot: Set<String>, self: String): Set<String> =
        pips.filter { it in blocked && it !in prot && it != self }.toSet()

    fun mayForce(lastAt: Long, now: Long): Boolean = now - lastAt >= FORCE_GAP_MS || now < lastAt
}

/**
 * Stops an app for real, also in the background. Two users:
 *  - command `appStop {pkg}` (the parent's "Tắt app" button): [stop];
 *  - a blocked app that lives on after it left the front (INCIDENT 2027-01-02: YouTube went on in its picture-in-picture
 *    window once the time was up; Home is what starts that window): [sweep], from the window events and every guard tick.
 */
object AppStop {
    private const val TAG = "KidGuard"
    private val main = Handler(Looper.getMainLooper())
    private val forced = HashMap<String, Long>()

    /** Package -> root node of each picture-in-picture window on screen. Empty without accessibility. */
    private fun pips(): Map<String, AccessibilityNodeInfo> = runCatching {
        val svc = Acc.running ?: return emptyMap()
        svc.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isInPictureInPictureMode }
            .mapNotNull { w -> w.root?.let { r -> r.packageName?.toString()?.let { p -> p to r } } }.toMap()
    }.getOrDefault(emptyMap())

    /** The system's own "close" for that small window (what TalkBack users get). */
    private fun dismiss(root: AccessibilityNodeInfo): Boolean = runCatching { root.performAction(AccessibilityNodeInfo.ACTION_DISMISS) }.getOrDefault(false)

    /** Blocks (adb): not on the main thread. */
    private fun force(ctx: Context, pkg: String): Boolean =
        SelfAdb.hasKey(ctx) && runCatching { SelfAdb.run(ctx, AppStopLogic.forceCmd(pkg)!!) }.getOrNull()?.trim() == "done"

    /** Apps the rules stop now whose small window or sound goes on: close / pause them, force-stop the ones that stay. Cheap when there is none. */
    fun sweep(ctx: Context, blocked: Set<String>, prot: Set<String>) {
        if (blocked.isEmpty() || Flavor.HOME) return
        BasicMedia.pauseAll(ctx, blocked - prot)
        val open = pips(); val left = AppStopLogic.left(open.keys, blocked, prot, ctx.packageName)
        if (left.isEmpty()) return
        for (p in left) Log.i(TAG, "blocked app in a small window: $p closed=${dismiss(open.getValue(p))}")
        main.postDelayed({
            val now = System.currentTimeMillis()
            val stay = AppStopLogic.left(pips().keys, blocked, prot, ctx.packageName)
                .filter { p -> synchronized(forced) { AppStopLogic.mayForce(forced[p] ?: 0L, now).also { if (it) forced[p] = now } } }
            if (stay.isNotEmpty()) Thread({ for (p in stay) Log.i(TAG, "small window stayed: $p force-stop=${force(ctx, p)}") }, "app-stop").start()
        }, AppStopLogic.CHECK_MS)
    }

    /**
     * Parent's button. "ok" = force-stopped (our own adb) | "closed" = left the screen, its small window and sound stopped, but
     * Android may keep a part of it running (no adb) | "protected" | "not installed" | "bad pkg". Blocks: not on the main thread.
     */
    fun stop(ctx: Context, s: Store, pkg: String): String {
        if (Flavor.HOME) return "unsupported"
        val inst = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
        AppStopLogic.refusal(pkg, ctx.packageName, Policy.neverHide(ctx), inst)?.let { return it }
        BasicMedia.pauseAll(ctx, setOf(pkg))
        val done = force(ctx, pkg)
        if (!done) {
            // no shell: leave it (Home), close the small window Home may have opened, then drop its cached processes
            val front = runCatching { Acc.running?.rootInActiveWindow?.packageName?.toString() }.getOrNull() == pkg
            if (front) { Acc.running?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME); Thread.sleep(900) }
            pips()[pkg]?.let { dismiss(it); Thread.sleep(600) }
            runCatching { ctx.getSystemService(ActivityManager::class.java)?.killBackgroundProcesses(pkg) }
        }
        s.log(R.string.log_app_stop, Policy.labelOf(ctx, pkg))
        return if (done) "ok" else "closed"
    }
}
