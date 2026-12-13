package io.github.xitc.windowdeck;

import android.app.BroadcastOptions;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.MotionEvent;

/** Observe the original display coordinates without claiming Launcher input. */
final class DockSwipe {
 static final String ACTION=BuildIdentity.APPLICATION_ID+".DOCK_SWIPE";
 private long downTime,token;
 private float x,y,density;
 private int rotation;
 private boolean preview,withdrawn;
 private float progress;
 private long lastFrame;
 private java.lang.ref.WeakReference<Object> owner;
 private long handoff=-1;
 private long released=-1;
 private long releasedToken;
 private boolean owned;
 private boolean checked,extended;

 void observe(Context context,MotionEvent event,int[] display,Bundle state){
  int action=event.getActionMasked();
  if(action==MotionEvent.ACTION_DOWN){
   released=-1;
   owned=checked=extended=withdrawn=false;
   owner=null;
   handoff=-1;
   progress=0;
   lastFrame=0;
   if(preview)send(context,"cancel");
   token=0;
   if(state==null||!state.getBoolean("dock")||state.getBoolean("hanging")||state.getInt("count")<=0)return;
   density=context.getResources().getDisplayMetrics().density;
   x=event.getX();y=event.getY();
   if(Math.abs(x-display[1]/2f)>display[1]*.23f||y<display[2]-22*density)return;
   rotation=display[0];downTime=event.getDownTime();token=state.getLong("instanceToken");
   return;
  }
  if(token==0)return;
  float rise=(y-event.getY())/density;
  if(event.getDownTime()!=downTime||event.getPointerCount()!=1||rotation!=display[0]
    ||action==MotionEvent.ACTION_CANCEL||Math.abs(event.getX()-x)>36*density
    ||state==null||!state.getBoolean("dock")||state.getBoolean("hanging")||state.getLong("instanceToken")!=token){
   if(preview)send(context,"cancel");
   token=0;
  }else if(rise>DockMotion.HANDOFF){
   if(owned&&action==MotionEvent.ACTION_MOVE)handoff=downTime;
   if(preview)send(context,"cancel");
   token=0;
  }else if(action==MotionEvent.ACTION_UP){
   if(rise>=DockMotion.CONFIRM||preview){
    withdrawn=rise<DockMotion.CONFIRM;
    released=downTime;releasedToken=token;
   }
   token=0;
  }else if(owned){
   float next=DockMotion.progress(rise);
   if(next!=progress&&(next==0||next==1||event.getEventTime()-lastFrame>=16)){
    progress=next;
    lastFrame=event.getEventTime();
    send(context,"preview");
   }
  }
 }
 MotionEvent homeEvent(MotionEvent event,Object consumer){
  if(handoff<0||owner==null||consumer!=owner.get()||event.getDownTime()!=handoff)return null;
  int action=event.getActionMasked();
  if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL)handoff=-1;
  float offset=DockMotion.offset((y-event.getY())/density)*density;
  if(offset<=0)return null;
  MotionEvent copy=MotionEvent.obtainNoHistory(event);
  copy.offsetLocation(0,offset);
  return copy;
 }
 boolean holdMove(MotionEvent event,Bundle state,Object consumer,CornerGestureContract contract) throws Exception {
  if(token==0||event.getDownTime()!=downTime||event.getActionMasked()!=MotionEvent.ACTION_MOVE)return false;
  if(!checked){
   checked=true;
   // 17.5.5 stores GestureState on the consumer before the swipe handler exists.
   java.lang.reflect.Field field=RomSymbols.field(contract.consumer,"s");
   if(!contract.gestureState.getType().isAssignableFrom(field.getType()))return false;
   field.setAccessible(true);
   int task=(Integer)contract.runningTask.invoke(field.get(consumer));
   owned=task>=0&&state!=null&&state.getLong("instanceToken")==token&&state.getInt("containerTaskId",-1)==task;
   if(owned)owner=new java.lang.ref.WeakReference<>(consumer);
  }
  if(owner==null||owner.get()!=consumer)return false;
  if(owned&&!extended&&y-event.getY()>=DockMotion.START*density){
   extended=true;
   try{extendPendingSwipe(consumer.getClass().getClassLoader());}
   catch(ReflectiveOperationException|RuntimeException e){
    android.util.Log.w("WindowDeck","dock_timeout_unavailable",e);
   }
  }
  return owned;
 }
 private void extendPendingSwipe(ClassLoader loader) throws ReflectiveOperationException {
  // Only defer the existing no-move timer for the very same DOWN. The ROM
  // still removes it on release/cancel and owns all subsequent gestures.
  Class<?> type=loader.loadClass("com.oplus.quickstep.gesture.helper.b");
  Object provider=type.getField("B").get(null);
  Object helper=provider.getClass().getMethod("get").invoke(provider);
  MotionEvent start=(MotionEvent)type.getField("k").get(helper);
  if(start==null||start.getDownTime()!=downTime)return;
  android.os.Handler handler=(android.os.Handler)type.getField("a").get(helper);
  Runnable timeout=(Runnable)type.getField("x").get(helper);
  if(handler!=null&&timeout!=null&&handler.hasCallbacks(timeout)){
   handler.removeCallbacks(timeout);
   handler.postDelayed(timeout,4500);
  }
 }
 boolean released(MotionEvent event){
  return event.getActionMasked()==MotionEvent.ACTION_UP&&released==event.getDownTime();
 }
 boolean finish(Context context,int task,Bundle state){
  if(owned&&task<0&&state!=null)task=state.getInt("containerTaskId",-1);
  released=-1;
  boolean matched=task>=0&&state!=null&&state.getBoolean("dock")&&!state.getBoolean("hanging")
    &&state.getLong("instanceToken")==releasedToken&&state.getInt("containerTaskId",-1)==task;
  token=releasedToken;
  try{send(context,matched&&!withdrawn?"show":"cancel");}
  finally{token=0;}
  return matched;
 }
 boolean tracking(){return token!=0;}
 private void send(Context context,String phase){
  preview="preview".equals(phase);
  Intent intent=new Intent(ACTION).setPackage("com.oplus.pscanvas")
   .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY|Intent.FLAG_RECEIVER_FOREGROUND)
   .putExtra("progress",progress).putExtra("sent",android.os.SystemClock.uptimeMillis()).putExtra("token",token).putExtra("phase",phase).putExtra("down",downTime);
  BroadcastOptions options=BroadcastOptions.makeBasic();
  options.setShareIdentityEnabled(true);
  options.setDeferralPolicy(BroadcastOptions.DEFERRAL_POLICY_NONE);
  context.sendBroadcast(intent,null,options.toBundle());
 }
}
