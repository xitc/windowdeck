package io.github.xitc.windowdeck;

import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Path;
import android.graphics.drawable.Drawable;

/** Floating destination with integer dirty bounds for ViewOverlay. */
final class PickerIconDrawable extends Drawable {
 private final RectF window=new RectF();
 private final Paint background=new Paint(Paint.ANTI_ALIAS_FLAG);
 private final Path clip=new Path();
 private final Paint texture=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
 private final RectF contentBounds=new RectF();
 private float radius,taskAlpha;
 private Bitmap content;
 private final Bitmap glyph;
 private final float sourceWidth;
 private final RectF movingGlyph=new RectF(),waitingGlyph=new RectF();

 private int alpha=255;
 private boolean hostOverlay;
 PickerIconDrawable(android.os.Bundle origin){
  background.setColor(origin.getInt("previewColor",Ui.CARD));
  glyph=LauncherPickerOrigin.glyph(origin);
  sourceWidth=origin.getParcelable("bounds",android.graphics.Rect.class).width();
 }
 boolean hasGlyph(){return glyph!=null;}
 @Override public int getAlpha(){return alpha;}
 @Override public void setAlpha(int value){if(alpha!=value){alpha=value;invalidateSelf();}}
 @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
 @Override public void setColorFilter(ColorFilter filter){
  background.setColorFilter(filter);texture.setColorFilter(filter);invalidateSelf();
 }

 boolean placePreview(float[] box,float radius,float taskAlpha,Bitmap content){
  hostOverlay=false;
  return updateGeometry(box,radius,taskAlpha,content);
 }
 boolean placeHostOverlay(float[] box,float radius,int overlayAlpha){
  hostOverlay=true;
  boolean moved=updateGeometry(box,radius,0f,null);
  setAlpha(overlayAlpha);
  return moved;
 }
 private boolean updateGeometry(float[] box,float radius,float taskAlpha,Bitmap content){
  float left=box[0],top=box[1],right=left+box[2],bottom=top+box[3];
  if(window.left==left&&window.top==top&&window.right==right&&window.bottom==bottom
    &&this.radius==radius&&this.taskAlpha==taskAlpha&&this.content==content)return false;
  this.radius=radius;this.taskAlpha=taskAlpha;this.content=content;
  window.set(left,top,right,bottom);
  clip.reset();clip.addRoundRect(window,radius,radius,Path.Direction.CW);
  if(glyph!=null){
   // Preserve the proportions of the selected icon as the window grows taller.
   float side=Math.min(window.width(),window.height());
   centerSquare(movingGlyph,side);
   centerSquare(waitingGlyph,Math.min(side,sourceWidth));
  }
  if(content!=null){
   float scale=Math.max(box[2]/content.getWidth(),box[3]/content.getHeight());
   float w=content.getWidth()*scale,h=content.getHeight()*scale;
   contentBounds.set(window.centerX()-w/2,window.centerY()-h/2,window.centerX()+w/2,window.centerY()+h/2);
  }
  setBounds((int)Math.floor(left),(int)Math.floor(top),(int)Math.ceil(right),(int)Math.ceil(bottom));
  invalidateSelf();return true;
 }

 private void centerSquare(RectF out,float side){
  float x=window.centerX(),y=window.centerY(),half=side*.5f;
  out.set(x-half,y-half,x+half,y+half);
 }
 @Override public void draw(Canvas canvas){
  if(window.isEmpty())return;
  int opacity=getAlpha();
  if(opacity<=0)return;
  int save=canvas.save();
  canvas.clipPath(clip);
  if(hostOverlay){
   // Host aperture stays opaque behind this overlay; fade plate + glyph once as a group.
   int layer=opacity<255?canvas.saveLayerAlpha(window,opacity):-1;
   background.setAlpha(255);canvas.drawRoundRect(window,radius,radius,background);
   if(glyph!=null){texture.setAlpha(255);canvas.drawBitmap(glyph,null,movingGlyph,texture);}
   if(layer>=0)canvas.restoreToCount(layer);
   canvas.restoreToCount(save);
   return;
  }
  if(taskAlpha<1f){
   if(glyph!=null){
    texture.setAlpha(opacity);
    canvas.drawBitmap(glyph,null,movingGlyph,texture);
   }else{
    // Touch-only origins have no floating icon pixels to paint.
    background.setAlpha(opacity);canvas.drawRoundRect(window,radius,radius,background);
   }
  }
  int windowOpacity=Math.round(opacity*taskAlpha);
  if(windowOpacity>0){
   // Apply the window alpha once to the plate and its contents together.
   // Only the small, partially revealed window needs an intermediate layer.
   int layer=windowOpacity<255?canvas.saveLayerAlpha(window,windowOpacity):-1;
   background.setAlpha(255);canvas.drawRoundRect(window,radius,radius,background);
   texture.setAlpha(255);
   if(content!=null)canvas.drawBitmap(content,null,contentBounds,texture);
   else if(glyph!=null)canvas.drawBitmap(glyph,null,waitingGlyph,texture);
   if(layer>=0)canvas.restoreToCount(layer);
  }
  canvas.restoreToCount(save);
 }
}
