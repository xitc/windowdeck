package io.github.xitc.windowdeck;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/** Opens the local menu panel from its trigger while the modal window stays in place. */
final class MenuEntrance {
    static void prepare(View panel, float pivotX, boolean aboveAnchor) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        panel.setScaleX(0.72f);
        panel.setScaleY(0.72f);
        panel.setAlpha(0f);
        panel.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                    int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (right <= left || bottom <= top) return;
                view.removeOnLayoutChangeListener(this);
                view.setPivotX(Math.max(0f, Math.min(right - left, pivotX)));
                view.setPivotY(aboveAnchor ? bottom - top : 0f);
                view.animate().scaleX(1f).scaleY(1f).setDuration(370)
                        .setInterpolator(new OvershootInterpolator(2f)).start();
                ObjectAnimator fade = ObjectAnimator.ofFloat(view, View.ALPHA, 1f);
                fade.setDuration(100);
                fade.start();
                view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View attached) {}

                    @Override public void onViewDetachedFromWindow(View detached) {
                        detached.removeOnAttachStateChangeListener(this);
                        detached.animate().cancel();
                        fade.cancel();
                    }
                });
            }
        });
    }

    private MenuEntrance() {}
}
