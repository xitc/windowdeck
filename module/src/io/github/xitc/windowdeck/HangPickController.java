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

/** Owns hang state for the workbench. The activity is only the nested Host. */
final class HangPickController {
 interface Host {
  boolean addExistingTask(Intent request,long pickerSelectionSession);
  boolean attachTaskEntrance(WorkbenchSlot fresh,boolean replace,boolean hang,Intent request) throws Exception;
  boolean backgroundWorkbench(String reason);
  boolean backgrounded();
  CardSpace cardSpace();
  void cancelAnimation();
  void cancelAnimation(boolean preservePose);
  void cancelSwitchPreparation(String reason);
  void clearRecoveryCovers();
  void closeEntranceCover(String why);
  boolean closing();
  ContentResolver contentResolver();
  Context context();
  void createWindow(WorkbenchSlot slot);
  int effectiveMode();
  boolean entranceCoverActive();
  String entranceSurfaceKey();
  void fail(Throwable e);
  boolean finishing();
  void fitSurface(WorkbenchSlot s,int width,int height);
  boolean focusPrimary(String reason);
  boolean initialized();
  void layoutCaption();
  void layoutCards(boolean animate);
  void layoutCards(boolean animate,SwitchMotion<WorkbenchSlot> source);
  PackageManager packageManager();
  WorkbenchSlot pendingEntrance();
  boolean poseScreenArrival(WorkbenchSlot fresh,boolean fromEdge,boolean hungMain,boolean originalPlus);
  boolean poseReplacementArrival(WorkbenchSlot old,WorkbenchSlot fresh,CardMotion.Pose oldPose,Bitmap oldFrame,boolean fromFullscreen);
  boolean poseScreenArrival(WorkbenchSlot fresh,boolean fromEdge,boolean hungMain,boolean originalPlus,long waitMs);
  void prepareCoveredRecovery(Runnable mutation);
  void prepareRecovery(WorkbenchSlot excluded,Runnable mutation);
  void publishState(int count);
  void publishState(int count,int generation,int attempt);
  void queueExistingSwitch(WorkbenchSlot selected,long session);
  void raiseMain();
  void refreshStatus();
  void releaseEntrance();
  void releaseEntranceCoverWhenDrawn();
  void releaseSlot(WorkbenchSlot s);
  void releaseSlot(WorkbenchSlot s,boolean toFront);
  void releaseSlot(WorkbenchSlot s,boolean toFront,boolean retainPlate);
  void reorderTask(int id,boolean front) throws Exception;
  void restoreContainerFocus();
  void restorePendingTasks();
  void setRecovering(boolean value);
  void showNativePicker(java.util.Set<String> excluded,NativeAppPicker.Selection callback);
  CanvasStage stage();
  long stateToken();
  boolean stopped();
  int taskId();
  void updateNaturalBounds();
  WorkbenchSlot validate(ComponentName c,WorkbenchSlot replacing) throws Exception;
  WorkbenchSlot validate(ComponentName c,WorkbenchSlot replacing,int user) throws Exception;
  WorkbenchSlot validateSourceTask(int id,int user) throws Exception;
  WorkbenchSlot validateSourceTask(ActivityManager.RunningTaskInfo task,int user) throws Exception;
  WindowManager windowManager();
  void withEntranceCover(String reason,Runnable action);
  void withEntranceCover(String reason,Bundle pickerOrigin,Runnable action);
  boolean writeLeashFit(WorkbenchSlot s,SurfaceControl.Transaction t);
  CardMotion.Pose currentPose(WorkbenchSlot s);
 }

 final WorkbenchSession session;
 final Handler handler;
 final CanvasBinding rom;
 final LiveContentPump pump;
 final InteractionArbiter arbiter;
 final Host host;
 final ReplacementController<WorkbenchSlot> replacements;
 HangPickController(Host host,WorkbenchSession session,Handler handler,CanvasBinding rom,LiveContentPump pump,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.handler=handler;this.rom=rom;this.pump=pump;this.arbiter=arbiter;
  this.replacements=new ReplacementController<>(
   new ReplacementController.Scheduler(){
    public void post(Runnable action,long delay){handler.postDelayed(action,delay);}
    public void remove(Runnable action){handler.removeCallbacks(action);}
   },new ReplacementController.Host<WorkbenchSlot>(){
    public void prepare(ReplacementController.Run<WorkbenchSlot> run,Runnable ready){
     boolean covered=run.mainEntrance&&host.entranceCoverActive();
     Log.i(TAG,"replace_prepare slot="+run.fresh.id+" was="+run.old.id+" covered="+covered);
     if(covered)host.prepareCoveredRecovery(ready);else host.prepareRecovery(run.old,ready);
    }
    public boolean install(ReplacementController.Run<WorkbenchSlot> run){
     if(host.closing()||host.stopped()||host.backgrounded()||run.old.released||run.old.pinned||session.slots.indexOf(run.old)!=run.index)return false;
     session.slots.set(run.index,run.fresh);session.onReplace(run.fresh);host.updateNaturalBounds();host.createWindow(run.fresh);
     if(replacements.current()!=run)return false;
     transferCover(run.old,run.fresh);host.layoutCards(false);host.refreshStatus();return true;
    }
    public boolean valid(ReplacementController.Run<WorkbenchSlot> run){
     return !host.closing()&&!host.stopped()&&!host.backgrounded()&&!run.old.released&&!run.old.pinned&&!run.fresh.failed
      &&session.slots.indexOf(run.fresh)==run.index&&session.primary==run.primary;
    }
    public int task(WorkbenchSlot slot){return slot.taskId;}
    public String surfaceKey(){return host.entranceSurfaceKey();}
    public void commitFrame(Runnable committed){
     ReplacementController.Run<WorkbenchSlot> run=replacements.current();
     if(run!=null&&run.mainEntrance&&host.entranceCoverActive()){
      // A full-screen cover stays up until ArrivalController commits the arrival pose.
      handler.post(committed);return;
     }
     try(SurfaceControl.Transaction fit=new SurfaceControl.Transaction()){
      for(WorkbenchSlot s:session.slots)if(!host.writeLeashFit(s,fit))throw new IllegalStateException("Unfitted replacement slot "+s.id);
      fit.addTransactionCommittedListener((Executor)handler::post,()->{
       host.stage().getViewTreeObserver().registerFrameCommitCallback(()->handler.post(committed));host.stage().invalidate();
      });fit.apply();
     }
    }
    public void committed(ReplacementController.Run<WorkbenchSlot> run){commitReplacement(run);}
    public void rolledBack(ReplacementController.Run<WorkbenchSlot> run,String reason){restoreReplacement(run,reason);}
    public void failed(Throwable error){Log.w(TAG,"replace_fit_failed",error);}
   });
 }
 boolean replacing(){return replacements.current()!=null;}
 void cancelReplacement(String reason){if(replacements.current()!=null)replacements.cancel(replacements.current(),reason);}
 void pokeReplacement(){replacements.poke();}
 boolean isReplacementFresh(WorkbenchSlot slot){return replacements.current()!=null&&replacements.current().fresh==slot;}
 boolean bindReplacementTask(WorkbenchSlot slot,int taskId){return isReplacementFresh(slot)&&replacements.bind(replacements.current(),taskId);}
 void onReplacementInitialized(WorkbenchSlot slot,boolean success){if(isReplacementFresh(slot))replacements.initialize(replacements.current(),success);}
 void cancelReplacementForSlot(WorkbenchSlot slot,String reason){if(isReplacementFresh(slot))replacements.cancel(replacements.current(),reason);}
 boolean handleReplacementVanished(WorkbenchSlot s,int task){
  ReplacementController.Run<WorkbenchSlot> run=replacements.current();
  if(run==null||(run.fresh!=s&&run.old!=s))return false;
  if(run.old==s)s.pendingTask=task>=0?task:s.taskId;
  replacements.cancel(run,run.fresh==s?"new_task_vanished":"old_task_vanished");
  return true;
 }

