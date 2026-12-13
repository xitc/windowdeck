package io.github.xitc.windowdeck;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Coordinates the staggered multi-window entrance animation when the workbench cold-starts
 * from a pinned desktop app-group shortcut.
 */
final class ShortcutEntranceController {
 interface Host {
  void apply(WorkbenchSlot s,int[] r);
  boolean backgrounded();
  CardLayout.Result cardGeometry();
  int cardRadius(boolean isPrimary);
  boolean closing();
  Context context();
  int effectiveMode();
  boolean focusPrimary(String reason);
  void inputRole(WorkbenchSlot s,boolean isPrimary);
  void layoutAddCard(int[] box);
  void layoutCaption();
  void poseCard(WorkbenchSlot s,CardMotion.Pose pose,CardMotion.Pose target);
  void raiseMain();
  void resetCardTransform(WorkbenchSlot s);
  CardMotion.Pose rolePose(WorkbenchSlot s,float[] box,boolean preview);
  boolean sideOnRight();
  CanvasStage stage();
  boolean stopped();
  void submitMotionFit(SurfaceControl.Transaction fit);
  boolean writeLeashFit(WorkbenchSlot s,SurfaceControl.Transaction t);
 }

 private static final String TAG="WindowDeck";
 private static final long PLATE_WATCHDOG_MS=1400;
 private static final long PLATE_POLL_MS=32;

 private final Host host;
 private final WorkbenchSession session;
 private final Handler handler;

 private boolean pending,running;
 private int[] pendingSourceBounds;
 private ValueAnimator animator;
 private ViewTreeObserver.OnPreDrawListener fitListener;
 private final IdentityHashMap<WorkbenchSlot,View> launchPlates=new IdentityHashMap<>();
 private final Runnable platePoller=this::pollLaunchPlates;
 private final Runnable plateWatchdog=()->clearLaunchPlates(true);

 ShortcutEntranceController(Host host,WorkbenchSession session,Handler handler){
  this.host=host;
  this.session=session;
  this.handler=handler;
 }

 void arm(int[] sourceBounds){
  pending=true;
  pendingSourceBounds=sourceBounds==null?null:sourceBounds.clone();
 }

 boolean active(){
  return pending||running;
 }

