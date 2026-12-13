package io.github.xitc.windowdeck;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.graphics.Rect;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;

/**
 * Thin host-level router binding embedded task lifecycle callbacks and card touch gestures
 * to domain controllers, keeping TaskSurfaceRenderer focused on surface/leash geometry.
 */
final class TaskEventRouter {
 interface Host {
  boolean closing();
  boolean stopped();
  boolean backgrounded();
  boolean deferPortrait();
  boolean poseHeld();
  boolean gestureHandoff();
  int taskId();
  int pendingHangFront();
  void setPendingHangFront(int value);
  void runOnUiThread(Runnable action);
  void scheduleLayout();
  void refreshStatus();
  void publishState(int count);
  boolean focusPrimary(String reason);
  void promote(int index);
  boolean beginDrag(WorkbenchSlot s);
  void moveSwipeDrag(WorkbenchSlot s,float dx,float dy);
  void releaseSwipeDrag(WorkbenchSlot s,float vx,float vy);
  void cancelSwipeDrag(WorkbenchSlot s);
  boolean beginSideSort(WorkbenchSlot s);
  void moveSideSort(float dx,float dy);
  void releaseSideSort();
  void removeSlot(WorkbenchSlot s,boolean taskGone);
  void onEmbeddedTaskVanished(WorkbenchSlot s,int task);
  void handleTaskRootBack(WorkbenchSlot s,int task);
  void abandonEntrance(WorkbenchSlot slot);
  void maybeAnimateAddedCard();
  void requestCoverPose(WorkbenchSlot slot);
  void raiseHangContainer();
  void abortFullscreenForDetach(WorkbenchSlot slot);
  void finishTaskRotationForSlot(WorkbenchSlot slot,String reason);
  void applyRotationIdentity(WorkbenchSlot slot,int taskId,ActivityManager.RunningTaskInfo snapshot,boolean reread);
  RotationIdentity readIdentity(ActivityManager.RunningTaskInfo task);
  void commitRotation(WorkbenchSlot slot,int taskId,RotationIdentity identity);
  Runnable immersivePoll();
  void updateDirectionEnvironment(WorkbenchSlot slot);
  void queueTaskDirections();
  void applyTaskDirections();
  boolean isReplacementFresh(WorkbenchSlot slot);
  boolean bindReplacementTask(WorkbenchSlot slot,int taskId);
  void onReplacementInitialized(WorkbenchSlot slot,boolean success);
  void cancelReplacementForSlot(WorkbenchSlot slot,String reason);
  void refitEmbeddedTask(WorkbenchSlot slot);
  void clearProjection(WorkbenchSlot slot);
  void resizeSurface(WorkbenchSlot slot);
  void syncSurface(WorkbenchSlot slot);
  Rect taskBuffer(WorkbenchSlot slot);
  void awaitLayoutResize(WorkbenchSlot slot,int token);
  void refreshLayoutPolicy(WorkbenchSlot slot,int task,int generation,long deadline);
 }

 private static final String TAG="WindowDeck";
 private final Host host;
 private final WorkbenchSession session;
 private final Handler handler;
 private final CanvasBinding rom;
 private final InteractionArbiter arbiter;

 TaskEventRouter(Host host,WorkbenchSession session,Handler handler,CanvasBinding rom,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.handler=handler;this.rom=rom;this.arbiter=arbiter;
 }

