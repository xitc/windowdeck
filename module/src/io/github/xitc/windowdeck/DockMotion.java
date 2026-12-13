package io.github.xitc.windowdeck;

/** Distances in dp, independent of Launcher density and input sampling rate. */
final class DockMotion {
 static final int HEIGHT=64;
 static final float BOTTOM=21.5f;
 // Inverse of the clockwise task projection. Only deltas are used.
 static float along(boolean rotated,float x,float y){return rotated?y:x;}
 static float outward(boolean rotated,float x,float y){return rotated?-x:y;}
 static int cell(int span,int margins,int maximum,int count,boolean add){
  return Math.max(1,Math.min(maximum,(span-margins)/(count+(add?2:1))));
 }
 static int menuStart(int center,int span,int width,int margin){
  return Math.max(margin,Math.min(center-width/2,span-width-margin));
 }
 static float bottom(float progress){
  return -HEIGHT+(HEIGHT+BOTTOM)*progress;
 }
 static final float START=8, CONFIRM=24, HANDOFF=120;
 // This edge owns the stream. There is no Launcher Home consumer to hand off to.
 static boolean edgeOffAxis(float rise,float drift){
  return Math.abs(drift)>Math.max(36,rise);
 }
 static boolean edgeConfirm(float rise,float drift){
  return rise>=18&&rise>=Math.abs(drift);
 }
 static float progress(float rise){
  return Math.max(0,Math.min(1,(rise-START)/56));
 }
 static boolean dismiss(float distance,float velocity,float fling){
  return Math.abs(velocity)>=fling?velocity>0:distance>=18;
 }
 static float offset(float rise){
  // Blend back to the original Home travel without a step at either endpoint.
  if(rise<HANDOFF)return Math.max(0,rise);
  float t=Math.max(0,Math.min(1,(rise-HANDOFF)/240));
  return HANDOFF*(1-t*t*(3-2*t));
 }
}
