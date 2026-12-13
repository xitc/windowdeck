package io.github.xitc.windowdeck;
/** Android ActivityInfo orientation values, kept pure for geometry regression tests. */
final class OrientationPolicy {
 // Display orientation, not IME-reduced stage geometry, determines presentation.
 static boolean rotatePresentation(int renderW,int renderH,int displayW,int displayH){
  return renderW>renderH&&displayH>displayW;
 }
 static int[] presentationSize(int renderW,int renderH,boolean rotate){
  return rotate?new int[]{renderH,renderW}:new int[]{renderW,renderH};
 }
 static int axis(int requested){
  switch(requested){case 0:case 6:case 8:case 11:return 2;
   case 1:case 7:case 9:case 12:return 1;default:return 0;}
 }
 /** Starting pose already on screen. An explicit portrait or landscape axis is kept.
  *  Axis 0 stays an unknown request; the committed render size only names the pose. */
 static int committedAxis(int requestedAxis,int renderW,int renderH,int displayW,int displayH){
  if(requestedAxis==1||requestedAxis==2)return requestedAxis;
  if(requestedAxis!=0||renderW<2||renderH<2||displayW<2||displayH<2)return 0;
  if(rotatePresentation(renderW,renderH,displayW,displayH))return 2;
  if(renderH>renderW)return 1;
  if(renderW>renderH)return 2;
  return 0;
 }
 static int[] bounds(int baseW,int baseH,int displayW,int displayH,int axis){
  int shortEdge=Math.max(1,Math.min(displayW,displayH)),longEdge=Math.max(1,Math.max(displayW,displayH));
  if(axis==2)return new int[]{longEdge,shortEdge};
  if(axis==1)return new int[]{shortEdge,longEdge};
  return new int[]{Math.max(1,baseW),Math.max(1,baseH)};
 }
 /** Whether a fullscreen source task was already running in landscape before embedding. */
 static boolean runtimeLandscapeSource(boolean portraitBridge,int sourceRotation,int taskRotation,int configOrientation,int boundsW,int boundsH){
  if(portraitBridge)return false;
  if(sourceRotation==1||sourceRotation==3||taskRotation==1||taskRotation==3)return true;
  if(boundsW>1&&boundsH>1&&boundsW!=boundsH)return boundsW>boundsH;
  return configOrientation==2;
 }
 static int targetCommittedAxis(int nextAxis,int naturalW,int naturalH,int displayW,int displayH){
  if(nextAxis!=0&&nextAxis!=1&&nextAxis!=2)return 0;
  int[] next=bounds(naturalW,naturalH,displayW,displayH,nextAxis);
  return committedAxis(nextAxis,next[0],next[1],displayW,displayH);
 }
 /** An axis normalization such as 0 -> 1 on a portrait render buffer changes neither
  *  the committed visual orientation nor the buffer size, so its fitted pose stays valid. */
 static boolean preservesCommittedPose(int oldAxis,int nextAxis,int oldRenderW,int oldRenderH,int nextRenderW,int nextRenderH,int displayW,int displayH){
  if(oldAxis==nextAxis||oldRenderW<2||oldRenderH<2||oldRenderW!=nextRenderW||oldRenderH!=nextRenderH||displayW<2||displayH<2)return false;
  int oldVisual=committedAxis(oldAxis,oldRenderW,oldRenderH,displayW,displayH);
  int nextVisual=committedAxis(nextAxis,nextRenderW,nextRenderH,displayW,displayH);
  return (oldVisual==1||oldVisual==2)&&oldVisual==nextVisual;
 }
}
