package io.github.xitc.windowdeck;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** A stable icon strip independent of the swap order of the embedded cards. */
final class TaskbarView extends FrameLayout {
 interface Selection { void select(WorkbenchSlot slot,boolean manage,View icon); }
 private final Selection selection;
 private final Runnable add;
 private final View.OnClickListener more;
 private final java.util.function.LongConsumer dismiss;
 private final int touchSlop;
 private float downX,downY;
 private boolean dragging;
 private android.view.VelocityTracker tracker;
 private final float fling;
 private final LinearLayout pill;
 final boolean night,rotated;
 private final java.util.function.IntConsumer moveWindow;
 private android.animation.ValueAnimator settling;
 private float position=1;
 private final ArrayList<WorkbenchSlot> order=new ArrayList<>();
 private WorkbenchSlot current;
 private int width;

 TaskbarView(Context context,boolean rotated,Selection selection,java.util.function.LongConsumer dismiss,java.util.function.IntConsumer moveWindow,Runnable add,View.OnClickListener more){
  super(context);
  this.rotated=rotated;
  this.selection=selection;
  this.add=add;this.more=more;
  this.dismiss=dismiss;
  this.moveWindow=moveWindow;
  night=MenuChrome.night(context);
  touchSlop=ViewConfiguration.get(context).getScaledTouchSlop();
  fling=Math.max(1000,ViewConfiguration.get(context).getScaledMinimumFlingVelocity());
  pill=new LinearLayout(context);
  pill.setOrientation(rotated?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
  pill.setGravity(Gravity.CENTER);
  int radius=Math.round(dp(DockMotion.HEIGHT)*.36f);
  MenuChrome.background(this,night,radius,true);
  android.graphics.drawable.GradientDrawable edge=Ui.bg(0,radius);
  edge.setStroke(1,night?0x33ffffff:0x15000000);
  setForeground(edge);
  int pad=dp(6),h=dp(DockMotion.HEIGHT);
  if(rotated)pill.setPadding(0,pad,0,pad);
  else pill.setPadding(pad,0,pad,0);
  addView(pill,new LayoutParams(rotated?h:-2,rotated?-2:h,Gravity.CENTER));
 }
 private void position(float progress){
  position=progress;
  moveWindow.accept(Math.round(DockMotion.bottom(progress)*getResources().getDisplayMetrics().density));
 }
 void pull(float progress){
  if(settling!=null)settling.cancel();
  position(Math.max(0,Math.min(1,progress)));
 }
 void settle(){
  if(settling!=null)settling.cancel();
  if(position==1)return;
  settling=android.animation.ValueAnimator.ofFloat(position,1);
  settling.setDuration(190);
  settling.setInterpolator(new android.view.animation.OvershootInterpolator(.65f));
  settling.addUpdateListener(a->position((Float)a.getAnimatedValue()));
  settling.start();
 }
 void stash(Runnable finish){
  if(settling!=null)settling.cancel();
  settling=android.animation.ValueAnimator.ofFloat(position,0);
  settling.setDuration(DockSwitchMotion.STASH);
  settling.setInterpolator(t->DockSwitchMotion.spring(t,250,DockSwitchMotion.STASH));
  settling.addUpdateListener(a->position((Float)a.getAnimatedValue()));
  settling.addListener(new android.animation.AnimatorListenerAdapter(){
   boolean cancelled;
   @Override public void onAnimationCancel(android.animation.Animator a){cancelled=true;}
   @Override public void onAnimationEnd(android.animation.Animator a){
    if(!cancelled){settling=null;finish.run();}
   }
  });
  settling.start();
 }
 void resetMotion(){
  dragging=false;
  recycleTracker();
  if(settling!=null)settling.cancel();
  position=1;
 }
 private void track(MotionEvent event){
  if(tracker==null)return;
  // The popup itself follows the drag. Measure speed in screen coordinates.
  MotionEvent screen=MotionEvent.obtain(event);
  screen.setLocation(along(event),outward(event));
  tracker.addMovement(screen);
  screen.recycle();
 }
 private void recycleTracker(){
  if(tracker!=null){tracker.recycle();tracker=null;}
 }
 @Override protected void onDetachedFromWindow(){
  resetMotion();
  super.onDetachedFromWindow();
 }
 @Override public boolean onInterceptTouchEvent(MotionEvent event){
  switch(event.getActionMasked()){
   case MotionEvent.ACTION_DOWN:
    recycleTracker();
    tracker=android.view.VelocityTracker.obtain();
    track(event);
    downX=along(event);downY=outward(event);dragging=false;
    break;
   case MotionEvent.ACTION_MOVE:
    float dy=outward(event)-downY;
    track(event);
    if(dy>touchSlop&&dy>Math.abs(along(event)-downX)){
     dragging=true;
     pull(1-dy/Ui.dp(getContext(),DockMotion.HEIGHT+DockMotion.BOTTOM));
     return true;
    }
    break;
   case MotionEvent.ACTION_UP:
   case MotionEvent.ACTION_CANCEL:
    recycleTracker();
    break;
  }
  return false;
 }
 @Override public boolean onTouchEvent(MotionEvent event){
  int action=event.getActionMasked();
  track(event);
  float dy=outward(event)-downY;
  if(dragging&&action==MotionEvent.ACTION_MOVE)pull(1-dy/Ui.dp(getContext(),DockMotion.HEIGHT+DockMotion.BOTTOM));
  if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
   float velocity=0;
   if(tracker!=null){tracker.computeCurrentVelocity(1000);velocity=tracker.getYVelocity();}
   recycleTracker();
   boolean wasDragging=dragging;
   dragging=false;
   if(wasDragging&&action==MotionEvent.ACTION_UP&&DockMotion.dismiss(dy/getResources().getDisplayMetrics().density,velocity,fling))
    dismiss.accept(event.getDownTime());
   else if(wasDragging)settle();
  }
  return true;
 }
 private float along(MotionEvent e){return DockMotion.along(rotated,e.getRawX(),e.getRawY());}
 private float outward(MotionEvent e){return DockMotion.outward(rotated,e.getRawX(),e.getRawY());}
 private LinearLayout.LayoutParams cellParams(int length,int thickness){
  return new LinearLayout.LayoutParams(rotated?thickness:length,rotated?length:thickness);
 }
 private int dp(int value){return Ui.dp(getContext(),value);}
 void bind(WorkbenchSession session,int availableWidth){
  setVisibility(VISIBLE);
  WorkbenchSlot active=session.slots.get(session.primary);
  if(availableWidth==width&&active==current&&order.size()==session.slots.size()&&order.containsAll(session.slots))return;
  width=availableWidth;
  order.clear();
  order.addAll(session.slots);
  order.sort((a,b)->Integer.compare(a.id,b.id));
  current=active;
  render();
 }
 private void render(){
  if(width<=0||order.isEmpty())return;
  pill.removeAllViews();
  boolean room=order.size()<Caps.MAX_TASKS;
  int cell=DockMotion.cell(width,dp(34),dp(58),order.size(),room);
  for(WorkbenchSlot slot:order){
   boolean active=slot==current;
   FrameLayout item=new FrameLayout(getContext());
   item.setSelected(active);
   item.setContentDescription(slot.label+(slot.sourceUserId==999?" 分身":"")+(active?"，当前应用":"，切换"));

   FrameLayout plate=new FrameLayout(getContext());
   if(active)plate.setBackground(Ui.bg(night?0x22ffffff:0x14000000,dp(17)));
   int size=Math.min(cell,dp(54));
   if(rotated)plate.setRotation(90);
   item.addView(plate,new LayoutParams(size,size,Gravity.CENTER));
   Drawable icon=slot.icon==null?null:slot.icon.getDrawable();
   if(icon==null){
    try{icon=getContext().getPackageManager().getActivityIcon(slot.component);}
    catch(android.content.pm.PackageManager.NameNotFoundException ignored){
     icon=getContext().getPackageManager().getDefaultActivityIcon();
    }
   }
   ImageView image=new ImageView(getContext());
   image.setImageDrawable(icon.getConstantState()==null?icon:icon.getConstantState().newDrawable().mutate());
   int edge=Math.min(size,dp(42));
   LayoutParams ip=new LayoutParams(edge,edge,Gravity.CENTER);
   ip.bottomMargin=dp(3);
   plate.addView(image,ip);
   item.setOnClickListener(v->selection.select(slot,false,image));
   item.setOnLongClickListener(v->{selection.select(slot,true,item);return true;});
   item.setOnTouchListener((v,event)->{
    int action=event.getActionMasked();
    if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
     boolean down=action==MotionEvent.ACTION_DOWN;
     float scale=down?.88f:1;
     image.animate().scaleX(scale).scaleY(scale).setDuration(down?75:150).start();
    }
    return false;
   });
   if(slot.sourceUserId==999){
    TextView badge=Ui.text(getContext(),"分",9,0xffffffff);
    badge.setGravity(Gravity.CENTER);
    badge.setBackground(Ui.bg(0xff2464db,dp(8)));
    plate.addView(badge,new LayoutParams(dp(16),dp(16),Gravity.BOTTOM|Gravity.END));
   }
   if(active){
    View mark=new View(getContext());
    mark.setBackground(Ui.bg(night?0xd9ffffff:0x99000000,dp(2)));
    LayoutParams mp=new LayoutParams(dp(12),Ui.dp(getContext(),2.5f),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
    mp.bottomMargin=dp(1);
    plate.addView(mark,mp);
   }
   pill.addView(item,cellParams(cell,-1));
  }
  {
   View divider=new View(getContext());
   divider.setBackground(Ui.bg(night?0x1affffff:0x1a000000,dp(1)));
   pill.addView(divider,cellParams(Ui.dp(getContext(),1.5f),dp(20)));
  }
  if(room){
   FrameLayout plus=new FrameLayout(getContext());
   int ink=night?0xe6ffffff:0xd9000000;
   for(int i=0;i<2;i++){
    View line=new View(getContext());
    line.setBackground(Ui.bg(ink,dp(2)));
    plus.addView(line,new LayoutParams(dp(i==0?22:2),dp(i==0?2:22),Gravity.CENTER));
   }
   plus.setContentDescription("添加应用");
   plus.setOnClickListener(v->add.run());
   pill.addView(plus,cellParams(cell,-1));
  }
  FrameLayout button=new FrameLayout(getContext());
  button.setContentDescription("工作台菜单");
  button.setOnClickListener(more);
  LinearLayout dots=new LinearLayout(getContext());
  dots.setOrientation(rotated?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
  for(int i=0;i<3;i++){
   View dot=new View(getContext());
   dot.setBackground(Ui.bg(night?0xe6ffffff:0xd9000000,dp(3)));
   LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(5),dp(5));
   params.setMargins(dp(2),dp(2),dp(2),dp(2));
   dots.addView(dot,params);
  }
  button.addView(dots,new LayoutParams(-2,-2,Gravity.CENTER));
  pill.addView(button,cellParams(cell,-1));
 }
}
