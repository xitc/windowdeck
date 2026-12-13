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

/** Owns embedded surface geometry, leash fitting, and card presentation. Event routing lives in TaskEventRouter. */
final class TaskSurfaceRenderer {
 interface Host {
  Button addCard();
  WorkbenchBackdrop backdrop();
  boolean backgrounded();
  boolean closing();
  Context context();
  boolean deferPortrait();
  void fail(Throwable e);
  void layoutCaption();
  PackageManager packageManager();
  WorkbenchSlot pendingEntrance();
  WorkbenchSlot promotedPrimarySlot();
  boolean poseHeld();
  WorkbenchSlot poseSlot();
  Resources resources();
  CanvasStage stage();
  int stableStageWidth();
  int stableStageHeight();
  TextView status();
  boolean stopped();
  boolean waitingForSourceRelease();
  boolean writeHeldPose(WorkbenchSlot s,SurfaceControl.Transaction t);
  void bindCardGestures(WorkbenchSlot slot);
  void bindTaskCallbacks(WorkbenchSlot slot) throws ReflectiveOperationException;
  void onWindowStarted(WorkbenchSlot slot);
  void onWindowCreateFailed(WorkbenchSlot slot);
  void onSurfaceDestroyed(WorkbenchSlot slot);
  void applyTaskDirections();
  void ensureRotationMotion(TaskIdentityController.RotationRun run);
  void recordRotationSubmission(TaskIdentityController.RotationRun run);
  int rotationSubmitGeneration();
  WorkbenchSlot rotationSubmitSlot();
  int rotationSubmitTask();
  RotationTransactions.Host rotationTransactions();
  TaskIdentityController.RotationRun taskRotationRun();
  void scheduleLayout();
 }

 final WorkbenchSession session;
 final Handler handler;
 final CanvasBinding rom;
 final InteractionArbiter arbiter;
 final Host host;
 TaskSurfaceRenderer(Host host,WorkbenchSession session,Handler handler,CanvasBinding rom,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.handler=handler;this.rom=rom;this.arbiter=arbiter;
 }

 private static final String TAG="WindowDeck";

 boolean sideRight;
 boolean atomicRotate=AtomicPresentation.DEFAULT;
 final Rect naturalBounds=new Rect();
 Method surfaceViewRoot,surfaceRootControl,surfaceRelativeLayer;
 ViewTreeObserver.OnPreDrawListener motionFitListener;


