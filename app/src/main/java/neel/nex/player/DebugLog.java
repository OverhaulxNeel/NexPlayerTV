package neel.nex.player;
import android.content.Context;
import java.io.File;import java.io.FileWriter;
/** Seeds cache/vlc.log when verbose is on so Save never claims
 *  "enable verbose" while it already is (phone bug pattern). */
final class DebugLog {
 private DebugLog(){}
 static File file(Context c){return new File(c.getCacheDir(),"vlc.log");}
 static void seed(Context c){
  try{ if(!new Prefs(c).verboseLogs())return; File f=file(c);
   if(!f.exists()||f.length()==0){try(FileWriter w=new FileWriter(f,true)){
    w.write("NexPlayer verbose log enabled\n");}} }catch(Exception ignored){}
 }
 static java.util.ArrayList<String> options(Context c){
  java.util.ArrayList<String> o=new java.util.ArrayList<>();
  if(new Prefs(c).verboseLogs()){seed(c);
   o.add("--verbose=-1");o.add("--file-logging");o.add("--logmode=text");
   o.add("--log-verbose=3");o.add("--logfile="+file(c).getAbsolutePath());}
  return o;
 }
}
