package io.github.xitc.windowdeck;

/** Coordinates landscape host-frame commit with the Shell remote rotation cut before handoff. */
final class RotationCutGate {
 enum Action { NONE, WAIT_CUT, COMPLETE }

 private boolean armed;
 private boolean armKnown;
 private boolean targetCommitted;
 private boolean cutResolved;
 private String cutEvent;
 private boolean closed;
 private String completionReason;

 void onArmResult(boolean cutArmed){
  if(closed||armKnown)return;
  armKnown=true;
  armed=cutArmed;
  if(!cutArmed){cutResolved=true;cutEvent="unavailable";}
 }

 boolean targetCommitted(){return targetCommitted;}
 boolean waitingForCut(){return !closed&&armed&&targetCommitted&&!cutResolved;}
 String completionReason(){return completionReason;}

 Action onTargetCommitted(){
  if(closed||targetCommitted)return Action.NONE;
  targetCommitted=true;
  if(!armed){
   closed=true;
   completionReason="frame_committed";
   return Action.COMPLETE;
  }
  if(cutResolved){
   closed=true;
   completionReason="frame_committed_cut_"+cutEvent;
   return Action.COMPLETE;
  }
  return Action.WAIT_CUT;
 }

 Action onCutEvent(String event){
  if(closed||cutResolved||(armKnown&&!armed))return Action.NONE;
  cutResolved=true;
  cutEvent=(event==null||event.isEmpty())?"unknown":event;
  if(!targetCommitted)return Action.NONE;
  closed=true;
  completionReason="frame_committed_cut_"+cutEvent;
  return Action.COMPLETE;
 }

 Action onCutTimeout(){
  if(closed||!armed||cutResolved||!targetCommitted)return Action.NONE;
  cutResolved=true;
  cutEvent="timeout";
  closed=true;
  completionReason="frame_committed_cut_timeout";
  return Action.COMPLETE;
 }

 void cancel(){closed=true;}
}
