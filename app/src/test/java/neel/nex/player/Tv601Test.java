package neel.nex.player;
import static org.junit.Assert.*;
import org.junit.Test;import java.io.File;import java.nio.charset.StandardCharsets;import java.nio.file.Files;
public class Tv601Test{
 private static String read(String r)throws Exception{for(String c:new String[]{r,"app/"+r}){File f=new File(c);if(f.isFile())return new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8);}fail(r);return "";}
 @Test public void aboutOnePage()throws Exception{String s=read("src/tv/res/layout/activity_about.xml");assertEquals(1,s.split("<ScrollView").length-1);assertTrue(s.contains("layout_weight=\"4\""));}
 @Test public void selectorRadius()throws Exception{assertTrue(read("src/main/res/drawable/tv_action_row_bg.xml").contains("24dp"));assertTrue(read("src/tv/res/drawable/card_bg.xml").contains("13.5dp"));}
 @Test public void debugLog()throws Exception{assertTrue(read("src/main/java/neel/nex/player/Prefs.java").contains("KEY_VERBOSE, v).commit()"));assertTrue(read("src/main/java/neel/nex/player/PlayerEngineChunk.java").contains("DebugLog.options"));}
 @Test public void motion()throws Exception{String t=read("src/main/java/neel/nex/player/ThemedActivity.java");assertFalse(t.contains("overridePendingTransition"));assertFalse(read("src/main/res/values/themes.xml").contains("NexWindowAnim"));assertFalse(read("src/main/java/neel/nex/player/BrowserLoadChunk.java").contains("listView.animate()"));}
}
