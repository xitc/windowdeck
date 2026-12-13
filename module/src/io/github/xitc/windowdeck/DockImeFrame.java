package io.github.xitc.windowdeck;

import android.graphics.Rect;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import java.lang.reflect.Method;

/** C17 scenario 2 subtracts the resident bar from its IME offset even in immersive mode. */
final class DockImeFrame {
 private WorkbenchSlot owner;
 private Method calculate,handle,report,restore;
 private boolean unavailable;

 void clear(){
  WorkbenchSlot old=owner;owner=null;
  if(old==null||old.released||old.surface==null)return;
  try{restore.invoke(old.surface);}
  catch(ReflectiveOperationException|RuntimeException e){Log.w("WindowDeck","dock_ime_restore_failed",e);}
 }

 void sync(WorkbenchActivity host){
  WorkbenchSession session=host.session;
  WorkbenchSlot slot=session.layoutMode==PaneLayout.TASKBAR&&session.primary>=0&&session.primary<session.slots.size()
    &&host.resumed()&&!host.stopped()&&!host.backgrounded()&&!host.closing()&&!host.rotatePrimaryIme()
    ?session.slots.get(session.primary):null;
  if(slot!=owner)clear();
  if(slot==null||unavailable||slot.released||slot.surface==null||slot.taskId<0||!slot.embedded){clear();return;}
  View view=slot.surface;
  WindowInsets insets=view.getRootWindowInsets();
  if(insets==null||!view.isLaidOut())return;
  int status=insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
  int w=host.stage().getWidth(),h=host.stage().getHeight();
  if(w<=0||h<=w||!slot.renderBounds.equals(new Rect(0,0,w,h))||status<=1){clear();return;}
  try{
   if(report==null){
    Class<?> type=host.rom.viewApi;
    restore=type.getMethod("setFlexibleFrame");
    calculate=type.getDeclaredMethod("calculateFrame");calculate.setAccessible(true);
    handle=type.getDeclaredMethod("calculateHandleFrame");handle.setAccessible(true);
    report=type.getDeclaredMethod("setFlexibleFrameBundle",Rect.class,Rect.class,Rect.class);
    report.setAccessible(true);
   }
   Rect actual=(Rect)calculate.invoke(view);
   if(!actual.equals(slot.renderBounds)){clear();return;}
   Rect adjusted=new Rect(actual);
   adjusted.bottom=ImeFloatGeometry.dockFrameHeight(h,status);
   // Only the height used by WMS changes. Preserve the View frame, input origin and task buffer.
   report.invoke(view,adjusted,handle.invoke(view),actual);
   owner=slot;
  }catch(ReflectiveOperationException|RuntimeException e){
   clear();unavailable=true;Log.w("WindowDeck","dock_ime_frame_unavailable",e);
  }
 }
}
