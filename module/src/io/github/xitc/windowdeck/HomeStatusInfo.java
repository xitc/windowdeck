package io.github.xitc.windowdeck;

/** Pure formatting and LSPosed activation classification for the app Home screen. */
final class HomeStatusInfo {
 enum LspState { CHECKING, ACTIVE, NEEDS_RESTART, PARTIAL, INACTIVE }
 enum CanvasProcess { UNKNOWN, RUNNING, STOPPED }

 static final class LspSummary {
  final LspState state;
  final String launcherVersion;
  final String canvasVersion;
  final boolean launcherUpToDate;
  final boolean canvasUpToDate;
  final CanvasProcess canvasProcess;

  LspSummary(LspState state,String launcherVersion,String canvasVersion,
    boolean launcherUpToDate,boolean canvasUpToDate,CanvasProcess canvasProcess){
   this.state=state;
   this.launcherVersion=launcherVersion;
   this.canvasVersion=canvasVersion;
   this.launcherUpToDate=launcherUpToDate;
   this.canvasUpToDate=canvasUpToDate;
   this.canvasProcess=canvasProcess==null?CanvasProcess.UNKNOWN:canvasProcess;
  }

  /** True when pscanvas is not currently running so silence does not mean unhooked. */
  boolean canvasOnDemand(){
   return canvasVersion.isEmpty()&&canvasProcess!=CanvasProcess.RUNNING&&!launcherVersion.isEmpty();
  }
 }

 private HomeStatusInfo(){}

 /** Formats the current module build string matching HandoffDiagnostics' probe format. */
 static String buildVersion(String versionName,int versionCode){
  String clean=clean(versionName).replaceFirst("-.*$","");
  if(clean.isEmpty())return String.valueOf(versionCode);
  return clean+" ("+versionCode+")";
 }

 /** Convenience overload when pscanvas process state is unknown. */
 static LspSummary evaluateLsp(String expectedVersion,String launcherRaw,String canvasRaw,boolean checking){
  return evaluateLsp(expectedVersion,launcherRaw,canvasRaw,CanvasProcess.UNKNOWN,checking);
 }

 /**
  * Classifies live probe responses from resident system Launcher and on-demand pscanvas hosts.
  *
  * <p>On ColorOS 17, {@code com.oplus.pscanvas} is started on demand when a workbench or split
  * session opens; when it is stopped, it cannot answer runtime broadcasts and will load the
  * latest installed APK on next launch. Only when {@code com.oplus.pscanvas} is confirmed running
  * without answering the probe is it reported as missing hook injection.
  */
 static LspSummary evaluateLsp(String expectedVersion,String launcherRaw,String canvasRaw,
   CanvasProcess canvasProcess,boolean checking){
  String expected=clean(expectedVersion);
  String launcher=extractVersion(launcherRaw);
  String canvas=extractVersion(canvasRaw);
  CanvasProcess proc=canvasProcess==null?CanvasProcess.UNKNOWN:canvasProcess;
  if(!canvas.isEmpty())proc=CanvasProcess.RUNNING;

  boolean hasLauncher=!launcher.isEmpty();
  boolean hasCanvas=!canvas.isEmpty();
  boolean launcherMatch=hasLauncher&&!expected.isEmpty()&&launcher.equals(expected);
  boolean canvasMatch=hasCanvas&&!expected.isEmpty()&&canvas.equals(expected);

  if(checking&&!hasLauncher&&!hasCanvas){
   return new LspSummary(LspState.CHECKING,"","",false,false,proc);
  }
  if(hasLauncher&&hasCanvas){
   LspState state=(launcherMatch&&canvasMatch)?LspState.ACTIVE:LspState.NEEDS_RESTART;
   return new LspSummary(state,launcher,canvas,launcherMatch,canvasMatch,proc);
  }
  if(hasLauncher){
   if(proc==CanvasProcess.RUNNING){
    return new LspSummary(LspState.PARTIAL,launcher,"",launcherMatch,false,proc);
   }
   LspState state=launcherMatch?LspState.ACTIVE:LspState.NEEDS_RESTART;
   return new LspSummary(state,launcher,"",launcherMatch,false,proc);
  }
  if(hasCanvas){
   return new LspSummary(LspState.PARTIAL,"",canvas,false,canvasMatch,proc);
  }
  return new LspSummary(LspState.INACTIVE,"","",false,false,proc);
 }

 /** Formats device model, preferring marketing name + model code when distinct. */
 static String formatModel(String marketName,String model,String manufacturer){
  String market=clean(marketName);
  String code=clean(model);
  String brand=clean(manufacturer);
  if(!market.isEmpty()){
   if(!code.isEmpty()&&!market.equalsIgnoreCase(code)&&!market.contains(code)){
    return market+" ("+code+")";
   }
   return market;
  }
  if(!code.isEmpty()){
   if(!brand.isEmpty()&&!code.toLowerCase().startsWith(brand.toLowerCase())){
    return brand+" "+code;
   }
   return code;
  }
  return brand.isEmpty()?"未知型号":brand;
 }

 /** Formats ColorOS / Android system version cleanly. */
 static String formatSystemVersion(String oplusDisplay,String oplusRom,String androidRelease){
  String rom=clean(oplusDisplay);
  if(rom.isEmpty())rom=clean(oplusRom);
  if(rom.startsWith("V")||rom.startsWith("v"))rom=rom.substring(1).trim();
  String androidVer=clean(androidRelease);
  if(!rom.isEmpty()){
   String colorOs=rom.toLowerCase().startsWith("coloros")?rom:("ColorOS "+rom);
   return androidVer.isEmpty()?colorOs:(colorOs+" · Android "+androidVer);
  }
  return androidVer.isEmpty()?"未知系统":("Android "+androidVer);
 }

 /** Optional OTA build detail line (returns empty if unavailable). */
 static String formatSystemBuild(String otaVersion,String buildDisplay){
  String ota=clean(otaVersion);
  if(!ota.isEmpty())return ota;
  return clean(buildDisplay);
 }

 /** Formats system launcher package version name and version code. */
 static String formatLauncherVersion(String versionName,long versionCode){
  String name=clean(versionName);
  if(name.isEmpty())return versionCode>0?String.valueOf(versionCode):"未检测到";
  if(versionCode>0&&!name.contains(String.valueOf(versionCode))){
   return name+" ("+versionCode+")";
  }
  return name;
 }

 static String extractVersion(String probeEntry){
  String text=clean(probeEntry);
  if(text.isEmpty())return "";
  int sep=text.indexOf(" · ");
  return sep>0?text.substring(0,sep).trim():text;
 }

 private static String clean(String value){
  if(value==null)return "";
  return value.replace('\n',' ').replace('\r',' ').trim();
 }
}
