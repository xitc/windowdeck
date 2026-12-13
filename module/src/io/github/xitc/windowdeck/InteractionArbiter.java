package io.github.xitc.windowdeck;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Central interaction state and preemption arbiter for WorkbenchActivity controllers.
 *
 * <p>Replaces scattered cross-controller busy/dragging checks and direct abort calls with
 * registered state predicates, abort handlers, and named bitmask policies.
 */
final class InteractionArbiter {
 enum Kind {
  SIDE_SORT,
  CLOSE,
  CORNER_RESIZE,
  LEGACY_DRAG,
  LAYOUT_ANIMATION,
  ADD_ANIMATION,
  LAYOUT_PREP,
  SWITCH_PREP,
  ARRIVAL,
  SHORTCUT_ENTRANCE,
  PORTRAIT_DEFER,
  PORTRAIT_POSE_HELD,
  HANDOFF_PRESENTATION,
  PENDING_ENTRANCE,
  ENTRANCE_COVER,
  ENTRANCE_INPUT_BLOCK,
  TASK_ROTATION,
  REPLACEMENT,
  FULLSCREEN,
  HANG,
  RECOVERY,
  MODAL,
  LAYOUT_SWITCH_VISUALS,
  SIDE_SORT_MENU,
  REPLACEMENT_RETIRING;

  int bit() {
   return 1 << ordinal();
  }
 }

 static int mask(Kind... kinds) {
  int value = 0;
  for (Kind kind : kinds) value |= kind.bit();
  return value;
 }

 static final int DRAGGING = mask(
  Kind.CORNER_RESIZE, Kind.SIDE_SORT, Kind.CLOSE, Kind.LEGACY_DRAG);

 static final int DRAG_ABORT_TARGETS = mask(
  Kind.SIDE_SORT, Kind.CLOSE, Kind.LEGACY_DRAG);

 static final int PERSPECTIVE_BUSY = mask(
  Kind.LAYOUT_ANIMATION, Kind.ADD_ANIMATION, Kind.LAYOUT_PREP, Kind.SWITCH_PREP,
  Kind.ARRIVAL, Kind.SHORTCUT_ENTRANCE, Kind.PORTRAIT_DEFER,
  Kind.HANDOFF_PRESENTATION, Kind.TASK_ROTATION, Kind.REPLACEMENT,
  Kind.RECOVERY, Kind.SIDE_SORT, Kind.CLOSE, Kind.CORNER_RESIZE);

 static final int MOTION_INVALIDATORS = mask(
  Kind.LAYOUT_ANIMATION, Kind.ADD_ANIMATION, Kind.LAYOUT_PREP, Kind.SWITCH_PREP,
  Kind.TASK_ROTATION, Kind.REPLACEMENT, Kind.ARRIVAL, Kind.HANDOFF_PRESENTATION);

 static final int SIDE_SORT_START_BLOCKERS = mask(
  Kind.SIDE_SORT, Kind.CLOSE, Kind.CORNER_RESIZE, Kind.LEGACY_DRAG,
  Kind.RECOVERY, Kind.MODAL, Kind.LAYOUT_ANIMATION, Kind.ADD_ANIMATION,
  Kind.LAYOUT_PREP, Kind.SWITCH_PREP, Kind.ARRIVAL, Kind.PORTRAIT_DEFER,
  Kind.HANDOFF_PRESENTATION, Kind.PENDING_ENTRANCE, Kind.ENTRANCE_COVER,
  Kind.TASK_ROTATION, Kind.REPLACEMENT, Kind.FULLSCREEN, Kind.HANG);

 static final int CLOSE_ENV_BLOCKERS = mask(
  Kind.CLOSE, Kind.SIDE_SORT, Kind.CORNER_RESIZE, Kind.RECOVERY,
  Kind.LAYOUT_ANIMATION, Kind.ADD_ANIMATION, Kind.LAYOUT_PREP, Kind.SWITCH_PREP,
  Kind.ARRIVAL, Kind.SHORTCUT_ENTRANCE, Kind.PORTRAIT_DEFER,
  Kind.HANDOFF_PRESENTATION, Kind.PENDING_ENTRANCE, Kind.ENTRANCE_COVER,
  Kind.TASK_ROTATION, Kind.REPLACEMENT, Kind.FULLSCREEN, Kind.HANG);

 static final int CORNER_RESIZE_AVAILABLE_BLOCKERS = mask(
  Kind.SIDE_SORT, Kind.CLOSE, Kind.HANG, Kind.ARRIVAL, Kind.PORTRAIT_DEFER,
  Kind.HANDOFF_PRESENTATION, Kind.PENDING_ENTRANCE, Kind.ADD_ANIMATION,
  Kind.LAYOUT_PREP, Kind.SWITCH_PREP, Kind.REPLACEMENT, Kind.ENTRANCE_COVER);

 static final int CORNER_RESIZE_VALID_BLOCKERS = mask(
  Kind.TASK_ROTATION, Kind.LAYOUT_ANIMATION, Kind.RECOVERY, Kind.SIDE_SORT,
  Kind.CLOSE, Kind.MODAL, Kind.ARRIVAL, Kind.HANDOFF_PRESENTATION,
  Kind.PENDING_ENTRANCE, Kind.REPLACEMENT, Kind.SWITCH_PREP);

