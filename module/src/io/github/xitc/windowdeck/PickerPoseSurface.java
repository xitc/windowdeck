package io.github.xitc.windowdeck;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.view.AttachedSurfaceControl;
import android.view.Choreographer;
import android.view.SurfaceControl;
import android.view.View;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** The cover owns the parent. One display-vsync looper updates both static background
 *  buffers and the expanding foreground in a single SurfaceControl transaction per frame. */
final class PickerPoseSurface {
 private final Handler main=new Handler(Looper.getMainLooper());
 private final HandlerThread thread=new HandlerThread("WindowDeck-picker-pose",android.os.Process.THREAD_PRIORITY_DISPLAY);
 private final ArrayList<SurfaceControl> children=new ArrayList<>();
 private final SurfaceControl stage,root;
 private final ArrivalMotion.DesktopPath path;
 private final PickerBackdrop backdrop;
 private final float endRadius;
 private final Handler worker;
 private final Rect crop=new Rect();
 private final float[] bgAlphas=new float[2],previewScale=new float[2];
 private final Method round;
 private final SurfaceControl[] edges=new SurfaceControl[4];
 private SurfaceControl bgWallpaper,bgBlurred,bgDesktop,moving,contents;
 private Bitmap glyph,uploaded,uploadedBlur;
 private volatile Bitmap preview;
 private volatile boolean closed,hasBackdropLayers;
 private boolean announced;
 private volatile long submittedTime;
 private int count;
 private final Choreographer.VsyncCallback callback=this::frame;
 private final View view;
 private final PickerIconDrawable fallback;
 private final Runnable onAttached,onFallback;
 private final float iconWidth;
 private final int color,screenWidth,screenHeight;

