package io.github.xitc.windowdeck;

/** Surface matrix and visible keyboard rectangle in display coordinates. */
final class ImeFloatGeometry {
 final float scale,x,y,a,b,c,d,left,top,width,travelX,travelY;
 final boolean rotated;
 private ImeFloatGeometry(float scale,float x,float y,boolean rotate,float left,float top,
                          float width,float travelX,float travelY){
  this.scale=scale;this.x=x;this.y=y;rotated=rotate;
  a=d=rotate?0:scale;b=rotate?-scale:0;c=rotate?scale:0;
  this.left=left;this.top=top;this.width=width;this.travelX=travelX;this.travelY=travelY;
 }
 static ImeFloatGeometry place(int left,int top,int right,int bottom,
   int dl,int dt,int dr,int db,int leashX,int leashY,int margin,boolean rotate,
   int insetLeft,int insetTop,int insetRight,int insetBottom,float anchorX,float anchorY){
  int w=right-left,h=bottom-top;
  if(w<=0||h<=0||left<dl||top<dt||right>dr||bottom>db)return null;
  // Narrow IME sources already float and provide their own positioning.
  if(w<(dr-dl)*.7f)return null;
  int contentW=rotate?h:w,contentH=rotate?w:h;
  int roomW=dr-dl-insetLeft-insetRight-2*margin,roomH=db-dt-insetTop-insetBottom-2*margin;
  float scale=Math.min(.72f,Math.min(roomW/(float)contentW,roomH/(float)contentH));
  if(scale<=0)return null;
  float width=contentW*scale, travelX=Math.max(0,roomW-width), travelY=Math.max(0,roomH-contentH*scale);
  float targetLeft=dl+insetLeft+margin+anchorX*travelX,targetTop=dt+insetTop+margin+anchorY*travelY;
  float x=rotate?targetLeft+scale*(bottom-leashY):targetLeft-scale*(left-leashX);
  float y=rotate?targetTop-scale*(left-leashX):targetTop-scale*(top-leashY);
  return new ImeFloatGeometry(scale,x,y,rotate,targetLeft,targetTop,width,travelX,travelY);
 }
}
