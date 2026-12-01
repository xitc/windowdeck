package io.github.xitc.windowdeck;

/** Click-add frames share one box, content crop, outline and task-leash pose. */
final class ArrivalMotion {
 static final long REPLACE_RETIRE_MS=150;
 static final float REPLACE_RETIRE_SCALE=.7f;
 static int[] replacementStart(int[] target){
  int width=Math.max(1,Math.round(target[2]*.7f)),height=Math.max(1,Math.round(target[3]*.7f));
  return new int[]{target[0]+(target[2]-width)/2,target[1]+(target[3]-height)/2,width,height};
 }
 static int[] pickerSlideStart(int[] target,int mode,int stageWidth,int stageHeight){
  int axis=mode==PaneLayout.TOP_BOTTOM?1:0;
  int edge=axis==1?stageHeight:stageWidth;
  int size=target[axis+2];
  int[] from=target.clone();
  // Existing non-icon picker fallback. Launcher-owned opens use their own source.
  from[axis]=edge-size+Math.max(1,size/4);
  return from;
 }
 static float replacementRetirement(float raw){
  return EntranceMotion.fraction(Math.max(0f,Math.min(1f,raw*MotionSpec.REPLACE_MS/REPLACE_RETIRE_MS)),0);
 }
 /** C17 Launcher icon open maps size progress through k7a.x before revealing the task. */
 static float desktopWindowAlpha(CardMotion.Pose source,CardMotion.Pose frame,CardMotion.Pose target){
  float width=Math.abs(target.box[2]-source.box[2]),height=Math.abs(target.box[3]-source.box[3]);
  int axis=height>=width?3:2;
  float delta=Math.max(width,height);
  if(delta==0f)return 1f;
  float progress=Math.abs(frame.box[axis]-source.box[axis])/delta;
  return Math.max(0f,Math.min(1f,(progress-.2f)/(.5f-.2f)));
 }
 static int[] desktopIconBox(float left,float top,float width,float height){
  float size=Math.min(width,height);
  left+=(width-size)/2;
  top+=(height-size)/2;
  return new int[]{Math.round(left),Math.round(top),Math.round(left+size),Math.round(top+size)};
 }
 static final class DesktopFrame {
  // First two channels are centers. Keeping them separate from size retains direction at handoff.
  final float[] value,velocity;
  DesktopFrame(float[] value,float[] velocity){this.value=value;this.velocity=velocity;}
  float[] box(float x,float y){
   return new float[]{value[0]-value[2]/2-x,value[1]-value[3]/2-y,value[2],value[3]};
  }
 }
 static boolean validChannels(float[] pairs){
  if(pairs==null||pairs.length!=14)return false;
  for(float value:pairs)if(!Float.isFinite(value)||value<=0)return false;
  return true;
 }
 /** Position and velocity of one Launcher b8a spring, in nominal milliseconds. */
 static final class OpenSpring {
  private final double omega,damping;
  OpenSpring(float stiffness,float damping){omega=Math.sqrt(stiffness)/1000d;this.damping=damping;}
  void evaluate(double t,double offset,double speed,float[] values,float[] velocities,int i){
   double a=omega*damping,x,v;
   if(damping>1){
    double d=omega*Math.sqrt(damping*damping-1);
    double slow=-a+d,fast=-a-d;
    double w=(speed-fast*offset)/(slow-fast);
    double first=w*Math.exp(slow*t),second=(offset-w)*Math.exp(fast*t);
    x=first+second;v=slow*first+fast*second;
   }else{
    double decay=Math.exp(-a*t),b=speed+a*offset;
    if(damping==1){
     x=decay*(offset+b*t);v=decay*b-a*x;
    }else{
     double d=omega*Math.sqrt(1-damping*damping),cos=Math.cos(d*t),sin=Math.sin(d*t);
     x=decay*(offset*cos+b*sin/d);v=decay*(b*cos-offset*d*sin)-a*x;
    }
   }
   values[i]=(float)x;velocities[i]=(float)v;
  }
 }
 static final class DesktopPath {
  private final long started;
  private final float timeScale,iconSize,anchor,sourceRadius,alphaStart,alphaEnd;
  private final OpenSpring[] springs=new OpenSpring[5];
  private final float[] initial=new float[4],speed=new float[4],destination=new float[4];
  private DesktopFrame latest;
  private float lastPreludeTime;
  private final float[] radiusOffset=new float[1],radiusVelocity=new float[1];
  private boolean abandoned,widthDriven;
  DesktopPath(int[] icon,float[] target,long now,float scale,float[] pairs,float anchor,float radius,float[] alpha){
   float x=(icon[0]+icon[2])*.5f,y=(icon[1]+icon[3])*.5f,size=icon[2]-icon[0];
   started=now;timeScale=scale>0f?scale:1f;iconSize=size;
   this.anchor=anchor;sourceRadius=radius;alphaStart=alpha[0];alphaEnd=alpha[1];
   for(int i=0;i<springs.length;i++)springs[i]=new OpenSpring(pairs[2*i],pairs[2*i+1]);
   latest=new DesktopFrame(new float[]{x,y,size,size},new float[4]);retarget(target,0,0);
  }
  float elapsed(long now){return Math.max(0,now-started)/timeScale;}
  DesktopFrame prelude(long now){lastPreludeTime=elapsed(now);return latest=follow(lastPreludeTime);}
  float lastPreludeTime(){return lastPreludeTime;}
  DesktopFrame latest(){return latest;}
  void abandon(){abandoned=true;}
  boolean available(){return !abandoned;}
  float timeScale(){return timeScale;}
  float windowAlpha(float[] box){
   float size=box[widthDriven?2:3],travel=destination[2]-iconSize;
   if(travel==0)return 1f;
   return Math.max(0f,Math.min(1f,((size-iconSize)/travel-alphaStart)/(alphaEnd-alphaStart)));
  }
  float radius(float time,float end){
   springs[4].evaluate(time,sourceRadius-end,0,radiusOffset,radiusVelocity,0);
   return Math.max(0,end+radiusOffset[0]);
  }
  void retarget(float[] box,float x,float y){
   float[] v=latest.value,d=latest.velocity;
   widthDriven=box[3]>=box[2];
   int main=widthDriven?2:3;
   float aspect=v[3]/v[2];
   destination[0]=box[0]+box[2]/2+x;destination[1]=box[1]+anchor*box[3]+y;
   destination[2]=box[main];destination[3]=box[3]/box[2];
   initial[0]=v[0];initial[1]=v[1]+(anchor-.5f)*v[3];initial[2]=v[main];initial[3]=aspect;
   speed[0]=d[0];speed[1]=d[1]+(anchor-.5f)*d[3];speed[2]=d[main];
   speed[3]=(d[3]-aspect*d[2])/v[2];
  }
  DesktopFrame follow(float elapsed){
   float[] v=new float[4],d=new float[4];
   for(int i=0;i<4;i++){
    springs[i].evaluate(elapsed,initial[i]-destination[i],speed[i]*timeScale,v,d,i);
    v[i]+=destination[i];d[i]/=timeScale;
   }
   float size=v[2],ratio=v[3],sizeSpeed=d[2],ratioSpeed=d[3];
   if(widthDriven){v[3]=size*ratio;d[3]=sizeSpeed*ratio+size*ratioSpeed;}
   else{v[2]=size/ratio;v[3]=size;d[2]=(sizeSpeed-v[2]*ratioSpeed)/ratio;d[3]=sizeSpeed;}
   v[1]+=(.5f-anchor)*v[3];d[1]+=(.5f-anchor)*d[3];
   return new DesktopFrame(v,d);
  }
  long settleMillis(){
   float width=widthDriven?destination[2]:destination[2]/destination[3];
   float height=widthDriven?width*destination[3]:destination[2];
   float[] target={destination[0],destination[1]+(.5f-anchor)*height,width,height};
   for(long time=0;time<800;time+=8){
    DesktopFrame frame=follow(time);
    boolean settled=true;
    for(int i=0;i<4;i++)settled&=Math.abs(frame.value[i]-target[i])<=.5f
     &&Math.abs(frame.velocity[i]*timeScale)<=.015f;
    if(settled)return time;
   }
   return 800;
  }
 }
 static boolean sameCardBox(float[] source,int[] target){
  for(int i=0;i<4;i++)if(!(Math.abs(source[i]-target[i])<=.5f))return false;
  return true;
 }
 /** Reposition a captured source without assigning its destination role/crop.
  * Side additions pass the target here, preserving its shape during translation. */
 static CardMotion.Pose atBox(CardMotion.Pose source,int[] box,float radius){
  return atBox(source,new float[]{box[0],box[1],box[2],box[3]},radius);
 }
 static CardMotion.Pose atBox(CardMotion.Pose source,float[] box,float radius){
  return CardMotion.at(box,CardMotion.localQuad(source,box[2],box[3]),source.crop,radius);
 }
 static float localTime(float raw,MotionSpec.Scene scene,int position,boolean freshSide,int mode){
  return freshSide?SideEntranceMotion.localTime(raw,mode):MotionSpec.entranceFraction(raw,scene,position);
 }
 static CardMotion.Pose frame(CardMotion.Pose from,CardMotion.Pose to,float local,MotionSpec.Scene scene){
  float fraction=scene==MotionSpec.Scene.SIDE_ADD||scene==MotionSpec.Scene.PICKER_SLIDE?SideEntranceMotion.spring(local):
   scene==MotionSpec.Scene.MULTI_WINDOW?MotionSpec.geometry(local):EntranceMotion.fraction(local,0);
  return CardMotion.between(from,to,fraction);
 }
 private ArrivalMotion(){}
}
