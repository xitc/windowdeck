package io.github.xitc.windowdeck;

/** Task configuration, independent of IME padding, main zoom and main/side role. */
final class LayoutRenderPolicy {
 static boolean resizable(int mode){return mode==1||mode==2||mode==3;}
 static int[] bounds(int[] natural,int mode,int axis,boolean resizable,
                     int stableWidth,int stableHeight,int unit){
  int w=natural[0],h=natural[1];
  if(mode!=PaneLayout.TOP_BOTTOM||axis==2||!resizable||w>=h
    ||stableWidth<100||stableHeight<=stableWidth)return new int[]{w,h};
  // Reserve the add slot even with one task. Count and primary cannot alter ratio.
  int[] available=PaneLayout.mainBox(stableWidth,stableHeight,1,unit,0,0,mode);
  if(available[2]<2||available[3]<=available[2])return new int[]{w,h};
  // Keep the natural portrait width (and density); shorten height to reflow.
  // Never enlarge beyond the ordinary portrait task, or cross into landscape.
  int height=(int)Math.min(h,Math.round((double)w*available[3]/available[2]));
  return new int[]{w,Math.max(w+1,height)};
 }
 private LayoutRenderPolicy(){}
}
