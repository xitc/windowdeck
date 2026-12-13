package io.github.xitc.windowdeck;

/** Stage-space bounds for switching between embedded, already running tasks. */
final class DockSwitchMotion {
 static final int DURATION=380;
 static final int STASH=300;
 static float spring(float fraction,float stiffness,int duration){
  if(fraction<=0)return 0;
  if(fraction>=1)return 1;
  double end=Math.sqrt(stiffness)*duration/1000d,t=end*fraction;
  return (float)((1-(1+t)*Math.exp(-t))/(1-(1+end)*Math.exp(-end)));
 }
 static CardMotion.Pose open(CardMotion.Pose target,float cx,float cy,float edge,float f){
  if(f>=1)return target;
  float[] b=target.box,c=target.crop;
  float w=edge+(b[2]-edge)*f,h=edge+(b[3]-edge)*f;
  float x=(cx-edge/2)*(1-f)+b[0]*f,y=(cy-edge/2)*(1-f)+b[1]*f;
  float scale=Math.max(w/c[2],h/c[3]);
  float cw=w/scale,ch=h/scale;
  return CardMotion.at(new float[]{x,y,w,h},new float[]{0,0,w,0,w,h,0,h},
    new float[]{c[0]+(c[2]-cw)/2,c[1]+(c[3]-ch)/2,cw,ch},edge*.28f*(1-f)+target.radius*f);
 }
 static CardMotion.Pose retire(CardMotion.Pose source,float f){
  float[] b=source.box;
  float inset=.03f*f;
  float[] box={b[0]+b[2]*inset,b[1]+b[3]*inset,b[2]*(1-2*inset),b[3]*(1-2*inset)};
  CardMotion.Pose pose=CardMotion.rebox(source,box);
  return new CardMotion.Pose(box,pose.quad,pose.crop,source.radius+Math.min(b[2],b[3])*.05f*f);
 }
}
