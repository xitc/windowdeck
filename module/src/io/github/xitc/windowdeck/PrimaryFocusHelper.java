package io.github.xitc.windowdeck;

import android.util.Log;

/** Passive helper for restoring embedded primary-task input focus without touching Back orchestration. */
final class PrimaryFocusHelper {
 interface Host {
  boolean backgrounded();
  boolean closing();
  boolean resumed();
  boolean stopped();
  CanvasStage stage();
  void refreshIme();
 }

 private static final String TAG="WindowDeck";
 private final Host host;
 private final WorkbenchSession session;
 private final CanvasBinding rom;
 private final InteractionArbiter arbiter;

 PrimaryFocusHelper(Host host,WorkbenchSession session,CanvasBinding rom,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.rom=rom;this.arbiter=arbiter;
 }

 boolean backReady(){
  return host.resumed()&&!host.closing()&&!host.backgrounded()&&!host.stopped()
    &&!arbiter.anyActive(InteractionArbiter.BACK_READY_BLOCKERS)&&!session.slots.isEmpty();
 }

 boolean focusPrimary(String reason){
  // Menu dismissal is posted while layout snapshots are being prepared. Do not
  // insert a synchronous WM focus round trip ahead of their bounded callback.
  // The transition restores focus after settling; a cancelled prepare retries it.
  if(arbiter.isActive(InteractionArbiter.Kind.LAYOUT_PREP))return false;
  if(!backReady()||host.stage()==null||!host.stage().isShown()||arbiter.isActive(InteractionArbiter.Kind.ARRIVAL))return false;
  WorkbenchSlot main=session.slots.get(session.primary);
  if(main.released||main.taskId<0||main.pendingTask>=0)return false;
  host.refreshIme();
  try{
   rom.canvas.managerMethod("setFocusAppForEmbeddedTask").invoke(rom.manager,main.taskId);
   Log.i(TAG,"back_focus reason="+reason+" task="+main.taskId);
   HandoffDiagnostics.timeline(HandoffDiagnostics.Event.MAIN_FOCUS,reason,main.taskId);
   return true;
  }catch(Throwable e){
   Log.w(TAG,"back_focus_failed",e);
   return false;
  }
 }
}
