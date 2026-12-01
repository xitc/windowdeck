package io.github.xitc.windowdeck;

/** Pixel geometry only. The card keeps its base size; the content keeps its scale. */
final class ImeViewport {
 static int height(int width,int height,int cardWidth,int cardHeight,int top,int keyboardTop){
  if(width<2||height<2||cardWidth<2||cardHeight<2)return -1;
  double scale=Math.min(cardWidth/(double)width,cardHeight/(double)height);
  double available=(keyboardTop-(double)top)/scale;
  // A nearly covered card cannot offer a usable editor. Use the existing fallback.
  if(!Double.isFinite(available)||available<Math.max(160,height/5))return -1;
  return (int)Math.min(height,Math.floor(available));
 }
 static int plateHeight(int cardHeight,int baseHeight,int contentHeight){
  if(baseHeight<1||contentHeight<1)return cardHeight;
  return Math.max(1,Math.min(cardHeight,(int)Math.floor(cardHeight*(double)contentHeight/baseHeight)));
 }
 private ImeViewport(){}
}
