package io.github.xitc.windowdeck;

/** Pure math and policy for OriginOS 7 close animations on ColorOS 17. */
final class CloseMotion {
 static final long MENU_SLIDE_MS=250;
 static final long MENU_REFLOW_DELAY_MS=150;
 static final long RAIL_REFLOW_MS=SideSortMoveCurve.DURATION_MS;
 static final long ADD_FADE_IN_MS=350;
 static final long MAIN_PROMOTE_MS=MainSideMotion.DURATION_MS;
 static final long REMOVE_MS=250;
 static final long EXIT_WATCHDOG_MS=450;
 static final float REMOVE_SCALE_START=.973f;
 static final float REMOVE_SCALE_END=.7f;
 static final float EXIT_CARD_BLUR_MAX=60f;
 static final float EXIT_BACKDROP_BLUR_START=20f;
 static final float REBOUND_STIFFNESS=300f;
 static final float REBOUND_DAMPING=.95f;
 static final float DISMISS_STIFFNESS=200f;
 static final float DISMISS_DAMPING=.9f;
 static final float FLING_MIN_DP_PER_SEC=500f;
 static final float FLING_MAX_DP_PER_SEC=6000f;

 private CloseMotion(){}

 /** +1 when outward dismissal moves along +X (right rail), -1 for left rail (-X) or top rail (-Y). */
 static int outwardSign(int mode,boolean sideRight){
  return mode==PaneLayout.LEFT_RIGHT&&sideRight?1:-1;
 }

 static float axisValue(int mode,float x,float y){
  return mode==PaneLayout.TOP_BOTTOM?y:x;
 }

 static float outwardDistance(int mode,boolean sideRight,float dx,float dy){
  return axisValue(mode,dx,dy)*outwardSign(mode,sideRight);
 }

 /** Stock VivoMultiTaskSlideHelper raw pixel ranges (162/180/280 at 3.0x), scaled by density. */
 static float overScrollRangePx(int mode,boolean portrait,float density){
  float scale=Math.max(.5f,density)/3f;
  float base=mode==PaneLayout.TOP_BOTTOM?280f:portrait?162f:180f;
  return base*scale;
 }

 /** Dex-verified SlideHelper.overScroll: int(d / (2.5*a + (1+a)^1.2)), a = |d|/D. */
 static int overScrollPx(float inwardPx,float rangePx){
  if(!(inwardPx>0f)||!(rangePx>0f))return 0;
  float a=Math.abs(inwardPx)/rangePx;
  double denom=2.5*a+Math.pow(1.0+a,1.2);
  return denom>0?(int)(inwardPx/denom):0;
 }

 /** Signed stage-axis shift for a live side-card swipe (linear outward, damped inward). */
 static float dragShiftPx(int mode,boolean sideRight,boolean portrait,float density,float dx,float dy){
  int sign=outwardSign(mode,sideRight);
  float outward=axisValue(mode,dx,dy)*sign;
  if(outward>=0f)return outward*sign;
  return -overScrollPx(-outward,overScrollRangePx(mode,portrait,density))*sign;
 }

 static float removeDistanceThresholdPx(float cardExtent,float density){
  float d=Math.max(.5f,density);
  return Math.max(36f*d,12f*d+Math.max(0f,cardExtent)*.38f);
 }

 static boolean shouldCommitSwipe(float outwardPx,float outwardVelocityPxPerSec,
                                  float cardExtent,float density,float touchSlopPx){
  float d=Math.max(.5f,density);
  if(!(outwardPx>Math.max(1f,touchSlopPx)))return false;
  if(outwardVelocityPxPerSec>=FLING_MIN_DP_PER_SEC*d)return true;
  return outwardPx>=removeDistanceThresholdPx(cardExtent,d)&&outwardVelocityPxPerSec>-150f*d;
 }

