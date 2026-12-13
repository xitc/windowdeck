package io.github.xitc.windowdeck;

/** vivo's ordinary container entry: one measured rail, no delayed side start. */
final class RailEntrance {
 static final long DURATION_MS=500;
 static boolean valid(int[] value){
  return value!=null&&value.length==4&&value[0]>0&&value[1]>value[0]
    &&(value[2]==PaneLayout.LEFT_RIGHT||value[2]==PaneLayout.TOP_BOTTOM)
    &&value[3]!=0&&(value[2]==PaneLayout.LEFT_RIGHT||value[3]>0)
    &&Math.abs((long)value[3])<=(value[2]==PaneLayout.LEFT_RIGHT?value[0]:value[1]);
 }
 static int originX(int[] geometry){return geometry[3]<0?geometry[0]+geometry[3]:0;}
 static float offset(int extent,long elapsed){
  return offset(extent,elapsed,DURATION_MS);
 }
 static float offset(int extent,long elapsed,long durationMs){
  long span=durationMs>0?durationMs:DURATION_MS;
  return -extent*(1-CornerGesture.enterFraction(Math.max(0,Math.min(1,elapsed/(float)span))));
 }
 private RailEntrance(){}
}