 private static final String TAG="WindowDeck";

 final HangShelf hangShelf=new HangShelf();
 final IdentityHashMap<WorkbenchSlot,Rect> hangReturnRects=new IdentityHashMap<>();
 final IdentityHashMap<WorkbenchSlot,int[]> hangReturnBindings=new IdentityHashMap<>();
 final HashMap<ComponentName,Integer> splashColors=new HashMap<>();
 SwitchMotion<WorkbenchSlot> hangReturnPoses;
 Bitmap hangReplacementFace;
 CardSpace hangReplacementSpace;
 int hangReplacementMode;
 CardMotion.Pose inPlaceReplacePose;
 Bitmap inPlaceReplaceFace;
 CardSpace inPlaceReplaceSpace;
 int inPlaceReplaceMode;
 void clearInPlaceReplaceSource(){inPlaceReplacePose=null;inPlaceReplaceFace=null;inPlaceReplaceSpace=null;}
 final Runnable hangWatch=this::watchHang;
 final Runnable hangConsume=this::ensureHangConsumed;
 int hangTask=-1,hangUser=-1,pendingHangFront=-1,hangEntranceGeneration,hangStableId=-1,hangStableHits,hangConsumeTries;
 void supersedeHangEntrance(){hangEntranceGeneration++;}
 boolean hanging,hangSawHome,hangQuiet,hangReplace;
 Bitmap hangSourceFrame;
 int hangSourceTask=-1,hangSourceGeneration;
 String hangNote;
 long hangStarted;
 Runnable clearHangSuppress;
 long lastSelectionSession;
 WorkbenchSlot pendingPickerLaunch,pendingPickerReplacement;
 Runnable pickerLaunchTimeout;
 int lastHangFocus=-1;


