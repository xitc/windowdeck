package io.github.xitc.windowdeck;

import android.app.ActivityManager;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.view.SurfaceControl;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.*;

/** Optional host-side WCT contract; no system or application-process hooks. */
final class ImeTaskResize {
 interface Ready {void accept(int syncId,SurfaceControl.Transaction transaction,Runnable clearOverrides);}
 private final CanvasBinding rom;
 private final Class<?> wct,tokenClass;
 private final Field launchBounds,taskToken;
 private final Object organizer;
 private final Method apply,bounds,screen,smallest;
 private final Object controller;
 private final Class<?> callbackStub;
 private final Method applySync;
 ImeTaskResize(CanvasBinding rom)throws Exception{
  this.rom=rom;
  tokenClass=Class.forName("android.window.WindowContainerToken");
  wct=Class.forName("android.window.WindowContainerTransaction");
  Class<?> api=Class.forName("android.window.WindowOrganizer");
  organizer=api.getConstructor().newInstance();apply=api.getMethod("applyTransaction",wct);
  bounds=wct.getMethod("setBounds",tokenClass,Rect.class);
  screen=wct.getMethod("setScreenSizeDp",tokenClass,int.class,int.class);
  smallest=wct.getMethod("setSmallestScreenWidthDp",tokenClass,int.class);
  launchBounds=rom.canvas.optionalViewField("mLaunchBounds");
  taskToken=rom.canvas.optionalViewField("mTaskToken");
  Method getController=api.getDeclaredMethod("getWindowOrganizerController");getController.setAccessible(true);
  controller=getController.invoke(null);
  Class<?> callback=Class.forName("android.window.IWindowContainerTransactionCallback");
  callbackStub=Class.forName("android.window.IWindowContainerTransactionCallback$Stub");
  applySync=Class.forName("android.window.IWindowOrganizerController").getMethod("applySyncTransaction",wct,callback);
 }
 ActivityManager.RunningTaskInfo info(WorkbenchSlot s)throws Exception{
  Object value=rom.canvas.taskInfo.get(s.surface);
  if(!(value instanceof ActivityManager.RunningTaskInfo))throw new IllegalStateException("missing task");
  ActivityManager.RunningTaskInfo info=(ActivityManager.RunningTaskInfo)value;
  if(info.taskId!=s.taskId||s.released)throw new IllegalStateException("stale task");
  return info;
 }
 Configuration config(WorkbenchSlot s)throws Exception{
  Object task=info(s);
  return new Configuration((Configuration)task.getClass().getField("configuration").get(task));
 }
 void resize(WorkbenchSlot s,Rect target,Configuration keep,boolean setBounds)throws Exception{
  resize(s,target,keep,setBounds,null);
 }
 void resize(WorkbenchSlot s,Rect target,Configuration keep,boolean setBounds,
             Ready ready)throws Exception{
  Object task=info(s),token=task.getClass().getField("token").get(task);
  Object nativeToken=taskToken.get(s.surface);
  Method binder=tokenClass.getMethod("asBinder");
  if(token==null||nativeToken==null||!binder.invoke(token).equals(binder.invoke(nativeToken)))
   throw new IllegalStateException("task token changed");
  if(setBounds&&!EmbeddedTaskGuard.mayReparent(s.surface,s.taskId,(SurfaceControl)rom.taskLeash.get(s.surface))){
   if(keep!=null)throw new IllegalStateException("task no longer owned by this container");
   setBounds=false; // A detached task belongs to WM; only release our dp overrides.
  }
  Object tx=wct.getConstructor().newInstance();
  if(setBounds)bounds.invoke(tx,token,new Rect(target));
  // Return these dp fields to system derivation. TaskInfo does not expose any
  // earlier caller's requested overrides; the trial does not claim to restore those.
  screen.invoke(tx,token,keep==null?0:keep.screenWidthDp,keep==null?0:keep.screenHeightDp);
  smallest.invoke(tx,token,keep==null?0:keep.smallestScreenWidthDp);
  if(ready==null)apply.invoke(organizer,tx);
  else{
   if(!setBounds)throw new IllegalStateException("sync resize requires embedded ownership");
   // Same-version AIDL contract: transaction 1, int syncId, typed Transaction.
   // Never make a WMS call on this Binder thread; the consumer only posts to UI.
   Binder callbackBinder=new Binder(){
    @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags)throws RemoteException{
     if(code==IBinder.INTERFACE_TRANSACTION){if(reply!=null)reply.writeString("android.window.IWindowContainerTransactionCallback");return true;}
     if(code!=IBinder.FIRST_CALL_TRANSACTION)return super.onTransact(code,data,reply,flags);
     if(Binder.getCallingUid()!=1000)throw new SecurityException("WMS callback required");
     data.enforceInterface("android.window.IWindowContainerTransactionCallback");
     int id=data.readInt();SurfaceControl.Transaction transaction=data.readTypedObject(SurfaceControl.Transaction.CREATOR);
     data.enforceNoDataAvail();
     if(transaction!=null)ready.accept(id,transaction,()->{
      try{
       Object cleanup=wct.getConstructor().newInstance();
       screen.invoke(cleanup,token,0,0);smallest.invoke(cleanup,token,0);apply.invoke(organizer,cleanup);
      }catch(Exception failure){android.util.Log.w("WindowDeck","ime_sync_late_override_cleanup_failed",failure);}
     });
     return true;
    }
   };
   Object callback=callbackStub.getMethod("asInterface",IBinder.class).invoke(null,callbackBinder);
   applySync.invoke(controller,tx,callback);
  }
  if(setBounds){launchBounds.set(s.surface,new Rect(target));s.resizedBounds.set(target);s.resizedTask=s.taskId;}
 }
 static boolean sameResources(Configuration a,Configuration b){
  return a.screenWidthDp==b.screenWidthDp&&a.screenHeightDp==b.screenHeightDp
   &&a.smallestScreenWidthDp==b.smallestScreenWidthDp&&a.densityDpi==b.densityDpi&&a.orientation==b.orientation;
 }
 static boolean portrait(ActivityManager.RunningTaskInfo task){
  try{return ((Configuration)task.getClass().getField("configuration").get(task)).orientation==Configuration.ORIENTATION_PORTRAIT;}
  catch(Exception unavailable){return false;}
 }
}
