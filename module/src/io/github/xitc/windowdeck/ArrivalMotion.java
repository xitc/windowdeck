package io.github.xitc.windowdeck;

/** Click-add frames share one box, content crop, outline and task-leash pose. */
final class ArrivalMotion {
 static final long REPLACE_RETIRE_MS=150;
 static final float REPLACE_RETIRE_SCALE=.7f;
 static int[] replacementStart(int[] target){
  int width=Math.max(1,Math.round(target[2]*.7f)),height=Math.max(1,Math.round(target[3]*.7f));
  return new int[]{target[0]+(target[2]-width)/2,target[1]+(target[3]-height)/2,width,height};
 }
 static float replacementRetirement(float raw){
  return EntranceMotion.fraction(Math.max(0f,Math.min(1f,raw*MotionSpec.REPLACE_MS/REPLACE_RETIRE_MS)),0);
 }
 /** OriginOS 7 InvisibleTaskEnterMainAnimation fades the entering replacement card 0 -> 1. */
 static float replacementEnterAlpha(float local){
  return EntranceMotion.fraction(Math.max(0f,Math.min(1f,local)),0);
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
  /** Stateless position-only evaluation for thread-safe backdrop sampling. */
  double position(double t,double offset,double speed){
   double a=omega*damping;
   if(damping>1){
    double d=omega*Math.sqrt(damping*damping-1);
    double slow=-a+d,fast=-a-d;
    double w=(speed-fast*offset)/(slow-fast);
    return w*Math.exp(slow*t)+(offset-w)*Math.exp(fast*t);
   }
   double decay=Math.exp(-a*t),b=speed+a*offset;
   if(damping==1)return decay*(offset+b*t);
   double d=omega*Math.sqrt(1-damping*damping);
   return decay*(offset*Math.cos(d*t)+b*Math.sin(d*t)/d);
  }
 }
 static final class BackdropSpring {
  final OpenSpring spring;
  final float initial;
  static boolean valid(float k,float damping,float initial){
   return Float.isFinite(k)&&k>0&&Float.isFinite(damping)&&damping>0&&Float.isFinite(initial)&&initial>=0&&initial<=1;
  }
  BackdropSpring(float k,float damping,float initial){
   spring=new OpenSpring(k,damping);this.initial=initial;
  }
  // The release already contains the initial blur. Blend only the remaining travel.
  float blend(float nominalMs){
   return Math.max(0f,Math.min(1f,(float)(1d+spring.position(nominalMs,-1,0))));
  }
  /** Exact SRC_OVER split of desktop opacity (1 - blend) across pre-blurred and sharp layers. */
  void layerAlphas(float blend,boolean hasBlur,float[] out){
   float total=Math.max(0f,Math.min(1f,1f-blend));
   if(total<=0f){out[0]=0f;out[1]=0f;return;}
   if(!hasBlur){out[0]=0f;out[1]=total;return;}
   float blurWeight=Math.max(0f,Math.min(1f,blend*2.5f));
   float sharp=total*(1f-blurWeight);
   float remain=1f-sharp;
   float blurred=remain>1e-4f?Math.min(1f,(total*blurWeight)/remain):0f;
   out[0]=blurred;out[1]=sharp;
  }
  int addedRadius(float blend){
   float progress=initial+(1-initial)*blend;
   return Math.round(Math.max(0,contentRadius(progress)-contentRadius(initial)));
  }
  private static float contentRadius(float p){
   float factor=p<.01f?.1f+10*p:p<.02f?.2f+80*(p-.01f):1f;
   return 80*p*factor;
  }
 }
 // Normalized position and velocity returned by the installed Launcher's b8a.d.
 static final class OpenSamples {
  static final int STEP_MS=4,COUNT=201,CHANNELS=5,STRIDE=CHANNELS*2;
  final float[] data;
  OpenSamples(float[] data){this.data=data;}
  static OpenSamples read(float[] values){
   if(values==null||values.length!=COUNT*STRIDE)return null;
   for(float value:values)if(!Float.isFinite(value))return null;
   for(int i=0;i<STRIDE;i++)if(Math.abs(values[i])>.00001f)return null;
   return new OpenSamples(values);
  }
  boolean evaluate(float ms,int channel,float offset,float[] pos,float[] vel,int index){
   if(ms<0||ms>(COUNT-1)*STEP_MS)return false;
   float tick=ms/STEP_MS;
   int row=(int)tick,a=row*STRIDE+channel*2,b=Math.min(row+1,COUNT-1)*STRIDE+channel*2;
   float fraction=tick-row;
   pos[index]=offset*(1f-(data[a]+fraction*(data[b]-data[a])));
   vel[index]=-offset*(data[a+1]+fraction*(data[b+1]-data[a+1]));
   return true;
  }
 }
 static final class DesktopPath {
  private final long started;
  private final float timeScale,iconSize,anchor,sourceRadius,alphaStart,alphaEnd;
  private final OpenSpring[] springs=new OpenSpring[5];
  private final float[] initial=new float[4],speed=new float[4],destination=new float[4];
  private DesktopFrame latest;
  OpenSamples samples;
  private float lastPreludeTime;
  private final float[] radiusOffset=new float[1],radiusVelocity=new float[1];
  private boolean abandoned,widthDriven,sampledPrelude;
  DesktopPath(int[] icon,float[] target,long now,float scale,float[] pairs,float anchor,float radius,float[] alpha){
   float x=(icon[0]+icon[2])*.5f,y=(icon[1]+icon[3])*.5f,size=icon[2]-icon[0];
   started=now;timeScale=scale>0f?scale:1f;iconSize=size;
   this.anchor=anchor;sourceRadius=radius;alphaStart=alpha[0];alphaEnd=alpha[1];
   for(int i=0;i<springs.length;i++)springs[i]=new OpenSpring(pairs[2*i],pairs[2*i+1]);
   latest=new DesktopFrame(new float[]{x,y,size,size},new float[4]);retarget(target,0,0);
  }
  float elapsed(long now){return Math.max(0,now-started)/timeScale;}
  DesktopFrame prelude(long now){sampledPrelude=true;lastPreludeTime=elapsed(now);return latest=follow(lastPreludeTime);}
  float lastPreludeTime(){return lastPreludeTime;}
  float sinceHandoff(long frameTime,float hostElapsed){
   return sampledPrelude?Math.max(0f,elapsed(frameTime)-lastPreludeTime):hostElapsed;
  }
  float sideProgress(float travelElapsed,long sideDuration){
   if(sideDuration<=0L)return 1f;
   float total=sampledPrelude?lastPreludeTime+travelElapsed:travelElapsed;
   return Math.max(0f,Math.min(1f,total/(float)sideDuration));
  }
  long remainingDuration(boolean hasSideMotion,long sideDuration){
   long main=settleMillis();
   if(!hasSideMotion||sideDuration<=0L)return main;
   long side=sampledPrelude?Math.max(0L,sideDuration-Math.round(lastPreludeTime)):sideDuration;
   return Math.max(main,side);
  }
  DesktopFrame latest(){return latest;}
  void abandon(){abandoned=true;}
  boolean available(){return !abandoned;}
  float timeScale(){return timeScale;}
  float sizeProgress(float[] box){
   float size=box[widthDriven?2:3],travel=destination[2]-iconSize;
   if(travel==0f)return 1f;
   return Math.max(0f,Math.min(1f,(size-iconSize)/travel));
  }
  float windowAlpha(float[] box){
   float progress=sizeProgress(box);
   return Math.max(0f,Math.min(1f,(progress-alphaStart)/(alphaEnd-alphaStart)));
  }
  /** Stay center-cropped while nearly square, then converge to exact fitXY before handoff. */
  static void previewScale(float boxWidth,float boxHeight,int contentWidth,int contentHeight,float progress,float[] out){
   float fitX=boxWidth/Math.max(1,contentWidth),fitY=boxHeight/Math.max(1,contentHeight);
   float crop=Math.max(fitX,fitY);
   float t=Math.max(0f,Math.min(1f,(progress-.5f)/.5f));
   float smooth=t*t*(3f-2f*t);
   out[0]=crop+(fitX-crop)*smooth;
   out[1]=crop+(fitY-crop)*smooth;
  }
  float radius(float time,float end){
   if(samples==null||!samples.evaluate(time,4,sourceRadius-end,radiusOffset,radiusVelocity,0))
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
    float offset=initial[i]-destination[i];
    if(samples==null||speed[i]!=0f||!samples.evaluate(elapsed,i,offset,v,d,i))
     springs[i].evaluate(elapsed,offset,speed[i]*timeScale,v,d,i);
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
  float fraction=scene==MotionSpec.Scene.SIDE_ADD?SideEntranceMotion.spring(local):
   scene==MotionSpec.Scene.MULTI_WINDOW?MotionSpec.geometry(local):EntranceMotion.fraction(local,0);
  return CardMotion.between(from,to,fraction);
 }
 private ArrivalMotion(){}
}
