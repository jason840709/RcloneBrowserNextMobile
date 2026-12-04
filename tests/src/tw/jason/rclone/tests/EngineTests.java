package tw.jason.rclone.tests;
import android.app.*;
import android.content.*;
import android.os.*;
import tw.jason.rclone.FileOps;
import tw.jason.rclone.NamePolicy;
import tw.jason.rclone.Rclone;
import tw.jason.rclone.Settings;
import tw.jason.rclone.SyncCompare;
import tw.jason.rclone.TransferReport;
import tw.jason.rclone.TransferService;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.net.*;

public final class EngineTests extends Instrumentation {
 private final StringBuilder report=new StringBuilder();
 private int passes;
 private String directoryRegression;
 private Context c;
 private File root, config, history;
 private byte[] configBefore, historyBefore;
 private java.lang.Process server;
 private android.content.SharedPreferences prefs;
 private boolean hadCompare;
 private int compareBefore;
 private static final String REMOTE="codex_engine_test_19842";
 @Override public void onCreate(Bundle args) { super.onCreate(args); directoryRegression=args==null?null:args.getString("directoryRegression"); start(); }
 @Override public void onStart() {
  c=getTargetContext();
  Bundle result=new Bundle(); int code=Activity.RESULT_OK;
  try {
   root=new File(c.getFilesDir(),"engine-tests-"+System.currentTimeMillis()); require(root.mkdirs(),"create fixture root");
   config=Rclone.config(c); configBefore=read(config);
   history=new File(c.getFilesDir(),"transfer-history.json"); historyBefore=history.exists()?read(history):null;
   prefs=c.getSharedPreferences("settings",Context.MODE_PRIVATE);hadCompare=prefs.contains("compare");compareBefore=prefs.getInt("compare",0);
   if(directoryRegression!=null) {
    if(directoryRegression.equals("fastNames")) testFastNames(); else if(directoryRegression.startsWith("perf")) testPerformance(directoryRegression); else if(directoryRegression.equals("nasNoScanSafety")) testNasNoScanSafety(); else if(directoryRegression.equals("nasMac")) testNasMac(); else if(directoryRegression.equals("nasAliases")) testNasAliases(); else if(directoryRegression.equals("nasCaseProbe")) testNasCaseProbe(); else if(directoryRegression.equals("nasBoundaries")) testNasBoundaries(); else if(directoryRegression.equals("nameSafety")) testNameSafety(); else if(directoryRegression.equals("nasUpgrade")) testNasUpgrade(); else if(directoryRegression.equals("nested")) testNestedDirectoryCleanup(); else if(directoryRegression.equals("remote")) testRemoteDirectoryCleanup(); else if(directoryRegression.equals("upgradeSeed")) testUpgradeDirectoryCleanup(true); else if(directoryRegression.equals("upgrade")) testUpgradeDirectoryCleanup(false); else testDirectoryCountCleanup();
   } else {
    testVersion();testLocal();testOverlap();testNetwork();testBackgroundAndQueue();testCompare();
    testReportParsing();testJobReport();testCompareMethods();testTimeCheck();testDeletionSafety();testMemoryCard();testFilenameConsistency();testNameSafety();testFastFolderListing();
    testDirectoryCountCleanup();testNestedDirectoryCleanup();testRemoteDirectoryCleanup();
   }
   report.append("TOTAL PASS: ").append(passes).append(" assertions\n");
  } catch(Throwable failure) {
   code=Activity.RESULT_CANCELED;
   report.append("FAIL: ").append(failure.getClass().getSimpleName()).append(": ").append(failure.getMessage()).append('\n');
  } finally {
   TransferService.cancel();
   for(int i=0;i<100 && TransferService.busy();i++) SystemClock.sleep(50);
   NamePolicy.setPhoneStorageCapsForTests(null,null);
   Settings.setWideCharsRefusedForTests(null);
   if(server!=null) {server.destroyForcibly();try{server.waitFor();}catch(Exception ignored){}}
   if(prefs!=null){if(hadCompare)prefs.edit().putInt("compare",compareBefore).commit();else prefs.edit().remove("compare").commit();}
   try {if(config!=null&&configBefore!=null)write(config,configBefore);if(history!=null){if(historyBefore!=null)write(history,historyBefore);else history.delete();}}catch(Exception e){report.append("RESTORE FAILURE\n");code=Activity.RESULT_CANCELED;}
   if(root!=null) remove(root);
  }
  result.putString("stream","\n"+report.toString());
  finish(code,result);
 }
 private void testVersion() throws Exception {
  Rclone.Result r=run("version");report.append("VERSION RESULT: code=").append(r.code).append(" out=").append(r.out).append(" err=").append(r.err).append("\n");require(r.code==0 && r.out.startsWith("rclone "),"bundled engine runs");
  for(String command:new String[]{"copy","sync","move"}) require(run(command,"--help").out.contains("--create-empty-src-dirs"),command+" supports empty-directory preservation");
  report.append("ENGINE: ").append(r.out.replace('\n',' ')).append('\n');
 }
 private void testLocal() throws Exception {
  File source=file("source/source.txt",8193,17), dest=new File(root,"dest/copied.txt");
  require(run("copyto","--",source.toString(),dest.toString()).code==0,"real local copy exit");
  require(equal(source,dest),"local copy SHA-256 equality");
  byte[] before=read(dest);write(source,"different source".getBytes(StandardCharsets.UTF_8));
  require(run("copyto","--ignore-existing","--",source.toString(),dest.toString()).code==0,"ignore-existing copy exit");
  require(Arrays.equals(read(dest),before),"ignore-existing preserves destination bytes");
  require(run("moveto","--ignore-existing","--",source.toString(),dest.toString()).code==0,"ignore-existing move exit");
  require(source.exists() && Arrays.equals(read(dest),before),"ignore-existing move preserves source and destination");
  File nested=file("tree/child/with space 中文.txt",16385,23), copied=new File(root,"recursive/child/with space 中文.txt");
  require(run("copy","--",new File(root,"tree").toString(),new File(root,"recursive").toString()).code==0 && equal(nested,copied),"recursive folder copy and Unicode names");
  require(run("copyto","--",new File(root,"missing").toString(),new File(root,"missing-dest").toString()).code!=0,"missing source returns failure");
 }
 private void testOverlap() {
  require(Rclone.validateTransfer("/a","/a")!=null,"same path rejected");
  require(Rclone.validateTransfer("/a","/a/b")!=null,"local nested destination rejected");
  require(Rclone.validateTransfer("nas:a","nas:a/b")!=null,"remote nested destination rejected");
  require(Rclone.validateTransfer("nas:a","nas:a/b/..")!=null,"normalized remote overlap rejected");
  require(Rclone.validateTransfer("nas:a","/a")==null,"remote-to-local permitted");
 }
 private void testNetwork() throws Exception {
  File served=new File(root,"served");require(served.mkdirs(),"WebDAV fixture root");
  File small=file("served/network.bin",32769,91);file("served/slow.bin",16*1024*1024,37);
  server=Rclone.start(c,Arrays.asList("serve","webdav","--addr","127.0.0.1:19842","--bwlimit","128k","--",served.toString()));
  final java.lang.Process srv=server;
  new Thread(()->{try(InputStream in=srv.getInputStream()){byte[] b=new byte[4096];while(in.read(b)>=0){}}catch(Exception ignored){}},"test-server-output").start();
  boolean ready=false;
  for(int i=0;i<100;i++) {try(Socket socket=new Socket()){socket.connect(new InetSocketAddress("127.0.0.1",19842),200);ready=true;break;}catch(IOException e){SystemClock.sleep(100);}}
  require(ready,"real WebDAV server listening on device loopback");
  require(run("config","create",REMOTE,"webdav","url","http://127.0.0.1:19842","vendor","other","--non-interactive").code==0,"WebDAV remote configured");
  File downloaded=new File(root,"network/downloaded.bin");
  require(run("copyto","--",REMOTE+":network.bin",downloaded.toString()).code==0,"WebDAV-to-phone copy exit");
  require(equal(small,downloaded),"WebDAV-to-phone SHA-256 equality");
  File upload=file("network/upload.bin",12003,52);
  require(run("copyto","--",upload.toString(),REMOTE+":uploaded.bin").code==0 && equal(upload,new File(served,"uploaded.bin")),"phone-to-WebDAV byte integrity");
 }
                                                                                                                                    