 static float clampedDismissVelocity(float outwardVelocityPxPerSec,float density){
  float max=FLING_MAX_DP_PER_SEC*Math.max(.5f,density);
  if(!Float.isFinite(outwardVelocityPxPerSec)||outwardVelocityPxPerSec<=0f)return 0f;
  return Math.min(max,outwardVelocityPxPerSec);
 }

 /** Signed shift along the dismiss axis that clears both the stage and physical display edge. */
 static float offscreenShiftPx(float[] box,int mode,boolean sideRight,
                               int stageOriginX,int stageOriginY,int stageW,int stageH,
                               int displayW,int displayH,float extraMarginPx){
  float margin=Math.max(0f,extraMarginPx);
  if(mode==PaneLayout.TOP_BOTTOM){
   float topClear=Math.max(0,stageOriginY)+box[1]+box[3]+margin;
   return -Math.max(box[3]+margin,topClear);
  }
  if(sideRight){
   int rightBound=displayW>0?displayW-stageOriginX:stageW;
   float span=Math.max(stageW,rightBound)-box[0]+margin;
   return Math.max(box[2]+margin,span);
  }
  float leftClear=Math.max(0,stageOriginX)+box[0]+box[2]+margin;
  return -Math.max(box[2]+margin,leftClear);
 }

 /** Pure Java evaluation of PathInterpolator(0.3f, 0f, 1f, 1f) used by closeChildTaskFormPopView. */
 static float menuSlideProgress(float fraction){
  return cubicBezier(.3f,0f,1f,1f,fraction);
 }

 static float cubicBezier(float x1,float y1,float x2,float y2,float t){
  if(!Float.isFinite(t)||t<=0f)return 0f;
  if(t>=1f)return 1f;
  double lo=0,hi=1,u=t;
  for(int i=0;i<8;i++){
   double x=bezierCoord(x1,x2,u)-t;
   if(Math.abs(x)<1e-6)break;
   double dx=bezierSlope(x1,x2,u);
   if(Math.abs(dx)<1e-6)break;
   if(x>0)hi=u;else lo=u;
   double next=u-x/dx;
   u=(next<=lo||next>=hi)?.5*(lo+hi):next;
  }
  for(int i=0;i<20&&hi-lo>1e-6;i++){
   double mid=.5*(lo+hi);
   if(bezierCoord(x1,x2,mid)<t)lo=mid;else hi=mid;
   u=.5*(lo+hi);
  }
  return (float)bezierCoord(y1,y2,u);
 }

 private static double bezierCoord(double p1,double p2,double u){
  double inv=1.0-u;
  return 3.0*inv*inv*u*p1+3.0*inv*u*u*p2+u*u*u;
 }

 private static double bezierSlope(double p1,double p2,double u){
  double inv=1.0-u;
  return 3.0*inv*inv*p1+6.0*inv*u*(p2-p1)+3.0*u*u*(1.0-p2);
 }

 /** Analytical SpringForce ODE matching AndroidX DynamicAnimation pixel rest thresholds. */
 static final class DampedSpring {
  private static final double VALUE_THRESHOLD=.75;
  private static final double VELOCITY_THRESHOLD=VALUE_THRESHOLD*62.5;
  final double omega,damping,start,target,initialVelocity;

  DampedSpring(float stiffness,float dampingRatio,float start,float target,float initialVelocity){
   if(!(stiffness>0f)||!(dampingRatio>0f)||!Float.isFinite(start)||!Float.isFinite(target)||!Float.isFinite(initialVelocity))
    throw new IllegalArgumentException("Invalid spring parameters");
   this.omega=Math.sqrt(stiffness);
   this.damping=dampingRatio;
   this.start=start;
   this.target=target;
   this.initialVelocity=initialVelocity;
  }

