package io.github.xitc.windowdeck;

import java.util.ArrayList;

/** Live card list, primary index, and monotonic activity order for stock successor selection. */
final class WorkbenchSession {
 final ArrayList<WorkbenchSlot> slots=new ArrayList<>();
 int creationSourceTask=-1;
 int primary;
 int nextId;
 long nextActive;
 int previousLayout=PaneLayout.LEFT_RIGHT;
 int layoutMode=PaneLayout.LEFT_RIGHT;
 int mainWindowPercent=CardLayout.MAIN_DEFAULT_PERCENT;
 boolean promoteInputUnlocked;
 LayoutSwitchVisuals layoutSwitchVisuals;
 final ResizeStats resizeStats=new ResizeStats();
 boolean hangActive,hangReplacing,hangEmbedBeforeLaunch;
 long hangStarted;

 void setHangState(boolean active,boolean replacing,long started,boolean embedBeforeLaunch){
  hangActive=active;
  hangReplacing=active&&replacing;
  hangStarted=started;
  hangEmbedBeforeLaunch=active&&embedBeforeLaunch;
 }

 void seedActiveOrder(long[] saved){
  int n=slots.size();
  if(n==0)return;
  long[] orders=new long[n];
  long updatedNext=CloseMotion.seedActiveOrders(orders,primary,saved);
  applyOrders(orders,updatedNext);
 }

 void touchActive(WorkbenchSlot s){
  if(s!=null)s.activeOrder=++nextActive;
 }

 void onPromote(WorkbenchSlot oldMain,WorkbenchSlot newMain){
  long[] orders=activeOrdersArray();
  long updatedNext=CloseMotion.recordPromote(orders,slots.indexOf(oldMain),slots.indexOf(newMain),nextActive);
  applyOrders(orders,updatedNext);
 }

 void onAdd(WorkbenchSlot previousMain,WorkbenchSlot fresh,boolean freshIsPrimary){
  long[] orders=activeOrdersArray();
  long updatedNext=CloseMotion.recordAdd(orders,slots.indexOf(previousMain),slots.indexOf(fresh),freshIsPrimary,nextActive);
  applyOrders(orders,updatedNext);
 }

 void onReplace(WorkbenchSlot fresh){
  long[] orders=activeOrdersArray();
  long updatedNext=CloseMotion.recordSideTouch(orders,slots.indexOf(fresh),primary,nextActive);
  applyOrders(orders,updatedNext);
 }

 void onSideSort(WorkbenchSlot sorted){
  long[] orders=activeOrdersArray();
  long updatedNext=CloseMotion.recordSideTouch(orders,slots.indexOf(sorted),primary,nextActive);
  applyOrders(orders,updatedNext);
 }

 private void applyOrders(long[] orders,long updatedNext){
  for(int i=0;i<slots.size()&&i<orders.length;i++)slots.get(i).activeOrder=orders[i];
  nextActive=updatedNext;
 }

 int selectMainSuccessorIndex(int removedIndex){
  int n=slots.size();
  boolean[] pinned=new boolean[n];
  long[] orders=new long[n];
  for(int i=0;i<n;i++){
   WorkbenchSlot s=slots.get(i);
   pinned[i]=s.pinned;
   orders[i]=s.activeOrder;
  }
  return CloseMotion.pickMainSuccessor(pinned,orders,removedIndex);
 }

 WorkbenchSlot selectMainSuccessorSlot(int removedIndex){
  int idx=selectMainSuccessorIndex(removedIndex);
  return idx>=0&&idx<slots.size()?slots.get(idx):null;
 }

 long[] activeOrdersArray(){
  long[] out=new long[slots.size()];
  for(int i=0;i<out.length;i++)out[i]=slots.get(i).activeOrder;
  return out;
 }
}
