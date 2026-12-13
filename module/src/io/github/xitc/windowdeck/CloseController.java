package io.github.xitc.windowdeck;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.os.Handler;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.util.Log;
import android.view.AttachedSurfaceControl;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.SurfaceControl;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import de.robv.android.xposed.XposedHelpers;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Owns live side-card swipe/menu dismissal, main-card close promotion, and rail reflow on C17. */
final class CloseController {
 private static final String TAG="WindowDeck";
 private static final long WATCHDOG_EXTRA_MS=700;
 private static final int CLOSE_SNAPSHOT_MAX_EDGE=720;

 enum Phase { IDLE,SWIPING,REBOUNDING,SIDE_CLOSING,MAIN_CLOSING,WORKBENCH_EXITING }

 interface Host {
  Context context();
  Resources resources();
  CanvasStage stage();
  Button addCard();
  TextView status();
  WorkbenchBackdrop backdrop();
  Handler contentWorker();
  boolean closing();
  boolean stopped();
  boolean backgrounded();
  boolean initialized();
  boolean layoutPosted();
  boolean resumed();
  void setClosing(boolean value);
  int effectiveMode();
  boolean sideOnRight();
  CardMotion.Pose currentPose(WorkbenchSlot s);
  CardLayout.Result cardGeometry();
  CardLayout.Result cardGeometryFor(List<WorkbenchSlot> slots,int primaryIndex);
  CardMotion.Pose rolePose(WorkbenchSlot s,float[] box,boolean preview);
  float[] roleQuad(int w,int h,float left,float top,boolean preview);
  float[] roleQuad(int w,int h,float left,float top,boolean preview,boolean target);
  boolean rotatePresentation(WorkbenchSlot s);
  int[] presentationSize(WorkbenchSlot s);
  void apply(WorkbenchSlot s,int[] r);
  void poseCard(WorkbenchSlot s,CardMotion.Pose pose,CardMotion.Pose target);
  void resetCardTransform(WorkbenchSlot s);
  void inputRole(WorkbenchSlot s,boolean isPrimary);
  void layoutAddCard(int[] box);
  void raiseMain();
  void scheduleLeashFit(WorkbenchSlot s,int w,int h);
  boolean writeLeashFit(WorkbenchSlot s,SurfaceControl.Transaction t);
  void submitMotionFit(SurfaceControl.Transaction fit);
  Bitmap hangFace(WorkbenchSlot s);
  void dismissPrimaryMenu();
  void detachCaption();
  void stopIme();
  void publishState(int count);
  void preparePostCloseRecovery(WorkbenchSlot excluded,Runnable mutation);
  void removeSlotNow(WorkbenchSlot s);
  void closeWorkbench();
  void completeWorkbenchExit(boolean suppressTransition);
 }

 private final Host host;
 private final WorkbenchSession session;
 private final Handler handler;
 private final CanvasBinding rom;
 private final InteractionArbiter arbiter;
 private Phase phase=Phase.IDLE;
 private int generation,mode,fitFailures;
 private boolean sideRight,closingTaskGone,thresholdCrossed,slideHidden,reflowStarted;
 private boolean settlingFinalFrame,finalFitSubmitted,addWasVisible,oldPlateHidden;
 private float currentShift,targetShift,touchSlop,density;
 private WorkbenchSlot selected,promoted;
 private CardSpace space;
 private CardMotion.Pose selectedBase,promotedFrom,promotedTo;
 private int[] promotedTargetRect,addStartBox,addTargetBox;
 private MainSideMotion.Curve promoteCurve;
 private CloseMotion.RemoveCurve removeCurve;
 private SideSortMoveCurve addMoveCurve;
 private RecoveryCover retiringCover;
 private Bitmap ownedRetiringBitmap;
 private final Map<WorkbenchSlot,CardMotion.Pose> bases=new HashMap<>();
 private final Map<WorkbenchSlot,CardMotion.Pose> reflowStarts=new HashMap<>();
 private final Map<WorkbenchSlot,CardMotion.Pose> targets=new HashMap<>();
 private final Map<WorkbenchSlot,CardMotion.Pose> shown=new HashMap<>();
 private final Map<WorkbenchSlot,SideSortMoveCurve> moveCurves=new HashMap<>();
 private final Map<WorkbenchSlot,Integer> tasks=new HashMap<>();
 private final Map<WorkbenchSlot,Rect> renderBounds=new HashMap<>();
 private ValueAnimator animator;
 private ViewTreeObserver.OnPreDrawListener frame;
 private Runnable watchdog;

 CloseController(Host host,WorkbenchSession session,Handler handler,CanvasBinding rom,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.handler=handler;this.rom=rom;this.arbiter=arbiter;
 }

 boolean active(){
  return phase!=Phase.IDLE;
 }

 WorkbenchSlot selected(){
  return selected;
 }

 WorkbenchSlot promotedPrimary(){
  return phase==Phase.MAIN_CLOSING?promoted:null;
 }

 boolean isClosingSlot(WorkbenchSlot s){
  return s!=null&&selected==s&&(phase==Phase.SIDE_CLOSING||phase==Phase.MAIN_CLOSING||phase==Phase.WORKBENCH_EXITING);
 }

 private boolean environmentReady(boolean taskGone){
  return !active()&&!host.closing()&&!host.stopped()&&!host.backgrounded()&&host.initialized()&&!host.layoutPosted()
    &&!arbiter.anyActive(InteractionArbiter.CLOSE_ENV_BLOCKERS)
    &&(taskGone||!arbiter.isActive(InteractionArbiter.Kind.MODAL))
    &&host.stage()!=null&&host.stage().isAttachedToWindow()&&host.stage().isHardwareAccelerated();
 }

 private boolean captureParticipants(WorkbenchSlot s,boolean requireSelectedPose){
  if(session.slots.size()<=1)return false;
  int idx=session.slots.indexOf(s);
  if(idx<0||idx==session.primary)return false;
  WorkbenchSlot main=session.slots.get(session.primary);
  if(main==null||main.released||main.taskId<0||main.card==null||main.surface==null)return false;
  bases.clear();reflowStarts.clear();targets.clear();shown.clear();moveCurves.clear();tasks.clear();renderBounds.clear();
  selectedBase=null;
  Set<Integer> seenTasks=new HashSet<>();
  for(WorkbenchSlot slot:session.slots){
   if(slot==s){
    if(requireSelectedPose){
     if(slot.released||!slot.embedded||slot.taskId<0||slot.card==null||slot.surface==null||!seenTasks.add(slot.taskId))return false;
     CardMotion.Pose pose=host.currentPose(slot);
     if(pose==null)return false;
     selectedBase=pose;bases.put(slot,pose);shown.put(slot,pose);
     tasks.put(slot,slot.taskId);renderBounds.put(slot,new Rect(slot.renderBounds));
    }
    continue;
   }
   if(slot.released||!slot.embedded||slot.taskId<0||slot.card==null||slot.surface==null||!seenTasks.add(slot.taskId))return false;
   tasks.put(slot,slot.taskId);renderBounds.put(slot,new Rect(slot.renderBounds));
   if(slot==main)continue;
   CardMotion.Pose pose=host.currentPose(slot);
   if(pose==null)return false;
   bases.put(slot,pose);shown.put(slot,pose);
  }
  return true;
 }

