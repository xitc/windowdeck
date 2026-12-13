package io.github.xitc.windowdeck;

import android.animation.*;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.window.OnBackAnimationCallback;
import android.window.BackEvent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import android.window.OnBackInvokedDispatcher;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.Executor;

/** Owns layout state for the workbench. The activity is only the nested Host. */
final class LayoutMotionController {
 interface Host {
  Button addCard();
  void apply(WorkbenchSlot s,int[] r);
  boolean backgrounded();
  void cancelForLayout(boolean preservePose);
  float[] cardBox(WorkbenchSlot s);
  CardLayout.Result cardGeometry();
  boolean closing();
  Context context();
  CardMotion.Pose currentPose(WorkbenchSlot s);
  void detachCaption();
  int effectiveMode();
  String entranceSurfaceKey();
  String entranceWaitReason();
  boolean finishing();
  void fitRecoveryCover(WorkbenchSlot s,int w,int h);
  boolean focusPrimary(String reason);
  boolean initialized();
  void inputRole(WorkbenchSlot s,boolean isPrimary);
  void layoutAddCard(int[] box);
  void layoutCaption();
  void syncSwapCaption(float alpha);
  void unlockPromotedInput(WorkbenchSlot s);
  boolean layoutPosted();
  ViewTreeObserver.OnPreDrawListener motionFitListener();
  void poseCard(WorkbenchSlot s,CardMotion.Pose pose,CardMotion.Pose target);
  int[] presentationSize(WorkbenchSlot s);
  void queueTaskDirections();
  void raiseMain();
  void releaseEntrance();
  void removeMotionFitListener();
  void resetCardTransform(WorkbenchSlot s);
  CardMotion.Pose rolePose(WorkbenchSlot s,float[] box,boolean preview);
  boolean rotatePresentation(WorkbenchSlot s);
  void runOnUiThread(Runnable action);
  void scheduleLayoutEvidence(String reason);
  void setMotionFitListener(ViewTreeObserver.OnPreDrawListener value);
  void setSideRight(boolean right);
  CanvasStage stage();
  void updateNaturalBounds();
  TextView status();
  boolean stopped();
  void submitMotionFit(SurfaceControl.Transaction fit);
  int[] surfacePlate(WorkbenchSlot s);
  int taskId();
  boolean writeLeashFit(WorkbenchSlot s,SurfaceControl.Transaction t);
 }

 final WorkbenchSession session;
 final Handler handler;
 final CanvasBinding rom;
 final Host host;
 final LiveContentPump pump;
 final InteractionArbiter arbiter;
 LayoutMotionController(Host host,WorkbenchSession session,Handler handler,CanvasBinding rom,LiveContentPump pump,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.handler=handler;this.rom=rom;this.pump=pump;this.arbiter=arbiter;
 }

 private static final String TAG="WindowDeck";

 boolean sideRight;
 boolean layoutSwitchRail;
 boolean settlingInput;
 boolean startingSwitch;
 int switchGeneration;
 int switchDiagnosticTask=-1;
 final SwitchPreparation switchPreparation=new SwitchPreparation();
 int switchPrepareToken;
 WorkbenchSlot switchPrepareTarget;
 ArrayList<WorkbenchSlot> switchPrepareSlots;
 int[] switchPrepareTasks;
 int switchPreparePrimary;
 long switchPrepareSession;
 int switchOriginPrepareToken;
 long switchStarted,lastAnimationFrame,lastAnimationFrameNanos,currentSwitchVsyncId=-1L,maxFrameGap;
 Choreographer.VsyncCallback switchVsyncCallback;
 CardSpace switchSpace;
 final ArrayList<WorkbenchSlot> retiringSlots=new ArrayList<>();
 final IdentityHashMap<WorkbenchSlot,Float> retiringStartRatios=new IdentityHashMap<>();
 float promoteStartRatio=1f;
 IdentityHashMap<WorkbenchSlot,TopSwapSpring> topSwap;
 int animationFrames,motionFitFailures;
 ValueAnimator animation,addAnimation;
 LayoutPrepareRun layoutPreparation;
 Runnable layoutReadyRetry;
 long layoutRequestStarted;

 private static final class LayoutPrepareRun {
  final LayoutPreparation state;
  final SwitchMotion<WorkbenchSlot> source;
  final ArrayList<WorkbenchSlot> slots;
  final CardMotion.Pose[] poses;
  final SurfaceControl[] copies;
  final int[] widths,heights,presentedWidths;
  final boolean[] rotated;
  final int primary,oldMode,targetMode;
  final boolean oldSideRight,targetSideRight;
  final float extent;
  Runnable timeout;
  LayoutPrepareRun(long now,String key,SwitchMotion<WorkbenchSlot> source,WorkbenchSession session,
                   int oldMode,int targetMode,boolean oldSideRight,boolean targetSideRight,float extent){
   state=new LayoutPreparation(now,key);this.source=source;slots=new ArrayList<>(session.slots);
   primary=session.primary;this.oldMode=oldMode;this.targetMode=targetMode;
   this.oldSideRight=oldSideRight;this.targetSideRight=targetSideRight;this.extent=extent;
   int n=slots.size();poses=new CardMotion.Pose[n];copies=new SurfaceControl[n];
   widths=new int[n];heights=new int[n];presentedWidths=new int[n];rotated=new boolean[n];
   for(int i=0;i<n;i++)poses[i]=source.source(slots.get(i));
  }
  boolean modeFlip(){return oldMode!=targetMode;}
  void releaseCopies(){for(int i=0;i<copies.length;i++)if(copies[i]!=null){copies[i].release();copies[i]=null;}}
 }

