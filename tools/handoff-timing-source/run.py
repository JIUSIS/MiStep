"""Static ordering guard for tail pre-queue, pre-commit and parallel side lease."""
from pathlib import Path
import sys

root = Path(__file__).resolve().parents[2]
src = root / "module/src/main/java/com/jiusis/mistep"
out = Path(sys.argv[1]) if len(sys.argv) > 1 else root / "build/tests/handoff-timing-source"
out.mkdir(parents=True, exist_ok=True)

motion = (src / "MiStepLegacyTaskMotion.java").read_text(encoding="utf-8")
host = (src / "MiStepHost.java").read_text(encoding="utf-8")
transfer = (src / "MiStepLegacyTaskTransfer.java").read_text(encoding="utf-8")
status = (src / "MiStepStatusBar.java").read_text(encoding="utf-8")
hot = (src / "HotZoneGesture.java").read_text(encoding="utf-8")

checks = 0


def check(value, why):
    global checks
    checks += 1
    if not value:
        raise AssertionError(why)


check("static final long DURATION_MS = 300L;" in motion, "legacy flip motion is 300ms")
check("static final float PRECOMMIT_VALUE = 0.99f;" in motion, "tail precommit threshold is .99")
check("static final float PREQUEUE_VALUE = 0.82f;" in motion, "early WCT prequeue threshold is .82 (visual safety proven on device)")
check("motion.setProgress(value -> {" in host, "Host observes real motion progress")
check("value >= MiStepLegacyTaskMotion.PREQUEUE_VALUE" in host, "prequeue uses the safe tail threshold")
check("transfer.prequeue();" in host, "Host prequeues the final WCT")
check("value < MiStepLegacyTaskMotion.PRECOMMIT_VALUE" in host, "precommit uses the .99 tail threshold")
check("flipDriver.start();" in host, "Host starts layout + ZOOM64 replay at tail")
check(host.index("flipDriver.await(ok -> {") < host.index("ready.accept(true);"),
      "animation end only submits after the shared precommit gate resolves")
check("void prequeue()" in transfer and 'call(queue, "queue", wct);' in transfer,
      "Transfer exposes a single-flight WCT prequeue")
check("queuedEarly = true;" in transfer and "if (queuedEarly && !rollback)" in transfer,
      "final submit reuses an already queued WCT")
check("legacy wct zoom stage=queueReused" in transfer, "no duplicate WCT queue on success")
check("if (queuedEarly) {" in transfer and "row(outgoing).leash != animatedOutgoing" in transfer,
      "tail animation validates unchanged leashes after early role WCT")
check("boolean queuedEarly" in transfer and "private boolean queuedEarly;" in transfer,
      "single-flight flag is tracked per transfer")
check("beforeRollback != null" in transfer and "motionStarted" in transfer,
      "pre-submit cancellation routes through beforeRollback for early mutation restore")
check("startLegacySidePrep(ticket, incoming" in host, "side lease prep starts before hidden/Host frame gates")
check("awaitLegacySidePrep(ticket, ticket.legacySidePrep" in host, "runLegacyTransfer consumes the early lease result")
check("if (prep.releaseRequested)" in host, "release-before-settle is deferred and sent after settlement")
check("settleLegacySidePrep(ticket, prep, true, null)" in host, "ack settles the shared lease state")
check("if (ticket.nativeFlip) statusBar.finish(ticket);" in host,
      "status bar lease is released at the committed landing for every flip, before focus callback")
check("nativeTopAppPolicyKnown" in status and "!nativeTopAppPolicyKnown || nativeTopAppHidesStatusBar" in status,
      "unknown/immersive policy still defers native status fade-in")
check("legacyPanelConsumed = true;" in hot, "native consumed right-corner move marks the stream")
check("(!legacyPanelRouting || legacyPanelConsumed)" in hot,
      "right corner claims on MOVE after native routing consumed it")
check("legacyPanelRouting && legacyPanelConsumed ? 0L : 65L" in hot
      and "final long delayMs = legacyRightCorner" in hot,
      "only legacy-consumed right-corner uses 0ms; all other entry paths restore 65ms guard")
check("transfer.hideOutgoingOnReturn(ticket != null && ticket.background);" in host
      and 'call(tx, "hide", old.leash);' in transfer
      and "ticket.handoffAttempted = ticket.handoffComplete = true;" in host,
      "background return hides outgoing in the final WCT/surface transaction, no later show")
