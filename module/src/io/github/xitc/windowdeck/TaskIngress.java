package io.github.xitc.windowdeck;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Root helper: recheck live tasks before creating a container for a gesture or tile. */
public final class TaskIngress {
 private static final String CONTAINER="com.oplus.pscanvas/.canvasmode.canvas.ContainerActivity";

 public static void main(String[] args) throws Exception {
  if(android.os.Process.myUid()!=0)throw new SecurityException("root required");
  if(args.length==1&&"--foreground".equals(args[0])){String source=foreground();if(source!=null)System.out.println(source);return;}
  boolean fromTile=(args.length==3||args.length==4)&&"--tile".equals(args[2]);
  if(args.length!=2&&args.length!=4&&!fromTile)throw new IllegalArgumentException("task/user required");
  int source=Integer.parseInt(args[0]),user=Integer.parseInt(args[1]);
  if(source<0||user<0)throw new IllegalArgumentException("invalid source");
  Object service=Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
  Class<?> api=Class.forName("android.app.IActivityTaskManager");
  List<?> tasks=displayTasks(api,service);
  ActivityManager.RunningTaskInfo sourceInfo=null;
  for(Object value:tasks){
   ActivityManager.RunningTaskInfo task=(ActivityManager.RunningTaskInfo)value;
   // Never replace a container that appeared between gesture release and dispatch.
   if(task.baseActivity!=null&&"com.oplus.pscanvas".equals(task.baseActivity.getPackageName()))throw new IllegalStateException("container already exists");
   if(task.taskId==source)sourceInfo=task;
  }
  if(sourceInfo==null||sourceInfo.baseActivity==null||sourceInfo.topActivity==null||!sourceInfo.baseActivity.getPackageName().equals(sourceInfo.topActivity.getPackageName())||sourceInfo.getClass().getField("userId").getInt(sourceInfo)!=user||((Number)sourceInfo.getClass().getMethod("getWindowingMode").invoke(sourceInfo)).intValue()!=1)throw new IllegalStateException("source changed");
  int rotation=sourceRotation(sourceInfo);
  if(fromTile){
   if(args.length==4){int captured=Integer.parseInt(args[3]);if(captured==1||captured==3)rotation=captured;}
   startTileContainer(api,service,source,user,rotation);
   return;
  }
  ArrayList<String> command=new ArrayList<>(Arrays.asList("am","start","-W","--user","0","-f","0x10000000","-n",CONTAINER,"--ez","windowdeck_workbench_v1","true","--ei","windowdeck_create_source_task",Integer.toString(source),"--ei","windowdeck_create_source_user",Integer.toString(user)));
  if(rotation>=0)command.addAll(Arrays.asList("--ei","windowdeck_source_rotation",Integer.toString(rotation)));
  if(args.length==4){
   long released=Long.parseLong(args[3]);
   if(HandoffDiagnostics.valid(args[2],released))
    command.addAll(Arrays.asList("--es",HandoffDiagnostics.ID,args[2],"--el",HandoffDiagnostics.RELEASED,args[3]));
  }
  Process process=new ProcessBuilder(command).redirectErrorStream(true).start();
  if(!process.waitFor(12,TimeUnit.SECONDS)){process.destroy();throw new IllegalStateException("start timed out");}
  ByteArrayOutputStream output=new ByteArrayOutputStream();byte[] bytes=new byte[1024];int n;
  while((n=process.getInputStream().read(bytes))!=-1)output.write(bytes,0,n);
  String result=output.toString("UTF-8");
  if(process.exitValue()!=0||result.contains("Error:")||!result.contains("Status: ok"))throw new IllegalStateException("start failed: "+result);
  System.out.println("WindowDeck created from task="+source);
 }

