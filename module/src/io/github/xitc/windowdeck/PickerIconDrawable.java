package io.github.xitc.windowdeck;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;

/** Floating destination with integer dirty bounds for ViewOverlay. */
final class PickerIconDrawable extends BitmapDrawable {
 private final RectF destination=new RectF();

 PickerIconDrawable(Resources resources,Bitmap bitmap){
  super(resources,bitmap);
  setFilterBitmap(true);
 }

 boolean place(float left,float top,float right,float bottom){
  if(destination.left==left&&destination.top==top&&destination.right==right&&destination.bottom==bottom)return false;
  destination.set(left,top,right,bottom);
  setBounds((int)Math.floor(left),(int)Math.floor(top),(int)Math.ceil(right),(int)Math.ceil(bottom));
  invalidateSelf();
  return true;
 }

 @Override public void draw(Canvas canvas){
  canvas.drawBitmap(getBitmap(),null,destination,getPaint());
 }
}
