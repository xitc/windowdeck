package io.github.xitc.windowdeck;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.util.Log;
import android.view.SurfaceControl;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** Owns only temporary old-rail pixels and a main-card background-blur effect layer. */
final class LayoutSwitchVisuals implements AutoCloseable {
 private final CanvasStage stage;
 private final FrameLayout ghosts;
 private final ArrayList<Bitmap> owned=new ArrayList<>();
 private final int oldMode;
 private final float oldExtent;
 private final boolean blurEnabled;
 private SurfaceControl blur,parent;
 private Method setBlur,setCorner;
 private boolean blurUnavailable,closed;
 private int radius;
 LayoutSwitchVisuals(CanvasStage stage,int oldMode,float oldExtent){
  this(stage,oldMode,oldExtent,true);
 }
 LayoutSwitchVisuals(CanvasStage stage,int oldMode,float oldExtent,boolean blurEnabled){
  this.stage=stage;this.oldMode=oldMode;this.oldExtent=oldExtent;this.blurEnabled=blurEnabled;
  this.radius=blurEnabled?LayoutSwitchMotion.BLUR_RADIUS:0;
  ghosts=new FrameLayout(stage.getContext());ghosts.setClipChildren(false);ghosts.setClipToPadding(false);
  ghosts.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
 }
 void sideOwned(Bitmap bitmap,CardMotion.Pose pose,int taskWidth,int taskHeight,int presentedWidth,boolean rotate){
  if(bitmap==null||bitmap.isRecycled())throw new IllegalStateException("Missing side snapshot");
  // The background capture already made an owned software copy at preview size.
  owned.add(bitmap);
  RecoveryCover cover=new RecoveryCover(stage.getContext());cover.setBitmap(bitmap);
  cover.fit(CardMotion.sourceQuad(pose,presentedWidth,rotate),pose.quad,taskWidth,taskHeight,CardMotion.sourceRadius(pose));
  ghosts.addView(cover,new FrameLayout.LayoutParams(stage.getWidth(),stage.getHeight()));
 }
 void chrome(View source,int left,int top){
  if(source==null||source.getVisibility()!=View.VISIBLE||source.getWidth()<1||source.getHeight()<1)return;
  int[] bounds=stage.chromeBounds(source);
  Bitmap bitmap=Bitmap.createBitmap(bounds[2]-bounds[0],bounds[3]-bounds[1],Bitmap.Config.ARGB_8888);
  Canvas canvas=new Canvas(bitmap);canvas.translate(-bounds[0],-bounds[1]);
  owned.add(bitmap);stage.drawChrome(canvas,source);
  ImageView copy=new ImageView(stage.getContext());copy.setImageBitmap(bitmap);
  FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(bitmap.getWidth(),bitmap.getHeight());
  lp.leftMargin=left+bounds[0];lp.topMargin=top+bounds[1];ghosts.addView(copy,lp);
 }
 void attach(){
  stage.getOverlay().add(ghosts);
  ghosts.measure(View.MeasureSpec.makeMeasureSpec(stage.getWidth(),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(stage.getHeight(),View.MeasureSpec.EXACTLY));
  ghosts.layout(0,0,stage.getWidth(),stage.getHeight());
 }
 void frame(float time){
  float offset=LayoutSwitchMotion.offset(oldExtent,LayoutSwitchMotion.progress(time),false);
  ghosts.setTranslationX(oldMode==PaneLayout.LEFT_RIGHT?offset:0);
  ghosts.setTranslationY(oldMode==PaneLayout.TOP_BOTTOM?offset:0);
  radius=blurEnabled?LayoutSwitchMotion.blurRadius(time):0;
 }
 void fitBlur(SurfaceControl.Transaction transaction,SurfaceControl plate,int width,int height,float corner){
  if(!blurEnabled||closed||blurUnavailable||plate==null||!plate.isValid())return;
  try{
   if(blur==null){
    if(radius==0)return;
    setBlur=SurfaceControl.Transaction.class.getMethod("setBackgroundBlurRadius",SurfaceControl.class,int.class);
    setCorner=SurfaceControl.Transaction.class.getMethod("setCornerRadius",SurfaceControl.class,float.class);
    SurfaceControl.Builder builder=SurfaceControl.Builder.class.getConstructor().newInstance();
    SurfaceControl.Builder.class.getMethod("setName",String.class).invoke(builder,"WindowDeck-LayoutSwitchMainBlur");
    SurfaceControl.Builder.class.getMethod("setParent",SurfaceControl.class).invoke(builder,plate);
    SurfaceControl.Builder.class.getMethod("setEffectLayer").invoke(builder);
    blur=(SurfaceControl)SurfaceControl.Builder.class.getMethod("build").invoke(builder);parent=plate;
    transaction.setLayer(blur,Integer.MAX_VALUE);transaction.setAlpha(blur,0f);transaction.setVisibility(blur,true);
    Log.i("WindowDeck","layout_switch_blur_created radius="+radius);
   }
   if(parent!=plate)throw new IllegalStateException("Main plate replaced during layout switch");
   transaction.setCrop(blur,new Rect(0,0,width,height));
   setCorner.invoke(transaction,blur,corner);
   setBlur.invoke(transaction,blur,radius);
  }catch(Throwable e){blurUnavailable=true;removeBlur();Log.w("WindowDeck","layout_switch_blur_degraded",e);}
 }
 private void removeBlur(){
  if(blur==null)return;
  try(SurfaceControl.Transaction clear=new SurfaceControl.Transaction()){
   if(blur.isValid()){SurfaceControl.Transaction.class.getMethod("remove",SurfaceControl.class).invoke(clear,blur);clear.apply();}
  }catch(Throwable e){Log.w("WindowDeck","layout_switch_blur_cleanup_failed",e);}
  finally{blur.release();blur=null;parent=null;}
 }
 @Override public void close(){
  if(closed)return;closed=true;stage.getOverlay().remove(ghosts);ghosts.removeAllViews();removeBlur();
  // Detached display lists can still reference their bitmaps. Drop ownership and let GC
  // reclaim them after RenderThread releases the last frame, rather than recycling early.
  owned.clear();
 }
}
