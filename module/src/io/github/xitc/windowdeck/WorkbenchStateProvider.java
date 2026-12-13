package io.github.xitc.windowdeck;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.util.Log;

/** Narrow cross-process state and handoff bridge for the host and launcher. */
public final class WorkbenchStateProvider extends ContentProvider {
 private final HandoffDiagnostics.Store diagnostics=new HandoffDiagnostics.Store();
 public boolean onCreate(){return true;}
 @Override public Bundle call(String method,String arg,Bundle extras){
  boolean launcher=false,host=false;String[] packages=getContext().getPackageManager().getPackagesForUid(Binder.getCallingUid());
  if(packages!=null)for(String pkg:packages){if("com.android.launcher".equals(pkg))launcher=true;if("com.oplus.pscanvas".equals(pkg))host=true;}
  if(HandoffDiagnostics.EVENT.equals(method)||HandoffDiagnostics.PROBE_RESULT.equals(method)){
   if(launcher!=host){
    String role=launcher?"Launcher":"工作台宿主";
    if(HandoffDiagnostics.EVENT.equals(method))diagnostics.add(role,extras);
    else diagnostics.observe(role,extras);
   }
   return Bundle.EMPTY;
  }
  if(HandoffDiagnostics.START.equals(method)||HandoffDiagnostics.STATUS.equals(method)||HandoffDiagnostics.STOP.equals(method)
    ||HandoffDiagnostics.LIVE_PROBE_START.equals(method)||HandoffDiagnostics.LIVE_PROBE_READ.equals(method))
   return Binder.getCallingUid()==android.os.Process.myUid()?diagnostics.control(method):null;
  android.content.SharedPreferences prefs=getContext().getSharedPreferences("workbench_state",0);
  if("publish".equals(method)){
   if(!host||extras==null)return null;
   int container=extras.getInt("containerTaskId",-1),count=extras.getInt("count",-1);long token=extras.getLong("instanceToken",0);
   if(container<0||count<0||count>Caps.MAX_TASKS)return null;
   if(count==0&&(prefs.getInt("container",-1)!=container||prefs.getLong("token",0)!=token))return null;
   prefs.edit().putInt("container",container).putInt("count",count).putLong("token",token).apply();
   Log.i("WindowDeck","state_published container="+container+" count="+count);return Bundle.EMPTY;
  }
  if(SideWindowSettings.WRITE_RIGHT.equals(method)){
   if(!host||extras==null||!extras.containsKey(SideWindowSettings.RIGHT))return null;
   boolean right=extras.getBoolean(SideWindowSettings.RIGHT);
   if(!SideWindowSettings.saveRight(getContext(),right))return null;
   Bundle answer=new Bundle();answer.putBoolean(SideWindowSettings.RIGHT,right);return answer;
  }
  if(SideWindowSettings.PREF.equals(method)){
   if(!host)return null;
   Bundle answer=new Bundle();answer.putBoolean(SideWindowSettings.PREF,SideWindowSettings.local(getContext()));return answer;
  }
  if(HangPlace.PREF.equals(method)){
   if(!host||getContext()==null)return null;
   Bundle answer=new Bundle();
   answer.putBoolean(HangPlace.PREF,getContext().getSharedPreferences(HangPlace.PREF_FILE,0).getBoolean(HangPlace.PREF,HangPlace.DEFAULT));
   return answer;
  }
  if(MainWindowSettings.WRITE.equals(method)){
   if(!host||extras==null||!extras.containsKey(MainWindowSettings.PREF))return null;
   int value=CardLayout.mainPercent(extras.getInt(MainWindowSettings.PREF));
   if(!getContext().getSharedPreferences(MainWindowSettings.PREF_FILE,0).edit().putInt(MainWindowSettings.PREF,value).commit())return null;
   Bundle answer=new Bundle();answer.putInt(MainWindowSettings.PREF,value);return answer;
  }
  if(MainWindowSettings.PREF.equals(method)){
   if(!host&&!launcher)return null;
   Bundle answer=new Bundle();
   answer.putInt(MainWindowSettings.PREF,MainWindowSettings.local(getContext()));
   answer.putBoolean(SideWindowSettings.RIGHT,SideWindowSettings.rightLocal(getContext()));
   answer.putBoolean(SideWindowSettings.PREF,SideWindowSettings.local(getContext()));
   return answer;
  }
  if(CornerEntrySettings.PREF.equals(method)){
   if(!launcher)return null;
   Bundle answer=new Bundle();answer.putBoolean(CornerEntrySettings.PREF,CornerEntrySettings.local(getContext()));return answer;
  }
  if(!launcher)return null;
  if("add_task".equals(method)){
   if(extras==null)return null;
   int task=extras.getInt("taskId",-1),user=extras.getInt("userId",-1),container=extras.getInt("containerTaskId",-1);
   if(task<0||user<0||container < -1||task==container||(container>=0&&(prefs.getInt("container",-1)!=container||prefs.getInt("count",0)<1||prefs.getInt("count",0)>=Caps.MAX_TASKS)))return null;
   LauncherIngressReceiver.startTask(getContext(),task,user,container,extras,null);return Bundle.EMPTY;
  }
  if(!"state".equals(method))return null;
  Bundle state=new Bundle();state.putInt("container",prefs.getInt("container",-1));state.putInt("count",prefs.getInt("count",0));return state;
 }
 @Override public android.os.ParcelFileDescriptor openFile(Uri uri,String mode) throws java.io.FileNotFoundException {
  if(!"r".equals(mode)||!("/"+WorkbenchWallpaper.PATH).equals(uri.getPath()))throw new java.io.FileNotFoundException();
  boolean allowed=Binder.getCallingUid()==android.os.Process.myUid();
  String[] packages=getContext().getPackageManager().getPackagesForUid(Binder.getCallingUid());
  if(packages!=null)for(String pkg:packages)allowed|="com.android.launcher".equals(pkg)||"com.oplus.pscanvas".equals(pkg);
  if(!allowed)throw new SecurityException("Wallpaper caller not allowed");
  return android.os.ParcelFileDescriptor.open(WorkbenchWallpaper.file(getContext()).getBaseFile(),android.os.ParcelFileDescriptor.MODE_READ_ONLY);
 }
 public Cursor query(Uri uri,String[] projection,String selection,String[] selectionArgs,String sortOrder){return null;}
 public String getType(Uri uri){return null;}
 public Uri insert(Uri uri,ContentValues values){return null;}
 public int delete(Uri uri,String selection,String[] selectionArgs){return 0;}
 public int update(Uri uri,ContentValues values,String selection,String[] selectionArgs){return 0;}
}