check("legacy wct zoom stage=backgroundHide task=" in transfer
      and "legacy wct zoom stage=prequeue" in transfer and "legacy wct zoom stage=ready" in transfer,
      "background same-transaction hide is traceable in legacy wct zoom diagnostics")
check('XposedHelpers.callMethod(tx, ticket.background ? "hide" : "show", canonical);' in host,
      "canonical fullscreen task is hidden in its handoff transaction for background returns")
check("if (sideScrolling) finishSideScroll();" in host,
      "direct swap after scrolling settles the side offset before geometry capture")
check("mainCollision" in host and "application is the current main task" in host,
      "launchIntoSlot refuses to steal the current main task as an existing side task")
check("side launch admitted visible mode6" in host,
      "side launch admission waits for native running/mode6/visible")
check("(!legacyTaskView(side) && !presentsSlot(side) && !keepsOffscreenSideAlive(side))" in host
      and "包括副格滚动后离屏的已保留 owner" in host,
      "reassert wakes offscreen owners only for MIUI14 legacy; modern keeps presentsSlot filter")
check("background handoff: reparent unavailable; canonical already transfer-owned" in host
      and "if (!ticket.background) throw unavailable;" in host,
      "legacy background hide tolerates MIUI14 missing reparentToDisplayArea overload")
check('field(queue, "mInFlight") != null || !((Collection<?>) pending).isEmpty()' in transfer
      and "legacy wct zoom stage=prequeue skipped: queue busy" in transfer
      and "if (pinned) synchronized (lock)" in transfer and "removePin(incoming);" in transfer,
      "prequeue checks busy queue under pending->lock order and cleans pins on enqueue throw")
check("sideCompactionBackdrop" in host and "drawSideCompactionHints" in host
      and "beginSideCompactionBackdrop(host);" in host
      and "completeSideCompactionBackdrop(root);" in host
      and "sideCompactionLeases.add(new LiveSwapVisualLease" in host,
      "side compaction uses live backdrop plus leases and same-frame cleanup")
check("Rect.intersects(r, sideViewportBounds())" in host
      and "canvas.clipRect(viewport);" in host
      and "canvas.translate(r.left, r.top);" in host
      and "drawEmptyCellPlus(canvas, r.width(), r.height(), color, plus);" in host,
      "compaction hints keep unclipped full row rects; only viewport clips drawing")
check("Rect strip = liveSideStrip(layout);" in host
      and "screenW, screenH, strip, strip," in host
      and "layout == null || sideCompactionHintRects.isEmpty()" in host,
      "side compaction backdrop crops the live side strip incl. the 6px main-side seam")
check("mainSideAnimating" in host and "void animateMainSide(boolean right)" in host
      and "topBar.beginDirectionFlip(owner, right, 280L);" in host
      and "new android.view.animation.PathInterpolator(.34f, .69f, .1f, 1.0f)" in host,
      "topbar main-side switch drives a 280ms real-surface animation with mirrored topbar flip")
check("MiStepWorkspaceBackdrop.acquire(ctx, main, root.getWindowToken(), wallpaperBackdrop" in host
      and "drawMainSideSwitchHints" in host
      and "slot.view.setTranslationX(baseX.get(i) + (to - from) * p);" in host,
      "switch hangs a physical wallpaper backdrop with pre-drawn target plus signs and slides real side views")
check("shiftSideViewportCrop" in host and "setWindowCrop\", sideViewport" in host
      and "position 保持 (0,0)" in host,
      "side viewport crop shifts horizontally while its position stays (0,0)")
check("cancelDirectionFlip(mainSideAnimOwner, mainOnRight)" in host
      and "mainSideMoving.get(i).view.setTranslationX(mainSideBaseX.get(i))" in host
      and "retiring.close();" in host,
      "switch cancel restores topbar, real-view translations, leases and closes backdrop")

# ---- beta51: main side switch flash / darkness / bounds / animator guards ----
animate_start = host.index("private void animateMainSide(boolean right)")
animate_end = host.index("private float sideCellLeft", animate_start)
animate = host[animate_start:animate_end]
acquire_at = animate.index("MiStepWorkspaceBackdrop.acquire(ctx, main, root.getWindowToken(), wallpaperBackdrop")
lease_at = animate.index("mainSideLeases.add(new LiveSwapVisualLease(backing, hint));")
start_at = animate.index("startMainSideSwitch(animOwner, oldLayout, target")
check(lease_at > animate.index("mainSideBackdrop = backdrop;") > acquire_at and lease_at < start_at,
      "beta51: leases are taken only after the wallpaper backdrop is shown, before the animation starts")
