package io.github.xitc.windowdeck;

import android.app.BroadcastOptions;
import android.content.*;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import de.robv.android.xposed.*;

/** Current host -> launcher state. Does not require starting the module APK. */
final class LiveWorkbenchState {
 static final String UPDATE=(BuildIdentity.APPLICATION_ID+".LIVE_WORKBENCH_STATE");
 static final String QUERY=(BuildIdentity.APPLICATION_ID+".QUERY_LIVE_WORKBENCH");
 private static boolean registered;
 private static volatile Bundle latest;
 private static final DockSwipe dockSwipe=new DockSwipe();
 private static Context launcher;
 static void dockInput(android.view.MotionEvent event,java.util.concurrent.Callable<int[]> display) throws Exception {
  if(launcher==null)return;
  if(!dockSwipe.tracking()&&(event.getActionMasked()!=0||latest==null||!latest.getBoolean("dock")))return;
  dockSwipe.observe(launcher,event,display.call(),latest);
 }
 static boolean holdDockMove(android.view.MotionEvent event,Object consumer,CornerGestureContract contract) throws Exception {
  return dockSwipe.holdMove(event,latest,consumer,contract);
 }
 static android.view.MotionEvent dockHomeEvent(android.view.MotionEvent event,Object consumer){
  return dockSwipe.homeEvent(event,consumer);
 }
 static boolean dockRelease(android.view.MotionEvent event){
  return dockSwipe.released(event);
 }
 static boolean finishDockSwipe(int task){
  return dockSwipe.finish(launcher,task,latest);
 }
 static void installLauncher(){
  XposedHelpers.findAndHookMethod(android.app.Application.class,"attach",Context.class,new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){register((Context)p.args[0]);}
  });
 }
 private static void accept(Bundle state){
  if(state==null)return;
  int container=state.getInt("containerTaskId",-1),count=state.getInt("count",-1);
  if(container<0||count<0||count>Caps.MAX_TASKS)return;
  if(count==0&&(latest==null||latest.getInt("containerTaskId",-1)!=container||latest.getLong("instanceToken")!=state.getLong("instanceToken")))return;
  Bundle received=new Bundle(state);received.putLong("receivedAt",android.os.SystemClock.uptimeMillis());latest=received;
  Log.i("WindowDeck","live_state_received container="+container+" count="+count);
 }
 /** Container and count already pushed by the host, or null when no broadcast has arrived. */
 static int[] published(){
  Bundle state=latest;if(state==null)return null;
  return new int[]{state.getInt("containerTaskId",-1),state.getInt("count",0)};
 }
 /** A retired single-window host can leave GestureState pointing at its old task. */
 static int retiredSource(int container){
  Bundle state=latest;
  if(state==null||container<0||state.getInt("containerTaskId",-1)!=container||state.getInt("count",-1)!=0
    ||android.os.SystemClock.uptimeMillis()-state.getLong("receivedAt")>=MotionSpec.COVER_TIMEOUT_MS*2)return -1;
  int[] tasks=state.getIntArray("tasks");
  return tasks!=null&&tasks.length==1&&tasks[0]!=container?tasks[0]:-1;
 }
 static SwipeMembership swipeMembership(){
  Bundle state=latest;
  if(state==null||state.getInt("count",0)<=0)return null;
  return new SwipeMembership(state.getInt("containerTaskId",-1),state.getInt("userId",-1),state.getStringArray("packages"),state.getIntArray("users"),state.getIntArray("tasks"));
 }
 static void register(Context context){
  if(context!=null)try{CornerEntrySettings.register(context,CornerSwipeHook::settingChanged);}catch(Exception e){Log.w("WindowDeck","corner_entry_observer_failed",e);}
  if(context!=null)CandidateProbe.warm(context);
  if(registered)return;
  Context app=context.getApplicationContext();if(app==null)app=context;
  launcher=app;
  Handler main=new Handler(Looper.getMainLooper());
  app.registerReceiver(new BroadcastReceiver(){public void onReceive(Context c,Intent intent){
   String[] packages=c.getPackageManager().getPackagesForUid(getSentFromUid());
   if(packages!=null)for(String pkg:packages)if("com.oplus.pscanvas".equals(pkg)){accept(intent.getExtras());return;}
   Log.w("WindowDeck","live_state_sender_denied uid="+getSentFromUid());
  }},new IntentFilter(UPDATE),null,main,Context.RECEIVER_EXPORTED);
  app.registerReceiver(new BroadcastReceiver(){
   @Override public void onReceive(Context c,Intent intent){
    if(!BuildIdentity.APPLICATION_ID.equals(getSentFromPackage())||!isOrderedBroadcast())return;
    try{setResult(1,TaskIngress.foreground(),null);}
    catch(Exception e){Log.w("WindowDeck","launcher_tile_foreground_unavailable",e);}
   }
  },new IntentFilter(WorkbenchTile.QUERY_FOREGROUND),null,main,Context.RECEIVER_EXPORTED);
  registered=true;
  BroadcastOptions options=BroadcastOptions.makeBasic();options.setShareIdentityEnabled(true);
  app.sendOrderedBroadcast(new Intent(QUERY).setPackage("com.oplus.pscanvas").addFlags(Intent.FLAG_RECEIVER_FOREGROUND),null,options.toBundle(),new BroadcastReceiver(){
   public void onReceive(Context c,Intent intent){if(getResultCode()==1)accept(getResultExtras(false));}
  },main,0,null,null);
 }
 static Bundle state(int container){
  if(latest==null||latest.getInt("containerTaskId",-1)!=container)return null;
  Bundle state=new Bundle();state.putInt("container",container);state.putInt("count",latest.getInt("count",0));return state;
 }
 static Bundle existing(String pkg,int user){
  Bundle state=latest;if(state==null)return null;
  int task=ExistingAppPolicy.taskForInstance(state.getBoolean("hanging"),state.getInt("userId",-1),user,pkg,
    state.getStringArray("packages"),state.getIntArray("users"),state.getIntArray("tasks"));
  if(task<0)return null;
  Bundle result=new Bundle(state);result.putInt("selectedTask",task);result.putString("selectedPackage",pkg);return result;
 }
 static int diagnosticTask(String pkg,int user){
  Bundle state=latest;
  if(state==null||state.getInt("count",0)<=0)return -1;
  return ExistingAppPolicy.findTaskForInstance(state.getInt("userId",-1),user,pkg,
    state.getStringArray("packages"),state.getIntArray("users"),state.getIntArray("tasks"));
 }
 static PickerLaunchPolicy.Retry pickerRetry(ComponentName component,int user){
  Bundle state=latest;
  if(state==null||state.getInt("count",0)<=0||state.getInt("userId",-1)!=user)return null;
  return PickerLaunchPolicy.pickerRetry(state.getBoolean("hanging"),state.getInt("containerTaskId",-1),
    state.getLong("instanceToken"),state.getLong("selectionSession"),user,component.flattenToString());
 }
 static int consumedPickerTask(PickerLaunchPolicy.Retry retry){
  Bundle state=latest;
  if(state==null||state.getInt("userId",-1)!=retry.user)return -1;
  return retry.consumedTask(state.getInt("containerTaskId",-1),state.getLong("instanceToken"),state.getInt("count",0),
    state.getIntArray("tasks"),state.getIntArray("users"),state.getLongArray(PickerLaunchPolicy.PICKER_SESSIONS),
    state.getStringArray(PickerLaunchPolicy.PICKER_COMPONENTS));
 }
 static Bundle replacementSession(){
  Bundle state=latest;
  return state!=null&&state.getBoolean("hanging")&&state.getBoolean("replacing")
    &&state.getBoolean(PickerLaunchPolicy.EMBED_BEFORE_LAUNCH)?state:null;
 }
 static Bundle launch(String pkg,int user){
  Bundle state=latest;if(state==null||!PickerLaunchPolicy.newAppForInstance(state.getBoolean("hanging"),state.getInt("userId",-1),user,
    state.getInt("count",0),state.getBoolean("replacing"),pkg,state.getStringArray("packages"),state.getIntArray("users")))return null;
  if(!state.getBoolean(PickerLaunchPolicy.EMBED_BEFORE_LAUNCH,false)){
   Log.i("WindowDeck","picker_launch_fullscreen package="+pkg+" session="+state.getLong("selectionSession"));return null;
  }
  // The workbench state already carries a "userId" of its own; the selected app's user must
  // replace it, or every pick is resolved against the owner install.
  Bundle result=new Bundle(state);result.putString("selectedPackage",pkg);result.putInt("userId",user);return result;
 }
 static void publish(Context context,Bundle state){
  BroadcastOptions options=BroadcastOptions.makeBasic();options.setShareIdentityEnabled(true);
  context.sendBroadcast(new Intent(UPDATE).setPackage("com.android.launcher").addFlags(Intent.FLAG_RECEIVER_FOREGROUND).putExtras(state),null,options.toBundle());
  Bundle videoState=new Bundle(state);
  videoState.remove(PickerLaunchPolicy.PICKER_SESSIONS);videoState.remove(PickerLaunchPolicy.PICKER_COMPONENTS);
  for(String pkg:new String[]{"tv.acfundanmaku.video","com.google.android.youtube"})
   context.sendBroadcast(new Intent(UPDATE).setPackage(pkg).addFlags(Intent.FLAG_RECEIVER_FOREGROUND).putExtras(videoState),null,options.toBundle());
 }
}