 boolean beginSwipe(WorkbenchSlot s){
  arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"close");
  if(s==null||s.pinned||!environmentReady(false))return false;
  if(!captureParticipants(s,true)){
   resetMaps();return false;
  }
  selected=s;phase=Phase.SWIPING;generation++;
  closingTaskGone=false;thresholdCrossed=false;slideHidden=false;reflowStarted=false;
  settlingFinalFrame=false;finalFitSubmitted=false;fitFailures=0;currentShift=0f;targetShift=0f;
  mode=host.effectiveMode();sideRight=host.sideOnRight();space=host.stage().cardSpace();
  density=host.resources().getDisplayMetrics().density;
  touchSlop=ViewConfiguration.get(host.context()).getScaledTouchSlop();
  for(WorkbenchSlot slot:bases.keySet())slot.motionPose=shown.get(slot);
  for(WorkbenchSlot slot:session.slots)if(slot!=s&&slot.card!=null)slot.card.gesturesEnabled=false;
  if(host.addCard()!=null)host.addCard().setEnabled(false);
  setStageOverflowClip(false);
  installFrameListener();
  Log.i(TAG,"side_swipe_begin slot="+s.id+" task="+s.taskId+" mode="+mode+" sideRight="+sideRight+" generation="+generation);
  return true;
 }

 void moveSwipe(WorkbenchSlot s,float dx,float dy){
  if(phase!=Phase.SWIPING||selected!=s)return;
  if(!valid()){abort("invalid_swipe_move");return;}
  currentShift=CloseMotion.dragShiftPx(mode,sideRight,space.portrait,density,dx,dy);
  float outward=CloseMotion.outwardDistance(mode,sideRight,dx,dy);
  float extent=mode==PaneLayout.TOP_BOTTOM?selectedBase.box[3]:selectedBase.box[2];
  float threshold=CloseMotion.removeDistanceThresholdPx(extent,density);
  if(outward>=threshold){
   if(!thresholdCrossed){
    thresholdCrossed=true;
    if(s.card!=null)s.card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
   }
  }else if(outward<threshold*.85f){
   thresholdCrossed=false;
  }
  applySelectedShift(currentShift);
  host.stage().invalidate();
 }

 void releaseSwipe(WorkbenchSlot s,float vx,float vy){
  if(phase!=Phase.SWIPING||selected!=s)return;
  if(!valid()){abort("invalid_swipe_release");return;}
  int sign=CloseMotion.outwardSign(mode,sideRight);
  float axisVel=CloseMotion.axisValue(mode,vx,vy);
  float outward=currentShift*sign;
  float outwardVel=axisVel*sign;
  float extent=mode==PaneLayout.TOP_BOTTOM?selectedBase.box[3]:selectedBase.box[2];
  boolean commit=CloseMotion.shouldCommitSwipe(outward,outwardVel,extent,density,touchSlop);
  Log.i(TAG,"side_swipe_release slot="+s.id+" commit="+commit+" outward="+outward+" vel="+outwardVel+" generation="+generation);
  if(commit){
   if(s.card!=null)s.card.gesturesEnabled=false;
   float clampedOutwardVel=CloseMotion.clampedDismissVelocity(outwardVel,density);
   startCommittedSideClose(true,clampedOutwardVel*sign);
  }else{
   startRebound(axisVel);
  }
 }

 void cancelSwipe(WorkbenchSlot s){
  if(phase!=Phase.SWIPING||selected!=s)return;
  if(!valid()){abort("swipe_cancelled_invalid");return;}
  startRebound(0f);
 }

 boolean closeSide(WorkbenchSlot s,boolean taskGone){
  arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"close");
  if(s==null||(!taskGone&&s.pinned)||!environmentReady(taskGone))return false;
  if(!captureParticipants(s,!taskGone)){
   resetMaps();return false;
  }
  selected=s;phase=Phase.SIDE_CLOSING;generation++;
  closingTaskGone=taskGone;thresholdCrossed=false;slideHidden=taskGone;reflowStarted=false;
  settlingFinalFrame=false;finalFitSubmitted=false;fitFailures=0;currentShift=0f;
  mode=host.effectiveMode();sideRight=host.sideOnRight();space=host.stage().cardSpace();
  density=host.resources().getDisplayMetrics().density;
  touchSlop=ViewConfiguration.get(host.context()).getScaledTouchSlop();
  for(WorkbenchSlot slot:bases.keySet())slot.motionPose=shown.get(slot);
  for(WorkbenchSlot slot:session.slots)if(slot.card!=null)slot.card.gesturesEnabled=false;
  if(host.addCard()!=null)host.addCard().setEnabled(false);
  setStageOverflowClip(false);
  if(taskGone&&s.card!=null){
   s.card.setVisibility(View.INVISIBLE);
   host.stage().surfaceAperture(s.card,null);
  }
  installFrameListener();
  startCommittedSideClose(false,0f);
  return true;
 }

 private boolean captureMainParticipants(WorkbenchSlot oldMain,WorkbenchSlot nextMain,boolean requireOldMainPose){
  if(session.slots.size()<=1||nextMain==null||nextMain==oldMain)return false;
  int idx=session.slots.indexOf(oldMain);
  if(idx<0||idx!=session.primary||!session.slots.contains(nextMain))return false;
  bases.clear();reflowStarts.clear();targets.clear();shown.clear();moveCurves.clear();tasks.clear();renderBounds.clear();
  selectedBase=null;promotedFrom=null;promotedTo=null;promotedTargetRect=null;
  Set<Integer> seenTasks=new HashSet<>();
  for(WorkbenchSlot slot:session.slots){
   if(slot==oldMain){
    if(requireOldMainPose){
     if(slot.released||!slot.embedded||slot.taskId<0||slot.card==null||slot.surface==null)return false;
     CardMotion.Pose pose=host.currentPose(slot);
     if(pose==null)return false;
     selectedBase=pose;
    }
    continue;
   }
   if(slot.released||!slot.embedded||slot.taskId<0||slot.card==null||slot.surface==null||!seenTasks.add(slot.taskId))return false;
   CardMotion.Pose pose=host.currentPose(slot);
   if(pose==null)return false;
   tasks.put(slot,slot.taskId);renderBounds.put(slot,new Rect(slot.renderBounds));
   bases.put(slot,pose);shown.put(slot,pose);
   if(slot==nextMain)promotedFrom=pose;
  }
  return promotedFrom!=null;
 }

 boolean closeMain(WorkbenchSlot oldMain,boolean taskGone){
  arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"close");
  host.dismissPrimaryMenu();
  if(oldMain==null||(!taskGone&&oldMain.pinned)||!environmentReady(taskGone))return false;
  if(session.slots.size()<=1||session.slots.indexOf(oldMain)!=session.primary)return false;
  WorkbenchSlot nextMain=session.selectMainSuccessorSlot(session.primary);
  if(!captureMainParticipants(oldMain,nextMain,!taskGone)){
   resetMaps();return false;
  }
  selected=oldMain;promoted=nextMain;phase=Phase.MAIN_CLOSING;generation++;
  closingTaskGone=taskGone;thresholdCrossed=false;slideHidden=true;reflowStarted=false;
  settlingFinalFrame=false;finalFitSubmitted=false;oldPlateHidden=false;fitFailures=0;
  currentShift=0f;targetShift=0f;
  mode=host.effectiveMode();sideRight=host.sideOnRight();space=host.stage().cardSpace();
  density=host.resources().getDisplayMetrics().density;
  touchSlop=ViewConfiguration.get(host.context()).getScaledTouchSlop();
  host.detachCaption();
  prepareMainCloseTargets();
  if(promotedTo==null||promotedTargetRect==null){
   phase=Phase.IDLE;
   arbiter.releasePose(InteractionArbiter.Kind.CLOSE);selected=null;promoted=null;resetMaps();return false;
  }
  if(!taskGone&&selectedBase!=null)prepareMainRetiringCover(oldMain,selectedBase,generation);
  for(WorkbenchSlot slot:bases.keySet())slot.motionPose=shown.get(slot);
  for(WorkbenchSlot slot:session.slots)if(slot.card!=null)slot.card.gesturesEnabled=false;
  if(host.addCard()!=null)host.addCard().setEnabled(false);
  if(oldMain.card!=null){
   oldMain.card.setVisibility(View.INVISIBLE);
   host.stage().surfaceAperture(oldMain.card,null);
  }
  host.inputRole(promoted,true);
  if(promoted.icon!=null)promoted.icon.setVisibility(View.GONE);
  if(promoted.pin!=null)promoted.pin.setVisibility(View.GONE);
  host.apply(promoted,promotedTargetRect);
  host.poseCard(promoted,promotedFrom,promotedTo);
  host.stage().mainCard=promoted.card;
  promoted.card.bringToFront();
  if(host.status()!=null)host.status().bringToFront();
  installFrameListener();
  startMainClose();
  return true;
 }

 private void prepareMainRetiringCover(WorkbenchSlot oldMain,CardMotion.Pose oldPose,int token){
  clearRetiringCover();
  if(oldMain.renderBounds.isEmpty()||oldMain.surface==null)return;
  Bitmap snap=host.hangFace(oldMain);
  if(snap!=null&&!snap.isRecycled()){
   mountRetiringCover(oldMain,oldPose,snap,false,CloseMotion.removeScale(0f),1f);
   return;
  }
  if(rom.taskLeash==null)return;
  final int w=oldMain.renderBounds.width(),h=oldMain.renderBounds.height();
  final SurfaceControl copy;
  try{
   Object leash=rom.taskLeash.get(oldMain.surface);
   if(!(leash instanceof SurfaceControl)||!((SurfaceControl)leash).isValid())return;
   copy=(SurfaceControl)XposedHelpers.newInstance(SurfaceControl.class,leash,"WindowDeckCloseSnapshot");
  }catch(Throwable e){
   Log.w(TAG,"main_close_snapshot_copy_unavailable slot="+oldMain.id,e);
   return;
  }
  if(!host.contentWorker().post(()->{
   Bitmap captured=null;
   try{captured=LiveTaskContent.captureFrame(copy,w,h,CLOSE_SNAPSHOT_MAX_EDGE);}
   catch(Throwable e){Log.w(TAG,"main_close_snapshot_worker_failed slot="+oldMain.id,e);}
   finally{copy.release();}
   final Bitmap result=captured;
   if(result==null)return;
   if(!handler.post(()->{
    if(token!=generation||phase!=Phase.MAIN_CLOSING||retiringCover!=null||animator==null){
     result.recycle();return;
    }
    float elapsed=animator.getAnimatedFraction()*CloseMotion.MAIN_PROMOTE_MS;
    if(elapsed>=CloseMotion.REMOVE_MS){result.recycle();return;}
    float frac=Math.max(0f,Math.min(1f,elapsed/(float)CloseMotion.REMOVE_MS));
    float eased=new CloseMotion.RemoveCurve().sample(frac);
    mountRetiringCover(oldMain,oldPose,result,true,CloseMotion.removeScale(eased),CloseMotion.removeAlpha(eased));
   }))result.recycle();
  }))copy.release();
 }

 private void mountRetiringCover(WorkbenchSlot oldMain,CardMotion.Pose oldPose,Bitmap bitmap,boolean owned,float scale,float alpha){
  int[] box=new int[]{
    Math.round(oldPose.box[0]),Math.round(oldPose.box[1]),
    Math.max(1,Math.round(oldPose.box[2])),Math.max(1,Math.round(oldPose.box[3]))};
  RecoveryCover cover=new RecoveryCover(host.context());
  cover.setBitmap(bitmap);
  if(owned)ownedRetiringBitmap=bitmap;
  boolean rotated=host.rotatePresentation(oldMain);
  int presentedW=rotated?host.presentationSize(oldMain)[0]:oldMain.renderBounds.width();
  cover.fit(CardMotion.sourceQuad(oldPose,presentedW,rotated),
    CardMotion.localQuad(oldPose,box[2],box[3]),
    oldMain.renderBounds.width(),oldMain.renderBounds.height(),
    CardMotion.sourceRadius(oldPose));
  FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(box[2],box[3],Gravity.TOP|Gravity.LEFT);
  lp.leftMargin=box[0];lp.topMargin=box[1];
  cover.setPivotX(box[2]*.5f);cover.setPivotY(box[3]*.5f);
  cover.setScaleX(scale);cover.setScaleY(scale);
  cover.setAlpha(alpha);
  host.stage().addView(cover,0,lp);
  retiringCover=cover;
 }

 private void clearRetiringCover(){
  if(retiringCover!=null){
   retiringCover.setRenderEffect(null);
   if(host.stage()!=null)host.stage().removeView(retiringCover);
   retiringCover.setBitmap(null);
   retiringCover=null;
  }
  if(ownedRetiringBitmap!=null){
   if(!ownedRetiringBitmap.isRecycled())ownedRetiringBitmap.recycle();
   ownedRetiringBitmap=null;
  }
 }

 private void prepareMainCloseTargets(){
  List<WorkbenchSlot> remaining=new ArrayList<>(session.slots.size()-1);
  for(WorkbenchSlot slot:session.slots)if(slot!=selected)remaining.add(slot);
  int nextPrimary=remaining.indexOf(promoted);
  if(nextPrimary<0)return;
  CardLayout.Result nextGeometry=host.cardGeometryFor(remaining,nextPrimary);
  for(int i=0;i<remaining.size();i++){
   WorkbenchSlot slot=remaining.get(i);
   int[] r=nextGeometry.cards[i];
   if(i==nextPrimary){
    promotedTargetRect=r;
    promotedTo=host.rolePose(slot,new float[]{r[0],r[1],r[2],r[3]},false);
   }else{
    targets.put(slot,host.rolePose(slot,new float[]{r[0],r[1],r[2],r[3]},true));
   }
  }
  captureAddCardTargets(nextGeometry.add);
 }

 private void startMainClose(){
  cancelAnimator();
  phase=Phase.MAIN_CLOSING;
  final int token=generation;
  promoteCurve=new MainSideMotion.Curve();
  removeCurve=new CloseMotion.RemoveCurve();
  beginReflow();
  final long totalMs=CloseMotion.MAIN_PROMOTE_MS;
  animator=ValueAnimator.ofFloat(0f,1f);
  animator.setDuration(totalMs);
  animator.setInterpolator(t->t);
  final ValueAnimator run=animator;
  run.addUpdateListener(a->{
   if(animator!=run||token!=generation||phase!=Phase.MAIN_CLOSING)return;
   if(!valid()){abort("invalid_main_close");return;}
   float elapsed=a.getAnimatedFraction()*totalMs;
   if(retiringCover!=null){
    if(elapsed>=CloseMotion.REMOVE_MS){
     clearRetiringCover();
    }else{
     float removeFrac=Math.max(0f,Math.min(1f,elapsed/(float)CloseMotion.REMOVE_MS));
     float removeEased=removeCurve.sample(removeFrac);
     float scale=CloseMotion.removeScale(removeEased);
     retiringCover.setScaleX(scale);retiringCover.setScaleY(scale);
     retiringCover.setAlpha(CloseMotion.removeAlpha(removeEased));
    }
   }
   float promFrac=Math.max(0f,Math.min(1f,elapsed/(float)CloseMotion.MAIN_PROMOTE_MS));
   float promEased=promFrac>=1f?1f:promoteCurve.sample(promFrac);
   CardMotion.Pose promPose=promFrac>=1f?promotedTo:MainSideMotion.between(promotedFrom,promotedTo,promEased,space.x,space.y);
   promoted.motionPose=promPose;
   host.poseCard(promoted,promPose,promotedTo);
   shown.put(promoted,promPose);
   float reflowFrac=Math.max(0f,Math.min(1f,elapsed/(float)CloseMotion.RAIL_REFLOW_MS));
   stepReflow(reflowFrac);
   host.stage().invalidate();
  });
  run.addListener(new AnimatorListenerAdapter(){
   @Override public void onAnimationEnd(Animator a){
    if(animator!=run||token!=generation||phase!=Phase.MAIN_CLOSING)return;
    animator=null;
    if(!valid()){abort("invalid_main_close_end");return;}
    clearRetiringCover();
    promoted.motionPose=promotedTo;
    host.poseCard(promoted,promotedTo,promotedTo);
    shown.put(promoted,promotedTo);
    stepReflow(1f);
    settlingFinalFrame=true;
    host.stage().invalidate();
   }
  });
  Log.i(TAG,"main_close_start old="+selected.id+" old_task="+selected.taskId+" promoted="+promoted.id
    +" promoted_task="+promoted.taskId+" pinned="+promoted.pinned+" taskGone="+closingTaskGone
    +" cover="+(retiringCover!=null)+" total_ms="+totalMs+" generation="+generation);
  scheduleWatchdog(token,totalMs+WATCHDOG_EXTRA_MS);
  run.start();
 }

 boolean exitLastWindow(WorkbenchSlot lastMain,boolean taskGone){
  arbiter.abort(InteractionArbiter.Kind.SIDE_SORT_MENU,"close");
  host.dismissPrimaryMenu();
  if(lastMain==null||(!taskGone&&lastMain.pinned)||!host.resumed()||!environmentReady(taskGone))return false;
  if(session.slots.size()!=1||session.slots.get(0)!=lastMain)return false;
  CardMotion.Pose oldPose=null;
  if(!taskGone){
   if(lastMain.released||!lastMain.embedded||lastMain.taskId<0||lastMain.card==null
     ||lastMain.surface==null||lastMain.renderBounds.isEmpty())return false;
   oldPose=host.currentPose(lastMain);
   if(oldPose==null)return false;
  }
  Bitmap snap=taskGone?null:host.hangFace(lastMain);
  resetMaps();
  mode=host.effectiveMode();sideRight=host.sideOnRight();space=host.stage().cardSpace();
  density=host.resources().getDisplayMetrics().density;
  touchSlop=ViewConfiguration.get(host.context()).getScaledTouchSlop();
  captureAddCardTargets(null);
  if(addWasVisible&&addStartBox!=null){
   targetShift=CloseMotion.offscreenShiftPx(
     new float[]{addStartBox[0],addStartBox[1],addStartBox[2],addStartBox[3]},
     mode,sideRight,space.x,space.y,host.stage().getWidth(),host.stage().getHeight(),
     space.width,space.height,Ui.dp(host.context(),14));
  }else{
   targetShift=0f;
  }
  selected=lastMain;promoted=null;selectedBase=oldPose;
  phase=Phase.WORKBENCH_EXITING;generation++;
  closingTaskGone=taskGone;thresholdCrossed=false;slideHidden=true;reflowStarted=false;
  settlingFinalFrame=false;finalFitSubmitted=false;oldPlateHidden=false;fitFailures=0;currentShift=0f;
  arbiter.abort(InteractionArbiter.Kind.HANG,"close_workbench");
  host.detachCaption();
  arbiter.abort(InteractionArbiter.Kind.ENTRANCE_COVER,"close_workbench");
  host.stopIme();
  host.setClosing(true);
  host.publishState(0);
  if(host.status()!=null)host.status().setVisibility(View.GONE);
  if(host.addCard()!=null)host.addCard().setEnabled(false);
  if(lastMain.card!=null){
   lastMain.card.gesturesEnabled=false;
   lastMain.card.setVisibility(View.INVISIBLE);
   host.stage().surfaceAperture(lastMain.card,null);
  }
  if(lastMain.surface instanceof SurfaceView){
   SurfaceControl plate=((SurfaceView)lastMain.surface).getSurfaceControl();
   if(plate!=null&&plate.isValid()){
    try(SurfaceControl.Transaction hide=new SurfaceControl.Transaction()){
     hide.setVisibility(plate,false);
     AttachedSurfaceControl root=host.stage().getRootSurfaceControl();
     if(root==null||!root.applyTransactionOnDraw(hide))hide.apply();
     oldPlateHidden=true;
    }catch(Throwable ignored){}
   }
  }
  boolean backdropAnimated=host.backdrop()!=null&&host.backdrop().beginExitTransition();
  setStageOverflowClip(false);
  if(!taskGone&&oldPose!=null){
   mountRetiringCover(lastMain,oldPose,snap,false,CloseMotion.removeScale(0f),1f);
   if(retiringCover!=null)retiringCover.setFallbackColor(Ui.CARD);
  }
  startWorkbenchExit(backdropAnimated);
  return true;
 }

 private void startWorkbenchExit(boolean backdropAnimated){
  cancelAnimator();
  phase=Phase.WORKBENCH_EXITING;
  final int token=generation;
  removeCurve=new CloseMotion.RemoveCurve();
  promoteCurve=new MainSideMotion.Curve();
  animator=ValueAnimator.ofFloat(0f,1f);
  animator.setDuration(CloseMotion.REMOVE_MS);
  animator.setInterpolator(t->t);
  final ValueAnimator run=animator;
  run.addUpdateListener(a->{
   if(animator!=run||token!=generation||phase!=Phase.WORKBENCH_EXITING)return;
   stepWorkbenchExit(a.getAnimatedFraction());
   host.stage().invalidate();
  });
  run.addListener(new AnimatorListenerAdapter(){
   @Override public void onAnimationEnd(Animator a){
    if(animator!=run||token!=generation||phase!=Phase.WORKBENCH_EXITING)return;
    animator=null;
    stepWorkbenchExit(1f);
    if(host.stage()!=null&&host.stage().isAttachedToWindow()&&host.stage().getViewTreeObserver().isAlive()){
     host.stage().getViewTreeObserver().registerFrameCommitCallback(()->handler.post(()->{
      if(token==generation&&phase==Phase.WORKBENCH_EXITING)finishWorkbenchExit(token);
     }));
     host.stage().invalidate();
    }else{
     finishWorkbenchExit(token);
    }
   }
  });
  Log.i(TAG,"workbench_exit_anim_start slot="+(selected==null?-1:selected.id)
    +" task="+(selected==null?-1:selected.taskId)+" taskGone="+closingTaskGone
    +" cover="+(retiringCover!=null)+" backdrop="+backdropAnimated
    +" add_slide="+addWasVisible+" duration_ms="+CloseMotion.REMOVE_MS+" generation="+generation);
  scheduleWatchdog(token,CloseMotion.EXIT_WATCHDOG_MS);
  run.start();
 }

 private void stepWorkbenchExit(float fraction){
  float f=Math.max(0f,Math.min(1f,fraction));
  float elapsed=f*CloseMotion.REMOVE_MS;
  float eased=f>=1f?1f:removeCurve.sample(f);
  if(retiringCover!=null){
   float scale=CloseMotion.removeScale(eased);
   retiringCover.setScaleX(scale);retiringCover.setScaleY(scale);
   retiringCover.setAlpha(CloseMotion.removeAlpha(eased));
   float blur=CloseMotion.exitCardBlur(eased);
   retiringCover.setRenderEffect(blur>=.5f&&f<1f
     ?RenderEffect.createBlurEffect(blur,blur,Shader.TileMode.DECAL)
     :null);
  }
  if(host.backdrop()!=null)host.backdrop().stepExitTransition(eased);
  if(addWasVisible&&addStartBox!=null&&host.addCard()!=null){
   if(f>=1f){
    host.addCard().setVisibility(View.INVISIBLE);
   }else{
    float containerFrac=Math.max(0f,Math.min(1f,elapsed/(float)CloseMotion.MAIN_PROMOTE_MS));
    float addShift=targetShift*CloseMotion.containerExitProgress(containerFrac);
    float curX=addStartBox[0]+(mode==PaneLayout.TOP_BOTTOM?0f:addShift);
    float curY=addStartBox[1]+(mode==PaneLayout.TOP_BOTTOM?addShift:0f);
    host.addCard().setTranslationX(curX-host.addCard().getLeft());
    host.addCard().setTranslationY(curY-host.addCard().getTop());
    host.stage().setAddProjection(host.addCard(),addStartBox[2],addStartBox[3],
      host.roleQuad(addStartBox[2],addStartBox[3],curX,curY,true,true));
   }
  }
 }

 private void finishWorkbenchExit(int token){
  if(token!=generation||phase!=Phase.WORKBENCH_EXITING)return;
  Log.i(TAG,"workbench_exit_anim_done generation="+generation);
  cleanup(false);
  host.completeWorkbenchExit(true);
 }

 private void startRebound(float startAxisVelocity){
  cancelAnimator();
  if(selected!=null&&selected.card!=null)selected.card.gesturesEnabled=false;
  phase=Phase.REBOUNDING;
  final int token=generation;
  if(Math.abs(currentShift)<.75f&&Math.abs(startAxisVelocity)<46.875f){
   applySelectedShift(0f);
   settlingFinalFrame=true;
   scheduleWatchdog(token,400);
   host.stage().invalidate();
   return;
  }
  final CloseMotion.DampedSpring spring=new CloseMotion.DampedSpring(
    CloseMotion.REBOUND_STIFFNESS,CloseMotion.REBOUND_DAMPING,currentShift,0f,startAxisVelocity);
  final long durationMs=spring.settleMillis(750);
  animator=ValueAnimator.ofFloat(0f,1f);
  animator.setDuration(durationMs);
  animator.setInterpolator(t->t);
  final ValueAnimator run=animator;
  run.addUpdateListener(a->{
   if(animator!=run||token!=generation||phase!=Phase.REBOUNDING)return;
   if(!valid()){abort("invalid_rebound");return;}
   float frac=a.getAnimatedFraction();
   currentShift=frac>=1f?0f:spring.value(frac*durationMs/1000.0);
   applySelectedShift(currentShift);
   host.stage().invalidate();
  });
  run.addListener(new AnimatorListenerAdapter(){
   @Override public void onAnimationEnd(Animator a){
    if(animator!=run||token!=generation||phase!=Phase.REBOUNDING)return;
    animator=null;currentShift=0f;applySelectedShift(0f);
    settlingFinalFrame=true;host.stage().invalidate();
   }
  });
  scheduleWatchdog(token,durationMs+WATCHDOG_EXTRA_MS);
  run.start();
 }

 private void startCommittedSideClose(boolean fromSwipe,float startAxisVelocity){
  cancelAnimator();
  phase=Phase.SIDE_CLOSING;
  final int token=generation;
  prepareReflowTargets();
  final long reflowDelayMs=closingTaskGone||fromSwipe?0L:CloseMotion.MENU_REFLOW_DELAY_MS;
  final CloseMotion.DampedSpring slideSpring;
  final long slideDurationMs;
  if(closingTaskGone){
   slideSpring=null;
   slideDurationMs=0L;
  }else{
   targetShift=CloseMotion.offscreenShiftPx(selectedBase.box,mode,sideRight,
     space.x,space.y,host.stage().getWidth(),host.stage().getHeight(),space.width,space.height,Ui.dp(host.context(),6));
   if(fromSwipe){
    slideSpring=new CloseMotion.DampedSpring(
      CloseMotion.DISMISS_STIFFNESS,CloseMotion.DISMISS_DAMPING,currentShift,targetShift,startAxisVelocity);
    slideDurationMs=slideSpring.settleMillis(850);
   }else{
    slideSpring=null;
    slideDurationMs=CloseMotion.MENU_SLIDE_MS;
   }
  }
  final long totalMs=Math.max(1L,Math.max(slideDurationMs,reflowDelayMs+CloseMotion.RAIL_REFLOW_MS));
  if(reflowDelayMs==0L)beginReflow();
  animator=ValueAnimator.ofFloat(0f,1f);
  animator.setDuration(totalMs);
  animator.setInterpolator(t->t);
  final ValueAnimator run=animator;
  run.addUpdateListener(a->{
   if(animator!=run||token!=generation||phase!=Phase.SIDE_CLOSING)return;
   if(!valid()){abort("invalid_side_close");return;}
   float elapsed=a.getAnimatedFraction()*totalMs;
   if(!closingTaskGone&&!slideHidden){
    if(elapsed>=slideDurationMs||slideDurationMs<=0L){
     currentShift=targetShift;
     applySelectedShift(currentShift);
     hideClosedSideCard();
    }else if(slideSpring!=null){
     currentShift=slideSpring.value(elapsed/1000.0);
     applySelectedShift(currentShift);
    }else{
     float slideFrac=Math.max(0f,Math.min(1f,elapsed/(float)slideDurationMs));
     currentShift=targetShift*CloseMotion.menuSlideProgress(slideFrac);
     applySelectedShift(currentShift);
    }
   }
   if(elapsed>=reflowDelayMs){
    if(!reflowStarted)beginReflow();
    float reflowFrac=Math.max(0f,Math.min(1f,(elapsed-reflowDelayMs)/(float)CloseMotion.RAIL_REFLOW_MS));
    stepReflow(reflowFrac);
   }
   host.stage().invalidate();
  });
  run.addListener(new AnimatorListenerAdapter(){
   @Override public void onAnimationEnd(Animator a){
    if(animator!=run||token!=generation||phase!=Phase.SIDE_CLOSING)return;
    animator=null;
    if(!valid()){abort("invalid_side_close_end");return;}
    if(!closingTaskGone&&!slideHidden){
     currentShift=targetShift;applySelectedShift(currentShift);hideClosedSideCard();
    }
    if(!reflowStarted)beginReflow();
    stepReflow(1f);
    if(bases.isEmpty()||(bases.size()==1&&bases.containsKey(selected))){
     // No remaining side cards need a final leash fit barrier before removal.
     finishSideClose(token);
     return;
    }
    settlingFinalFrame=true;
    host.stage().invalidate();
   }
  });
  Log.i(TAG,"side_close_start slot="+selected.id+" task="+selected.taskId+" fromSwipe="+fromSwipe
    +" taskGone="+closingTaskGone+" slide_ms="+slideDurationMs+" reflow_delay_ms="+reflowDelayMs
    +" total_ms="+totalMs+" generation="+generation);
  scheduleWatchdog(token,totalMs+WATCHDOG_EXTRA_MS);
  run.start();
 }

 private void prepareReflowTargets(){
  List<WorkbenchSlot> remaining=new ArrayList<>(session.slots.size()-1);
  WorkbenchSlot main=session.slots.get(session.primary);
  for(WorkbenchSlot slot:session.slots)if(slot!=selected)remaining.add(slot);
  int nextPrimary=Math.max(0,remaining.indexOf(main));
  CardLayout.Result nextGeometry=host.cardGeometryFor(remaining,nextPrimary);
  for(int i=0;i<remaining.size();i++){
   if(i==nextPrimary)continue;
   WorkbenchSlot slot=remaining.get(i);
   int[] r=nextGeometry.cards[i];
   targets.put(slot,host.rolePose(slot,new float[]{r[0],r[1],r[2],r[3]},true));
  }
  captureAddCardTargets(nextGeometry.add);
 }

 private void captureAddCardTargets(int[] nextAdd){
  addTargetBox=nextAdd;
  Button add=host.addCard();
  addWasVisible=add!=null&&add.getVisibility()==View.VISIBLE&&add.getWidth()>0&&add.getHeight()>0;
  if(addWasVisible){
   addStartBox=new int[]{
     Math.round(add.getLeft()+add.getTranslationX()),
     Math.round(add.getTop()+add.getTranslationY()),
     add.getWidth(),add.getHeight()};
  }else{
   addStartBox=null;
  }
 }

 private void beginReflow(){
  reflowStarted=true;
  for(WorkbenchSlot slot:targets.keySet()){
   CardMotion.Pose current=shown.get(slot);
   reflowStarts.put(slot,current!=null?current:bases.get(slot));
   moveCurves.put(slot,new SideSortMoveCurve());
  }
  addMoveCurve=new SideSortMoveCurve();
  Button add=host.addCard();
  if(add!=null&&addTargetBox!=null&&!addWasVisible){
   add.setTranslationX(0f);add.setTranslationY(0f);add.setAlpha(0f);add.setEnabled(false);
   host.layoutAddCard(addTargetBox);
   add.setAlpha(0f);add.setEnabled(false);
  }
 }

 private void stepReflow(float fraction){
  float f=Math.max(0f,Math.min(1f,fraction));
  for(WorkbenchSlot slot:targets.keySet()){
   CardMotion.Pose from=reflowStarts.get(slot),to=targets.get(slot),base=bases.get(slot);
   if(from==null||to==null||base==null)continue;
   float eased=f>=1f?1f:moveCurves.get(slot).sample(f);
   CardMotion.Pose interpolated=f>=1f?to:dynamicSidePose(CardMotion.between(from,to,eased));
   slot.motionPose=interpolated;
   host.poseCard(slot,interpolated,base);
   shown.put(slot,interpolated);
  }
  Button add=host.addCard();
  if(add!=null&&addTargetBox!=null){
   if(addWasVisible&&addStartBox!=null){
    float eased=f>=1f?1f:addMoveCurve.sample(f);
    float curX=addStartBox[0]+(addTargetBox[0]-addStartBox[0])*eased;
    float curY=addStartBox[1]+(addTargetBox[1]-addStartBox[1])*eased;
    add.setTranslationX(curX-add.getLeft());
    add.setTranslationY(curY-add.getTop());
    host.stage().setAddProjection(add,addTargetBox[2],addTargetBox[3],
      host.roleQuad(addTargetBox[2],addTargetBox[3],curX,curY,true,true));
   }else{
    add.setAlpha(f);
   }
  }
 }

 private void applySelectedShift(float shift){
  if(selected==null||selectedBase==null||selected.card==null)return;
  float[] box=selectedBase.box.clone();
  if(mode==PaneLayout.TOP_BOTTOM)box[1]+=shift;
  else box[0]+=shift;
  CardMotion.Pose shifted=dynamicSidePose(new CardMotion.Pose(box,selectedBase.quad,selectedBase.crop,selectedBase.radius));
  selected.motionPose=shifted;
  host.poseCard(selected,shifted,selectedBase);
  shown.put(selected,shifted);
 }

 private CardMotion.Pose dynamicSidePose(CardMotion.Pose pose){
  float[] b=pose.box;
  return CardMotion.at(b,host.roleQuad(Math.round(b[2]),Math.round(b[3]),b[0],b[1],true),pose.crop,pose.radius);
 }

 private void hideClosedSideCard(){
  slideHidden=true;
  if(selected!=null&&selected.card!=null){
   selected.card.setVisibility(View.INVISIBLE);
   host.stage().surfaceAperture(selected.card,null);
  }
 }

 private void installFrameListener(){
  removeFrameListener();
  frame=()->{drawFrame();return true;};
  host.stage().getViewTreeObserver().addOnPreDrawListener(frame);
 }

 private void removeFrameListener(){
  if(frame!=null&&host.stage()!=null&&host.stage().getViewTreeObserver().isAlive()){
   host.stage().getViewTreeObserver().removeOnPreDrawListener(frame);
  }
  frame=null;
 }

 private boolean valid(){
  if(!active()||host.closing()||host.stopped()||host.backgrounded()||selected==null)return false;
  if(mode!=host.effectiveMode()||sideRight!=host.sideOnRight()||space==null||!space.same(host.stage().cardSpace()))return false;
  if(host.layoutPosted()||arbiter.anyActive(InteractionArbiter.MOTION_INVALIDATORS))return false;
  if(!session.slots.contains(selected))return false;
  if(phase==Phase.MAIN_CLOSING){
   if(session.slots.indexOf(selected)!=session.primary||promoted==null||promoted==selected||!session.slots.contains(promoted))return false;
  }else if(session.slots.indexOf(selected)==session.primary){
   return false;
  }
  for(Map.Entry<WorkbenchSlot,Integer> entry:tasks.entrySet()){
   WorkbenchSlot slot=entry.getKey();
   if(slot==selected&&(closingTaskGone||phase==Phase.MAIN_CLOSING))continue;
   if(!session.slots.contains(slot)||slot.released||!slot.embedded||slot.taskId!=entry.getValue())return false;
   Rect expected=renderBounds.get(slot);
   if(expected!=null&&!expected.equals(slot.renderBounds))return false;
  }
  return true;
 }

 private void drawFrame(){
  if(!active())return;
  if(!valid()){abort("invalid_close_frame");return;}
  final int token=generation;
  try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){
   boolean ready=true;
   boolean anyWritten=false;
   if(phase==Phase.MAIN_CLOSING&&!oldPlateHidden&&selected!=null&&selected.surface instanceof SurfaceView){
    SurfaceControl oldPlate=((SurfaceView)selected.surface).getSurfaceControl();
    if(oldPlate!=null&&oldPlate.isValid()){
     fit.setVisibility(oldPlate,false);
     oldPlateHidden=true;
     anyWritten=true;
    }
   }
   for(WorkbenchSlot slot:bases.keySet()){
    if(slot==selected&&(closingTaskGone||slideHidden||phase==Phase.MAIN_CLOSING))continue;
    ready&=host.writeLeashFit(slot,fit);
    anyWritten=true;
   }
   if(!ready){
    if(++fitFailures>=8)abort("close_surface_fit_unavailable");
    else host.stage().invalidate();
    return;
   }
   fitFailures=0;
   if(settlingFinalFrame&&!finalFitSubmitted){
    finalFitSubmitted=true;
    if(!anyWritten){
     handler.post(()->{
      if(token!=generation||!active())return;
      if(phase==Phase.REBOUNDING)finishRebound(token);
      else if(phase==Phase.SIDE_CLOSING)finishSideClose(token);
      else if(phase==Phase.MAIN_CLOSING)finishMainClose(token);
     });
     return;
    }
    fit.addTransactionCommittedListener(handler::post,()->{
     if(token!=generation||!active())return;
     host.stage().getViewTreeObserver().registerFrameCommitCallback(()->handler.post(()->{
      if(token!=generation||!active())return;
      if(phase==Phase.REBOUNDING)finishRebound(token);
      else if(phase==Phase.SIDE_CLOSING)finishSideClose(token);
      else if(phase==Phase.MAIN_CLOSING)finishMainClose(token);
     }));
     host.stage().invalidate();
    });
   }
   if(anyWritten)host.submitMotionFit(fit);
  }catch(Throwable error){
   Log.w(TAG,"close_fit_failed",error);
   abort("close_surface_fit_failed");
  }
 }

 private void finishRebound(int token){
  if(token!=generation||phase!=Phase.REBOUNDING)return;
  Log.i(TAG,"side_swipe_rebound_done slot="+(selected==null?-1:selected.id)+" generation="+generation);
  cleanup(true);
 }

 private void finishSideClose(int token){
  if(token!=generation||phase!=Phase.SIDE_CLOSING)return;
  final WorkbenchSlot removed=selected;
  final int closedToken=generation;
  Log.i(TAG,"side_close_settled slot="+(removed==null?-1:removed.id)+" generation="+generation);
  // Attach stationary RecoveryCovers while motionPoses still hold the settled N-1 geometry,
  // then release the off-screen task on the next committed host frame.
  host.preparePostCloseRecovery(removed,()->{
   if(closedToken==generation&&active())cleanup(false);
   host.removeSlotNow(removed);
  });
 }

 private void finishMainClose(int token){
  if(token!=generation||phase!=Phase.MAIN_CLOSING)return;
  clearRetiringCover();
  final WorkbenchSlot removed=selected;
  final int closedToken=generation;
  Log.i(TAG,"main_close_settled old="+(removed==null?-1:removed.id)
    +" promoted="+(promoted==null?-1:promoted.id)+" generation="+generation);
  host.preparePostCloseRecovery(removed,()->{
   if(closedToken==generation&&active())cleanup(false);
   host.removeSlotNow(removed);
  });
 }

 void abort(String reason){
  if(!active())return;
  if(phase==Phase.WORKBENCH_EXITING){
   Log.i(TAG,"close_abort phase=WORKBENCH_EXITING reason="+reason+" generation="+generation);
   cleanup(false);
   host.completeWorkbenchExit(true);
   return;
  }
  boolean committed=phase==Phase.SIDE_CLOSING||phase==Phase.MAIN_CLOSING;
  WorkbenchSlot removed=selected;
  Log.i(TAG,"close_abort phase="+phase+" committed="+committed+" slot="+(removed==null?-1:removed.id)+" reason="+reason+" generation="+generation);
  cleanup(!committed);
  if(committed&&removed!=null&&!host.closing()&&session.slots.contains(removed)&&!removed.released){
   if(session.slots.size()==1)host.closeWorkbench();
   else host.removeSlotNow(removed);
  }
 }

 private void scheduleWatchdog(int token,long delayMs){
  cancelWatchdog();
  watchdog=()->{if(token==generation&&active())abort("watchdog_timeout");};
  handler.postDelayed(watchdog,Math.max(250L,delayMs));
 }

 private void cancelWatchdog(){
  if(watchdog!=null){handler.removeCallbacks(watchdog);watchdog=null;}
 }

 private void cancelAnimator(){
  if(animator!=null){ValueAnimator old=animator;animator=null;old.cancel();}
 }

 private void cleanup(boolean restoreOriginals){
  generation++;
  cancelWatchdog();
  cancelAnimator();
  removeFrameListener();
  clearRetiringCover();
  if(restoreOriginals&&oldPlateHidden&&selected!=null&&!selected.released&&selected.surface instanceof SurfaceView){
   SurfaceControl oldPlate=((SurfaceView)selected.surface).getSurfaceControl();
   if(oldPlate!=null&&oldPlate.isValid()){
    try(SurfaceControl.Transaction show=new SurfaceControl.Transaction()){show.setVisibility(oldPlate,true);show.apply();}
    catch(Throwable ignored){}
   }
  }
  for(WorkbenchSlot slot:bases.keySet()){
   slot.motionPose=null;
   if(restoreOriginals&&!slot.released&&slot.card!=null){
    slot.card.setVisibility(View.VISIBLE);
    host.resetCardTransform(slot);
    slot.card.resetGesture();
   }
  }
  Button add=host.addCard();
  if(add!=null&&phase!=Phase.WORKBENCH_EXITING){
   add.setTranslationX(0f);add.setTranslationY(0f);add.setAlpha(1f);add.setEnabled(true);
   if(restoreOriginals&&!host.closing()&&host.stage()!=null&&host.stage().getWidth()>0){
    host.layoutAddCard(host.cardGeometry().add);
   }
  }
  Phase ended=phase;
  if(ended!=Phase.WORKBENCH_EXITING&&!host.closing())setStageOverflowClip(true);
  phase=Phase.IDLE;
  selected=null;promoted=null;selectedBase=null;promotedFrom=null;promotedTo=null;promotedTargetRect=null;
  promoteCurve=null;removeCurve=null;space=null;addStartBox=null;addTargetBox=null;addMoveCurve=null;
  settlingFinalFrame=false;finalFitSubmitted=false;slideHidden=false;reflowStarted=false;oldPlateHidden=false;
  closingTaskGone=false;thresholdCrossed=false;fitFailures=0;currentShift=0f;targetShift=0f;
  Set<WorkbenchSlot> touched=new HashSet<>(bases.keySet());
  resetMaps();
  if(restoreOriginals&&!host.closing()){
   for(int i=0;i<session.slots.size();i++){
    WorkbenchSlot slot=session.slots.get(i);
    if(!slot.released&&slot.card!=null&&slot.surface!=null){
     host.inputRole(slot,i==session.primary);
     if(touched.contains(slot)&&!host.stopped()&&!host.backgrounded()){
      host.scheduleLeashFit(slot,slot.surface.getWidth(),slot.surface.getHeight());
     }
    }
   }
   host.raiseMain();
  }else if((ended==Phase.SIDE_CLOSING||ended==Phase.MAIN_CLOSING)&&!host.closing()){
   for(WorkbenchSlot slot:touched)if(!slot.released&&slot.card!=null)slot.card.resetGesture();
  }
 }

 private void resetMaps(){
  bases.clear();reflowStarts.clear();targets.clear();shown.clear();
  moveCurves.clear();tasks.clear();renderBounds.clear();
 }

 private void setStageOverflowClip(boolean clip){
  if(host.stage()==null)return;
  host.stage().setClipChildren(clip);
  host.stage().setClipToPadding(clip);
  if(host.stage().getParent() instanceof ViewGroup){
   ViewGroup parent=(ViewGroup)host.stage().getParent();
   parent.setClipChildren(clip);
   parent.setClipToPadding(clip);
  }
 }
}
