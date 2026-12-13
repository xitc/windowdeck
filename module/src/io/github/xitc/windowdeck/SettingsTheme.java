package io.github.xitc.windowdeck;

import android.app.Activity;
import android.content.Context;
import android.view.Window;
import android.view.WindowInsetsController;

/** C17 colors for settings flows that still show native Android dialogs. */
final class SettingsTheme {
 static boolean night(Context c){return (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;}
 static int background(Context c){return night(c)?0xff000000:0xfff0f1f2;}
 static int cardColor(Context c){return night(c)?0xff1a1a1a:0xffffffff;}
 static int text(Context c){return night(c)?0xe6ffffff:0xe6000000;}
 static int secondary(Context c){return night(c)?0x8affffff:0x8a000000;}
 private SettingsTheme(){}
 /** 页面与系统栏同色，浅色页面使用深色系统栏图标。 */
 static void systemBars(Activity a){
  Window w=a.getWindow();
  w.setStatusBarColor(background(a));w.setNavigationBarColor(background(a));
  w.getDecorView().setForceDarkAllowed(false);
  WindowInsetsController bars=w.getInsetsController();
  int light=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
  if(bars!=null)bars.setSystemBarsAppearance(night(a)?0:light,light);
 }
}