check(animate.rfind("new LiveSwapVisualLease", 0, acquire_at) == -1,
      "beta51: nothing hides side backings or hints before MiStepWorkspaceBackdrop.acquire returns")
check("canvas.drawColor(HyperOsStyle.topWallpaperTint(ctx));" in host
      and host.index("canvas.drawColor(HyperOsStyle.topWallpaperTint(ctx));",
                     host.index("private void drawMainSideSwitchHints(")) < host.index("canvas.save()",
                     host.index("private void drawMainSideSwitchHints(")),
      "beta51: switch hints start with the same top wallpaper tint as the static side backings")
hint_body = host[host.index("private void drawMainSideSwitchHints("):host.index("private void startMainSideSwitch(")]
check("drawMainSideSwitchHintsOnSide(canvas, oldLayout, color, plus, true)" in host
      and "drawMainSideSwitchHintsOnSide(canvas, target, color, plus, false)" in host
      and "canvas.clipRect(liveSideStrip(geometry));" in host,
      "beta51: both old and target side plus signs are pre-drawn, each clipped to its own liveSideStrip")
check("final float viewportDx = target.sideViewportLeft - oldLayout.sideViewportLeft;" in animate
      and "newStrip.left - oldStrip.left" not in animate,
      "beta51: viewportDx matches the real side cell translation (incl. the 6px seam)")
check(animate.count("for (int i = 1; i < slots.length; i++)") >= 2
      and "if (i == SLOT_TOP) continue;" in animate and "if (!presentsSlot(slot)) continue;" in animate,
      "beta51: moving collection and hint leases cover every row up to slots.length minus SLOT_TOP")
finish_body = host[host.index("private void finishMainSideSwitch("):host.index("private void setMainSideInstant(")]
check("for (int i = 1; i < slots.length; i++)" in finish_body
      and "if (i == SLOT_TOP) continue;" in finish_body
      and "if (slot == null || !presentsSlot(slot)) continue;" in finish_body
      and "updateHint(slot);" in finish_body,
      "beta51: landing updateHint loop covers every visible row, skipping SLOT_TOP")
start_body = host[host.index("private void startMainSideSwitch("):host.index("private void shiftSideViewportCrop(")]
check("private android.animation.ValueAnimator mainSideAnimator;" in host
      and "mainSideAnimator = animator;" in start_body and "animator.setStartDelay(16L);" in start_body,
      "beta51: the switch animator is a field and starts on the same 16ms beat as WMS")
cancel_body = host[host.index("private void cancelMainSideSwitch()"):host.index("private void applyMainLayout(")]
check("mainSideAnimator.cancel();" in cancel_body and "mainSideAnimator = null;" in cancel_body,
      "beta51: cancelMainSideSwitch cancels and clears the animator handle")
check("}, 40L);" in finish_body and "if (generation != zoomCommandGeneration) return;" in finish_body
      and "final long generation = zoomCommandGeneration;" in finish_body
      and "writeZoom(true);" in finish_body,
      "beta51: steady writeZoom is re-checked and deferred 40ms after the animation completes")


# ---- beta53: direct side-launch center zoom pop guards ----
for symbol in ("SideLaunchZoomGeometry", "armSideLaunchPop", "startSideLaunchPop",
               "finishSideLaunchPop", "cancelSideLaunchPop", "cancelAllSideLaunchPops"):
    check(symbol in host, "beta53: MiStepHost must use " + symbol)


def host_method(signature):
    i = host.index(signature)
    b = host.index("{", i)
    d = 1
    j = b + 1
    while d:
        d += (host[j] == "{") - (host[j] == "}")
        j += 1
    return host[b:j]


begin_body = host_method("private void beginSideLaunchPopBackdrop(Slot slot)")
check("new LiveSwapVisualLease(null, slot.hint)" in begin_body,
      "beta53: launch backdrop only leases the slot hint, never the side backing")
