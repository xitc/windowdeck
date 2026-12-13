package io.github.xitc.windowdeck;

import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.PopupWindow;
import java.util.Collections;

/** Only the visual bottom of a clockwise task is outside Launcher's swipe region. */
final class DockEdge extends View {
 interface Listener {void swipe(long down,String phase,float progress);}
 private final PopupWindow panel;
 private final Listener listener;
 private final float density;
 private float x,y;
 private boolean active,preview;
 DockEdge(View stage,Listener listener){
  super(stage.getContext());
  this.listener=listener;
  density=getResources().getDisplayMetrics().density;
  setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  int w=Ui.dp(getContext(),18),h=Ui.dp(getContext(),108);
  panel=new PopupWindow(this,w,h,false);
  // Embedded task windows outrank application sub-panels in WM exclusion order.
  panel.setWindowLayoutType(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
  panel.setIsLaidOutInScreen(true);
  panel.setTouchModal(false);
  panel.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
  panel.setClippingEnabled(false);
 }
 @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
  super.onSizeChanged(w,h,oldW,oldH);
  setSystemGestureExclusionRects(Collections.singletonList(new Rect(0,0,w,h)));
 }
 void show(View stage){
  if(panel.isShowing())return;
  try{panel.showAtLocation(stage,Gravity.LEFT|Gravity.CENTER_VERTICAL,0,0);}
  catch(android.view.WindowManager.BadTokenException|SecurityException denied){
   android.util.Log.w("WindowDeck","dock_edge_unavailable",denied);
  }
 }
 void hide(){
  active=preview=false;
  if(panel.isShowing())panel.dismiss();
 }
 @Override public boolean onTouchEvent(MotionEvent e){
  int a=e.getActionMasked();
  if(a==MotionEvent.ACTION_DOWN){
   active=true;preview=false;x=e.getRawX();y=e.getRawY();
   return true;
  }
  if(!active)return true;
  float rise=(e.getRawX()-x)/density,drift=(e.getRawY()-y)/density;
  if(a==MotionEvent.ACTION_CANCEL||e.getPointerCount()!=1||DockMotion.edgeOffAxis(rise,drift)){
   active=false;
   if(preview)listener.swipe(e.getDownTime(),"cancel",0);
  }else if(a==MotionEvent.ACTION_UP){
   active=false;
   listener.swipe(e.getDownTime(),DockMotion.edgeConfirm(rise,drift)?"show":"cancel",0);
  }else if(a==MotionEvent.ACTION_MOVE&&(preview||rise>DockMotion.START)){
   preview=true;
   listener.swipe(e.getDownTime(),"preview",DockMotion.progress(rise));
  }
  return true;
 }
}
