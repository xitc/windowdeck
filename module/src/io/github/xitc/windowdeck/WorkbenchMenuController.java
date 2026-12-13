package io.github.xitc.windowdeck;

import android.animation.*;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.window.OnBackAnimationCallback;
import android.window.BackEvent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import android.window.OnBackInvokedDispatcher;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.Executor;

/** Owns primary menu, size slider, pin toggle, and modal popup tracking. */
final class WorkbenchMenuController {
 interface Host {
  Activity activity();
  boolean backgrounded();
  void cancelAnimation();
  CardLayout.Result cardGeometry();
  void chooseApp(WorkbenchSlot replacing);
  boolean closing();
  Context context();
  void exitToFullscreen();
  boolean focusPrimary(String reason);
  boolean initialized();
  void layoutCards(boolean animate);
  int layoutMode();
  int mainWindowPercent();
  ControlDots more();
  void removeSlot(WorkbenchSlot s);
  Resources resources();
  void scheduleLayout();
  void setMainWindowPercent(int value);
  CanvasStage stage();
  boolean stopped();
  boolean resumed();
  void toggleLayout();
  void toggleTaskbar();
  void hideTaskbar();
  boolean dockRotated();
  boolean sideOnRight();
  void toggleSidePosition();
  void pinGroupShortcut();
  Window window();
 }

 final WorkbenchSession session;
 final Handler handler;
 final CanvasBinding rom;
 final InteractionArbiter arbiter;
 final Host host;
 WorkbenchMenuController(Host host,WorkbenchSession session,Handler handler,CanvasBinding rom,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.handler=handler;this.rom=rom;this.arbiter=arbiter;
 }

 private static final String TAG="WindowDeck";

 PopupWindow primaryPopup;
 int modalWindows;
 WorkbenchSlot dragging;