 private void syncHangSession(){
  boolean embed=hanging&&PickerLaunchPolicy.embedBeforeLaunch(hangReplace,hangReplace?false:readOriginalPlus());
  session.setHangState(hanging,hangReplace,hangStarted,embed);
 }
 boolean readOriginalPlus(){
  try{
   Bundle answer=host.contentResolver().call(android.net.Uri.parse(BuildIdentity.STATE_URI),HangPlace.PREF,null,null);
   boolean value=answer!=null&&answer.getBoolean(HangPlace.PREF,HangPlace.DEFAULT);
   Log.i(TAG,"original_plus="+value);return value;
  }catch(Throwable e){Log.w(TAG,"original_plus_unavailable",e);return false;}
 }
 void clearHangSourceFrame(){
  hangSourceGeneration++;hangSourceTask=-1;
  if(hangSourceFrame!=null){hangSourceFrame.recycle();hangSourceFrame=null;}
 }
 void animateAddedCard(WorkbenchSlot slot){
  Log.w(TAG,"add_card_result result=degraded_source_unavailable task="+slot.taskId);
  host.releaseEntrance();host.raiseMain();host.layoutCaption();
  if(!host.closing()&&!host.stopped()&&!host.backgrounded())host.focusPrimary("add_without_source");
 }
 void hangForReplace(){
  if(host.closing()||!host.initialized()||arbiter.anyActive(InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.REPLACEMENT_RETIRING.bit())||hanging||pendingPickerLaunch!=null||session.slots.isEmpty())return;
  if(session.slots.get(session.primary).pinned){Toast.makeText(host.context(),"请先取消固定",Toast.LENGTH_SHORT).show();return;}
  hangReplace=true;hangForAdd();if(!hanging)hangReplace=false;
 }
 void hangForAdd(){
  if(host.closing()||!host.initialized()||arbiter.anyActive(InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.REPLACEMENT_RETIRING.bit())||hanging||pendingPickerLaunch!=null)return;
  if(!hangReplace&&session.slots.size()>=Caps.MAX_TASKS){Toast.makeText(host.context(),"最多同时打开五个应用",Toast.LENGTH_SHORT).show();return;}
  host.cancelSwitchPreparation("new_picker");
  clearHangReturnGeometry();
  ArrayList<HangShelf.Card> cards=new ArrayList<>();
  WorkbenchSlot main=session.slots.get(session.primary);
  Bitmap mainFace=hangFace(main);
  cards.add(new HangShelf.Card(mainFace,main.component.getPackageName(),screenRect(main.card),true));
  for(WorkbenchSlot s:session.slots)if(s!=main&&s.card!=null)cards.add(new HangShelf.Card(hangFace(s),s.component.getPackageName(),screenRect(s.card),false));
  try{hangShelf.show(host.context(),cards,host.effectiveMode()==PaneLayout.TOP_BOTTOM,this::restoreFromHang);}
  catch(Throwable e){Log.w(TAG,"hang_show_failed",e);hangShelf.hide();if(hangReplace){hangReplace=false;chooseApp(session.slots.get(session.primary));}else chooseApp(null);return;}
  Rect screen=host.windowManager().getCurrentWindowMetrics().getBounds();
  Rect[] ends=HangShelf.ends(cards,screen,host.effectiveMode()==PaneLayout.TOP_BOTTOM,screen.height()>screen.width(),Ui.dp(host.context(),20),Ui.dp(host.context(),48));
  ArrayList<WorkbenchSlot> shelfOrder=new ArrayList<>();shelfOrder.add(main);for(WorkbenchSlot s:session.slots)if(s!=main&&s.card!=null)shelfOrder.add(s);
  hangReturnPoses=SwitchMotion.capture(shelfOrder,host::currentPose);
  if(hangReplace&&HandoffCapture.visibleTaskFrame(mainFace)){
   hangReplacementFace=mainFace;hangReplacementSpace=host.cardSpace();hangReplacementMode=host.effectiveMode();
  }
  for(int i=0;i<shelfOrder.size();i++){
   WorkbenchSlot s=shelfOrder.get(i);hangReturnRects.put(s,new Rect(ends[i]));
   hangReturnBindings.put(s,new int[]{s.taskId,s.orientationAxis,s.renderBounds.width(),s.renderBounds.height()});
  }
  hanging=true;hangSawHome=false;hangStarted=SystemClock.uptimeMillis();hangTask=-1;hangUser=-1;hangNote=null;hangStableId=-1;hangStableHits=0;handler.removeCallbacks(hangConsume);
  syncHangSession();host.publishState(session.slots.size());
  if(!host.backgroundWorkbench(hangReplace?"hang_replace":"hang_add")){hanging=false;hangReplace=false;syncHangSession();hangShelf.hide();clearHangReturnGeometry();host.publishState(session.slots.size());return;}
  handler.removeCallbacks(hangWatch);handler.postDelayed(hangWatch,400);
  Log.i(TAG,"hang_add container="+host.taskId()+" count="+session.slots.size()+" replace="+hangReplace);
 }
 CardMotion.Pose hangReturnPose(WorkbenchSlot s){
  int[] binding=hangReturnBindings.get(s);
  if(hangReturnPoses==null||binding==null||binding[0]!=s.taskId||binding[1]!=s.orientationAxis
    ||binding[2]!=s.renderBounds.width()||binding[3]!=s.renderBounds.height())return null;
  return hangReturnPoses.source(s);
 }
 void clearHangReturnGeometry(){hangReturnRects.clear();hangReturnBindings.clear();hangReturnPoses=null;hangReplacementFace=null;hangReplacementSpace=null;}
 Bitmap hangFace(WorkbenchSlot s){
  try{Method capture=rom.viewApi.getDeclaredMethod("getSnapBitMap",boolean.class);capture.setAccessible(true);Bitmap bitmap=(Bitmap)capture.invoke(s.surface,false);if(bitmap!=null&&bitmap.getConfig()==Bitmap.Config.HARDWARE)bitmap=bitmap.copy(Bitmap.Config.ARGB_8888,false);return bitmap;}
  catch(Throwable e){Log.w(TAG,"hang_snapshot_failed slot="+s.id,e);return null;}
 }
 void watchHang(){
  if(!hanging||host.closing())return;
  try{
   Object top=focusedRoot();
   if(top==null||taskTop(top)==null){handler.postDelayed(hangWatch,300);return;}
   int id=top.getClass().getField("taskId").getInt(top);
   ComponentName topActivity=taskTop(top);
   int topUser=taskUser(top);
   if(id!=lastHangFocus){lastHangFocus=id;Log.i(TAG,"hang_focus task="+id+" top="+topActivity.flattenToShortString()+" user="+topUser+" type="+top.getClass().getMethod("getActivityType").invoke(top)+" mode="+top.getClass().getMethod("getWindowingMode").invoke(top));}
   boolean home=isHomeTask(top)||id==host.taskId();
   if(home)hangSawHome=isHomeTask(top)||hangSawHome;
   // A child of ours stays focused while the group is still leaving. Counting that as
   // "the user re-opened this app" would cancel the add before the launcher is even up,
   // so a focused child only counts once the workbench has provably gone to the back.
   WorkbenchSlot focused=null;for(WorkbenchSlot s:session.slots)if(s.taskId==id)focused=s;
   if(!hangSawHome){long waited=SystemClock.uptimeMillis()-hangStarted;if(waited<=(focused!=null?1200:800)){hangStableId=-1;hangStableHits=0;handler.postDelayed(hangWatch,300);return;}hangSawHome=true;}
   if(home){hangStableId=-1;hangStableHits=0;handler.postDelayed(hangWatch,300);return;}
   String pkg=topActivity.getPackageName();
   // The original keeps exactly one window per app: re-opening an app that is already in
   // the workbench raises the window it holds instead of adding a second one, and only
   // speaks up when that window is already the main one. It never rejects into a dead end.
   // A clone shares the package with the owner install and only differs by Android user,
   // so the user must take part in the match or the twin is swallowed by the first card.
   WorkbenchSlot existing=focused;if(existing==null)for(WorkbenchSlot s:session.slots)if(s.component.getPackageName().equals(pkg)&&slotUser(s)==topUser){existing=s;break;}
   if(existing!=null){
    Log.i(TAG,"hang_match task="+id+" pkg="+pkg+" user="+topUser+" slot="+existing.id+" slotUser="+slotUser(existing));
    finishExistingHang(existing,false);return;
   }
   String block=embedBlock(top);
   if(block!=null){hangStableId=-1;hangStableHits=0;Log.i(TAG,"hang_wait task="+id+" pkg="+pkg+" reason="+block);handler.postDelayed(hangWatch,300);return;}
   if(id!=hangStableId){hangStableId=id;hangStableHits=1;handler.postDelayed(hangWatch,300);return;}
   if(++hangStableHits<2){handler.postDelayed(hangWatch,300);return;}
   acceptHang(id,top.getClass().getField("userId").getInt(top),pkg);
  }catch(Throwable e){Log.w(TAG,"hang_watch_failed",e);handler.postDelayed(hangWatch,300);}
 }
 Object focusedRoot() throws Exception {
  Object service=Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
  return Class.forName("android.app.IActivityTaskManager").getMethod("getFocusedRootTaskInfo").invoke(service);
 }
 ComponentName taskTop(Object task) throws Exception {return (ComponentName)task.getClass().getField("topActivity").get(task);}
 ComponentName taskBase(Object task) throws Exception {return (ComponentName)task.getClass().getField("baseActivity").get(task);}
 /** Android user a running task belongs to; 999 on ColorOS is a cloned app. */
 int taskUser(Object task){
  try{return task.getClass().getField("userId").getInt(task);}
  catch(Throwable e){return android.os.Process.myUid()/100000;}
 }
 int slotUser(WorkbenchSlot s){return s.sourceUserId>=0?s.sourceUserId:android.os.Process.myUid()/100000;}
 boolean isHomeTask(Object task) throws Exception {
  ComponentName top=taskTop(task);
  if(top!=null&&"com.android.launcher".equals(top.getPackageName()))return true;
  Object type=task.getClass().getMethod("getActivityType").invoke(task);
  return type instanceof Integer&&((Integer)type)==2;
 }
 String embedBlock(Object task) throws Exception {
  ComponentName base=taskBase(task),top=taskTop(task);
  if(base==null||top==null)return "no_activity";
  if(!base.getPackageName().equals(top.getPackageName()))return "starting";
  int mode=((Integer)task.getClass().getMethod("getWindowingMode").invoke(task));
  if(mode!=1)return "mode="+mode;
  int id=task.getClass().getField("taskId").getInt(task);
  Intent launcher=host.packageManager().getLaunchIntentForPackage(top.getPackageName());
  if(launcher==null||launcher.getComponent()==null)return "no_launcher";
  if(!Boolean.TRUE.equals(rom.canvas.managerMethod("isAppSupportPocketStudio").invoke(rom.manager,launcher,id)))return "unsupported";
  return null;
 }
 static Rect screenRect(View view){
  int[] loc=new int[2];view.getLocationOnScreen(loc);
  int w=Math.max(1,Math.round(view.getWidth()*view.getScaleX())),h=Math.max(1,Math.round(view.getHeight()*view.getScaleY()));
  return new Rect(loc[0],loc[1],loc[0]+w,loc[1]+h);
 }
 void acceptHang(int task,int user,String pkg){
  for(WorkbenchSlot s:session.slots)if(s.component.getPackageName().equals(pkg)&&slotUser(s)==user){
   finishExistingHang(s,false);return;
  }
  Log.i(TAG,"hang_instance task="+task+" pkg="+pkg+" user="+user+" slots="+session.slots.size());
  hanging=false;syncHangSession();handler.removeCallbacks(hangWatch);handler.removeCallbacks(hangConsume);hangShelf.hide();host.publishState(session.slots.size());
  hangTask=task;hangUser=user;hangConsumeTries=0;Log.i(TAG,"hang_pick task="+task+" pkg="+pkg);
  final int generation=++hangSourceGeneration;final boolean[] finished={false};final long began=SystemClock.uptimeMillis();
  if(hangSourceFrame!=null){hangSourceFrame.recycle();hangSourceFrame=null;}hangSourceTask=-1;

  final Runnable[] attempt={null};
  attempt[0]=()->{
   if(finished[0]||generation!=hangSourceGeneration||host.closing()||hangTask!=task)return;
   pump.worker().post(()->{
   Bitmap frame=null;
   try{
    Object wm=de.robv.android.xposed.XposedHelpers.callStaticMethod(Class.forName("android.view.WindowManagerGlobal"),"getWindowManagerService");
    frame=(Bitmap)de.robv.android.xposed.XposedHelpers.callMethod(wm,"snapshotTaskForRecents",task);
   }catch(Throwable e){Log.w(TAG,"hang_source_capture_failed task="+task,e);}
   final Bitmap captured=frame;
   final boolean presented=HandoffCapture.visibleTaskFrame(captured);
   handler.post(()->{
    if(finished[0]||generation!=hangSourceGeneration||host.closing()||hangTask!=task){if(captured!=null)captured.recycle();return;}
    if(!presented){
     HandoffCapture.recycle(captured);
     handler.postDelayed(attempt[0],80);return;
    }
    finished[0]=true;hangSourceFrame=captured;hangSourceTask=task;
    Log.i(TAG,"hang_source_capture task="+task+" available=true presented=true ms="+(SystemClock.uptimeMillis()-began));ensureHangConsumed();
   });
   });
  };
  attempt[0].run();
  handler.postDelayed(()->{if(!finished[0]&&generation==hangSourceGeneration&&!host.closing()&&hangTask==task){finished[0]=true;Log.w(TAG,"hang_source_capture_timeout task="+task+" pixels_unavailable=true");ensureHangConsumed();}},1200);
 }
 void ensureHangConsumed(){
  if(host.closing()||hangTask<0)return;
  if(host.stopped()||host.backgrounded()){bringWorkbenchForward();scheduleHangRetry();return;}
  hangQuiet=true;consumeHangAdd();hangQuiet=false;
  if(hangTask>=0)scheduleHangRetry();
 }
 void scheduleHangRetry(){
  if(++hangConsumeTries>10){Log.w(TAG,"hang_consume_gave_up task="+hangTask);hangTask=-1;hangUser=-1;pendingHangFront=-1;hangReplace=false;Toast.makeText(host.context(),"未能加入，请再试一次",Toast.LENGTH_SHORT).show();bringWorkbenchForward();return;}
  handler.postDelayed(hangConsume,250);
 }
 void restoreFromHang(){
  if(!hanging)return;
  clearHangReturnGeometry();
  hanging=false;hangReplace=false;syncHangSession();handler.removeCallbacks(hangWatch);hangShelf.hide();host.publishState(session.slots.size());
  Log.i(TAG,"hang_restored");bringWorkbenchForward(host::releaseEntranceCoverWhenDrawn);
 }
 void bringWorkbenchForward(){bringWorkbenchForward(null);}
 void bringWorkbenchForward(Runnable afterRaised){
  bringWorkbenchForward(null,afterRaised);
 }
 private void bringWorkbenchForward(WorkbenchSlot picker,Runnable afterRaised){
  host.withEntranceCover("hang_front",picker==null?null:picker.pickerIconOrigin,()->{
   if(picker!=null&&pendingPickerLaunch!=picker)return;
   try{host.reorderTask(host.taskId(),true);Log.i(TAG,"hang_front container="+host.taskId());}
   catch(Throwable e){
    Log.w(TAG,"hang_front_failed",e);
    try{settleHangContainer();}catch(Throwable fallback){Log.w(TAG,"hang_settle_failed",fallback);host.closeEntranceCover("raise_failed");return;}
   }
   if(afterRaised!=null)afterRaised.run();
  });
 }
 PickerLaunchPolicy.Decision pickerSession(Intent request){
  return PickerLaunchPolicy.session(host.taskId(),host.stateToken(),hangStarted,lastSelectionSession,hanging,android.os.Process.myUid()/100000,
    request.getIntExtra("containerTaskId",-1),request.getLongExtra("instanceToken",0),request.getLongExtra("selectionSession",0),request.getIntExtra("userId",-1));
 }
 boolean selectExistingFromLauncher(Intent request){
  if(host.closing()||!host.initialized())return false;
  PickerLaunchPolicy.Decision decision=pickerSession(request);
  if(decision==PickerLaunchPolicy.Decision.ALREADY_ACCEPTED)return true;
  if(decision!=PickerLaunchPolicy.Decision.ACCEPT)return false;
  long selectionSession=request.getLongExtra("selectionSession",0);int task=request.getIntExtra("selectedTask",-1);
  String pkg=request.getStringExtra("selectedPackage");
  int user=request.getIntExtra("userId",-1);
  for(WorkbenchSlot s:session.slots)if(!s.released&&s.taskId==task&&s.component.getPackageName().equals(pkg)&&slotUser(s)==user){
   if(arbiter.anyActive(InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit())){Toast.makeText(host.context(),"请等待窗口恢复后再选择",Toast.LENGTH_SHORT).show();return true;}
   lastSelectionSession=selectionSession;finishExistingHang(s,true);return true;
  }
  return false;
 }
 boolean launchFromPicker(Intent request){
  if(host.closing()||!host.initialized())return false;
  PickerLaunchPolicy.Decision decision=pickerSession(request);
  if(decision==PickerLaunchPolicy.Decision.ALREADY_ACCEPTED)return true;
  if(decision!=PickerLaunchPolicy.Decision.ACCEPT||pendingPickerLaunch!=null||arbiter.anyActive(InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.PENDING_ENTRANCE.bit()|InteractionArbiter.Kind.LAYOUT_ANIMATION.bit()|InteractionArbiter.Kind.ADD_ANIMATION.bit()))return false;
  Intent launch=request.getParcelableExtra("selectedIntent",Intent.class);
  String pkg=request.getStringExtra("selectedPackage");
  if(launch==null||launch.getComponent()==null||!launch.getComponent().getPackageName().equals(pkg)
    ||!Intent.ACTION_MAIN.equals(launch.getAction())||!launch.hasCategory(Intent.CATEGORY_LAUNCHER)
    ||launch.getData()!=null||launch.getSelector()!=null||launch.getClipData()!=null||launch.hasExtra(Intent.EXTRA_USER))return false;
  int ownerUser=android.os.Process.myUid()/100000;int requestedUser=request.getIntExtra("userId",-1);
  // A clone is the same package in another Android user: the requested user, not the owner,
  // decides which running task is the twin and whether this pick is a duplicate.
  int user=requestedUser>=0?requestedUser:ownerUser;
  String[] current=new String[session.slots.size()];int[] users=new int[session.slots.size()];
  for(int i=0;i<session.slots.size();i++){WorkbenchSlot s=session.slots.get(i);current[i]=s.component.getPackageName();users[i]=slotUser(s);}
  Log.i(TAG,"picker_launch_user package="+pkg+" requested="+requestedUser+" effective="+user+" slots="+session.slots.size()+" replace="+hangReplace);
  if(!PickerLaunchPolicy.newAppForInstance(hanging,ownerUser,requestedUser,session.slots.size(),hangReplace,pkg,current,users))return false;
  // Recheck stale launcher state before reserving a direct-embed selection.

  if(!PickerLaunchPolicy.embedBeforeLaunch(hangReplace,hangReplace?false:readOriginalPlus())){
   Log.i(TAG,"picker_launch_fullscreen_recheck package="+pkg+" session="+hangStarted);return false;
  }
  try{
   WorkbenchSlot replaced=hangReplace?session.slots.get(session.primary):null;
   if(replaced!=null&&replaced.pinned)return false;
   WorkbenchSlot fresh=validatePickerLaunch(launch,replaced,user);if(fresh.sourceUserId<0)fresh.sourceUserId=user;
   Bundle origin=request.getBundleExtra(LauncherPickerOrigin.EXTRA);
   if(replaced!=null&&LauncherPickerOrigin.matches(origin,request.getExtras(),launch)){
    fresh.pickerIconOrigin=origin;
    origin.putInt("previewTask",fresh.sourceTaskId);
    origin.putInt("previewColor",splashColor(launch.getComponent()));
    Log.i(TAG,"picker_window_origin source="+origin.getString("source")+" bounds="+origin.getParcelable("bounds",Rect.class)+" package="+pkg);
    CardMotion.Pose previous=hangReturnPose(replaced);
    if(previous!=null){
     CardSpace space=hangReplacementSpace!=null?hangReplacementSpace:host.cardSpace();
     origin.putFloatArray("previewBox",new float[]{
      space.x+previous.box[0],space.y+previous.box[1],previous.box[2],previous.box[3]});
    }
   }
   // Reserve the first selection before raising the host. Creating a FlexibleTaskView
   // in a stopped Activity could start its task before destination geometry exists.
   lastSelectionSession=request.getLongExtra("selectionSession",0);
   fresh.pickerSelectionSession=lastSelectionSession;
   pendingPickerLaunch=fresh;pendingPickerReplacement=replaced;
   hanging=false;hangReplace=false;hangTask=-1;hangUser=-1;pendingHangFront=-1;syncHangSession();
   handler.removeCallbacks(hangWatch);handler.removeCallbacks(hangConsume);hangShelf.hide();clearHangSourceFrame();host.publishState(session.slots.size());
   pickerLaunchTimeout=()->{
    if(pendingPickerLaunch!=fresh)return;
    pendingPickerLaunch=null;pendingPickerReplacement=null;pickerLaunchTimeout=null;
    host.closeEntranceCover("picker_host_timeout");host.publishState(session.slots.size());
    Log.e(TAG,"picker_launch_failed reason=host_not_foreground package="+pkg);
    Toast.makeText(host.context(),"工作台未能恢复，请重新添加",Toast.LENGTH_LONG).show();
   };
   handler.postDelayed(pickerLaunchTimeout,5000);
   Log.i(TAG,"picker_launch_accepted package="+pkg+" task="+fresh.sourceTaskId+" session="+lastSelectionSession+" replace="+(replaced!=null));
   bringWorkbenchForward(fresh,()->handler.post(()->{
    if(pendingPickerLaunch==fresh)consumePickerLaunch();
   }));
   return true;
  }catch(Throwable e){
   Log.w(TAG,"picker_launch_rejected package="+pkg,e);
   if(pendingPickerLaunch!=null){
    // Ownership was already reserved. Do not also replay the ordinary launch.
    pendingPickerLaunch=null;pendingPickerReplacement=null;
    if(pickerLaunchTimeout!=null){handler.removeCallbacks(pickerLaunchTimeout);pickerLaunchTimeout=null;}
    host.closeEntranceCover("picker_raise_failed");host.publishState(session.slots.size());
    Toast.makeText(host.context(),"工作台未能恢复，请重新添加",Toast.LENGTH_LONG).show();return true;
   }
   return false;
  }
 }
 private int splashColor(ComponentName component){
  Integer cached=splashColors.get(component);
  if(cached!=null)return cached;
  int resolved=Ui.CARD;
  try{
   PackageManager pm=host.packageManager();
   ActivityInfo info=pm.getActivityInfo(component,0);
   Resources.Theme theme=pm.getResourcesForApplication(info.applicationInfo).newTheme();
   theme.applyStyle(info.getThemeResource(),true);
   android.util.TypedValue color=new android.util.TypedValue();
   for(int attr:new int[]{android.R.attr.windowSplashScreenBackground,android.R.attr.windowBackground}){
    if(theme.resolveAttribute(attr,color,true)&&color.type>=android.util.TypedValue.TYPE_FIRST_COLOR_INT
      &&color.type<=android.util.TypedValue.TYPE_LAST_COLOR_INT&&android.graphics.Color.alpha(color.data)==255){resolved=color.data;break;}
   }
  }catch(PackageManager.NameNotFoundException|RuntimeException ignored){}
  splashColors.put(component,resolved);
  return resolved;
 }
 private ActivityManager.RunningTaskInfo findFullscreenTask(String pkg,int user){
  try{
   for(Object value:rom.canvas.tasks()){
    ActivityManager.RunningTaskInfo task=(ActivityManager.RunningTaskInfo)value;
    if(task.baseActivity!=null&&task.baseActivity.getPackageName().equals(pkg)
      &&task.getClass().getField("userId").getInt(task)==user
      &&((Number)task.getClass().getMethod("getWindowingMode").invoke(task)).intValue()==1)return task;
   }
  }catch(Throwable e){Log.w(TAG,"fullscreen_task_lookup_failed pkg="+pkg+" user="+user,e);}
  return null;
 }
 WorkbenchSlot validatePickerLaunch(Intent launch,WorkbenchSlot replaced,int user) throws Exception {
  ComponentName component=launch.getComponent();
  ActivityInfo info=host.packageManager().getActivityInfo(component,0);
  android.content.pm.LauncherApps apps=host.context().getSystemService(android.content.pm.LauncherApps.class);
  // ActivityInfo.enabled reflects the manifest default. Launcher aliases can be enabled per user at runtime.
  if(!info.exported||apps==null||!apps.isActivityEnabled(component,android.os.UserHandle.getUserHandleForUid(user*100000)))
   throw new IllegalArgumentException("桌面入口不可用");
  // Keep an already running external task and its page without querying tasks or validating twice.
  ActivityManager.RunningTaskInfo existing=findFullscreenTask(component.getPackageName(),user);
  WorkbenchSlot fresh=existing!=null?host.validateSourceTask(existing,user):host.validate(component,replaced,user);
  if(fresh.sourceUserId<0)fresh.sourceUserId=user;
  fresh.launchIntent=new Intent(launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);return fresh;
 }
 void consumePickerLaunch(){
  WorkbenchSlot fresh=pendingPickerLaunch;if(fresh==null||host.closing()||host.stopped()||host.backgrounded())return;
  WorkbenchSlot replaced=pendingPickerReplacement;
  pendingPickerLaunch=null;pendingPickerReplacement=null;
  if(pickerLaunchTimeout!=null){handler.removeCallbacks(pickerLaunchTimeout);pickerLaunchTimeout=null;}
  try{
   if(replaced!=null&&(session.slots.isEmpty()||session.slots.get(session.primary)!=replaced||replaced.pinned))throw new IllegalStateException("替换目标已变化");
   hangReplace=replaced!=null;fresh.pickerLaunch=true;fresh.pickerReplacement=hangReplace;
   host.attachTaskEntrance(fresh,replaced!=null,replaced==null,new Intent());
   Log.i(TAG,"picker_launch_embedded_requested slot="+fresh.id+" task="+fresh.sourceTaskId+" container="+host.taskId()+" scenario=2");
  }catch(Throwable e){
   Log.e(TAG,"picker_launch_failed reason=attach",e);host.closeEntranceCover("picker_attach_failed");
   Toast.makeText(host.context(),"未能加入，请重新添加",Toast.LENGTH_LONG).show();
  }finally{hangReplace=false;}
 }
 void finishExistingHang(WorkbenchSlot selected,boolean beforeLaunch){
  clearHangReturnGeometry();
  selected.pickerSelectionSession=hangStarted;
  boolean replacing=hangReplace;hanging=false;hangReplace=false;syncHangSession();
  handler.removeCallbacks(hangWatch);handler.removeCallbacks(hangConsume);hangShelf.hide();
  int index=session.slots.indexOf(selected);boolean promote=!replacing&&index>=0&&index!=session.primary&&!arbiter.anyActive(InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit())&&selected.taskId>=0;
  if(promote)host.queueExistingSwitch(selected,hangStarted);else hangNote=selected.label+" 已在前台启动";
  host.publishState(session.slots.size());
  Log.i(TAG,"hang_existing task="+selected.taskId+" slot="+selected.id+" before_launch="+beforeLaunch+" replace="+replacing+" promote_requested="+promote);
  if(beforeLaunch){
   // The task never received a fullscreen launch: retain its existing embedding.
   host.withEntranceCover("hang_raise",()->{raiseHangContainerNow();host.releaseEntranceCoverWhenDrawn();});
  }else{
   // Non-launcher entrances may already have detached the task. Rebind the SAME
   // task with scenario/container options; Surface reparent alone cannot do that.
   selected.pendingTask=selected.taskId;pendingHangFront=selected.taskId;
   bringWorkbenchForward(()->handler.post(()->{host.restorePendingTasks();host.releaseEntranceCoverWhenDrawn();}));
  }
 }
 void raiseHangContainer(){
  host.withEntranceCover("hang_raise",this::raiseHangContainerNow);
 }
 void raiseHangContainerNow(){
  if(host.closing()||host.finishing())return;
  try{Method method=rom.canvas.viewMethod("setNoNeedStartEmbedded");for(WorkbenchSlot s:session.slots)if(s.surface!=null)method.invoke(s.surface,true);}
  catch(Throwable e){Log.w(TAG,"hang_suppress_failed",e);}
  try{settleHangContainer();}catch(Throwable e){Log.w(TAG,"hang_settle_failed",e);host.closeEntranceCover("raise_failed");}
  if(clearHangSuppress!=null)handler.removeCallbacks(clearHangSuppress);
  clearHangSuppress=()->{clearHangSuppress=null;if(pendingHangFront>=0)return;try{Method method=rom.canvas.viewMethod("setNoNeedStartEmbedded");for(WorkbenchSlot s:session.slots)if(s.surface!=null)method.invoke(s.surface,false);}catch(Throwable e){Log.w(TAG,"hang_suppress_failed",e);}Log.i(TAG,"hang_suppress_cleared");};
  handler.postDelayed(clearHangSuppress,900);
 }
 void settleHangContainer() throws Exception {
  java.util.List<?> tasks=rom.canvas.tasks();
  Class<?> token=Class.forName("android.window.WindowContainerToken"),wct=Class.forName("android.window.WindowContainerTransaction");
  Object tx=wct.getConstructor().newInstance();int container=host.taskId();boolean raised=false;
  for(Object value:tasks){ActivityManager.RunningTaskInfo task=(ActivityManager.RunningTaskInfo)value;boolean child=false;for(WorkbenchSlot s:session.slots)if(!s.released&&s.taskId==task.taskId)child=true;if(!child&&task.taskId!=container)continue;Object t=task.getClass().getField("token").get(task);if(child)wct.getMethod("setAlwaysOnTop",token,boolean.class).invoke(tx,t,false);if(task.taskId==container){wct.getMethod("setHidden",token,boolean.class).invoke(tx,t,false);wct.getMethod("reorder",token,boolean.class).invoke(tx,t,true);raised=true;}}
  if(!raised)throw new IllegalStateException("Missing container "+container);
  Class<?> organizer=Class.forName("android.window.WindowOrganizer");organizer.getMethod("applyTransaction",wct).invoke(organizer.getConstructor().newInstance(),tx);
  Log.i(TAG,"hang_settle container="+container);
 }
 void dismissHang(){if(pickerLaunchTimeout!=null){handler.removeCallbacks(pickerLaunchTimeout);pickerLaunchTimeout=null;}pendingPickerLaunch=null;pendingPickerReplacement=null;hanging=false;hangReplace=false;hangTask=-1;hangUser=-1;hangNote=null;syncHangSession();handler.removeCallbacks(hangWatch);handler.removeCallbacks(hangConsume);hangShelf.hide();clearHangReturnGeometry();}
 void consumeHangAdd(){
  if(host.closing())return;
  if(hangNote!=null){Toast.makeText(host.context(),hangNote,Toast.LENGTH_SHORT).show();hangNote=null;}
  if(hangTask<0||host.stopped()||host.backgrounded())return;
  int id=hangTask,user=hangUser;boolean replace=hangReplace;pendingHangFront=id;
  Intent request=new Intent();request.putExtra("windowdeck_add_task_id",id);request.putExtra("windowdeck_add_user_id",user);request.putExtra("windowdeck_container_task_id",host.taskId());request.putExtra("windowdeck_hang_place",!replace);request.putExtra("windowdeck_hang_replace",replace);
  host.addExistingTask(request,hangStarted);
  if((host.pendingEntrance()!=null&&host.pendingEntrance().sourceTaskId==id)||(replacements.current()!=null&&replacements.current().fresh.sourceTaskId==id)){hangTask=-1;hangUser=-1;hangReplace=false;Log.i(TAG,"hang_consumed task="+id+" replace="+replace);}
  else pendingHangFront=-1;
 }
 void chooseApp(WorkbenchSlot replacing){
  if(host.closing()||!host.initialized()||arbiter.anyActive(InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.REPLACEMENT_RETIRING.bit()))return;
  if(replacing!=null&&replacing.pinned){Toast.makeText(host.context(),"请先取消固定",Toast.LENGTH_SHORT).show();return;}
  if(replacing==null&&session.slots.size()>=Caps.MAX_TASKS){Toast.makeText(host.context(),"最多同时打开五个应用",Toast.LENGTH_SHORT).show();return;}
  Set<String> excluded=new HashSet<>();int selfUser=android.os.Process.myUid()/100000;
  for(WorkbenchSlot s:session.slots)excluded.add(s.component.getPackageName()+"/"+(s.sourceUserId>=0?s.sourceUserId:selfUser));
  host.showNativePicker(excluded,(launch,user)->{
   if(host.closing()||arbiter.anyActive(InteractionArbiter.DRAGGING|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.REPLACEMENT_RETIRING.bit())||(replacing!=null&&replacing.pinned))return;
   try{
    if(host.stopped()||host.backgrounded()||user<0||launch.getComponent()==null)return;
    ComponentName component=launch.getComponent();
    String pkg=component.getPackageName();
    WorkbenchSlot fresh=null;
    ActivityManager.RunningTaskInfo existing=findFullscreenTask(pkg,user);
    if(existing!=null){
     try{fresh=host.validateSourceTask(existing,user);}
     catch(Throwable e){Log.w(TAG,"choose_app_reuse_fallback pkg="+pkg+" task="+existing.taskId,e);}
    }
    if(fresh==null)fresh=host.validate(component,replacing,user);
    // A clone shares its ComponentName with the owner-user install. Left alone the system
    // matches the already embedded twin and simply moves it onto this card, so the second
    // pick looks like a replacement of the first. Force a separate task instead.
    boolean twin=false;
    for(WorkbenchSlot s:session.slots)if(s!=replacing&&s.component.getPackageName().equals(pkg)){twin=true;break;}
    if(fresh.sourceTaskId<0){
     fresh.launchIntent=new Intent(launch).addFlags(twin
       ?Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK
       :Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    fresh.sourceUserId=user;int index=replacing==null?session.slots.size():session.slots.indexOf(replacing);if(index<0)return;
    host.cancelAnimation();
    if(replacing==null){
     WorkbenchSlot prevMain=session.slots.isEmpty()?null:session.slots.get(session.primary);
     session.slots.add(fresh);
     session.onAdd(prevMain,fresh,session.slots.get(session.primary)==fresh);
     host.publishState(session.slots.size());host.updateNaturalBounds();host.createWindow(fresh);host.layoutCards(false);host.refreshStatus();
     Log.i(TAG,"add slot="+fresh.id+" count="+session.slots.size());
    }else{
     clearInPlaceReplaceSource();
     if(index==session.primary){
      inPlaceReplacePose=host.currentPose(replacing);
      inPlaceReplaceFace=hangFace(replacing);
      inPlaceReplaceSpace=host.cardSpace();
      inPlaceReplaceMode=host.effectiveMode();
     }
     prepareReplacement(index,replacing,fresh);
    }
   }catch(IllegalArgumentException e){
    clearInPlaceReplaceSource();
    Log.w(TAG,"choose_app_rejected",e);
    Toast.makeText(host.context(),e.getMessage()!=null?e.getMessage():"无法替换此应用",Toast.LENGTH_SHORT).show();
   }catch(Throwable e){clearInPlaceReplaceSource();host.fail(e);}
  });
 }
 void prepareReplacement(int index,WorkbenchSlot old,WorkbenchSlot fresh){
  prepareReplacement(index,old,fresh,false);
 }
 void prepareReplacement(int index,WorkbenchSlot old,WorkbenchSlot fresh,boolean mainEntrance){
  boolean started=!arbiter.isActive(InteractionArbiter.Kind.RECOVERY)&&!host.closing()&&!host.stopped()&&!host.backgrounded()
    &&replacements.begin(old,fresh,index,session.primary,mainEntrance);
  if(!started&&!mainEntrance)clearInPlaceReplaceSource();
 }
 void commitReplacement(ReplacementController.Run<WorkbenchSlot> run){
 boolean fullscreenSource=run.fresh.taskId==hangSourceTask&&hangSourceFrame!=null
   &&hangSourceFrame.getWidth()<hangSourceFrame.getHeight();
 CardMotion.Pose previousMain=run.mainEntrance&&run.old.taskId!=run.fresh.taskId
   &&run.fresh.sourceTaskId>=0&&run.fresh.sourceTaskId==run.fresh.taskId
   &&(run.fresh.pickerLaunch||fullscreenSource)
   &&hangReplacementSpace!=null&&hangReplacementSpace.same(host.cardSpace())
   &&hangReplacementMode==host.effectiveMode()?hangReturnPose(run.old):null;
 CardMotion.Pose inPlacePose=!run.mainEntrance&&session.slots.indexOf(run.fresh)==session.primary
   &&inPlaceReplaceSpace!=null&&inPlaceReplaceSpace.same(host.cardSpace())
   &&inPlaceReplaceMode==host.effectiveMode()?inPlaceReplacePose:null;
 Bitmap inPlaceFace=!run.mainEntrance?inPlaceReplaceFace:null;
 if(!run.mainEntrance)clearInPlaceReplaceSource();
 run.old.quietDetach=true;host.releaseSlot(run.old);host.clearRecoveryCovers();host.setRecovering(false);
 host.publishState(session.slots.size());host.restoreContainerFocus();
 if(run.mainEntrance){
  boolean previous=hangReplace;hangReplace=true;
  try{
   if(previousMain!=null&&host.poseReplacementArrival(run.old,run.fresh,previousMain,hangReplacementFace,fullscreenSource)){
    Log.i(TAG,"replace_retirement_prepared old_task="+run.old.taskId+" new_task="+run.fresh.taskId+" fullscreen_source="+fullscreenSource);
   }else if(!host.poseScreenArrival(run.fresh,session.slots.size()>1,false,false)){
    host.layoutCards(false);host.closeEntranceCover("replace_no_pose");clearHangSourceFrame();clearHangReturnGeometry();host.focusPrimary("replace_committed");
   }
  }
  finally{hangReplace=previous;}
 }else if(inPlacePose!=null&&host.poseReplacementArrival(run.old,run.fresh,inPlacePose,inPlaceFace,false)){
  host.closeEntranceCover("replace_committed");
  Log.i(TAG,"replace_inplace_arrival_prepared old_task="+run.old.taskId+" new_task="+run.fresh.taskId+" snapshot="+(inPlaceFace!=null));
 }else{host.layoutCards(false);host.closeEntranceCover("replace_committed");host.focusPrimary("replace_committed");}
 Log.i(TAG,"replace_committed slot="+run.fresh.id+" was="+run.old.id+" task="+run.fresh.taskId);
 }
 void restoreReplacement(ReplacementController.Run<WorkbenchSlot> run,String reason){
  if(!run.mainEntrance)clearInPlaceReplaceSource();
  int index=session.slots.indexOf(run.fresh);
  if(index>=0){session.slots.set(index,run.old);session.primary=run.primary;transferCover(run.fresh,run.old);}
  run.fresh.quietDetach=true;host.releaseSlot(run.fresh);host.clearRecoveryCovers();host.setRecovering(false);host.closeEntranceCover("replace_rollback");
  if(run.mainEntrance){clearHangSourceFrame();clearHangReturnGeometry();}
  if(!run.old.released&&!run.old.embedded&&run.old.taskId>=0)run.old.pendingTask=run.old.taskId;
  if(!host.closing()){host.publishState(session.slots.size());host.updateNaturalBounds();host.layoutCards(false);host.refreshStatus();
   if(!host.stopped()&&!host.backgrounded()){host.restorePendingTasks();host.restoreContainerFocus();host.focusPrimary("replace_rollback");}}
  Log.w(TAG,"replace_rollback slot="+run.fresh.id+" was="+run.old.id+" reason="+reason);
 }
 void transferCover(WorkbenchSlot from,WorkbenchSlot to){
  if(from.recoveryCover==null||to.card==null)return;
  RecoveryCover cover=from.recoveryCover;from.card.removeView(cover);from.recoveryCover=null;to.recoveryCover=cover;
  to.card.addView(cover,Math.min(1,to.card.getChildCount()),new FrameLayout.LayoutParams(to.renderBounds.width(),to.renderBounds.height()));
  host.fitSurface(to,to.card.getWidth(),to.card.getHeight());
 }
}