begin_code = "\n".join(line for line in begin_body.splitlines() if not line.strip().startswith("//"))
check("sideBackingViews" not in begin_code and "new LiveSwapVisualLease(sideBackingViews" not in begin_code,
      "beta53: launch backdrop must never hide sideBackingViews (owns the 6px main-side seam)")
check("Rect fullCell = new Rect(clip);" in begin_body and "clip.intersect(viewport)" in begin_body,
      "beta53: backdrop keeps the full cell for the centered plus and clips to slot viewport intersection")
check("MiStepLiveBackdrop.create(liveHostRootSurface(), wallpaperBackdrop" in begin_body
      and "screenW, screenH, clip, clip," in begin_body,
      "beta53: launch backdrop is a real Z=-100 live wallpaper layer for one cell")

draw_body = host_method("private void drawSingleSlotLaunchBackdrop(android.graphics.Canvas canvas, Rect clip, Rect fullCell)")
check("canvas.drawColor(HyperOsStyle.topWallpaperTint(ctx));" in draw_body,
      "beta53: launch backdrop starts with the same top wallpaper tint as beta51")
check(draw_body.index("drawColor(HyperOsStyle.topWallpaperTint(ctx))") < draw_body.index("canvas.scale("),
      "beta53: tint is drawn before wallpaper/plus")

prepare_body = host_method("private void prepareCellSurface(Slot slot)")
pend_at = prepare_body.index("if (slot.launchPopPending)")
zero_at = prepare_body.index('"setAlpha", surface, 0f')
normal_at = prepare_body.index('"setAlpha", surface, workspaceAlpha')
check(pend_at < zero_at < normal_at, "beta53: prepareCellSurface locks container alpha=0 before the normal path")
check("beginSideLaunchPopBackdrop(slot);" in prepare_body[pend_at:zero_at]
      and 'slot.view.setAlpha(1f)' in prepare_body[pend_at:zero_at],
      "beta53: backdrop is mounted and the SurfaceView stays alpha=1 before locking the container")

arm_body = host_method("private void armSideLaunchPop(Slot slot)")
check("SideLaunchZoomGeometry.shouldAnimate(slot.index, SLOT_MAIN, SLOT_TOP, false" in arm_body
      and "slot.launchPopPending = true;" in arm_body
      and "cancelSideLaunchPop(slot, false);" in arm_body,
      "beta53: armSideLaunchPop gates on geometry and resets per-slot pending state")
choose_body = host_method("private void chooseExistingOrLaunch(Slot slot, Intent launch, String label, String pkg)")
check(host.count("armSideLaunchPop(slot);") == 1 and "armSideLaunchPop(slot);" in choose_body,
      "beta53: only the launchIntoSlot dispatch arms the pop (never collection/promotion/resume)")
check("launchPopDeferCompact = true;" in host and "private void finishSideLaunchPop(Slot slot, long gen)" in host,
      "beta53: compaction is deferred until the pop lands")

start_body = host_method("private void startSideLaunchPop(final Slot slot, final int retry)")
check("ValueAnimator.areAnimatorsEnabled()" in start_body
      and "liveLeash == null || container == null" in start_body
      and "retry < 10" in start_body,
      "beta53: pop validates scene/state/animators and retries the leash up to 10 times")
check("new android.view.animation.PathInterpolator(0.22f, 0.85f, 0.18f, 1.0f)" in start_body,
      "beta53: pop easing is the monotonic 0.22/0.85/0.18/1.0 path interpolator")
check("anim.setDuration(SideLaunchZoomGeometry.DURATION_MS);" in start_body
      and "anim.setStartDelay(SideLaunchZoomGeometry.START_DELAY_MS);" in start_body
      and "anim.setInterpolator(null);" in start_body,
      "beta53: animator is linear internally so raw alpha progress stays independent from eased scale")
check("SideLaunchZoomGeometry.sample(raw, eased, scaleFor(slot)," in start_body
      and "slot.launchPopFactor = f.factor;" in start_body
      and "slot.launchPopAlpha = f.alpha;" in start_body,
      "beta53: every animation frame samples the pure geometry with live leash and current scale")
check("writeSideLaunchPopTransform(tx, slot, liveLeash, SideLaunchZoomGeometry.START_SCALE, 0f);" in start_body
      and '"show", container' in start_body and "appendSlotViewport(tx, slot);" in start_body,
      "beta53: atomic first frame writes 0.65x alpha=0 leash, container show and slot viewport in one tx")
