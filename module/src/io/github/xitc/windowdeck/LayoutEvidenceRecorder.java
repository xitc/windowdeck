package io.github.xitc.windowdeck;

import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.widget.Button;

/** Passive diagnostic observer that logs settled card layout evidence after motion completes. */
final class LayoutEvidenceRecorder {
 interface Host {
  boolean closing();
  boolean stopped();
  boolean backgrounded();
  boolean layoutPosted();
  CanvasStage stage();
  Button addCard();
  Display display();
  int taskId();
  int effectiveMode();
  int requestedOrientation();
  int mainWindowPercent();
  boolean rotatePresentation(WorkbenchSlot s);
 }

 private static final String TAG="WindowDeck";
 private final Host host;
 private final WorkbenchSession session;
 private final InteractionArbiter arbiter;
 private int generation;

 LayoutEvidenceRecorder(Host host,WorkbenchSession session,InteractionArbiter arbiter){
  this.host=host;this.session=session;this.arbiter=arbiter;
 }

 void schedule(String reason){
  final int token=++generation;
  final long deadline=SystemClock.uptimeMillis()+1500;
  Runnable check=new Runnable(){public void run(){
   if(token!=generation||host.closing()||host.stopped()||host.backgrounded()||host.stage()==null)return;
   boolean ready=!arbiter.anyActive(InteractionArbiter.Kind.TASK_ROTATION.bit()|InteractionArbiter.Kind.ARRIVAL.bit()
     |InteractionArbiter.Kind.HANDOFF_PRESENTATION.bit()|InteractionArbiter.Kind.LAYOUT_ANIMATION.bit()
     |InteractionArbiter.Kind.ADD_ANIMATION.bit())&&!host.layoutPosted()&&!host.stage().isLayoutRequested();
   for(WorkbenchSlot s:session.slots)ready&=s.card!=null&&s.surface!=null&&!s.card.isLayoutRequested()&&!s.surface.isLayoutRequested()&&s.taskId>=0;
   if(!ready){
    if(SystemClock.uptimeMillis()<deadline)host.stage().postOnAnimation(this);
    else{
     StringBuilder detail=new StringBuilder().append("host_layout=").append(host.stage().isLayoutRequested())
       .append(" posted=").append(host.layoutPosted())
       .append(" arrival=").append(arbiter.isActive(InteractionArbiter.Kind.ARRIVAL))
       .append(" handoff=").append(arbiter.isActive(InteractionArbiter.Kind.HANDOFF_PRESENTATION))
       .append(" rotation=").append(arbiter.isActive(InteractionArbiter.Kind.TASK_ROTATION))
       .append(" animation=").append(arbiter.isActive(InteractionArbiter.Kind.LAYOUT_ANIMATION))
       .append(" add=").append(arbiter.isActive(InteractionArbiter.Kind.ADD_ANIMATION));
     for(WorkbenchSlot s:session.slots)detail.append(" slot=").append(s.id).append(" task=").append(s.taskId)
       .append(" card_layout=").append(s.card!=null&&s.card.isLayoutRequested())
       .append(" surface_layout=").append(s.surface!=null&&s.surface.isLayoutRequested());
     Log.w(TAG,"layout_evidence_timeout "+detail);
    }
    return;
   }
   try{
    org.json.JSONObject data=new org.json.JSONObject();int[] loc=new int[2];host.stage().getLocationOnScreen(loc);
    data.put("container",host.taskId()).put("reason",reason).put("width",host.stage().getWidth()).put("height",host.stage().getHeight())
     .put("x",loc[0]).put("y",loc[1]).put("mode",host.effectiveMode()).put("primary",session.primary).put("count",session.slots.size())
     .put("rotation",host.display().getRotation()).put("requested_orientation",host.requestedOrientation()).put("main_window_percent",host.mainWindowPercent());
    org.json.JSONArray cards=new org.json.JSONArray();
    for(WorkbenchSlot s:session.slots){
     org.json.JSONObject card=new org.json.JSONObject();
     card.put("slot",s.id).put("task",s.taskId).put("pkg",s.component.getPackageName())
      .put("axis",s.orientationAxis).put("task_rotation",s.taskOrientation.rotation()).put("previous_task_rotation",s.taskOrientation.previousRotation())
      .put("requested_visible_types",s.lastRequestedVisibleTypes).put("direction_eligibility",s.taskOrientation.eligibility()).put("effective_direction_rotation",s.taskOrientation.effectiveRotation())
      .put("rotation_class",s.taskOrientation.rotationClass()).put("rotation_unavailable",s.taskOrientation.unavailable()==null?"":s.taskOrientation.unavailable())
      .put("top_activity",s.taskOrientation.topActivity()).put("orig_activity",s.taskOrientation.origActivity()).put("real_activity",s.taskOrientation.realActivity()).put("top_activity_info",s.taskOrientation.topActivityInfo())
      .put("requested_task_orientation",s.taskOrientation.requested()).put("orientation_source",s.taskOrientation.source()).put("orientation_bounds",new org.json.JSONArray(s.taskOrientation.bounds()))
      .put("render",new org.json.JSONArray(new int[]{s.renderBounds.width(),s.renderBounds.height()}))
      .put("box",new org.json.JSONArray(new int[]{s.card.getLeft(),s.card.getTop(),s.card.getWidth(),s.card.getHeight()}))
      .put("rotate",host.rotatePresentation(s)).put("perspective",s.perspectiveApplied);
     cards.put(card);
    }
    data.put("cards",cards);
    if(host.addCard().getVisibility()==View.VISIBLE)data.put("add",new org.json.JSONArray(new int[]{host.addCard().getLeft(),host.addCard().getTop(),host.addCard().getWidth(),host.addCard().getHeight()}));
    Log.i(TAG,"layout_evidence "+data);
   }catch(Throwable e){
    Log.w(TAG,"layout_evidence_failed",e);
   }
  }};
  host.stage().postOnAnimation(check);
 }
}
