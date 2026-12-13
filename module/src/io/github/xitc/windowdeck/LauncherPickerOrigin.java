package io.github.xitc.windowdeck;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Picture;
import android.graphics.drawable.Drawable;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** C17 17.5.5 icon geometry available before the ROM creates its PreStart3 thumbnail. */
final class LauncherPickerOrigin {
 static final String EXTRA="pickerIconOrigin";
 private static final String VIEW_ORIGIN="windowdeck_picker_icon_origin";
 private static final long MAX_AGE_MS=1500;

 private interface OriginReader {
  Bundle read(View view,Intent intent,boolean prestart) throws ReflectiveOperationException;
 }
 private static OriginReader reader;
 private static volatile Bundle touchOrigin;
 private static final java.util.concurrent.atomic.AtomicReference<Bundle> folderOrigin=new java.util.concurrent.atomic.AtomicReference<>();

 static void install(ClassLoader loader){
  try{
   Class<?> launcher=loader.loadClass("com.android.launcher3.Launcher");
   Class<?> base=loader.loadClass("com.android.launcher3.anim.OplusBaseAppTransitionHelper");
   Class<?> helper=loader.loadClass("com.android.launcher3.anim.OplusLauncherAppTransitionHelperV2");
   Class<?> thumb=loader.loadClass("com.android.launcher3.anim.ThumbSurfaceControlUtils");
   Class<?> floating=loader.loadClass("com.android.launcher3.views.FloatingIconView");
   Field user=loader.loadClass("com.android.launcher3.model.data.ItemInfo").getField("user");
   Field fromDown=thumb.getDeclaredField("isPreStartFromDown");
   Method processing=thumb.getDeclaredMethod("isPreStartProcessing");
   Method getLauncher=base.getMethod("getMLauncher");
   Method dragLayer=launcher.getMethod("getDragLayer");
   Method bounds=floating.getDeclaredMethod("getLocationBoundsForView",launcher,View.class,
     boolean.class,RectF.class,Rect.class);
   Method preStart=helper.getDeclaredMethod("getAppScreenshotForPreStart3",Intent.class,
     loader.loadClass("mn6"),View.class,loader.loadClass("xs8"));
   if(user.getType()!=UserHandle.class||fromDown.getType()!=boolean.class||!Modifier.isStatic(fromDown.getModifiers())
     ||processing.getReturnType()!=boolean.class||!Modifier.isStatic(processing.getModifiers())
     ||!launcher.isAssignableFrom(getLauncher.getReturnType())||!View.class.isAssignableFrom(dragLayer.getReturnType())
     ||bounds.getReturnType()!=void.class||!Modifier.isStatic(bounds.getModifiers())||preStart.getReturnType()!=void.class)
    throw new NoSuchMethodException("picker icon origin contract");
   fromDown.setAccessible(true);
   Method currentLauncher=loader.loadClass("com.android.launcher3.stack.utils.CommonUtils").getMethod("getLauncher");
   Method itemComponent=user.getDeclaringClass().getMethod("getTargetComponent");
   Class<?> folderItem=loader.loadClass("com.android.launcher3.folder.big.BigFolderItemIcon");
   Method folderParent=folderItem.getMethod("getParentFolderIcon"),folderInfo=folderItem.getMethod("getItemInfo");

   reader=(view,intent,prestart)->{
     if(!LauncherExistingAppHook.launcherIcon(intent))return null;
     boolean folder=folderItem.isInstance(view);
     View attached=folder?(View)folderParent.invoke(view):view;
     if(attached==null||!attached.isAttachedToWindow())return null;
     Object item=folder?folderInfo.invoke(view):view.getTag();
     if(!user.getDeclaringClass().isInstance(item)||!Process.myUserHandle().equals(user.get(item)))return null;
     if(!prestart&&!intent.getComponent().equals(itemComponent.invoke(item)))return null;
     Bundle selection=LiveWorkbenchState.launch(intent.getComponent().getPackageName(),Process.myUid()/100000);
     if(selection==null||!selection.getBoolean("replacing")||Boolean.TRUE.equals(processing.invoke(null)))return null;
     Object owner=currentLauncher.invoke(null);
     if(owner==null)return null;
     View layer=(View)dragLayer.invoke(owner);
     Display display=attached.getDisplay();
     if(display==null||layer==null||!layer.isAttachedToWindow()||layer.getDisplay()==null
       ||layer.getDisplay().getDisplayId()!=display.getDisplayId()
       ||display.getDisplayId()!=Display.DEFAULT_DISPLAY||display.getRotation()!=0)return null;
     RectF box=new RectF();
     bounds.invoke(null,owner,view,true,box,new Rect());
     int[] location=new int[2];layer.getLocationOnScreen(location);box.offset(location[0],location[1]);
     Rect pixels=new Rect();box.round(pixels);
     WindowManager windows=view.getContext().getSystemService(WindowManager.class);
     if(windows==null)return null;
     Rect viewport=windows.getMaximumWindowMetrics().getBounds();
     if(pixels.isEmpty()||viewport.height()<=viewport.width()||!viewport.contains(pixels))return null;
     Bundle origin=geometry(selection,pixels,viewport,display);
     origin.putString("component",intent.getComponent().flattenToString());
     origin.putString("source",folder?"folder":"view");
     if(!LauncherOpenChannels.read(origin,loader,view,new RectF(pixels),new RectF(viewport),prestart))return null;
     int[] glyph=readGlyph(view,folder);
     if(glyph!=null)origin.putIntArray("pickerGlyph",glyph);
     return origin;
   };
   XposedBridge.hookMethod(preStart,new XC_MethodHook(){
    @Override protected void beforeHookedMethod(MethodHookParam p) throws ReflectiveOperationException {
     if(Looper.myLooper()!=Looper.getMainLooper())return;
     Intent intent=(Intent)p.args[0];View view=(View)p.args[2];
     if(view==null)return;
     XposedHelpers.removeAdditionalInstanceField(view,VIEW_ORIGIN);
     if(!LauncherExistingAppHook.launcherIcon(intent))return;
     Bundle active=LiveWorkbenchState.launch(intent.getComponent().getPackageName(),Process.myUid()/100000);
     if(active==null||!active.getBoolean("replacing")||Boolean.TRUE.equals(processing.invoke(null)))return;
     Bundle origin=reader.read(view,intent,true);
     fromDown.setBoolean(null,false);
     if(origin!=null)XposedHelpers.setAdditionalInstanceField(view,VIEW_ORIGIN,origin);
     p.setResult(null);
     Log.i("WindowDeck","picker_prestart_skipped session="+active.getLong("selectionSession"));
    }
   });
   Method folderClick=loader.loadClass("com.android.launcher3.touch.OplusItemClickHandler").getDeclaredMethod(
     "onClickBigFolderSmallIcon",View.class,loader.loadClass("com.android.launcher3.model.data.WorkspaceItemInfo"),launcher,String.class);
   XposedBridge.hookMethod(folderClick,new XC_MethodHook(){
    @Override protected void beforeHookedMethod(MethodHookParam p) throws ReflectiveOperationException {
     folderOrigin.set(null);
     View view=(View)p.args[0];Object item=p.args[1];
     if(Looper.myLooper()!=Looper.getMainLooper()||!folderItem.isInstance(view)||item==null||folderInfo.invoke(view)!=item)return;
     Intent intent=(Intent)XposedHelpers.callMethod(item,"getIntent");
     Bundle origin=reader.read(view,intent,false);
     if(origin!=null){
      folderOrigin.set(origin);
      new android.os.Handler(Looper.getMainLooper()).postDelayed(()->folderOrigin.compareAndSet(origin,null),MAX_AGE_MS);
     }
    }
   });
   installTouchOrigin(loader,launcher);
   Log.i("WindowDeck","picker_icon_origin_ready");
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
   Log.w("WindowDeck","picker_icon_origin_unavailable",e);
  }
 }

