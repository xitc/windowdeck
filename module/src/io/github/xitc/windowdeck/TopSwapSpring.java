package io.github.xitc.windowdeck;

import java.util.Arrays;

/** One task's type 20 coordinate spring in an ordinary same-layout exchange:
 *  RB.y for top/bottom, RB.x for left-rail left/right, mirrored LB.x for right-rail. */
final class TopSwapSpring {
 static final long WATCHDOG_MS=1500;
 static final int COORD_RB_X=4,COORD_RB_Y=5,COORD_LB_X=6;
 private static final float FREQUENCY=(float)(2*Math.PI/Math.log(2))/.5f;
 private static final float STOP_DISTANCE=1.5f,STOP_VELOCITY=STOP_DISTANCE*62.5f;
 final CardMotion.Pose from,to;
 final int coordIndex;
 final float start,goal;
 final boolean physical;
 private final CardMotion.Pose continuation;
 private Float previousGoal;
 float position,velocity;
 boolean done;

 static int coordIndex(int mode,boolean sideRight){
  return mode==PaneLayout.TOP_BOTTOM?COORD_RB_Y:(sideRight?COORD_LB_X:COORD_RB_X);
 }

 TopSwapSpring(CardMotion.Pose from,CardMotion.Pose to,TopSwapSpring previous){
  this(from,to,previous,COORD_RB_Y);
 }

 TopSwapSpring(CardMotion.Pose from,CardMotion.Pose to,TopSwapSpring previous,int coordIndex){
  this.from=from;this.to=to;this.coordIndex=coordIndex;
  start=from.quad[coordIndex];
  float end=to.quad[coordIndex];
  physical=Math.abs(end-start)>.5f;
  // An unchanged driving coordinate cannot parameterize a changing quad. Use the
  // maximum corner displacement as the spring's distance for this degenerate segment.
  goal=physical?end:start+span(from,to);
  position=start;
  done=!physical&&Arrays.equals(from.quad,to.quad)&&Arrays.equals(from.box,to.box)
    &&Arrays.equals(from.crop,to.crop)&&from.radius==to.radius;
  if(physical&&previous!=null&&previous.coordIndex==coordIndex&&previous.physical&&!previous.done){
   velocity=previous.velocity;
   previousGoal=previous.goal;
   continuation=previous.continuationFrom(start,goal);
  }else continuation=null;
 }

 private static float span(CardMotion.Pose from,CardMotion.Pose to){
  float span=1;
  for(int i=0;i<8;i++)span=Math.max(span,Math.abs(to.quad[i]-from.quad[i]));
  return span;
 }

 private CardMotion.Pose continuationFrom(float source,float destination){
  float away=Math.signum(source-destination);
  CardMotion.Pose anchor=null;
  float far=0;
  for(CardMotion.Pose p:new CardMotion.Pose[]{from,to,continuation}){
   if(p==null)continue;
   float distance=(p.quad[coordIndex]-source)*away;
   if(distance>far){far=distance;anchor=p;}
  }
  return anchor;
 }

 private void advanceSeconds(double t,float target){
  double offset=(double)position-target,linear=velocity+FREQUENCY*offset;
  double delta=offset+linear*t,decay=Math.exp(-FREQUENCY*t);
  position=(float)(target+delta*decay);
  velocity=(float)((linear-FREQUENCY*delta)*decay);
 }

 CardMotion.Pose step(long millis,boolean forceEnd,int originX,int originY){
  if(!done&&!forceEnd&&millis>0){
   if(previousGoal!=null){
    long first=millis/2,second=millis-first;
    advanceSeconds(first/1000d,previousGoal);
    advanceSeconds(second/1000d,goal);
    previousGoal=null;
   }else advanceSeconds(millis/1000d,goal);
   done=Math.abs(position-goal)<STOP_DISTANCE&&Math.abs(velocity)<STOP_VELOCITY;
  }
  return poseAt(forceEnd,originX,originY);
 }

 CardMotion.Pose stepNanos(long nanos,boolean forceEnd,int originX,int originY){
  if(!done&&!forceEnd&&nanos>0){
   if(previousGoal!=null){
    long first=nanos/2,second=nanos-first;
    advanceSeconds(first/1_000_000_000d,previousGoal);
    advanceSeconds(second/1_000_000_000d,goal);
    previousGoal=null;
   }else advanceSeconds(nanos/1_000_000_000d,goal);
   done=Math.abs(position-goal)<STOP_DISTANCE&&Math.abs(velocity)<STOP_VELOCITY;
  }
  return poseAt(forceEnd,originX,originY);
 }

 private CardMotion.Pose poseAt(boolean forceEnd,int originX,int originY){
  if(forceEnd||done){position=goal;velocity=0;done=true;return to;}
  float progress=(position-start)/(goal-start);
  if(progress<0&&continuation!=null&&Math.abs(continuation.quad[coordIndex]-start)>.5f){
   float back=(position-start)/(continuation.quad[coordIndex]-start);
   return MainSideMotion.betweenType20(from,continuation,back,originX,originY);
  }
  return MainSideMotion.betweenType20(from,to,progress,originX,originY);
 }
}