 private static void startTileContainer(Class<?> api,Object service,int source,int user,int rotation) throws Exception {
  Intent intent=new Intent().setComponent(ComponentName.unflattenFromString(CONTAINER))
   .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
   .putExtra("windowdeck_workbench_v1",true)
   .putExtra("windowdeck_create_source_task",source)
   .putExtra("windowdeck_create_source_user",user)
   .putExtra(LauncherIngressReceiver.FROM_TILE,true);
  if(rotation>=0)intent.putExtra("windowdeck_source_rotation",rotation);
  ActivityOptions options=ActivityOptions.makeBasic();
  // The shell command cannot pass this option. Supply it before WM creates the host window.
  TaskFrontBinder.disableStartingWindow(options);
  Object wait=api.getMethod("startActivityAndWait",Class.forName("android.app.IApplicationThread"),
   String.class,String.class,Intent.class,String.class,IBinder.class,String.class,int.class,int.class,
   Class.forName("android.app.ProfilerInfo"),Bundle.class,int.class)
   .invoke(service,null,"com.android.shell",null,intent,null,null,null,0,0,null,options.toBundle(),0);
  int result=wait.getClass().getField("result").getInt(wait);
  boolean timeout=wait.getClass().getField("timeout").getBoolean(wait);
  if(timeout||!TransitionPolicy.startAccepted(result))
   throw new IllegalStateException("tile container start failed: result="+result+" timeout="+timeout);
  android.util.Log.i("WindowDeck","tile_container_started source="+source+" result="+result+" starting_window=false");
 }

 private static List<?> displayTasks(Class<?> api,Object service) throws Exception {
  return (List<?>)api.getMethod("getTasks",int.class,boolean.class,boolean.class,int.class).invoke(service,100,false,true,0);
 }

 /** Read only. The tile calls this before putting its own activity on top. */
 static String foreground() throws Exception {
  Object service=Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
  Class<?> api=Class.forName("android.app.IActivityTaskManager");
  List<?> tasks=displayTasks(api,service);
  Object root=api.getMethod("getFocusedRootTaskInfo").invoke(service);
  if(root==null||tasks.isEmpty())return null;
  Class<?> rootType=root.getClass();
  if(rootType.getField("displayId").getInt(root)!=0)return null;
  ActivityManager.RunningTaskInfo source=(ActivityManager.RunningTaskInfo)tasks.get(0);
  ComponentName top=source.topActivity,base=source.baseActivity;
  if(top==null||base==null||!top.equals(rootType.getField("topActivity").get(root)))return null;
  int rootId=rootType.getField("taskId").getInt(root);
  if(source.taskId!=rootId&&!containsTask((int[])rootType.getField("childTaskIds").get(root),source.taskId))return null;
  Class<?> sourceType=source.getClass();
  if(!base.getPackageName().equals(top.getPackageName())||ModulePackages.isModule(top.getPackageName())
    ||"com.android.launcher".equals(top.getPackageName())||"com.android.systemui".equals(top.getPackageName())
    ||"com.oplus.pscanvas".equals(top.getPackageName())
    ||((Number)sourceType.getMethod("getActivityType").invoke(source)).intValue()!=1
    ||((Number)sourceType.getMethod("getWindowingMode").invoke(source)).intValue()!=1)return null;
  int container=-1;
  for(Object value:tasks){
   ActivityManager.RunningTaskInfo task=(ActivityManager.RunningTaskInfo)value;
   if(task.baseActivity==null||!"com.oplus.pscanvas".equals(task.baseActivity.getPackageName()))continue;
   if(container>=0)return null;
   container=task.taskId;
  }
  int user=sourceType.getField("userId").getInt(source);
  return source.taskId>=0&&user>=0?"WindowDeck foreground "+source.taskId+" "+user+" "+container+" "+sourceRotation(source):null;
 }

 private static int sourceRotation(ActivityManager.RunningTaskInfo info){
  int rotation=TaskIdentityController.taskRotation(info);
  if(rotation>=0&&rotation<=3)return rotation;
  android.graphics.Rect bounds=TaskIdentityController.taskBounds(info);
  return bounds!=null&&bounds.width()>bounds.height()?1:-1;
 }

 private static boolean containsTask(int[] children,int id){
  if(children!=null)for(int child:children)if(child==id)return true;
  return false;
 }
}
