package io.github.xitc.windowdeck;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;

/**
 * Passive overlay service for the primary control-dots caption window and stationary
 * recovery covers. Keeps layout/release/close/hang flows decoupled from menu action UI.
 */
final class CaptionRecoveryOverlay {
 interface Host {
  Context context();
  Resources resources();
  Window window();
  WindowManager windowManager();
  CanvasStage stage();
  ControlDots more();
  boolean closing();
  int taskId();
  CardLayout.Result cardGeometry();
  WorkbenchSlot promotedPrimarySlot();
  void inputRole(WorkbenchSlot s,boolean isPrimary);
  void fitSurface(WorkbenchSlot s,int width,int height);
  void dismissPrimaryMenu();
 }

 private static final String TAG="WindowDeck";
 private final Host host;
 private final WorkbenchSession session;
 private final Handler handler;
 private final CanvasBinding rom;
 private final InteractionArbiter arbiter;

 final HashMap<Integer,Boolean> contentLight=new HashMap<>();
 Object controlBarCallback;
 boolean captionAttached;
 boolean recovering;
 Runnable recoveryFinish;

 CaptionRecoveryOverlay(Host host,WorkbenchSession session,Handler handler,CanvasBinding rom,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.handler=handler;this.rom=rom;this.arbiter=arbiter;
 }

 void prepareCoveredRecovery(Runnable mutation){
  arbiter.abort(InteractionArbiter.Kind.SIDE_SORT,"recovery");
  arbiter.abort(InteractionArbiter.Kind.LAYOUT_ANIMATION,"recovery");
  recovering=true;
  for(int i=0;i<session.slots.size();i++)host.inputRole(session.slots.get(i),i==session.primary);
  if(!host.closing())mutation.run();
 }

 void prepareRecovery(WorkbenchSlot excluded,Runnable mutation){
  arbiter.abort(InteractionArbiter.Kind.SIDE_SORT,"recovery");
  arbiter.abort(InteractionArbiter.Kind.LAYOUT_ANIMATION,"recovery");
  attachRecoveryCovers(excluded,mutation);
 }

 void preparePostCloseRecovery(WorkbenchSlot excluded,Runnable mutation){
  // Keep settled N-1 motionPoses intact while the stationary cover frame commits.
  attachRecoveryCovers(excluded,mutation);
 }

 private void attachRecoveryCovers(WorkbenchSlot excluded,Runnable mutation){
  recovering=true;
  for(int i=0;i<session.slots.size();i++){
   WorkbenchSlot active=session.slots.get(i);
   if(active==excluded||active.released||active.surface==null)continue;
   WorkbenchSlot promoted=host.promotedPrimarySlot();
   host.inputRole(active,promoted!=null?active==promoted:i==session.primary);
   if(active.recoveryCover==null){
    RecoveryCover cover=new RecoveryCover(host.context());
    try{
     Method snapshot=rom.viewApi.getDeclaredMethod("getSnapBitMap",boolean.class);
     snapshot.setAccessible(true);
     Bitmap bitmap=(Bitmap)snapshot.invoke(active.surface,false);
     if(bitmap!=null)cover.setBitmap(bitmap);
     Log.i(TAG,"recovery_cover slot="+active.id+" snapshot="+(bitmap!=null));
    }catch(Throwable e){
     Log.w(TAG,"recovery_snapshot_unavailable slot="+active.id,e);
    }
    active.recoveryCover=cover;
    active.card.addView(cover,1,new FrameLayout.LayoutParams(active.renderBounds.width(),active.renderBounds.height()));
    host.fitSurface(active,active.card.getWidth(),active.card.getHeight());
   }
  }
  // Submit the opaque covers before moveTaskToBack can hide sibling task leashes.
  host.stage().getViewTreeObserver().registerFrameCommitCallback(()->handler.post(()->{if(!host.closing())mutation.run();}));
  host.stage().invalidate();
 }

 void clearRecoveryCovers(){
  for(WorkbenchSlot active:session.slots)if(active.recoveryCover!=null){
   active.recoveryCover.setBitmap(null);
   active.card.removeView(active.recoveryCover);
   active.recoveryCover=null;
  }
 }

 boolean primaryLightContent(){
  if(!session.slots.isEmpty()&&session.primary>=0&&session.primary<session.slots.size()){
   Boolean known=contentLight.get(session.slots.get(session.primary).taskId);
   if(known!=null)return known;
  }
  return !MenuChrome.night(host.context());
 }

 void onContentLight(int taskId,boolean light){
  contentLight.put(taskId,light);
  Log.i(TAG,"control_bar_light task="+taskId+" light="+light);
  if(!session.slots.isEmpty()&&session.primary>=0&&session.primary<session.slots.size()&&session.slots.get(session.primary).taskId==taskId)layoutCaption();
 }

