package io.github.xitc.windowdeck;

import android.app.Activity;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** Small, non-focusable touch window immediately above the floating keyboard. */
final class ImeDragHandle extends FrameLayout {
 private final WindowManager manager;
 private final WindowManager.LayoutParams params;
 private float lastX,lastY;
 private int pointer=-1;
 private ImeFloatGeometry pose;
 ImeDragHandle(Activity host){
  super(host);
  manager=host.getWindowManager();
  int height=Ui.dp(host,36);
  params=new WindowManager.LayoutParams(Ui.dp(host,72),height,WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
    |WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT);
  params.token=host.getWindow().getDecorView().getWindowToken();
  params.gravity=Gravity.TOP|Gravity.LEFT;params.setFitInsetsTypes(0);params.setTitle("WindowDeckImeDrag");
  setContentDescription("拖动悬浮键盘");
  View bar=new View(host);
  GradientDrawable pill=new GradientDrawable();pill.setCornerRadius(Ui.dp(host,4));pill.setColor(0xff787878);
  pill.setStroke(Ui.dp(host,1),0xffeeeeee);bar.setBackground(pill);
  addView(bar,new FrameLayout.LayoutParams(Ui.dp(host,44),Ui.dp(host,8),Gravity.CENTER));
 }
 void place(ImeFloatGeometry next){
  pose=next;
  int x=Math.round(next.left+(next.width-params.width)/2),y=Math.round(next.top)-params.height;
  if(getParent()!=null&&x==params.x&&y==params.y)return;
  params.x=x;params.y=y;
  if(getParent()==null)manager.addView(this,params);else manager.updateViewLayout(this,params);
 }
 @Override public boolean onTouchEvent(MotionEvent e){
  switch(e.getActionMasked()){
   case MotionEvent.ACTION_DOWN:
    pointer=e.getPointerId(0);lastX=e.getRawX();lastY=e.getRawY();return true;
   case MotionEvent.ACTION_MOVE:
    int i=e.findPointerIndex(pointer);
    if(i>=0&&pose!=null){
     float x=e.getRawX(i),y=e.getRawY(i);
     CanvasImeBridge.drag(this,pose,x-lastX,y-lastY);lastX=x;lastY=y;
    }
    return true;
   case MotionEvent.ACTION_POINTER_UP:
    if(e.getPointerId(e.getActionIndex())!=pointer)return true;
   case MotionEvent.ACTION_UP:
   case MotionEvent.ACTION_CANCEL:
    pointer=-1;return true;
   default:return true;
  }
 }
 void detach(){
  pointer=-1;
  if(getParent()!=null)manager.removeViewImmediate(this);
 }
}
