package io.github.xitc.windowdeck;

/**
 * Pure animation math for launching a pinned app-group shortcut into the workbench.
 *
 * <p>Coordinates two phases on a consistent spring grammar:
 * <ol>
 *   <li>Trampoline icon-lift prelude ({@link #PRELUDE_MS}): expands the tapped desktop icon
 *       card smoothly toward the workbench stage while the host container starts.</li>
 *   <li>Workbench multi-window group entrance ({@link #ENTRANCE_MS}): primary card springs
 *       into place while side-rail cards stagger in along the active rail axis using
 *       OriginOS 7's {@link MotionSpec#DELAY_TIME} schedule.</li>
 * </ol>
 */
final class ShortcutEntranceMotion {
 static final long PRELUDE_MS=340;
 static final long ENTRANCE_MS=MotionSpec.MULTI_WINDOW_MS;
 static final float MAIN_START_SCALE=0.84f;
 static final float SIDE_START_SCALE=0.90f;
 static final float MAIN_ANCHOR_PULL=0.22f;
 static final float SIDE_EDGE_SHIFT_FRACTION=0.55f;
 static final float MAIN_ALPHA_WINDOW=0.30f;
 static final float SIDE_ALPHA_WINDOW=0.38f;
 static final float COVER_FADE_MS=180f;

 private ShortcutEntranceMotion(){}

 /**
  * Computes the starting stage-relative box {left, top, width, height} for a slot during
  * shortcut multi-window entrance.
  *
  * @param target      final card box {left, top, width, height} in stage coordinates
  * @param position    entrance display position: 0 for primary, 1..4 for side rail
  * @param layoutMode  PaneLayout.LEFT_RIGHT or PaneLayout.TOP_BOTTOM
  * @param sideRight   whether the left-right side rail sits on the right edge
  * @param stageW      stage width in pixels
  * @param stageH      stage height in pixels
  * @param sourceInStage optional tapped shortcut icon rect {left, top, width, height} in stage coordinates
  */
 static float[] startBox(int[] target,int position,int layoutMode,boolean sideRight,
   int stageW,int stageH,int[] sourceInStage){
  float w=Math.max(1f,target[2]),h=Math.max(1f,target[3]);
  float cx=target[0]+w*0.5f,cy=target[1]+h*0.5f;
  int mode=ShortcutGroup.normalizeLayoutMode(layoutMode);

  if(position<=0){
   float sw=Math.max(1f,w*MAIN_START_SCALE);
   float sh=Math.max(1f,h*MAIN_START_SCALE);
   float startCx=cx;
   float startCy=cy+Math.min(h*0.045f,stageH*0.03f);
   if(sourceInStage!=null&&sourceInStage.length==4&&sourceInStage[2]>0&&sourceInStage[3]>0){
    float iconCx=sourceInStage[0]+sourceInStage[2]*0.5f;
    float iconCy=sourceInStage[1]+sourceInStage[3]*0.5f;
    startCx=MotionSpec.lerp(cx,iconCx,MAIN_ANCHOR_PULL);
    startCy=MotionSpec.lerp(cy,iconCy,MAIN_ANCHOR_PULL);
   }
   return new float[]{startCx-sw*0.5f,startCy-sh*0.5f,sw,sh};
  }

  float sw=Math.max(1f,w*SIDE_START_SCALE);
  float sh=Math.max(1f,h*SIDE_START_SCALE);
  float shiftX=0f,shiftY=0f;
  if(mode==PaneLayout.LEFT_RIGHT){
   float travel=Math.max(w*SIDE_EDGE_SHIFT_FRACTION,stageW*0.08f);
   shiftX=sideRight?travel:-travel;
  }else{
   float travel=Math.max(h*SIDE_EDGE_SHIFT_FRACTION,stageH*0.06f);
   shiftY=-travel;
  }
  return new float[]{cx+shiftX-sw*0.5f,cy+shiftY-sh*0.5f,sw,sh};
 }

 /** Local staggered progress in [0, 1] for a card at the given global elapsed fraction. */
 static float localProgress(float rawFraction,int position){
  float clamped=clamp01(rawFraction);
  return MotionSpec.staggered(clamped,Math.max(0,position),ENTRANCE_MS);
 }

 /** Curved geometric progress using WindowDeck's COUI geometry spring. */
 static float curvedProgress(float rawFraction,int position){
  return MotionSpec.geometry(localProgress(rawFraction,position));
 }

 /** Interpolates a card box {left, top, width, height} at the given curved progress. */
 static float[] interpolateBox(float[] from,int[] to,float progress){
  return new float[]{
   MotionSpec.lerp(from[0],to[0],progress),
   MotionSpec.lerp(from[1],to[1],progress),
   Math.max(1f,MotionSpec.lerp(from[2],to[2],progress)),
   Math.max(1f,MotionSpec.lerp(from[3],to[3],progress)),
  };
 }

 /** Opacity ramp in [0, 1] for a card at the given global elapsed fraction. */
 static float cardAlpha(float rawFraction,int position){
  float local=localProgress(rawFraction,position);
  if(local<=0f)return 0f;
  float window=position<=0?MAIN_ALPHA_WINDOW:SIDE_ALPHA_WINDOW;
  if(local>=window)return 1f;
  float t=local/window;
  // Ease-out cubic so cards materialize cleanly without snapping.
  float inv=1f-t;
  return 1f-inv*inv*inv;
 }

 /** Trampoline launch card box interpolation from desktop icon rect toward centered preview card. */
 static float[] preludeBox(int[] sourceBounds,int screenW,int screenH,float rawFraction){
  float t=MotionSpec.geometry(clamp01(rawFraction));
  float targetW=screenW*0.72f;
  float targetH=screenH*0.44f;
  float targetL=(screenW-targetW)*0.5f;
  float targetT=(screenH-targetH)*0.5f;
  float startL,startT,startW,startH;
  if(sourceBounds!=null&&sourceBounds.length==4&&sourceBounds[2]>0&&sourceBounds[3]>0){
   startL=sourceBounds[0];startT=sourceBounds[1];
   startW=sourceBounds[2];startH=sourceBounds[3];
  }else{
   float fallback=Math.min(screenW,screenH)*0.16f;
   startL=(screenW-fallback)*0.5f;
   startT=(screenH-fallback)*0.5f;
   startW=fallback;startH=fallback;
  }
  return new float[]{
   MotionSpec.lerp(startL,targetL,t),
   MotionSpec.lerp(startT,targetT,t),
   Math.max(1f,MotionSpec.lerp(startW,targetW,t)),
   Math.max(1f,MotionSpec.lerp(startH,targetH,t)),
  };
 }

 /** Background scrim alpha during the trampoline launch prelude (0 -> 0.56). */
 static float preludeScrimAlpha(float rawFraction){
  float t=MotionSpec.geometry(clamp01(rawFraction));
  return Math.max(0f,Math.min(0.56f,t*0.56f));
 }

 private static float clamp01(float v){
  return v<=0f?0f:(v>=1f?1f:v);
 }
}