 static PickerPoseSurface start(View view,PickerIconDrawable fallback,PickerBackdrop backdrop,
   Bundle origin,ArrivalMotion.DesktopPath path,float endRadius,Runnable onAttached,Runnable onFallback){
  try{
   if(path==null||path.samples==null||view.getRootSurfaceControl()==null)return null;
   return new PickerPoseSurface(view,fallback,backdrop,origin,path,endRadius,onAttached,onFallback);
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
   Log.w("WindowDeck","picker_pose_surface_unavailable",e);return null;
  }
 }
 /** Build an opaque HARDWARE bitmap off the VSync thread so frame() only swaps a handle. */
 static Bitmap preparePreview(Bitmap source,int color){
  if(source==null||source.isRecycled())return null;
  try{
   if(source.hasAlpha())return onPlate(source,color);
   if(source.getConfig()==Bitmap.Config.HARDWARE)return source;
   return source.copy(Bitmap.Config.HARDWARE,false);
  }catch(RuntimeException e){return null;}
 }
 private PickerPoseSurface(View view,PickerIconDrawable fallback,PickerBackdrop backdrop,
   Bundle origin,ArrivalMotion.DesktopPath path,float endRadius,Runnable onAttached,Runnable onFallback)
   throws ReflectiveOperationException{
  this.view=view;this.fallback=fallback;this.backdrop=backdrop;this.path=path;this.endRadius=endRadius;
  this.onAttached=onAttached;this.onFallback=onFallback;
  iconWidth=origin.getParcelable("bounds",Rect.class).width();
  color=origin.getInt("previewColor",Ui.CARD);
  screenWidth=Math.max(1,view.getWidth());screenHeight=Math.max(1,view.getHeight());
  round=SurfaceControl.Transaction.class.getMethod("setCornerRadius",SurfaceControl.class,float.class);
  SurfaceControl.Builder stageBuilder=new SurfaceControl.Builder().setName("WindowDeck picker stage").setHidden(true);
  SurfaceControl.Builder.class.getMethod("setContainerLayer").invoke(stageBuilder);
  stage=stageBuilder.build();
  SurfaceControl.Builder rootBuilder=new SurfaceControl.Builder().setName("WindowDeck picker pose").setParent(stage).setHidden(true);
  SurfaceControl.Builder.class.getMethod("setContainerLayer").invoke(rootBuilder);
  root=rootBuilder.build();
  children.add(root);
  thread.start();worker=new Handler(thread.getLooper());
  worker.post(()->{
   try(SurfaceControl.Transaction tx=new SurfaceControl.Transaction()){
    if(backdrop!=null&&backdrop.desktop()!=null&&!backdrop.desktop().isRecycled()
      &&backdrop.wallpaper()!=null&&!backdrop.wallpaper().isRecycled()){
     bgWallpaper=childOf(stage,"wallpaper");
     bgBlurred=childOf(stage,"blurred");
     bgDesktop=childOf(stage,"desktop");
     buffer(tx,bgWallpaper,backdrop.wallpaper());
     buffer(tx,bgDesktop,backdrop.desktop());
     tx.setLayer(bgWallpaper,0).setPosition(bgWallpaper,0,0)
      .setScale(bgWallpaper,screenWidth/(float)backdrop.wallpaper().getWidth(),screenHeight/(float)backdrop.wallpaper().getHeight())
      .setVisibility(bgWallpaper,true);
     tx.setLayer(bgBlurred,1).setPosition(bgBlurred,0,0).setVisibility(bgBlurred,false);
     tx.setLayer(bgDesktop,2).setPosition(bgDesktop,0,0)
      .setScale(bgDesktop,screenWidth/(float)backdrop.desktop().getWidth(),screenHeight/(float)backdrop.desktop().getHeight())
      .setVisibility(bgDesktop,true);
     hasBackdropLayers=true;
    }
    moving=childOf(root,"icon");contents=childOf(root,"contents");
    Bitmap pixel=Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888);pixel.eraseColor(color);
    Bitmap hardwarePixel=pixel.copy(Bitmap.Config.HARDWARE,false);pixel.recycle();
    if(hardwarePixel==null)throw new IllegalStateException("picker plate unavailable");
    for(int i=0;i<edges.length;i++){
     edges[i]=childOf(root,"plate "+i);buffer(tx,edges[i],hardwarePixel);tx.setLayer(edges[i],1);
    }
    glyph=LauncherPickerOrigin.glyph(origin);
    if(glyph!=null){buffer(tx,moving,glyph);buffer(tx,contents,onPlate(glyph,color));}
    else buffer(tx,moving,hardwarePixel);
    tx.setLayer(root,10).setVisibility(root,true)
     .setLayer(moving,0).setLayer(contents,2).apply();
    if(!closed)Choreographer.getInstance().postVsyncCallback(callback);
   }catch(RuntimeException|LinkageError e){fail(e);}
  });
 }
 private SurfaceControl childOf(SurfaceControl parent,String name){
  SurfaceControl child=new SurfaceControl.Builder().setName("WindowDeck picker "+name).setParent(parent).setHidden(true).build();
  children.add(child);return child;
 }
 private static void buffer(SurfaceControl.Transaction tx,SurfaceControl layer,Bitmap bitmap){
  Bitmap hardware=bitmap.getConfig()==Bitmap.Config.HARDWARE?bitmap:bitmap.copy(Bitmap.Config.HARDWARE,false);
  if(hardware==null)throw new IllegalStateException("picker buffer unavailable");
  try(HardwareBuffer handle=hardware.getHardwareBuffer()){tx.setBuffer(layer,handle);}
 }
 private static Bitmap onPlate(Bitmap source,int color){
  if(!source.hasAlpha())return source;
  Picture recording=new Picture();
  Canvas canvas=recording.beginRecording(source.getWidth(),source.getHeight());
  try{canvas.drawColor(color);canvas.drawBitmap(source,null,new Rect(0,0,source.getWidth(),source.getHeight()),new Paint());}
  finally{recording.endRecording();}
  return Bitmap.createBitmap(recording,source.getWidth(),source.getHeight(),Bitmap.Config.HARDWARE);
 }
 void preview(Bitmap value){preview=value;}
 boolean hasBackdrop(){return hasBackdropLayers;}
 private void frame(Choreographer.FrameData tick){
  if(closed)return;
  long time=tick.getFrameTimeNanos()/1000000;
  float[] box=path.prelude(time).box(0,0);
  float width=box[2],height=box[3],alpha=path.windowAlpha(box);
  try(SurfaceControl.Transaction tx=new SurfaceControl.Transaction()){
   tx.setFrameTimeline(tick.getPreferredFrameTimeline().getVsyncId());
   if(hasBackdropLayers){
    Bitmap blurred=backdrop.blurredHardware();
    if(blurred!=null&&blurred!=uploadedBlur&&!blurred.isRecycled()){
     buffer(tx,bgBlurred,blurred);
     tx.setScale(bgBlurred,screenWidth/(float)blurred.getWidth(),screenHeight/(float)blurred.getHeight());
     uploadedBlur=blurred;
    }
    backdrop.layerAlphas(time,uploadedBlur!=null,bgAlphas);
    boolean showBlur=uploadedBlur!=null&&bgAlphas[0]>.004f;
    boolean showDesktop=bgAlphas[1]>.004f;
    tx.setVisibility(bgBlurred,showBlur);
    if(showBlur)tx.setAlpha(bgBlurred,bgAlphas[0]);
    tx.setVisibility(bgDesktop,showDesktop);
    if(showDesktop)tx.setAlpha(bgDesktop,bgAlphas[1]);
   }
   crop.set(0,0,Math.max(1,Math.round(width)),Math.max(1,Math.round(height)));
   tx.setPosition(root,box[0],box[1]).setCrop(root,crop);
   round.invoke(tx,root,path.radius(path.lastPreludeTime(),endRadius));
   float side=Math.min(width,height);
   if(glyph!=null)fit(tx,moving,glyph,side,side,width,height);
   else tx.setScale(moving,width,height);
   tx.setVisibility(moving,alpha<1f);
   Bitmap image=preview;
   if(image!=null&&image!=uploaded&&!image.isRecycled()){
    buffer(tx,contents,image.getConfig()==Bitmap.Config.HARDWARE?image:onPlate(image,color));
    uploaded=image;
   }
   Bitmap pixels=uploaded!=null?uploaded:glyph;
   float patch=glyph==null?0:Math.min(side,iconWidth);
   if(pixels!=null){
    if(uploaded!=null){
     ArrivalMotion.DesktopPath.previewScale(width,height,pixels.getWidth(),pixels.getHeight(),path.sizeProgress(box),previewScale);
     fit(tx,contents,pixels,pixels.getWidth()*previewScale[0],pixels.getHeight()*previewScale[1],width,height);
    }else{
     float scale=patch/pixels.getWidth();
     fit(tx,contents,pixels,pixels.getWidth()*scale,pixels.getHeight()*scale,width,height);
    }
   }
   // The center patch already includes its plate. Disjoint strips fade the background exactly once.
   float left=(width-patch)*.5f,top=(height-patch)*.5f;
   float edgeAlpha=uploaded==null?alpha:0;
   strip(tx,0,0,0,width,top,edgeAlpha);
   strip(tx,1,0,top+patch,width,height-top-patch,edgeAlpha);
   strip(tx,2,0,top,left,patch,edgeAlpha);
   strip(tx,3,left+patch,top,width-left-patch,patch,edgeAlpha);
   tx.setVisibility(contents,pixels!=null&&alpha>0f).setAlpha(contents,alpha);
   tx.apply();submittedTime=time;count++;
   if(!announced){announced=true;main.post(this::show);}
   if(!closed)Choreographer.getInstance().postVsyncCallback(callback);
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){fail(e);}
 }
 private void strip(SurfaceControl.Transaction tx,int i,float x,float y,float w,float h,float alpha){
  SurfaceControl layer=edges[i];
  tx.setVisibility(layer,alpha>0&&w>0&&h>0);
  if(alpha>0&&w>0&&h>0)tx.setPosition(layer,x,y).setScale(layer,w,h).setAlpha(layer,alpha);
 }
 private static void fit(SurfaceControl.Transaction tx,SurfaceControl layer,Bitmap bitmap,float w,float h,float width,float height){
  tx.setPosition(layer,(width-w)*.5f,(height-h)*.5f).setScale(layer,w/bitmap.getWidth(),h/bitmap.getHeight());
 }
 private void show(){
  if(closed)return;
  AttachedSurfaceControl parent=view.getRootSurfaceControl();
  try{
   if(parent==null)throw new IllegalStateException("detached picker cover");
   try(SurfaceControl.Transaction tx=parent.buildReparentTransaction(stage)){
    if(tx==null)throw new IllegalStateException("missing picker parent");
    tx.setLayer(stage,Integer.MAX_VALUE).setVisibility(stage,true);
    if(!parent.applyTransactionOnDraw(tx))throw new IllegalStateException("picker reparent rejected");
    fallback.setAlpha(0);
    if(onAttached!=null)onAttached.run();
    view.invalidate();
   }
   Log.i("WindowDeck","picker_pose_surface_attached backdrop="+hasBackdropLayers);
  }catch(RuntimeException e){fail(e);}
 }
 private void fail(Throwable error){
  if(!closed)Log.w("WindowDeck","picker_pose_surface_unavailable",error);
  main.post(()->{if(!closed){fallback.setAlpha(255);if(onFallback!=null)onFallback.run();close();}});
 }
 long submittedTime(){return closed?0:submittedTime;}
 void close(){
  if(closed)return;
  closed=true;
  worker.post(()->{
   try(SurfaceControl.Transaction tx=new SurfaceControl.Transaction()){
    Choreographer.getInstance().removeVsyncCallback(callback);
    tx.reparent(stage,null).apply();
   }finally{
    for(SurfaceControl child:children)child.release();
    stage.release();thread.quitSafely();
    Log.i("WindowDeck","picker_pose_surface_closed submissions="+count);
   }
  });
 }
}
