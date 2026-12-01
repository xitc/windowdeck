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
  // Keep most of the first live frame inside the stage while it enters from the outer edge.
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
 static final class DesktopPath {
  // Launcher 17.5.5 k7a, speed index 1. Solve the overdamped spring in nominal ms.
  private static final double OMEGA=Math.sqrt(420d)/1000d;
  private static final double DAMPING=1.12d;
  private static final double SLOW=-OMEGA*(DAMPING-Math.sqrt(DAMPING*DAMPING-1d));
  private static final double FAST=-OMEGA*(DAMPING+Math.sqrt(DAMPING*DAMPING-1d));
  private final long started;
  private final float timeScale;
  private final float iconSize;
  private final double[] slowWeight=new double[4],fastWeight=new double[4];
  private float[] destination;
  private DesktopFrame latest;
  private boolean abandoned;
  DesktopPath(int[] icon,float[] target,long now,float scale){
   float x=(icon[0]+icon[2])*.5f,y=(icon[1]+icon[3])*.5f,size=icon[2]-icon[0];
   started=now;timeScale=scale>0f?scale:1f;
   iconSize=size;
   latest=new DesktopFrame(new float[]{x,y,size,size},new float[4]);
   retarget(target,0,0);
  }
  float elapsed(long now){return Math.max(0,now-started)/timeScale;}
  DesktopFrame prelude(long now){
   return latest=follow(elapsed(now));
  }
  DesktopFrame latest(){return latest;}
  void abandon(){abandoned=true;}
  boolean available(){return !abandoned;}
  float timeScale(){return timeScale;}
  float[] iconBounds(float[] box){
   float available=Math.min(box[2],box[3]);
   float growth=Math.max(0f,available-iconSize),limit=iconSize*.75f;
   float size=Math.min(available,iconSize-limit*(float)Math.expm1(-growth/limit));
   float left=box[0]+(box[2]-size)/2,top=box[1]+(box[3]-size)/2;
   return new float[]{left,top,left+size,top+size};
  }
  void retarget(float[] box,float x,float y){
   destination=new float[]{box[0]+box[2]/2+x,box[1]+box[3]/2+y,box[2],box[3]/box[2]};
   float[] value=latest.value,velocity=latest.velocity;
   float aspect=value[3]/value[2];
   for(int i=0;i<4;i++){
    double offset=(i==3?aspect:value[i])-destination[i];
    double speed=(i==3?(velocity[3]-aspect*velocity[2])/value[2]:velocity[i])*timeScale;
    slowWeight[i]=(speed-FAST*offset)/(SLOW-FAST);
    fastWeight[i]=offset-slowWeight[i];
   }
  }
  DesktopFrame follow(float elapsed){
   double slow=Math.exp(SLOW*elapsed),fast=Math.exp(FAST*elapsed);
   float[] value=new float[4],velocity=new float[4];
   for(int i=0;i<4;i++){
    double a=slowWeight[i]*slow,b=fastWeight[i]*fast;
    value[i]=(float)(destination[i]+a+b);
    velocity[i]=(float)((SLOW*a+FAST*b)/timeScale);
   }
   velocity[3]=velocity[2]*value[3]+value[2]*velocity[3];
   value[3]*=value[2];
   return new DesktopFrame(value,velocity);
  }
  long settleMillis(){
   float[] target={destination[0],destination[1],destination[2],destination[2]*destination[3]};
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
