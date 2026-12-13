package io.github.xitc.windowdeck;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Picture;
import android.graphics.Rect;
import android.util.Log;
import android.view.SurfaceControl;
import de.robv.android.xposed.XposedHelpers;

/** Stateless display/task capture, rotation query, and pixel-probe helpers for handoff covers. */
final class HandoffCapture {
 private static final String TAG="WindowDeck";

 private HandoffCapture(){}

 /** Android 17 moved the privileged capture API from ScreenCapture to ScreenCaptureInternal. */
 static int captureRotation(Context context) throws Exception {
  int displayId=context.getDisplay().getDisplayId();
  if(displayId==0){
   Object wm=XposedHelpers.callStaticMethod(Class.forName("android.view.WindowManagerGlobal"),"getWindowManagerService");
   return (Integer)XposedHelpers.callMethod(wm,"getDefaultDisplayRotation");
  }
  Object global=XposedHelpers.callStaticMethod(Class.forName("android.hardware.display.DisplayManagerGlobal"),"getInstance");
  Object info=XposedHelpers.callMethod(global,"getDisplayInfo",displayId);
  return XposedHelpers.getIntField(info,"rotation");
 }

 static Bitmap captureNow(Context context){
  try{return captureDisplay(context.getDisplay().getDisplayId());}
  catch(Throwable e){Log.w(TAG,"handoff_cover_capture_failed",e);return null;}
 }

 /** The display id is resolved on the main thread. The capture itself can run in the background. */
 static Bitmap captureNow(int displayId){return captureDisplay(displayId);}

 static Bitmap captureNow(int displayId,SurfaceControl exclude){return captureDisplay(displayId,exclude);}

 private static Bitmap captureDisplay(int displayId){return captureDisplay(displayId,null);}

 private static Bitmap captureDisplay(int displayId,SurfaceControl exclude){
  try{
   Class<?> capture=Class.forName("android.window.ScreenCaptureInternal");
   Object builder=XposedHelpers.newInstance(Class.forName("android.window.ScreenCaptureInternal$CaptureArgs$Builder"));
   if(exclude!=null)XposedHelpers.callMethod(builder,"setExcludeLayers",(Object)new SurfaceControl[]{exclude});
   Object args=XposedHelpers.callMethod(builder,"build");
   Object listener=XposedHelpers.callStaticMethod(capture,"createSyncCaptureListener");
   Object wm=XposedHelpers.callStaticMethod(Class.forName("android.view.WindowManagerGlobal"),"getWindowManagerService");
   XposedHelpers.callMethod(wm,"captureDisplay",displayId,args,listener);
   Object buffer=XposedHelpers.callMethod(listener,"getBuffer");
   if(buffer==null)return null;
   return (Bitmap)XposedHelpers.callMethod(buffer,"asBitmap");
  }catch(Throwable e){Log.w(TAG,"handoff_cover_capture_failed",e);return null;}
 }

 static boolean usable(Bitmap bitmap){
  return bitmap!=null&&!bitmap.isRecycled()&&bitmap.getWidth()>0&&bitmap.getHeight()>0;
 }

 static void recycle(Bitmap bitmap){if(bitmap!=null&&!bitmap.isRecycled())bitmap.recycle();}

 /** Opaque pixels that are neither a black buffer nor a near-white rotation buffer. */
 static boolean coverFrame(Bitmap bitmap){
  int[] pixels=sample(bitmap);
  return TaskSurfaceEvidence.presented(pixels)&&!TaskSurfaceEvidence.washed(pixels);
 }

 // Copy the same nine pixels, without reading a full display buffer back to the CPU.
 static boolean hangCoverFrame(Bitmap bitmap){
  if(!usable(bitmap)||bitmap.getConfig()!=Bitmap.Config.HARDWARE)return coverFrame(bitmap);
  Picture picture=new Picture();
  Canvas recording=picture.beginRecording(3,3);
  Rect src=new Rect(),dst=new Rect();
  try{
   for(int y=0;y<3;y++)for(int x=0;x<3;x++){
    int sx=bitmap.getWidth()*(x+1)/4,sy=bitmap.getHeight()*(y+1)/4;
    src.set(sx,sy,sx+1,sy+1);dst.set(x,y,x+1,y+1);
    recording.drawBitmap(bitmap,src,dst,null);
   }
  }finally{picture.endRecording();}
  Bitmap probe=null;
  try{
   probe=Bitmap.createBitmap(picture,3,3,Bitmap.Config.ARGB_8888);
   int[] pixels=new int[9];probe.getPixels(pixels,0,3,0,0,3,3);
   return TaskSurfaceEvidence.presented(pixels)&&!TaskSurfaceEvidence.washed(pixels);
  }catch(RuntimeException e){return coverFrame(bitmap);}
  finally{recycle(probe);}
 }

 static boolean taskFrame(Bitmap bitmap){return TaskSurfaceEvidence.opaqueSnapshot(sample(bitmap));}

 static boolean visibleTaskFrame(Bitmap bitmap){return TaskSurfaceEvidence.presented(sample(bitmap));}

 /** Off-thread preparation; the caller rejects late results from a different gesture/task. */
 static Bitmap captureTask(int task){
  try{
   Object wm=XposedHelpers.callStaticMethod(Class.forName("android.view.WindowManagerGlobal"),"getWindowManagerService");
   return (Bitmap)XposedHelpers.callMethod(wm,"snapshotTaskForRecents",task);
  }catch(Throwable e){Log.w(TAG,"swipe_source_snapshot_failed task="+task,e);return null;}
 }

 private static int[] sample(Bitmap bitmap){
  if(!usable(bitmap))return null;
  Bitmap copy=null;
  try{
   Bitmap read=bitmap;
   if(bitmap.getConfig()!=Bitmap.Config.ARGB_8888){
    copy=bitmap.copy(Bitmap.Config.ARGB_8888,false);
    if(!usable(copy))return null;
    read=copy;
   }
   int w=read.getWidth(),h=read.getHeight(),n=0;
   int[] out=new int[9];
   for(int y=1;y<=3;y++)for(int x=1;x<=3;x++)out[n++]=read.getPixel(Math.min(w-1,w*x/4),Math.min(h-1,h*y/4));
   return out;
  }catch(Throwable e){Log.w(TAG,"handoff_cover_sample_failed",e);return null;}
  finally{recycle(copy);}
 }
}
