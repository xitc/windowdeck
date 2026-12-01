package io.github.xitc.windowdeck;

import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceControl;
import android.view.ViewTreeObserver;
import android.widget.Toast;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.Executor;

/** Experimental content viewport resize, confined to this workbench's task tokens. */
final class InternalImeController {
 private static final String TAG="WindowDeck";
 private final WorkbenchActivity host;
 private final android.os.Handler syncCallbacks;
 private final Set<WorkbenchSlot> rejected=Collections.newSetFromMap(new IdentityHashMap<WorkbenchSlot,Boolean>());
 private ImeTaskResize api;
 private WorkbenchSlot owner;
 private int task=-1,keyboard,keyboardTop,generation;
 private Configuration saved;
 private final Rect base=new Rect();
 private long deadline;
 private final ImeSyncGate syncGate=new ImeSyncGate();
 private boolean awaitingSync,restoreRequested;
 private SurfaceControl.Transaction readyTransaction;
 private ViewTreeObserver.OnPreDrawListener readyDraw;
 private WorkbenchSlot fullscreenSlot;
 private CardMotion.Pose fullscreenPose;
 private boolean known,claimed,paused,queued,pending,committing,restoring,unavailable,transitionRunning;
 private Runnable transition;
 private final Runnable tick=this::tick;
 InternalImeController(WorkbenchActivity host){this.host=host;syncCallbacks=new android.os.Handler(host.handler.getLooper());}
 private boolean busy(){
  return host.layout.switching()||host.layout.layoutPreparation!=null||host.layout.switchPreparation.pending()
   ||host.layout.addAnimation!=null||host.arrival.screenArrival||host.portrait.poseHeld||host.portrait.deferPortrait
   ||host.handoff.handoffPresentation||host.handoff.entrance.pending()!=null||host.identity.taskRotationRun!=null
   ||host.menu.recovering||host.replacements.current()!=null||host.sideSort.active()||host.cornerResize.active();
 }
 private WorkbenchSlot primary(){
  return host.session.slots.isEmpty()?null:host.session.slots.get(host.session.primary);
 }
 private boolean eligible(WorkbenchSlot s){
  return s!=null&&!s.released&&s.embedded&&s.taskId>=0&&s.surface!=null&&s.card!=null
   &&s.orientationAxis!=2&&!s.taskOrientation.hasLandscapeActivity()&&!s.baseRenderBounds.isEmpty()
   &&s.baseRenderBounds.height()>s.baseRenderBounds.width()&&!s.layoutResize.pending
   &&ImeViewportPolicy.compatible(s.component.getPackageName())
   &&!rejected.contains(s)&&host.surfaces.layoutResizable(s)&&wantsIme(s);
 }
 private boolean wantsIme(WorkbenchSlot s){
  try{
   Object info=host.rom.canvas.taskInfo.get(s.surface);
   return info!=null&&info.getClass().getField("taskId").getInt(info)==s.taskId
    &&(info.getClass().getField("requestedVisibleTypes").getInt(info)&8)!=0;
  }catch(Exception unavailable){return false;}
 }
 boolean update(int bottom,int top,boolean displayKnown){
  keyboard=bottom;keyboardTop=top;known=displayKnown;
  boolean running=!paused&&host.resumed&&host.initialized&&!host.closing&&!host.stopped&&!host.backgrounded;
  if(!running)return false;
  if(!busy()&&transition==null&&!transitionRunning)
   claimed=!unavailable&&known&&keyboard>host.contentSystemInsets.bottom&&!CanvasImeBridge.floating()&&eligible(primary());
  if(owner!=null)claimed=true; // Restore before allowing the old global padding path.
  if(keyboard>0||owner!=null||transition!=null)queue();
  return claimed;
 }
 private void queue(){if(!queued&&!paused&&!host.closing){queued=true;host.handler.postDelayed(tick,80);}}
 private void tick(){
  queued=false;
  if(paused||host.closing||host.stopped||host.backgrounded||!host.resumed)return;
  if(owner!=null&&(owner.taskId!=task||owner.released||!owner.embedded)){release(owner,false);}
  if(owner!=null&&pending){confirm();if(pending){queue();return;}}
  if(transition!=null&&owner==null){
   Runnable action=transition;transition=null;transitionRunning=true;
   try{action.run();}finally{transitionRunning=false;releaseFullscreenHold(!host.closing);queue();}return;
  }
  if(busy()){if(owner!=null)restore();queue();return;}
  if(owner!=null&&(owner!=primary()||!base.equals(owner.baseRenderBounds)||!eligible(owner)
    ||!known||keyboard<=host.contentSystemInsets.bottom||CanvasImeBridge.floating()))restore();
  if(owner==null&&!pending&&transition==null){
   host.applyImeInsets();
   WorkbenchSlot s=primary();
   if(claimed&&eligible(s)&&!host.stage.isLayoutRequested()&&!s.card.isLayoutRequested()){
    int[] position=new int[2];s.card.getLocationOnScreen(position);
    int h=ImeViewport.height(s.baseRenderBounds.width(),s.baseRenderBounds.height(),s.card.getWidth(),s.card.getHeight(),position[1],keyboardTop);
    if(h<0){rejected.add(s);claimed=false;host.applyImeInsets();}
    else if(h<s.baseRenderBounds.height())begin(s,h);
   }
  }else if(owner!=null&&!pending&&!restoring){
   int[] position=new int[2];owner.card.getLocationOnScreen(position);
   int h=ImeViewport.height(base.width(),base.height(),owner.card.getWidth(),owner.card.getHeight(),position[1],keyboardTop);
   if(h<0){rejected.add(owner);restore();}
   else if(h==base.height())restore();
   else if(h!=owner.imeHeight)submit(h,false);
  }
  if(keyboard>0||owner!=null||transition!=null)queue();
 }
 private void begin(WorkbenchSlot s,int height){
  try{
   if(api==null)api=new ImeTaskResize(host.rom);
   Configuration cfg=api.config(s);
   if(cfg.orientation!=Configuration.ORIENTATION_PORTRAIT||cfg.screenWidthDp<=0||cfg.screenHeightDp<=0
     ||cfg.smallestScreenWidthDp<=0||!s.baseRenderBounds.equals(host.surfaces.taskBuffer(s))){
    rejected.add(s);claimed=false;Log.i(TAG,"ime_viewport_ineligible task="+s.taskId+" reason=base_configuration");
    host.applyImeInsets();return;
   }
   owner=s;task=s.taskId;saved=cfg;base.set(s.baseRenderBounds);s.imeOwned=true;s.imeConfigTask=task;
   submit(height,false);
  }catch(Exception e){unavailable=true;rejected.add(s);Log.w(TAG,"ime_viewport_unavailable",e);if(owner!=null)restore();}
 }
 private void submit(int height,boolean restore){
  WorkbenchSlot s=owner;if(s==null)return;
  restoring=restore;pending=true;committing=false;awaitingSync=true;restoreRequested=false;
  final int token=++generation,expectedTask=task;
  syncGate.begin(expectedTask,token);
  deadline=SystemClock.uptimeMillis()+ImeViewportPolicy.SYNC_WAIT_MS;
  final Rect target=new Rect(0,0,base.width(),height);
  // Keep the current render geometry and SurfaceView until WMS returns its draw sync.
  s.imeBlocked=true;
  try{
   api.resize(s,target,restore?null:saved,true,(syncId,transaction,cleanup)->{
    // Exit controllers clear host.handler; a returned WMS transaction must still drain.
    if(!syncCallbacks.post(()->syncReady(s,expectedTask,token,target,restore,syncId,transaction,cleanup))){
     applyAndClose(transaction);new Thread(cleanup,"WindowDeckImeCleanup").start();
    }
   });
   host.surfaces.inputRole(s,s==primary());
   Log.i(TAG,"ime_viewport_request task="+task+" generation="+generation+" restore="+restore+" base="+base+" content="+target+" sync=true"
    +" dp="+saved.screenWidthDp+"x"+saved.screenHeightDp+" smallest="+saved.smallestScreenWidthDp+" density="+saved.densityDpi+" orientation="+saved.orientation);
  }catch(Exception e){awaitingSync=false;Log.w(TAG,"ime_viewport_submit_failed task="+task,e);fail("submit_failed");}
  queue();
 }
 private void syncReady(WorkbenchSlot s,int expectedTask,int token,Rect target,boolean restore,int syncId,SurfaceControl.Transaction transaction,Runnable cleanup){
  if(owner!=s||s.taskId!=expectedTask||token!=generation||!pending||paused||host.closing||!s.embedded||!syncGate.accept(expectedTask,token)){
   applyAndClose(transaction);
   if(owner!=s||paused||host.closing){cleanup.run();if(!s.released&&s.embedded&&!host.closing){s.resizedTask=-1;host.scheduleLayout();}}
   return;
  }
  awaitingSync=false;readyTransaction=transaction;
  deadline=SystemClock.uptimeMillis()+ImeViewportPolicy.COMMIT_WAIT_MS;
  s.imeHeight=restore?0:target.height();s.renderBounds.set(target);s.fittedPose=null;s.drawEvidence.invalidate();
  if(restore&&s==fullscreenSlot&&fullscreenPose!=null){
   CardMotion.Pose destination=host.surfaces.rolePose(s,host.surfaces.cardBox(s),false);
   host.surfaces.poseCard(s,fullscreenPose,destination);
  }
  if(readyDraw==null){readyDraw=()->{confirm();return true;};host.stage.getViewTreeObserver().addOnPreDrawListener(readyDraw);}
  try{host.surfaces.fitSurface(s,s.card.getWidth(),s.card.getHeight());host.stage.invalidate();queue();}
  catch(Exception failed){Log.w(TAG,"ime_sync_host_layout_failed",failed);fail("host_layout_failed");return;}
  Log.i(TAG,"ime_viewport_sync_ready task="+task+" generation="+token+" sync_id="+syncId+" content="+target);
 }
 private void restore(){
  if(owner==null||restoring)return;
  if(pending){restoreRequested=true;return;}
  submit(base.height(),true);
 }
 private void confirm(){
  WorkbenchSlot s=owner;if(s==null)return;
  if(!pending)return;
  if(SystemClock.uptimeMillis()>=deadline){fail("config_or_fit_timeout");return;}
  if(awaitingSync)return;
  Rect actual=host.surfaces.taskBuffer(s);
  if(committing||s.card.isLayoutRequested()||s.surface.isLayoutRequested())return;
  // Drain a returned WMS transaction on the first matching host draw even if
  // the separately posted TaskInfo is still old. It must never be discarded.
  if(readyTransaction==null&&(actual==null||!actual.equals(s.renderBounds)))return;
  try{
   if(readyTransaction==null&&!ImeTaskResize.sameResources(saved,api.config(s))){
    if(!restoring)fail("resource_config_changed");return;
   }
   final int token=generation;committing=true;
   SurfaceControl.Transaction fit=readyTransaction==null?new SurfaceControl.Transaction():readyTransaction;
   readyTransaction=null;
   boolean submitted=false;
   try{
    if(!host.surfaces.writeLeashFit(s,fit)){committing=false;return;}
    fit.addTransactionCommittedListener((Executor)host.handler::post,()->{
     if(token!=generation||owner!=s||!pending)return;
     host.stage.getViewTreeObserver().registerFrameCommitCallback(()->host.handler.post(()->{
      if(token!=generation||owner!=s||!pending)return;
      committing=false;
      if(s.taskId!=task||SystemClock.uptimeMillis()>=deadline||!s.renderBounds.equals(host.surfaces.taskBuffer(s)))return;
      try{if(!ImeTaskResize.sameResources(saved,api.config(s)))return;}catch(Exception unavailable){return;}
      pending=false;s.imeBlocked=false;
      removeReadyDraw();
      Log.i(TAG,"ime_viewport_config_fit_ack task="+task+" generation="+token+" restore="+restoring+" wm_draw_sync=true visual=UNVERIFIED");
      if(restoring)clear();
      host.surfaces.inputRole(s,s==primary());
      if(restoreRequested){restoreRequested=false;restore();}queue();
     }));host.stage.invalidate();
    });host.surfaces.submitMotionFit(fit);submitted=true;host.stage.invalidate();
   }finally{if(!submitted)fit.apply();fit.close();}
  }catch(Exception e){committing=false;Log.w(TAG,"ime_viewport_fit_retry",e);}
 }
 private void fail(String reason){
  if(owner==null)return;
  rejected.add(owner);Log.w(TAG,"ime_viewport_fallback task="+task+" reason="+reason+" restoring="+restoring);
  removeReadyDraw();if(readyTransaction!=null){applyAndClose(readyTransaction);readyTransaction=null;}
  pending=false;awaitingSync=false;committing=false;syncGate.cancel();
  if(!restoring){restore();return;}
  transition=null;WorkbenchSlot s=owner;
  release(s,true);claimed=false;host.applyImeInsets();host.scheduleLayout();
  Toast.makeText(host,"键盘内部避让未就绪，已恢复整体避让",Toast.LENGTH_SHORT).show();
 }
 /** Return true only when this action was queued behind restoration. */
 boolean deferTransition(Runnable action){
  if(owner==null)return false;
  if(transition==null)transition=action;
  restore();queue();return true;
 }
 boolean deferFullscreen(Runnable action){
  if(owner==null)return false;
  if(transition==null&&owner.imeHeight>0){
   fullscreenSlot=owner;fullscreenPose=host.surfaces.currentPose(owner);
  }
  return deferTransition(action);
 }
 private void releaseFullscreenHold(boolean reset){
  WorkbenchSlot s=fullscreenSlot;fullscreenSlot=null;fullscreenPose=null;
  if(reset&&s!=null&&!s.released){
   s.motionPose=null;s.imeBlocked=false;host.surfaces.resetCardTransform(s);
   if(!host.closing&&!paused)host.scheduleLayout();
  }
 }
 private void clear(){
  syncGate.cancel();
  removeReadyDraw();if(readyTransaction!=null){applyAndClose(readyTransaction);readyTransaction=null;}
  if(owner!=null){owner.imeOwned=false;owner.imeBlocked=owner==fullscreenSlot;owner.imeHeight=0;}
  owner=null;task=-1;saved=null;pending=committing=restoring=awaitingSync=restoreRequested=false;generation++;
 }
 private void removeReadyDraw(){if(readyDraw!=null){if(host.stage.getViewTreeObserver().isAlive())host.stage.getViewTreeObserver().removeOnPreDrawListener(readyDraw);readyDraw=null;}}
 private static void applyAndClose(SurfaceControl.Transaction transaction){try{transaction.apply();}finally{transaction.close();}}
 void release(WorkbenchSlot s,boolean embedded){
  if(s!=owner)return;
  releaseFullscreenHold(true);
  transition=null;
  try{if(s.taskId==task&&!s.released)api.resize(s,base,null,embedded&&s.embedded);}
  catch(Exception e){Log.w(TAG,"ime_viewport_restore_on_release_failed task="+task,e);}
  if(embedded){s.renderBounds.set(base);s.resizedTask=-1;}
  clear();
 }
 void pause(){paused=true;host.handler.removeCallbacks(tick);queued=false;transition=null;if(owner!=null)release(owner,true);releaseFullscreenHold(true);claimed=false;}
 void resume(){paused=false;host.applyImeInsets();}
 String diagnostic(){return "claimed="+claimed+" task="+task+" pending="+pending+" awaiting_sync="+awaitingSync+" restore="+restoring+" generation="+generation+" rejected="+rejected.size();}
}
