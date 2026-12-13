package io.github.xitc.windowdeck;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

final class WorkbenchLaunch {
 static final String SETTINGS_ACTIVITY="io.github.xitc.windowdeck.MainActivity";
 static final String SELECT_APPS="请选择两个不同的应用。";
 private static final String[] DEFAULT_COMPONENTS={"com.coloros.calculator/com.android.calculator2.Calculator","com.android.settings/.Settings","","",""};

 static String[] selectedComponents(Context context){
  // Match Activity.getPreferences() for both the release and development application IDs.
  String name=new ComponentName(context,SETTINGS_ACTIVITY).getShortClassName();
  if(name.startsWith("."))name=name.substring(1);
  SharedPreferences prefs=context.getSharedPreferences(name,Context.MODE_PRIVATE);
  String[] components=new String[Caps.MAX_TASKS];
  for(int i=0;i<components.length;i++)components[i]=prefs.getString("component"+i,DEFAULT_COMPONENTS[i]);
  return components;
 }

 static String command(String[] components,boolean atomicRotate,boolean resume){
  return command(components,atomicRotate,resume,PaneLayout.LEFT_RIGHT,false,null);
 }

 static String command(String[] components,boolean atomicRotate,boolean resume,int layoutMode,
   boolean shortcutEntrance,int[] sourceBounds){
  if(components==null||components.length<2)return null;
  String[] firstParts=userPart(components[0]),secondParts=userPart(components[1]);
  ComponentName first=ComponentName.unflattenFromString(firstParts[0]),second=ComponentName.unflattenFromString(secondParts[0]);
  // Same package in a different Android user is allowed: that is the 应用分身 twin.
  if(first==null||second==null||(first.getPackageName().equals(second.getPackageName())&&firstParts[1].equals(secondParts[1])))return null;
  int normalizedMode=ShortcutGroup.normalizeLayoutMode(layoutMode);
  StringBuilder cmd=new StringBuilder("am start --user 0 -f ").append(resume?"0x30020000":"0x10008000")
   .append(" -n com.oplus.pscanvas/.canvasmode.canvas.ContainerActivity --ez windowdeck_workbench_v1 true")
   .append(" --ez ").append(AtomicPresentation.EXTRA).append(" ").append(atomicRotate)
   .append(" --ei ").append(ShortcutGroup.EXTRA_LAYOUT_MODE).append(" ").append(normalizedMode);
  if(shortcutEntrance){
   cmd.append(" --ez ").append(ShortcutGroup.EXTRA_SHORTCUT_ENTRANCE).append(" true")
    .append(" --ez ").append(WorkbenchBackdrop.ENTRANCE).append(" true");
   if(sourceBounds!=null&&sourceBounds.length==4){
    cmd.append(" --eia ").append(ShortcutGroup.EXTRA_SOURCE_BOUNDS).append(" ")
     .append(sourceBounds[0]).append(',').append(sourceBounds[1]).append(',')
     .append(sourceBounds[2]).append(',').append(sourceBounds[3]);
   }
  }
  for(int i=0;i<components.length&&i<Caps.MAX_TASKS;i++)if(components[i]!=null&&!components[i].isEmpty())
   cmd.append(" --es windowdeck_app_").append((char)('a'+i)).append(" ").append(quote(components[i]));
  return cmd.toString();
 }

 /** Slot components carry an optional "|<user>" suffix for clones; split it off here. */
 static String[] userPart(String flat){
  if(flat==null)return new String[]{"",String.valueOf(0)};
  int bar=flat.lastIndexOf('|');
  if(bar>=0){try{int u=Integer.parseInt(flat.substring(bar+1));if(u>=0)return new String[]{flat.substring(0,bar),String.valueOf(u)};}catch(Throwable ignored){}}
  return new String[]{flat,String.valueOf(0)};
 }
 static String componentWithUser(ComponentName component,int user){return component.flattenToString()+(user>0?"|"+user:"");}

 static void send(String command,BiConsumer<Boolean,String> completion){
  Handler main=new Handler(Looper.getMainLooper());
  new Thread(()->{
   try{
    Process p=new ProcessBuilder("su","-c",command).redirectErrorStream(true).start();
    if(!p.waitFor(30,TimeUnit.SECONDS)){
     p.destroy();throw new IOException("Root 授权超时，请在管理器中检查本应用权限");
    }
    ByteArrayOutputStream out=new ByteArrayOutputStream();
    try(java.io.InputStream input=p.getInputStream()){
     byte[] buf=new byte[1024];
     int n;while((n=input.read(buf))!=-1)out.write(buf,0,n);
    }
    String result=out.toString("UTF-8");
    boolean success=p.exitValue()==0&&!result.contains("Error");
    String message=success?"启动请求已发送。若未出现工作台，请确认模块已启用并重启 OplusFlexibleWindowUI。":"启动失败："+result;
    main.post(()->completion.accept(success,message));
   }catch(Exception e){
    String message=e instanceof IOException?"无法调用 Root。请在 KernelSU / Magisk 中给“多窗工作台”授予超级用户权限，再点击启动。\n"+e.getMessage():"启动失败："+e.getMessage();
    main.post(()->completion.accept(false,message));
   }
  },"WorkbenchLaunch").start();
 }

 private static String quote(String s){return "'"+s.replace("'","'\\''")+"'";}
 private WorkbenchLaunch(){}
}