 void togglePin(WorkbenchSlot s){
  if(arbiter.anyActive(InteractionArbiter.DRAG_ABORT_TARGETS|InteractionArbiter.Kind.RECOVERY.bit()))return;
  if(!s.pinned)for(WorkbenchSlot other:session.slots)if(other.pinned){Toast.makeText(host.context(),"请先取消固定 "+other.label,Toast.LENGTH_SHORT).show();return;}
  host.cancelAnimation();s.pinned=!s.pinned;host.layoutCards(false);Log.i(TAG,"pin slot="+s.id+" pinned="+s.pinned);
 }
 void clearLegacyDrag(){if(dragging!=null){WorkbenchSlot old=dragging;dragging=null;if(old.card!=null)old.card.resetGesture();}}
 void cancelDrag(){arbiter.abortDrags("cancel_drag");}
 boolean beginDrag(WorkbenchSlot s){
  if(arbiter.anyActive(InteractionArbiter.Kind.SIDE_SORT.bit()|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.LAYOUT_ANIMATION.bit()|InteractionArbiter.Kind.LEGACY_DRAG.bit())||host.closing()||s.released||s.pinned||session.slots.indexOf(s)==session.primary||s.taskId<0)return false;
  dragging=s;Log.i(TAG,"drag_start slot="+s.id);return true;
 }
 void finishDrag(WorkbenchSlot s,boolean commit){
  if(dragging!=s)return;dragging=null;
  Log.i(TAG,"drag_end slot="+s.id+" commit="+commit);
  if(commit)host.removeSlot(s);
 }
 void dismissPrimaryMenu(){PopupWindow popup=primaryPopup;primaryPopup=null;if(popup!=null&&popup.isShowing())popup.dismiss();}
 Runnable trackPrimaryPopup(PopupWindow popup){
  primaryPopup=popup;
  boolean[] dismissed={false};
  Runnable finish=()->{
   // COUI notifies when dismissal starts and again when its animated window is removed.
   if(dismissed[0])return;dismissed[0]=true;
   if(primaryPopup==popup)primaryPopup=null;
   modalWindows=Math.max(0,modalWindows-1);handler.post(()->host.focusPrimary("menu_dismiss"));
  };
  popup.setOnDismissListener(finish::run);modalWindows++;
  return finish;
 }
 Runnable trackPickerPopup(PopupWindow popup){return trackPickerPopup(popup,()->true);}
 Runnable trackPickerPopup(PopupWindow popup,java.util.function.BooleanSupplier restoreFocus){
  primaryPopup=popup;
  boolean[] dismissed={false};
  Runnable finish=()->{
   if(dismissed[0])return;dismissed[0]=true;
   if(primaryPopup==popup)primaryPopup=null;
   modalWindows=Math.max(0,modalWindows-1);
   if(restoreFocus==null||restoreFocus.getAsBoolean())handler.post(()->host.focusPrimary("menu_dismiss"));
  };
  popup.setOnDismissListener(finish::run);modalWindows++;
  return finish;
 }
 private PopupWindow dockPopup;
 void dismissDockMenu(){
  if(dockPopup!=null&&primaryPopup==dockPopup)dismissPrimaryMenu();
 }
 void dockClose(WorkbenchSlot target,View anchor){
  if(target.released||!session.slots.contains(target))return;
  dockMenu(anchor,new String[]{"关闭"},new int[]{MenuChrome.CLOSE},which->{
   if(session.layoutMode!=PaneLayout.TASKBAR||target.released||!session.slots.contains(target)||host.closing())return;
   host.hideTaskbar();
   host.removeSlot(target);
  });
 }
 private void dockMenu(View anchor,String[] labels,int[] glyphs,java.util.function.IntConsumer action){
  if(primaryPopup!=null||!anchor.isAttachedToWindow()||!host.resumed()||host.closing())return;
  boolean rotated=host.dockRotated(),night=MenuChrome.night(host.context());
  Context context=MenuChrome.themed(host.context(),night);
  int color=night?ControlBarMetrics.MENU_TEXT_NIGHT:ControlBarMetrics.MENU_TEXT;
  int span=rotated?host.stage().getHeight():host.stage().getWidth();
  int depth=rotated?host.stage().getWidth():host.stage().getHeight();
  int margin=Ui.dp(context,10),width=Math.min(span-2*margin,Ui.dp(context,labels.length==1?136:196));
  int[] loc=new int[2];anchor.getLocationOnScreen(loc);
  int center=rotated?loc[1]+anchor.getHeight()/2:loc[0]+anchor.getWidth()/2;
  int bottom=rotated?loc[0]+anchor.getWidth():depth-loc[1];
  if(width<=0||depth<=bottom+margin)return;
  FrameLayout root=new FrameLayout(context);
  root.setOnClickListener(v->dismissDockMenu());
  FrameLayout surface=new FrameLayout(context);
  if(rotated)surface.setRotation(90);
  root.addView(surface,new FrameLayout.LayoutParams(span,depth,Gravity.CENTER));
  LinearLayout rows=new LinearLayout(context);
  rows.setOrientation(LinearLayout.VERTICAL);
  PopupWindow popup=new PopupWindow(root,host.stage().getWidth(),host.stage().getHeight(),true);
  for(int i=0;i<labels.length;i++){
   int index=i;
   rows.addView(MenuChrome.row(context,labels[i],glyphs[i],color,false,v->{
    if(primaryPopup!=popup||!anchor.isAttachedToWindow()||!host.resumed())return;
    dismissPrimaryMenu();
    action.accept(index);
   }),new LinearLayout.LayoutParams(-1,-2));
  }
  View panel=MenuChrome.panel(rows,night);
  panel.setClickable(true);
  FrameLayout.LayoutParams bounds=new FrameLayout.LayoutParams(width,-2,Gravity.BOTTOM|Gravity.LEFT);
  bounds.leftMargin=DockMotion.menuStart(center,span,width,margin);
  bounds.bottomMargin=bottom+margin;
  surface.addView(panel,bounds);
  popup.setClippingEnabled(false);
  popup.setIsLaidOutInScreen(true);
  popup.setBackgroundDrawable(new ColorDrawable(0));
  popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
  popup.setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL);
  dockPopup=popup;
  Runnable finish=trackPrimaryPopup(popup);
  popup.setOnDismissListener(()->{if(dockPopup==popup)dockPopup=null;finish.run();});
  try{popup.showAtLocation(host.stage(),Gravity.TOP|Gravity.LEFT,0,0);}
  catch(WindowManager.BadTokenException e){dockPopup=null;finish.run();Log.w(TAG,"dock_popup_failed",e);}
 }
 void primaryMenu(){primaryMenu(null);}
 void primaryMenu(View anchor){
  boolean taskbar=host.layoutMode()==PaneLayout.TASKBAR;
  if(taskbar!=(anchor!=null))return;
  if(arbiter.anyActive(InteractionArbiter.Kind.SIDE_SORT.bit()|InteractionArbiter.Kind.TASK_ROTATION.bit()|InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.LEGACY_DRAG.bit()|InteractionArbiter.Kind.REPLACEMENT_RETIRING.bit())||host.closing()||session.slots.isEmpty()||(!taskbar&&(host.more()==null||host.more().getVisibility()!=View.VISIBLE))||host.stage()==null||host.stage().getWidth()<=0)return;
  dismissPrimaryMenu();
  WorkbenchSlot main=session.slots.get(session.primary);
  CardLayout.Result geometry=host.cardGeometry();
  if(geometry.cards.length==0)return;
  int[] card=geometry.cards[Math.min(session.primary,geometry.cards.length-1)];
  boolean night=MenuChrome.night(host.context());
  int color=night?ControlBarMetrics.MENU_TEXT_NIGHT:ControlBarMetrics.MENU_TEXT;
  int width=ControlBarMetrics.menuWidth(host.resources().getDisplayMetrics().density);
  Context menuContext=MenuChrome.themed(host.context(),night);
  boolean sidePosition=host.layoutMode()==PaneLayout.LEFT_RIGHT;
  boolean canPinShortcut=session.slots.size()>=ShortcutGroup.MIN_APPS;
  ArrayList<String> itemList=new ArrayList<>(6);
  ArrayList<Integer> glyphList=new ArrayList<>(6);
  ArrayList<Integer> actionList=new ArrayList<>(6);
  itemList.add("全屏");glyphList.add(MenuChrome.FULLSCREEN);actionList.add(0);
  if(!taskbar){itemList.add("切换布局");glyphList.add(MenuChrome.LAYOUT);actionList.add(1);}
  itemList.add(taskbar?"返回原布局":"任务栏布局");glyphList.add(MenuChrome.LAYOUT);actionList.add(6);
  itemList.add("替换应用");glyphList.add(MenuChrome.REPLACE);actionList.add(2);
  if(sidePosition){itemList.add(host.sideOnRight()?"侧窗移至左侧":"侧窗移至右侧");glyphList.add(MenuChrome.LAYOUT);actionList.add(4);}
  if(canPinShortcut){itemList.add("添加到桌面");glyphList.add(MenuChrome.SHORTCUT);actionList.add(5);}
  if(!taskbar){itemList.add("关闭");glyphList.add(MenuChrome.CLOSE);actionList.add(3);}
  String[] items=itemList.toArray(new String[0]);
  int[] glyphs=new int[glyphList.size()];
  for(int i=0;i<glyphs.length;i++)glyphs[i]=glyphList.get(i);
  java.util.function.IntConsumer action=which->{
   if(which<0||which>=actionList.size())return;
   dismissPrimaryMenu();
   if(host.closing()||arbiter.anyActive(InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.REPLACEMENT_RETIRING.bit())||dragging!=null||session.slots.isEmpty()||session.slots.get(session.primary)!=main)return;
   if(taskbar)host.hideTaskbar();
   int code=actionList.get(which);
   if(code==0)host.exitToFullscreen();
   else if(code==1)host.toggleLayout();
   else if(code==6)host.toggleTaskbar();
   else if(code==2)host.chooseApp(main);
   else if(code==3)host.removeSlot(main);
   else if(code==4)host.toggleSidePosition();
   else if(code==5)host.pinGroupShortcut();
  };
  if(taskbar){dockMenu(anchor,items,glyphs,action);return;}
  int[] loc=new int[2];host.stage().getLocationOnScreen(loc);
  android.util.DisplayMetrics dm=host.resources().getDisplayMetrics();
  int anchorX=loc[0]+card[0]+card[2]/2;
  int y=ControlBarMetrics.menuTop(loc[1]+card[1],dm.density);
  PopupWindow nativePopup=MenuChrome.popup(menuContext,items,glyphs,color,host.layoutMode()==PaneLayout.TOP_BOTTOM,
   (parent,view,which,id)->action.accept(which));
  if(nativePopup!=null){
   Runnable finish=trackPrimaryPopup(nativePopup);
   try{
    MenuChrome.showPopup(nativePopup,host.window().getDecorView(),anchorX,y);
    if(nativePopup.isShowing()){
     Log.i(TAG,"primary_menu_open native=true anchor_x="+anchorX+" y="+y+" night="+night);return;
    }
    Log.w(TAG,"menu_native_popup_not_shown");
   }catch(Throwable e){Log.w(TAG,"menu_native_popup_show_failed",e);}
   MenuChrome.abortPopup(nativePopup);finish.run();
  }
  LinearLayout panel=new LinearLayout(menuContext);panel.setOrientation(LinearLayout.VERTICAL);
  for(int i=0;i<items.length;i++){
   final int which=i;
   panel.addView(MenuChrome.row(panel.getContext(),items[i],glyphs[i],color,host.layoutMode()==PaneLayout.TOP_BOTTOM,v->action.accept(which)),new LinearLayout.LayoutParams(-1,-2));
  }
  View chrome=MenuChrome.panel(panel,night);
  int x=anchorX-width/2;
  int left=loc[0],span=host.stage().getWidth();
  x=Math.max(left,Math.min(x,Math.max(left,left+span-width)));
  // C17's popup root spans the window. A panel-sized window clips the native
  // elevation shadow into a gray rectangle at the rounded corners.
  FrameLayout popupRoot=new FrameLayout(panel.getContext());
  popupRoot.setClipChildren(false);popupRoot.setClipToPadding(false);
  popupRoot.setOnClickListener(v->dismissPrimaryMenu());
  chrome.setClickable(true);
  FrameLayout.LayoutParams menuBounds=new FrameLayout.LayoutParams(width,-2,Gravity.TOP|Gravity.LEFT);
  menuBounds.leftMargin=x;menuBounds.topMargin=y;
  MenuEntrance.prepare(chrome,anchorX-x,false);
  popupRoot.addView(chrome,menuBounds);
  PopupWindow popup=new PopupWindow(popupRoot,dm.widthPixels,dm.heightPixels,true);popup.setOutsideTouchable(true);popup.setElevation(0);
  popup.setAnimationStyle(0);
  popup.setClippingEnabled(false);popup.setIsLaidOutInScreen(true);
  popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
  popup.setBackgroundDrawable(new ColorDrawable(0));
  popup.setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL);
  Runnable finish=trackPrimaryPopup(popup);
  try{popup.showAtLocation(host.window().getDecorView(),Gravity.TOP|Gravity.LEFT,0,0);Log.i(TAG,"primary_menu_open native=false x="+x+" y="+y+" night="+night);}
  catch(Throwable e){popup.dismiss();finish.run();Log.w(TAG,"primary_menu_failed",e);}
 }
 void primarySizeSlider(){
  if(!host.resumed()||host.closing()||host.stopped()||host.backgrounded()||session.slots.isEmpty()||arbiter.anyActive(InteractionArbiter.BACK_READY_BLOCKERS|InteractionArbiter.Kind.PENDING_ENTRANCE.bit()|InteractionArbiter.Kind.ARRIVAL.bit()|InteractionArbiter.Kind.ADD_ANIMATION.bit())||host.more()==null||host.more().getVisibility()!=View.VISIBLE||host.stage()==null||!host.stage().isShown())return;
  dismissPrimaryMenu();WorkbenchSlot main=session.slots.get(session.primary);
  final PopupWindow[] owned={null};boolean[] finished={false};
  Runnable finish=()->{
   if(finished[0])return;finished[0]=true;
   if(primaryPopup==owned[0])primaryPopup=null;
   modalWindows=Math.max(0,modalWindows-1);handler.post(()->host.focusPrimary("size_slider_dismiss"));
  };
  PopupWindow popup=MainWindowSizePopup.create(host.activity(),host.more(),host.mainWindowPercent(),percent->{
   if(host.closing()||host.stopped()||host.backgrounded()||arbiter.anyActive(InteractionArbiter.Kind.RECOVERY.bit()|InteractionArbiter.Kind.LAYOUT_ANIMATION.bit()|InteractionArbiter.Kind.TASK_ROTATION.bit()|InteractionArbiter.Kind.ARRIVAL.bit())||session.slots.isEmpty()||session.slots.get(session.primary)!=main)return false;
   if(host.mainWindowPercent()!=percent){host.setMainWindowPercent(percent);host.scheduleLayout();}
   return true;
  },percent->MainWindowSettings.write(host.context(),percent),finish);
  owned[0]=popup;primaryPopup=popup;modalWindows++;
  try{popup.showAtLocation(host.window().getDecorView(),Gravity.TOP|Gravity.LEFT,0,0);Log.i(TAG,"main_size_slider_open percent="+host.mainWindowPercent());}
  catch(Throwable e){popup.dismiss();finish.run();Log.w(TAG,"main_size_slider_failed",e);}
 }
 void refreshMainWindowSize(){
  int value=MainWindowSettings.read(host.context(),host.mainWindowPercent());
  if(value==host.mainWindowPercent())return;
  host.setMainWindowPercent(value);dismissPrimaryMenu();
  Log.i(TAG,"main_window_percent="+value);
  if(host.initialized()&&!host.closing()&&host.stage()!=null)host.scheduleLayout();
 }
}
