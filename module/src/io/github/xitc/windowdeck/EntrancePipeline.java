package io.github.xitc.windowdeck;

import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.function.BooleanSupplier;

/**
 * Coordinates the 4 tightly-timed entrance stages (Handoff, EntranceCover, Arrival, PortraitPose)
 * behind one facade so intra-pipeline synchronization stays direct and single-frame atomic without
 * bouncing through WorkbenchActivity.Host.
 */
final class EntrancePipeline implements
 HandoffController.Host, EntranceCoverController.Host, ArrivalController.Host, PortraitPoseController.Host {
 private static final String TAG="WindowDeck";

 interface Host {
  Button addCard();
  WorkbenchBackdrop backdrop();
  boolean backgrounded();
  boolean closing();
  void closeWorkbench();
  Handler contentWorker();
  Context context();
  Display display();
  boolean finishing();
  boolean initialized();
  boolean layoutPosted();
  Resources resources();
  void scheduleLayout();
  void setRequestedOrientation(int orientation);
  CanvasStage stage();
  boolean stopped();
  int taskId();
  Window window();
  WindowManager windowManager();

  int[][] allocation();
  void apply(WorkbenchSlot s,int[] r);
  void applyCardRadius(WorkbenchSlot s,boolean isPrimary);
  CardLayout.Result cardGeometry();
  int cardRadius(boolean isPrimary);
  void clipSide(View card,int w,int h,boolean side);
  void createWindow(WorkbenchSlot slot);
  int effectiveMode();
  void inputRole(WorkbenchSlot s,boolean isPrimary);
  void layoutAddCard(int[] box);
  ViewTreeObserver.OnPreDrawListener motionFitListener();
  void motionOutline(WorkbenchSlot s);
  void poseCard(WorkbenchSlot s,CardMotion.Pose pose,CardMotion.Pose target);
  int[] presentationSize(WorkbenchSlot s);
  void raiseMain();
  void removeMotionFitListener();
  void resetCardTransform(WorkbenchSlot s);
  CardMotion.Pose rolePose(WorkbenchSlot s,float[] box,boolean preview);
  boolean rotatePresentation(WorkbenchSlot s);
  void setMotionFitListener(ViewTreeObserver.OnPreDrawListener value);
  void submitMotionFit(SurfaceControl.Transaction fit);
  int[] surfacePlate(WorkbenchSlot s);
  CardMotion.Pose surfacePose(WorkbenchSlot s,int w,int h);
  void syncSurface(WorkbenchSlot s);
  Rect taskBuffer(WorkbenchSlot slot);
  void updateNaturalBounds();
  boolean writeLeashFit(WorkbenchSlot s,SurfaceControl.Transaction t);

  ValueAnimator addAnimation();
  ValueAnimator animation();
  void cancelAnimation();
  void failSwitchPreparation(int token,String reason);
  void layoutCards(boolean animate);
  void queueExistingSwitch(WorkbenchSlot selected,long selectionSession);
  void refreshStatus();
  void setAddAnimation(ValueAnimator value);
  void setAnimation(ValueAnimator value);
  void setSettlingInput(boolean value);
  boolean settlingInput();
  SwitchPreparation switchPreparation();
  int switchPrepareToken();

  void animateAddedCard(WorkbenchSlot slot);
  void clearHangReturnGeometry();
  void clearHangSourceFrame();
  Bitmap hangFace(WorkbenchSlot s);
  boolean hangQuiet();
  boolean hangReplace();
  CardMotion.Pose hangReturnPose(WorkbenchSlot s);
  IdentityHashMap<WorkbenchSlot,Rect> hangReturnRects();
  Bitmap hangSourceFrame();
  int hangSourceTask();
  int hangTask();
  WorkbenchSlot pendingPickerLaunch();
  void pokeReplacement();
  void prepareReplacement(int index,WorkbenchSlot old,WorkbenchSlot fresh,boolean mainEntrance);
  boolean readOriginalPlus();
  void supersedeHangEntrance();

  boolean focusPrimary(String reason);
  void layoutCaption();
  void publishState(int count);
  void releaseSlot(WorkbenchSlot s);
  void scheduleLayoutEvidence(String reason);
  boolean syncExistingSourceDirection(WorkbenchSlot slot,ActivityManager.RunningTaskInfo source,int sourceRotation,boolean portraitBridge);
  WorkbenchSlot validateSourceTask(int id,int user,int sourceRotation,boolean portraitBridge) throws Exception;
 }

 final WorkbenchSession session;
 final Handler handler;
 final CanvasBinding rom;
 final LiveContentPump pump;
 final InteractionArbiter arbiter;
 final Host host;
 final HandoffController handoff;
 final EntranceCoverController cover;
 final ArrivalController arrival;
 final PortraitPoseController portrait;

 EntrancePipeline(Host host,WorkbenchSession session,Handler handler,CanvasBinding rom,LiveContentPump pump,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.handler=handler;this.rom=rom;this.pump=pump;this.arbiter=arbiter;
  this.handoff=new HandoffController(this,session,handler,rom,arbiter);
  this.cover=new EntranceCoverController(this,session,handler,rom,pump);
  this.arrival=new ArrivalController(this,session,handler,rom);
  this.portrait=new PortraitPoseController(this,session,handler,rom);
 }

 void registerArbiter(){
  arbiter.register(InteractionArbiter.Kind.ARRIVAL,()->arrival.screenArrival);
  arbiter.register(InteractionArbiter.Kind.PORTRAIT_DEFER,()->portrait.deferPortrait);
  arbiter.register(InteractionArbiter.Kind.PORTRAIT_POSE_HELD,()->portrait.poseHeld);
  arbiter.register(InteractionArbiter.Kind.HANDOFF_PRESENTATION,()->handoff.handoffPresentation,reason->handoff.cancelHandoffPresentation());
  arbiter.register(InteractionArbiter.Kind.PENDING_ENTRANCE,()->handoff.entrance.pending()!=null);
  arbiter.register(InteractionArbiter.Kind.ENTRANCE_COVER,()->cover.entranceCover!=null||cover.coverReleasePending,cover::closeEntranceCover);
  arbiter.register(InteractionArbiter.Kind.ENTRANCE_INPUT_BLOCK,handoff.entrance::inputBlocked);
  arbiter.register(InteractionArbiter.Kind.REPLACEMENT_RETIRING,arrival::replacementRetiring);
 }

 // --- Lifecycle & WorkbenchActivity facade ---

 boolean configureDeferPortrait(Bundle state,Intent intent){
  portrait.deferPortrait=state==null&&intent.getBooleanExtra("windowdeck_defer_portrait",false);
  if(portrait.deferPortrait){
   portrait.liveRecents=intent.getBooleanExtra(HandoffProtocol.LIVE_RECENTS,false);
   if(portrait.liveRecents||intent.getBooleanExtra("windowdeck_wait_source_release",false))portrait.sourceRelease=new SourceRelease();
   portrait.deferSourceRotation=intent.getIntExtra("windowdeck_defer_rotation",-1);
   if(portrait.liveRecents?portrait.deferSourceRotation!=0:portrait.deferSourceRotation!=1&&portrait.deferSourceRotation!=3){
    Log.w(TAG,"defer_source_rotation_invalid rotation="+portrait.deferSourceRotation);
    android.os.ResultReceiver reply=intent.getParcelableExtra("windowdeck_handoff_ready",android.os.ResultReceiver.class);
    if(reply!=null)reply.send(HandoffProtocol.FAILED,Bundle.EMPTY);
    handoff.finishDiagnostics("source_rotation_invalid");
    return false;
   }
   // C17 creates the ContainerActivity with fixed rotation 0 before newActivity/onCreate.
   // Requesting landscape here produces an extra 0→1→0 CHANGE/snapshot transition.
   // Like its native small-window rotation layer, bridge pixels in the destination
   // window while the original task is embedded; never rotate the host to fit the task.
   host.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
   Log.i(TAG,"canvas_orientation requested=portrait source_rotation="+portrait.deferSourceRotation+" activity_rotation="+(host.display()==null?-1:host.display().getRotation())+" policy="+(portrait.liveRecents?"live_recents_bridge":"snapshot_rotation_bridge"));
  }else{
   host.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
   Log.i(TAG,"canvas_orientation requested=portrait policy=independent_tasks");
  }
  return true;
 }

 void installBootstrapPreDraw(){
  if(!portrait.deferPortrait)return;
  // WM must see the destination snapshot on this window's first drawn frame.
  // This gate does not wait for task draw/SurfaceView readiness (which needs traversal).
  portrait.poseBootstrapListener=()->{
   if(host.closing()||!portrait.deferPortrait||(portrait.poseBridgeFitted&&host.backdrop()!=null&&host.backdrop().ready)){
    host.stage().getViewTreeObserver().removeOnPreDrawListener(portrait.poseBootstrapListener);
    portrait.poseBootstrapListener=null;
    return true;
   }
   return false;
  };
  host.stage().getViewTreeObserver().addOnPreDrawListener(portrait.poseBootstrapListener);
 }

 boolean rotationBridge(){return portrait.deferPortrait&&!portrait.liveRecents;}

 long beginInitialGestureSource(WorkbenchSlot fresh,Intent intent,int initialSource){
  boolean rotationBridge=rotationBridge();
  handoff.acceptGestureSource(fresh);
  handoff.handoffReady=intent.getParcelableExtra("windowdeck_handoff_ready",android.os.ResultReceiver.class);
  long readyBudget=rotationBridge||fresh.orientationAxis==2?MotionSpec.LANDSCAPE_REVEAL_MS:MotionSpec.COVER_TIMEOUT_MS;
  handoff.handoffDeadline=SystemClock.uptimeMillis()+readyBudget;
  handoff.portraitHandoffLimit=intent.getLongExtra(HandoffProtocol.PORTRAIT_LIMIT,0);
  if(handoff.portraitHandoffLimit>0){
   long now=SystemClock.uptimeMillis();
   if(!PortraitHandoffDeadline.validHostStart(rotationBridge,fresh.orientationAxis,handoff.handoffReady!=null,
     handoff.portraitHandoffLimit,now,readyBudget))throw new IllegalArgumentException(
       "portrait handoff deadline axis="+fresh.orientationAxis+" defer="+portrait.deferPortrait
       +" reply="+(handoff.handoffReady!=null)+" remaining_ms="+(handoff.portraitHandoffLimit-now));
   handoff.handoffDeadline=Math.min(handoff.handoffDeadline,handoff.portraitHandoffLimit);
   Bundle started=new Bundle();started.putInt(HandoffProtocol.TASK,initialSource);started.putInt(HandoffProtocol.CONTAINER,host.taskId());
   started.putLong(HandoffProtocol.READY_DEADLINE,handoff.handoffDeadline);
   handoff.handoffReady.send(HandoffProtocol.HOST_STARTED,started);
   Log.i(TAG,"handoff_host_started task="+initialSource+" ready_deadline="+handoff.handoffDeadline+" limit="+handoff.portraitHandoffLimit);
  }
  handoff.watchHandoffDeadline(fresh);
  return handoff.handoffDeadline;
 }

 void requestInitialCoverPose(){
  if(portrait.deferPortrait)handler.post(()->portrait.requestCoverPose(handoff.entrance.pending()));
 }

 void onInitializeCanvasLayout(){
  WorkbenchSlot pending=handoff.entrance.pending();
  if(!handoff.gestureHandoff&&pending!=null&&pending.card!=null)pending.card.setAlpha(0f);
 }

 void onResume(){
  handoff.noteGestureFront();
 }

 void postResumeWork(){
  handler.post(arrival::beginHangEntrance);
  handler.post(handoff::maybeAnimateAddedCard);
 }

 void onHostStopped(){
  if(arrival.screenArrival||handoff.handoffPresentation)host.cancelAnimation();
  if(handoff.gestureHandoff&&handoff.entrance.pending()!=null)handoff.failHandoff(handoff.entrance.pending(),"host_stopped");
 }

 void onDestroy(){
  handoff.finishDiagnostics("host_destroyed");
  portrait.clearHeldPose();
  cover.closeEntranceCover("destroy");
 }

 void onConfigurationChanged(){
  if(portrait.poseHeld)portrait.logHeldLayer("defer_rotation_config");
 }

 boolean handleScheduledLayout(){
  if(portrait.deferPortrait&&portrait.poseHeld){
   if(!portrait.poseSettling)portrait.expandPosePlate(portrait.poseSlot);
   return true;
  }
  if(arrival.screenArrival){
   arrival.rebaseArrivalLayout();
   return true;
  }
  return false;
 }

 void requestEntranceFrame(){handoff.requestEntranceFrame();}
 void beginDiagnostics(Intent request){handoff.beginDiagnostics(request);}
 void rejectDiagnostics(Intent request,String reason){handoff.rejectDiagnostics(request,reason);}
 void finishDiagnostics(String reason){handoff.finishDiagnostics(reason);}
 int restoreExistingTask(Intent request){return handoff.restoreExistingTask(request);}
 boolean addExistingTask(Intent request){return handoff.addExistingTask(request);}
 boolean addExistingTask(Intent request,long pickerSelectionSession){return handoff.addExistingTask(request,pickerSelectionSession);}
 void revealAddedCard(Intent request){handoff.revealAddedCard(request);}
 boolean attachTaskEntrance(WorkbenchSlot fresh,boolean replace,boolean hangValue,Intent request) throws Exception{return handoff.attachTaskEntrance(fresh,replace,hangValue,request);}
 boolean poseReplacementArrival(WorkbenchSlot old,WorkbenchSlot fresh,CardMotion.Pose oldPose,Bitmap oldFrame,boolean fromFullscreen){return arrival.poseReplacementArrival(old,fresh,oldPose,oldFrame,fromFullscreen);}
 boolean poseScreenArrival(WorkbenchSlot fresh,boolean fromEdge,boolean hungMain,boolean originalPlus,long waitMs){return arrival.poseScreenArrival(fresh,fromEdge,hungMain,originalPlus,waitMs);}
 void withEntranceCover(String reason,Runnable action){cover.withEntranceCover(reason,action);}
 void withEntranceCover(String reason,Bundle pickerOrigin,Runnable action){cover.withEntranceCover(reason,pickerOrigin,action);}
 boolean entranceCoverActive(){return cover.entranceCover!=null&&!cover.entranceCover.isClosed();}
 void cancelForLayout(boolean preservePose){arrival.cancelForLayout(preservePose);}
 void abandonEntrance(WorkbenchSlot slot){handoff.abandonEntrance(slot);}
 void releasePendingEntrance(WorkbenchSlot slot){handoff.releasePendingEntrance(slot);}
 boolean poseHeld(){return portrait.poseHeld;}
 WorkbenchSlot poseSlot(){return portrait.poseSlot;}
 boolean waitingForSourceRelease(){return portrait.waitingForSourceRelease();}
 boolean writeHeldPose(WorkbenchSlot s,SurfaceControl.Transaction t){return portrait.writeHeldPose(s,t);}

 // --- Intra-pipeline Stage Host implementations ---

 @Override public void beginHangEntrance(){arrival.beginHangEntrance();}
 @Override public void clearHeldPose(){portrait.clearHeldPose();}
 @Override public void closeEntranceCover(String why){cover.closeEntranceCover(why);}
 @Override public void dropHangEntranceDue(){arrival.dropHangEntranceDue();}
 @Override public boolean deferPortrait(){return portrait.deferPortrait;}
 @Override public boolean liveRecentsBootstrap(){return portrait.liveRecents&&portrait.waitingForSourceRelease();}
 @Override public boolean poseScreenArrival(WorkbenchSlot fresh,boolean fromEdge,boolean hungMain,boolean originalPlus){return arrival.poseScreenArrival(fresh,fromEdge,hungMain,originalPlus);}
 @Override public void probeLandscapePresented(WorkbenchSlot s,SurfaceControl leash){cover.probeLandscapePresented(s,leash);}
 @Override public void releaseEntrance(){cover.releaseEntrance();}
 @Override public void requestCoverPose(WorkbenchSlot slot){portrait.requestCoverPose(slot);}
 @Override public boolean screenArrival(){return arrival.screenArrival;}
 @Override public void setDeferPortrait(boolean value){portrait.deferPortrait=value;}
 @Override public SourceRelease sourceRelease(){return portrait.sourceRelease;}
 @Override public int taskDrawState(WorkbenchSlot s) throws Exception{return cover.taskDrawState(s);}
 @Override public void unlockEntranceInput(){cover.unlockEntranceInput();}

 @Override public MotionSpec.Scene arrivalScene(){return arrival.arrivalScene;}
 @Override public WorkbenchSlot arrivalSlot(){return arrival.arrivalSlot;}
 @Override public void cancelHandoffPresentation(){handoff.cancelHandoffPresentation();}
 @Override public boolean consumeInputBlock(){return handoff.consumeInputBlock();}
 @Override public void failHandoff(WorkbenchSlot expected,String reason){handoff.failHandoff(expected,reason);}
 @Override public void finishArrival(String result){arrival.finishArrival(result);}
 @Override public boolean gestureHandoff(){return handoff.gestureHandoff;}
 @Override public void maybeAnimateAddedCard(){host.pokeReplacement();handoff.maybeAnimateAddedCard();}
 @Override public WorkbenchSlot pendingEntrance(){return handoff.entrance.pending();}
 @Override public boolean replacementRetiring(){return arrival.replacementRetiring();}
 @Override public WorkbenchSlot releaseEntrancePresentation(){return handoff.releaseEntrancePresentation();}

 @Override public HandoffCover entranceCover(){return cover.entranceCover;}
 @Override public String entranceSurfaceKey(){return cover.entranceSurfaceKey();}
 @Override public String entranceWaitReason(){return cover.entranceWaitReason;}
 @Override public void releaseEntranceCoverWhenDrawn(){cover.releaseEntranceCoverWhenDrawn();}
 @Override public void releaseEntranceCoverAfterSourceCommit(String key,BooleanSupplier stillWaiting,Runnable finished){cover.releaseEntranceCoverAfterSourceCommit(key,stillWaiting,finished);}
 @Override public void blockInput(){handoff.blockInput();}
 @Override public void clearInputBlock(){handoff.clearInputBlock();}
 @Override public void resetPendingEntrance(){handoff.resetPendingEntrance();}

 @Override public long handoffDeadline(){return handoff.handoffDeadline;}
 @Override public String handoffLayoutKey(){return handoff.handoffLayoutKey();}
 @Override public android.os.ResultReceiver handoffReady(){return handoff.handoffReady;}
 @Override public void markFrameReady(){handoff.markFrameReady();}
 @Override public boolean liveRecentsTargetMatches(WorkbenchSlot slot,float[] quad,int[] size,float radius){
  if(host.display()==null||host.display().getRotation()!=0||slot.orientationAxis==2||session.slots.size()!=1
    ||slot.renderBounds.width()!=size[0]||slot.renderBounds.height()!=size[1]||radius!=host.cardRadius(true))return false;
  View decor=host.window().getDecorView();
  if(decor.getWidth()!=size[0]||decor.getHeight()!=size[1])return false;
  if(portrait.poseSettling&&!portrait.poseHeld){
   Bundle actual=new Bundle();
   return handoff.putHandoffContentGeometry(slot,actual)
     &&Arrays.equals(quad,actual.getFloatArray(HandoffProtocol.CONTENT_QUAD))
     &&Arrays.equals(new float[]{0,0,size[0],size[1]},actual.getFloatArray(HandoffProtocol.CONTENT_CROP));
  }
  int[] card=host.cardGeometry().cards[0],location=new int[2];host.stage().getLocationOnScreen(location);
  float l=location[0]+card[0],t=location[1]+card[1],r=l+card[2],b=t+card[3];
  return Arrays.equals(quad,new float[]{l,t,r,t,r,b,l,b});
 }

 // --- External Host forwards ---

 @Override public Button addCard(){return host.addCard();}
 @Override public WorkbenchBackdrop backdrop(){return host.backdrop();}
 @Override public boolean backgrounded(){return host.backgrounded();}
 @Override public boolean closing(){return host.closing();}
 @Override public void closeWorkbench(){host.closeWorkbench();}
 @Override public Handler contentWorker(){return host.contentWorker();}
 @Override public Context context(){return host.context();}
 @Override public Display display(){return host.display();}
 @Override public boolean finishing(){return host.finishing();}
 @Override public boolean initialized(){return host.initialized();}
 @Override public boolean layoutPosted(){return host.layoutPosted();}
 @Override public Resources resources(){return host.resources();}
 @Override public void scheduleLayout(){host.scheduleLayout();}
 @Override public void setRequestedOrientation(int orientation){host.setRequestedOrientation(orientation);}
 @Override public CanvasStage stage(){return host.stage();}
 @Override public boolean stopped(){return host.stopped();}
 @Override public int taskId(){return host.taskId();}
 @Override public Window window(){return host.window();}
 @Override public WindowManager windowManager(){return host.windowManager();}

 @Override public int[][] allocation(){return host.allocation();}
 @Override public void apply(WorkbenchSlot s,int[] r){host.apply(s,r);}
 @Override public void applyCardRadius(WorkbenchSlot s,boolean isPrimary){host.applyCardRadius(s,isPrimary);}
 @Override public CardLayout.Result cardGeometry(){return host.cardGeometry();}
 @Override public int cardRadius(boolean isPrimary){return host.cardRadius(isPrimary);}
 @Override public void clipSide(View card,int w,int h,boolean side){host.clipSide(card,w,h,side);}
 @Override public void createWindow(WorkbenchSlot slot){host.createWindow(slot);}
 @Override public int effectiveMode(){return host.effectiveMode();}
 @Override public void inputRole(WorkbenchSlot s,boolean isPrimary){host.inputRole(s,isPrimary);}
 @Override public void layoutAddCard(int[] box){host.layoutAddCard(box);}
 @Override public ViewTreeObserver.OnPreDrawListener motionFitListener(){return host.motionFitListener();}
 @Override public void motionOutline(WorkbenchSlot s){host.motionOutline(s);}
 @Override public void poseCard(WorkbenchSlot s,CardMotion.Pose pose,CardMotion.Pose target){host.poseCard(s,pose,target);}
 @Override public int[] presentationSize(WorkbenchSlot s){return host.presentationSize(s);}
 @Override public void raiseMain(){host.raiseMain();}
 @Override public void removeMotionFitListener(){host.removeMotionFitListener();}
 @Override public void resetCardTransform(WorkbenchSlot s){host.resetCardTransform(s);}
 @Override public CardMotion.Pose rolePose(WorkbenchSlot s,float[] box,boolean preview){return host.rolePose(s,box,preview);}
 @Override public boolean rotatePresentation(WorkbenchSlot s){return host.rotatePresentation(s);}
 @Override public void setMotionFitListener(ViewTreeObserver.OnPreDrawListener value){host.setMotionFitListener(value);}
 @Override public void submitMotionFit(SurfaceControl.Transaction fit){host.submitMotionFit(fit);}
 @Override public int[] surfacePlate(WorkbenchSlot s){return host.surfacePlate(s);}
 @Override public CardMotion.Pose surfacePose(WorkbenchSlot s,int w,int h){return host.surfacePose(s,w,h);}
 @Override public void syncSurface(WorkbenchSlot s){host.syncSurface(s);}
 @Override public Rect taskBuffer(WorkbenchSlot slot){return host.taskBuffer(slot);}
 @Override public void updateNaturalBounds(){host.updateNaturalBounds();}
 @Override public boolean writeLeashFit(WorkbenchSlot s,SurfaceControl.Transaction t){return host.writeLeashFit(s,t);}

 @Override public ValueAnimator addAnimation(){return host.addAnimation();}
 @Override public ValueAnimator animation(){return host.animation();}
 @Override public void cancelAnimation(){host.cancelAnimation();}
 @Override public void failSwitchPreparation(int token,String reason){host.failSwitchPreparation(token,reason);}
 @Override public void layoutCards(boolean animate){host.layoutCards(animate);}
 @Override public void queueExistingSwitch(WorkbenchSlot selected,long selectionSession){host.queueExistingSwitch(selected,selectionSession);}
 @Override public void refreshStatus(){host.refreshStatus();}
 @Override public void setAddAnimation(ValueAnimator value){host.setAddAnimation(value);}
 @Override public void setAnimation(ValueAnimator value){host.setAnimation(value);}
 @Override public void setSettlingInput(boolean value){host.setSettlingInput(value);}
 @Override public boolean settlingInput(){return host.settlingInput();}
 @Override public SwitchPreparation switchPreparation(){return host.switchPreparation();}
 @Override public int switchPrepareToken(){return host.switchPrepareToken();}

 @Override public void animateAddedCard(WorkbenchSlot slot){host.animateAddedCard(slot);}
 @Override public void clearHangReturnGeometry(){host.clearHangReturnGeometry();}
 @Override public void clearHangSourceFrame(){host.clearHangSourceFrame();}
 @Override public Bitmap hangFace(WorkbenchSlot s){return host.hangFace(s);}
 @Override public boolean hangQuiet(){return host.hangQuiet();}
 @Override public boolean hangReplace(){return host.hangReplace();}
 @Override public CardMotion.Pose hangReturnPose(WorkbenchSlot s){return host.hangReturnPose(s);}
 @Override public IdentityHashMap<WorkbenchSlot,Rect> hangReturnRects(){return host.hangReturnRects();}
 @Override public Bitmap hangSourceFrame(){return host.hangSourceFrame();}
 @Override public int hangSourceTask(){return host.hangSourceTask();}
 @Override public int hangTask(){return host.hangTask();}
 @Override public WorkbenchSlot pendingPickerLaunch(){return host.pendingPickerLaunch();}
 @Override public void prepareReplacement(int index,WorkbenchSlot old,WorkbenchSlot fresh,boolean mainEntrance){host.prepareReplacement(index,old,fresh,mainEntrance);}
 @Override public boolean readOriginalPlus(){return host.readOriginalPlus();}
 @Override public void supersedeHangEntrance(){host.supersedeHangEntrance();}

 @Override public boolean focusPrimary(String reason){return host.focusPrimary(reason);}
 @Override public void layoutCaption(){host.layoutCaption();}
 @Override public void publishState(int count){host.publishState(count);}
 @Override public void releaseSlot(WorkbenchSlot s){host.releaseSlot(s);}
 @Override public void scheduleLayoutEvidence(String reason){host.scheduleLayoutEvidence(reason);}
 @Override public boolean syncExistingSourceDirection(WorkbenchSlot slot,ActivityManager.RunningTaskInfo source,int sourceRotation,boolean portraitBridge){return host.syncExistingSourceDirection(slot,source,sourceRotation,portraitBridge);}
 @Override public WorkbenchSlot validateSourceTask(int id,int user,int sourceRotation,boolean portraitBridge) throws Exception{return host.validateSourceTask(id,user,sourceRotation,portraitBridge);}
}