 private void testBackgroundAndQueue() throws Exception {
  boolean had=prefs.contains("bwlimitMB");int before=prefs.getInt("bwlimitMB",0);
  if(!prefs.edit().putInt("bwlimitMB",1).commit())throw new IOException("test bandwidth preference");
  try {testService();testQueueControl();}
  finally {if(had)prefs.edit().putInt("bwlimitMB",before).commit();else prefs.edit().remove("bwlimitMB").commit();}
 }
 private void testService() throws Exception {
  Intent launch=c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);c.startActivity(launch);SystemClock.sleep(700);
  File src=file("service/foreground.txt",2048,62), dst=new File(root,"service/result.txt");
  TransferService.enqueue(c,src.toString(),dst.toString(),false,false,false);
  waitIdle(15000);
  require(dst.exists() && equal(src,dst),"foreground service performs real copy");
  require(TransferService.status().contains("完成"),"service reports completed transfer");
  byte[] originalDestination=read(dst);write(src,"changed after first transfer".getBytes(StandardCharsets.UTF_8));
  TransferService.enqueue(c,src.toString(),dst.toString(),false,true,false);waitIdle(15000);
  require(src.exists() && Arrays.equals(read(dst),originalDestination),"service move skip preserves both files");
  report.append("SKIP STATUS: ").append(TransferService.status()).append('\n');
  File syncSource=file("sync-source/new.txt",3100,42), extra=file("sync-destination/extra.txt",1400,19);
  File syncOut=new File(root,"sync-destination/new.txt");
  require(run("sync","--dry-run","--delete-after","--",new File(root,"sync-source").toString(),new File(root,"sync-destination").toString()).code==0,"sync preview exit");
  require(extra.exists() && !syncOut.exists(),"sync preview leaves destination unchanged");
  TransferService.enqueue(c,new File(root,"sync-source").toString(),new File(root,"sync-destination").toString(),true,false,true);waitIdle(15000);
  require(!extra.exists() && equal(syncSource,syncOut),"service sync copies source and deletes destination-only file");
  File emptySource=new File(root,"empty-source/child");require(emptySource.mkdirs(),"empty folder fixture");
  TransferService.enqueue(c,new File(root,"empty-source").toString(),new File(root,"empty-copy").toString(),true,false,false);waitIdle(15000);
  require(new File(root,"empty-copy/child").isDirectory(),"service copy preserves empty subfolders");
  TransferService.enqueue(c,new File(root,"empty-source").toString(),new File(root,"empty-sync").toString(),true,false,true);waitIdle(15000);
  require(new File(root,"empty-sync/child").isDirectory(),"service sync preserves empty subfolders");
  TransferService.enqueue(c,new File(root,"empty-source").toString(),new File(root,"empty-move").toString(),true,true,false);waitIdle(15000);
  require(new File(root,"empty-move/child").isDirectory() && !emptySource.exists(),"service move preserves empty subfolders and removes emptied source");
  File missing=new File(root,"service/missing-source"), missDest=new File(root,"service/missing-destination");
  TransferService.enqueue(c,missing.toString(),missDest.toString(),false,false,false);waitIdle(15000);
  require(TransferService.status().contains("失敗"),"service exposes failure state");
  File slowDest=new File(root,"service/cancelled.bin");
  String backgroundId=TransferService.enqueue(c,REMOTE+":slow.bin",slowDest.toString(),false,false,false);
  SystemClock.sleep(1200);require(TransferService.busy(),"network transfer active before cancellation");
  c.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));SystemClock.sleep(1000);
  report.append("BACKGROUND TRANSFER: ").append(row(backgroundId)).append('\n');
  require(TransferService.busy(),"network transfer continues after app is backgrounded");
  TransferService.cancel();waitIdle(10000);
  require(TransferService.status().contains("取消"),"active service cancellation resolves");
  require(new File(root,"served/slow.bin").length()==16*1024*1024,"cancel leaves remote source intact");
  require(TransferService.history(c).length()>=3,"task history recorded");
 }
                                                                                                                   
 private void testQueueControl() throws Exception {
  File a=file("queue/a.bin",4096,31), b=file("queue/b.bin",4096,32);
  File aDest=new File(root,"queue-out/a.bin"), bDest=new File(root,"queue-out/b.bin"), slowDest=new File(root,"queue-out/slow.bin");
  String slow=TransferService.enqueue(c,REMOTE+":slow.bin",slowDest.toString(),false,false,false);
  String first=TransferService.enqueue(c,a.toString(),aDest.toString(),false,false,false);
  String second=TransferService.enqueue(c,b.toString(),bDest.toString(),false,false,false,TransferService.COPY);
  long queueDeadline=SystemClock.elapsedRealtime()+6000;
  org.json.JSONArray queue;
  do {
   queue=TransferService.queue();
   if(queue.length()==3 && queue.getJSONObject(0).getString("id").equals(slow) && queue.getJSONObject(0).getString("state").equals("進行中")) break;
   SystemClock.sleep(50);
  } while(SystemClock.elapsedRealtime()<queueDeadline);
  report.append("QUEUE SNAPSHOT: ").append(queue).append(" HISTORY: ").append(TransferService.history(c)).append('\n');
  require(queue.length()==3 && queue.getJSONObject(0).getString("id").equals(slow) && queue.getJSONObject(0).getString("state").equals("進行中"),"queue lists the running job first and the waiting ones after it");
  require(TransferService.cancel(first),"cancel one waiting job");
  require(TransferService.queue().length()==2 && TransferService.busy(),"other jobs stay after one waiting job is cancelled");
  require(TransferService.cancel(slow),"cancel the running job alone");
  waitIdle(15000);
  require(!aDest.exists(),"cancelled waiting job copies nothing");
  require(equal(b,bDest),"next waiting job runs after the running job is cancelled");
  require(new File(root,"served/slow.bin").length()==16*1024*1024,"single cancel leaves remote source intact");
  org.json.JSONObject rFirst=row(first), rSlow=row(slow), rSecond=row(second);
  require(rFirst!=null && rFirst.getString("state").equals("已取消") && rSlow!=null && rSlow.getString("state").equals("已取消") && rSecond!=null && rSecond.getString("state").startsWith("完成"),"records show each job's own result");
  require(rSecond.getString("src").equals(b.toString()) && rSecond.getString("dst").equals(bDest.toString()) && rSecond.getString("kind").equals("copy") && !rSecond.getBoolean("directory"),"records keep source, destination and kind");
  require(TransferService.removeRecord(c,first) && row(first)==null && row(second)!=null,"remove one finished record");
  require(TransferService.clearFinished(c)>=2 && TransferService.history(c).length()==0,"clear removes all finished records");
 }
    
                                                                                                                  
                                                                                                                 
                                                                                                        
    
 private void testCompare() throws Exception {
  File src=new File(root,"cmp-src"), dst=new File(root,"cmp-dst");
  for(int i=0;i<700;i++) file("cmp-src/d"+(i%7)+"/f"+i+".txt",16,i);
  for(int i=0;i<350;i++) file("cmp-dst/old/x"+i+".txt",8,i);
  file("cmp-dst/d0/f0.txt",16,0);
  String before=tree(dst);
  SyncCompare.Result fill=new SyncCompare().run(c,src.toString(),dst.toString(),false,null);
  report.append("COMPARE FILL: updates=").append(fill.totals.updates).append(" deletes=").append(fill.totals.deletes).append(" folders=").append(fill.totals.folders).append(" listed=").append(fill.totals.listed).append(" bytes=").append(fill.totals.bytes).append(" hidden=").append(fill.hidden()).append('\n');
  require(fill.problem==null && !fill.stopped,"fill comparison finishes without a problem");
  require(fill.totals.updates==699 && fill.totals.deletes==0,"fill comparison counts every missing file and deletes nothing");
  require(fill.totals.listed>=707 && fill.totals.bytes==699L*16,"fill comparison reports listed items and the size to copy");
  require(fill.totals.changes()-fill.hidden()==SyncCompare.KEEP,"fill comparison keeps only the first 300 changes for the list");
  SyncCompare.Result mirror=new SyncCompare().run(c,src.toString(),dst.toString(),true,null);
  report.append("COMPARE MIRROR: updates=").append(mirror.totals.updates).append(" deletes=").append(mirror.totals.deletes).append(" folders=").append(mirror.totals.folders).append(" timeOnly=").append(mirror.totals.timeOnly).append(" hidden=").append(mirror.totals.changes()-mirror.hidden()).append(" shown\n");
  require(mirror.problem==null && mirror.totals.deletes==351,"mirror comparison counts 350 extra files and their folder");
  require(mirror.totals.changes()-mirror.hidden()==2*SyncCompare.KEEP,"mirror comparison keeps 300 deletions and 300 other changes");
  require(tree(dst).equals(before),"comparisons leave the destination unchanged");
  require(run("config","create","codex_engine_test_dead","webdav","url","http://192.0.2.10/dav","vendor","other","--non-interactive").code==0,"unreachable WebDAV remote configured");
  final SyncCompare stuck=new SyncCompare();
  final SyncCompare.Result[] out=new SyncCompare.Result[1];
  Thread t=new Thread(()->out[0]=stuck.run(c,"codex_engine_test_dead:",new File(root,"never").toString(),true,null));
  long started=SystemClock.elapsedRealtime();t.start();SystemClock.sleep(1500);
  require(t.isAlive(),"comparison with an unreachable host is still waiting");
  stuck.stop();t.join(5000);
  require(!t.isAlive() && out[0]!=null && out[0].stopped && out[0].problem==null && SystemClock.elapsedRealtime()-started<6500,"stopping a comparison ends it at once without an error");
                                                                                                            
  Rclone.Result tooLong=Rclone.run(c,2,"serve","webdav","--addr","127.0.0.1:19844","--",new File(root,"served").toString());
  require(tooLong.code==124 && "TOO_LONG".equals(tooLong.err),"a command over its time limit is reported as too long, not as a network timeout");
  String live=TransferService.enqueue(c,REMOTE+":",new File(root,"live").toString(),true,false,false,TransferService.FILL);
  org.json.JSONObject st=null;
  for(int i=0;i<60 && st==null;i++){SystemClock.sleep(100);st=TransferService.liveStats();}
  SystemClock.sleep(1200);st=TransferService.liveStats();
  require(st!=null && st.has("elapsedTime") && st.has("checks") && st.has("totalTransfers"),"running job exposes live statistics");
  TransferService.cancel(live);waitIdle(15000);
  require(TransferService.liveStats()==null,"live statistics clear when the job ends");
 }
    
                                                                                                                 
                                                                                                                  
    
 private void testReportParsing() throws Exception {
  TransferReport r=new TransferReport();
  for(String l:new String[]{"= a.txt","+ b.txt","- extra.txt","* c.txt","! bad.txt",
    "{\"level\":\"info\",\"msg\":\"Copied (new)\",\"size\":5,\"object\":\"b.txt\"}",
    "{\"level\":\"info\",\"msg\":\"Copied (replaced existing)\",\"size\":7,\"object\":\"c.txt\"}",
    "{\"level\":\"error\",\"msg\":\"Failed to copy: open https://user:secretpw@host/x?token=abc123 denied\",\"object\":\"bad.txt.1a2b3c4d.partial\",\"objectType\":\"*local.Object\"}",
    "{\"level\":\"error\",\"msg\":\"not deleting files as there were IO errors\",\"object\":\"Local file system at /x\",\"objectType\":\"*local.Fs\"}",
    "{\"level\":\"error\",\"msg\":\"Attempt 1/2 failed with 1 errors and: x\"}",
    "= a.txt","= b.txt","= c.txt","- extra.txt",
    "{\"level\":\"info\",\"msg\":\"Deleted\",\"object\":\"extra.txt\"}",
    "{\"time\":\"t\",\"level\":\"notice\",\"msg\":\"x\",\"stats\":{\"bytes\":12,\"transfers\":2,\"checks\":4,\"listed\":9,\"errors\":1,\"elapsedTime\":1.5}}",
    "not json"}) r.read(l);
  org.json.JSONObject s=r.summary();
  report.append("REPORT SUMMARY: ").append(s.toString()).append('\n');
  require(s.getLong("added")==1 && s.getLong("replaced")==1 && s.getLong("deleted")==1,"report counts copied, replaced and deleted files from the log");
  require(s.getInt("attempt")==2 && s.getLong("same")==1 && s.getLong("onlyDst")==1 && s.getLong("unreadable")==0,"a new attempt restarts the comparison and leaves out files copied before it");
  require(s.getBoolean("deletesSkipped") && s.getLong("fileErrors")==0 && s.getLong("listed")==9 && s.getLong("bytes")==12,"report notes skipped deletions and statistics; errors of an attempt that is retried are cleared");
                                                                                                                       
  TransferReport last=new TransferReport();
  for(String l:new String[]{"= a.txt","= b.txt","- extra.txt",
    "{\"level\":\"error\",\"msg\":\"Failed to copy: mkdir /storage/1234-50C9/x/q?x💛.: invalid argument\",\"object\":\"q?x💛./1.webp\",\"objectType\":\"*local.Object\"}",
    "{\"level\":\"error\",\"msg\":\"Failed to copy: open https://user:secretpw@host/x?token=abc123 denied\",\"object\":\"bad.txt.1a2b3c4d.partial\",\"objectType\":\"*local.Object\"}",
    "{\"level\":\"error\",\"msg\":\"Attempt 1/1 failed with 2 errors and: x\"}"}) last.read(l);
  org.json.JSONObject ls=last.summary();
  require(ls.getLong("same")==2 && ls.getLong("onlyDst")==1 && ls.getLong("fileErrors")==2 && ls.getInt("attempt")==1,"a failed last attempt keeps its counts and the attempt number");
  org.json.JSONArray errs=last.details().getJSONObject("lists").getJSONArray("errors");
  org.json.JSONArray bad=errs.getJSONArray(0), err=errs.getJSONArray(1);
  report.append("REJECTED NAME: ").append(bad.getString(1)).append('\n');
  require(bad.getString(1).startsWith("目的地不接受這個名稱") && bad.getString(1).contains("U+1F49B") && bad.getString(1).contains("U+003F") && bad.getString(1).contains("句點"),"a rejected name is explained and its unusual characters are listed");
  require(err.getString(0).equals("bad.txt"),"error entry names the file, not rclone's temporary partial file");
  require(!err.toString().contains("secretpw") && !err.toString().contains("abc123"),"error text keeps no password or token");
  require("b.txt".equals(r.firstCopied()),"first copied path is known for the time check");
  TransferReport many=new TransferReport();
  for(int i=0;i<TransferReport.KEEP+50;i++) many.read("= f"+i);
  require(many.summary().getLong("same")==TransferReport.KEEP+50 && many.details().getJSONObject("lists").getJSONArray("same").length()==TransferReport.KEEP,"counts cover every file and lists keep the first 500");
  require("vfat".equals(Settings.formatFromMounts("/dev/block/vold/public:179,1 /mnt/media_rw/1234-DDE2 vfat rw 0 0\n/dev/fuse /storage/1234-DDE2 fuse rw 0 0","1234-DDE2")) && "exfat".equals(Settings.formatFromMounts("/dev/x /mnt/media_rw/1234-B0F9 exfat rw 0 0","1234-B0F9")) && "".equals(Settings.formatFromMounts("/dev/fuse /storage/1234-B0F9 fuse rw 0 0","1234-B0F9")),"memory card format is read from the mount table");
 }
                                                                                                                   
 private void testJobReport() throws Exception {
  File src=new File(root,"rep-src"), dst=new File(root,"rep-dst");
  file("rep-src/a.txt",10,1);file("rep-src/sub/c.txt",12,2);File same=file("rep-src/same.txt",9,3);file("rep-src/b.txt",11,4);
  file("rep-dst/b.txt",13,5);file("rep-dst/extra.txt",3,6);file("rep-dst/old/z.txt",4,7);
  File sameDst=new File(dst,"same.txt");write(sameDst,read(same));same.setLastModified(1592222400000L);sameDst.setLastModified(1592222400000L);
  long before=System.currentTimeMillis();
  String id=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);
  waitIdle(20000);
  org.json.JSONObject row=row(id), res=row.getJSONObject("result");
  report.append("JOB RESULT: ").append(res.toString()).append('\n');
  require(row.getString("src").equals(src.toString()) && row.getString("dst").equals(dst.toString()) && row.getString("kind").equals("mirror"),"record keeps direction and method");
  require(row.getLong("started")>=before && row.getLong("ended")>=row.getLong("started") && row.getInt("compare")==0 && row.getInt("checkers")>0,"record keeps start, end and the settings used");
  require(res.getLong("added")==2 && res.getLong("replaced")==1 && res.getLong("same")==1 && res.getLong("timeOnly")==0 && res.getLong("deleted")==2 && res.getLong("onlyDst")==2,"mirror job counts new, replaced, unchanged and deleted files");
  org.json.JSONObject d=TransferService.details(c,id);
  require(d!=null && d.getJSONObject("lists").getJSONArray("deleted").length()==2 && d.getJSONObject("lists").getJSONArray("same").getJSONArray(0).getString(0).equals("same.txt"),"details list the deleted and unchanged files");
  require(!row.has("timeNotKept"),"phone storage keeps modification times, so no warning");
  File fillDst=new File(root,"rep-fill");file("rep-fill/b.txt",13,5);file("rep-fill/keep.txt",3,8);
  String fid=TransferService.enqueue(c,src.toString(),fillDst.toString(),true,false,false,TransferService.FILL);
  waitIdle(20000);
  org.json.JSONObject fres=row(fid).getJSONObject("result");
  require(fres.getLong("added")==3 && fres.getLong("same")==1 && fres.getLong("replaced")==0 && fres.getLong("onlyDst")==1 && new File(fillDst,"keep.txt").exists(),"fill job counts the existing file as skipped and keeps destination-only files");
  require(TransferService.removeRecord(c,id) && TransferService.details(c,id)==null && !new File(c.getFilesDir(),"transfer-details/"+id+".json").exists(),"removing a record removes its file list");
 }
                                                                                                   
 private void testCompareMethods() throws Exception {
  require(Settings.compareFlags(Settings.COMPARE_DEFAULT).isEmpty() && Settings.compareFlags(Settings.COMPARE_SIZE).contains("--size-only") && Settings.compareFlags(Settings.COMPARE_CHECKSUM).contains("--checksum"),"comparison methods map to rclone flags");
                                                                                                 
  File s=file("cm-src/t.txt",20,9), d=new File(root,"cm-dst/t.txt");write(d,read(s));s.setLastModified(1592222400000L);d.setLastModified(1592222400000L-86400000L);
  prefs.edit().putInt("compare",Settings.COMPARE_DEFAULT).commit();
  String a=TransferService.enqueue(c,new File(root,"cm-src").toString(),new File(root,"cm-dst").toString(),true,false,true,TransferService.MIRROR);waitIdle(20000);
  org.json.JSONObject ra=row(a).getJSONObject("result");
  require(ra.getLong("replaced")==0 && ra.getLong("timeOnly")==1,"default comparison with a common hash fixes the time instead of copying again");
                                                                              
  File s2=file("cm2-src/u.txt",20,10), d2=file("cm2-dst/u.txt",20,11);s2.setLastModified(1592222400000L);d2.setLastModified(1592222400000L);
  String b=TransferService.enqueue(c,new File(root,"cm2-src").toString(),new File(root,"cm2-dst").toString(),true,false,true,TransferService.MIRROR);waitIdle(20000);
  require(row(b).getJSONObject("result").getLong("same")==1 && !equal(s2,d2),"default comparison treats same size and time as unchanged");
  prefs.edit().putInt("compare",Settings.COMPARE_CHECKSUM).commit();
  String e=TransferService.enqueue(c,new File(root,"cm2-src").toString(),new File(root,"cm2-dst").toString(),true,false,true,TransferService.MIRROR);waitIdle(20000);
  require(row(e).getJSONObject("result").getLong("replaced")==1 && row(e).getInt("compare")==Settings.COMPARE_CHECKSUM && equal(s2,d2),"hash comparison finds the changed content and records the method");
  File s3=file("cm3-src/v.txt",20,12), d3=file("cm3-dst/v.txt",20,13);s3.setLastModified(1592222400000L);d3.setLastModified(1592222400000L-86400000L);
  prefs.edit().putInt("compare",Settings.COMPARE_SIZE).commit();
  String f=TransferService.enqueue(c,new File(root,"cm3-src").toString(),new File(root,"cm3-dst").toString(),true,false,true,TransferService.MIRROR);waitIdle(20000);
  require(row(f).getJSONObject("result").getLong("same")==1 && !equal(s3,d3),"size-only comparison skips a file of the same size");
  prefs.edit().putInt("compare",Settings.COMPARE_DEFAULT).commit();
 }
                                                                                                          
 private void testTimeCheck() throws Exception {
  File s=file("tc-src/p.txt",30,14), d=new File(root,"tc-dst/p.txt");write(d,read(s));
  s.setLastModified(1592222400000L);d.setLastModified(s.lastModified());
  require(TransferService.timeNotKept(c,new File(root,"tc-src").toString(),new File(root,"tc-dst").toString(),"p.txt",Settings.COMPARE_DEFAULT)==null,"time check passes when the time was kept");
                                                                                             
  require(run("config","create","codex_engine_nohash","local","hashes","none","--non-interactive").code==0,"remote without hashes configured");
  d.setLastModified(System.currentTimeMillis());
  org.json.JSONObject w=TransferService.timeNotKept(c,new File(root,"tc-src").toString(),"codex_engine_nohash:"+new File(root,"tc-dst"),"p.txt",Settings.COMPARE_DEFAULT);
  report.append("TIME CHECK: ").append(String.valueOf(w)).append('\n');
  require(w!=null && w.getString("path").equals("p.txt") && w.getString("src").startsWith("2020-06") && !w.getString("dst").startsWith("2020"),"time check warns when the destination time changed and reports both times");
  require(TransferService.timeNotKept(c,new File(root,"tc-src").toString(),"codex_engine_nohash:"+new File(root,"tc-dst"),"p.txt",Settings.COMPARE_SIZE)==null,"no warning when comparing by size");
 }
    
                                                                      
                                                                                                          
                                                                                                             
                                                                                                                           
    
 private void testMemoryCard() throws Exception {
  File card=null;
  for(android.os.storage.StorageVolume v:c.getSystemService(android.os.storage.StorageManager.class).getStorageVolumes())
   if(v.isRemovable() && v.getDirectory()!=null && v.getDirectory().canWrite()) card=v.getDirectory();
  if(card==null){report.append("SKIP: no writable memory card, card checks not run\n");return;}
                                                                                                              
  String tooLongFile="bad\001name.txt";
  File src=new File(root,"card-src"), dst=new File(card,"codex-engine-test-"+System.currentTimeMillis());
  file("card-src/q?x/a.txt",10,21);file("card-src/A\uFF1FB/b.txt",11,22);file("card-src/ok/c.txt",12,23);
  file("card-src/too_long/"+tooLongFile,8,20);
  write(new File(dst,"stale.txt"),"old".getBytes(StandardCharsets.UTF_8));write(new File(dst,"gone/old.txt"),"old".getBytes(StandardCharsets.UTF_8));
  require(new File(dst,"empty1").mkdirs() && new File(dst,"empty2/inner").mkdirs() && new File(dst,"srcempty").mkdirs() && new File(src,"srcempty").mkdirs(),"empty folders prepared");
  file("card-src/Y./y.txt",13,24);write(new File(dst,"Y/y.txt"),read(new File(src,"Y./y.txt")));
  try {
   String id=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
   org.json.JSONObject res=row(id).getJSONObject("result");
   report.append("CARD JOB: ").append(row(id).getString("state")).append(' ').append(res.toString()).append('\n');
   require(res.getLong("fileErrors")>=1 && !res.getBoolean("unsafeErrors"),"a name FAT refuses is a single-file error, not a listing error");
   require(new File(dst,"A\uFF1FB/b.txt").isFile() && new File(dst,"ok/c.txt").isFile(),"real fullwidth ？ stays exact");
   require(new File(dst,"q\uF025x/a.txt").isFile() && new File(dst,"Y\uF029/y.txt").isFile() && !new File(dst,"Y").exists(),"q?x and Y. are reversibly converted via SFM and the old shortened Y is deleted");
   require(res.getLong("converted")>=2,"SFM conversions are counted in the report");
   require(res.getJSONObject("phases").has("rclone") && res.getJSONObject("phases").has("folders"),"the record keeps how long each step took");
   require(res.getBoolean("deletedAnyway") && res.getLong("deleted")==3 && !new File(dst,"stale.txt").exists() && !new File(dst,"gone").exists(),"destination-only files and their folder are deleted despite the single-file error");
   require(!new File(dst,"empty1").exists() && !new File(dst,"empty2").exists() && new File(dst,"srcempty").isDirectory() && res.getLong("removedDirs")>=4 && res.getLong("keptDirs")>=1,"folders only on the card are removed even when already empty; an empty folder the source has stays");
   org.json.JSONObject cd=TransferService.details(c,id);
   require(cd.getJSONObject("lists").getJSONArray("converted").length()>=2 && cd.getJSONArray("errorFolders").getJSONObject(0).getString("folder").equals("too_long"),"the converted names and failed folder are listed");
   File rep=tw.jason.rclone.ReportExport.export(c,id);
   String text=new String(read(rep),StandardCharsets.UTF_8);
   require(text.contains("== 出錯的資料夾") && text.contains("｜too_long") && text.contains("== 檔案：名稱轉換（可逆）") && text.contains("q\uF025x/a.txt") && text.contains("== 檔案：刪除的資料夾") && text.contains("empty2/inner"),"the exported report lists failed folders, SFM conversions and removed folders");
   require(rep.delete(),"card report file removed after the check");
   String again=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
   org.json.JSONObject res2=row(again).getJSONObject("result");
   report.append("CARD AGAIN: ").append(res2.toString()).append('\n');
   require(res2.getLong("added")+res2.getLong("replaced")==0 && res2.getLong("deleted")==0 && res2.getLong("same")==4 && res2.getLong("removedDirs")==0 && !new File(dst,"Y").exists() && new File(dst,"srcempty").isDirectory(),"the next sync copies nothing again and deletes nothing");
                                                                                                                    
   require(new File(dst,"later/deeper").mkdirs(),"another empty folder made on the card");
   String emptyOnly=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
   org.json.JSONObject res4=row(emptyOnly).getJSONObject("result");
   report.append("CARD EMPTY FOLDER: ").append(res4.toString()).append('\n');
   require(res4.getLong("onlyDst")==0 && res4.getLong("removedDirs")==2 && !new File(dst,"later").exists() && res4.getLong("added")==0,"an empty folder only on the card is removed even when there is no file to delete");
                                                                                                     
   File dup=new File(dst,"A\u201B\uFF1FB/b.txt");write(dup,read(new File(src,"A\uFF1FB/b.txt")));
   File lone=new File(dst,"C\u201B\uFF1AD/c.txt");write(lone,"x".getBytes(StandardCharsets.UTF_8));
   File dupFile=new File(dst,"ok/c\u201B\uFF1Fd.txt");write(dupFile,"y".getBytes(StandardCharsets.UTF_8));
   String up=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
   org.json.JSONObject res3=row(up).getJSONObject("result");
   report.append("CARD UPGRADE: ").append(res3.toString()).append('\n');
   require(!dup.getParentFile().exists() && !lone.getParentFile().exists() && !dupFile.exists(),"rclone in Raw mode directly removes U+201B duplicates and lone files");
   require(new File(dst,"A\uFF1FB/b.txt").isFile() && new File(dst,"ok/c.txt").isFile() && res3.getLong("added")==0 && res3.getLong("deleted")==3 && res3.getLong("fileErrors")==1,"originals stay, nothing is copied again, and only the overlong file errors");
   String again2=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
   org.json.JSONObject res5=row(again2).getJSONObject("result");
   require(res5.getLong("added")+res5.getLong("deleted")+res5.getLong("removedDirs")==0,"the sync after that does nothing");
                                                                                                        
   File src2=new File(root,"card-src2"), dst2=new File(card,"codex-engine-test2-"+System.currentTimeMillis());
   try {
    file("card-src2/ok/a.txt",9,25);write(new File(dst2,"ok/a.txt"),read(new File(src2,"ok/a.txt")));
    File d2=new File(dst2,"E\u201B\uFF1FF/e.txt");write(d2,"e".getBytes(StandardCharsets.UTF_8));
    File f2=new File(dst2,"g\u201B\uFF1Fh.txt");write(f2,"g".getBytes(StandardCharsets.UTF_8));
    String only=TransferService.enqueue(c,src2.toString(),dst2.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
    org.json.JSONObject r6=row(only).getJSONObject("result");
    report.append("CARD ONLY UNADDRESSABLE: ").append(row(only).getString("state")).append(' ').append(r6.toString()).append('\n');
    require(!d2.getParentFile().exists() && !f2.exists() && new File(dst2,"ok/a.txt").isFile() && r6.getLong("fileErrors")==0 && !r6.getBoolean("unsafeErrors"),"with no other error, U+201B names are removed cleanly by rclone");
   } finally { remove(dst2); }
   File src4=new File(root,"card-src4"), dst4=new File(card,"codex-engine-test4-"+System.currentTimeMillis());
   try {
    file("card-src4/E？F/e.txt",9,29);file("card-src4/ok/G：H/g.txt",9,30);file("card-src4/ok/a.txt",9,31);
    for(String p:new String[]{"E？F/e.txt","ok/G：H/g.txt","ok/a.txt"}) write(new File(dst4,p),read(new File(src4,p)));
    File d4=new File(dst4,"E‛？F/e.txt");write(d4,read(new File(src4,"E？F/e.txt")));
    File d5=new File(dst4,"ok/G‛：H/sub/g.txt");write(d5,read(new File(src4,"ok/G：H/g.txt")));
    String clean4=TransferService.enqueue(c,src4.toString(),dst4.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
    org.json.JSONObject r8=row(clean4).getJSONObject("result");
    report.append("CARD ONLY DUPLICATE FOLDERS: ").append(row(clean4).getString("state")).append(' ').append(r8.toString()).append('\n');
    require(!d4.getParentFile().exists() && !new File(dst4,"ok/G‛：H").exists(),"duplicate U+201B folders are removed cleanly at top level and deeper");
    require(new File(dst4,"E？F/e.txt").isFile() && new File(dst4,"ok/G：H/g.txt").isFile() && new File(dst4,"ok/a.txt").isFile() && r8.getLong("added")==0,"the originals stay and nothing is copied again");
    require(row(clean4).getString("state").startsWith("完成") && r8.getLong("fileErrors")==0 && r8.getLong("removedDirs")==3,"the run is complete, without errors, and counts the three removed folders (E‛？F, ok/G‛：H and its sub)");
    String again4=TransferService.enqueue(c,src4.toString(),dst4.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
    org.json.JSONObject r9=row(again4).getJSONObject("result");
    require(r9.getLong("added")+r9.getLong("deleted")+r9.getLong("removedDirs")==0 && row(again4).getString("state").startsWith("完成"),"the sync after that does nothing");
                                                                                                          
    file("card-src4/K\u201B\uFF1FL/k.txt",9,32);write(new File(dst4,"K\u201B\uFF1FL/k.txt"),read(new File(src4,"K\u201B\uFF1FL/k.txt")));
    String keep=TransferService.enqueue(c,src4.toString(),dst4.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
    org.json.JSONObject rKeep=row(keep).getJSONObject("result");
    report.append("CARD SOURCE HAS QUOTE NAME: ").append(row(keep).getString("state")).append(' ').append(rKeep.toString()).append('\n');
    require(new File(dst4,"K\u201B\uFF1FL/k.txt").isFile() && rKeep.getLong("fileErrors")==0 && row(keep).getString("state").startsWith("完成"),"a folder the source really has with U+201B matches cleanly with no error");
   } finally { remove(dst4); }
                                                                                                                       
                                                                                           
   tw.jason.rclone.Settings.setWideCharsRefusedForTests(null);
   File src3=new File(root,"card-src3"), dst3=new File(card,"codex-engine-test3-"+System.currentTimeMillis());
   try {
    file("card-src3/ok/a.txt",9,26);file("card-src3/H\uD83D\uDC9B/1.webp",9,27);file("card-src3/plain/x\uD83D\uDD1E.txt",9,28);
    require(new File(dst3,"old/e").mkdirs(),"destination folder made");write(new File(dst3,"stale.txt"),"s".getBytes(StandardCharsets.UTF_8));
    String probe=TransferService.enqueue(c,src3.toString(),dst3.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
    require(new File(dst3,"H\uD83D\uDC9B/1.webp").isFile() && row(probe).getJSONObject("result").getLong("skipped")==0,"a card that accepts emoji gets them copied, nothing skipped");
    String[] leftover=dst3.list();boolean clean=true;for(String n:leftover)if(n.startsWith(".rclone-next-test"))clean=false;
    require(clean,"the card check leaves no test folder behind");
    remove(dst3);require(new File(dst3,"old/e").mkdirs(),"destination folder made again");write(new File(dst3,"stale.txt"),"s".getBytes(StandardCharsets.UTF_8));
    tw.jason.rclone.Settings.setWideCharsRefusedForTests(true);
    String wid=TransferService.enqueue(c,src3.toString(),dst3.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
    org.json.JSONObject r7=row(wid).getJSONObject("result");
    report.append("CARD REFUSES EMOJI: ").append(row(wid).getString("state")).append(' ').append(r7.toString()).append('\n');
    require(row(wid).getString("state").startsWith("完成") && r7.getLong("fileErrors")==0 && !r7.getBoolean("deletedAnyway"),"names the card refuses are skipped up front, so rclone finishes without errors and the app has nothing to redo");
    require(!new File(dst3,"H\uD83D\uDC9B").exists() && !new File(dst3,"plain/x\uD83D\uDD1E.txt").exists() && new File(dst3,"ok/a.txt").isFile() && !new File(dst3,"stale.txt").exists() && !new File(dst3,"old").exists(),"emoji names are not copied or renamed; rclone itself deletes extra files and folders");
    require(r7.getLong("skipped")==1 && TransferService.details(c,wid).getJSONObject("lists").getJSONArray("skipped").getJSONArray(0).getString(1).contains("U+1F49B"),"the skipped top-level name is listed with its character");
   } finally { tw.jason.rclone.Settings.setWideCharsRefusedForTests(null); remove(dst3); }
  } finally { remove(dst); }
 }
    
                                                                                                     
                                                                                                       
                                                                                                     
                                                                              
    
 private void testFilenameConsistency() throws Exception {
  for (String seg : new String[]{".", "..", "\uFF0E", "\uFF0E\uFF0E", "sample012\uFF0Fsample013", "A\u201B\uFF1FB", "a/b", "x\0y"}) {
   require(NamePolicy.fromStandardSegment(NamePolicy.toStandardSegment(seg), false).equals(seg), "Standard roundtrip: " + seg);
  }
  require(NamePolicy.fromStandardPath(NamePolicy.toStandardPath("nas:dir/sample012\uFF0Fsample013/C\u201B\uFF1FD")).equals("nas:dir/sample012\uFF0Fsample013/C\u201B\uFF1FD"), "Standard path roundtrip preserves slash and U+201B");

  TransferReport convRep = new TransferReport();
  convRep.read("{\"level\":\"info\",\"msg\":\"Copied (new) to: H\uF025I/1.txt\",\"size\":5,\"object\":\"H?I/1.txt\"}");
  convRep.read("{\"level\":\"info\",\"msg\":\"Copied (replaced existing) to: Y\uF029/y.txt\",\"size\":6,\"object\":\"Y./y.txt\"}");
  org.json.JSONObject cs = convRep.summary();
  require(cs.getLong("converted") == 2 && convRep.details().getJSONObject("lists").getJSONArray("converted").getJSONArray(0).getString(1).equals("H\uF025I/1.txt"), "TransferReport records SFM conversions from rclone logs");

                                                                                       
  File listSrc = new File(root, "fc-list");
  file("fc-list/sample012\uFF0Fsample013/1.txt", 5, 41);
  file("fc-list/C\u201B\uFF1FD/1.txt", 5, 42);
  require(run("config","create","codex_fc_local","local","--non-interactive").code==0,"local remote for Raw listing test");
  List<FileOps.Entry> entries = FileOps.list(c, "codex_fc_local:" + listSrc);
  HashSet<String> listedNames = new HashSet<>();
  for (FileOps.Entry e : entries) listedNames.add(e.name);
  require(listedNames.contains("sample012\uFF0Fsample013") && listedNames.contains("C\u201B\uFF1FD"), "FileOps.list decodes Standard back to exact raw names");

  File card=null;
  for(android.os.storage.StorageVolume v:c.getSystemService(android.os.storage.StorageManager.class).getStorageVolumes())
   if(v.isRemovable() && v.getDirectory()!=null && v.getDirectory().canWrite()) card=v.getDirectory();
  if(card==null){report.append("SKIP: no writable memory card, card filename consistency checks not run\n");return;}

  File src = new File(root, "fc-src");
  File cardDir = new File(card, "codex-fc-" + System.currentTimeMillis());
  File cardDir2 = new File(card, "codex-fc2-" + System.currentTimeMillis());
  File rt = new File(root, "fc-roundtrip");
  String[] relFiles = {
   "A\uFF1FB/1.txt", "C\u201B\uFF1FD/1.txt", "E\u301CF\uFF1AG\uFF5CH/1.txt", "sample012\uFF0Fsample013/1.txt",
   "sample011-sample001sample002sample003sample004sample005sample006 sample007sample008sample001sample002sample003sample004sample005sample006_2026sample0091sample007sample010_sample014．/1.txt",
   "sample046-[sample015sample016sample017sample018sample019sample020] sample021sample022sample023sample024sample025sample026sample027〜sample028sample029sample004sample005sample006sample026sample003sample030sample031sample032sample033sample034sample035sample036sample037sample028sample038sample039sample031sample040？〜 [sample041sample042sample043sample044] [DLsample045]/1.txt",
   "H\uD83D\uDC9B [Emoji]/1.txt", "H?I/1.txt", "col:on/1.txt", "win_\"*<>\\|/1.txt", "Y./y.txt", "Z /z.txt",
   "nested?dir/sub./file:2.txt"
  };
  for (int i = 0; i < relFiles.length; i++) file("fc-src/" + relFiles[i], 10 + i, 100 + i);
  String[] emptyDirs = {"empty?dir", "empty_dot.", "empty_full\uFF1F"};
  for (String ed : emptyDirs) require(new File(src, ed).mkdirs(), "empty dir prepared: " + ed);

  try {
                                                            
   String id1 = TransferService.enqueue(c, src.toString(), cardDir.toString(), true, false, true, TransferService.MIRROR);
   waitIdle(45000);
   org.json.JSONObject r1 = row(id1).getJSONObject("result");
   report.append("FC POSIX->CARD #1: ").append(row(id1).getString("state")).append(' ').append(r1.toString()).append('\n');
   require(row(id1).getString("state").startsWith("完成") && r1.getLong("fileErrors") == 0 && r1.getLong("added") == relFiles.length, "POSIX->card copies all 13 files with zero errors");
   require(new File(cardDir, "H\uF025I/1.txt").isFile() && new File(cardDir, "win_\uF020\uF021\uF023\uF024\uF026\uF027/1.txt").isFile() && new File(cardDir, "Y\uF029/y.txt").isFile() && new File(cardDir, "Z\uF028/z.txt").isFile(), "SFM files created on FAT card");
   require(new File(cardDir, "empty\uF025dir").isDirectory() && new File(cardDir, "empty_dot\uF029").isDirectory() && new File(cardDir, "empty_full\uFF1F").isDirectory(), "empty dirs preserved on FAT card");
   require(r1.getLong("converted") >= 6, "conversions recorded in report");
   File exp = tw.jason.rclone.ReportExport.export(c, id1);
   String expText = new String(read(exp), StandardCharsets.UTF_8);
   require(expText.contains("== 檔案：名稱轉換（可逆）") && expText.contains("H\uF025I/1.txt"), "exported report lists every SFM conversion");
   require(exp.delete(), "fc report deleted");

   SyncCompare.Result cmp = new SyncCompare().run(c, src.toString(), cardDir.toString(), true, null);
   require(cmp.problem == null && cmp.totals.changes() == 0, "SyncCompare preview shows 0 changes after POSIX->card sync");

   String id2 = TransferService.enqueue(c, src.toString(), cardDir.toString(), true, false, true, TransferService.MIRROR);
   waitIdle(45000);
   org.json.JSONObject r2 = row(id2).getJSONObject("result");
   require(r2.getLong("added") + r2.getLong("replaced") + r2.getLong("deleted") + r2.getLong("removedDirs") == 0 && new File(cardDir, "H\uF025I/1.txt").isFile(), "second POSIX->card sync does nothing and H?I does not vanish");

                                                                     
   String rt1 = TransferService.enqueue(c, cardDir.toString(), rt.toString(), true, false, true, TransferService.MIRROR);
   waitIdle(45000);
   org.json.JSONObject rRt1 = row(rt1).getJSONObject("result");
   report.append("FC CARD->POSIX #1: ").append(row(rt1).getString("state")).append(' ').append(rRt1.toString()).append('\n');
   require(row(rt1).getString("state").startsWith("完成") && rRt1.getLong("fileErrors") == 0 && rRt1.getLong("added") == relFiles.length, "card->POSIX roundtrip restores all 13 files");
   require(tree(rt).equals(tree(src)), "POSIX roundtrip tree matches original byte-for-byte");
   for (String rf : relFiles) require(equal(new File(src, rf), new File(rt, rf)), "SHA-256 bit-exact after roundtrip: " + rf);
   String rt2 = TransferService.enqueue(c, cardDir.toString(), rt.toString(), true, false, true, TransferService.MIRROR);
   waitIdle(45000);
   org.json.JSONObject rRt2 = row(rt2).getJSONObject("result");
   require(rRt2.getLong("added") + rRt2.getLong("replaced") + rRt2.getLong("deleted") + rRt2.getLong("removedDirs") == 0, "second card->POSIX sync does nothing");

                                                                
   String cc1 = TransferService.enqueue(c, cardDir.toString(), cardDir2.toString(), true, false, true, TransferService.MIRROR);
   waitIdle(45000);
   org.json.JSONObject rCc1 = row(cc1).getJSONObject("result");
   require(row(cc1).getString("state").startsWith("完成") && rCc1.getLong("converted") == 0 && tree(cardDir2).equals(tree(cardDir)), "card->card sync preserves everything with zero conversion");
   String cc2 = TransferService.enqueue(c, cardDir.toString(), cardDir2.toString(), true, false, true, TransferService.MIRROR);
   waitIdle(45000);
   org.json.JSONObject rCc2 = row(cc2).getJSONObject("result");
   require(rCc2.getLong("added") + rCc2.getLong("replaced") + rCc2.getLong("deleted") + rCc2.getLong("removedDirs") == 0, "second card->card sync does nothing");
  } finally {
   remove(cardDir);
   remove(cardDir2);
  }
 }
    
                                                                                                               
                                                                                                                  
                                                                                             
    
 private void testFastFolderListing() throws Exception {
  File card=null;
  for(android.os.storage.StorageVolume v:c.getSystemService(android.os.storage.StorageManager.class).getStorageVolumes())
   if(v.isRemovable() && v.getDirectory()!=null && v.getDirectory().canWrite()) card=v.getDirectory();
  File base=new File(card!=null?card:root,"codex-fast-list-"+System.currentTimeMillis());
  int dirs=card!=null?200:40, per=100;
  HashMap<String,Integer> counts=new HashMap<>();
  try {
   for(int d=0;d<dirs;d++){File g=new File(base,"g"+d);g.mkdirs();for(int f=0;f<per;f++)new FileOutputStream(new File(g,String.format(Locale.ROOT,"%08d.webp",f))).close();counts.put("g"+d,per);}
                                                                                                                 
                                                                                     
   require(new File(base,"g3/sub").mkdirs() && new File(base,"extra/deeper").mkdirs() && new File(base,"A\u201B\uFF1FB/inner").mkdirs(),"special folders made");
   new FileOutputStream(new File(base,"top.txt")).close();counts.put("",1);
   long t0=SystemClock.elapsedRealtime();
   final TreeSet<String> full=new TreeSet<>();final java.nio.file.Path b=base.toPath();
   java.nio.file.Files.walkFileTree(b,new java.nio.file.SimpleFileVisitor<java.nio.file.Path>(){
    @Override public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path d,java.nio.file.attribute.BasicFileAttributes a){if(!d.equals(b))full.add(b.relativize(d).toString());return java.nio.file.FileVisitResult.CONTINUE;}});
   long tFull=SystemClock.elapsedRealtime()-t0;
   t0=SystemClock.elapsedRealtime();
   TreeSet<String> fast=tw.jason.rclone.SyncDirectoryCleanup.localDirs(base,counts,()->false);
   long tFast=SystemClock.elapsedRealtime()-t0;
   TreeSet<String> none=tw.jason.rclone.SyncDirectoryCleanup.localDirs(base,null,()->false);
   report.append("FOLDER LISTING (").append(card!=null?"memory card":"phone storage").append(", ").append(dirs*per).append(" files, ").append(full.size()).append(" folders): full walk ").append(tFull).append(" ms, fast ").append(tFast).append(" ms\n");
   require(full.equals(fast) && full.equals(none) && fast.contains("g3/sub") && fast.contains("extra/deeper") && fast.contains("A\u201B\uFF1FB/inner"),"the fast folder listing finds exactly the folders a full walk finds");
   require(tw.jason.rclone.SyncDirectoryCleanup.localDirs(base,counts,()->true)==null,"a stopped job stops the folder listing");

  } finally { remove(base); }
 }
                                                                                                                             
 private void testDeletionSafety() throws Exception {
  TransferReport single=new TransferReport();
  for(String l:new String[]{"- extra.txt","= a.txt",
    "{\"level\":\"error\",\"msg\":\"Failed to copy: mkdir /storage/x/b💛: invalid argument\",\"object\":\"b💛/1.webp\",\"objectType\":\"*local.Object\"}",
    "{\"level\":\"error\",\"msg\":\"not deleting files as there were IO errors\",\"object\":\"Local file system at /x\",\"objectType\":\"*local.Fs\"}",
    "{\"level\":\"error\",\"msg\":\"Failed to sync with 1 errors: last error was: x\"}",
    "{\"level\":\"info\",\"msg\":\"Removing directory\",\"object\":\"old/empty\",\"objectType\":\"string\"}"}) single.read(l);
  require(single.canCleanAnyway() && !single.summary().getBoolean("unsafeErrors"),"single-file errors leave deletion allowed");
                                                                                                                            
  org.json.JSONObject sd=single.details();
  require(sd.getJSONArray("errorFolders").getJSONObject(0).getString("folder").equals("b💛") && sd.getJSONArray("errorFolders").getJSONObject(0).getLong("count")==1
    && sd.getJSONObject("lists").getJSONArray("dirs").getJSONArray(0).getString(0).equals("old/empty") && single.summary().getLong("removedDirs")==1,"errors are counted per folder and removed folders are listed");
  TransferReport noFiles=new TransferReport();
  for(String l:new String[]{"= a.txt",
    "{\"level\":\"error\",\"msg\":\"Failed to copy: mkdir /storage/x/b💛: invalid argument\",\"object\":\"b💛/1.webp\",\"objectType\":\"*local.Object\"}",
    "{\"level\":\"error\",\"msg\":\"not deleting directories as there were IO errors\",\"object\":\"Local file system at /x\",\"objectType\":\"*local.Fs\"}"}) noFiles.read(l);
  require(noFiles.canCleanAnyway(),"with no destination-only files, folders can still be cleaned up after single-file errors");
  TransferReport listing=new TransferReport();
  for(String l:new String[]{"- extra.txt",
    "{\"level\":\"error\",\"msg\":\"failed to open directory \\\"locked\\\": open L/s/locked: permission denied\",\"object\":\"locked\",\"objectType\":\"string\"}",
    "{\"level\":\"error\",\"msg\":\"not deleting files as there were IO errors\",\"object\":\"Local file system at /x\",\"objectType\":\"*local.Fs\"}"}) listing.read(l);
  require(!listing.canCleanAnyway() && listing.summary().getBoolean("unsafeErrors"),"a folder that could not be read blocks deletion");
  TransferReport unknown=new TransferReport();
  for(String l:new String[]{"- extra.txt",
    "{\"level\":\"error\",\"msg\":\"some message never seen before\",\"object\":\"x\",\"objectType\":\"*local.Object\"}",
    "{\"level\":\"error\",\"msg\":\"not deleting files as there were IO errors\",\"object\":\"Local file system at /x\",\"objectType\":\"*local.Fs\"}"}) unknown.read(l);
  require(!unknown.canCleanAnyway(),"an error of an unknown kind blocks deletion");
  require(TransferReport.kindOf("Failed to copy: mkdir /storage/1234-50C9/a/b💛 [AI]: invalid argument","*local.Object").equals(TransferReport.kindOf("Failed to copy: mkdir /storage/1234-50C9/c🤍: invalid argument","*local.Object")),"messages that differ only in the path count as one kind");
  File src=new File(root,"safe-src"), dst=new File(root,"safe-dst"), locked=new File(src,"locked");
  file("safe-src/a.txt",5,31);file("safe-src/locked/b.txt",5,32);file("safe-dst/locked/b.txt",5,32);File extra=file("safe-dst/extra.txt",5,33);
  require(locked.setExecutable(false,false) && locked.setReadable(false,false),"source folder made unreadable");
  try {
   String id=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(30000);
   org.json.JSONObject res=row(id).getJSONObject("result");
   report.append("LOCKED SOURCE: ").append(res.toString()).append('\n');
   require(res.getBoolean("unsafeErrors") && res.getBoolean("deletesSkipped") && !res.getBoolean("deletedAnyway") && extra.exists() && new File(dst,"locked/b.txt").exists(),"with an unreadable source folder nothing is deleted, not even files under it");
                                                                                                                       
   org.json.JSONObject why=res.optJSONObject("unsafeReason");
   require(why!=null && why.getString("msg").contains("failed to open directory") && why.getString("objectType").equals("string"),"the record names the error that blocked deletion");
   File rep=tw.jason.rclone.ReportExport.export(c,id);
   String text=new String(read(rep),StandardCharsets.UTF_8);
   report.append("REPORT FILE: ").append(rep.getName()).append(' ').append(rep.length()).append(" bytes\n");
   require(text.contains("擋住刪除的第一個錯誤：string | locked | failed to open directory") && text.contains("== 錯誤種類") && text.contains(" 次｜string | failed to open directory") && text.contains("\"record\""),"the exported report shows the blocking error, the error kinds and the raw data");
   require(rep.delete(),"report file removed after the check");
  } finally { locked.setReadable(true,false); locked.setExecutable(true,false); }
 }
                                                                                                       
 private void testDirectoryCountCleanup() throws Exception {
  File src=new File(root,"count-src"),dst=new File(root,"count-dst"),locked=new File(src,"locked");
  require(src.mkdirs() && dst.mkdirs(),"directory-count fixture roots");
  for(int i=0;i<3074;i++) {
   String n=String.format(java.util.Locale.ROOT,"folder-%04d",i);
   if(!new File(src,n).mkdir() || !new File(dst,n).mkdir()) throw new IOException("count fixture directory");
  }
  file("count-src/locked/keep.txt",17,71);file("count-dst/locked/keep.txt",17,71);
  File untouched=file("count-dst/extra-file.txt",19,72);
  for(int i=0;i<191;i++) if(!new File(dst,"only-target-"+i).mkdir()) throw new IOException("extra fixture directory");
  File outside=file("count-outside/keep.txt",37,78);
  File link=new File(dst,"outside-link");android.system.Os.symlink(outside.getParentFile().toString(),link.toString());
  try(java.nio.file.DirectoryStream<java.nio.file.Path> provider=java.nio.file.Files.newDirectoryStream(dst.toPath())) {report.append("DIRECTORY PROVIDER: ").append(provider.getClass().getName()).append('\n');}
  require(directDirectories(src)==3075 && directDirectories(dst)==3266,"fixture reproduces 3075 source and 3266 target folders");
  android.system.Os.chmod(locked.toString(),0000);
  try {
   String id=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(180000);
   org.json.JSONObject result=row(id).getJSONObject("result");
   report.append("DIRECTORY COUNT RECOVERY: ").append(result).append('\n');
   require(result.getBoolean("unsafeErrors") && !row(id).getString("state").equals("完成"),"unreadable source remains a failed sync");
   require(directDirectories(dst)==3075 && result.getLong("removedDirs")==191,"unrelated source error still removes all 191 absent empty folders and equalizes counts");
   org.json.JSONObject audit=result.getJSONObject("directoryAudit");
   require(audit.getLong("sourceTopDirs")==3075 && audit.getLong("targetTopDirsBefore")==3266 && audit.getLong("targetTopDirsAfter")==3075,"audit separately counts source and target top-level directories");
   require(new File(dst,"locked/keep.txt").isFile() && untouched.isFile() && !result.getBoolean("deletedAnyway"),"unreadable branch and destination files remain protected");
   require(android.system.OsConstants.S_ISLNK(android.system.Os.lstat(link.toString()).st_mode) && outside.isFile(),"cleanup neither follows nor removes a destination symlink or outside data");

   String again=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(180000);
   org.json.JSONObject second=row(again).getJSONObject("result");
   require(directDirectories(dst)==3075 && second.getLong("removedDirs")==0 && second.getLong("deleted")==0,"second sync keeps the same folder count and performs no further deletion");
  } finally { android.system.Os.chmod(locked.toString(),0700); }
 }
 private void testNestedDirectoryCleanup() throws Exception {
  File card=null;
  for(android.os.storage.StorageVolume v:c.getSystemService(android.os.storage.StorageManager.class).getStorageVolumes())
   if(v.isRemovable() && v.getDirectory()!=null && v.getDirectory().canWrite()) card=v.getDirectory();
  require(card!=null,"a virtual memory card is available for nested cleanup regression");
  File src=new File(root,"nested-src"),dst=new File(card,"codex-directory-regression-"+System.currentTimeMillis());
  file("nested-src/q?x/a.txt",21,73);file("nested-src/normal/keep.txt",23,74);file("nested-src/too_long/bad\001name.txt",11,79);
  require(new File(src,"shared-empty").mkdirs() && new File(dst,"shared-empty/extra/inner").mkdirs(),"source empty folder and extra nested target folders prepared");
  try {
   String id=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(45000);
   org.json.JSONObject result=row(id).getJSONObject("result");
   report.append("NESTED DIRECTORY RECOVERY: ").append(result).append('\n');
   require(result.getLong("fileErrors")>0 && !result.getBoolean("unsafeErrors"),"unsupported card name triggers only a single-file error");
   require(new File(dst,"shared-empty").isDirectory() && !new File(dst,"shared-empty/extra").exists(),"source empty parent stays while its absent target-only descendants are removed");
   require(result.getLong("removedDirs")==2 && equal(new File(src,"normal/keep.txt"),new File(dst,"normal/keep.txt")) && new File(dst,"q\uF025x/a.txt").isFile(),"both nested folders are counted, SFM q?x succeeds, and normal file contents stay exact");
   require(result.getJSONObject("directoryAudit").getJSONArray("keptDetails").toString().contains("來源有同名項目"),"audit explains why the source's shared empty folder is retained");
   String again=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(45000);
   org.json.JSONObject second=row(again).getJSONObject("result");
   require(second.getLong("removedDirs")==0 && second.getLong("added")==0 && second.getLong("deleted")==0,"repeat nested-card sync changes neither names nor contents");
  } finally { remove(dst); }
 }
                                                                                                                  
 private void testRemoteDirectoryCleanup() throws Exception {
  File src=new File(root,"remote-directory-src"),dst=new File(root,"remote-directory-dst"),locked=new File(src,"locked");
  File keep=file("remote-directory-src/normal/keep.txt",31,75);
  file("remote-directory-src/locked/keep.txt",33,76);file("remote-directory-dst/locked/keep.txt",33,76);
  File protectedFile=file("remote-directory-dst/only-target.txt",35,77);
  require(new File(src,"shared-empty").mkdirs() && new File(dst,"shared-empty/extra").mkdirs() && new File(dst,"extra/inner").mkdirs(),"remote cleanup fixture includes a shared empty parent");
  require(run("config","create","codex_directory_json","local","hashes","none","--non-interactive").code==0,"local-backed remote configured for deterministic JSON listing errors");
  android.system.Os.chmod(locked.toString(),0000);
  try {
   String id=TransferService.enqueue(c,"codex_directory_json:"+src,dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(120000);
   org.json.JSONObject result=row(id).getJSONObject("result");
   report.append("REMOTE JSON DIRECTORY RECOVERY: ").append(result).append('\n');
   require(result.getBoolean("unsafeErrors") && !result.getBoolean("deletedAnyway"),"remote JSON source read errors still block file deletion");
   require(!new File(dst,"extra").exists() && !new File(dst,"shared-empty/extra").exists() && new File(dst,"shared-empty").isDirectory() && result.getLong("removedDirs")==3,"remote JSON parent listings permit only the three confirmed extra empty directories");
   require(protectedFile.isFile() && new File(dst,"locked/keep.txt").isFile() && equal(keep,new File(dst,"normal/keep.txt")),"JSON source failure protects its branch and leaves normal copied bytes exact");
   File exported=tw.jason.rclone.ReportExport.export(c,id);
   String text=new String(read(exported),StandardCharsets.UTF_8);
   require(text.contains("另已清理空資料夾") && text.contains("擋住刪除的第一個錯誤"),"report distinguishes independent directory cleanup from blocked file deletion");
   require(exported.delete(),"remote regression report removed");
  } finally { android.system.Os.chmod(locked.toString(),0700); }
 }
                                                                                                        
 private void testUpgradeDirectoryCleanup(boolean seed) throws Exception {
  File base=new File(c.getFilesDir(),"directory-upgrade-fixture"),src=new File(base,"src"),dst=new File(base,"dst"),locked=new File(src,"locked");
  if(seed) {
   require(!base.exists(),"upgrade fixture starts outside existing user data");
   require(new File(src,"shared-empty").mkdirs() && new File(dst,"shared-empty/extra").mkdirs() && new File(dst,"extra/inner").mkdirs(),"old version upgrade folders prepared");
   write(new File(locked,"keep.txt"),"same bytes".getBytes(StandardCharsets.UTF_8));
   write(new File(dst,"locked/keep.txt"),read(new File(locked,"keep.txt")));
   require(prefs.edit().putString("directoryUpgradeSentinel","0.7.4").commit(),"old-version preference recorded");
  } else {
   require(base.isDirectory() && prefs.getString("directoryUpgradeSentinel","").equals("0.7.4"),"installing the new APK preserved old private files and preferences");
   require(new File(dst,"extra/inner").isDirectory() && new File(dst,"shared-empty/extra").isDirectory(),"old version's unremoved target folders survived the APK upgrade");
  }
  android.system.Os.chmod(locked.toString(),0000);
  try {
   String id=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(45000);
   org.json.JSONObject result=row(id).getJSONObject("result");
   report.append(seed?"UPGRADE OLD VERSION: ":"UPGRADE NEW VERSION: ").append(result).append('\n');
   if(seed) require(new File(dst,"extra/inner").isDirectory() && result.getLong("removedDirs")==0,"actual old APK leaves the extra folders after a source error");
   else {
    require(directDirectories(dst)==directDirectories(src) && !new File(dst,"extra").exists() && !new File(dst,"shared-empty/extra").exists() && result.getLong("removedDirs")==3,"new APK repairs the same old target data and equalizes folder counts");
    require(new File(dst,"locked/keep.txt").isFile() && result.getBoolean("unsafeErrors") && !result.getBoolean("deletedAnyway"),"upgrade repair still preserves unreadable branch files and failure status");
   }
  } finally { android.system.Os.chmod(locked.toString(),0700);if(!seed){remove(base);prefs.edit().remove("directoryUpgradeSentinel").commit();} }
 }
 private static int directDirectories(File base) throws IOException {
  File[] children=base.listFiles();if(children==null)throw new IOException("count directory listing");
  int n=0;for(File child:children)if(java.nio.file.Files.isDirectory(child.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))n++;
  return n;
 }
 private static String tree(File f){StringBuilder b=new StringBuilder();File[] fs=f.listFiles();if(fs==null)return "";Arrays.sort(fs);for(File x:fs){b.append(x.getName()).append(x.isDirectory()?"/":":"+x.length()).append(';');if(x.isDirectory())b.append(tree(x));}return b.toString();}
    
                                                                                                               
                                                                                                                   
                                                                                                                 
                                                                                                               
                                                                                                                    
                                                                                                       
    
 private void testNasUpgrade() throws Exception {
  File conf=nasTestConfig();
  require(conf.isFile(),"NAS test remote supplied");
  File card=null;
  for(android.os.storage.StorageVolume v:c.getSystemService(android.os.storage.StorageManager.class).getStorageVolumes())
   if(v.isRemovable() && v.getDirectory()!=null && v.getDirectory().canWrite()) card=v.getDirectory();
  require(card!=null,"a virtual memory card is available");
  File base=new File(card,"nas-upgrade-"+System.currentTimeMillis()),phone=new File(base,"phone"),tablet=new File(base,"tablet");
  String nas="example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/up";
  String smbOld="Slash,LtGt,DoubleQuote,Colon,Question,Asterisk,Pipe,BackSlash,Ctl,RightSpace,RightPeriod,InvalidUtf8,Dot";
  String localOld="Slash,InvalidUtf8,Dot";
  String[] names={"sample046-[sample015sample016sample017sample018sample019sample020] sample021sample022sample023sample024sample025sample026sample027〜sample028sample029sample004sample005sample006sample026sample003sample030sample031sample032sample033sample034sample035sample036sample037sample028sample038sample039sample031sample040？〜 [sample041sample042sample043sample044] [DLsample045]/01.jpg",
   "sample046-[sample015sample016sample017sample018sample019sample020] sample021sample022sample023sample024sample025sample026sample027〜sample028sample029sample004sample005sample006sample026sample003sample030sample031sample032sample033sample034sample035sample036sample037sample028sample038sample039sample031sample040？〜 [sample041sample042sample043sample044] [DLsample045]/02.jpg",
   "sample065-[P：P (sample028sample047sample032sample048)] sample049sample050sample025sample037sample051sample052sample053sample054sample055sample056sample026sample057sample058sample059sample033sample053sample030sample060sample061 [sample062sample063sample064] [DLsample045]/a.jpg",
   "sample096-[sample066sample067sample068sample069] sample034sample068sample049sample037sample027sample070sample071sample072sample073sample074sample075sample026sample076sample077sample078sample079sample080sample081sample082sample037sample0612｜sample083sample084sample085sample086sample087sample088sample089sample090sample091sample085sample092sample093sample094sample0952/b.jpg",
   "sample097-(C97) (sample012／sample013)/c.jpg","C‛？D/d.jpg","normal/sub/e.jpg"};
  write(config,(new String(read(config),StandardCharsets.UTF_8)+"\n"+new String(read(conf),StandardCharsets.UTF_8)+"\n").getBytes(StandardCharsets.UTF_8));
  try {
   for(int i=0;i<names.length;i++){byte[] b=new byte[3000+i];new Random(90+i).nextBytes(b);write(new File(phone,names[i]),b);}
   java.util.TreeSet<String> want=localNames(phone);
                                                                       
   Rclone.Result up=run("sync",phone.toString(),nas,"--smb-encoding",smbOld,"--local-encoding",localOld);
                                                                                                                                
   report.append("OLD UPLOAD: code=").append(up.code).append(' ').append(up.err.replace('\n',' ')).append('\n');
                                                                                                                       
   for(String n:names) if(!n.startsWith("C\u201B")) write(new File(tablet,n.replace("？","\u201B？").replace("：","\u201B：").replace("｜","\u201B｜")),read(new File(phone,n)));
   java.util.TreeSet<String> nasOld=nasNames(nas),tabOld=localNames(tablet);
   report.append("NAS BEFORE: ").append(nasOld).append('\n').append("CARD2 BEFORE: ").append(tabOld).append('\n');
   require(!nasOld.equals(want) && !tabOld.equals(want) && nasOld.toString().contains("sample031sample040‛？") && tabOld.toString().contains("sample031sample040‛？"),"before 0.8.3 the NAS and the second card hold the ‛ names, like Jason's devices");
   String id=TransferService.enqueue(c,phone.toString(),nas,true,false,true,TransferService.MIRROR);waitIdle(300000);
   org.json.JSONObject r1=row(id).getJSONObject("result");
   report.append("PHONE->NAS: ").append(row(id).getString("state")).append(' ').append(r1).append('\n');
   java.util.TreeSet<String> nasNew=nasNames(nas);
   report.append("NAS AFTER: ").append(nasNew).append('\n');
   require(row(id).getString("state").startsWith("完成") && r1.getLong("fileErrors")==0,"0.8.3 phone-card to NAS sync finishes without errors");
   require(nasNew.equals(want),"the NAS now holds exactly the phone card's names: the ‛ folders are gone and the right ones added");
   String id2=TransferService.enqueue(c,phone.toString(),nas,true,false,true,TransferService.MIRROR);waitIdle(300000);
   org.json.JSONObject r2=row(id2).getJSONObject("result");
   require(r2.getLong("added")+r2.getLong("replaced")+r2.getLong("deleted")+r2.getLong("removedDirs")==0,"the second phone-card to NAS sync changes nothing");
   String id3=TransferService.enqueue(c,nas,tablet.toString(),true,false,true,TransferService.MIRROR);waitIdle(300000);
   org.json.JSONObject r3=row(id3).getJSONObject("result");
   report.append("NAS->CARD2: ").append(row(id3).getString("state")).append(' ').append(r3).append('\n');
   java.util.TreeSet<String> tabNew=localNames(tablet);
   report.append("CARD2 AFTER: ").append(tabNew).append('\n');
   require(row(id3).getString("state").startsWith("完成") && r3.getLong("fileErrors")==0 && tabNew.equals(want),"the second card now holds exactly the phone card's names");
   boolean same=true;for(String n:names) same&=equal(new File(phone,n),new File(tablet,n));
   require(same,"every file on the second card has the phone card's exact content");
   String id4=TransferService.enqueue(c,nas,tablet.toString(),true,false,true,TransferService.MIRROR);waitIdle(300000);
   org.json.JSONObject r4=row(id4).getJSONObject("result");
   require(r4.getLong("added")+r4.getLong("replaced")+r4.getLong("deleted")+r4.getLong("removedDirs")==0,"the second NAS to card sync changes nothing");
                                                                                                                
                                                                                                                   
                                                                                                                  
                                                                                                            
   File phone2=new File("/sdcard/Download/nasup-trail-"+System.currentTimeMillis()),tablet2=new File(base,"tablet2");
   String nas2=nas+"2";
   try {
    String gallery="sample011-sample001sample002sample003sample004sample005sample006 sample007sample008sample001sample002sample003sample004sample005sample006_2026sample0091sample007sample010_sample014.";
    for(int i=0;i<3;i++){byte[] b=new byte[2000+i];new Random(70+i).nextBytes(b);write(new File(phone2,gallery+"/0000000"+i+".webp"),b);}
    write(new File(phone2,"plain/x.jpg"),"x".getBytes(StandardCharsets.UTF_8));
    write(new File(phone2,"sp /s.jpg"),"s".getBytes(StandardCharsets.UTF_8));
    write(new File(phone2,"outer./inner /file.txt"),"nested".getBytes(StandardCharsets.UTF_8));
    Rclone.Result seedNas=run("copy",phone2.toString(),NamePolicy.toStandardPath(nas2));
    report.append("TRAIL SEED NAS: code=").append(seedNas.code).append('\n');
    java.util.TreeSet<String> nas2Old=nasNames(nas2);
    report.append("TRAIL NAS BEFORE: ").append(nas2Old).append('\n');
    require(nas2Old.toString().contains("~") && !nas2Old.toString().contains("generated."),"a NAS folder ending in a period is listed under a substitute name, as on Jason's NAS");
    Rclone.Result seedTab=run("sync",nas2,tablet2.toString(),"--smb-encoding",smbOld,"--local-encoding",localOld);
    java.util.TreeSet<String> tab2Old=localNames(tablet2);
    report.append("TRAIL CARD2 BEFORE: code=").append(seedTab.code).append(' ').append(tab2Old).append('\n');
    require(tab2Old.toString().contains("~"),"the second card holds the substitute-name folder, as on Jason's tablet");
    java.util.TreeSet<String> want2=new java.util.TreeSet<>();
    NamePolicy.Plan trailPlan=NamePolicy.plan(c,phone2.toString(),nas2);
    for(String n:localNames(phone2)) want2.add(trailPlan.transformPath(n));
                                                                                                                
                                                                                                                      
    NamePolicy.setPhoneStorageCapsForTests(true,true);
    String t1=TransferService.enqueue(c,phone2.toString(),nas2,true,false,true,TransferService.MIRROR);waitIdle(300000);
    org.json.JSONObject q1=row(t1).getJSONObject("result");
    java.util.TreeSet<String> nas2New=nasNames(nas2);
    report.append("TRAIL PHONE->NAS: ").append(row(t1).getString("state")).append(' ').append(q1).append('\n').append("TRAIL NAS AFTER: ").append(nas2New).append('\n');
    require(row(t1).getString("state").startsWith("完成") && q1.getLong("fileErrors")==0 && nas2New.equals(want2),"even with a wrong belief about the source, the NAS holds the folders under Mac-compatible names (period and space shown as such in Finder) and the substitute-name folders are gone");
    require(q1.getLong("added")==localNames(phone2).size()-1 && q1.getLong("replaced")==0,"legacy NAS aliases are replaced by one correctly named upload, without an extra scan");
    String t2=TransferService.enqueue(c,phone2.toString(),nas2,true,false,true,TransferService.MIRROR);waitIdle(300000);
    org.json.JSONObject q2=row(t2).getJSONObject("result");
    report.append("TRAIL SECOND PHONE->NAS: ").append(q2).append(" details=").append(TransferService.details(c,t2)).append("\n");
    require(q2.getLong("added")+q2.getLong("replaced")+q2.getLong("deleted")+q2.getLong("removedDirs")+q2.getLong("moved")+q2.getLong("timeOnly")+q2.getLong("converted")==0 && nasNames(nas2).equals(want2),"a second sync changes nothing and loses nothing");
    NamePolicy.setPhoneStorageCapsForTests(null,null);
    String t3=TransferService.enqueue(c,nas2,tablet2.toString(),true,false,true,TransferService.MIRROR);waitIdle(300000);
    org.json.JSONObject q3=row(t3).getJSONObject("result");
    java.util.TreeSet<String> tab2New=localNames(tablet2);
    report.append("TRAIL NAS->CARD2: ").append(row(t3).getString("state")).append(' ').append(q3).append('\n').append("TRAIL CARD2 AFTER: ").append(tab2New).append('\n');
    require(row(t3).getString("state").startsWith("完成") && q3.getLong("fileErrors")==0 && tab2New.equals(want2),"the second card drops the substitute-name folder and holds the same name as the NAS");
    for(String n:localNames(phone2)) require(equal(new File(phone2,n),new File(tablet2,trailPlan.transformPath(n))),"trailing-name gallery and nested NAS migration retain SHA-256: "+n);
    String t4=TransferService.enqueue(c,nas2,tablet2.toString(),true,false,true,TransferService.MIRROR);waitIdle(300000);
    org.json.JSONObject q4=row(t4).getJSONObject("result");
    require(q4.getLong("added")+q4.getLong("replaced")+q4.getLong("deleted")+q4.getLong("removedDirs")+q4.getLong("moved")+q4.getLong("timeOnly")+q4.getLong("converted")==0,"a second NAS to card sync changes nothing");
    require(run("purge",nas2).code==0,"remove only synthetic NAS gallery to simulate the reported loss");
    remove(tablet2);
    String restore=TransferService.enqueue(c,phone2.toString(),nas2,true,false,true,TransferService.MIRROR);waitIdle(300000);
    require(row(restore).getString("state").startsWith("完成") && row(restore).getJSONObject("result").getLong("added")==localNames(phone2).size() && nasNames(nas2).equals(want2),"a missing NAS gallery is rebuilt completely from the retained phone source");
    String restoreDown=TransferService.enqueue(c,nas2,tablet2.toString(),true,false,true,TransferService.MIRROR);waitIdle(300000);
    require(row(restoreDown).getString("state").startsWith("完成") && localNames(tablet2).equals(want2),"a missing tablet gallery is rebuilt from the repaired NAS");
    for(String n:localNames(phone2))require(equal(new File(phone2,n),new File(tablet2,trailPlan.transformPath(n))),"rebuilt gallery SHA-256 exact: "+n);
   } finally { run("purge",NamePolicy.toStandardPath(nas2)); remove(phone2); }
  } finally {
   run("purge",NamePolicy.toStandardPath(nas));
   remove(base);
   conf.delete();
  }
 }

                                                                                                      
 private void testNameSafety() throws Exception {
  File card=writableCard();require(card!=null,"name checks have a writable virtual card");
  String[][] pairs={{"a?.txt","a\uF025.txt"},{"folder./one.txt","folder\uF029/two.txt"},{"Case.txt","case.txt"},{"C‛:a?.txt","C‛:a\uF025.txt"},{"é.txt","e\u0301.txt"}};
  for(int k=0;k<pairs.length;k++) {
   File src=new File(root,"collision-"+k),dst=new File(card,"codex-collision-"+System.nanoTime());
   try {
    write(new File(src,pairs[k][0]),new byte[]{1});write(new File(src,pairs[k][1]),new byte[]{2});
    String before=tree(src);String id=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(90000);
    org.json.JSONObject q=row(id).getJSONObject("result");
    report.append("COLLISION ").append(k).append(": ").append(q).append('\n');
    require(row(id).getString("state").startsWith("完成") && q.getLong("skipped")==1 && q.getLong("fileErrors")==0,"engine duplicate is a reported skip: "+k);
    require(localNames(dst).size()==1 && tree(src).equals(before),"collision copies one item and keeps both sources: "+k);
    String again=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(90000);assertNoChanges(again,"second collision sync "+k);
   } finally {remove(src);remove(dst);}
  }
  TransferReport trailing=new TransferReport();trailing.read("{\"level\":\"info\",\"msg\":\"Copied (new) to: x \",\"size\":1,\"object\":\"x\uF028\"}");
  require(trailing.details().getJSONObject("lists").getJSONArray("added").getJSONArray(0).getString(0).equals("x "),"report keeps trailing space");
  File src=new File(root,"case-src"),dst=new File(card,"codex-case-"+System.nanoTime());
  try {
   write(new File(src,"lower.txt"),new byte[]{7});write(new File(dst,"LOWER.txt"),new byte[]{7});
   String id=TransferService.enqueue(c,src.toString(),dst.toString(),true,false,true,TransferService.MIRROR);waitIdle(90000);
   require(Arrays.asList(dst.list()).equals(Collections.singletonList("LOWER.txt")) && equal(new File(src,"lower.txt"),new File(dst,"LOWER.txt")),"ASCII case-only sync preserves destination spelling and content");assertNoChanges(id,"case-only sync");
   SyncCompare.Result cmp=new SyncCompare().run(c,src.toString(),dst.toString(),true,null);require(cmp.problem==null && cmp.totals.changes()==0,"case-insensitive preview also leaves the destination unchanged");
  } finally {remove(dst);}
  for(File dest:new File[]{root,new File("/sdcard/Download"),card}) {
   File probe=new File(dest,"codex-name-probe-"+System.nanoTime());require(probe.mkdirs(),"storage capability fixture");
   try {write(new File(probe,"a"),new byte[]{1});write(new File(probe,"é"),new byte[]{2});
    report.append("STORAGE NAME CAPABILITY ").append(dest).append(" caseInsensitive=").append(new File(probe,"A").exists()).append(" unicodeEquivalent=").append(new File(probe,"e\u0301").exists()).append('\n');
   } finally {remove(probe);}
  }
 }

                                                                                                              
 private List<String> fastForwardArgs(){ArrayList<String> a=new ArrayList<>();for(String r:new String[]{"all,replace=\":","all,replace=*:","all,replace=<:","all,replace=>:","all,replace=?:","all,replace=\\:","all,replace=|:","all,replace=‛:*","all,replace=：:?","all,replace=．:|","all,replace=␠:\"","all,replace=␀:<","all,encoder=Colon,RightSpace,RightPeriod","all,replace=：:","all,replace=␠:","all,replace=．:","all,replace=?:：","all,replace=|:．","all,replace=\":␠","all,replace=<:␀","all,replace=*:‛"}){a.add("--name-transform");a.add(r);}return a;}
 private void testFastNames()throws Exception {
  java.lang.reflect.Constructor<NamePolicy.Plan> ctor=NamePolicy.Plan.class.getDeclaredConstructor(NamePolicy.Caps.class,NamePolicy.Caps.class);ctor.setAccessible(true);
  NamePolicy.Caps raw=new NamePolicy.Caps(true,false,false,false,"test raw"),restricted=new NamePolicy.Caps(true,true,true,false,"test restricted");
  NamePolicy.Plan fwd=ctor.newInstance(raw,restricted),rev=ctor.newInstance(restricted,raw);
  File src=new File(root,"fast-src"),dst=new File(root,"fast-mapped"),back=new File(root,"fast-back");
  String[] cases={"plain.txt","a?b.txt","a:b.txt","tail.","tail ","two..","two  ","mixed. ","mixed .","a‛b.txt","‛","‛‛","a‛:b?.txt","全形？：｜／．‛.txt","middle．x","middle␠x","：","．","␠","␀","‛␀","␁","‛␁","␡","a\\b.txt","all_\"*<>|?.txt","literal.txt","literalmid","literalmid","nested?/tail./file:1.txt"};java.util.TreeSet<String>want=new java.util.TreeSet<>(),wantBack=new java.util.TreeSet<>();
  for(int i=0;i<cases.length;i++){String rel="c"+i+"/"+cases[i];write(new File(src,rel),new byte[]{(byte)i,11,22});want.add(fwd.transformPath(rel));wantBack.add(rev.transformPath(fwd.transformPath(rel)));}
  ArrayList<String>a=new ArrayList<>(Arrays.asList("copy","--stats","0"));a.addAll(fastForwardArgs());Collections.addAll(a,"--",src.toString(),dst.toString());
  Rclone.Result r=Rclone.run(c,a.toArray(new String[0]));report.append("FAST FORWARD: ").append(r.code).append(' ').append(r.err).append('\n');require(r.code==0 && localNames(dst).equals(want),"fast flags preserve exactly the established forward filename policy");
  a=new ArrayList<>(Arrays.asList("copy","--stats","0"));a.addAll(rev.transformArgs());Collections.addAll(a,"--",dst.toString(),back.toString());r=Rclone.run(c,a.toArray(new String[0]));
  require(r.code==0 && localNames(back).equals(wantBack),"existing reverse rules read fast forward names exactly");
  for(int i=0;i<cases.length;i++){String rel="c"+i+"/"+cases[i];require(equal(new File(src,rel),new File(back,rev.transformPath(fwd.transformPath(rel)))),"fast name roundtrip contents "+i);}
 }
 private void testPerformance(String mode) throws Exception {
  if(mode.equals("perfCpu")) {
   String[] paths=new String[100];for(int i=0;i<100;i++)paths[i]="d"+i+"/f00000.txt";
   long sum=0,t=System.nanoTime();for(int i=0;i<100000;i++)sum+=SystemClock.elapsedRealtime()&1;
   report.append("CPU MICRO: elapsedRealtime100kMs=").append((System.nanoTime()-t)/1000000).append('\n');
   t=System.nanoTime();for(int i=0;i<100000;i++)sum+=NamePolicy.fromStandardPath(paths[i%100]).length();
   report.append("CPU MICRO: standardDecode100kMs=").append((System.nanoTime()-t)/1000000).append(" guard=").append(sum).append('\n');return;
  }
  File conf=nasTestConfig();require(conf.isFile(),"NAS performance config supplied");
  if(!new String(read(config),StandardCharsets.UTF_8).contains("[example-nas]")) write(config,(new String(read(config),StandardCharsets.UTF_8)+"\n"+new String(read(conf),StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
  File base=new File(c.getFilesDir(),"codex-perf087"),src=new File(base,"source"),meta=new File(base,"fixture.json");
  if(mode.equals("perfSeed")) {
   require(!base.exists(),"performance fixture is newly owned");File card=writableCard();require(card!=null,"performance virtual card available");
   require(src.mkdirs(),"performance source made");
   String tag="codex-087-perf-"+System.currentTimeMillis();String nas="example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/"+tag;
   String target=new File(card,tag).toString();org.json.JSONObject spec=new org.json.JSONObject().put("nas",nas).put("card",target).put("count",30000);
   write(meta,spec.toString().getBytes(StandardCharsets.UTF_8));
   for(int i=0;i<30000;i++){File f=new File(src,String.format(Locale.ROOT,"d%03d/f%05d.txt",i/300,i));write(f,new byte[]{(byte)i,(byte)(i>>>8),1,2,3,4,5,6});requireTime(f.setLastModified(1700000000000L));}
   for(String dst:new String[]{nas,target})require(Rclone.run(c,1800,"copy",src.toString(),dst,"--stats","0","--transfers","16","--checkers","8","--retries","1").code==0,"seed 30000 files: "+(dst.equals(nas)?"NAS":"card"));
   report.append("PERF FIXTURE: ").append(spec).append('\n');
  } else {
   require(meta.isFile(),"performance fixture survives APK update");org.json.JSONObject spec=new org.json.JSONObject(new String(read(meta),StandardCharsets.UTF_8));
   if(mode.equals("perfResume")) {
    require(localNames(src).size()==30000,"retained local fixture has exactly 30000 files");
    spec.put("nas","example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/perf");
    write(meta,spec.toString().getBytes(StandardCharsets.UTF_8));assertNasTestScope(spec.getString("nas"));
    for(String dst:new String[]{spec.getString("nas"),spec.getString("card")})require(Rclone.run(c,3600,"sync",src.toString(),dst,"--delete-after","--stats","0","--transfers","16","--checkers","8","--retries","1").code==0,"prepare consistent authorised performance fixture: "+(dst.equals(spec.getString("nas"))?"NAS":"card"));
    report.append("PERF FIXTURE: ").append(spec).append('\n');return;
   }
   assertNasTestScope(spec.getString("nas"));

   if(mode.equals("perfNasClean")) {require(run("purge",spec.getString("nas")).code==0,"performance NAS fixture removed");report.append("LOCAL FIXTURES: retained only until the owned temporary AVD is deleted by android-shared\n");return;}
   if(mode.equals("perfClean")) {require(run("purge",spec.getString("nas")).code==0,"performance NAS fixture removed");remove(new File(spec.getString("card")));remove(base);return;}
   require(localNames(src).size()==30000,"performance source has exactly 30000 files");
   for(String kind:new String[]{"nas","card"}) {
    String dst=spec.getString(kind),source=kind.equals("card")?spec.getString("nas"):src.toString();
    for(int sample=0;sample<3;sample++) {
     long started=SystemClock.elapsedRealtime(),cpuStarted=android.os.Process.getElapsedCpuTime();org.json.JSONObject q;
     if(mode.startsWith("perfRaw")) {
      ArrayList<String> args=new ArrayList<>(Arrays.asList("sync","--delete-after","--create-empty-src-dirs","--transfers","4","--checkers","8","--stats","1s","--stats-one-line","--use-json-log","--stats-log-level","NOTICE","-v","--combined","-","--retries","1","--low-level-retries","3","--contimeout","15s","--timeout","60s"));
      if(kind.equals("card"))Collections.addAll(args,"--modify-window","2s");
      if(!mode.equals("perfRaw")) {
       NamePolicy.Plan named=NamePolicy.plan(c,source,dst);
       if(mode.equals("perfRawFast"))args.addAll(fastForwardArgs());
       if(mode.equals("perfRawTransform") || mode.equals("perfRawAll"))args.addAll(named.transformArgs());
       if(mode.equals("perfRawFilter") || mode.equals("perfRawAll") || mode.equals("perfRawFast"))args.addAll(named.excludeArgs());
       if((mode.equals("perfRawAll") || mode.equals("perfRawFast")) && kind.equals("card"))args.add("--ignore-case-sync");
      }
      Collections.addAll(args,"--",source,dst);
      report.append("PERF FLAGS: ").append(mode).append(" ").append(args).append('\n');java.lang.Process process=Rclone.start(c,args);TransferReport tr=new TransferReport();try(BufferedReader in=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8))){String line;while((line=in.readLine())!=null)tr.read(line);}require(process.waitFor()==0,"raw baseline exits successfully");q=tr.summary();
     } else {String id=TransferService.enqueue(c,source,dst,true,false,true,TransferService.MIRROR);
      if(mode.equals("perfNoNotice")) {
       java.lang.reflect.Field single=TransferService.class.getDeclaredField("instance");single.setAccessible(true);Object svc=null;long until=SystemClock.elapsedRealtime()+5000;
       while(svc==null && SystemClock.elapsedRealtime()<until){svc=single.get(null);if(svc==null)SystemClock.sleep(5);}
       if(svc!=null){java.lang.reflect.Field tick=TransferService.class.getDeclaredField("lastNotice");tick.setAccessible(true);tick.setLong(svc,SystemClock.elapsedRealtime()+3600000);}
      }
      waitIdle(600000);assertNoChanges(id,"performance no-change sample");q=row(id).getJSONObject("result");}
     long elapsed=SystemClock.elapsedRealtime()-started;
     require(q.getLong("added")+q.getLong("replaced")+q.getLong("deleted")+q.getLong("moved")+q.getLong("removedDirs")==0,"timed pass has no file changes");
     String version=c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName;
     report.append("PERF SAMPLE: ").append(new org.json.JSONObject().put("version",version).put("mode",mode).put("destination",kind).put("direction",kind.equals("card")?"nas-to-card":"private-to-nas").put("sample",sample).put("files",30000).put("elapsedMs",elapsed).put("appCpuMs",android.os.Process.getElapsedCpuTime()-cpuStarted).put("result",q)).append('\n');
    }
   }
  }
 }
 private void requireTime(boolean ok)throws IOException{if(!ok)throw new IOException("fixture timestamp");}

 private File writableCard() {
  for(android.os.storage.StorageVolume v:c.getSystemService(android.os.storage.StorageManager.class).getStorageVolumes())
   if(v.isRemovable() && v.getDirectory()!=null && v.getDirectory().canWrite()) return v.getDirectory();
  return null;
 }
 private File nasTestConfig(){File f=new File(c.getFilesDir(),"nas-no-scan-test.conf");return f.isFile()?f:new File("/sdcard/Download/nas-test.conf");}
 private void assertNoChanges(String id,String label) throws Exception {
  org.json.JSONObject q=row(id).getJSONObject("result");
  require(row(id).getString("state").startsWith("完成") && q.getLong("added")+q.getLong("replaced")+q.getLong("deleted")+q.getLong("removedDirs")+q.getLong("moved")+q.getLong("timeOnly")+q.getLong("converted")==0,label+" changes nothing");
 }

 private void testNasBoundaries() throws Exception {
  File conf=nasTestConfig();require(conf.isFile(),"NAS config supplied for boundary tests");
  write(config,(new String(read(config),StandardCharsets.UTF_8)+"\n"+new String(read(conf),StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
  String nas="example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/codex-boundaries";
  try {
   File control=new File(root,"nas-control-src");
   write(new File(control,"bad\u0001dir/skip.txt"),new byte[]{1});write(new File(control,"bad\u0001file.txt"),new byte[]{2});write(new File(control,"ordinary.txt"),new byte[]{3});
   String cid=TransferService.enqueue(c,control.toString(),nas,true,false,true,TransferService.MIRROR);waitIdle(120000);
   org.json.JSONObject cq=row(cid).getJSONObject("result");
   require(row(cid).getString("state").startsWith("完成") && cq.getLong("skipped")==2 && !cq.getBoolean("cardNames") && nasNames(nas).equals(new java.util.TreeSet<>(Collections.singletonList("ordinary.txt"))),"NAS excludes control files and entire control directories without a memory-card warning");
   run("purge",nas);testNasAliasCases(nas);
   File single=new File(root,"single:a?.txt");write(single,new byte[]{4,5,6});
   String sid=TransferService.enqueue(c,single.toString(),nas+"/single:a?.txt",false,false,false,TransferService.COPY);waitIdle(90000);
   require(nasNames(nas).equals(new java.util.TreeSet<>(Collections.singletonList("single\uF022a\uF025.txt"))),"single-file colon and question mark map the full leaf without creating a NAS alias");
   run("purge",nas);
   File src=new File(root,"nas-special-src"),back=new File(root,"nas-special-back");
   String[] names={"half?colon:star*quote\"lt<gt>pipe|slash\\.txt","dot./space /x .txt","Case/file.txt","全形？：｜／‛/ok.txt","end.","end ","middle\uF029x.txt","middle\uF028x.txt","é.txt","i.txt","ß.txt","ss.txt"};
   for(String name:names)write(new File(src,name),new byte[]{4,5,6});
   String id=TransferService.enqueue(c,src.toString(),nas,true,false,true,TransferService.MIRROR);waitIdle(120000);
   require(row(id).getString("state").startsWith("完成"),"all eight restricted punctuation and trailing characters upload to NAS safely");
   NamePolicy.Plan plan=NamePolicy.plan(c,src.toString(),nas);
   java.util.TreeSet<String> want=new java.util.TreeSet<>();for(String name:names)want.add(plan.transformPath(name));
   require(nasNames(nas).equals(want),"NAS lists every mapped filename bit-for-bit without mangled aliases");
   String again=TransferService.enqueue(c,src.toString(),nas,true,false,true,TransferService.MIRROR);waitIdle(120000);
   org.json.JSONObject q=row(again).getJSONObject("result");
   require(q.getLong("added")+q.getLong("replaced")+q.getLong("deleted")+q.getLong("removedDirs")==0,"second special-name NAS sync changes nothing");
   String down=TransferService.enqueue(c,nas,back.toString(),true,false,true,TransferService.MIRROR);waitIdle(120000);
   require(localNames(src).equals(localNames(back)),"NAS roundtrip restores exact UTF-8 names");
   for(String name:names)require(equal(new File(src,name),new File(back,name)),"NAS roundtrip SHA-256 exact: "+name);
  } finally {run("purge",nas);conf.delete();}
 }




                                                                                                              
 private void testNasMac() throws Exception {
  File conf=nasTestConfig();require(conf.isFile(),"NAS Mac view config supplied");
  write(config,(new String(read(config),StandardCharsets.UTF_8)+"\n"+new String(read(conf),StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
  String nas="example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/codex-mac-proof";
  File src=new File(root,"mac-source");
  String[] names={"period./dot.txt","space /space.txt","what?/q.txt","colon:/c.txt"};
  for(String name:names)write(new File(src,name),"mac-proof".getBytes(StandardCharsets.UTF_8));
  try {
   String id=TransferService.enqueue(c,src.toString(),nas,true,false,true,TransferService.MIRROR);waitIdle(120000);
   NamePolicy.Plan plan=NamePolicy.plan(c,src.toString(),nas);java.util.TreeSet<String> want=new java.util.TreeSet<>();for(String name:names)want.add(plan.transformPath(name));
   require(row(id).getString("state").startsWith("完成") && nasNames(nas).equals(want),"NAS Mac fixture uses the exact SFM mapping through the app");
  }finally{conf.delete();}
 }

 private void testNasAliases() throws Exception {
  File conf=nasTestConfig();require(conf.isFile(),"NAS alias test config supplied");
  write(config,(new String(read(config),StandardCharsets.UTF_8)+"\n"+new String(read(conf),StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
  String nas="example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/codex-alias";
  try {testNasAliasCases(nas);}finally{run("purge",nas);conf.delete();}
 }
 private void testNasAliasCases(String nas) throws Exception {
  File src=new File(root,"alias-source"),seed=new File(root,"alias-seed"),back=new File(root,"alias-back");
  write(new File(src,"gallery./one.txt"),new byte[]{1,2,3});write(new File(seed,"one.txt"),new byte[]{1,2,3});
  require(run("copy",seed.toString(),NamePolicy.toStandardPath(nas+"/gallery.")).code==0,"seed legacy trailing-period NAS folder");
  require(nasNames(nas).first().contains("~"),"NAS lists the old folder under a short alias");
  String id=TransferService.enqueue(c,src.toString(),nas,true,false,true,TransferService.MIRROR);waitIdle(120000);
  require(row(id).getString("state").startsWith("完成") && nasNames(nas).equals(new java.util.TreeSet<>(Collections.singletonList("gallery\uF029/one.txt"))),"ordinary legacy alias becomes one correctly named NAS folder");
  require(run("copyto",NamePolicy.toStandardPath(nas+"/gallery\uF029/one.txt"),back.toString()).code==0 && equal(new File(src,"gallery./one.txt"),back),"legacy alias migration retains exact bytes");
  String again=TransferService.enqueue(c,src.toString(),nas,true,false,true,TransferService.MIRROR);waitIdle(120000);assertNoChanges(again,"second legacy alias sync");run("purge",nas);
 }

                                                                                                    
 private void testNasNoScanSafety() throws Exception {
  File conf=nasTestConfig();require(conf.isFile(),"NAS no-scan safety config supplied");
  write(config,(new String(read(config),StandardCharsets.UTF_8)+"\n"+new String(read(conf),StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
  String nas="example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/codex-087-noscan-"+System.currentTimeMillis();
  ArrayList<String> failures=new ArrayList<>();
  try {
   report.append("ENGINE: ").append(run("version").out.replace('\n',' ')).append('\n');
   String[][] pairs={{"ς.txt","σ.txt"},{"I/sub.txt","ı/sub.txt"}};
   for(int k=0;k<pairs.length;k++) {
    String target=nas+"/rename-"+k;File src=new File(root,"noscan-rename-"+k),payload=new File(src,pairs[k][1]);write(payload,new byte[]{11,22,33});
    require(run("copyto",payload.toString(),NamePolicy.toStandardPath(target+"/"+pairs[k][0])).code==0,"seed NAS with earlier Unicode spelling");
    report.append("RENAME BEFORE ").append(k).append(": ").append(nasNames(target)).append('\n');
    String id=TransferService.enqueue(c,src.toString(),target,true,false,true,TransferService.MIRROR);waitIdle(120000);
    java.util.TreeSet<String> names=nasNames(target);report.append("RENAME AFTER ").append(k).append(": ").append(names).append(" JOB ").append(row(id)).append('\n');
    File back=new File(root,"noscan-readback-"+k);Rclone.Result r=run("copyto",NamePolicy.toStandardPath(target+"/"+pairs[k][1]),back.toString());
    boolean safe=names.size()==1 && r.code==0 && equal(payload,back);
    report.append("RENAME PAYLOAD PRESERVED ").append(k).append(": ").append(safe).append('\n');
    if(!safe)failures.add("NAS case-only rename lost destination payload "+k);
   }
   String[][] moves={{"σ.txt","ς.txt"},{"I/sub.txt","ı/sub.txt"}};
   for(int k=0;k<moves.length;k++) {
    File src=new File(root,"noscan-move-"+k);String target=nas+"/move-"+k;
    require(run("mkdir",target).code==0,"empty NAS move destination prepared");
    byte[][] payloads={{41,42,43},{51,52,53,54}};
    for(int n=0;n<2;n++)write(new File(src,moves[k][n]),payloads[n]);
    String id=TransferService.enqueue(c,src.toString(),target,true,true,false,TransferService.MOVE);waitIdle(120000);
    java.util.TreeSet<String> names=nasNames(target);ArrayList<byte[]> available=new ArrayList<>();
    for(String name:localNames(src))available.add(read(new File(src,name)));
    int j=0;for(String name:names){File back=new File(root,"noscan-move-back-"+k+"-"+(j++));Rclone.Result r=run("copyto",NamePolicy.toStandardPath(target+"/"+name),back.toString());if(r.code==0)available.add(read(back));}
    report.append("MOVE AFTER ").append(k).append(": source=").append(localNames(src)).append(" destination=").append(names).append(" JOB ").append(row(id)).append('\n');
    for(int n=0;n<2;n++){boolean found=false;for(byte[] b:available)found|=Arrays.equals(b,payloads[n]);report.append("MOVE PAYLOAD PRESERVED ").append(k).append('/').append(n).append(": ").append(found).append('\n');if(!found)failures.add("move lost source payload "+k+"/"+n);}
   }
  } finally {
   Rclone.Result cleanup=run("purge",nas);report.append("NAS FIXTURE CLEANUP: code=").append(cleanup.code).append('\n');conf.delete();
  }
  report.append("KNOWN LIMITATION OBSERVATIONS: ").append(failures).append("\n");
 }

 private void testNasCaseProbe() throws Exception {
  File conf=nasTestConfig();require(conf.isFile(),"NAS case probe config supplied");
  write(config,(new String(read(config),StandardCharsets.UTF_8)+"\n"+new String(read(conf),StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
  String nas="example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/codex-case-probe";
  try {
   String[][] pairs={{"σ.txt","ς.txt"},{"I.txt","ı.txt"},{"é.txt","e\u0301.txt"},{"ß.txt","ss.txt"},{"İ.txt","i.txt"},{"Case.txt","case.txt"},{"C‛:a?.txt","C‛:a\uF025.txt"}};
   for(int k=0;k<pairs.length;k++) {
    File a=new File(root,"probe-a"),b=new File(root,"probe-b");write(a,new byte[]{1});write(b,new byte[]{2});
    require(run("copyto",a.toString(),NamePolicy.toStandardPath(nas+"/"+pairs[k][0]),"--ignore-times").code==0,"NAS first case probe written");
    require(run("copyto",b.toString(),NamePolicy.toStandardPath(nas+"/"+pairs[k][1]),"--ignore-times").code==0,"NAS second case probe written");
    report.append("PHYSICAL CASE ").append(Arrays.toString(pairs[k])).append(" -> ").append(nasNames(nas)).append('\n');
    run("purge",nas);
   }
  } finally {run("purge",nas);conf.delete();}
 }

 private java.util.TreeSet<String> localNames(File dir){java.util.TreeSet<String> out=new java.util.TreeSet<>();collect(dir,"",out);return out;}
 private void collect(File d,String prefix,java.util.TreeSet<String> out){File[] fs=d.listFiles();if(fs==null)return;for(File f:fs){String n=prefix+f.getName();if(f.isDirectory())collect(f,n+"/",out);else out.add(n);}}
 private java.util.TreeSet<String> nasNames(String nas){
  Rclone.Result r=run("lsf","-R","--files-only",NamePolicy.toStandardPath(nas));
  require(r.code==0,"NAS listing works");
  java.util.TreeSet<String> out=new java.util.TreeSet<>();
  for(String line:r.out.split("\n")) if(!line.isEmpty()) out.add(NamePolicy.fromStandardPath(line));
  return out;
 }
 private org.json.JSONObject row(String id) {org.json.JSONArray h=TransferService.history(c);for(int i=0;i<h.length();i++){org.json.JSONObject r=h.optJSONObject(i);if(r!=null&&r.optString("id").equals(id))return r;}return null;}
 private void waitIdle(long ms) {long start=SystemClock.elapsedRealtime(),end=start+Math.max(ms,60000);while(TransferService.busy()&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(50);long waited=SystemClock.elapsedRealtime()-start;if(waited>ms || TransferService.busy())report.append("QUEUE WAIT: requestedMs=").append(ms).append(" actualMs=").append(waited).append(" status=").append(TransferService.status()).append(" queue=").append(TransferService.queue()).append("\n");require(!TransferService.busy(),"queue reaches idle");}
 private void assertNasTestScope(String path) {
  if(!path.startsWith("example-nas:example-nas/ai-tests/RcloneNextMobile/0.8.7-example/"))throw new IllegalArgumentException("NAS test destination is outside this task's authorised directory");
 }
 private Rclone.Result run(String...args){
  if(args.length>0 && Arrays.asList("copy","copyto","sync","move","moveto","mkdir","purge","delete","deletefile","rmdir","rmdirs","touch","convmv").contains(args[0]))
   for(String arg:args)if(arg.startsWith("example-nas:"))assertNasTestScope(arg);
  return Rclone.run(c,args);
 }
 private void require(boolean yes,String name){if(!yes)throw new AssertionError(name);passes++;report.append("PASS: ").append(name).append('\n');if(passes%20==0){Bundle progress=new Bundle();progress.putString("stream","CHECKPOINT: "+passes+" assertions\n");sendStatus(0,progress);}}
 private File file(String path,int count,int seed)throws Exception{File f=new File(root,path);byte[] bytes=new byte[count];new Random(seed).nextBytes(bytes);write(f,bytes);return f;}
 private static void write(File f,byte[] data)throws IOException{File p=f.getParentFile();if(!p.exists()&&!p.mkdirs())throw new IOException("mkdir failed");try(FileOutputStream out=new FileOutputStream(f)){out.write(data);}}
 private static byte[] read(File f)throws IOException{try(FileInputStream in=new FileInputStream(f);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();}}
 private static boolean equal(File a,File b)throws Exception{return b.isFile()&&Arrays.equals(MessageDigest.getInstance("SHA-256").digest(read(a)),MessageDigest.getInstance("SHA-256").digest(read(b)));}
 private static void remove(File f){if(f.isDirectory()){File[] fs=f.listFiles();if(fs!=null)for(File child:fs)remove(child);}f.delete();}
}