 boolean preparingLayout(){return layoutPreparation!=null||layoutReadyRetry!=null;}
 boolean canPrepareLayout(){
  return !(host.closing()||host.finishing()||!host.initialized()||host.stopped()||host.backgrounded()
    ||arbiter.anyActive(InteractionArbiter.LAYOUT_PREP_BLOCKERS)
    ||host.layoutPosted()||host.stage().isLayoutRequested()||session.slots.isEmpty());
 }
 String layoutPreparationKey(){
  try{
   StringBuilder key=new StringBuilder().append(session.layoutMode).append(':').append(host.effectiveMode()).append(':').append(sideRight).append(':').append(session.primary)
    .append(':').append(host.stage().getWidth()).append(':').append(host.stage().getHeight()).append(':').append(host.stage().cardSpace());
   for(WorkbenchSlot s:session.slots){
    if(s.released||s.taskId<0||s.card==null||s.surface==null||s.card.isLayoutRequested()||s.surface.isLayoutRequested()){
     Log.w(TAG,"layout_prepare_slot_unready slot="+s.id+" task="+s.taskId+" released="+s.released+" card="+(s.card!=null)+" surface="+(s.surface!=null)+" card_layout="+(s.card!=null&&s.card.isLayoutRequested())+" surface_layout="+(s.surface!=null&&s.surface.isLayoutRequested()));return null;
    }
    CardMotion.Pose p=host.currentPose(s);int layer=LiveTaskContent.layerId((SurfaceControl)rom.taskLeash.get(s.surface));
    if(p==null||layer<0||s.renderBounds.isEmpty()){
     Log.w(TAG,"layout_prepare_slot_unready slot="+s.id+" task="+s.taskId+" pose="+(p!=null)+" layer="+layer+" render="+s.renderBounds);return null;
    }
    key.append(':').append(s.id).append(':').append(s.taskId).append(':').append(layer).append(':').append(s.renderBounds)
     .append(':').append(s.orientationAxis).append(':').append(s.taskOrientation.rotation()).append(':').append(s.taskOrientation.effectiveRotation())
     .append(':').append(host.rotatePresentation(s)).append(':').append(s.pinned)
     .append(':').append(Arrays.toString(p.box)).append(':').append(Arrays.toString(p.quad)).append(':').append(Arrays.toString(p.crop)).append(':').append(p.radius);
   }
   return key.toString();
  }catch(Throwable e){Log.w(TAG,"layout_prepare_key_unavailable",e);return null;}
 }
 boolean taskbarReady(){
  return session.layoutMode==PaneLayout.TASKBAR&&layoutPreparation==null&&layoutReadyRetry==null&&canPrepareLayout();
 }
 void toggleTaskbar(){
  if(layoutPreparation!=null||layoutReadyRetry!=null||!canPrepareLayout())return;
  if(session.layoutMode==PaneLayout.TASKBAR)session.layoutMode=session.previousLayout;
  else{
   session.previousLayout=session.layoutMode;
   session.layoutMode=PaneLayout.TASKBAR;
  }
  layoutCards(false);
  host.queueTaskDirections();
  handler.post(()->host.focusPrimary("taskbar_layout"));
 }
 void toggleLayout(){
  if(layoutReadyRetry!=null)return;
  int targetMode=session.layoutMode==PaneLayout.LEFT_RIGHT?PaneLayout.TOP_BOTTOM:PaneLayout.LEFT_RIGHT;
  prepareLayoutFlipAt(SystemClock.uptimeMillis(),targetMode,sideRight);
 }
 boolean toggleSidePosition(boolean targetRight){
  if(layoutReadyRetry!=null||session.layoutMode!=PaneLayout.LEFT_RIGHT||targetRight==sideRight)return false;
  return prepareLayoutFlipAt(SystemClock.uptimeMillis(),PaneLayout.LEFT_RIGHT,targetRight);
 }
 private boolean prepareLayoutFlipAt(long requested,int targetMode,boolean targetSideRight){
  if(layoutPreparation!=null||!canPrepareLayout())return false;
  if(targetMode==session.layoutMode&&targetSideRight==sideRight)return false;
  String key=layoutPreparationKey();
  if(key==null){
   final String tasks=taskIds();final int mode=session.layoutMode,primary=session.primary;final boolean right=sideRight;
   final long deadline=requested+1500;
   layoutReadyRetry=new Runnable(){public void run(){
    if(layoutReadyRetry!=this)return;
    if(host.closing()||host.finishing()||host.stopped()||host.backgrounded()||session.layoutMode!=mode||sideRight!=right||session.primary!=primary||!tasks.equals(taskIds())){
     layoutReadyRetry=null;Log.i(TAG,"layout_switch_wait_cancelled reason=state_changed");return;
    }
    if(canPrepareLayout()&&layoutPreparationKey()!=null){layoutReadyRetry=null;Log.i(TAG,"layout_switch_surface_ready wait_ms="+(SystemClock.uptimeMillis()-requested));prepareLayoutFlipAt(requested,targetMode,targetSideRight);return;}
    if(SystemClock.uptimeMillis()>=deadline){layoutReadyRetry=null;Log.w(TAG,"layout_switch_rejected reason=surface_not_ready wait_ms="+(SystemClock.uptimeMillis()-requested));return;}
    handler.postDelayed(this,50);
   }};
   Log.i(TAG,"layout_switch_wait_surface tasks="+tasks+" timeout_ms=1500");handler.postDelayed(layoutReadyRetry,50);return true;
  }
  SwitchMotion<WorkbenchSlot> source=SwitchMotion.capture(session.slots,s->s.card==null?null:host.currentPose(s));
  if(source==null){Log.w(TAG,"layout_switch_rejected reason=source_not_ready");return false;}
  CardMotion.Pose[] poses=new CardMotion.Pose[session.slots.size()];
  for(int i=0;i<session.slots.size();i++)poses[i]=source.source(session.slots.get(i));
  int oldMode=session.layoutMode;boolean oldSideRight=sideRight;
  float extent=LayoutSwitchMotion.extent(poses,session.primary,oldMode,host.cardGeometry().add,host.stage().getWidth(),oldSideRight);
  final LayoutPrepareRun run=new LayoutPrepareRun(requested,key,source,session,oldMode,targetMode,oldSideRight,targetSideRight,extent);
  layoutPreparation=run;
  run.timeout=()->finishLayoutPreparation(run,new LayoutSnapshots(run.slots.size()),false);
  Log.i(TAG,"layout_prepare_start tasks="+taskIds()+" mode="+oldMode+"->"+targetMode+" side_right="+oldSideRight+"->"+targetSideRight+" timeout_ms="+LayoutPreparation.WAIT_MS+" max_edge="+LayoutPreparation.MAX_EDGE);
  try{
   for(int i=0;i<run.slots.size();i++)if(i!=run.primary){
    WorkbenchSlot s=run.slots.get(i);
    run.widths[i]=s.renderBounds.width();run.heights[i]=s.renderBounds.height();
    run.presentedWidths[i]=host.presentationSize(s)[0];run.rotated[i]=host.rotatePresentation(s);
    run.copies[i]=(SurfaceControl)de.robv.android.xposed.XposedHelpers.newInstance(SurfaceControl.class,rom.taskLeash.get(s.surface),"WindowDeckLayoutSnapshot");
   }
  }catch(Throwable e){run.releaseCopies();Log.w(TAG,"layout_prepare_capture_unavailable",e);finishLayoutPreparation(run,new LayoutSnapshots(run.slots.size()),false);return true;}
  if(run.slots.size()==1){finishLayoutPreparation(run,new LayoutSnapshots(1),true);return true;}
  handler.postAtTime(run.timeout,run.state.deadline);
  if(!pump.worker().post(()->captureLayoutSnapshots(run))){run.releaseCopies();finishLayoutPreparation(run,new LayoutSnapshots(run.slots.size()),false);}
  return true;
 }
 void captureLayoutSnapshots(LayoutPrepareRun run){
  LayoutSnapshots frames=new LayoutSnapshots(run.slots.size());boolean complete=true;
  try{
   for(int i=0;i<run.copies.length;i++)if(i!=run.primary){
    if(!run.state.captureAllowed(SystemClock.uptimeMillis())){complete=false;break;}
    long started=SystemClock.uptimeMillis();
    Bitmap bitmap=LiveTaskContent.captureFrame(run.copies[i],run.widths[i],run.heights[i],LayoutPreparation.MAX_EDGE);
    if(bitmap==null){complete=false;break;}
    frames.put(i,bitmap);
    Log.i(TAG,"layout_prepare_capture index="+i+" elapsed_ms="+(SystemClock.uptimeMillis()-started)+" width="+bitmap.getWidth()+" height="+bitmap.getHeight()+" bytes="+bitmap.getAllocationByteCount());
   }
  }catch(Throwable e){complete=false;Log.w(TAG,"layout_prepare_capture_failed",e);}
  finally{run.releaseCopies();}
  final boolean ready=complete;
  if(!handler.post(()->finishLayoutPreparation(run,frames,ready)))frames.close();
 }
 void cancelLayoutPreparation(String reason){
  if(layoutReadyRetry!=null){
   handler.removeCallbacks(layoutReadyRetry);layoutReadyRetry=null;
   Log.i(TAG,"layout_switch_wait_cancelled reason="+reason);
  }
  LayoutPrepareRun run=layoutPreparation;if(run==null)return;
  layoutPreparation=null;run.state.cancel();handler.removeCallbacks(run.timeout);
  // A worker may currently be inside captureLayers. It owns the copied leashes
  // until its finally block, and its late result owns/recycles untransferred pixels.
  Log.i(TAG,"layout_prepare_result result=cancelled reason="+reason+" elapsed_ms="+(SystemClock.uptimeMillis()-run.state.started));
  handler.post(()->host.focusPrimary("layout_prepare_cancelled"));
 }
 void finishLayoutPreparation(LayoutPrepareRun run,LayoutSnapshots frames,boolean complete){
  if(layoutPreparation!=run){frames.close();return;}
  layoutPreparation=null;handler.removeCallbacks(run.timeout);
  LayoutPreparation.Result result=run.state.finish(SystemClock.uptimeMillis(),canPrepareLayout()?layoutPreparationKey():null);
  Log.i(TAG,"layout_prepare_result result="+result+" capture_complete="+complete+" elapsed_ms="+(SystemClock.uptimeMillis()-run.state.started));
  if(result==LayoutPreparation.Result.STALE||result==LayoutPreparation.Result.CANCELLED){frames.close();handler.post(()->host.focusPrimary("layout_prepare_stale"));return;}
  cancelAnimation(true);
  boolean blurMain=run.modeFlip();
  LayoutSwitchVisuals visuals=new LayoutSwitchVisuals(host.stage(),run.oldMode,run.extent,blurMain);
  layoutSwitchRail=complete&&result==LayoutPreparation.Result.READY;
  try{
   if(layoutSwitchRail){
    for(int i=0;i<run.slots.size();i++)if(i!=run.primary){
     WorkbenchSlot slot=run.slots.get(i);
     visuals.sideOwned(frames.take(i),run.poses[i],run.widths[i],run.heights[i],run.presentedWidths[i],run.rotated[i]);
     visuals.chrome(slot.icon,slot.card.getLeft()+slot.icon.getLeft(),slot.card.getTop()+slot.icon.getTop());
     visuals.chrome(slot.pin,slot.card.getLeft()+slot.pin.getLeft(),slot.card.getTop()+slot.pin.getTop());
    }
    visuals.chrome(host.addCard(),host.addCard().getLeft(),host.addCard().getTop());visuals.attach();
   }
  }catch(Throwable e){
   visuals.close();visuals=new LayoutSwitchVisuals(host.stage(),run.oldMode,run.extent,blurMain);layoutSwitchRail=false;
   Log.w(TAG,"layout_switch_rail_degraded reason=snapshot_unavailable",e);
  }finally{frames.close();}
  session.layoutSwitchVisuals=visuals;host.addCard().setEnabled(false);host.detachCaption();
  for(WorkbenchSlot slot:session.slots)slot.motionPose=run.source.source(slot);
  session.layoutMode=run.targetMode;
  if(run.targetSideRight!=sideRight)host.setSideRight(run.targetSideRight);
  layoutRequestStarted=run.state.started;
  layoutCards(true,run.source);host.queueTaskDirections();
  Log.i(TAG,"layout_mode="+session.layoutMode+" side_right="+sideRight+" tasks="+taskIds()+" animation="+(run.modeFlip()?"layout_flip":"side_flip")+" old_mode="+run.oldMode+" old_side_right="+run.oldSideRight+" rail_snapshots="+layoutSwitchRail);
 }
 void clearLayoutSwitch(){
  if(session.layoutSwitchVisuals==null)return;
  session.layoutSwitchVisuals.close();session.layoutSwitchVisuals=null;layoutSwitchRail=false;
  host.addCard().setTranslationX(0);host.addCard().setTranslationY(0);host.addCard().setEnabled(true);
 }
 void layoutCards(boolean animate){layoutCards(animate,null);}
 void layoutCards(boolean animate,SwitchMotion<WorkbenchSlot> source){
  layoutCards(animate,source,null,null,null);
 }
 void layoutCards(boolean animate,SwitchMotion<WorkbenchSlot> source,WorkbenchSlot oldMain,IdentityHashMap<WorkbenchSlot,TopSwapSpring> previousTopSwap,Rect icon){
  if(arbiter.isActive(InteractionArbiter.Kind.SIDE_SORT))arbiter.abort(InteractionArbiter.Kind.SIDE_SORT,"layout_cards");
  cancelLayoutPreparation("layout_changed");
  if(session.slots.isEmpty()||host.closing()){clearRetirement();return;}
  final boolean detachForLayoutFlip=animate&&session.layoutSwitchVisuals!=null;
  final boolean swapCaption=animate&&icon==null&&oldMain!=null&&session.layoutSwitchVisuals==null;
  if(detachForLayoutFlip||swapCaption){startingSwitch=true;if(detachForLayoutFlip)host.detachCaption();}
  session.promoteInputUnlocked=false;
  final IdentityHashMap<WorkbenchSlot,int[]> oldSizes=new IdentityHashMap<>();
  final CardLayout.Result geometry;
  try{
   for(WorkbenchSlot s:session.slots)oldSizes.put(s,host.presentationSize(s));
   host.updateNaturalBounds();
   geometry=host.cardGeometry();host.layoutAddCard(geometry.add);
  }finally{startingSwitch=false;}
  int[][] target=geometry.cards;
  final ArrayList<WorkbenchSlot> current=new ArrayList<>(session.slots);
  if(!animate){clearLayoutSwitch();clearRetirement();for(int i=0;i<current.size();i++){WorkbenchSlot s=current.get(i);if(s.card==null)return;s.motionPose=null;host.resetCardTransform(s);host.inputRole(s,i==session.primary);host.apply(s,target[i]);}host.raiseMain();host.layoutCaption();scheduleLayoutEvidence("settled");return;}
  final CardMotion.Pose[] from=new CardMotion.Pose[current.size()],to=new CardMotion.Pose[current.size()];
  final CardSpace space=host.stage().cardSpace();
  for(int i=0;i<current.size();i++){
   WorkbenchSlot s=current.get(i);if(s.card==null){clearRetirement();return;}
   from[i]=source==null?host.currentPose(s):source.source(s);
   if(from[i]==null){Log.w(TAG,"switch_degraded reason=missing_source_pose slot="+s.id+" task="+s.taskId);layoutCards(false);return;}
   int[] oldSize=oldSizes.get(s),newSize=host.presentationSize(s);
   from[i]=CardMotion.resizeCrop(from[i],oldSize[0],oldSize[1],newSize[0],newSize[1]);
   int[] r=target[i];to[i]=host.rolePose(s,new float[]{r[0],r[1],r[2],r[3]},i!=session.primary);
  }
  final boolean layoutFlip=session.layoutSwitchVisuals!=null,rail=layoutFlip&&layoutSwitchRail;
  if(!layoutFlip)layoutRequestStarted=0;
  final long requestedAt=layoutRequestStarted;
  final int mode=host.effectiveMode();
  final float railExtent=LayoutSwitchMotion.extent(to,session.primary,mode,geometry.add,host.stage().getWidth(),sideRight);
  if(rail)for(int i=0;i<current.size();i++)if(i!=session.primary)from[i]=LayoutSwitchMotion.incoming(to[i],mode,railExtent,0);
  final boolean dock=icon!=null;
  if(dock){
   int primary=session.primary;
   from[primary]=DockSwitchMotion.open(to[primary],icon.exactCenterX(),icon.exactCenterY(),icon.width(),0);
  }
  final boolean mainSide=oldMain!=null&&!layoutFlip&&!dock;
  switchDiagnosticTask=mainSide?current.get(session.primary).taskId:-1;
  final boolean coordinateSpring=mainSide;
  final int springCoord=TopSwapSpring.coordIndex(mode,sideRight);
  final String springAxis=mode==PaneLayout.TOP_BOTTOM?"y":"x";
  final long duration=dock?DockSwitchMotion.DURATION:coordinateSpring?TopSwapSpring.WATCHDOG_MS:layoutFlip?LayoutSwitchMotion.DURATION_MS:MotionSpec.SWITCH_MS;
  final int generation=++switchGeneration;
  switchSpace=space;
  switchStarted=SystemClock.uptimeMillis();lastAnimationFrame=switchStarted;lastAnimationFrameNanos=System.nanoTime();currentSwitchVsyncId=-1L;maxFrameGap=0;animationFrames=0;session.resizeStats.reset();motionFitFailures=0;
  clearSwitchVsync();
  final TopSwapSpring[] tracks=coordinateSpring?new TopSwapSpring[current.size()]:null;
  if(coordinateSpring){
   topSwap=new IdentityHashMap<>();
   for(int i=0;i<current.size();i++){
    WorkbenchSlot slot=current.get(i);
    TopSwapSpring track=new TopSwapSpring(from[i],to[i],previousTopSwap==null?null:previousTopSwap.get(slot),springCoord);
    tracks[i]=track;topSwap.put(slot,track);
    if(!track.done)Log.i(TAG,"switch_spring_"+springAxis+" generation="+generation+" task="+slot.taskId+" coord="+springCoord+" start="+track.start+" goal="+track.goal+" velocity="+track.velocity+" physical="+track.physical);
   }
   reconcileRetirements(current,oldMain,tracks);
  }else clearRetirement();
  final boolean[] promoteThresholdLogged={coordinateSpring&&MainSideMotion.promotedThresholdReached(from[session.primary],to[session.primary])};
  animation=ValueAnimator.ofFloat(0,1);animation.setDuration(duration);animation.setInterpolator(dock?t->DockSwitchMotion.spring(t,250,DockSwitchMotion.DURATION):layoutFlip||coordinateSpring?t->t:MotionSpec::geometry);
  // All slots already own the captured source frame before target layout begins.
  // Source crop is normalized to the new task size before interpolating geometry.
  for(int i=0;i<current.size();i++){
   WorkbenchSlot s=current.get(i);s.motionPose=from[i];host.inputRole(s,i==session.primary);host.apply(s,target[i]);host.poseCard(s,from[i],to[i]);
  }
  if(coordinateSpring){
   initRetirements(current,to);anchorRetiringBadges();
   WorkbenchSlot promoted=current.get(session.primary);
   float startPromoteRatio=promoted.motionPose==null?0f:MainSideMotion.heightRatio(promoted.motionPose,to[session.primary]);
   host.syncSwapCaption(MainSideMotion.promoteCaptionAlpha(startPromoteRatio));
   if(promoteThresholdLogged[0]){session.promoteInputUnlocked=true;host.unlockPromotedInput(promoted);}
  }
  if(dock){
   host.stage().retiringCards.add(oldMain.card);
   oldMain.icon.setVisibility(View.GONE);
   oldMain.pin.setVisibility(View.GONE);
  }
  host.raiseMain();
  if(rail){float initOffset=LayoutSwitchMotion.offset(railExtent,0,true);host.addCard().setTranslationX(mode==PaneLayout.LEFT_RIGHT?initOffset:0);host.addCard().setTranslationY(mode==PaneLayout.TOP_BOTTOM?initOffset:0);}
  host.setMotionFitListener(()->{
   if(generation==switchGeneration&&!host.closing()&&!host.stopped()&&!host.backgrounded()){
    if(!retainSwitchSpace(generation))return true;
    anchorRetiringBadges();
    try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){
     if(currentSwitchVsyncId>0)fit.setFrameTimeline(currentSwitchVsyncId);
     boolean ready=true;for(WorkbenchSlot s:current){host.fitRecoveryCover(s,s.surface.getWidth(),s.surface.getHeight());ready&=host.writeLeashFit(s,fit);}
     if(ready)host.submitMotionFit(fit);else motionFitFailures++;
    }catch(Throwable e){motionFitFailures++;Log.w(TAG,"switch_frame_fit_failed generation="+generation,e);}
   }
   return true;
  });
  host.stage().getViewTreeObserver().addOnPreDrawListener(host.motionFitListener());
  final ValueAnimator owner=animation;
  if(coordinateSpring){
   switchVsyncCallback=frameData->{
    if(generation!=switchGeneration||animation!=owner||switchVsyncCallback==null)return;
    if(!retainSwitchSpace(generation))return;
    long frameNanos=frameData.getFrameTimeNanos();
    long rawGapMs=lastAnimationFrameNanos>0&&frameNanos>lastAnimationFrameNanos?(frameNanos-lastAnimationFrameNanos)/1_000_000L:0L;
    long now=SystemClock.uptimeMillis(),wallGap=Math.max(0L,now-lastAnimationFrame);
    maxFrameGap=Math.max(maxFrameGap,Math.max(rawGapMs,wallGap));lastAnimationFrame=now;
    long deltaNanos=MainSideMotion.clampFrameDeltaNanos(lastAnimationFrameNanos,frameNanos);
    lastAnimationFrameNanos=frameNanos;
    currentSwitchVsyncId=frameData.getPreferredFrameTimeline().getVsyncId();
    animationFrames++;
    boolean forceEnd=now-switchStarted>=duration;
    boolean allStopped=true;
    for(int i=0;i<current.size();i++){
     WorkbenchSlot slot=current.get(i);
     TopSwapSpring track=tracks[i];boolean wasDone=track.done;
     CardMotion.Pose pose=track.stepNanos(deltaNanos,forceEnd,space.x,space.y);
     allStopped&=track.done;
     if(track.done&&!wasDone)Log.i(TAG,"switch_spring_"+springAxis+"_stop generation="+generation+" task="+slot.taskId+" frame="+animationFrames+" watchdog="+forceEnd);
     host.poseCard(slot,pose,to[i]);
    }
    updateRetirements(current,to);
    anchorRetiringBadges();
    WorkbenchSlot promoted=current.get(session.primary);
    float promoteRatio=promoted.motionPose==null?0f:MainSideMotion.heightRatio(promoted.motionPose,to[session.primary]);
    host.syncSwapCaption(MainSideMotion.promoteCaptionAlpha(promoteRatio));
    if(!promoteThresholdLogged[0]&&promoted.motionPose!=null&&MainSideMotion.promotedThresholdReached(promoted.motionPose,to[session.primary])){
     promoteThresholdLogged[0]=true;
     session.promoteInputUnlocked=true;
     host.unlockPromotedInput(promoted);
     Log.i(TAG,"switch_promote_threshold generation="+generation+" task="+promoted.taskId+" frame="+animationFrames+" ratio="+promoteRatio+" input_unlocked=true");
    }
    host.stage().invalidate();
    if(allStopped||forceEnd){finishSwitchAnimation(owner,generation);owner.cancel();}
    else if(switchVsyncCallback!=null)Choreographer.getInstance().postVsyncCallback(switchVsyncCallback);
   };
  }else{
   animation.addUpdateListener(a->{
    if(!retainSwitchSpace(generation))return;
    long now=SystemClock.uptimeMillis(),delta=Math.max(0,now-lastAnimationFrame);
    maxFrameGap=Math.max(maxFrameGap,delta);lastAnimationFrame=now;animationFrames++;
    if(layoutFlip&&animationFrames==1)Log.i(TAG,"layout_switch_first_update generation="+generation+" since_request_ms="+(now-requestedAt)+" prepare_ms="+(switchStarted-requestedAt));
    float time=(Float)a.getAnimatedValue(),f=layoutFlip?LayoutSwitchMotion.progress(time):time;
    for(int i=0;i<current.size();i++){
     WorkbenchSlot slot=current.get(i);
     CardMotion.Pose frame;
     if(dock&&i==session.primary){
      frame=DockSwitchMotion.open(to[i],icon.exactCenterX(),icon.exactCenterY(),icon.width(),f);
      host.stage().mainShadowStrength=4*f*(1-f);
     }else if(dock&&slot==oldMain){
      // Keep the old surface behind the opening app until it is fully covered.
      frame=f>=1?to[i]:DockSwitchMotion.retire(from[i],f);
      slot.card.retireScrimAlpha=.28f*f;
     }else frame=CardMotion.between(from[i],to[i],f);
     host.poseCard(slot,frame,to[i]);
    }
    if(layoutFlip&&session.layoutSwitchVisuals!=null){
     session.layoutSwitchVisuals.frame(time);
     if(rail){float offset=LayoutSwitchMotion.offset(railExtent,f,true);host.addCard().setTranslationX(mode==PaneLayout.LEFT_RIGHT?offset:0);host.addCard().setTranslationY(mode==PaneLayout.TOP_BOTTOM?offset:0);}
    }
    host.stage().invalidate();
   });
  }
  animation.addListener(new AnimatorListenerAdapter(){public void onAnimationEnd(Animator a){finishSwitchAnimation(a,generation);}});
  Log.i(TAG,"switch_animation_start generation="+generation+" prepare_token="+switchOriginPrepareToken+" tasks="+taskIds()+" duration_ms="+duration+" layout_flip="+layoutFlip+" ordinary_swap="+mainSide+" geometry="+(dock?"dock_icon":coordinateSpring?"vivo_spring_"+springAxis:"quad_crop_radius")+" coordinates="+space);
  if(mainSide){
   HandoffDiagnostics.timeline(HandoffDiagnostics.Event.MAIN_SIDE_SWITCH,"promoted",switchDiagnosticTask);
   HandoffDiagnostics.timeline(HandoffDiagnostics.Event.MAIN_SIDE_SWITCH,"demoted",oldMain.taskId);
  }
  animation.start();
  if(coordinateSpring&&animation==owner&&switchVsyncCallback!=null)
   Choreographer.getInstance().postVsyncCallback(switchVsyncCallback);
 }
 private void clearSwitchVsync(){
  if(switchVsyncCallback!=null){
   Choreographer.getInstance().removeVsyncCallback(switchVsyncCallback);
   switchVsyncCallback=null;
  }
  currentSwitchVsyncId=-1L;
  lastAnimationFrameNanos=0L;
 }
 private void finishSwitchAnimation(Animator owner,int generation){
  if(animation!=owner)return;
  clearSwitchVsync();
  animation=null;topSwap=null;settlingInput=true;host.removeMotionFitListener();
  if(switchSpace!=null&&session.layoutSwitchVisuals==null)host.syncSwapCaption(1f);
  anchorRetiringBadges();
  settleSwitch(generation,SystemClock.uptimeMillis()+MotionSpec.ARRIVAL_UNLOCK_MS);
 }
 private void reconcileRetirements(ArrayList<WorkbenchSlot> current,WorkbenchSlot oldMain,TopSwapSpring[] tracks){
  ArrayList<WorkbenchSlot> previous=new ArrayList<>(retiringSlots);
  IdentityHashMap<WorkbenchSlot,Float> priorStarts=new IdentityHashMap<>(retiringStartRatios);
  retiringSlots.clear();
  retiringStartRatios.clear();
  if(oldMain!=null&&current.indexOf(oldMain)>=0&&current.indexOf(oldMain)!=session.primary)retiringSlots.add(oldMain);
  for(WorkbenchSlot prior:previous){
   int idx=current.indexOf(prior);
   if(idx>=0&&idx!=session.primary&&prior!=oldMain&&!tracks[idx].done){
    retiringSlots.add(prior);
    Float saved=priorStarts.get(prior);
    if(saved!=null)retiringStartRatios.put(prior,saved);
   }else if(prior!=oldMain){
    if(prior.card!=null)prior.card.retireScrimAlpha=0f;
    if(prior.icon!=null)resetRetiringBadge(prior.icon);
    if(prior.pin!=null)resetRetiringBadge(prior.pin);
   }
  }
 }
 private void initRetirements(ArrayList<WorkbenchSlot> current,CardMotion.Pose[] to){
  host.stage().retiringCards.clear();
  WorkbenchSlot promoted=current.get(session.primary);
  promoteStartRatio=promoted.motionPose==null?1f:MainSideMotion.heightRatio(promoted.motionPose,to[session.primary]);
  host.stage().mainShadowStrength=MainSideMotion.promoteShadowStrength(promoteStartRatio,promoteStartRatio);
  for(WorkbenchSlot s:current)if(s.card!=null&&!retiringSlots.contains(s))s.card.retireScrimAlpha=0f;
  for(WorkbenchSlot slot:retiringSlots){
   int idx=current.indexOf(slot);
   if(idx<0||slot.motionPose==null)continue;
   float ratio=MainSideMotion.retirementRatio(slot.motionPose,to[idx]);
   Float startRatio=retiringStartRatios.get(slot);
   if(startRatio==null){startRatio=ratio;retiringStartRatios.put(slot,startRatio);}
   if(ratio>MainSideMotion.RETIRE_HEIGHT_RATIO)host.stage().retiringCards.add(slot.card);
   if(slot.card!=null)slot.card.retireScrimAlpha=MainSideMotion.retiringScrimAlpha(ratio,startRatio);
   float alpha=MainSideMotion.retirementAlpha(ratio);
   slot.icon.setAlpha(alpha);slot.pin.setAlpha(alpha);
  }
 }
 void updateRetirements(ArrayList<WorkbenchSlot> current,CardMotion.Pose[] to){
  WorkbenchSlot promoted=current.get(session.primary);
  host.stage().mainShadowStrength=promoted.motionPose==null?0f:
    MainSideMotion.promoteShadowStrength(MainSideMotion.heightRatio(promoted.motionPose,to[session.primary]),promoteStartRatio);
  for(WorkbenchSlot slot:retiringSlots){
   int idx=current.indexOf(slot);
   if(idx<0||slot.motionPose==null)continue;
   float ratio=MainSideMotion.retirementRatio(slot.motionPose,to[idx]);
   if(ratio<=MainSideMotion.RETIRE_HEIGHT_RATIO&&host.stage().retiringCards.remove(slot.card))
    Log.i(TAG,"switch_retire_threshold generation="+switchGeneration+" task="+slot.taskId+" frame="+animationFrames+" ratio="+ratio);
   Float startRatio=retiringStartRatios.get(slot);
   if(slot.card!=null)slot.card.retireScrimAlpha=MainSideMotion.retiringScrimAlpha(ratio,startRatio==null?ratio:startRatio);
   float alpha=MainSideMotion.retirementAlpha(ratio);
   if(alpha>0&&slot.icon.getAlpha()==0)
    Log.i(TAG,"switch_retire_icon generation="+switchGeneration+" task="+slot.taskId+" frame="+animationFrames+" alpha="+alpha);
   slot.icon.setAlpha(alpha);slot.pin.setAlpha(alpha);
  }
 }
 private void anchorRetiringBadges(){
  for(WorkbenchSlot slot:retiringSlots){
   if(slot.card==null)continue;
   anchorRetiringBadge(slot.card,slot.icon);
   anchorRetiringBadge(slot.card,slot.pin);
  }
 }
 private static void anchorRetiringBadge(PreviewCard card,View badge){
  if(card==null||badge==null)return;
  // poseCard scales around (0,0). Keep the badge at its laid-out side slot.
  float sx=card.getScaleX(),sy=card.getScaleY();
  if(Math.abs(sx)<1e-4f||Math.abs(sy)<1e-4f)return;
  badge.setPivotX(0);badge.setPivotY(0);
  badge.setScaleX(1/sx);badge.setScaleY(1/sy);
  badge.setTranslationX((badge.getLeft()-card.getTranslationX())/sx-badge.getLeft());
  badge.setTranslationY((badge.getTop()-card.getTranslationY())/sy-badge.getTop());
 }
 void clearRetirement(){
  host.stage().retiringCards.clear();
  host.stage().mainShadowStrength=0f;
  promoteStartRatio=1f;
  retiringStartRatios.clear();
  for(WorkbenchSlot s:session.slots)if(s.card!=null)s.card.retireScrimAlpha=0f;
  if(retiringSlots.isEmpty())return;
  for(WorkbenchSlot slot:retiringSlots){
   if(slot.icon!=null)resetRetiringBadge(slot.icon);
   if(slot.pin!=null)resetRetiringBadge(slot.pin);
  }
  retiringSlots.clear();
 }
 private static void resetRetiringBadge(View badge){
  badge.setTranslationX(0);badge.setTranslationY(0);badge.setScaleX(1);badge.setScaleY(1);
  badge.resetPivot();badge.setAlpha(1);
 }
 boolean retainSwitchSpace(int generation){
  if(generation!=switchGeneration)return false;
  CardSpace current=host.stage().cardSpace();
  if(switchSpace!=null&&switchSpace.same(current))return true;
  Log.i(TAG,"switch_coordinates_changed generation="+generation+" from="+switchSpace+" to="+current);
  cancelAnimation();layoutCards(false);host.queueTaskDirections();
  handler.post(()->host.focusPrimary("switch_coordinates_changed"));
  return false;
 }
 String switchSurfaceKey(){
  String key=host.entranceSurfaceKey();if(key==null)return null;
  StringBuilder out=new StringBuilder(key).append(':').append(host.stage().cardSpace());
  for(WorkbenchSlot s:session.slots){
   if(s.motionPose==null)return null;
   out.append(':').append(Arrays.toString(host.cardBox(s))).append(':').append(Arrays.toString(s.motionPose.quad)).append(':').append(Arrays.toString(s.motionPose.crop));
  }
  return out.toString();
 }
 void settleSwitch(int generation,long deadline){
  if(generation!=switchGeneration||!settlingInput||host.closing()||host.stopped()||host.backgrounded())return;
  if(!retainSwitchSpace(generation))return;
  if(SystemClock.uptimeMillis()>=deadline){
   Log.w(TAG,"switch_settle_timeout generation="+generation+" waiting_for="+host.entranceWaitReason());
   logSwitch("failed_settle_timeout");cancelAnimation();layoutCards(false);return;
  }
  String key=switchSurfaceKey();
  if(key==null){handler.postDelayed(()->settleSwitch(generation,deadline),MotionSpec.SURFACE_RETRY_MS);return;}
  try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){
   for(WorkbenchSlot s:session.slots)if(!host.writeLeashFit(s,fit))throw new IllegalStateException("Unfitted switch slot "+s.id);
   fit.addTransactionCommittedListener((Executor)handler::post,()->{
    if(generation!=switchGeneration||!settlingInput)return;
    host.stage().getViewTreeObserver().registerFrameCommitCallback(()->handler.post(()->{
     if(generation!=switchGeneration||!settlingInput||host.closing()||host.stopped()||host.backgrounded())return;
     if(!retainSwitchSpace(generation))return;
     if(SystemClock.uptimeMillis()>=deadline){settleSwitch(generation,deadline);return;}
     if(!key.equals(switchSurfaceKey())){settleSwitch(generation,deadline);return;}
     settlingInput=false;session.promoteInputUnlocked=false;switchSpace=null;clearLayoutSwitch();clearRetirement();
     for(int i=0;i<session.slots.size();i++){WorkbenchSlot s=session.slots.get(i);s.motionPose=null;host.resetCardTransform(s);host.inputRole(s,i==session.primary);int[] plate=host.surfacePlate(s);host.fitRecoveryCover(s,plate[0],plate[1]);}
     host.layoutCaption();logSwitch(motionFitFailures==0?"settled":"failed_motion_fit");scheduleLayoutEvidence("switch");handler.post(()->host.focusPrimary("switch"));
    }));host.stage().invalidate();
   });host.submitMotionFit(fit);host.stage().invalidate();
   // A missing compositor or host-frame callback is a failure, too.
   handler.postDelayed(()->{if(generation==switchGeneration&&settlingInput)settleSwitch(generation,deadline);},Math.max(1,deadline-SystemClock.uptimeMillis()));
  }catch(Throwable e){Log.w(TAG,"switch_final_fit_failed generation="+generation,e);handler.postDelayed(()->settleSwitch(generation,deadline),MotionSpec.SURFACE_RETRY_MS);}
 }
 void scheduleLayoutEvidence(String reason){host.scheduleLayoutEvidence(reason);}
 boolean switching(){return animation!=null||settlingInput||startingSwitch;}
 void logSwitch(String result){
  if(switchDiagnosticTask>=0){
   HandoffDiagnostics.timeline(HandoffDiagnostics.Event.MAIN_SIDE_SWITCH,result,switchDiagnosticTask);
   switchDiagnosticTask=-1;
  }
  Log.i(TAG,"switch_metrics result="+result+" generation="+switchGeneration+" primary="+session.primary+" elapsed_ms="+(SystemClock.uptimeMillis()-switchStarted)+" frames="+animationFrames+" max_frame_gap_ms="+maxFrameGap+" resize_calls="+session.resizeStats.calls()+" resize_wall_us="+(session.resizeStats.nanos()/1000)+" fit_failures="+motionFitFailures);}
 void cancelAnimation(){
  cancelAnimation(false,false);
 }
 void cancelAnimation(boolean preservePose){
  cancelAnimation(preservePose,false);
 }
 private void cancelAnimation(boolean preservePose,boolean preserveRetirement){
  cancelLayoutPreparation("animation_cancelled");
  clearLayoutSwitch();
  arbiter.abort(InteractionArbiter.Kind.TASK_ROTATION,"cancelled");
  arbiter.abort(InteractionArbiter.Kind.HANDOFF_PRESENTATION,"animation_cancelled");
  if(addAnimation!=null){ValueAnimator old=addAnimation;addAnimation=null;old.cancel();host.releaseEntrance();}
  boolean wasSwitching=switching();
  if(wasSwitching)logSwitch("cancelled");switchGeneration++;host.removeMotionFitListener();
  clearSwitchVsync();
  settlingInput=false;startingSwitch=false;session.promoteInputUnlocked=false;switchSpace=null;topSwap=null;
  if(animation!=null){ValueAnimator old=animation;animation=null;old.cancel();}
  if(!preserveRetirement)clearRetirement();
  if(!preservePose)for(WorkbenchSlot s:session.slots)s.motionPose=null;
  arbiter.abort(InteractionArbiter.Kind.SHORTCUT_ENTRANCE,"layout_change");
  host.cancelForLayout(preservePose);
  if(wasSwitching&&!preservePose&&!host.closing())host.layoutCaption();
 }
 void recordResize(long elapsed){session.resizeStats.record(elapsed);}
 void queueExistingSwitch(WorkbenchSlot selected,long selectionSession){
  cancelSwitchPreparation("superseded");
  switchPrepareTarget=selected;switchPrepareSession=selectionSession;switchPreparePrimary=session.primary;
  switchPrepareSlots=new ArrayList<>(session.slots);switchPrepareTasks=new int[session.slots.size()];
  for(int i=0;i<session.slots.size();i++){WorkbenchSlot slot=session.slots.get(i);switchPrepareTasks[i]=slot.taskId;}
  final int token=switchPrepareToken=switchPreparation.begin(SystemClock.uptimeMillis(),MotionSpec.ARRIVAL_UNLOCK_MS);
  // Do not read a destroyed background Surface or reorder Slots before restoration.
  for(int i=0;i<session.slots.size();i++)host.inputRole(session.slots.get(i),i==session.primary);
  Log.i(TAG,"switch_prepare_wait token="+token+" task="+selected.taskId+" session="+selectionSession+" container="+host.taskId()+" tasks="+taskIds());
  handler.post(()->prepareExistingSwitch(token));
  handler.postDelayed(()->{if(switchPreparation.current(token))failSwitchPreparation(token,"timeout");},MotionSpec.ARRIVAL_UNLOCK_MS);
 }
 boolean sameSwitchParticipants(){
  if(switchPrepareSlots==null||switchPrepareSlots.size()!=session.slots.size()||session.primary!=switchPreparePrimary)return false;
  for(int i=0;i<session.slots.size();i++){
   WorkbenchSlot s=session.slots.get(i);if(s!=switchPrepareSlots.get(i)||s.released||switchPrepareTasks[i]<0)return false;
   // A rebind can temporarily publish -1; readiness will wait. A different real
   // task never inherits this request, even if its package name is the same.
   if(s.taskId>=0&&s.taskId!=switchPrepareTasks[i])return false;
  }
  return switchPrepareTarget!=null&&session.slots.contains(switchPrepareTarget);
 }
 void prepareExistingSwitch(int token){
  if(!switchPreparation.waiting(token))return;
  if(host.closing()||host.finishing()||!sameSwitchParticipants()){failSwitchPreparation(token,"identity_changed");return;}
  if(switchPreparation.remaining(SystemClock.uptimeMillis())==0){failSwitchPreparation(token,"timeout");return;}
  int switchWaitBlockers=InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.ARRIVAL.bit()|InteractionArbiter.Kind.HANDOFF_PRESENTATION.bit()|InteractionArbiter.Kind.ENTRANCE_COVER.bit();
  if(host.stopped()||host.backgrounded()||arbiter.anyActive(switchWaitBlockers)||animation!=null||settlingInput){
   handler.postDelayed(()->prepareExistingSwitch(token),MotionSpec.SURFACE_RETRY_MS);return;
  }
  String key=host.entranceSurfaceKey();
  if(key==null){handler.postDelayed(()->prepareExistingSwitch(token),MotionSpec.SURFACE_RETRY_MS);return;}
  final int ticket=switchPreparation.commit(token,SystemClock.uptimeMillis());
  if(ticket<0){failSwitchPreparation(token,"timeout");return;}
  try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){
   for(WorkbenchSlot s:session.slots)if(!host.writeLeashFit(s,fit))throw new IllegalStateException("Unfitted existing-switch slot "+s.id);
   fit.addTransactionCommittedListener((Executor)handler::post,()->{
    if(!switchPreparation.committing(token,ticket))return;
    host.stage().getViewTreeObserver().registerFrameCommitCallback(()->handler.post(()->{
     if(!switchPreparation.committing(token,ticket))return;
     if(host.closing()||host.finishing()||!sameSwitchParticipants()){failSwitchPreparation(token,"identity_changed");return;}
     boolean ready=!host.stopped()&&!host.backgrounded()&&!arbiter.anyActive(switchWaitBlockers)&&animation==null&&!settlingInput&&key.equals(host.entranceSurfaceKey());
     for(WorkbenchSlot s:session.slots)ready&=s.taskId>=0&&host.currentPose(s)!=null;
     if(!ready){retrySwitchPreparation(token,ticket);return;}
     WorkbenchSlot selected=switchPrepareTarget;long selectionSession=switchPrepareSession;int task=selected.taskId,index=session.slots.indexOf(selected);
     if(!switchPreparation.ready(token,ticket,SystemClock.uptimeMillis())){failSwitchPreparation(token,"timeout");return;}
     clearSwitchPreparation();
     Log.i(TAG,"switch_prepare_result result=ready token="+token+" task="+task+" session="+selectionSession+" container="+host.taskId());
     // promote samples the restored, committed pose immediately before changing roles.
     switchOriginPrepareToken=token;
     try{promote(index);}finally{switchOriginPrepareToken=0;}
    }));host.stage().invalidate();
   });host.submitMotionFit(fit);host.stage().invalidate();
  }catch(Throwable e){Log.w(TAG,"switch_prepare_fit_failed token="+token+" ticket="+ticket,e);retrySwitchPreparation(token,ticket);}
 }
 void retrySwitchPreparation(int token,int ticket){
  if(switchPreparation.retry(token,ticket,SystemClock.uptimeMillis()))handler.postDelayed(()->prepareExistingSwitch(token),MotionSpec.SURFACE_RETRY_MS);
  else if(switchPreparation.current(token))failSwitchPreparation(token,"timeout");
 }
 void clearSwitchPreparation(){switchPrepareTarget=null;switchPrepareSlots=null;switchPrepareTasks=null;switchPrepareSession=0;}
 void cancelSwitchPreparation(String reason){
  if(!switchPreparation.pending())return;
  int task=switchPrepareTarget==null?-1:switchPrepareTarget.taskId;
  switchPreparation.cancel();clearSwitchPreparation();
  Log.i(TAG,"switch_prepare_result result=cancelled token="+switchPrepareToken+" task="+task+" reason="+reason);
  if(!host.closing())for(int i=0;i<session.slots.size();i++)if(session.slots.get(i).card!=null)host.inputRole(session.slots.get(i),i==session.primary);
 }
 void failSwitchPreparation(int token,String reason){
  if(!switchPreparation.current(token))return;
  int task=switchPrepareTarget==null?-1:switchPrepareTarget.taskId;
  if(!switchPreparation.timeout(token,SystemClock.uptimeMillis()))switchPreparation.cancel();
  clearSwitchPreparation();
  Log.w(TAG,"switch_prepare_result result=failed token="+token+" task="+task+" reason="+reason+" waiting_for="+host.entranceWaitReason());
  arbiter.abort(InteractionArbiter.Kind.ENTRANCE_COVER,"switch_prepare_"+reason);
  if(!host.closing()){for(int i=0;i<session.slots.size();i++)if(session.slots.get(i).card!=null)host.inputRole(session.slots.get(i),i==session.primary);Toast.makeText(host.context(),"窗口尚未恢复，请再试一次",Toast.LENGTH_SHORT).show();}
 }
 void promote(int index){promote(index,null);}
 void promote(int index,Rect icon){
  if(session.layoutSwitchVisuals!=null||host.closing()||arbiter.anyActive(InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit())||index<0||index>=session.slots.size()||index==session.primary)return;
  if(session.layoutMode==PaneLayout.TASKBAR){
   WorkbenchSlot incoming=session.slots.get(index);
   if(!taskbarReady()||incoming.released||incoming.card==null||incoming.taskId<0)return;
   WorkbenchSlot outgoing=session.slots.get(session.primary);
   SwitchMotion<WorkbenchSlot> source=icon==null?null:SwitchMotion.capture(session.slots,host::currentPose);
   if(source!=null)for(WorkbenchSlot slot:session.slots)slot.motionPose=source.source(slot);
   CardOrder.promote(session.slots,session.primary,index);
   session.onPromote(outgoing,incoming);
   if(source!=null)layoutCards(true,source,outgoing,null,icon);
   else{
    layoutCards(false);
    handler.post(()->host.focusPrimary("taskbar_switch"));
   }
   refreshStatus();
   return;
  }
  SwitchMotion<WorkbenchSlot> source=SwitchMotion.capture(session.slots,s->{
   CardMotion.Pose pose=s.taskId<0||s.card==null?null:host.currentPose(s);
   if(pose==null)Log.w(TAG,"switch_rejected reason=source_not_ready slot="+s.id+" task="+s.taskId);
   return pose;
  });
  if(source==null){Toast.makeText(host.context(),"请等待应用窗口就绪",Toast.LENGTH_SHORT).show();return;}
  IdentityHashMap<WorkbenchSlot,TopSwapSpring> previous=switchSpace!=null&&switchSpace.same(host.stage().cardSpace())?topSwap:null;
  cancelSwitchPreparation("direct_switch");cancelAnimation(true,true);
  // Claim the whole source frame before a role change can trigger a native fit.
  for(WorkbenchSlot s:session.slots)s.motionPose=source.source(s);
  WorkbenchSlot oldMain=session.slots.get(session.primary);
  CardOrder.promote(session.slots,session.primary,index);
  session.onPromote(oldMain,session.slots.get(session.primary));
  layoutCards(true,source,oldMain,previous,null);
  refreshStatus();Log.i(TAG,"switch primary="+session.primary+" tasks="+taskIds());
 }
 String taskIds(){StringBuilder b=new StringBuilder();for(WorkbenchSlot s:session.slots){if(b.length()>0)b.append(',');b.append(s.taskId);}return b.toString();}
 void refreshStatus(){host.runOnUiThread(()->{if(host.closing()||session.slots.isEmpty())return;boolean ready=true,failed=false;for(WorkbenchSlot s:session.slots){ready&=s.taskId>=0;failed|=s.failed;}host.status().setVisibility(ready&&!failed?View.GONE:View.VISIBLE);host.status().setText(failed?"部分窗口未就绪，可长按卡片替换或移出":ready?session.slots.size()+" 个实时窗口 · 主应用："+session.slots.get(session.primary).label:"正在等待应用窗口…");if(host.status().getVisibility()==View.VISIBLE)host.status().bringToFront();});}
}
