package io.github.xitc.windowdeck;

import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** Owns each gesture through UP/CANCEL; previews never forward input to a task. */
final class PreviewCard extends FrameLayout {
 float[] surfaceAperture;
 float apertureWidth,apertureHeight,apertureRadius,retireScrimAlpha;
 boolean preview=true,gesturesEnabled=true,vertical;
 BooleanSupplier beginDrag=()->false;
 BiConsumer<Float,Float> moveDrag=(x,y)->{},releaseDrag=(vx,vy)->{};
 Runnable cancelDrag=()->{},releaseSort=()->{},dismissSortMenu=()->{};
 BooleanSupplier beginSort=()->false;
 BiConsumer<Float,Float> moveSort=(x,y)->{};
 private boolean sorting;
 private float lastX,lastY,sortX,sortY;
 private float downX,downY;
 private boolean dragging,suppressed;
 private VelocityTracker velocity;

 PreviewCard(Context context){
  super(context);
  setClickable(true);
  setOnLongClickListener(v->{
   if(suppressed||dragging||!gesturesEnabled||!beginSort.getAsBoolean())return true;
   sorting=true;sortX=lastX;sortY=lastY;
   getParent().requestDisallowInterceptTouchEvent(true);
   return true;
  });
 }

 @Override public boolean onInterceptTouchEvent(MotionEvent event){
  if(preview&&!gesturesEnabled&&event.getActionMasked()==MotionEvent.ACTION_DOWN
    &&!MainSideMotion.quadContains(surfaceAperture,event.getX(),event.getY()))return false;
  return preview||super.onInterceptTouchEvent(event);
 }

 @Override public boolean onTouchEvent(MotionEvent e){
  if(!preview)return super.onTouchEvent(e);
  int action=e.getActionMasked();
  lastX=e.getRawX();lastY=e.getRawY();
  if(sorting){
   if(action==MotionEvent.ACTION_MOVE)moveSort.accept(lastX-sortX,lastY-sortY);
   if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN){
    sorting=false;suppressed=true;cancelLongPress();setPressed(false);recycleVelocity();
    MotionEvent cancel=MotionEvent.obtain(e);cancel.setAction(MotionEvent.ACTION_CANCEL);super.onTouchEvent(cancel);cancel.recycle();
    releaseSort.run();getParent().requestDisallowInterceptTouchEvent(false);
   }
   return true;
  }
  if(action==MotionEvent.ACTION_DOWN){
   if(!gesturesEnabled){
    if(!MainSideMotion.quadContains(surfaceAperture,e.getX(),e.getY()))return false;
    suppressed=true;return true;
   }
   dismissSortMenu.run();
   if(dragging)cancelDrag.run();
   resetGesture();
   downX=e.getRawX();downY=e.getRawY();suppressed=!gesturesEnabled;
   velocity=VelocityTracker.obtain();track(e);
   if(!suppressed)super.onTouchEvent(e);
   return true;
  }
  if(velocity!=null)track(e);
  if(action==MotionEvent.ACTION_POINTER_DOWN||action==MotionEvent.ACTION_CANCEL){
   cancelLongPress();
   MotionEvent cancel=MotionEvent.obtain(e);cancel.setAction(MotionEvent.ACTION_CANCEL);super.onTouchEvent(cancel);cancel.recycle();
   boolean held=dragging;
   resetGesture();suppressed=true;
   if(held)cancelDrag.run();
   return true;
  }
  if(suppressed){
   if(action==MotionEvent.ACTION_UP)recycleVelocity();
   return true;
  }
  float dx=e.getRawX()-downX,dy=e.getRawY()-downY;
  float axis=vertical?dy:dx,cross=vertical?dx:dy;
  if(action==MotionEvent.ACTION_MOVE){
   if(!dragging&&Math.hypot(dx,dy)>ViewConfiguration.get(getContext()).getScaledTouchSlop()){
    cancelLongPress();
    MotionEvent cancel=MotionEvent.obtain(e);cancel.setAction(MotionEvent.ACTION_CANCEL);super.onTouchEvent(cancel);cancel.recycle();
    if(Math.abs(axis)<=Math.abs(cross)||!beginDrag.getAsBoolean()){suppressed=true;return true;}
    dragging=true;getParent().requestDisallowInterceptTouchEvent(true);
   }
   if(dragging){
    moveDrag.accept(dx,dy);
    return true;
   }
  }
  if(action==MotionEvent.ACTION_UP&&dragging){
   float maxVel=ViewConfiguration.get(getContext()).getScaledMaximumFlingVelocity();
   velocity.computeCurrentVelocity(1000,maxVel);
   float vx=velocity.getXVelocity(),vy=velocity.getYVelocity();
   recycleVelocity();
   dragging=false;
   if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
   releaseDrag.accept(vx,vy);
   return true;
  }
  boolean result=super.onTouchEvent(e);
  if(action==MotionEvent.ACTION_UP)recycleVelocity();
  return result;
 }

 float downRawX(){return downX;}
 float downRawY(){return downY;}

 private void track(MotionEvent e){
  // View translation changes local coordinates; velocity must use screen coordinates.
  MotionEvent raw=MotionEvent.obtain(e);
  raw.offsetLocation(e.getRawX()-e.getX(),e.getRawY()-e.getY());
  velocity.addMovement(raw);
  raw.recycle();
 }

 private void recycleVelocity(){
  if(velocity!=null){velocity.recycle();velocity=null;}
 }

 void resetGesture(){
  recycleVelocity();
  dragging=false;sorting=false;suppressed=true;
  if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
  cancelLongPress();setPressed(false);
  MotionEvent cancel=MotionEvent.obtain(0,android.os.SystemClock.uptimeMillis(),MotionEvent.ACTION_CANCEL,0,0,0);
  super.onTouchEvent(cancel);
  cancel.recycle();
 }
}