 int effectiveMode(){return session.layoutMode;}
 boolean isPrimaryRole(WorkbenchSlot s){
  WorkbenchSlot promoted=host.promotedPrimarySlot();
  return promoted!=null?s==promoted:session.slots.indexOf(s)==session.primary;
 }
 boolean rotatePrimaryIme(){return !host.closing()&&!host.stopped()&&!host.backgrounded()&&!session.slots.isEmpty()&&session.primary>=0&&session.primary<session.slots.size()&&!session.slots.get(session.primary).released&&rotatePresentation(session.slots.get(session.primary));}
 boolean rotatePresentation(WorkbenchSlot s){
  android.util.DisplayMetrics dm=host.resources().getDisplayMetrics();
  return s.orientationAxis==2&&OrientationPolicy.rotatePresentation(s.renderBounds.width(),s.renderBounds.height(),dm.widthPixels,dm.heightPixels);
 }
 int[] presentationSize(WorkbenchSlot s){return OrientationPolicy.presentationSize(s.renderBounds.width(),s.renderBounds.height(),rotatePresentation(s));}
 int layoutGap(){return Math.max(1,Ui.dp(host.context(),1));}
 int sideWidth(){
  return effectiveMode()==PaneLayout.LEFT_RIGHT?PaneLayout.leftRightSideW(host.stage().getWidth(),layoutGap()):PaneLayout.topBottomSideW(host.stage().getWidth(),layoutGap());
 }
 int previewHeight(){
  return PaneLayout.previewHeight(host.stage().getWidth(),host.stage().getHeight(),layoutGap(),sideWidth(),0,effectiveMode());
 }
 int[][] allocation(){return PaneLayout.compute(host.stage().getWidth(),host.stage().getHeight(),session.slots.size(),session.primary,layoutGap(),sideWidth(),previewHeight(),effectiveMode());}
 CardLayout.Result cardGeometry(){
  return cardGeometryFor(session.slots,session.primary);
 }
 CardLayout.Result cardGeometryFor(List<WorkbenchSlot> slots,int primaryIndex){
  int[][] sizes=new int[slots.size()][2];
  for(int i=0;i<slots.size();i++){
   WorkbenchSlot s=slots.get(i);Rect base=s.baseRenderBounds.isEmpty()?s.renderBounds:s.baseRenderBounds;
   sizes[i]=OrientationPolicy.presentationSize(base.width(),base.height(),rotatePresentation(s));
  }
  CardLayout.Result result=CardLayout.compute(host.stage().getWidth(),host.stage().getHeight(),primaryIndex,layoutGap(),sideWidth(),previewHeight(),effectiveMode(),0,Ui.dp(host.context(),48),sizes);
  return CardLayout.side(CardLayout.scaleMain(result,primaryIndex,host.stage().getWidth(),host.stage().getHeight(),layoutGap(),effectiveMode(),Ui.dp(host.context(),48),session.mainWindowPercent),host.stage().getWidth(),effectiveMode(),sideRight);
 }
 void layoutAddCard(int[] box){
  Button add=host.addCard();
  add.setVisibility(box==null?View.GONE:View.VISIBLE);
  if(box!=null){
   FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(box[2],box[3]);lp.leftMargin=box[0];lp.topMargin=box[1];add.setLayoutParams(lp);
   clipSide(add,box[2],box[3],true);
   float[] quad=roleQuad(box[2],box[3],box[0],box[1],true,true);
   host.stage().setAddProjection(add,box[2],box[3],quad);
  }else host.stage().setAddProjection(add,0,0,null);
  host.layoutCaption();
 }
 void inputRole(WorkbenchSlot s,boolean isPrimary){
  // The entrance must not hand the main card's touches to its task while the plate is still
  // moving — but it has no reason to hold the whole rail, because side cards are previews
  // either way. Both flags now drop at the first committed entrance frame rather than at the
  // end of the animation (TODO D3); finishArrival() keeps the 1500 ms escape hatch.
  boolean switching=arbiter.isActive(InteractionArbiter.Kind.LAYOUT_ANIMATION);
  boolean recovering=arbiter.isActive(InteractionArbiter.Kind.RECOVERY);
  boolean entranceBlocked=arbiter.isActive(InteractionArbiter.Kind.ENTRANCE_INPUT_BLOCK);
  boolean closeActive=arbiter.isActive(InteractionArbiter.Kind.CLOSE);
  boolean handoffActive=arbiter.isActive(InteractionArbiter.Kind.HANDOFF_PRESENTATION);
  boolean switchingBlocked=switching&&!(isPrimary&&session.promoteInputUnlocked);
  boolean blocked=s.layoutResize.pending||host.taskRotationRun()!=null||switchingBlocked||arbiter.isActive(InteractionArbiter.Kind.SWITCH_PREP)||recovering||closeActive||handoffActive;
  boolean entranceRunning=entranceBlocked||arbiter.anyActive(InteractionArbiter.Kind.LAYOUT_ANIMATION.bit()|InteractionArbiter.Kind.ADD_ANIMATION.bit());
  boolean preview=!isPrimary||blocked||(!session.promoteInputUnlocked&&entranceRunning);s.card.preview=preview;
  s.card.gesturesEnabled=!s.layoutResize.pending&&!closeActive&&session.layoutSwitchVisuals==null&&host.taskRotationRun()==null&&!handoffActive&&TransitionPolicy.gesturesEnabled(isPrimary,recovering,entranceRunning||switching,entranceBlocked);s.card.vertical=effectiveMode()==PaneLayout.TOP_BOTTOM;s.pin.setVisibility(MainSideMotion.showPinBadge(isPrimary,s.pinned)?View.VISIBLE:View.GONE);
  s.card.setContentDescription(s.label+(isPrimary?"主应用，顶部菜单":"，点击切换，长按管理"));
  s.icon.setVisibility(isPrimary?View.GONE:View.VISIBLE);
  positionCardBadges(s,isPrimary);
  applyCardRadius(s,isPrimary);
  try{if(rom.interceptInput.getBoolean(s.surface)!=preview){rom.interceptInput.setBoolean(s.surface,preview);if(s.motionPose==null)s.surface.requestLayout();}}catch(Throwable e){host.fail(e);}
 }
 void unlockPromotedInput(WorkbenchSlot s){
  if(s==null||s.released||!s.embedded||s.card==null||s.surface==null||!isPrimaryRole(s))return;
  if(s.layoutResize.pending||host.taskRotationRun()!=null||session.layoutSwitchVisuals!=null||arbiter.anyActive(InteractionArbiter.Kind.SWITCH_PREP.bit()|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.CLOSE.bit()|InteractionArbiter.Kind.HANDOFF_PRESENTATION.bit()|InteractionArbiter.Kind.ENTRANCE_INPUT_BLOCK.bit()|InteractionArbiter.Kind.ADD_ANIMATION.bit()))return;
  s.card.preview=false;
  s.card.gesturesEnabled=false;
  try{
   if(rom.interceptInput.getBoolean(s.surface))rom.interceptInput.setBoolean(s.surface,false);
  }catch(Throwable e){Log.w(TAG,"promote_input_unlock_failed slot="+s.id,e);}
 }
 void positionCardBadges(WorkbenchSlot s,boolean isPrimary){
  // The enlarged main can overlap the lower part of a top rail. Keep side
  // chrome in its exposed top strip, as Vivo's phone holder does.
  boolean top=!isPrimary&&effectiveMode()==PaneLayout.TOP_BOTTOM;
  positionBadge(s.icon,top,Ui.dp(host.context(),6));
  positionBadge(s.pin,top,Ui.dp(host.context(),8));
 }
 static void positionBadge(View badge,boolean top,int inset){
  FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)badge.getLayoutParams();
  int gravity=Gravity.LEFT|(top?Gravity.TOP:Gravity.BOTTOM),above=top?inset:0,below=top?0:inset;
  if(lp.gravity==gravity&&lp.topMargin==above&&lp.bottomMargin==below)return;
  lp.gravity=gravity;lp.topMargin=above;lp.bottomMargin=below;badge.setLayoutParams(lp);
 }
 int cardRadius(boolean isPrimary){return effectiveMode()==PaneLayout.TASKBAR?0:Ui.dp(host.context(),isPrimary?Ui.MAIN_RADIUS:Ui.SIDE_RADIUS);}
 void applyCardRadius(WorkbenchSlot s,boolean isPrimary){
  if(s.card==null)return;
  if(s.motionPose!=null){motionOutline(s);return;}

  int radius=cardRadius(isPrimary);
  s.renderRadius=radius;
  if(host.stage().ownsSurfaceAperture){motionOutline(s);return;}
  if(isPrimary){
   if(s.card.getBackground() instanceof android.graphics.drawable.GradientDrawable)((android.graphics.drawable.GradientDrawable)s.card.getBackground()).setCornerRadius(radius);
   else s.card.setBackground(Ui.bg(Ui.CARD,radius));
  }else if(s.card.getBackground()!=null)s.card.setBackground(null);
  clipSide(s.card,s.card.getWidth(),s.card.getHeight(),!isPrimary);
  if(s.surface==null||rom.cornerRadius==null)return;
  // The rounded task supplies the projected outline. A rectangular SurfaceView
  // outline (and its retained native radius) must not cut through a tilted edge.
  boolean projected=AtomicPresentation.perspective(atomicRotate,!isPrimary)&&rom.leashMatrix4!=null;
  int surfaceRadius=projected?0:radius;
  Ui.round(s.surface,surfaceRadius);s.surface.setClipToOutline(!projected);
  try{
   if(Math.abs(rom.cornerRadius.getFloat(s.surface)-surfaceRadius)<0.5f)return;
   rom.cornerRadius.setFloat(s.surface,surfaceRadius);
   rom.viewApi.getMethod("setCornerRadius",float.class).invoke(s.surface,(float)surfaceRadius);
  }catch(Throwable e){Log.w(TAG,"corner_radius_failed slot="+s.id,e);}
 }
 void updateNaturalBounds(){
  if(session.slots.isEmpty()||host.stage().getWidth()<100||host.stage().getHeight()<100)return;
  android.util.DisplayMetrics dm=host.resources().getDisplayMetrics();
  int shortEdge=Math.max(1,Math.min(dm.widthPixels,dm.heightPixels));
  int longEdge=Math.max(1,Math.max(dm.widthPixels,dm.heightPixels));
  naturalBounds.set(0,0,shortEdge,longEdge);
  for(WorkbenchSlot s:session.slots)updateRenderBounds(s);
 }
 void updateRenderBounds(WorkbenchSlot s){
  android.util.DisplayMetrics dm=host.resources().getDisplayMetrics();
  int[] size=OrientationPolicy.bounds(naturalBounds.width(),naturalBounds.height(),dm.widthPixels,dm.heightPixels,s.orientationAxis);
  // Source-pose ownership has its own buffer contract. Re-evaluate after handoff.
  boolean sourceOwned=host.poseHeld()||arbiter.isActive(InteractionArbiter.Kind.HANDOFF_PRESENTATION);
  if(sourceOwned&&s.orientationAxis!=2&&s.renderBounds.height()>s.renderBounds.width())return;
  int[] target=LayoutRenderPolicy.bounds(size,effectiveMode(),s.orientationAxis,
    !sourceOwned&&s.layoutRatioRejectedTask!=s.taskId&&layoutResizable(s),host.stableStageWidth(),host.stableStageHeight(),layoutGap());
  if(s.layoutRatioRejectedTask==s.taskId&&!s.layoutRatioFallback.isEmpty()&&s.orientationAxis!=2)
   target=new int[]{s.layoutRatioFallback.width(),s.layoutRatioFallback.height()};
  boolean ratio=target[0]!=size[0]||target[1]!=size[1];
  s.baseRenderBounds.set(0,0,target[0],target[1]);
  if(s.renderBounds.width()!=target[0]||s.renderBounds.height()!=target[1]){
   boolean changedRatio=!s.renderBounds.isEmpty()&&(ratio||s.layoutRatioApplied);
   s.renderBounds.set(0,0,target[0],target[1]);s.drawEvidence.invalidate();s.fittedPose=null;
   if(changedRatio&&s.taskId>=0){
    int token=s.layoutResize.begin(s.taskId,target[0],target[1],SystemClock.uptimeMillis());
    handler.post(()->awaitLayoutResize(s,token));
   }
   Log.i(TAG,"render_bounds slot="+s.id+" axis="+s.orientationAxis+" size="+target[0]+"x"+target[1]+" layout_ratio="+ratio);
  }
  s.layoutRatioApplied=ratio;
 }
 void restoreFullscreenBounds(WorkbenchSlot s){
  if(s==null||s.released||s.renderBounds.isEmpty())return;
  android.util.DisplayMetrics dm=host.resources().getDisplayMetrics();
  int shortEdge=Math.max(1,Math.min(dm.widthPixels,dm.heightPixels));
  int longEdge=Math.max(1,Math.max(dm.widthPixels,dm.heightPixels));
  if(naturalBounds.isEmpty())naturalBounds.set(0,0,shortEdge,longEdge);
  int[] full=OrientationPolicy.bounds(naturalBounds.width(),naturalBounds.height(),dm.widthPixels,dm.heightPixels,s.orientationAxis);
  int[] restored=LayoutRenderPolicy.fullscreenRestoreBounds(new int[]{s.renderBounds.width(),s.renderBounds.height()},full,s.orientationAxis);
  if(restored==null)return;
  s.layoutResize.cancel();s.layoutRatioApplied=false;
  s.baseRenderBounds.set(0,0,restored[0],restored[1]);
  s.renderBounds.set(0,0,restored[0],restored[1]);
  s.drawEvidence.invalidate();s.fittedPose=null;
  Log.i(TAG,"fullscreen_restore_bounds slot="+s.id+" task="+s.taskId+" size="+restored[0]+"x"+restored[1]);
 }
 boolean layoutResizable(WorkbenchSlot s){
  try{
   ActivityInfo activity=null;
   if(s.surface!=null){
    rom.canvas.taskInfo.setAccessible(true);Object task=rom.canvas.taskInfo.get(s.surface);
    if(task!=null&&task.getClass().getField("taskId").getInt(task)==s.taskId){
     if(!task.getClass().getField("isResizeable").getBoolean(task))return false;
     activity=(ActivityInfo)task.getClass().getField("topActivityInfo").get(task);
    }
   }
   if(activity==null)activity=host.packageManager().getActivityInfo(s.activeComponent!=null?s.activeComponent:s.component,0);
   int mode=activity.getClass().getField("resizeMode").getInt(activity);
   float max=((Number)activity.getClass().getMethod("getMaxAspectRatio").invoke(activity)).floatValue();
   float min=((Number)activity.getClass().getMethod("getMinAspectRatio").invoke(activity)).floatValue();
   return LayoutRenderPolicy.resizable(mode)&&max==0&&min==0;
  }catch(Exception unavailable){return false;}
 }
 void awaitLayoutResize(WorkbenchSlot s,int token){
  if(!s.layoutResize.current(token,s.taskId))return;
  if(host.closing()||s.released||host.stopped()||host.backgrounded()||!s.embedded){s.layoutResize.cancel();return;}
  Rect actual=taskBuffer(s);
  if(s.layoutResize.expired(token,s.taskId,SystemClock.uptimeMillis())){
   s.layoutResize.cancel();s.layoutRatioRejectedTask=s.taskId;
   if(actual!=null)s.layoutRatioFallback.set(actual);
   Log.w(TAG,"layout_resize_fallback task="+s.taskId+" actual="+actual+" requested="+s.renderBounds);
   host.scheduleLayout();return;
  }
  if(actual!=null&&actual.equals(s.renderBounds)&&!s.layoutResize.committing
    &&s.card!=null&&s.surface!=null&&!s.card.isLayoutRequested()&&!s.surface.isLayoutRequested()&&!host.stage().isLayoutRequested()){
   final int task=s.taskId;s.layoutResize.committing=true;
   try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){
    if(!writeLeashFit(s,fit))throw new IllegalStateException("layout resize fit unavailable");
    fit.addTransactionCommittedListener((Executor)handler::post,()->{
     if(!s.layoutResize.current(token,task))return;
     host.stage().getViewTreeObserver().registerFrameCommitCallback(()->handler.post(()->{
      if(!s.layoutResize.current(token,task)||s.taskId!=task)return;
      s.layoutResize.committing=false;
      if(host.closing()||host.stopped()||host.backgrounded()||s.released||!s.embedded){s.layoutResize.cancel();return;}
      Rect confirmed=taskBuffer(s);
      if(SystemClock.uptimeMillis()>=s.layoutResize.deadline||confirmed==null||s.card.isLayoutRequested()||s.surface.isLayoutRequested())return;
      if(s.layoutResize.acknowledge(token,task,confirmed.width(),confirmed.height())){
       s.drawEvidence.invalidate();
       Log.i(TAG,"layout_resize_config_ack task="+task+" generation="+token+" bounds="+confirmed);
       inputRole(s,isPrimaryRole(s));
      }
     }));host.stage().invalidate();
    });submitMotionFit(fit);host.stage().invalidate();
   }catch(Throwable failure){s.layoutResize.committing=false;Log.w(TAG,"layout_resize_fit_retry task="+task,failure);}
  }
  handler.postDelayed(()->awaitLayoutResize(s,token),MotionSpec.SURFACE_RETRY_MS);
 }
 void refreshLayoutPolicy(WorkbenchSlot s,int task,int generation,long deadline){
  if(generation!=s.layoutPolicyGeneration||host.closing()||s.released||s.taskId!=task||host.stopped()||host.backgrounded()||SystemClock.uptimeMillis()>deadline)return;
  if(s.layoutResize.pending||host.poseHeld()||arbiter.anyActive(InteractionArbiter.Kind.LAYOUT_ANIMATION.bit()|InteractionArbiter.Kind.CLOSE.bit()|InteractionArbiter.Kind.HANDOFF_PRESENTATION.bit()|InteractionArbiter.Kind.PENDING_ENTRANCE.bit()|InteractionArbiter.Kind.TASK_ROTATION.bit())){
   handler.postDelayed(()->refreshLayoutPolicy(s,task,generation,deadline),100);return;
  }
  Rect before=new Rect(s.renderBounds);updateRenderBounds(s);
  if(!before.equals(s.renderBounds))host.scheduleLayout();
 }
 void resizeSurface(WorkbenchSlot s){
  if(s.surface==null||s.released||s.renderBounds.isEmpty())return;
  boolean measure=arbiter.isActive(InteractionArbiter.Kind.LAYOUT_ANIMATION);long start=measure?System.nanoTime():0;
  if(s.resizedTask!=s.taskId||!s.resizedBounds.equals(s.renderBounds)){
   try{rom.resizeMethod.invoke(s.surface,new Rect(s.renderBounds));s.resizedBounds.set(s.renderBounds);s.resizedTask=s.taskId;}
   catch(Throwable e){host.fail(e);}
   finally{if(measure)session.resizeStats.record(System.nanoTime()-start);}
  }
  int[] plate=surfacePlate(s);scheduleLeashFit(s,plate[0],plate[1]);
 }
 void reparentSurface(WorkbenchSlot s){
  if(s.surface==null||s.released||!s.embedded||host.stopped()||host.backgrounded())return;
  try{Method method=rom.canvas.viewMethod("reparent");method.setAccessible(true);method.invoke(s.surface);s.surface.setBackground(null);
   // reparent may return early while a task is being restored. Reapply our
   // display transform explicitly, including when the plate was recreated.
   try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){if(writeLeashFit(s,fit)){if(s.motionPose!=null||(host.poseHeld()&&s==host.poseSlot())||(host.taskRotationRun()!=null&&host.taskRotationRun().slot==s&&host.taskRotationRun().changingLayout)||(host.rotationTransactions()!=null&&host.rotationTransactions().pending())||projectedHostFrameReady(s)){submitMotionFit(fit);host.stage().invalidate();}else fit.apply();}}}
  catch(Throwable e){Log.w(TAG,"surface_sync_failed slot="+s.id,e);}
 }
 void syncSurface(WorkbenchSlot s){
  if(host.closing()||s.released||s.surface==null||s.taskId<0)return;
  reparentSurface(s);
  int[] plate=surfacePlate(s);scheduleLeashFit(s,plate[0],plate[1]);
 }
 void refitEmbeddedTask(WorkbenchSlot s){
  if(host.closing()||host.stopped()||host.backgrounded()||s.released||s.surface==null||s.taskId<0||host.poseHeld()||host.deferPortrait())return;
  try{
   SurfaceControl leash=(SurfaceControl)rom.taskLeash.get(s.surface);
   if(!EmbeddedTaskGuard.mayReparent(s.surface,s.taskId,leash))return;
   // Do not call native reparent(): it also updates WM container metadata and
   // can cause another task-info callback. Only reconcile the compositor here.
   try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){
    if(writeLeashFit(s,fit)){submitMotionFit(fit);host.stage().invalidate();}
   }
  }catch(Throwable e){Log.w(TAG,"embedded_refit_failed slot="+s.id,e);}
 }
 int[] surfacePlate(WorkbenchSlot s){
  ViewGroup.LayoutParams lp=s.surface.getLayoutParams();
  int w=lp!=null&&lp.width>0?lp.width:s.surface.getWidth();
  int h=lp!=null&&lp.height>0?lp.height:s.surface.getHeight();
  return new int[]{Math.max(1,w),Math.max(1,h)};
 }
 void fitSurface(WorkbenchSlot s,int width,int height){
  if(s.surface==null||s.renderBounds.isEmpty())return;
  boolean rotate=rotatePresentation(s);
  boolean preview=!isPrimaryRole(s);
  // Size the SurfaceView to the plate and let the task leash map into it.
  // Scaling the full-size SurfaceView overflows; FlexibleTaskView's parent
  // surface cannot clip that. Use the ROM's rotate-leash flag for games.
  try{
   if(rom.rotateTaskLeash.getBoolean(s.surface)!=rotate){rom.rotateTaskLeash.setBoolean(s.surface,rotate);s.surface.post(()->syncSurface(s));}
   if(rom.reparentAlign!=null)rom.reparentAlign.setInt(s.surface,preview&&!rotate?2:0);
  }catch(Throwable e){host.fail(e);return;}
  int w=Math.max(1,width),h=Math.max(1,height);
  FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)s.surface.getLayoutParams();
  if(lp.width!=w||lp.height!=h){lp.width=w;lp.height=h;s.surface.setLayoutParams(lp);}
  s.surface.setPivotX(0);s.surface.setPivotY(0);s.surface.setScaleX(1);s.surface.setScaleY(1);
  s.surface.setTranslationX(0);s.surface.setTranslationY(0);
  s.surface.setClipBounds(s.motionPose==null&&preview&&effectiveMode()!=PaneLayout.LEFT_RIGHT?new Rect(0,0,w,h):null);
  fitRecoveryCover(s,w,h);
  scheduleLeashFit(s,w,h);
 }
 void createWindow(WorkbenchSlot slot){
  if(host.waitingForSourceRelease()&&slot==host.pendingEntrance()){Log.i(TAG,"defer_embed_wait task="+slot.sourceTaskId);return;}
  try{
   updateRenderBounds(slot);
   slot.card=new PreviewCard(host.context());applyCardRadius(slot,session.slots.indexOf(slot)==session.primary);
   slot.card.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
    if(!host.closing()&&!slot.released&&r>l&&b>t&&(l!=ol||t!=ot||r!=or||b!=ob)){fitRecoveryCover(slot,r-l,b-t);scheduleLeashFit(slot,r-l,b-t);}
   });
   host.bindCardGestures(slot);
   slot.surface=(View)rom.canvas.constructor.newInstance(host.context());
   ((SurfaceView)slot.surface).getHolder().setFormat(android.graphics.PixelFormat.TRANSLUCENT);
   ((SurfaceView)slot.surface).getHolder().addCallback(new SurfaceHolder.Callback(){
    public void surfaceCreated(SurfaceHolder holder){restorePlate();}
    public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){restorePlate();}
    public void surfaceDestroyed(SurfaceHolder holder){host.onSurfaceDestroyed(slot);slot.drawEvidence.invalidate();slot.windowDrawn=false;slot.contentProbeUnavailable=false;slot.fittedPose=null;slot.resizedTask=-1;slot.highRateVoted=false;}
    private void restorePlate(){handler.post(()->{
     if(host.closing()||slot.released)return;
     if(host.backdrop()!=null)host.backdrop().restoreSurface();
     syncSurface(slot);
     Log.i(TAG,"surface_restored slot="+slot.id+" task="+slot.taskId);
    });}
   });
   try{Field disable=SurfaceView.class.getDeclaredField("mDisableBackgroundLayer");disable.setAccessible(true);disable.setBoolean(slot.surface,true);}catch(Throwable e){Log.w(TAG,"surface_background_disable_failed",e);}
   slot.surface.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(!host.closing()&&!slot.released&&r>l&&b>t&&(l!=ol||t!=ot||r!=or||b!=ob))resizeSurface(slot);});
   host.bindTaskCallbacks(slot);
   Bundle config=new Bundle();config.putInt("scenario",2);config.putParcelable("launchBounds",new Rect(slot.renderBounds));
   config.putBoolean("flexible_embeed_task_config_with_container",false);
   // reparentRotate otherwise adds a ColorDrawable which our transparent plate
   // immediately clears. That requests layout, and the layout callback reparents
   // again. Our wallpaper and content covers already own the plate background.
   config.putBoolean("use_default_background_color",false);
   config.putBoolean("need_rotate_task_leash",host.deferPortrait()&&slot.sourceTaskId>=0&&slot.sourceTaskId==session.creationSourceTask?false:rotatePresentation(slot));
   // Native rotation otherwise promotes the Surface above the host window,
   // bypassing preview interception and recovery covers. Keep host controls on top.
   config.putBoolean("zorder_on_top",false);
   if(slot.sourceTaskId>=0)config.putInt("taskId",slot.sourceTaskId);
   else config.putParcelable("intent",slot.launchIntent!=null?new Intent(slot.launchIntent):new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(slot.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
   // A cloned app lives in another Android user. The picker records that user on the slot,
   // and the ROM resolves the launch against it: leaving this at the owner user makes the
   // system match whatever instance is already running instead of the selected clone.
   int launchUser=slot.sourceUserId>=0?slot.sourceUserId:android.os.Process.myUid()/100000;
   config.putInt("userId",launchUser);config.putFloat("cornerRadius",cardRadius(session.slots.indexOf(slot)==session.primary));config.putInt("reparent_align",session.slots.indexOf(slot)==session.primary?0:2);
   config.putBoolean("intercept_input_event",true);config.putBoolean("allow_task_detach_from_embedding",true);config.putBoolean("key_intercept_back_key",true);config.putBoolean("flexible_key_remove_task_detach",false);config.putInt("use_view_snapshot",1);
   rom.canvas.viewMethod("init").invoke(slot.surface,config);rom.canvas.viewMethod("setEnforceStart").invoke(slot.surface,true);
   if(rom.viewTransaction!=null){
    slot.transaction=(SurfaceControl.Transaction)rom.viewTransaction.get(slot.surface);
    LeashTransactions.register(slot.transaction,t->{
     if(host.taskRotationRun()==null&&slot.orientationAxis!=slot.taskOrientation.axis()
       &&Looper.myLooper()==handler.getLooper())host.applyTaskDirections();
     boolean fitted=writeLeashFit(slot,t);
     // A moving card also changes its SurfaceView size. Merge the native reparent
     // into the same host draw as its View geometry; an immediate apply can expose
     // a fit for the old plate before the new layout. ViewRoot.merge consumes it.
     boolean rotationOwns=(host.taskRotationRun()!=null&&host.taskRotationRun().slot==slot&&host.taskRotationRun().changingLayout)
       ||(host.rotationTransactions()!=null&&host.rotationTransactions().pending());
     boolean fullscreenOwns=slot.fullscreenOwned;
     if(fitted&&(slot.motionPose!=null||(host.deferPortrait()&&slot==host.poseSlot())||rotationOwns||fullscreenOwns||projectedHostFrameReady(slot))&&(!host.closing()||fullscreenOwns)&&!host.stopped()&&!host.backgrounded()
       &&Looper.myLooper()==handler.getLooper()&&host.stage().isAttachedToWindow()&&host.stage().isHardwareAccelerated()){
      submitMotionFit(t);host.stage().invalidate();return true;
     }
     return false;
    });
   }
   int[] presentation=presentationSize(slot);
   slot.card.addView(slot.surface,new FrameLayout.LayoutParams(presentation[0],presentation[1]));
   slot.icon=new ImageView(host.context());slot.icon.setImageDrawable(host.packageManager().getActivityIcon(slot.component));slot.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);Ui.round(slot.icon,Ui.dp(host.context(),6));
   FrameLayout.LayoutParams badge=new FrameLayout.LayoutParams(Ui.dp(host.context(),22),Ui.dp(host.context(),22),Gravity.BOTTOM|Gravity.LEFT);badge.leftMargin=Ui.dp(host.context(),6);badge.bottomMargin=Ui.dp(host.context(),6);slot.card.addView(slot.icon,badge);
   slot.pin=Ui.text(host.context(),"钉",9,0xffffffff);slot.pin.setGravity(Gravity.CENTER);slot.pin.setBackground(Ui.bg(0xff365db5,Ui.dp(host.context(),8)));slot.pin.setContentDescription("已固定，先取消固定才能替换或移出");
   FrameLayout.LayoutParams pinLp=new FrameLayout.LayoutParams(Ui.dp(host.context(),16),Ui.dp(host.context(),16),Gravity.BOTTOM|Gravity.LEFT);pinLp.leftMargin=Ui.dp(host.context(),32);pinLp.bottomMargin=Ui.dp(host.context(),8);slot.card.addView(slot.pin,pinLp);
   positionCardBadges(slot,session.slots.indexOf(slot)==session.primary);
   host.stage().addView(slot.card);host.layoutCaption();host.status().bringToFront();
   host.onWindowStarted(slot);
  }catch(Throwable e){slot.failed=true;host.onWindowCreateFailed(slot);host.fail(e);}
 }
 float[] displayQuad(WorkbenchSlot s,int w,int h){
  if(s.motionPose!=null)return CardMotion.localQuad(s.motionPose,w,h);
  return roleQuad(w,h,s.card.getLeft(),s.card.getTop(),!isPrimaryRole(s));
 }
 float[] roleQuad(int w,int h,float left,float top,boolean preview){
  return roleQuad(w,h,left,top,preview,false);
 }
 float[] roleQuad(int w,int h,float left,float top,boolean preview,boolean target){
  if(effectiveMode()==PaneLayout.TASKBAR||!AtomicPresentation.perspective(atomicRotate,preview)||rom.leashMatrix4==null)
   return new float[]{0,0,w,0,w,h,0,h};
  CanvasStage stage=host.stage();
  CardSpace space=stage.cardSpace();
  int extent=target?(effectiveMode()==PaneLayout.LEFT_RIGHT?
    PaneLayout.leftRightSideW(stage.getWidth(),layoutGap()):PaneLayout.topBottomSideH(stage.getHeight(),layoutGap())):
    effectiveMode()==PaneLayout.LEFT_RIGHT?w:h;
  return CardPerspective.side(CardPerspective.railTargetQuad(w,h,effectiveMode(),space.density,space.portrait,
    left+space.x,top+space.y,space.width,space.height,extent),w,sideRight&&effectiveMode()==PaneLayout.LEFT_RIGHT);
 }
 CardMotion.Pose rolePose(WorkbenchSlot s,float[] box,boolean preview){
  // Vivo maps the whole task bounds to the card (snapshot fitXY), not a
  // centered cover crop. Both rails retain the header and all content edges.
  int[] src=presentationSize(s),crop=new int[]{0,0,src[0],src[1]};
  return CardMotion.at(box,roleQuad(Math.round(box[2]),Math.round(box[3]),box[0],box[1],preview,true),
   new float[]{crop[0],crop[1],crop[2],crop[3]},cardRadius(!preview));
 }
 float[] cardBox(WorkbenchSlot s){return new float[]{s.card.getX(),s.card.getY(),Math.max(1,s.card.getWidth()*s.card.getScaleX()),Math.max(1,s.card.getHeight()*s.card.getScaleY())};}
 CardMotion.Pose currentPose(WorkbenchSlot s){
  if(s.released||!s.embedded||s.surface==null)return null;
  float[] box=cardBox(s);
  CardMotion.Pose pose=s.motionPose!=null?s.motionPose:s.fittedPose;
  if(s.motionPose==null){
   try{if(s.fittedTask!=s.taskId||s.fittedAxis!=s.orientationAxis||!s.fittedBounds.equals(s.renderBounds)||s.fittedLayer!=LiveTaskContent.layerId((SurfaceControl)rom.taskLeash.get(s.surface)))pose=null;}
   catch(Throwable e){pose=null;}
  }
  return pose==null?null:CardMotion.rebox(pose,box);
 }
 CardMotion.Pose surfacePose(WorkbenchSlot s,int w,int h){
  return surfacePose(s,w,h,presentationSize(s));
 }
 CardMotion.Pose surfacePose(WorkbenchSlot s,int w,int h,int[] src){
  if(s.motionPose!=null)return s.motionPose;
  boolean preview=!isPrimaryRole(s);
  float[] box=cardBox(s),quad=displayQuad(s,w,h);
  int[] crop=new int[]{0,0,src[0],src[1]};
  for(int i=0;i<8;i+=2){quad[i]*=box[2]/Math.max(1,w);quad[i+1]*=box[3]/Math.max(1,h);}
  float radius=(s.renderRadius<0?cardRadius(!preview):s.renderRadius)*Math.min(s.card.getScaleX(),s.card.getScaleY());
  return CardMotion.at(box,quad,new float[]{crop[0],crop[1],crop[2],crop[3]},radius);
 }
 void fitCover(WorkbenchSlot s,RecoveryCover cover,int w,int h){
  FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)cover.getLayoutParams();
  if(lp.width!=w||lp.height!=h){lp.width=w;lp.height=h;cover.setLayoutParams(lp);}
  int[] src=presentationSize(s);
  CardMotion.Pose pose=surfacePose(s,w,h);
  cover.fit(CardMotion.sourceQuad(pose,src[0],rotatePresentation(s)),displayQuad(s,w,h),s.renderBounds.width(),s.renderBounds.height(),CardMotion.sourceRadius(pose));
 }
 void fitRecoveryCover(WorkbenchSlot s,int w,int h){
  if(s.recoveryCover!=null)fitCover(s,s.recoveryCover,w,h);
 }
 void scheduleLeashFit(WorkbenchSlot s,int w,int h){
  if(s.surface==null||s.fitPosted)return;
  s.fitPosted=true;
  s.surface.post(()->{
   s.fitPosted=false;
   if(host.closing()||s.released||s.surface==null)return;
   if(canRefitWithoutNativeReparent(s))refitEmbeddedTask(s);
   else reparentSurface(s);
  });
 }
 private boolean canRefitWithoutNativeReparent(WorkbenchSlot s){
  if(s.motionPose==null||!s.embedded||s.taskId<0||host.poseHeld()||host.deferPortrait())return false;
  try{
   if(rom.rotateTaskLeash.getBoolean(s.surface)!=rotatePresentation(s))return false;
   SurfaceControl plate=((SurfaceView)s.surface).getSurfaceControl();
   if(plate==null||!plate.isValid())return false;
   SurfaceControl leash=(SurfaceControl)rom.taskLeash.get(s.surface);
   return EmbeddedTaskGuard.mayReparent(s.surface,s.taskId,leash);
  }catch(Throwable e){return false;}
 }
 static float[] identity4(){return new float[]{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};}
 void clearProjection(WorkbenchSlot s){
  if(s.card!=null)host.stage().surfaceAperture(s.card,null);
  SurfaceControl leash=s.projectedLeash;
  if(Log.isLoggable("WindowDeckContour",Log.DEBUG))Log.d("WindowDeckContour","projection_clear slot="+s.id+" task="+s.taskId+" layer="+LiveTaskContent.layerId(leash)+" valid="+(leash!=null&&leash.isValid())+" stopped="+host.stopped());
  if(leash==null||!leash.isValid()||rom.leashMatrix4==null)return;
  try(SurfaceControl.Transaction reset=new SurfaceControl.Transaction()){
   // Only reset our projective matrix. The system owns fullscreen scale/position.
   rom.leashMatrix4.invoke(reset,leash,(Object)identity4());reset.apply();s.projectedLeash=null;s.perspectiveApplied=false;
  }catch(Throwable e){Log.w(TAG,"projection_clear_failed slot="+s.id,e);}
 }
 Rect taskBuffer(WorkbenchSlot slot){
  try{
   Field info=rom.canvas.taskInfo;info.setAccessible(true);
   ActivityManager.RunningTaskInfo task=(ActivityManager.RunningTaskInfo)info.get(slot.surface);
   if(task==null||task.taskId!=slot.taskId)return null;
   // configuration is inherited from TaskInfo: getDeclaredField on RunningTaskInfo
   // always failed in dev.134 and silently selected the release crop as buffer size.
   Object config=task.getClass().getField("configuration").get(task);
   Object wc=config.getClass().getField("windowConfiguration").get(config);
   Rect bounds=(Rect)wc.getClass().getMethod("getBounds").invoke(wc);
   return bounds!=null&&bounds.width()>1&&bounds.height()>1?new Rect(0,0,bounds.width(),bounds.height()):null;
  }catch(Throwable e){return null;}
 }
 static boolean writeFullscreenSideHidden(WorkbenchSlot s,SurfaceControl.Transaction t){
  if(s.released||!s.embedded||!(s.surface instanceof SurfaceView))return false;
  SurfaceControl plate=((SurfaceView)s.surface).getSurfaceControl();
  if(plate==null||!plate.isValid())return false;
  // Hide our plate, not the task leash: a detached task must retain its own alpha.
  t.setAlpha(plate,0f);return true;
 }
 boolean writeLeashFit(WorkbenchSlot s,SurfaceControl.Transaction t){
  // Native reparent callbacks can arrive after exit has locked normal fitting.
  if(s.fullscreenHidden)return writeFullscreenSideHidden(s,t);
  if(host.poseHeld()&&s==host.poseSlot())return host.writeHeldPose(s,t);
  boolean fullscreenOwns=s.fullscreenOwned;
  if((host.closing()&&!fullscreenOwns)||host.stopped()||host.backgrounded()||!s.embedded||s.released||s.surface==null||s.card==null||rom.taskLeash==null)return false;
  int w=s.surface.getWidth(),h=s.surface.getHeight();if(w<2||h<2)return false;
  boolean preview=!isPrimaryRole(s),rotate=rotatePresentation(s);
  try{
   SurfaceControl leash=(SurfaceControl)rom.taskLeash.get(s.surface);
   SurfaceControl plate=((SurfaceView)s.surface).getSurfaceControl();
   if(leash==null||!leash.isValid()||plate==null||!plate.isValid()){
    host.stage().surfaceAperture(s.card,null);return false;
   }
   writeSurfaceOrder(s,t,plate,preview);
   boolean highRate=s.motionPose!=null&&arbiter.anyActive(InteractionArbiter.Kind.LAYOUT_ANIMATION.bit()|InteractionArbiter.Kind.ADD_ANIMATION.bit());
   if(highRate&&!s.highRateVoted){
    t.setFrameRate(plate,120f,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
    s.highRateVoted=true;
   }else if(!highRate&&s.highRateVoted){
    t.clearFrameRate(plate);
    s.highRateVoted=false;
   }
   t.setCrop(plate,new Rect(0,0,w,h));
   try{Field bg=SurfaceView.class.getDeclaredField("mBackgroundControl");bg.setAccessible(true);SurfaceControl background=(SurfaceControl)bg.get(s.surface);if(background!=null&&background.isValid())t.setVisibility(background,false);}catch(Throwable ignored){}
   float[] target=displayQuad(s,w,h);
   TaskIdentityController.RotationRun rotation=host.taskRotationRun();
   if(s.renderBounds.isEmpty())return false;
   Rect actual=rotation!=null&&rotation.slot==s&&rotation.changingLayout&&!rotation.started?taskBuffer(s):null;
   boolean holdPrechangeBuffer=actual!=null&&actual.width()==rotation.width&&actual.height()==rotation.height&&!actual.equals(s.renderBounds);
   android.util.DisplayMetrics dm=host.resources().getDisplayMetrics();
   boolean fitRotate=holdPrechangeBuffer?OrientationPolicy.rotatePresentation(rotation.width,rotation.height,dm.widthPixels,dm.heightPixels):rotate;
   int[] src=holdPrechangeBuffer?OrientationPolicy.presentationSize(rotation.width,rotation.height,fitRotate):presentationSize(s);
   CardMotion.Pose pose=surfacePose(s,w,h,src);
   // FlexibleTaskView also rounds the parent SurfaceView plate. During a main→side
   // exchange the retained plate is initially scaled about 5x; its fixed radius
   // would clip the correctly rounded task into an excessively round rectangle.
   // A managed aperture keeps the task leash as contour owner even when settled.
   // Older unsupported hosts retain their native steady-state fallback.
   if(rom.leashRadius!=null)rom.leashRadius.invoke(t,plate,(host.stage().ownsSurfaceAperture||s.motionPose!=null||
     (AtomicPresentation.perspective(atomicRotate,preview)&&rom.leashMatrix4!=null))?0f:
     (float)(s.renderRadius<0?cardRadius(!preview):s.renderRadius));
   float x=pose.crop[0],y=pose.crop[1],r=x+pose.crop[2],b=y+pose.crop[3];
   float[] source=CardMotion.sourceQuad(pose,src[0],fitRotate);
   Rect rect=fitRotate?new Rect((int)Math.floor(y),(int)Math.floor(src[0]-r),(int)Math.ceil(b),(int)Math.ceil(src[0]-x)):new Rect((int)Math.floor(x),(int)Math.floor(y),(int)Math.ceil(r),(int)Math.ceil(b));
   int[] projectedBounds=CardPerspective.bounds(w,h,target);
   t.setCrop(plate,new Rect(projectedBounds[0],projectedBounds[1],projectedBounds[2],projectedBounds[3]));
   if(rotation!=null&&rotation.slot==s&&rotation.changingLayout&&!holdPrechangeBuffer){
    host.ensureRotationMotion(rotation);
    target=rotation.nativeMotion.target(source,target,rotation.fraction);
    // Official enter does not shrink. The plate crop clips the overflow, the same way the screen does.
    t.setCrop(plate,new Rect(0,0,w,h));
   }
   Matrix map=new Matrix();if(!map.setPolyToPoly(source,0,target,0,4))return false;
   float[] m=new float[9];map.getValues(m);
   boolean perspective=SurfaceFit.hasPerspective(m,source)&&rom.leashMatrix4!=null;
   boolean presentationMatrix=rom.leashMatrix4!=null&&SurfaceFit.usePresentationMatrix(m,source,
     rotation!=null&&rotation.slot==s&&rotation.changingLayout);
   if(presentationMatrix&&!perspective&&s.perspectiveApplied)
    Log.i(TAG,"presentation_matrix_residual slot="+s.id+" task="+s.taskId+" policy=retain_full_map");
   if(!presentationMatrix&&rom.leashMatrix4!=null){rom.leashMatrix4.invoke(t,leash,(Object)identity4());s.projectedLeash=null;}
   s.perspectiveApplied=perspective;
   t.setCrop(leash,rect);
   if(rom.leashRadius!=null)rom.leashRadius.invoke(t,leash,CardMotion.sourceRadius(pose));
   // A native wallpaper underlay fills the SurfaceView hole. No rectangular
   // card-colored layer may remain outside the projective task outline.
   if(presentationMatrix){
    Matrix base=new Matrix();base.setPolyToPoly(source,0,new float[]{0,0,w,0,w,h,0,h},0,4);
    float[] affine=new float[9];base.getValues(affine);
    rom.leashMatrix.invoke(t,leash,affine[0],affine[3],affine[1],affine[4]);t.setPosition(leash,affine[2],affine[5]);
    Matrix inverse=new Matrix();if(!base.invert(inverse))return false;
    Matrix tilt=new Matrix();tilt.setConcat(inverse,map);float[] tiltValues=new float[9];tilt.getValues(tiltValues);
    float[] m4={tiltValues[0],tiltValues[1],0,tiltValues[2],tiltValues[3],tiltValues[4],0,tiltValues[5],0,0,1,0,tiltValues[6],tiltValues[7],0,tiltValues[8]};
    if(Log.isLoggable("WindowDeckContour",Log.DEBUG)&&LiveTaskContent.layerId(s.projectedLeash)!=LiveTaskContent.layerId(leash))Log.d("WindowDeckContour","projection_adopt slot="+s.id+" task="+s.taskId+" old="+LiveTaskContent.layerId(s.projectedLeash)+" layer="+LiveTaskContent.layerId(leash));
    rom.leashMatrix4.invoke(t,leash,(Object)m4);s.projectedLeash=leash;
   }else if(rom.leashMatrix!=null){
    rom.leashMatrix.invoke(t,leash,m[0],m[3],m[1],m[4]);t.setPosition(leash,m[2],m[5]);
   }
   if(session.layoutSwitchVisuals!=null&&!preview)session.layoutSwitchVisuals.fitBlur(t,plate,w,h,
     pose.radius/Math.max(0.0001f,Math.min(pose.box[2]/w,pose.box[3]/h)));
   // Native SurfaceView only punches its unprojected rectangle in the host.
   // Use the presentation quad (before independent task rotation) for that hole.
   float[] viewport=displayQuad(s,w,h);
   if(host.stage().ownsSurfaceAperture)
    host.stage().surfaceAperture(s.card,viewport,pose.crop[2],pose.crop[3],CardMotion.sourceRadius(pose));
   else host.stage().surfaceAperture(s.card,CardMotion.projective(viewport,w,h)?viewport:null);
   if(Log.isLoggable("WindowDeckContour",Log.DEBUG))Log.d("WindowDeckContour","surface_contour task="+s.taskId
     +" motion="+(s.motionPose!=null)+" managed="+host.stage().ownsSurfaceAperture+" plate="+w+"x"+h
     +" crop="+Arrays.toString(pose.crop)+" source_radius="+CardMotion.sourceRadius(pose)
     +" aperture_radius="+s.card.apertureRadius+" quad="+Arrays.toString(viewport));
   s.fittedPose=pose;
   // Local coordinates are meaningful only under this plate. WM can reparent
   // a still-embedded task during an Activity transition, retaining our scale.
   if(EmbeddedTaskGuard.mayReparent(s.surface,s.taskId,leash))t.reparent(leash,plate);
   s.fittedTask=s.taskId;s.fittedAxis=s.orientationAxis;s.fittedLayer=LiveTaskContent.layerId(leash);
   if(holdPrechangeBuffer)s.fittedBounds.set(0,0,rotation.width,rotation.height);
   else s.fittedBounds.set(s.renderBounds);
   if(++s.leashWrites<=3)Log.i(TAG,"leash_atomic slot="+s.id+" perspective="+perspective+" rotate="+fitRotate+" plate="+w+"x"+h+" matrix="+java.util.Arrays.toString(m));
   if(rotation!=null&&rotation.slot==s&&rotation.changingLayout&&!holdPrechangeBuffer){
    int step=Math.min(4,(int)(rotation.fraction*4));
    if(step>rotation.lastLoggedStep){
     rotation.lastLoggedStep=step;
     Log.i(TAG,"task_rotation_frame task="+rotation.task+" generation="+rotation.generation+" fraction="+rotation.fraction+" branch="+(perspective?"perspective":"affine")+" plate="+w+"x"+h+" render="+s.renderBounds+" actual="+taskBuffer(s)+" sampled="+Arrays.toString(rotation.nativeMotion.sampledMatrix(rotation.fraction))+" map="+Arrays.toString(m));
    }
   }
   // Live pixels remain visible throughout; probes run only after the motion.
   if(rotation!=null&&rotation.slot==s&&rotation.changingLayout)t.setAlpha(leash,1f);
   return true;
  }catch(Throwable e){Log.w(TAG,"leash_fit_failed slot="+s.id,e);return false;}
 }
 void writeSurfaceOrder(WorkbenchSlot s,SurfaceControl.Transaction t,SurfaceControl plate,boolean preview)throws ReflectiveOperationException{
  if(surfaceViewRoot==null){surfaceViewRoot=View.class.getDeclaredMethod("getViewRootImpl");surfaceViewRoot.setAccessible(true);}
  Object root=surfaceViewRoot.invoke(s.surface);
  if(root==null)throw new IllegalStateException("Missing host ViewRoot");
  if(surfaceRootControl==null)surfaceRootControl=root.getClass().getMethod("getSurfaceControl");
  SurfaceControl viewRootSurface=(SurfaceControl)surfaceRootControl.invoke(root);
  if(viewRootSurface==null||!viewRootSurface.isValid())throw new IllegalStateException("Missing host surface");
  // AOSP's setter records the next traversal's requested sublayer. Also write it
  // into this fit transaction, so role swaps do not wait for another traversal.
  boolean lifted=s.lifted;
  ((SurfaceView)s.surface).setZOrderMediaOverlay(!preview||lifted);
  if(surfaceRelativeLayer==null)surfaceRelativeLayer=SurfaceControl.Transaction.class.getMethod("setRelativeLayer",SurfaceControl.class,SurfaceControl.class,int.class);
  ArrayList<PreviewCard> retiring=host.stage().retiringCards;
  int layer=MainSideMotion.surfaceLayer(!preview,lifted,retiring.indexOf(s.card),retiring.size());
  surfaceRelativeLayer.invoke(t,plate,viewRootSurface,layer);
 }
 void apply(WorkbenchSlot s,int[] r){
  if(s.card==null)return;
  fitSurface(s,r[2],r[3]);
  FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)s.card.getLayoutParams();
  if(lp==null)lp=new FrameLayout.LayoutParams(r[2],r[3]);
  if(lp.width!=r[2]||lp.height!=r[3]||lp.leftMargin!=r[0]||lp.topMargin!=r[1]){
   lp.width=r[2];lp.height=r[3];lp.leftMargin=r[0];lp.topMargin=r[1];s.card.setLayoutParams(lp);
  }
  clipSide(s.card,r[2],r[3],!isPrimaryRole(s));
  fitRecoveryCover(s,r[2],r[3]);
  // A configuration can change even if the plate keeps the same pixel size.
  resizeSurface(s);
 }
 void clipSide(View card,int w,int h,boolean side){
  if(card!=null){
   Ui.round(card,Ui.dp(host.context(),side?Ui.SIDE_RADIUS:Ui.MAIN_RADIUS));
   boolean projective=host.stage().ownsSurfaceAperture||AtomicPresentation.perspective(atomicRotate,side);
   for(WorkbenchSlot s:session.slots)if(s.card==card&&s.motionPose!=null){projective=true;break;}
   card.setClipToOutline(!projective);
   if(card instanceof android.view.ViewGroup)((android.view.ViewGroup)card).setClipChildren(!projective);
  }
 }
 void motionOutline(WorkbenchSlot s){
  // The rounded task leash supplies the contour in both motion and steady state.
  // The stage opens the matching projected rounded path; no second View clip.
  s.card.setClipToOutline(false);s.card.setClipChildren(false);
  if(s.card.getBackground()!=null)s.card.setBackground(null);
  if(s.surface!=null){
   s.surface.setClipBounds(null);
   s.surface.setClipToOutline(false);
   // SurfaceView also punches a rounded hole in the host Canvas. That radius is
   // multiplied by the card scale, independently of the SurfaceControl plate.
   // The aperture hook suppresses this native hole only while our contour is
   // present. Without that hook, retain the earlier motion-only fallback.
   try{
    if(rom.cornerRadius!=null&&rom.cornerRadius.getFloat(s.surface)!=0f)rom.cornerRadius.setFloat(s.surface,0f);
    if(surfaceGetCornerRadius==null){
     surfaceGetCornerRadius=rom.viewApi.getMethod("getCornerRadius");
     surfaceSetCornerRadius=rom.viewApi.getMethod("setCornerRadius",float.class);
    }
    float hole=((Number)surfaceGetCornerRadius.invoke(s.surface)).floatValue();
    if(hole!=0f)surfaceSetCornerRadius.invoke(s.surface,0f);
   }catch(Throwable e){Log.w(TAG,"motion_corner_radius_failed slot="+s.id,e);}
  }
 }
 void poseCard(WorkbenchSlot s,CardMotion.Pose pose,CardMotion.Pose target){
  boolean entering=s.motionPose==null;
  s.motionPose=pose;s.card.setPivotX(0);s.card.setPivotY(0);
  s.card.setTranslationX(pose.box[0]-target.box[0]);s.card.setTranslationY(pose.box[1]-target.box[1]);
  s.card.setScaleX(pose.box[2]/target.box[2]);s.card.setScaleY(pose.box[3]/target.box[3]);
  if(entering||s.card.getClipToOutline())motionOutline(s);
 }
 boolean projectedHostFrameReady(WorkbenchSlot s){
  return s.card!=null&&s.card.surfaceAperture!=null&&Looper.myLooper()==handler.getLooper()
    &&host.stage().isAttachedToWindow()&&host.stage().isHardwareAccelerated();
 }
 void submitMotionFit(SurfaceControl.Transaction fit){
  TaskIdentityController.RotationRun run=host.taskRotationRun();
  if(run!=null)host.recordRotationSubmission(run);
  if(host.rotationTransactions()!=null&&((run!=null&&run.changingLayout)||host.rotationTransactions().pending())){
   // A native transaction for another slot may arrive in the same host draw.
   // Always include the owned task's latest angle in the privileged final fit.
   if(host.rotationSubmitSlot()==null||!writeLeashFit(host.rotationSubmitSlot(),fit))throw new IllegalStateException("rotation fit unavailable");
   try{host.rotationTransactions().submit(host.stage(),fit,(SurfaceControl)rom.taskLeash.get(host.rotationSubmitSlot().surface),host.rotationSubmitTask(),host.rotationSubmitGeneration());}
   catch(ReflectiveOperationException e){throw new IllegalStateException("rotation leash unavailable",e);}return;
  }
  AttachedSurfaceControl root=host.stage().getRootSurfaceControl();
  if(root==null||!root.applyTransactionOnDraw(fit))throw new IllegalStateException("Missing host draw transaction");
 }
 void removeMotionFitListener(){
  if(motionFitListener!=null){host.stage().getViewTreeObserver().removeOnPreDrawListener(motionFitListener);motionFitListener=null;}
 }
 private Method surfaceGetCornerRadius,surfaceSetCornerRadius;
 void raiseMain(){
  if(session.primary<0||session.primary>=session.slots.size())return;
  WorkbenchSlot s=session.slots.get(session.primary);host.stage().mainCard=s.card;if(s.card!=null)s.card.bringToFront();
  if(host.status()!=null)host.status().bringToFront();
 }