  float value(double seconds){
   if(!(seconds>0))return (float)start;
   double x0=start-target,v0=initialVelocity,a=omega*damping;
   double offset;
   if(damping<1.0){
    double wd=omega*Math.sqrt(1.0-damping*damping);
    double b=(v0+a*x0)/wd;
    offset=Math.exp(-a*seconds)*(x0*Math.cos(wd*seconds)+b*Math.sin(wd*seconds));
   }else if(damping==1.0){
    offset=Math.exp(-omega*seconds)*(x0+(v0+omega*x0)*seconds);
   }else{
    double wd=omega*Math.sqrt(damping*damping-1.0);
    double r1=-a+wd,r2=-a-wd;
    double c1=(v0-r2*x0)/(r1-r2),c2=x0-c1;
    offset=c1*Math.exp(r1*seconds)+c2*Math.exp(r2*seconds);
   }
   return (float)(target+offset);
  }

  double velocity(double seconds){
   double t=Math.max(0.0,seconds),x0=start-target,v0=initialVelocity,a=omega*damping;
   if(damping<1.0){
    double wd=omega*Math.sqrt(1.0-damping*damping);
    double b=(v0+a*x0)/wd;
    double decay=Math.exp(-a*t),cos=Math.cos(wd*t),sin=Math.sin(wd*t);
    double pos=x0*cos+b*sin;
    return decay*(-a*pos+(-x0*wd*sin+b*wd*cos));
   }else if(damping==1.0){
    double b=v0+omega*x0,decay=Math.exp(-omega*t);
    return decay*(b-omega*(x0+b*t));
   }
   double wd=omega*Math.sqrt(damping*damping-1.0);
   double r1=-a+wd,r2=-a-wd;
   double c1=(v0-r2*x0)/(r1-r2),c2=x0-c1;
   return c1*r1*Math.exp(r1*t)+c2*r2*Math.exp(r2*t);
  }

  boolean atRest(double seconds){
   return Math.abs(value(seconds)-target)<VALUE_THRESHOLD&&Math.abs(velocity(seconds))<VELOCITY_THRESHOLD;
  }

  long settleMillis(long maxMillis){
   long cap=Math.max(1L,maxMillis);
   for(long ms=1;ms<=cap;ms++)if(atRest(ms/1000.0))return ms;
   return cap;
  }
 }

 /** Forward run of Vivo's SpringInterpolator(0, 1, 0.25f, 0, TYPE_DURATION) for 250ms remove/blur. */
 static final class RemoveCurve {
  private static final float FREQUENCY=(float)(2*Math.PI/Math.log(2))/.25f;
  private static final float ESTIMATED_MS=9.232803f/FREQUENCY*1000f;
  private static final float THRESHOLD=1e-4f*.75f;
  private float last,value,velocity;
  private boolean initialized;

  float sample(float fraction){
   if(!Float.isFinite(fraction))throw new IllegalArgumentException("Invalid fraction");
   if(fraction<=0f||fraction>=1f){
    initialized=false;last=0f;value=fraction<=0f?0f:1f;velocity=0f;
    return value;
   }
   if(!initialized){initialized=true;last=0f;value=velocity=0f;}
   if(fraction<last)throw new IllegalArgumentException("Retarget with a fresh remove curve");
   long millis=(long)(Math.abs(fraction-last)*ESTIMATED_MS);last=fraction;
   if(Math.abs(velocity)<THRESHOLD*62.5f&&Math.abs(value-1f)<THRESHOLD){
    value=1f;velocity=0f;return value;
   }
   double t=millis/1000.0,x=(double)value-1.0,b=(double)velocity+FREQUENCY*x;
   double delta=x+b*t,decay=Math.pow(Math.E,-FREQUENCY*t);
   value=(float)(delta*decay+1.0);
   velocity=(float)(delta*decay*(-FREQUENCY)+b*decay);
   return value;
  }
 }

 static float removeScale(float eased){
  float f=Math.max(0f,Math.min(1f,eased));
  return REMOVE_SCALE_START+(REMOVE_SCALE_END-REMOVE_SCALE_START)*f;
 }

 static float removeAlpha(float eased){
  return Math.max(0f,Math.min(1f,1f-eased));
 }

