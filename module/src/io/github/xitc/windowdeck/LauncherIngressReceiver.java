package io.github.xitc.windowdeck;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Only the real launcher may request the existing task handoff. */
public final class LauncherIngressReceiver extends BroadcastReceiver {
 private static final java.util.concurrent.atomic.AtomicBoolean BUSY=new java.util.concurrent.atomic.AtomicBoolean();
 static final String ACTION=(BuildIdentity.APPLICATION_ID+".ADD_EXISTING_TASK");
 static final String STATE=(BuildIdentity.APPLICATION_ID+".WORKBENCH_STATE");
 static final String FROM_TILE="windowdeck_from_tile";
 static final int TILE_ACCEPTED=1;
 @Override public void onReceive(Context context,Intent intent){
  if(intent==null)return;
  int uid=getSentFromUid();boolean launcher=false,host=false;
  String[] packages=context.getPackageManager().getPackagesForUid(uid);
  if(packages!=null)for(String pkg:packages){if("com.android.launcher".equals(pkg))launcher=true;if("com.oplus.pscanvas".equals(pkg))host=true;}
  if(STATE.equals(intent.getAction())){
   if(!host){Log.w("WindowDeck","state_sender_denied uid="+uid);return;}
   int container=intent.getIntExtra("containerTaskId",-1),count=intent.getIntExtra("count",-1);long token=intent.getLongExtra("instanceToken",0);
   if(container<0||count<0||count>Caps.MAX_TASKS)return;
   android.content.SharedPreferences prefs=context.getSharedPreferences("workbench_state",0);
   if(count==0&&(prefs.getInt("container",-1)!=container||prefs.getLong("token",0)!=token))return;
   prefs.edit().putInt("container",container).putInt("count",count).putLong("token",token).apply();
   Log.i("WindowDeck","state_broadcast_received container="+container+" count="+count);
   return;
  }
  if(!ACTION.equals(intent.getAction()))return;
  if(!launcher){Log.w("WindowDeck","launcher_ingress_denied uid="+uid);return;}
  int task=intent.getIntExtra("taskId",-1),user=intent.getIntExtra("userId",-1),container=intent.getIntExtra("containerTaskId",-1);
  if(task<0||user<0||container < -1||task==container)return;
  final PendingResult pending=goAsync();startTask(context,task,user,container,intent.getExtras(),pending::finish);
 }
 static String rootHelper(Context context,Class<?> type) throws IOException {
  String apk=context.getPackageCodePath();
  if(!apk.matches("/data/app/[A-Za-z0-9_~=/+.-]+/base\\.apk"))throw new IOException("unexpected apk path");
  return "CLASSPATH="+apk+" app_process /system/bin "+type.getName();
 }
 static String readCommandOutput(Process process) throws IOException {
  java.io.ByteArrayOutputStream output=new java.io.ByteArrayOutputStream();
  try(java.io.InputStream input=process.getInputStream()){
   byte[] buffer=new byte[1024];
   int count;while((count=input.read(buffer))!=-1)output.write(buffer,0,count);
  }
  return output.toString("UTF-8");
 }
 private static void createWorkbench(Context context,int task,int user,String launchArgs) throws Exception {
  Process process=new ProcessBuilder("su","-c",rootHelper(context,TaskIngress.class)+" "+task+" "+user+launchArgs).redirectErrorStream(true).start();
  if(!process.waitFor(15,TimeUnit.SECONDS)&&process.isAlive()){process.destroy();throw new IOException("create workbench timed out");}
  if(process.exitValue()!=0)throw new IOException("create workbench exit="+process.exitValue());
  Log.i("WindowDeck","launcher_ingress_created source="+task);
 }
 static void startTask(Context context,int task,int user,int container,android.os.Bundle request,Runnable done){
  startTask(context,task,user,container,request,done,null);
 }
 static void startFromTile(Context context,int task,int user,int container,Consumer<Boolean> result){
  startFromTile(context,task,user,container,-1,result);
 }
 static void startFromTile(Context context,int task,int user,int container,int sourceRotation,Consumer<Boolean> result){
  android.os.Bundle extras=null;
  if(sourceRotation>=0){extras=new android.os.Bundle();extras.putInt("sourceRotation",sourceRotation);}
  startTask(context,task,user,container,extras,null,result);
 }
 private static void startTask(Context context,int task,int user,int container,android.os.Bundle request,Runnable done,Consumer<Boolean> tileResult){
  String diagnosticId=request==null?null:request.getString(HandoffDiagnostics.ID);
  long released=request==null?0:request.getLong(HandoffDiagnostics.RELEASED);
  int sourceRotation=request==null?-1:request.getInt("sourceRotation",request.getInt("windowdeck_source_rotation",-1));
  boolean traced=HandoffDiagnostics.valid(diagnosticId,released);
  if(!BUSY.compareAndSet(false,true)){if(done!=null)done.run();if(tileResult!=null)tileResult.accept(false);return;}
  new Thread(()->{
   long started=android.os.SystemClock.uptimeMillis();
   boolean success=false;
   try{
    if(container<0){
     String launchArgs=tileResult!=null?" --tile "+sourceRotation:traced?" "+diagnosticId+" "+released:"";
     createWorkbench(context,task,user,launchArgs);
     success=true;
     return;
    }
    // Deliver to the live container. Starting ContainerActivity from outside can
    // create a second task, whose empty instance then replaces the real one.
    String command="am broadcast --user 0 --receiver-foreground -a "+BuildIdentity.APPLICATION_ID+".ADD_TO_LIVE_WORKBENCH -p com.oplus.pscanvas --ei windowdeck_add_task_id "+task+" --ei windowdeck_add_user_id "+user+" --ei windowdeck_container_task_id "+container;
    if(sourceRotation>=0)command+=" --ei windowdeck_source_rotation "+sourceRotation;
    if(traced)command+=" --es "+HandoffDiagnostics.ID+" "+diagnosticId+" --el "+HandoffDiagnostics.RELEASED+" "+released;
    if(tileResult!=null)command+=" --ez "+FROM_TILE+" true";
    Process process=new ProcessBuilder("su","-c",command).redirectErrorStream(true).start();
    if(!process.waitFor(12,TimeUnit.SECONDS)&&process.isAlive()){process.destroy();throw new IOException("am start timed out");}
    if(process.exitValue()!=0)throw new IOException("am broadcast exit="+process.exitValue());
    if(tileResult!=null){
     String reply=readCommandOutput(process);
     if(!java.util.Arrays.asList(reply.split("\\R")).contains("Broadcast completed: result="+TILE_ACCEPTED))
      throw new IOException("tile source rejected");
    }
    long added=android.os.SystemClock.uptimeMillis();
    Process front=new ProcessBuilder("su","-c",rootHelper(context,TaskFront.class)+" "+container+" "+task).redirectErrorStream(true).start();
    if(!front.waitFor(12,TimeUnit.SECONDS)&&front.isAlive()){front.destroy();throw new IOException("task front timed out");}
    if(front.exitValue()!=0)throw new IOException("task front exit="+front.exitValue());
    long fronted=android.os.SystemClock.uptimeMillis();
    // This path is used only when direct launcher dispatch is unavailable. It owns both fronting
    // and reveal because the failed direct attempt may not have raised the container.
    Log.i("WindowDeck","launcher_ingress_sent task="+task+" container="+container+" front=true add_ms="+(added-started)+" front_ms="+(fronted-added)+" total_ms="+(fronted-started));
    success=true;
   }catch(Exception e){Log.e("WindowDeck","launcher_ingress_failed task="+task,e);}
   finally{BUSY.set(false);if(done!=null)done.run();if(tileResult!=null)tileResult.accept(success);}
  },"WindowDeckIngress").start();
 }
}
