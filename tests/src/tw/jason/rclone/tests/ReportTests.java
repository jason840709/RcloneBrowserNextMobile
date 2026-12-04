package tw.jason.rclone.tests;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import org.json.*;
import tw.jason.rclone.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

                                                                                                       
public final class ReportTests extends Instrumentation {
    private int passes;
    private final StringBuilder log = new StringBuilder();
    private void check(boolean ok, String name) { if (!ok) throw new AssertionError(name); passes++; log.append("PASS: ").append(name).append('\n'); }
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle(); int status = Activity.RESULT_OK;
        File history = new File(getTargetContext().getFilesDir(), "transfer-history.json");
        byte[] before = null;
        File fixture = null, exported = null;
        try {
            before = history.isFile() ? Files.readAllBytes(history.toPath()) : null;
            StringWriter small = new StringWriter();
            ReportText limited = new ReportText(small, 4096);
            for (int i = 0; i < 1000; i++) limited.append("資料夾🤍/檔案").append(i).append('\n');
            limited.block("{\"large\":\"" + new String(new char[5000]).replace('\0','x') + "\"}\n");
            limited.finish();
            check(small.toString().getBytes(StandardCharsets.UTF_8).length <= 4096, "UTF-8 bytes including footer respect limit");
            check(small.toString().contains("因容量限制省略") && !small.toString().contains("\"large\""), "oversized JSON block omitted whole, with omission notice");
            check(!small.toString().contains("�"), "emoji not split at report boundary");
            Writer discard = new Writer() { public void write(char[] b, int o, int n) {} public void flush() {} public void close() {} };
            ReportText full = new ReportText(discard);
            String row = new String(new char[550]).replace('\0', 'x') + "🤍\n";
            for (int i=0; i<250000; i++) full.append(row);
            full.finish();
            check(full.bytesWritten() <= 100000000 && full.bytesWritten() > 99000000, "sample098-entry stress reaches but never exceeds 100 MB without disk file");
            log.append("STRESS_BYTES: ").append(full.bytesWritten()).append('\n');
            String safe = ReportPrivacy.redact("https://person:secret@server/path?token=abc authorization: Bearer xyz password=hidden");
            check(!safe.contains("secret") && !safe.contains("abc") && !safe.contains("xyz") && !safe.contains("hidden"), "URL credentials and bearer tokens redacted");
            check(ReportPrivacy.redact("資料夾🤍/what?name.txt").equals("資料夾🤍/what?name.txt"), "question marks and emoji in filenames preserved");

            TransferReport report = new TransferReport();
            for (int i=0; i<250000; i++) report.read("= unchanged-"+i);
            for (int i=0; i<2096; i++) report.read("- old/"+i);
            for (int i=0; i<850; i++) report.read(new JSONObject().put("level","error").put("object","folder🤍/"+i).put("objectType","*smb.Object").put("msg","Failed to copy: mkdir /storage/test/folder🤍: invalid argument").toString());
            report.read("{\"level\":\"error\",\"msg\":\"not deleting files as there were IO errors\"}");
            check(report.details().getJSONObject("lists").getJSONArray("errors").length()==850, "all 850 errors retained beyond former 500-path cap");
            check(report.details().getJSONObject("lists").getJSONArray("same").length()==500, "250000 normal entries stay bounded at 500 stored paths");
            for (int i=0; i<2096; i++) report.read("{\"level\":\"info\",\"object\":\"old/"+i+"\",\"msg\":\"Deleted\"}");
            report.cleanedAnyway(java.util.Arrays.asList("gone-a","gone-b"),48,46);
            JSONObject details=report.details(), record=new JSONObject().put("id","export-regression").put("name","分析報告測試").put("kind","mirror").put("state","失敗（1）")
                    .put("src","nas:source").put("dst","/storage/test/destination").put("created",1).put("time",2).put("result",report.summary());
            history.getParentFile().mkdirs();
            Files.write(history.toPath(),new JSONArray().put(record).toString().getBytes(StandardCharsets.UTF_8));
            fixture=new File(getTargetContext().getFilesDir(),"transfer-details/export-regression.json");fixture.getParentFile().mkdirs();Files.write(fixture.toPath(),details.toString().getBytes(StandardCharsets.UTF_8));
            exported=ReportExport.export(getTargetContext(),"export-regression");
            String text=new String(Files.readAllBytes(exported.toPath()),StandardCharsets.UTF_8);
            check(exported.length()<1000000, "sample098-file report with 850 errors remains below 1 MB");
            check(text.contains("統計 850 筆，保存 850 筆，未列 0 筆"), "export explicitly accounts for every retained error");
            check(text.contains("另外刪除 2,096") && report.summary().getLong("deleted")==2096 && !report.summary().getBoolean("deletesSkipped"), "final report distinguishes completed cleanup from earlier skipped deletions");
            check(!text.contains("unchanged-499") && text.contains("250,000"), "normal file paths omitted while full counts remain");
            check(text.contains("此舊紀錄未保存資料夾保留原因"), "legacy missing audit data labelled honestly");
            log.append("EXPORTED_BYTES: ").append(exported.length()).append('\n');
                                                                                                
            File names=new File("/data/local/tmp/report-filenames.json");
            if(names.isFile()) {
                JSONArray paths=new JSONArray(new String(Files.readAllBytes(names.toPath()),StandardCharsets.UTF_8));
                File src=new File(getTargetContext().getCacheDir(),"exact-name-src"), dst=new File(getTargetContext().getCacheDir(),"exact-name-dst");src.mkdirs();
                for(int i=0;i<paths.length();i++){ File dir=new File(src,paths.getString(i)); check(dir.mkdir(),"Java creates exact source name "+i);Files.write(new File(dir,"data.txt").toPath(),("bytes-"+i).getBytes(StandardCharsets.UTF_8)); }
                Rclone.Result copied=Rclone.run(getTargetContext(),60,"sync","--create-empty-src-dirs","--",src.getPath(),dst.getPath());
                check(copied.code==0,"packaged rclone copies all six exact names on emulator storage");
                for(int i=0;i<paths.length();i++) check(new String(Files.readAllBytes(new File(dst,paths.getString(i)+"/data.txt").toPath()),StandardCharsets.UTF_8).equals("bytes-"+i),"exact name and content preserved "+i);
                remove(src);remove(dst);
            }
            log.append("TOTAL PASS: ").append(passes).append(" assertions\n");
        } catch(Throwable e) { status=Activity.RESULT_CANCELED; log.append("FAIL: ").append(e).append('\n'); }
        finally { try { if(before==null)history.delete();else Files.write(history.toPath(),before);if(fixture!=null)fixture.delete();if(exported!=null)exported.delete(); }catch(Exception e){status=Activity.RESULT_CANCELED;log.append("RESTORE FAILURE: ").append(e).append('\n');} }
        result.putString("stream","\n"+log);finish(status,result);
    }
    private static void remove(File f){File[] children=f.listFiles();if(children!=null)for(File c:children)remove(c);f.delete();}
}
