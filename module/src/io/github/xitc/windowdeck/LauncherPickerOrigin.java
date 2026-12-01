package io.github.xitc.windowdeck;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Picture;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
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
 static final String ICON="iconBitmap";
 static final int ICON_SIZE=128;
 private static final String VIEW_ORIGIN="windowdeck_picker_icon_origin";
 private static final long MAX_AGE_MS=1500;

 private interface OriginReader {
  Bundle read(View view,Intent intent,boolean prestart) throws ReflectiveOperationException;
 }
 private static OriginReader reader;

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
   reader=(view,intent,prestart)->{
     if(!LauncherExistingAppHook.launcherIcon(intent)||!view.isAttachedToWindow())return null;
     Object item=view.getTag();
     if(!user.getDeclaringClass().isInstance(item)||!Process.myUserHandle().equals(user.get(item)))return null;
     if(!prestart&&!intent.getComponent().equals(itemComponent.invoke(item)))return null;
     Bundle selection=LiveWorkbenchState.launch(intent.getComponent().getPackageName(),Process.myUid()/100000);
     if(selection==null||!selection.getBoolean("replacing")||Boolean.TRUE.equals(processing.invoke(null)))return null;
     Object owner=currentLauncher.invoke(null);
     if(owner==null)return null;
     View layer=(View)dragLayer.invoke(owner);
     Display display=view.getDisplay();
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
     Bundle origin=new Bundle();
     origin.putParcelable("bounds",pixels);
     origin.putParcelable("viewport",viewport);
     origin.putInt("display",display.getDisplayId());
     origin.putInt("rotation",display.getRotation());
     origin.putLong("sampledAt",SystemClock.uptimeMillis());
     origin.putString("component",intent.getComponent().flattenToString());
     for(String key:new String[]{"instanceToken","selectionSession"})origin.putLong(key,selection.getLong(key));
     for(String key:new String[]{"containerTaskId","userId"})origin.putInt(key,selection.getInt(key,-1));
     Bitmap bitmap=iconBitmap(view);
     if(bitmap==null||!LauncherOpenChannels.read(origin,loader,view,new RectF(pixels),new RectF(viewport),prestart))return null;
     origin.putParcelable(ICON,bitmap);
     return origin;
   };
   XposedBridge.hookMethod(preStart,new XC_MethodHook(){
    @Override protected void beforeHookedMethod(MethodHookParam p) throws ReflectiveOperationException {
     if(Looper.myLooper()!=Looper.getMainLooper())return;
     Intent intent=(Intent)p.args[0];View view=(View)p.args[2];
     if(view==null)return;
     XposedHelpers.removeAdditionalInstanceField(view,VIEW_ORIGIN);
     Bundle origin=reader.read(view,intent,true);
     if(origin==null)return;
     fromDown.setBoolean(null,false);
     XposedHelpers.setAdditionalInstanceField(view,VIEW_ORIGIN,origin);
     p.setResult(null);
     Log.i("WindowDeck","picker_prestart_skipped session="+origin.getLong("selectionSession"));
    }
   });
   Log.i("WindowDeck","picker_icon_origin_ready");
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
   Log.w("WindowDeck","picker_icon_origin_unavailable",e);
  }
 }

 private static Bitmap iconBitmap(View view){
  try{
   Object value=XposedHelpers.callMethod(view,"getIcon");
   if(!(value instanceof Drawable))return null;
   Drawable source=(Drawable)value;
   Drawable.ConstantState state=source.getConstantState();
   if(state==null)return null;
   // Draw a separate instance so sampling does not alter the desktop View.
   Drawable copy=state.newDrawable(view.getResources()).mutate();
   if(copy==source)return null;
   copy.setState(source.getState());
   copy.setLevel(source.getLevel());
   copy.setBounds(0,0,ICON_SIZE,ICON_SIZE);
   Picture picture=new Picture();
   try{copy.draw(picture.beginRecording(ICON_SIZE,ICON_SIZE));}
   finally{picture.endRecording();}
   return Bitmap.createBitmap(picture,ICON_SIZE,ICON_SIZE,Bitmap.Config.ARGB_8888);
  }catch(RuntimeException|LinkageError e){
   Log.w("WindowDeck","picker_icon_bitmap_unavailable");
   return null;
  }
 }

 static void clear(View view){XposedHelpers.removeAdditionalInstanceField(view,VIEW_ORIGIN);}

 static Bitmap image(Bundle origin){
  Bitmap icon=origin.getParcelable(ICON,Bitmap.class);
  return icon!=null&&!icon.isRecycled()&&icon.getWidth()==ICON_SIZE&&icon.getHeight()==ICON_SIZE?icon:null;
 }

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