 // Only copy the selected item's drawable. A missing drawable still has a valid launch origin.
 private static final int GLYPH_SIZE=128;
 private static int[] readGlyph(View view,boolean folder){
  try{
   Object drawable=view.getClass().getMethod(folder?"getDrawable":"getIcon").invoke(view);
   if(!(drawable instanceof Drawable))return null;
   Drawable source=(Drawable)drawable;
   if(source.getConstantState()==null)return null;
   Drawable copy=source.getConstantState().newDrawable(view.getResources()).mutate();
   if(copy==source)return null;
   copy.setState(source.getState());copy.setLevel(source.getLevel());
   copy.setBounds(0,0,GLYPH_SIZE,GLYPH_SIZE);
   Picture picture=new Picture();
   try{copy.draw(picture.beginRecording(GLYPH_SIZE,GLYPH_SIZE));}
   finally{picture.endRecording();}
   Bitmap bitmap=Bitmap.createBitmap(picture,GLYPH_SIZE,GLYPH_SIZE,Bitmap.Config.ARGB_8888);
   try{
    // Ordered broadcasts must not carry bitmap file descriptors.
    int[] pixels=new int[GLYPH_SIZE*GLYPH_SIZE];
    bitmap.getPixels(pixels,0,GLYPH_SIZE,0,0,GLYPH_SIZE,GLYPH_SIZE);
    return pixels;
   }finally{bitmap.recycle();}
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){return null;}
 }
 static Bitmap glyph(Bundle origin){
  int[] pixels=origin.getIntArray("pickerGlyph");
  if(pixels==null||pixels.length!=GLYPH_SIZE*GLYPH_SIZE)return null;
  return Bitmap.createBitmap(pixels,GLYPH_SIZE,GLYPH_SIZE,Bitmap.Config.ARGB_8888);
 }

 private static Bundle geometry(Bundle selection,Rect bounds,Rect viewport,Display display){
  Bundle origin=new Bundle();
  origin.putParcelable("bounds",bounds);origin.putParcelable("viewport",viewport);
  origin.putInt("display",display.getDisplayId());origin.putInt("rotation",display.getRotation());
  origin.putLong("sampledAt",SystemClock.uptimeMillis());
  for(String key:new String[]{"instanceToken","selectionSession"})origin.putLong(key,selection.getLong(key));
  for(String key:new String[]{"containerTaskId","userId"})origin.putInt(key,selection.getInt(key,-1));
  return origin;
 }