 /** Starts the 600 ms staggered multi-window shortcut entrance after initial card creation. */
 boolean startIfPending(){
  if(!pending)return false;
  pending=false;
  if(host.closing()||host.stopped()||host.backgrounded()||session.slots.size()<ShortcutGroup.MIN_APPS)return false;
  CanvasStage stage=host.stage();
  if(stage==null||stage.getWidth()<100||stage.getHeight()<100)return false;

  CardLayout.Result geometry=host.cardGeometry();
  if(geometry.cards.length!=session.slots.size())return false;

  int[] stageLoc=new int[2];
  stage.getLocationOnScreen(stageLoc);
  int[] sourceInStage=null;
  if(pendingSourceBounds!=null&&pendingSourceBounds.length==4){
   sourceInStage=new int[]{
    pendingSourceBounds[0]-stageLoc[0],
    pendingSourceBounds[1]-stageLoc[1],
    pendingSourceBounds[2],
    pendingSourceBounds[3]
   };
  }
  pendingSourceBounds=null;

  final int count=session.slots.size();
  final int primary=session.primary;
  final int mode=host.effectiveMode();
  final boolean sideRight=host.sideOnRight();
  final ArrayList<WorkbenchSlot> current=new ArrayList<>(session.slots);
  final int[][] targetBoxes=geometry.cards;
  final float[][] startBoxes=new float[count][4];
  final CardMotion.Pose[] sources=new CardMotion.Pose[count];
  final CardMotion.Pose[] targets=new CardMotion.Pose[count];
  final int[] positions=new int[count];

  boolean night=MenuChrome.night(host.context());
  for(int i=0;i<count;i++){
   WorkbenchSlot slot=current.get(i);
   if(slot.card==null)continue;
   int pos=MotionSpec.entrancePosition(i,primary);
   positions[i]=pos;
   int[] box=targetBoxes[i];
   startBoxes[i]=ShortcutEntranceMotion.startBox(box,pos,mode,sideRight,stage.getWidth(),stage.getHeight(),sourceInStage);
   boolean preview=i!=primary;
   targets[i]=host.rolePose(slot,new float[]{box[0],box[1],box[2],box[3]},preview);
   sources[i]=ArrivalMotion.atBox(targets[i],startBoxes[i],targets[i].radius);
   host.apply(slot,box);
   attachLaunchPlate(slot,preview,night);
   host.poseCard(slot,sources[i],targets[i]);
   slot.card.setAlpha(0f);
   host.inputRole(slot,false);
  }
  host.layoutAddCard(geometry.add);
  host.raiseMain();

  running=true;
  installFitListener(current);

  animator=ValueAnimator.ofFloat(0f,1f);
  animator.setDuration(ShortcutEntranceMotion.ENTRANCE_MS);
  animator.setInterpolator(null);
  animator.addUpdateListener(a->{
   if(!running||host.closing()||host.stopped()||host.backgrounded())return;
   float raw=(Float)a.getAnimatedValue();
   for(int i=0;i<current.size();i++){
    WorkbenchSlot slot=current.get(i);
    if(slot.card==null||slot.released)continue;
    int pos=positions[i];
    float progress=ShortcutEntranceMotion.curvedProgress(raw,pos);
    float[] box=ShortcutEntranceMotion.interpolateBox(startBoxes[i],targetBoxes[i],progress);
    CardMotion.Pose pose=ArrivalMotion.atBox(targets[i],box,targets[i].radius);
    host.poseCard(slot,pose,targets[i]);
    slot.card.setAlpha(ShortcutEntranceMotion.cardAlpha(raw,pos));
   }
   stage.invalidate();
  });
  animator.addListener(new AnimatorListenerAdapter(){
   @Override public void onAnimationEnd(Animator animation){
    if(animator!=animation)return;
    finishEntrance(current,true);
   }
  });
  handler.postDelayed(platePoller,PLATE_POLL_MS);
  handler.postDelayed(plateWatchdog,PLATE_WATCHDOG_MS);
  animator.start();
  Log.i(TAG,"shortcut_entrance_start slots="+count+" mode="+mode+" duration_ms="+ShortcutEntranceMotion.ENTRANCE_MS);
  return true;
 }

 void cancel(String reason){
  pending=false;
  pendingSourceBounds=null;
  if(!running&&launchPlates.isEmpty())return;
  Log.i(TAG,"shortcut_entrance_cancel reason="+reason);
  if(animator!=null){
   ValueAnimator old=animator;
   animator=null;
   old.removeAllListeners();
   old.cancel();
  }
  finishEntrance(new ArrayList<>(session.slots),false);
  clearLaunchPlates(false);
 }

 private void finishEntrance(ArrayList<WorkbenchSlot> slots,boolean completed){
  running=false;
  animator=null;
  removeFitListener();
  for(int i=0;i<slots.size();i++){
   WorkbenchSlot slot=slots.get(i);
   if(slot.card==null||slot.released)continue;
   slot.motionPose=null;
   slot.card.setAlpha(1f);
   host.resetCardTransform(slot);
   host.inputRole(slot,session.slots.indexOf(slot)==session.primary);
  }
  host.layoutCaption();
  if(completed&&!host.closing()&&!host.stopped()&&!host.backgrounded()){
   handler.post(()->host.focusPrimary("shortcut_entrance"));
  }
  Log.i(TAG,"shortcut_entrance_end completed="+completed);
 }

