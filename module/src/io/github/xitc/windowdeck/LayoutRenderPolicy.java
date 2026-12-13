package io.github.xitc.windowdeck;

/** Task configuration, independent of IME padding, main zoom and main/side role. */
final class LayoutRenderPolicy {
 static boolean resizable(int mode){return mode==1||mode==2||mode==3;}
 static int[] bounds(int[] natural,int mode,int axis,boolean resizable,
                     int stableWidth,int stableHeight,int unit){
  int w=natural[0],h=natural[1];
  if((mode!=PaneLayout.TOP_BOTTOM&&mode!=PaneLayout.TASKBAR)||axis==2||!resizable||w>=h
    ||stableWidth<100||stableHeight<=stableWidth)return new int[]{w,h};
  // Reserve the add slot even with one task. Count and primary cannot alter ratio.
  int[] available=PaneLayout.mainBox(stableWidth,stableHeight,1,unit,0,0,mode);
  if(available[2]<2||available[3]<=available[2])return new int[]{w,h};
  // Keep the natural portrait width (and density); shorten height to reflow.
  // Never enlarge beyond the ordinary portrait task, or cross into landscape.
  int height=(int)Math.min(h,Math.round((double)w*available[3]/available[2]));
  return new int[]{w,Math.max(w+1,height)};
 }
 /** Restore a height-shortened portrait task to full natural bounds before fullscreen expansion. */
 static int[] fullscreenRestoreBounds(int[] current,int[] natural,int axis){
  if(current==null||natural==null||current.length<2||natural.length<2||axis==2)return null;
  if(current[0]<1||current[1]<1||natural[0]!=current[0]||natural[1]<=current[1])return null;
  return new int[]{natural[0],natural[1]};
 }
 private LayoutRenderPolicy(){}
}