 // A dispatch without an ItemInfo can still use the physical selection and this launcher's icon size.
 private static void installTouchOrigin(ClassLoader loader,Class<?> launcher) throws ReflectiveOperationException {
  Method profile=launcher.getMethod("getDeviceProfile");
  Field param=profile.getReturnType().getField("mIconParam"),size=param.getType().getField("d");
  Method dispatch=loader.loadClass("com.android.launcher.Launcher").getDeclaredMethod("dispatchTouchEvent",android.view.MotionEvent.class);
  XposedBridge.hookMethod(dispatch,new XC_MethodHook(){
   private float downX,downY;
   private long downTime=-1;
   @Override protected void beforeHookedMethod(MethodHookParam p) throws ReflectiveOperationException {
    android.view.MotionEvent e=(android.view.MotionEvent)p.args[0];
    int action=e.getActionMasked();
    if(action==android.view.MotionEvent.ACTION_DOWN){
     touchOrigin=null;downTime=e.getDownTime();downX=e.getRawX();downY=e.getRawY();return;
    }
    if(action==android.view.MotionEvent.ACTION_CANCEL||action==android.view.MotionEvent.ACTION_POINTER_DOWN){downTime=-1;touchOrigin=null;return;}
    if(action!=android.view.MotionEvent.ACTION_UP||downTime!=e.getDownTime())return;
    downTime=-1;
    Bundle selection=LiveWorkbenchState.replacementSession();
    if(selection==null)return;
    android.app.Activity activity=(android.app.Activity)p.thisObject;
    int slop=android.view.ViewConfiguration.get(activity).getScaledTouchSlop();
    if(Math.hypot(e.getRawX()-downX,e.getRawY()-downY)>slop)return;
    View decor=activity.getWindow().getDecorView();
    Display display=decor.getDisplay();
    if(display==null||display.getDisplayId()!=0||display.getRotation()!=0)return;
    Rect viewport=activity.getWindowManager().getMaximumWindowMetrics().getBounds();
    int side=size.getInt(param.get(profile.invoke(activity)));
    if(side<=0||side>viewport.width()||viewport.height()<=viewport.width())return;
    int left=Math.max(viewport.left,Math.min(viewport.right-side,Math.round(e.getRawX()-side/2f)));
    int top=Math.max(viewport.top,Math.min(viewport.bottom-side,Math.round(e.getRawY()-side/2f)));
    Rect bounds=new Rect(left,top,left+side,top+side);
    Bundle origin=geometry(selection,bounds,viewport,display);
    origin.putString("source","touch");
    if(LauncherOpenChannels.read(origin,loader,decor,new RectF(bounds),new RectF(viewport),false))touchOrigin=origin;
   }
  });
 }

 static Bundle takeClickOrigin(Intent intent,Bundle selection){
  Bundle origin=folderOrigin.getAndSet(null);
  if(matches(origin,selection,intent))return origin;
  Bundle touch=touchOrigin;
  if(touch==null)return null;
  origin=new Bundle(touch);
  origin.putString("component",intent.getComponent().flattenToString());
  // Touch belongs to the launcher user. The checked selection supplies the target profile.
  origin.putInt("userId",selection.getInt("userId",-1));
  return matches(origin,selection,intent)?origin:null;
 }
 static void clear(View view){XposedHelpers.removeAdditionalInstanceField(view,VIEW_ORIGIN);}

 static Bundle consume(View view,Intent intent){
  if(view==null)return null;
  Object value=XposedHelpers.removeAdditionalInstanceField(view,VIEW_ORIGIN);
  if(!(value instanceof Bundle)){
   if(reader==null||Looper.myLooper()!=Looper.getMainLooper())return null;
   try{return reader.read(view,intent,false);}
   catch(ReflectiveOperationException|RuntimeException|LinkageError e){Log.w("WindowDeck","picker_click_origin_unavailable",e);return null;}
  }
  Bundle origin=(Bundle)value;
  if(!recent(origin)||!intent.getComponent().flattenToString().equals(origin.getString("component")))return null;
  return origin;
 }

 static boolean matches(Bundle origin,Bundle selection,Intent intent){
  return origin!=null&&selection.getBoolean("replacing")&&recent(origin)
    &&intent.getComponent().flattenToString().equals(origin.getString("component"))
    &&origin.getInt("containerTaskId",-1)==selection.getInt("containerTaskId",-2)
    &&origin.getInt("userId",-1)==selection.getInt("userId",-2)
    &&origin.getLong("instanceToken")==selection.getLong("instanceToken")
    &&origin.getLong("selectionSession")==selection.getLong("selectionSession");
 }

 private static boolean recent(Bundle origin){
  long age=SystemClock.uptimeMillis()-origin.getLong("sampledAt");
  return age>=0&&age<=MAX_AGE_MS;
 }
}
