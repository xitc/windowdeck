package io.github.xitc.windowdeck;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Transient overlay views mounted inside {@link HandoffCover}. */
final class HandoffOverlays {
 private HandoffOverlays(){}

 static final class AddPreview extends View {
  private final Button add;
  private final Matrix projection=new Matrix();
  private final Path cardHole=new Path();
  private final int x,y,right,screenWidth;
  private final boolean sideRight;
  private float fraction;
  private boolean hasCardHole;

  AddPreview(Context context,int[] box,float[] quad,boolean sideRight,int screenWidth){
   super(context);
   add=Ui.addCard(new ContextThemeWrapper(context,android.R.style.Theme_Material_NoActionBar));
   setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
   x=box[0];y=box[1];right=box[2];
   this.sideRight=sideRight;this.screenWidth=screenWidth;
   int w=right-x,h=box[3]-y;
   add.measure(MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY));
   add.layout(0,0,w,h);
   projection.setPolyToPoly(new float[]{0,0,w,0,w,h,0,h},0,quad,0,4);
  }

  void update(float value,RectF card,float cardRadius){
   fraction=value;
   if(card!=null&&!card.isEmpty()){
    cardHole.rewind();
    cardHole.addRoundRect(card,cardRadius,cardRadius,Path.Direction.CW);
    hasCardHole=true;
   }else hasCardHole=false;
   invalidate();
  }

  @Override protected void onDraw(Canvas canvas){
   int save=canvas.save();
   if(hasCardHole)canvas.clipOutPath(cardHole);
   float shift=sideRight?(screenWidth-x)*(1f-fraction):-right*(1f-fraction);
   canvas.translate(x+shift,y);
   canvas.concat(projection);add.draw(canvas);
   canvas.restoreToCount(save);
  }
 }

 static final class EntranceWallpaper extends FrameLayout {
  private final Path hole=new Path();
  private final ImageView image;

  EntranceWallpaper(Context context,Bitmap bitmap){
   super(context);
   image=new ImageView(context);
   image.setScaleType(ImageView.ScaleType.FIT_XY);
   image.setImageBitmap(bitmap);
   image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
   addView(image,new FrameLayout.LayoutParams(-1,-1));
  }

  void update(RectF card,float radius,float progress){
   hole.rewind();
   hole.addRoundRect(card,radius,radius,Path.Direction.CW);
   float blur=180f*EntranceMotion.revealAlpha(progress);
   image.setRenderEffect(blur>=1f?RenderEffect.createBlurEffect(blur,blur,Shader.TileMode.CLAMP):null);
   image.setAlpha(EntranceMotion.backdropFraction(2f*progress));
   invalidate();
  }

  @Override protected void dispatchDraw(Canvas canvas){
   int saved=canvas.save();
   canvas.clipOutPath(hole);
   super.dispatchDraw(canvas);
   canvas.restoreToCount(saved);
  }
 }
}