check("slot.launchPopAnimator = null;" in host_method("private void finishSideLaunchPop(Slot slot, long gen)")
      and "restoreSideLaunchPopSurface(slot);" in host_method("private void finishSideLaunchPop(Slot slot, long gen)")
      and "retiring.closeAfterFrame(root)" in host_method("private void finishSideLaunchPop(Slot slot, long gen)"),
      "beta53: finish restores full-size surfaces, hint and closes the backdrop after the landing frame")
write_body = host_method("private void writeSideLaunchPopTransform(Object tx, Slot slot, Object leash, float factor, float alpha)")
check('"setPosition", leash' in write_body and '"setMatrix", leash' in write_body
      and '"setAlpha", leash' in write_body and "slot.cellBackground" in write_body
      and '"setPosition", bg' in write_body and '"setMatrix", bg' in write_body
      and '"setAlpha", bg' in write_body,
      "beta53: leash and valid cellBackground get the same center-scale/alpha transform")
check("mSurfaceControl" not in write_body and "slot.view" not in write_body,
      "beta53: pop never moves/scales the TaskView parent mSurfaceControl or its View")
cancel_body = host_method("private void cancelSideLaunchPop(Slot slot, boolean restoreSurface)")
check("slot.launchPopGeneration++" in cancel_body and "slot.launchPopAnimator = null;" in cancel_body
      and "slot.launchPopPending = false;" in cancel_body and "slot.launchPopDeferCompact = false;" in cancel_body
      and "slot.launchPopFactor = 1f;" in cancel_body and "slot.launchPopAlpha = 1f;" in cancel_body
      and "slot.launchPopBackdrop.close();" in cancel_body and "slot.launchPopBackdrop = null;" in cancel_body,
      "beta53: cancel bumps the generation, cancels the animator, clears flags and immediately closes the backdrop")
check("restoreSideLaunchPopSurface(slot);" in cancel_body and "updateCellSurfaceVisibility(slot);" in cancel_body,
      "beta53: cancel restores the real surface alpha/scale when requested")
check("cancelAllSideLaunchPops();" in host_method("private void suspendSession(String reason)")
      and "cancelAllSideLaunchPops();" in host_method("private boolean retainWorkspaceForLock()")
      and "cancelAllSideLaunchPops();" in host_method("private void refreshDisplayGeometry()")
      and "cancelAllSideLaunchPops();" in host_method("private void animateMainSide(boolean right)")
      and "cancelAllSideLaunchPops();" in host_method("private void animateSideCompaction()"),
      "beta53: suspend/lock/geometry/main-side switch/compaction all cancel any launch pop")
check("cancelSideLaunchPop(slot, false);" in host_method("private void clearSlot(Slot slot)")
      and "cancelSideLaunchPop(slot, true);" in host_method("private void onSlotTapped(int slotIndex)")
      and "cancelSideLaunchPop(slot, true);" in host_method("private void dismissSideToBackground(Slot slot)")
      and "cancelSideLaunchPop(slot, true);" in host_method("private void adoptionFailed(Slot slot, LiveTask task, boolean claimed, String error, Consumer<String> failure)"),
      "beta53: clear/tap/dismiss/adoption-failure all release the pop state")
check("cancelSideLaunchPop(slot, true);" in host_method("private void startSlot(final Slot slot, Intent launch, String label)")
      and "cancelSideLaunchPop(slot, true);" in host_method("private void chooseExistingOrLaunch(Slot slot, Intent launch, String label, String pkg)"),
      "beta53: startSlot and chooseExistingOrLaunch failures cancel the pop")
check("slot.launchPopPending" in host_method("private void prepareCellSurface(Slot slot)")
      and "slot.launchPopPending" in host_method("private boolean ownsCellPresentation(Slot slot)"),
      "beta53: pending pop blocks presentation ownership until animation ends")
pop_start = host.index("beta53：应用直接打开到副格 · 中心放大")
pop_end = host.index("private static void log(String msg) {", pop_start)
pop_block = host[pop_start:pop_end]
check(not any(bad in pop_block for bad in ("Bitmap", "ImageView", "drawBitmap", "setImageBitmap", "snapshot")),
      "beta53: pop geometry/backdrop never uses screenshots or Bitmaps as an application replacement")


