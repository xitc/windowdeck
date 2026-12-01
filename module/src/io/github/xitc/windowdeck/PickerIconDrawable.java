package io.github.xitc.windowdeck;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;

/** Floating destination with integer dirty bounds for ViewOverlay. */
final class PickerIconDrawable extends BitmapDrawable {
 private final RectF destination=new RectF(),window=new RectF();
 private final Paint background=new Paint(Paint.ANTI_ALIAS_FLAG);
 private final Path clip=new Path();
 private final Paint texture=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
 private final RectF contentBounds=new RectF();
 private float radius,taskAlpha;
 private Bitmap content;

 PickerIconDrawable(Resources resources,Bitmap bitmap){
  super(resources,bitmap);
  setFilterBitmap(true);
  int color=Ui.CARD;
  if(bitmap.getConfig()!=Bitmap.Config.HARDWARE){
   int edge=bitmap.getPixel(bitmap.getWidth()/2,bitmap.getHeight()/8);
   if(Color.alpha(edge)>=240)color=edge;
  }
  background.setColor(color);
 }

 boolean place(float left,float top,float right,float bottom){
  if(window.isEmpty()&&destination.left==left&&destination.top==top&&destination.right==right&&destination.bottom==bottom)return false;
  window.setEmpty();content=null;
  destination.set(left,top,right,bottom);
  setBounds((int)Math.floor(left),(int)Math.floor(top),(int)Math.ceil(right),(int)Math.ceil(bottom));
  invalidateSelf();
  return true;
 }

 boolean placePreview(float[] box,float radius,float taskAlpha,Bitmap content){
  float left=box[0],top=box[1],right=left+box[2],bottom=top+box[3];
  if(window.left==left&&window.top==top&&window.right==right&&window.bottom==bottom
    &&this.radius==radius&&this.taskAlpha==taskAlpha&&this.content==content)return false;
  this.radius=radius;this.taskAlpha=taskAlpha;this.content=content;
  window.set(left,top,right,bottom);
  float side=Math.min(box[2],box[3]);
  destination.set(window.centerX()-side/2,window.centerY()-side/2,window.centerX()+side/2,window.centerY()+side/2);
  clip.reset();clip.addRoundRect(window,radius,radius,Path.Direction.CW);
  if(content!=null){
   float scale=Math.max(box[2]/content.getWidth(),box[3]/content.getHeight());
   float w=content.getWidth()*scale,h=content.getHeight()*scale;
   contentBounds.set(window.centerX()-w/2,window.centerY()-h/2,window.centerX()+w/2,window.centerY()+h/2);
  }
  setBounds((int)Math.floor(left),(int)Math.floor(top),(int)Math.ceil(right),(int)Math.ceil(bottom));
  invalidateSelf();return true;
 }

 @Override public void draw(Canvas canvas){
  if(window.isEmpty()){canvas.drawBitmap(getBitmap(),null,destination,getPaint());return;}
  int save=canvas.save();
  canvas.clipPath(clip);
  background.setAlpha(getAlpha());canvas.drawRoundRect(window,radius,radius,background);
  texture.setAlpha(getAlpha());canvas.drawBitmap(getBitmap(),null,destination,texture);
  if(content!=null){
   texture.setAlpha(Math.round(getAlpha()*taskAlpha));
   canvas.drawBitmap(content,null,contentBounds,texture);
  }
  canvas.restoreToCount(save);
 }
}
