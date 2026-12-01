package io.github.xitc.windowdeck;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.View;
import android.util.Log;

/** Ask the installed 17.5.5 launcher to configure a detached spring. It has no targets or listeners from an open window. */
final class LauncherOpenChannels {
 private static final String[] STIFFNESS={"l","t","B","L","T","b0","k0"};
 private static final String[] DAMPING={"m","u","C","M","U","c0","l0"};
 static boolean read(Bundle origin,ClassLoader loader,View icon,RectF bounds,RectF display,boolean prestart){
  try{
   float scale=ValueAnimator.getDurationScale();
   if(!(scale>0f))return false;
   Class<?> spring=loader.loadClass("lj2");
   Object model=spring.getConstructor(RectF.class,RectF.class,PointF.class,boolean.class)
     .newInstance(bounds,display,new PointF(0,1),true);
   Class<?> animationType=loader.loadClass("com.oplus.animation.core.controller.AnimationType");
   Object type=animationType.getField(prestart?"q":"c").get(null);
   spring.getMethod("u",spring,animationType,int.class).invoke(null,model,type,6);
   float anchor=(float)loader.loadClass("hf8").getMethod("r",RectF.class).invoke(null,bounds);
   float radius=(float)loader.loadClass("com.android.common.util.IconUtils")
     .getMethod("getIconOrFolderRadius",Context.class,float.class,View.class)
     .invoke(null,icon.getContext(),Math.min(bounds.width(),bounds.height()),icon);
   float[] channels=new float[14];
   for(int i=0;i<7;i++){
    // z() already applied the system time scale. The host samples in nominal animator time.
    channels[2*i]=spring.getField(STIFFNESS[i]).getFloat(model)*scale*scale;
    channels[2*i+1]=spring.getField(DAMPING[i]).getFloat(model);
   }
   float[] alpha=(float[])loader.loadClass("k7a").getField("x").get(null);
   if(!ArrivalMotion.validChannels(channels)||!Float.isFinite(anchor)||anchor<0||anchor>1
     ||!Float.isFinite(radius)||radius<0||alpha.length!=2||!(0<=alpha[0]&&alpha[0]<alpha[1]&&alpha[1]<=1))return false;
   origin.putFloatArray("openChannels",channels);
   origin.putFloatArray("openAlpha",alpha.clone());
   origin.putFloat("openAnchor",anchor);origin.putFloat("openRadius",radius);
   Log.i("WindowDeck","picker_open_channels type="+type+" anchor="+anchor+" radius="+radius+" pairs="+java.util.Arrays.toString(channels));
   return true;
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
   Log.w("WindowDeck","picker_open_channels_unavailable",e);return false;
  }
 }
 static ArrivalMotion.DesktopPath path(Bundle origin,int[] source,float[] target){
  float[] channels=origin.getFloatArray("openChannels"),alpha=origin.getFloatArray("openAlpha");
  if(!ArrivalMotion.validChannels(channels)||alpha==null||alpha.length!=2)return null;
  return new ArrivalMotion.DesktopPath(source,target,android.os.SystemClock.uptimeMillis(),ValueAnimator.getDurationScale(),
    channels,origin.getFloat("openAnchor"),origin.getFloat("openRadius"),alpha);
 }
 private LauncherOpenChannels(){}
}