# ---- beta54: quick side smooth scroll, fixed 3-slot readiness, adoption same-tx mask ----
manifest = (root / "module/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
import re as _re
scope = _re.search(r'name="xposedscope"[^>]*value="([^"]*)"', manifest)
check(scope is not None and "com.miui.home" not in scope.group(1),
      "beta54: xposedscope must not add com.miui.home")
quick_block = host[host.index("private boolean launchQuickIntoSideSlot("):host.index("private boolean awaitQuickSideSurface(")]
check("animateSideOffset(target, Math.min(320L, 210L + 40L * Math.abs(target - old))" in quick_block
      and "commitSideScrollPosition();" in quick_block and "awaitQuickSideSurface(slot, launch, label, epoch, 0);" in quick_block
      and "sideOffset = Math.min(maxSideOffset(), slot.sideRow);" not in quick_block
      and "quick side zoom scroll start from=" in quick_block and "quick side zoom scroll settled row=" in quick_block,
      "beta54: quick launch outside viewport must smooth animateSideOffset then commit+await (no instant hard jump)")
check("QuickAppLaunchPolicy.targetScrollRow(old, slot.sideRow," in quick_block
      and "awaitQuickAppendedSideSlot(entry, launch, epoch, 0)" in host
      and "quick side append timeout; fallback to main launch" in host,
      "beta54: full infinite-window tail requests appendSideRow and polls for an empty created row")
await_block = host[host.index("private boolean awaitQuickSideSurface("):host.index("private void openSettingsInMain(")]
check("QuickAppLaunchPolicy.sideSurfaceReady(slot.sideRow, slot.sideShown," in await_block
      and "presentsSlot(slot), created))" in await_block,
      "beta54: awaitQuickSideSurface uses sideSurfaceReady (fixes fixed 3-slot sideShown timeout)")
legacy_block = host[host.index("private void runLegacyTransfer("):host.index("private MiStepLegacyTaskTransfer.Key legacyKey(")]
check("ticket == null && incoming != null && !collect && slot.launchPopPending" in legacy_block
      and "writeSideLaunchPopTransform(tx, slot, popLeash," in legacy_block
      and "SideLaunchZoomGeometry.START_SCALE, 0f);" in legacy_block
      and 'XposedHelpers.callMethod(tx, "setAlpha", popParent, 0f);' in legacy_block
      and "legacy launch pop precommit mask failed: " in legacy_block,
      "beta54: legacy adoption onSurfaceCommit re-locks leash 0.65 alpha0 + parent alpha0 in the same final tx")
anim_start = host.index('installed.addAll(XposedBridge.hookAllMethods(trans, "startAnimation"')
anim_end = host.index('installed.addAll(XposedBridge.hookAllMethods(control, "prepareCloseAnimation"', anim_start)
anim_block = host[anim_start:anim_end]
check("side launch zoom pop pre-animation mask failed: " in anim_block
      and 'XposedHelpers.callMethod(popChange, "getMode")' in anim_block
      and 'XposedHelpers.callMethod(popChange, "getLeash")' in anim_block
      and "popMode != 1" in anim_block,
      "beta54: TaskViewTransitions.startAnimation masks opening leash in start/finish tx while launchPopPending")


# ---- beta55: main corner hooks, live-swap guard, routing-cancel cleanup ----
lg = (src / "MiStepLiveSwapGuard.java").read_text(encoding="utf-8")
lss = (src / "MiStepLiveSwapSession.java").read_text(encoding="utf-8")
scope2 = _re.search(r'name="xposedscope"[^>]*value="([^"]*)"', manifest)
check(scope2 is not None and "com.miui.home" not in scope2.group(1), "beta55: no new com.miui.home scope")
check("private static final ThreadLocal<Integer> sOwnDepth" in lg and "static void arm(Object ownerToken, int[] layerIds)" in lg
      and "static void disarm(Object ownerToken)" in lg and "static void runOwn(Runnable action)" in lg
      and "p.setResult(p.thisObject);" in lg and "p.setResult(null)" not in lg
      and '"setPosition", "setMatrix", "setScale", "reparent", "setLayer",\n                    "setRelativeLayer", "hide"' in lg
      and "live swap zoom guard blocked op=" in lg and "seq > 6" in lg,
      "beta55: guard is depth/token-scoped and blocks with fluent p.thisObject (never null)")
ss = lss.index("backend.apply(start);")
aa = lss.index("MiStepLiveSwapGuard.arm(this, guardLayers);")
an = lss.index("backend.animate(duration, this::onFrame", aa)
check(ss < aa < an, "beta55: arm after backend.apply(start) and before backend.animate")
of = lss.index("private void onFrame(")
check("MiStepLiveSwapGuard.runOwn(() -> {" in lss[of:lss.index("private void finish(", of)],
      "beta55: onFrame wraps own paint/apply in runOwn")
for sig in ("private void finishNow(", "private void onConsumed(", "private void complete("):
    i = lss.index(sig); j = lss.index("{", i)
    check("MiStepLiveSwapGuard.disarm(this);" in lss[j:j+220], "beta55: disarm at " + sig)
check("MiStepLiveSwapGuard.disarm(this);" in lss[lss.index("} catch (Throwable error) {", aa):lss.index("return true;", aa)],
      "beta55: start catch path disarms before finish(true,error)")
check("if (MiStepLiveSwapGuard.isGuardedSurface(sc))" in host
      and "private boolean applyScaleTransform(Slot slot, Object sc)" in host
      and "if (MiStepLiveSwapGuard.isGuardedSurface(frame.leash))" in host,
      "beta55: Host applyScaleTransform + appendRetainedSurfaces double guards")
check("private Runnable sideScrollCancelled;" in host and "private void releaseSideScrollCancelled()" in host
      and "releaseSideScrollCancelled();" in host[host.index("private void cancelSideAnimator()"):host.index("private boolean isSideMotionRunning()")]
      and "sideScrollCancelled = () -> quickLaunchRouting = false;" in host
      and "sideScrollCancelled = null;" in host,
      "beta55: cancelSideAnimator releases quickLaunchRouting via sideScrollCancelled")




# task2 gates
cancel_body = host[host.index("private void cancelSideLaunchPop(Slot slot, boolean restoreSurface) {"):host.index("private void cancelAllSideLaunchPops()")]
check("boolean hadPop = slot.launchPopPending || slot.launchPopAnimator != null" in cancel_body
      and "if (!hadPop) return;" in cancel_body, "beta57: cancelSideLaunchPop hadPop early return")
restore_body = host[host.index("private void restoreSideLaunchPopSurface(Slot slot) {"):host.index("private void startSideLaunchPop(")]
check("slot == null || holdsLiveFlipZoom() || slot.promoting || !mayWriteSideSurface(slot)" in restore_body
      and "MiStepLiveSwapGuard.isGuardedSurface(leash)" in restore_body,
      "beta57: restoreSideLaunchPopSurface live-flip/promoting/mayWrite/guard gates")
ri = host.index("private void refreshDisplayGeometry() {")
refresh = host[ri:host.index("private void ", ri + 10)]
check("cancelAllSideLaunchPops();" not in refresh[:refresh.index("if (oldWidth == newWidth")],
      "beta57: refreshDisplayGeometry must not cancel pops before the geometry-changed guard")
check("cancelAllSideLaunchPops();" in refresh, "beta57: refreshDisplayGeometry cancels only after confirmed geometry change path")
# task3 keepalive
kv = (src / "SideViewportKeepAlivePolicy.java").read_text(encoding="utf-8")
check("static boolean keepPrepared(" in kv and "static boolean keepsOffscreenAlive(" in kv,
      "beta57: pure SideViewportKeepAlivePolicy exists")
check("private boolean keepsOffscreenSideAlive(Slot slot)" in host
      and "SideViewportKeepAlivePolicy.keepsOffscreenAlive(sideScrolling," in host,
      "beta57: host keepsOffscreenSideAlive delegates to policy")
apply = host[host.index("private void applySideRow(Slot slot, float offset, boolean scrolling) {"):host.index("private void placeSideView(")]
check("SideViewportKeepAlivePolicy.keepPrepared(scrolling, sideScrolling," in apply
      and "boolean nearViewport = scrolling && nearSideViewport(slot.sideRow, offset);" in apply,
      "beta57: applySideRow uses keepPrepared for offscreen occupied keepalive")
lay = host[host.index("private void layoutSideViewport(boolean all) {"):host.index("private void syncSideViewportFocus()")]
check("!nearSideViewport(slot.sideRow, sideOffset) && !keepsOffscreenSideAlive(slot)" in lay
      and "if (nearSideViewport(slot.sideRow, sideOffset) || keepsOffscreenSideAlive(slot))" in lay,
      "beta57: layoutSideViewport(false) never kicks live offscreen rows out of sideAttached")
check("(!legacyTaskView(side) && !presentsSlot(side) && !keepsOffscreenSideAlive(side))" in host
      and "presentsSlot(side) || keepsOffscreenSideAlive(side) || (warming && side == slot)" in host
      and "(!presentsSlot(side) && !keepsOffscreenSideAlive(side)) && (!warming || side != slot)" in host
      and "if (!warming && !presentsSlot(slot) && !keepsOffscreenSideAlive(slot)) return;" in host
      and "(warming || presentsSlot(slot) || keepsOffscreenSideAlive(slot)) && canRender(slot)" in host,
      "beta57: reassert / repair / visibilityCurrent include keepsOffscreenSideAlive; focus stays sideShown")
check("boolean offscreenAlive = !onScreen && keepsOffscreenSideAlive(slot)" in host
      and "hiddenRows.add(slot.taskToken);" in host and 'roleWct(wct, "setForceTranslucent", token, true, null);' in host,
      "beta57: confirmRetainedResume wakes offscreen alive rows without failing detail")
check('focusable = s.sideRow < 0 || s.sideShown' in host or 'focusable = s.sideRow<0 || s.sideShown' in host,
      "beta57: offscreen keepalive rows do not take focus")


# ---- beta58: retained resume non-fatal + desktop bridge remote transition abort ----
cr = host[host.index("private void confirmRetainedResume("):host.index("private void finishRetainedResumeCheck(")]
check('if (detail == null) detail = "task hidden slot=" + slot.index;' in cr
      and '// 离屏保活格慢半拍不阻断工作区揭示；仅加入唤醒事务，不置 detail。' in cr
      and 'hiddenRows.add(slot.taskToken);' in cr and 'if (!onScreen && !offscreenAlive) continue;' in cr
      and 'slot.view == null || slot.view.getVisibility() != View.VISIBLE)) continue;' in cr,
      "beta58: onScreen hidden rows add wake token without clearing hiddenRows; offscreen alive does not set detail")
bridge = (src / "MiStepDesktopLaunchBridge.java").read_text(encoding="utf-8")
check("abortCallerRemoteTransition(Object[] args)" in bridge and 'getHyperRemoteTransition' in bridge
      and 'onTransitionAbort' in bridge and 'onTransitionConsumed' in bridge and 'getRemoteAnimationAdapter' in bridge
      and 'getRunner' in bridge and 'onAnimationCancelled' in bridge
      and 'desktop launch bridge zoom aborted caller remote transition' in bridge
      and bridge.count('abortCallerRemoteTransition(args);') == 2,
      "beta58: bridge aborts caller hyper/remote/legacy transition outside lock on both retained launch routes")


# ---- beta59: main-corner removal reverse guards (keep live-swap guard / beta57 / beta58 guards above) ----
he = (src / "HostEntry.java").read_text(encoding="utf-8")
for absent in ("MiStepMainCorner.java", "MainScreenCornerPolicy.java", "../tests/MainScreenCornerPolicyTest.java"):
    check(not (src / absent).exists(), "beta59: removed main-corner file must not exist: " + absent)
check(not (root / "tests/MainScreenCornerPolicyTest.java").exists(), "beta59: MainScreenCornerPolicyTest removed")
for forbidden in ("MiStepMainCorner", "MainScreenCornerPolicy", "installMainCornerSuppression",
                  "mainCornerTransferBusy", "isActiveSideToken", "legacyDesktopOpenEligible", "main open zoom corner"):
    check(forbidden not in host, "beta59: MiStepHost no longer contains " + forbidden)
    check(forbidden not in he, "beta59: HostEntry no longer contains " + forbidden)
check('MiStepLiveSwapGuard.setLogger(HostEntry::log);' in he and 'MiStepLiveSwapGuard.install(cl);' in he,
      "beta59: live-swap guard install remains intact")
check('abortCallerRemoteTransition(args);' in he or 'abortCallerRemoteTransition(args);' in (src / "MiStepDesktopLaunchBridge.java").read_text(encoding="utf-8"),
      "beta59: beta58 bridge abort remains intact")

print(f"handoff timing / corner source ordering checks={checks} passed")
