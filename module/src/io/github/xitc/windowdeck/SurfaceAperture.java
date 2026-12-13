package io.github.xitc.windowdeck;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;

/** Clears the host wallpaper above a projected task, before chrome is drawn.
 * This affects only host pixels, never the SurfaceView's RenderNode transform. */
final class SurfaceAperture {
 private static final float[] SHADOW_STROKE_DP={3f,8f,16f,28f};
 private static final float[] SHADOW_OFFSET_DP={.5f,1.2f,2f,3f};
 private static final float[] SHADOW_RING_ALPHA={.055f,.045f,.032f,.02f};
 private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
 private final Paint overlay=new Paint(Paint.ANTI_ALIAS_FLAG);
 private final Path path=new Path();
 private final Matrix projection=new Matrix();
 SurfaceAperture(){
  paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
  overlay.setStrokeJoin(Paint.Join.ROUND);
  overlay.setStrokeCap(Paint.Cap.ROUND);
 }
 private boolean buildStagePath(float[] quad,float width,float height,float radius,float left,float top,float sx,float sy){
  if(quad==null||quad.length!=8||sx<=0||sy<=0)return false;
  for(float v:new float[]{left,top,sx,sy})if(!Float.isFinite(v))return false;
  for(float v:quad)if(!Float.isFinite(v))return false;
  if(width<=0||height<=0){
   path.rewind();
   for(int i=0;i<8;i+=2){
    float x=left+quad[i]*sx,y=top+quad[i+1]*sy;
    if(!Float.isFinite(x)||!Float.isFinite(y))return false;
    if(i==0)path.moveTo(x,y);else path.lineTo(x,y);
   }
   path.close();
   return true;
  }
  if(!Float.isFinite(width)||!Float.isFinite(height)||!Float.isFinite(radius)||radius<0)return false;
  if(!projection.setPolyToPoly(new float[]{0,0,width,0,width,height,0,height},0,quad,0,4))return false;
  path.rewind();path.addRoundRect(new RectF(0,0,width,height),radius,radius,Path.Direction.CW);path.transform(projection);
  projection.setScale(sx,sy);projection.postTranslate(left,top);path.transform(projection);
  return true;
 }
 /** Clip lower host chrome out of the same rounded contour as the live task hole. */
 boolean clipOutside(Canvas canvas,float[] quad,float width,float height,float radius,float left,float top,float sx,float sy){
  if(width<=0||height<=0||!buildStagePath(quad,width,height,radius,left,top,sx,sy))return false;
  canvas.clipOutPath(path);return true;
 }
 /** Subtle host-layer darkening over a retiring hole, without altering taskLeash alpha. */
 void drawScrim(Canvas canvas,float[] quad,float width,float height,float radius,float left,float top,float sx,float sy,float scrimAlpha){
  if(!Float.isFinite(scrimAlpha)||scrimAlpha<=.001f)return;
  if(!buildStagePath(quad,width,height,radius,left,top,sx,sy))return;
  overlay.setStyle(Paint.Style.FILL);
  overlay.setColor(0x000000);
  overlay.setAlpha(Math.max(0,Math.min(255,Math.round(255f*scrimAlpha))));
  canvas.drawPath(path,overlay);
 }
 /** Vector outer elevation shadow around the promoting card; interior hole stays clear. */
 void drawElevationShadow(Canvas canvas,float[] quad,float width,float height,float radius,float left,float top,float sx,float sy,float strength,float density){
  if(!Float.isFinite(strength)||strength<=.001f||!Float.isFinite(density)||density<=0f)return;
  if(!buildStagePath(quad,width,height,radius,left,top,sx,sy))return;
  float clamped=Math.min(1f,strength);
  int save=canvas.save();
  try{
   canvas.clipOutPath(path);
   overlay.setStyle(Paint.Style.STROKE);
   overlay.setColor(0x000000);
   float prevDy=0f;
   for(int i=0;i<SHADOW_STROKE_DP.length;i++){
    int ringAlpha=Math.max(0,Math.min(255,Math.round(255f*SHADOW_RING_ALPHA[i]*clamped)));
    if(ringAlpha<=0)continue;
    float dy=SHADOW_OFFSET_DP[i]*density*clamped;
    canvas.translate(0f,dy-prevDy);prevDy=dy;
    overlay.setStrokeWidth(SHADOW_STROKE_DP[i]*density);
    overlay.setAlpha(ringAlpha);
    canvas.drawPath(path,overlay);
   }
  }finally{canvas.restoreToCount(save);}
 }
 void draw(Canvas canvas,float[] quad,float width,float height,float radius,float left,float top,float sx,float sy,float alpha){
  if(width<=0||height<=0){draw(canvas,quad,left,top,sx,sy,alpha);return;}
  if(quad==null||quad.length!=8||alpha<=0||sx<=0||sy<=0||!Float.isFinite(radius)||radius<0)return;
  for(float v:new float[]{width,height,left,top,sx,sy,alpha})if(!Float.isFinite(v))return;
  for(float v:quad)if(!Float.isFinite(v))return;
  if(!projection.setPolyToPoly(new float[]{0,0,width,0,width,height,0,height},0,quad,0,4))return;
  path.rewind();path.addRoundRect(new RectF(0,0,width,height),radius,radius,Path.Direction.CW);path.transform(projection);
  paint.setAlpha(Math.round(255*Math.min(1,alpha)));
  int save=canvas.save();canvas.translate(left,top);canvas.scale(sx,sy);canvas.drawPath(path,paint);canvas.restoreToCount(save);
 }
 void draw(Canvas canvas,float[] quad,float left,float top,float sx,float sy,float alpha){
  if(quad==null||quad.length!=8||alpha<=0||sx<=0||sy<=0)return;
  path.rewind();
  for(int i=0;i<8;i+=2){
   float x=left+quad[i]*sx,y=top+quad[i+1]*sy;
   if(!Float.isFinite(x)||!Float.isFinite(y))return;
   if(i==0)path.moveTo(x,y);else path.lineTo(x,y);
  }
  path.close();paint.setAlpha(Math.round(255*Math.min(1,alpha)));
  // No saveLayer: erase the window pixels, not a temporary offscreen bitmap.
  canvas.drawPath(path,paint);
 }
}
