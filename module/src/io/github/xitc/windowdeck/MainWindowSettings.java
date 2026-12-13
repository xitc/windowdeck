package io.github.xitc.windowdeck;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/** Module-owned preference, also read by the embedded host and the launcher planner. */
final class MainWindowSettings {
 static final String PREF_FILE="MainActivity",PREF="main_window_percent";
 static final String WRITE="set_main_window_percent";
 static int local(Context context){
  return CardLayout.mainPercent(context.getSharedPreferences(PREF_FILE,0).getInt(PREF,CardLayout.MAIN_DEFAULT_PERCENT));
 }
 static Bundle readLayout(Context context){
  try{
   Bundle answer=context.getContentResolver().call(Uri.parse(BuildIdentity.STATE_URI),PREF,null,null);
   if(answer!=null)return answer;
  }catch(Exception e){Log.w("WindowDeck","main_window_size_unavailable",e);}
  return Bundle.EMPTY;
 }
 static int read(Context context,int fallback){
  Bundle answer=readLayout(context);
  return answer.containsKey(PREF)?CardLayout.mainPercent(answer.getInt(PREF)):fallback;
 }
 static boolean write(Context context,int percent){
  int value=CardLayout.mainPercent(percent);Bundle request=new Bundle();request.putInt(PREF,value);
  try{
   Bundle answer=context.getContentResolver().call(Uri.parse(BuildIdentity.STATE_URI),WRITE,null,request);
   return answer!=null&&answer.containsKey(PREF)&&answer.getInt(PREF)==value;
  }catch(Exception e){Log.w("WindowDeck","main_window_size_save_failed",e);return false;}
 }
 static void saveLocal(Context context,int percent){
  context.getSharedPreferences(PREF_FILE,0).edit().putInt(PREF,CardLayout.mainPercent(percent)).apply();
 }
 private MainWindowSettings(){}
}