 static final int LAYOUT_PREP_BLOCKERS = mask(
  Kind.RECOVERY, Kind.CORNER_RESIZE, Kind.SIDE_SORT, Kind.CLOSE, Kind.LEGACY_DRAG,
  Kind.LAYOUT_ANIMATION, Kind.TASK_ROTATION, Kind.PENDING_ENTRANCE,
  Kind.ARRIVAL, Kind.ADD_ANIMATION, Kind.HANDOFF_PRESENTATION,
  Kind.SWITCH_PREP, Kind.REPLACEMENT);

 static final int BACK_READY_BLOCKERS = mask(
  Kind.CORNER_RESIZE, Kind.TASK_ROTATION, Kind.SWITCH_PREP, Kind.MODAL,
  Kind.RECOVERY, Kind.LAYOUT_ANIMATION, Kind.ENTRANCE_INPUT_BLOCK,
  Kind.HANDOFF_PRESENTATION, Kind.SIDE_SORT, Kind.CLOSE, Kind.LEGACY_DRAG);

 static final int ROTATION_BLOCKERS = mask(
  Kind.TASK_ROTATION, Kind.PENDING_ENTRANCE, Kind.ARRIVAL, Kind.PORTRAIT_POSE_HELD,
  Kind.RECOVERY, Kind.LAYOUT_ANIMATION, Kind.ADD_ANIMATION,
  Kind.CORNER_RESIZE, Kind.SIDE_SORT, Kind.CLOSE, Kind.LEGACY_DRAG);

 static final int SIDE_SORT_MENU_BUSY = mask(
  Kind.SIDE_SORT, Kind.CLOSE, Kind.RECOVERY, Kind.LAYOUT_ANIMATION,
  Kind.ADD_ANIMATION, Kind.TASK_ROTATION, Kind.REPLACEMENT);

 static final int LAYOUT_CHANGE_ABORT_TARGETS = mask(
  Kind.SHORTCUT_ENTRANCE, Kind.ARRIVAL);

 private final BooleanSupplier[] activeProbes = new BooleanSupplier[Kind.values().length];
 private final Consumer<String>[] abortHandlers = createAbortArray();
 private int abortingMask;
 private Kind poseOwner;

 @SuppressWarnings("unchecked")
 private static Consumer<String>[] createAbortArray() {
  return (Consumer<String>[]) new Consumer<?>[Kind.values().length];
 }

 void register(Kind kind, BooleanSupplier active) {
  register(kind, active, null);
 }

 void register(Kind kind, BooleanSupplier active, Consumer<String> onAbort) {
  int idx = kind.ordinal();
  activeProbes[idx] = active;
  if (onAbort != null) abortHandlers[idx] = onAbort;
 }

 void registerAbort(Kind kind, Consumer<String> onAbort) {
  abortHandlers[kind.ordinal()] = onAbort;
 }

 boolean isActive(Kind kind) {
  BooleanSupplier probe = activeProbes[kind.ordinal()];
  return probe != null && probe.getAsBoolean();
 }

 int activeMask() {
  int active = 0;
  Kind[] all = Kind.values();
  for (int i = 0; i < all.length; i++) {
   BooleanSupplier probe = activeProbes[i];
   if (probe != null && probe.getAsBoolean()) active |= (1 << i);
  }
  return active;
 }

 boolean anyActive(int mask) {
  int remaining = mask;
  while (remaining != 0) {
   int bit = remaining & -remaining;
   int idx = Integer.numberOfTrailingZeros(bit);
   BooleanSupplier probe = idx < activeProbes.length ? activeProbes[idx] : null;
   if (probe != null && probe.getAsBoolean()) return true;
   remaining ^= bit;
  }
  return false;
 }

 void abort(Kind kind, String reason) {
  int bit = kind.bit();
  if ((abortingMask & bit) != 0) return;
  Consumer<String> handler = abortHandlers[kind.ordinal()];
  if (handler == null) return;
  abortingMask |= bit;
  try {
   handler.accept(reason);
  } finally {
   abortingMask &= ~bit;
  }
 }

 void abortAll(int mask, String reason) {
  int remaining = mask;
  while (remaining != 0) {
   int bit = remaining & -remaining;
   int idx = Integer.numberOfTrailingZeros(bit);
   remaining ^= bit;
   if (idx < abortHandlers.length) abort(Kind.values()[idx], reason);
  }
 }

 void abortDrags(String reason) {
  abortAll(DRAG_ABORT_TARGETS, reason);
 }

 boolean claimPose(Kind owner) {
  if (poseOwner != null && poseOwner != owner && isActive(poseOwner)) return false;
  poseOwner = owner;
  return true;
 }

 void releasePose(Kind owner) {
  if (poseOwner == owner) poseOwner = null;
 }

 Kind poseOwner() {
  if (poseOwner != null && !isActive(poseOwner)) poseOwner = null;
  return poseOwner;
 }
}
