package io.github.xitc.windowdeck;

/** Vivo type 8/11 ordinary exchange. Other scenes keep their own timing and crops. */
final class MainSideMotion {
 static final long DURATION_MS=500;
 static final long MAX_STEP_NANOS=48_000_000L;
 static final float RETIRE_HEIGHT_RATIO=1.05f;
 static final float PROMOTE_INPUT_RATIO=.9f;
 static final float MAX_RETIRING_SCRIM_ALPHA=.085f;
 /** Preserves sub-millisecond Vsync steps while preventing an initial UI wake stall
  *  from jumping past the spring's 0..55 ms launch acceleration phase. */
 static long clampFrameDeltaNanos(long lastNanos,long frameNanos){
  if(lastNanos<=0||frameNanos<=lastNanos)return 0L;
  return Math.min(MAX_STEP_NANOS,frameNanos-lastNanos);
 }
 private static float smoothStep(float edge0,float edge1,float x){
  if(edge1<=edge0)return x>=edge1?1f:0f;
  float t=Math.max(0f,Math.min(1f,(x-edge0)/(edge1-edge0)));
  return t*t*(3f-2f*t);
 }
 /** Host-canvas darkening scrim over a retiring card's hole during overlap, returning
  *  to zero at the 105% retirement threshold without touching taskLeash alpha. */
 static float retiringScrimAlpha(float ratio,float startRatio){
  if(!Float.isFinite(ratio)||!Float.isFinite(startRatio)||ratio<=RETIRE_HEIGHT_RATIO||startRatio<=RETIRE_HEIGHT_RATIO+.05f)return 0f;
  float u=Math.max(0f,Math.min(1f,(startRatio-ratio)/(startRatio-RETIRE_HEIGHT_RATIO)));
  return MAX_RETIRING_SCRIM_ALPHA*smoothStep(0f,.16f,u)*(1f-smoothStep(.65f,1f,u));
 }
 /** Transitional elevation shadow strength around the promoting main card, peaking
  *  during mid-flight overlap and settling cleanly to zero at target docking. */
 static float promoteShadowStrength(float ratio,float startRatio){
  if(!Float.isFinite(ratio)||!Float.isFinite(startRatio)||ratio>=1f||startRatio>=.95f)return 0f;
  float g=Math.max(0f,Math.min(1f,(ratio-startRatio)/(1f-startRatio)));
  return smoothStep(0f,.14f,g)*(1f-smoothStep(.72f,1f,g));
 }
 /** Smoothly fades the top three-dot bar in across the 90% -> 100% docking tail. */
 static float promoteCaptionAlpha(float ratio){
  if(!Float.isFinite(ratio)||ratio<=PROMOTE_INPUT_RATIO)return 0f;
  return Math.max(0f,Math.min(1f,(ratio-PROMOTE_INPUT_RATIO)/(1f-PROMOTE_INPUT_RATIO)));
 }
 /** Even-odd point-in-polygon check in card-local coordinates so touches outside a
  *  tilted promoting aperture pass through to exposed retiring/side cards underneath. */
 static boolean quadContains(float[] quad,float x,float y){
  if(quad==null||quad.length!=8||!Float.isFinite(x)||!Float.isFinite(y))return true;
  for(float v:quad)if(!Float.isFinite(v))return true;
  boolean inside=false;
  for(int i=0,j=6;i<8;j=i,i+=2){
   float xi=quad[i],yi=quad[i+1],xj=quad[j],yj=quad[j+1];
   if(((yi>y)!=(yj>y))&&(x<(xj-xi)*(y-yi)/(yj-yi)+xi))inside=!inside;
  }
  return inside;
 }
 static float heightRatio(CardMotion.Pose pose,CardMotion.Pose target){
  float targetHeight=target.quad[7]-target.quad[1];
  if(targetHeight<=0)return 1f;
  return (pose.quad[7]-pose.quad[1])/targetHeight;
 }
 static float retirementRatio(CardMotion.Pose pose,CardMotion.Pose target){
  return heightRatio(pose,target);
 }
 static boolean promotedThresholdReached(CardMotion.Pose pose,CardMotion.Pose target){
  return heightRatio(pose,target)>=PROMOTE_INPUT_RATIO;
 }
 static float retirementAlpha(float ratio){
  return Math.max(0,Math.min(1,(RETIRE_HEIGHT_RATIO-ratio)/(RETIRE_HEIGHT_RATIO-1f)));
 }
 /** OriginOS hides the pin corner badge on the main task; only side holders display it. */
 static boolean showPinBadge(boolean primary,boolean pinned){
  return !primary&&pinned;
 }
 /** Relative layer under the host window: primary/lifted -1, active retiring slots
  *  newest-first (-2, -3, ...), stationary side cards beneath all active retiring cards. */
 static int surfaceLayer(boolean primary,boolean lifted,int retiringIndex,int retiringCount){
  if(primary||lifted)return -1;
  if(retiringCount<=0)return -2;
  return retiringIndex>=0?-2-retiringIndex:-2-retiringCount;
 }
 /** One forward run of SpringInterpolator(0,1,.5,0,TYPE_DURATION).
  * A cancelled exchange creates a new run from the displayed source pose. */
 static final class Curve {
  private static final float FREQUENCY=(float)(2*Math.PI/Math.log(2))/.5f;
  private static final float ESTIMATED_MS=9.232803f/FREQUENCY*1000f;
  private static final float THRESHOLD=1e-4f*.75f;
  private float last,value,velocity;
  private boolean initialized;
  float sample(float fraction){
   if(fraction<=0||fraction>=1){initialized=false;last=0;value=fraction<=0?0:1;velocity=0;return value;}
   if(!initialized){initialized=true;last=fraction;value=velocity=0;}
   long millis=(long)(Math.abs(fraction-last)*ESTIMATED_MS);last=fraction;
   if(Math.abs(velocity)<THRESHOLD*62.5&&Math.abs(value-1)<THRESHOLD){value=1;velocity=0;return value;}
   double t=millis/1000d,x=(double)value-1,b=(double)velocity+FREQUENCY*x;
   double delta=x+b*t,decay=Math.pow(Math.E,-FREQUENCY*t);
   value=(float)(delta*decay+1);velocity=(float)(delta*decay*(-FREQUENCY)+b*decay);
   return value;
  }
 }
 static float[] point(float x,float y,float endX,float endY,float f){
  if(x==endX)return new float[]{x,(int)(y+.5f+(endY-y)*f)};
  float nextX=x+(endX-x)*f;
  float nextY=y+((endY-y)/(endX-x))*(nextX-x);
  return new float[]{(int)(nextX+.5f),(int)(nextY+.5f)};
 }
 static CardMotion.Pose between(CardMotion.Pose from,CardMotion.Pose to,float fraction){
  return between(from,to,fraction,0,0);
 }
 static CardMotion.Pose between(CardMotion.Pose from,CardMotion.Pose to,float fraction,int originX,int originY){
  return between(from,to,fraction,originX,originY,false);
 }
 static CardMotion.Pose betweenY(CardMotion.Pose from,CardMotion.Pose to,float fraction,int originX,int originY){
  return betweenType20(from,to,fraction,originX,originY);
 }
 static CardMotion.Pose betweenType20(CardMotion.Pose from,CardMotion.Pose to,float fraction,int originX,int originY){
  return between(from,to,fraction,originX,originY,true);
 }
 private static CardMotion.Pose between(CardMotion.Pose from,CardMotion.Pose to,float fraction,int originX,int originY,boolean type20){
  CardMotion.Pose mixed=CardMotion.between(from,to,fraction);
  if(fraction<=0||fraction>=1)return mixed;
  float[] corners=new float[8];
  // Vivo's PointInfo is in display coordinates. Adding .5 then truncating is
  // not invariant under translation across zero, so round before returning local.
  for(int i=0;i<8;i+=2){
   float x=from.quad[i]+originX,y=from.quad[i+1]+originY,endX=to.quad[i]+originX,endY=to.quad[i+1]+originY;
   if(type20&&x==endX){
    corners[i]=x-originX;corners[i+1]=(int)(y+(endY-y)*fraction)-originY;
   }else{
    float[] p=point(x,y,endX,endY,fraction);
    corners[i]=p[0]-originX;corners[i+1]=p[1]-originY;
   }
  }
  // The host also animates card scale. Interpolating task-space radius and
  // multiplying by that changing scale makes a shrinking corner bulge first.
  // Keep the display radius bounded; the renderer converts it once for both
  // the task leash and host aperture, including an interrupted reversal.
  return new CardMotion.Pose(mixed.box,corners,mixed.crop,mixed.radius);
 }
 private MainSideMotion(){}
}