 void registerControlBarLight(){
  if(controlBarCallback!=null)return;
  try{
   Class<?> mgrCls=CanvasContract.require().manager;
   Object mgr=mgrCls.getMethod("getInstance").invoke(null);
   Class<?> face=Class.forName(CanvasContract.WINDOW_MANAGER+"$IEmbeddedWindowCallback");
   Object callback=Proxy.newProxyInstance(face.getClassLoader(),new Class[]{face},(proxy,method,args)->{
    if(method.getDeclaringClass()==Object.class){
     if("equals".equals(method.getName()))return proxy==args[0];
     if("hashCode".equals(method.getName()))return System.identityHashCode(proxy);
     if("toString".equals(method.getName()))return "WindowDeckControlBar";
    }
    if("notifyCanvasUpdateControlBar".equals(method.getName())&&args!=null&&args.length>=2&&args[0]!=null){
     int taskId=args[0].getClass().getField("taskId").getInt(args[0]);
     boolean light=Boolean.TRUE.equals(args[1]);
     handler.post(()->onContentLight(taskId,light));
    }
    return null;
   });
   mgrCls.getMethod("registerEmbeddedWindowContainerCallback",face,int.class).invoke(mgr,callback,host.taskId());
   controlBarCallback=callback;
   Log.i(TAG,"control_bar_callback task="+host.taskId());
  }catch(Throwable e){
   Log.w(TAG,"control_bar_callback_unavailable",e);
  }
 }

 void unregisterControlBarLight(){
  Object callback=controlBarCallback;controlBarCallback=null;
  if(callback==null)return;
  try{
   Class<?> mgrCls=CanvasContract.require().manager;
   Object mgr=mgrCls.getMethod("getInstance").invoke(null);
   Class<?> face=Class.forName(CanvasContract.WINDOW_MANAGER+"$IEmbeddedWindowCallback");
   mgrCls.getMethod("unregisterEmbeddedWindowContainerCallback",face,int.class).invoke(mgr,callback,host.taskId());
  }catch(Throwable e){
   Log.w(TAG,"control_bar_callback_release_failed",e);
  }
 }

 void detachCaption(){
  if(host.more()!=null){host.more().setAlpha(1f);host.more().setVisibility(View.VISIBLE);}
  if(!captionAttached||host.more()==null)return;
  try{host.windowManager().removeViewImmediate(host.more());}catch(Throwable ignored){}
  captionAttached=false;
 }

 void syncSwapCaption(float alpha){
  if(session.layoutMode==PaneLayout.TASKBAR){detachCaption();return;}
  if(arbiter.isActive(InteractionArbiter.Kind.LAYOUT_SWITCH_VISUALS)||host.promotedPrimarySlot()!=null||host.more()==null||session.slots.isEmpty()||host.closing()||host.stage()==null||host.stage().getWidth()<=0){
   detachCaption();return;
  }
  host.dismissPrimaryMenu();
  float clamped=Math.max(0f,Math.min(1f,alpha));
  applyCaptionWindow(false,clamped);
 }

 void layoutCaption(){
  if(session.layoutMode==PaneLayout.TASKBAR){detachCaption();return;}
  if(arbiter.isActive(InteractionArbiter.Kind.LAYOUT_SWITCH_VISUALS)||host.promotedPrimarySlot()!=null){detachCaption();return;}
  if(arbiter.isActive(InteractionArbiter.Kind.LAYOUT_ANIMATION))return;
  if(host.more()==null||session.slots.isEmpty()||host.closing()||host.stage()==null||host.stage().getWidth()<=0){detachCaption();return;}
  applyCaptionWindow(true,1f);
 }

 private void applyCaptionWindow(boolean touchable,float alpha){
  CardLayout.Result geometry=host.cardGeometry();
  if(geometry.cards.length==0){detachCaption();return;}
  int[] main=geometry.cards[Math.min(session.primary,geometry.cards.length-1)];
  android.util.DisplayMetrics dm=host.resources().getDisplayMetrics();
  float scale=ControlBarMetrics.scale(main[2],main[3],dm.widthPixels,dm.heightPixels);
  host.more().setLightContent(primaryLightContent());
  boolean visible=alpha>.005f;
  host.more().setVisibility(visible?View.VISIBLE:View.INVISIBLE);
  host.more().setAlpha(visible?alpha:0f);
  int w=ControlBarMetrics.hit(ControlBarMetrics.ASSET_W,dm.density,scale);
  int h=ControlBarMetrics.hit(ControlBarMetrics.ASSET_H,dm.density,scale);
  int[] loc=new int[2];host.stage().getLocationInWindow(loc);
  int x=loc[0]+main[0]+Math.max(0,(main[2]-w)/2);
  int y=loc[1]+main[1];
  int baseFlags=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
  int flags=touchable?baseFlags:(baseFlags|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
  WindowManager.LayoutParams lp;
  if(!captionAttached){
   if(!touchable&&!visible)return;
   android.os.IBinder token=host.window().getDecorView().getWindowToken();
   if(token==null){host.stage().post(this::layoutCaption);return;}
   lp=new WindowManager.LayoutParams(w,h,WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,flags,android.graphics.PixelFormat.TRANSLUCENT);
   lp.token=token;lp.gravity=Gravity.TOP|Gravity.LEFT;lp.setTitle("WindowDeckCaption");lp.x=x;lp.y=y;
   try{host.windowManager().addView(host.more(),lp);captionAttached=true;Log.i(TAG,"caption_attached x="+x+" y="+y+" w="+w+" h="+h+" scale="+scale);}
   catch(Throwable e){Log.w(TAG,"caption_attach_failed",e);return;}
  }else{
   lp=(WindowManager.LayoutParams)host.more().getLayoutParams();
   if(lp.x==x&&lp.y==y&&lp.width==w&&lp.height==h&&lp.flags==flags)return;
   lp.x=x;lp.y=y;lp.width=w;lp.height=h;lp.flags=flags;
   try{host.windowManager().updateViewLayout(host.more(),lp);}catch(Throwable e){Log.w(TAG,"caption_update_failed",e);}
  }
 }
}
