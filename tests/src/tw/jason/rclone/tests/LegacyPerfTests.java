package tw.jason.rclone.tests;
import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.*;
import tw.jason.rclone.Rclone;
import tw.jason.rclone.TransferService;
                                                                      
public final class LegacyPerfTests extends Instrumentation {
 private final StringBuilder out=new StringBuilder();private Context c;private int passes;
 @Override public void onCreate(Bundle args){super.onCreate(args);start();}
 private void check(boolean ok,String label){if(!ok)throw new AssertionError(label);passes++;out.append("PASS: ").append(label).append('\n');}
 private static byte[] read(File f)throws Exception{return java.nio.file.Files.readAllBytes(f.toPath());}
 private static void write(File f,byte[] b)throws Exception{try(FileOutputStream s=new FileOutputStream(f)){s.write(b);}}
 private JSONObject row(String id){JSONArray h=TransferService.history(c);for(int i=0;i<h.length();i++)if(h.optJSONObject(i).optString("id").equals(id))return h.optJSONObject(i);return null;}
 @Override public void onStart(){c=getTargetContext();int code=Activity.RESULT_OK;File config=null,history=null;byte[] cb=null,hb=null;android.content.SharedPreferences prefs=null;java.util.Map<String,Object> before=new java.util.HashMap<>();
  try {
   prefs=c.getSharedPreferences("settings",Context.MODE_PRIVATE);
   for(String key:new String[]{"compare","transfers","checkers","bwlimitMB","slowNetwork"})if(prefs.contains(key))before.put(key,prefs.getAll().get(key));
   check(prefs.edit().putInt("compare",0).putInt("transfers",4).putInt("checkers",8).putInt("bwlimitMB",0).putBoolean("slowNetwork",false).commit(),"fixed performance settings saved");
   out.append("PERF SETTINGS: compare=0 transfers=4 checkers=8 bandwidthMB=0 slowNetwork=false\n");
   config=Rclone.config(c);cb=read(config);history=new File(c.getFilesDir(),"transfer-history.json");hb=history.isFile()?read(history):null;
   String current=new String(cb,StandardCharsets.UTF_8);if(!current.contains("[example-nas]"))write(config,(current+"\n"+new String(read(new File("/sdcard/Download/nas-test.conf")),StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
   File base=new File(c.getFilesDir(),"codex-perf087");JSONObject spec=new JSONObject(new String(read(new File(base,"fixture.json")),StandardCharsets.UTF_8));
   String nas=spec.getString("nas");check(nas.startsWith("example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/"),"NAS destination remains inside authorised test area");
   for(String kind:new String[]{"nas","card"})for(int n=0;n<3;n++){
    String src=kind.equals("card")?nas:new File(base,"source").toString(),dst=kind.equals("card")?spec.getString("card"):nas;
    long start=SystemClock.elapsedRealtime();String id=TransferService.enqueue(c,src,dst,true,false,true,TransferService.MIRROR);long end=start+600000;
    while(TransferService.busy()&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(50);check(!TransferService.busy(),"legacy queue completes");
    JSONObject row=row(id),q=row.getJSONObject("result");long elapsed=SystemClock.elapsedRealtime()-start;
    long changes=0;for(String key:new String[]{"added","replaced","moved","deleted","removedDirs","timeOnly","converted"})changes+=q.optLong(key);
    check(row.getString("state").startsWith("完成") && changes==0 && q.optLong("fileErrors")==0 && q.optLong("same")==30000,"legacy second pass changes nothing");
    out.append("PERF SAMPLE: ").append(new JSONObject().put("version",c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName).put("mode","legacyPerf").put("destination",kind).put("direction",kind.equals("card")?"nas-to-card":"private-to-nas").put("sample",n).put("files",30000).put("elapsedMs",elapsed).put("usedCompare",row.optInt("compare")).put("usedTransfers",row.optInt("transfers")).put("usedCheckers",row.optInt("checkers")).put("result",q)).append('\n');
   }
   out.append("TOTAL PASS: ").append(passes).append(" assertions\n");
  }catch(Throwable ex){code=Activity.RESULT_CANCELED;out.append("FAIL: ").append(ex.getClass().getSimpleName()).append(": ").append(ex.getMessage()).append('\n');}
  finally {if(prefs!=null){android.content.SharedPreferences.Editor ed=prefs.edit();for(String key:new String[]{"compare","transfers","checkers","bwlimitMB","slowNetwork"}){Object v=before.get(key);if(v==null)ed.remove(key);else if(v instanceof Boolean)ed.putBoolean(key,(Boolean)v);else ed.putInt(key,(Integer)v);}ed.commit();}TransferService.cancel();for(int i=0;i<100&&TransferService.busy();i++)SystemClock.sleep(50);try{if(cb!=null)write(config,cb);if(history!=null){if(hb==null)history.delete();else write(history,hb);}}catch(Exception ex){out.append("RESTORE FAILURE\n");code=Activity.RESULT_CANCELED;}}
  Bundle result=new Bundle();result.putString("stream","\n"+out);finish(code,result);
 }
}
