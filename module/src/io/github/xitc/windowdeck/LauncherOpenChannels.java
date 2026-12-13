package io.github.xitc.windowdeck;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.View;
import android.util.Log;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import java.util.Arrays;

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
   readSamples(origin,loader,channels);
   readBackdrop(origin,loader,animationType,type,scale);
   return true;
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
   Log.w("WindowDeck","picker_open_channels_unavailable",e);return false;
  }
 }
 private static float[] cachedPairs,cachedSamples;
 private static synchronized void readSamples(Bundle origin,ClassLoader loader,float[] pairs){
  try{
   if(!Arrays.equals(cachedPairs,pairs)){
    Class<?> force=loader.loadClass("b8a");
    Method stiffness=force.getMethod("c",float.class),damping=force.getMethod("b",float.class);
    Method update=force.getMethod("d",double.class,double.class,long.class);
    Field position=update.getReturnType().getField("a"),velocity=update.getReturnType().getField("b");
    int stride=ArrivalMotion.OpenSamples.STRIDE;
    float[] samples=new float[ArrivalMotion.OpenSamples.COUNT*stride];
    for(int channel=0;channel<ArrivalMotion.OpenSamples.CHANNELS;channel++){
     int column=channel*2,previous=0;
     while(previous<column&&(pairs[previous]!=pairs[column]||pairs[previous+1]!=pairs[column+1]))previous+=2;
     Object spring=force.getConstructor(float.class).newInstance(1f);
     stiffness.invoke(spring,pairs[column]);damping.invoke(spring,pairs[column+1]);
     for(int row=0;row<ArrivalMotion.OpenSamples.COUNT;row++){
      int base=row*stride;
      if(previous<column){
       System.arraycopy(samples,base+previous,samples,base+column,2);
      }else{
       Object state=update.invoke(spring,0d,0d,(long)row*ArrivalMotion.OpenSamples.STEP_MS);
       samples[base+column]=position.getFloat(state);
       samples[base+column+1]=velocity.getFloat(state)/1000f;
      }
     }
    }
    if(ArrivalMotion.OpenSamples.read(samples)==null)return;
    cachedSamples=samples;cachedPairs=pairs.clone();
    Log.i("WindowDeck","picker_open_samples evaluator=b8a.d step_ms="+ArrivalMotion.OpenSamples.STEP_MS
     +" width_100ms="+samples[100/ArrivalMotion.OpenSamples.STEP_MS*stride+4]);
   }
   origin.putFloatArray("openSamples",cachedSamples);
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
   Log.w("WindowDeck","picker_open_samples_unavailable",e);
  }
 }
 private static void readBackdrop(Bundle origin,ClassLoader loader,Class<?> animationType,Object type,float scale){
  try{
   Object owner=loader.loadClass("com.android.launcher3.stack.utils.CommonUtils").getMethod("getLauncher").invoke(null);
   if(owner==null)return;
   Class<?> context=loader.loadClass("com.android.launcher3.views.ActivityContext");
   if(loader.loadClass("com.android.launcher3.AbstractFloatingView").getMethod("getOpenFolder",context).invoke(null,owner)!=null
     ||(boolean)loader.loadClass("com.android.launcher3.stack.view.Stack$Companion").getMethod("isAnyStackOpen").invoke(null))return;
   Object depth=loader.loadClass("com.android.launcher3.Launcher").getMethod("getDepthController").invoke(owner);
   float initial=(float)depth.getClass().getMethod("getCurrentBlur").invoke(depth);
   boolean enabled=(boolean)loader.loadClass("com.android.launcher3.uioverrides.states.blurdrawable.OplusBlurProperties")
     .getMethod("access$getMSysAnimBlurSwitchEnable$cp").invoke(null);
   float[] pair=(float[])loader.loadClass("sn5").getMethod("b",animationType).invoke(null,type);
   // sn5.b returns wall-clock stiffness. DesktopPath.elapsed already divides by scale.
   if(pair==null||pair.length!=2)return;
   float k=pair[0]*scale*scale;
   if(!ArrivalMotion.BackdropSpring.valid(k,pair[1],initial))return;
   origin.putFloatArray("openBackdrop",new float[]{k,pair[1],initial});
   origin.putBoolean("openBackdropBlur",enabled);
   Log.i("WindowDeck","picker_backdrop_channels k="+k+" damping="+pair[1]+" initial="+initial+" blur="+enabled);
  }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
   Log.w("WindowDeck","picker_backdrop_channels_unavailable",e);
  }
 }
 static ArrivalMotion.DesktopPath path(Bundle origin,int[] source,float[] target){
  return path(origin,source,target,android.view.animation.AnimationUtils.currentAnimationTimeMillis());
 }
 static ArrivalMotion.DesktopPath path(Bundle origin,int[] source,float[] target,long started){
  float[] channels=origin.getFloatArray("openChannels"),alpha=origin.getFloatArray("openAlpha");
  if(!ArrivalMotion.validChannels(channels)||alpha==null||alpha.length!=2)return null;
  ArrivalMotion.DesktopPath path=new ArrivalMotion.DesktopPath(source,target,started,ValueAnimator.getDurationScale(),
    channels,origin.getFloat("openAnchor"),origin.getFloat("openRadius"),alpha);
  path.samples=ArrivalMotion.OpenSamples.read(origin.getFloatArray("openSamples"));
  return path;
 }
 private LauncherOpenChannels(){}
}