 private void installFitListener(ArrayList<WorkbenchSlot> current){
  removeFitListener();
  CanvasStage stage=host.stage();
  if(stage==null)return;
  fitListener=()->{
   if(!running||host.closing()||host.stopped()||host.backgrounded())return true;
   try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){
    boolean any=false;
    for(WorkbenchSlot s:current){
     if(s.embedded&&!s.released&&host.writeLeashFit(s,fit))any=true;
    }
    if(any)host.submitMotionFit(fit);
   }catch(Throwable e){
    Log.w(TAG,"shortcut_entrance_fit_failed",e);
   }
   return true;
  };
  stage.getViewTreeObserver().addOnPreDrawListener(fitListener);
 }

 private void removeFitListener(){
  if(fitListener==null)return;
  CanvasStage stage=host.stage();
  if(stage!=null)stage.getViewTreeObserver().removeOnPreDrawListener(fitListener);
  fitListener=null;
 }

 /** Adds a rounded app-icon placeholder card that cross-fades out once the embedded task renders. */
 private void attachLaunchPlate(WorkbenchSlot slot,boolean preview,boolean night){
  if(slot.card==null||slot.embedded)return;
  removeLaunchPlate(slot,false);
  Context context=host.context();
  FrameLayout plate=new FrameLayout(context);
  GradientDrawable bg=new GradientDrawable();
  bg.setColor(night?0xFF1F2430:0xFFF4F6FA);
  bg.setCornerRadius(host.cardRadius(!preview));
  plate.setBackground(bg);

  ImageView iconView=new ImageView(context);
  String flat=WorkbenchLaunch.componentWithUser(slot.component,slot.sourceUserId);
  Drawable icon=ShortcutIconRenderer.loadAppIcon(context,flat);
  iconView.setImageDrawable(icon);
  iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
  int iconPx=Ui.dp(context,preview?36:56);
  Ui.round(iconView,Ui.dp(context,preview?9:14));
  plate.addView(iconView,new FrameLayout.LayoutParams(iconPx,iconPx,Gravity.CENTER));

  slot.card.addView(plate,new FrameLayout.LayoutParams(
    ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
  launchPlates.put(slot,plate);
 }

 private void pollLaunchPlates(){
  if(launchPlates.isEmpty()||host.closing())return;
  Iterator<Map.Entry<WorkbenchSlot,View>> it=launchPlates.entrySet().iterator();
  while(it.hasNext()){
   Map.Entry<WorkbenchSlot,View> entry=it.next();
   WorkbenchSlot slot=entry.getKey();
   if(slot.released||(slot.embedded&&slot.taskId>=0)){
    View plate=entry.getValue();
    it.remove();
    fadeOutPlate(plate);
   }
  }
  if(!launchPlates.isEmpty())handler.postDelayed(platePoller,PLATE_POLL_MS);
 }

 private void removeLaunchPlate(WorkbenchSlot slot,boolean animate){
  View plate=launchPlates.remove(slot);
  if(plate==null)return;
  if(animate)fadeOutPlate(plate);
  else detachPlate(plate);
 }

 private void clearLaunchPlates(boolean animate){
  handler.removeCallbacks(platePoller);
  handler.removeCallbacks(plateWatchdog);
  if(launchPlates.isEmpty())return;
  ArrayList<View> views=new ArrayList<>(launchPlates.values());
  launchPlates.clear();
  for(View plate:views){
   if(animate)fadeOutPlate(plate);
   else detachPlate(plate);
  }
 }

 private void fadeOutPlate(View plate){
  if(plate.getParent()==null)return;
  plate.animate().cancel();
  plate.animate()
    .alpha(0f)
    .setDuration((long)ShortcutEntranceMotion.COVER_FADE_MS)
    .withEndAction(()->detachPlate(plate))
    .start();
 }

 private static void detachPlate(View plate){
  plate.animate().cancel();
  if(plate.getParent() instanceof ViewGroup){
   ((ViewGroup)plate.getParent()).removeView(plate);
  }
 }
}
