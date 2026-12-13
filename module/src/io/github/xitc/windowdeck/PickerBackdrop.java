package io.github.xitc.windowdeck;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Picture;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Display;
import android.widget.LinearLayout;

/** One release and one clock, with a one-shot downsampled blur instead of per-frame RenderEffect. */
final class PickerBackdrop {
 private static final int BLUR_SCALE=8,BLUR_RADIUS=6,BLUR_PASSES=3;
 private static final float ALPHA_EPSILON=.004f;
 private final Bitmap desktop,wallpaper;
 private final ArrivalMotion.DesktopPath path;
 private final ArrivalMotion.BackdropSpring spring;
 private final boolean blur;
 private volatile Bitmap blurredSoftware,blurredHardware;
 private boolean blurStarted;

 private PickerBackdrop(Bitmap desktop,Bitmap wallpaper,ArrivalMotion.DesktopPath path,
   ArrivalMotion.BackdropSpring spring,boolean blur){
  this.desktop=desktop;this.wallpaper=wallpaper;this.path=path;this.spring=spring;this.blur=blur;
 }
 static PickerBackdrop create(Bundle origin,ArrivalMotion.DesktopPath path,Bitmap desktop,Bitmap wallpaper){
  float[] params=origin.getFloatArray("openBackdrop");
  if(params==null||params.length!=3||!ArrivalMotion.BackdropSpring.valid(params[0],params[1],params[2]))return null;
  PickerBackdrop backdrop=new PickerBackdrop(desktop,wallpaper,path,
    new ArrivalMotion.BackdropSpring(params[0],params[1],params[2]),origin.getBoolean("openBackdropBlur"));
  if(backdrop.blur)backdrop.prepareBlurAsync();
  return backdrop;
 }
 Bitmap desktop(){return desktop;}
 Bitmap wallpaper(){return wallpaper;}
 ArrivalMotion.BackdropSpring spring(){return spring;}
 boolean blurEnabled(){return blur;}
 Bitmap blurredHardware(){return blurredHardware;}
 boolean finished(long frameTime){
  return !path.available()||spring.blend(path.elapsed(frameTime))>=1f-ALPHA_EPSILON;
 }
 void layerAlphas(long frameTime,boolean hasBlur,float[] out){
  spring.layerAlphas(spring.blend(path.elapsed(frameTime)),blur&&hasBlur,out);
 }
 synchronized void prepareBlurAsync(){
  if(blurStarted||!blur)return;
  blurStarted=true;
  new Thread(this::buildBlur,"WindowDeck-picker-blur").start();
 }
 private void buildBlur(){
  if(desktop==null||desktop.isRecycled()||!path.available())return;
  int w=Math.max(16,(desktop.getWidth()+BLUR_SCALE/2)/BLUR_SCALE);
  int h=Math.max(16,(desktop.getHeight()+BLUR_SCALE/2)/BLUR_SCALE);
  Bitmap small=downsample(desktop,w,h);
  if(small==null)return;
  try{
   boxBlur(small,BLUR_RADIUS,BLUR_PASSES);
   Bitmap hardware=small.copy(Bitmap.Config.HARDWARE,false);
   blurredSoftware=small;
   if(hardware!=null)blurredHardware=hardware;
  }catch(RuntimeException ignored){small.recycle();}
 }
 private static Bitmap downsample(Bitmap source,int width,int height){
  Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG);
  Rect dst=new Rect(0,0,width,height);
  try{
   if(source.getConfig()==Bitmap.Config.HARDWARE){
    Picture recording=new Picture();
    Canvas canvas=recording.beginRecording(width,height);
    try{canvas.drawBitmap(source,null,dst,filter);}finally{recording.endRecording();}
    Bitmap created=Bitmap.createBitmap(recording,width,height,Bitmap.Config.ARGB_8888);
    if(created==null)return null;
    if(created.isMutable())return created;
    Bitmap mutable=created.copy(Bitmap.Config.ARGB_8888,true);
    created.recycle();
    return mutable;
   }
   Bitmap out=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
   new Canvas(out).drawBitmap(source,null,dst,filter);
   return out;
  }catch(RuntimeException e){return null;}
 }
 private static void boxBlur(Bitmap bitmap,int radius,int passes){
  int w=bitmap.getWidth(),h=bitmap.getHeight();
  if(w<2||h<2||radius<1)return;
  int[] src=new int[w*h],dst=new int[w*h];
  bitmap.getPixels(src,0,w,0,0,w,h);
  int div=2*radius+1;
  for(int pass=0;pass<passes;pass++){
   for(int y=0;y<h;y++){
    int row=y*w,p0=src[row];
    int r=((p0>>16)&255)*(radius+1),g=((p0>>8)&255)*(radius+1),b=(p0&255)*(radius+1);
    for(int dx=1;dx<=radius;dx++){
     int p=src[row+Math.min(dx,w-1)];
     r+=(p>>16)&255;g+=(p>>8)&255;b+=p&255;
    }
    for(int x=0;x<w;x++){
     dst[row+x]=0xff000000|((r/div)<<16)|((g/div)<<8)|(b/div);
     int sub=src[row+Math.max(0,x-radius)],add=src[row+Math.min(w-1,x+radius+1)];
     r+=((add>>16)&255)-((sub>>16)&255);
     g+=((add>>8)&255)-((sub>>8)&255);
     b+=(add&255)-(sub&255);
    }
   }
   for(int x=0;x<w;x++){
    int p0=dst[x];
    int r=((p0>>16)&255)*(radius+1),g=((p0>>8)&255)*(radius+1),b=(p0&255)*(radius+1);
    for(int dy=1;dy<=radius;dy++){
     int p=dst[Math.min(dy,h-1)*w+x];
     r+=(p>>16)&255;g+=(p>>8)&255;b+=p&255;
    }
    for(int y=0;y<h;y++){
     src[y*w+x]=0xff000000|((r/div)<<16)|((g/div)<<8)|(b/div);
     int sub=dst[Math.max(0,y-radius)*w+x],add=dst[Math.min(h-1,y+radius+1)*w+x];
     r+=((add>>16)&255)-((sub>>16)&255);
     g+=((add>>8)&255)-((sub>>8)&255);
     b+=(add&255)-(sub&255);
    }
   }
  }
  bitmap.setPixels(src,0,w,0,0,w,h);
 }
 static final class Renderer {
  final PickerBackdrop source;
  final Rect screen;
  private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
  private final float[] alphas=new float[2];
  boolean finished;
  Renderer(PickerBackdrop source){
   this.source=source;screen=new Rect(0,0,source.desktop.getWidth(),source.desktop.getHeight());
  }
  boolean drawCover(Canvas canvas,long frameTime){
   if(source.wallpaper.isRecycled()||!source.path.available())return false;
   canvas.drawBitmap(source.wallpaper,null,screen,paint);
   drawDesktop(canvas,frameTime);
   return true;
  }
  void drawDesktop(Canvas canvas,long frameTime){
   Bitmap blurred=source.blurredSoftware;
   boolean usableBlur=blurred!=null&&!blurred.isRecycled();
   source.layerAlphas(frameTime,usableBlur,alphas);
   int blurAlpha=Math.round(255*alphas[0]),sharpAlpha=Math.round(255*alphas[1]);
   finished=blurAlpha==0&&sharpAlpha==0;
   if(finished)return;
   if(blurAlpha>0&&usableBlur){
    paint.setAlpha(blurAlpha);canvas.drawBitmap(blurred,null,screen,paint);
   }
   if(sharpAlpha>0&&!source.desktop.isRecycled()){
    paint.setAlpha(sharpAlpha);canvas.drawBitmap(source.desktop,null,screen,paint);
   }
   paint.setAlpha(255);
  }
 }

 /** Draw before children and their transparent SurfaceView apertures, including the system-bar insets. */
 static final class Root extends LinearLayout {
  private Renderer layer;
  private final int[] origin=new int[2];
  Root(Context context){super(context);}
  void show(PickerBackdrop background){
   if(background==null&&layer==null)return;
   if(background!=null&&layer!=null&&layer.source==background)return;
   layer=background==null?null:new Renderer(background);
   invalidate();
  }
  @Override protected void dispatchDraw(Canvas canvas){
   if(layer!=null){
    Display display=getDisplay();
    getLocationOnScreen(origin);
    Rect screen=layer.screen;
    if(!canvas.isHardwareAccelerated()||!layer.source.path.available()||display==null
      ||display.getDisplayId()!=Display.DEFAULT_DISPLAY||display.getRotation()!=0
      ||origin[0]<0||origin[1]<0||origin[0]+getWidth()>screen.width()||origin[1]+getHeight()>screen.height()){
     show(null);
    }else{
     int save=canvas.save();
     canvas.translate(-origin[0],-origin[1]);
     layer.drawDesktop(canvas,getDrawingTime());
     canvas.restoreToCount(save);
     if(layer.finished)show(null);else postInvalidateOnAnimation();
    }
   }
   super.dispatchDraw(canvas);
  }
  @Override protected void onDetachedFromWindow(){show(null);super.onDetachedFromWindow();}
 }
}