 void bindCardGestures(WorkbenchSlot slot){
  slot.card.setOnClickListener(v->host.promote(session.slots.indexOf(slot)));
  slot.card.beginDrag=()->host.beginDrag(slot);
  slot.card.moveDrag=(dx,dy)->host.moveSwipeDrag(slot,dx,dy);
  slot.card.releaseDrag=(vx,vy)->host.releaseSwipeDrag(slot,vx,vy);
  slot.card.cancelDrag=()->host.cancelSwipeDrag(slot);
  slot.card.beginSort=()->host.beginSideSort(slot);
  slot.card.moveSort=(x,y)->host.moveSideSort(x,y);
  slot.card.releaseSort=host::releaseSideSort;
  slot.card.dismissSortMenu=()->arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"card_touch");
 }

 void bindTaskCallbacks(WorkbenchSlot slot) throws ReflectiveOperationException {
  EmbeddedTaskGuard.watch(slot.surface,host.taskId(),embedded->{
   slot.embedded=embedded;
   if(!embedded&&slot.fullscreenOwned){host.abortFullscreenForDetach(slot);return;}
   if(!embedded){
    host.finishTaskRotationForSlot(slot,"detached");
    slot.layoutResize.cancel();slot.drawEvidence.invalidate();slot.resizedTask=-1;slot.fittedPose=null;
    host.clearProjection(slot);
    Log.i(TAG,"task_transform_released slot="+slot.id+" task="+slot.taskId);
   }else host.refitEmbeddedTask(slot);
  });
  Class<?> listener=rom.canvas.listener;
  Object proxy=Proxy.newProxyInstance(listener.getClassLoader(),new Class<?>[]{listener},(p,m,args)->{
   if(m.getDeclaringClass()==Object.class){
    if(m.getName().equals("toString"))return "WorkbenchListener";
    if(m.getName().equals("hashCode"))return System.identityHashCode(p);
    if(m.getName().equals("equals"))return p==args[0];
   }
   if(host.closing()||slot.released)return null;
   if(m.getName().equals("onTaskCreated")||m.getName().equals("onTaskChanged")){
    ComponentName top=(ComponentName)args[1];
    int id=(Integer)args[0];
    if(slot.sourceTaskId>=0&&slot.taskId<0&&id!=slot.sourceTaskId){
     slot.failed=true;Log.e(TAG,"add_existing_identity_mismatch expected="+slot.sourceTaskId+" actual="+id);
     handler.post(()->{
      if(host.isReplacementFresh(slot))host.cancelReplacementForSlot(slot,"identity_mismatch");
      else host.removeSlot(slot,true);
     });
     return null;
    }
    if(host.isReplacementFresh(slot)&&!host.bindReplacementTask(slot,id)){
     slot.failed=true;
     handler.post(()->host.cancelReplacementForSlot(slot,"task_changed"));
     return null;
    }
    boolean firstTask=slot.taskId<0,taskChanged=slot.taskId!=id;
    if(taskChanged){Log.i(TAG,"task_ready slot="+slot.id+" task="+id);}
    slot.taskId=id;
    if(taskChanged){slot.layoutResize.cancel();slot.layoutRatioRejectedTask=-2;slot.layoutRatioFallback.setEmpty();slot.landscapeRectCorrectedTask=-1;}
    if(firstTask&&slot.layoutRatioApplied){
     int token=slot.layoutResize.begin(id,slot.renderBounds.width(),slot.renderBounds.height(),SystemClock.uptimeMillis());
     handler.post(()->host.awaitLayoutResize(slot,token));
    }
    long ratioDeadline=SystemClock.uptimeMillis()+5000;
    int ratioGeneration=++slot.layoutPolicyGeneration;
    handler.post(()->host.refreshLayoutPolicy(slot,id,ratioGeneration,ratioDeadline));
    if(taskChanged)host.publishState(session.slots.size());
    host.applyRotationIdentity(slot,id,null,true);
    if(!slot.taskOrientation.bound(id)){
     Log.i(TAG,"rotation_activity_callback_fallback slot="+slot.id+" task="+id+" component="+TaskIdentityController.flatten(top));
     host.commitRotation(slot,id,RotationIdentity.choose(TaskIdentityController.flatten(top),null,null,null,slot.component.getPackageName()));
    }
    handler.removeCallbacks(host.immersivePoll());handler.post(host.immersivePoll());
    host.updateDirectionEnvironment(slot);
    int nextAxis=slot.taskOrientation.axis();
    if(slot.taskOrientation.bound()&&firstTask&&slot.orientationAxis!=nextAxis){slot.orientationAxis=nextAxis;handler.post(host::scheduleLayout);}
    else host.queueTaskDirections();
    slot.failed=false;host.refreshStatus();
    handler.post(()->{
     host.resizeSurface(slot);host.syncSurface(slot);host.focusPrimary("task_ready");host.maybeAnimateAddedCard();
     if(host.deferPortrait()&&id==slot.sourceTaskId)host.requestCoverPose(slot);
     if(id==host.pendingHangFront()||(firstTask&&slot.pickerLaunch&&!host.stopped()&&!host.backgrounded())){
      host.setPendingHangFront(-1);host.raiseHangContainer();
     }
     if(firstTask)slot.pickerLaunch=false;
    });
   }else if(m.getName().equals("onTaskRectOrientationChanged")){
    ActivityManager.RunningTaskInfo info=(ActivityManager.RunningTaskInfo)args[0];
    Rect requested=args[1] instanceof Rect?new Rect((Rect)args[1]):null;
    if(info!=null&&requested!=null&&info.taskId==slot.taskId){
     RotationIdentity callbackIdentity=host.readIdentity(info);
     host.applyRotationIdentity(slot,info.taskId,info,true);
     int rotation=TaskIdentityController.taskRotation(info);
     if(slot.taskOrientation.update(info.taskId,callbackIdentity.rotationClass,requested.left,requested.top,requested.right,requested.bottom,rotation)){
      int axis=slot.taskOrientation.axis();
      Log.i(TAG,"task_orientation slot="+slot.id+" task="+info.taskId+" component="+slot.taskOrientation.rotationClass()+" axis="+axis+" bounds="+requested+" rotation="+slot.taskOrientation.rotation()+" previous_rotation="+slot.taskOrientation.previousRotation()+" source="+slot.taskOrientation.source()+" "+slot.taskOrientation.record());
     }else if(!java.util.Objects.equals(callbackIdentity.rotationClass,slot.taskOrientation.rotationClass())){
      Log.i(TAG,"task_orientation stale_activity slot="+slot.id+" task="+info.taskId+" callback="+callbackIdentity.rotationClass+" current="+slot.taskOrientation.rotationClass());
     }
     // Rebinding can change the direction even when the rect is stale or invalid.
     // Claim the native transaction before FlexibleTaskView can apply its final
     // orientation. Posting this work lets a target pose escape for one frame.
     host.applyTaskDirections();
     if(slot.orientationAxis!=2)slot.landscapeRectCorrectedTask=-1;
     else if(slot.taskId>=0&&!slot.renderBounds.isEmpty()&&requested.width()>0&&requested.width()<requested.height()
       &&!arbiter.isActive(InteractionArbiter.Kind.TASK_ROTATION)&&!host.poseHeld()&&!host.deferPortrait()&&slot.landscapeRectCorrectedTask!=slot.taskId){
      Rect actual=host.taskBuffer(slot);
      if(actual==null||!slot.renderBounds.equals(actual)){
       slot.landscapeRectCorrectedTask=slot.taskId;
       slot.resizedBounds.setEmpty();host.resizeSurface(slot);
      }
     }
    }
   }else if(m.getName().equals("onInitialized")){
    boolean success=Boolean.TRUE.equals(args[0]);
    if(host.isReplacementFresh(slot))host.onReplacementInitialized(slot,success);
    if(!success){
     slot.failed=true;Log.e(TAG,"task_start_failed slot="+slot.id);
     handler.post(()->{
      if(host.isReplacementFresh(slot))host.cancelReplacementForSlot(slot,"initialization_failed");
      else host.abandonEntrance(slot);
     });
     host.refreshStatus();
    }
   }else if(m.getName().equals("onTaskWindowDraw")&&((Integer)args[0])==slot.taskId){
    boolean drawn=Boolean.TRUE.equals(args[1]);
    Log.i(TAG,"task_draw slot="+slot.id+" drawn="+drawn);
    if(!drawn){slot.windowDrawn=false;slot.drawEvidence.invalidate();}
    else if(host.gestureHandoff()&&slot.orientationAxis==2&&!slot.drawEvidence.hasContent())handler.post(()->{host.syncSurface(slot);host.maybeAnimateAddedCard();});
    else{slot.windowDrawn=true;handler.post(()->{host.syncSurface(slot);host.maybeAnimateAddedCard();});}
   }else if(m.getName().equals("onBackPressedOnTaskRoot")){
    int task=(Integer)args[0];handler.post(()->host.handleTaskRootBack(slot,task));
   }else if(m.getName().equals("onTaskRemovalStarted")){
    int task=(Integer)args[0];handler.post(()->host.onEmbeddedTaskVanished(slot,task));
   }
   return null;
  });
  rom.canvas.viewMethod("setListener").invoke(slot.surface,(Executor)host::runOnUiThread,proxy);
 }

 void onWindowStarted(WorkbenchSlot slot){
  handler.postDelayed(()->{
   if(!host.closing()&&!slot.released&&slot.taskId<0){
    slot.failed=true;host.abandonEntrance(slot);host.refreshStatus();
    Log.w(TAG,"startup_timeout slot="+slot.id);
   }
  },10000);
 }

 void onWindowCreateFailed(WorkbenchSlot slot){
  if(host.isReplacementFresh(slot))host.cancelReplacementForSlot(slot,"create_failed");
 }
}