void resetCardTransform(WorkbenchSlot s){s.card.setTranslationX(0);s.card.setTranslationY(0);s.card.setScaleX(1);s.card.setScaleY(1);s.card.setAlpha(1f);s.motionFromRadius=-1f;s.renderRadius=-1;applyCardRadius(s,isPrimaryRole(s));}
void transformCard(WorkbenchSlot s,int[] from,int[] target,float fraction){
  s.card.setPivotX(0);s.card.setPivotY(0);float remaining=1-fraction;
  s.card.setTranslationX((from[0]-target[0])*remaining);s.card.setTranslationY((from[1]-target[1])*remaining);
  float scaleX=1+(from[2]/(float)Math.max(1,target[2])-1)*remaining;
  float scaleY=1+(from[3]/(float)Math.max(1,target[3])-1)*remaining;
  s.card.setScaleX(scaleX);s.card.setScaleY(scaleY);
  animateCardRadius(s,fraction,scaleX,scaleY);
}
void animateCardRadius(WorkbenchSlot s,float fraction,float scaleX,float scaleY){
  if(s.card==null)return;
  boolean isPrimary=isPrimaryRole(s);
  if(AtomicPresentation.perspective(atomicRotate,!isPrimary))return;
  float target=cardRadius(isPrimary),from=s.motionFromRadius<0?target:s.motionFromRadius;
  int radius=Math.round(MotionSpec.viewRadius(from,target,fraction,scaleX,scaleY));
  if(radius==s.renderRadius)return;
  s.renderRadius=radius;
  if(host.stage().ownsSurfaceAperture){motionOutline(s);return;}
  Ui.round(s.card,radius);
  if(s.card.getBackground() instanceof android.graphics.drawable.GradientDrawable)
   ((android.graphics.drawable.GradientDrawable)s.card.getBackground()).setCornerRadius(radius);
}
}