 static float exitCardBlur(float eased){
  return EXIT_CARD_BLUR_MAX*Math.max(0f,Math.min(1f,eased));
 }

 static float exitBackdropBlur(float eased){
  return EXIT_BACKDROP_BLUR_START*Math.max(0f,Math.min(1f,1f-eased));
 }

 /** Exact closed-form critically damped response of Vivo's 500ms ContainerExitAnimation
  *  SpringInterpolator(0, 1, 0.5f, 0, TYPE_DURATION), invariant to frame step size. */
 static float containerExitProgress(float fraction){
  if(!Float.isFinite(fraction)||fraction<=0f)return 0f;
  if(fraction>=1f)return 1f;
  double u=9.232803*fraction;
  return (float)(1.0-(1.0+u)*Math.exp(-u));
 }

 /** Dex-verified VivoMultiTaskHelper.getPriorityHighestVivoMultiTaskState(list, excluded):
  *  first pinned slot wins immediately; otherwise strictly largest activeOrder wins. */
 static int pickMainSuccessor(boolean[] pinned,long[] activeOrders,int removedIndex){
  if(pinned==null||activeOrders==null||pinned.length!=activeOrders.length)
   throw new IllegalArgumentException("Mismatched candidate arrays");
  int best=-1;
  for(int i=0;i<activeOrders.length;i++){
   if(i==removedIndex)continue;
   if(best<0||activeOrders[i]>activeOrders[best])best=i;
   if(pinned[i])return i;
  }
  return best;
 }

 /** Assigns initial monotonic activity ranks: primary highest (n), side rail descending (n-1..1). */
 static long seedActiveOrders(long[] orders,int primary,long[] saved){
  if(orders==null||orders.length==0)return 0L;
  int n=orders.length;
  if(saved!=null&&saved.length==n){
   long max=0L;
   for(int i=0;i<n;i++){
    orders[i]=saved[i];
    if(saved[i]>max)max=saved[i];
   }
   return max;
  }
  int p=Math.max(0,Math.min(primary,n-1));
  long rank=n-1;
  for(int i=0;i<n;i++)if(i!=p)orders[i]=rank--;
  orders[p]=n;
  return n;
 }

 /** Records a side->main promotion so the demoted previous main becomes top unpinned side successor. */
 static long recordPromote(long[] orders,int oldPrimary,int newPrimary,long nextActive){
  if(orders==null)return nextActive;
  if(oldPrimary>=0&&oldPrimary<orders.length&&oldPrimary!=newPrimary)orders[oldPrimary]=++nextActive;
  if(newPrimary>=0&&newPrimary<orders.length)orders[newPrimary]=++nextActive;
  return nextActive;
 }

 /** Records a newly added window while keeping the resulting main window strictly highest. */
 static long recordAdd(long[] orders,int previousPrimary,int freshIndex,boolean freshIsPrimary,long nextActive){
  if(orders==null)return nextActive;
  if(freshIsPrimary){
   if(previousPrimary>=0&&previousPrimary<orders.length&&previousPrimary!=freshIndex)orders[previousPrimary]=++nextActive;
   if(freshIndex>=0&&freshIndex<orders.length)orders[freshIndex]=++nextActive;
  }else{
   if(freshIndex>=0&&freshIndex<orders.length)orders[freshIndex]=++nextActive;
   if(previousPrimary>=0&&previousPrimary<orders.length&&previousPrimary!=freshIndex)orders[previousPrimary]=++nextActive;
  }
  return nextActive;
 }

 /** Records a side-slot touch (replacement or committed sort) while keeping current main highest. */
 static long recordSideTouch(long[] orders,int touchedIndex,int currentPrimary,long nextActive){
  if(orders==null)return nextActive;
  if(touchedIndex>=0&&touchedIndex<orders.length)orders[touchedIndex]=++nextActive;
  if(currentPrimary>=0&&currentPrimary<orders.length&&currentPrimary!=touchedIndex)orders[currentPrimary]=++nextActive;
  return nextActive;
 }
}
