package tw.jason.rclone;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

                                                                             
public final class TransferService extends Service {
    private static final Object LOCK=new Object();
    private static final ArrayDeque<Job> QUEUE=new ArrayDeque<>();
    private static final ArrayList<JSONObject> HISTORY=new ArrayList<>();
    private static volatile String status="沒有進行中的傳輸";
                                                                                                                     
    private static volatile JSONObject liveStats;
    private static Job active;
    private static java.lang.Process process;
    private static TransferService instance;
    private static boolean historyLoaded;
    private static Context appContext;
    private static final String CHANNEL="transfers", CANCEL="tw.jason.rclone.CANCEL";
    private static final int NOTICE=41;
    private boolean workerRunning;
    private volatile boolean destroyed;
    private int latestStartId;
    private Job ownedJob;
    private PowerManager.WakeLock wakeLock;
    private long lastNotice;
                                                                                                          
    public static final String COPY="copy", MOVE="move", MIRROR="mirror", FILL="fill";
                                                                             
    private static final int HISTORY_LIMIT=50;
    private static final class Job {
        final String id=UUID.randomUUID().toString(),src,dst,kind;
        final boolean directory,move,sync;
        final long created=System.currentTimeMillis();
                                                      
        volatile long started, ended;
        volatile boolean cancelled;
                                                     
        final TransferReport report=new TransferReport();
                                                                                
        int compare=-1, transfers, checkers;
                                                                                                       
        JSONObject timeNotKept;
        Job(String s,String d,boolean dir,boolean m,boolean sy,String k) {src=s;dst=d;directory=dir;move=m;sync=sy;kind=k;}
                                                                                                                     
        String name() {
            String s=src.replaceAll("/+$",""); int i=Math.max(s.lastIndexOf('/'),s.lastIndexOf(':'));
            String n=s.substring(i+1);
            if(n.isEmpty() && s.endsWith(":")) n=s.substring(0,s.length()-1);
            return n.isEmpty()?src:n;
        }
        String verb() { return sync || FILL.equals(kind) ? "同步" : move ? "移動" : "複製"; }
    }
    public static void validateTransfer(String src,String dst,boolean directory) {
        String invalid=Rclone.validateTransfer(src,dst);
        if(invalid!=null) throw new IllegalArgumentException(invalid);
    }
                                                                                   
    static boolean pathInUse(String path) {
        synchronized (LOCK) {
            if (active != null && (Rclone.validateTransfer(path, active.src) != null || Rclone.validateTransfer(path, active.dst) != null)) return true;
            for (Job job : QUEUE)
                if (Rclone.validateTransfer(path, job.src) != null || Rclone.validateTransfer(path, job.dst) != null) return true;
            return false;
        }
    }

    private static boolean sameVolumeMove(Job job) {
        if (!job.move || job.sync || !FileOps.isLocal(job.src) || !FileOps.isLocal(job.dst)) return false;
        try {
            if (java.nio.file.Files.isSymbolicLink(new File(job.src).toPath())) return false;
            if (java.nio.file.Files.exists(new File(job.dst).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
            return android.system.Os.lstat(job.src).st_dev == android.system.Os.stat(new File(job.dst).getParent()).st_dev;
        } catch (Exception error) { return false; }
    }
    public static String enqueue(Context context,String src,String dst,boolean directory,boolean move,boolean sync) {
        return enqueue(context,src,dst,directory,move,sync,sync?MIRROR:move?MOVE:COPY);
    }
                                                                                                             
    public static String enqueue(Context context,String src,String dst,boolean directory,boolean move,boolean sync,String kind) {
        validateTransfer(src,dst,directory);
        if(sync && (!directory || move)) throw new IllegalArgumentException("同步需要選擇資料夾");
        Job job=new Job(src,dst,directory,move,sync,kind);
        synchronized(LOCK) {
            appContext=context.getApplicationContext();
            loadHistory(context);
            QUEUE.add(job); record(context,job,"等待中");
            if(active==null) status="等待傳輸 · "+job.name();
            try { context.startForegroundService(new Intent(context,TransferService.class)); }
            catch(RuntimeException e) {
                QUEUE.remove(job); record(context,job,"無法啟動"); status="無法啟動傳輸，請回到 App 再試一次";
                throw e;
            }
        }
        return job.id;
    }
                                                                                                                       
    public static boolean cancel(String id) {
        synchronized(LOCK) {
            for(Iterator<Job> it=QUEUE.iterator();it.hasNext();) {
                Job job=it.next();
                if(!job.id.equals(id)) continue;
                it.remove(); job.cancelled=true;
                if(appContext!=null) record(appContext,job,"已取消");
                return true;
            }
            if(active!=null && active.id.equals(id)) {
                active.cancelled=true; status="正在取消 · "+active.name();
                if(process!=null) process.destroyForcibly();
                return true;
            }
            return false;
        }
    }
                                                                                                 
    public static JSONArray queue() {
        JSONArray rows=new JSONArray();
        synchronized(LOCK) {
            try {
                if(active!=null) rows.put(describe(active).put("state","進行中").put("cancelling",active.cancelled));
                for(Job job:QUEUE) rows.put(describe(job).put("state","等待中"));
            } catch(JSONException ignored) {}
        }
        return rows;
    }
    private static JSONObject describe(Job job) throws JSONException {
        return new JSONObject().put("id",job.id).put("name",job.name()).put("operation",job.verb()).put("kind",job.kind)
            .put("src",job.src).put("dst",job.dst).put("directory",job.directory).put("created",job.created).put("started",job.started);
    }
       
                                                                                                        
                                                                                                             
                                                                                                            
       
    public static JSONObject details(Context c,String id) {
        synchronized(LOCK) {
            loadHistory(c);
            try {
                if(active!=null && active.id.equals(id)) {
                    JSONObject out=active.report.details();
                    JSONObject st=active.report.stats();
                    out.put("record",describe(active).put("state","進行中").put("cancelling",active.cancelled).put("compare",active.compare)
                        .put("transfers",active.transfers).put("checkers",active.checkers));
                    if(st!=null) out.put("stats",st);
                    out.put("transferring",active.report.transferring());
                    return out;
                }
                for(Job job:QUEUE) if(job.id.equals(id)) return new JSONObject().put("record",describe(job).put("state","等待中"));
                for(JSONObject row:HISTORY) if(row.optString("id").equals(id)) {
                    JSONObject out=null;
                    File f=detailsFile(c,id);
                    if(f.isFile()) try { out=new JSONObject(new String(new AtomicFile(f).readFully(),StandardCharsets.UTF_8)); } catch(Exception ignored) {}
                    if(out==null) out=new JSONObject();
                    out.put("record",new JSONObject(row.toString()));
                    if(!out.has("summary") && row.has("result")) out.put("summary",row.optJSONObject("result"));
                    return out;
                }
            } catch(JSONException ignored) {}
            return null;
        }
    }
                                                                                          
    public static JSONObject liveSummary(String id) {
        synchronized(LOCK) { return active!=null && active.id.equals(id) ? active.report.summary() : null; }
    }
                                                                                                                                     
    public static int clearFinished(Context context) {
        synchronized(LOCK) {
            loadHistory(context);
            int before=HISTORY.size();
            for(Iterator<JSONObject> it=HISTORY.iterator();it.hasNext();) {
                JSONObject row=it.next();
                if(finished(row)) { it.remove(); detailsFile(context,row.optString("id")).delete(); }
            }
            save(context);
            return before-HISTORY.size();
        }
    }
                                                                                               
    public static boolean removeRecord(Context context,String id) {
        synchronized(LOCK) {
            loadHistory(context);
            for(Iterator<JSONObject> it=HISTORY.iterator();it.hasNext();) {
                JSONObject row=it.next();
                if(row.optString("id").equals(id) && finished(row)) { it.remove(); detailsFile(context,id).delete(); save(context); return true; }
            }
            return false;
        }
    }
    private static boolean finished(JSONObject row) {
        String state=row.optString("state");
        return !state.equals("等待中") && !state.equals("進行中");
    }
    public static void cancel() {
        synchronized(LOCK) {
            for(Job job:QUEUE) { job.cancelled=true; if(appContext!=null) record(appContext,job,"已取消"); }
            QUEUE.clear();
            if(active!=null) active.cancelled=true;
            if(process!=null) process.destroyForcibly();
            status="已取消";
        }
    }
                                                                                                                                                 
    public static JSONObject liveStats() { return liveStats; }
    public static boolean busy() { synchronized(LOCK) { return active!=null || !QUEUE.isEmpty(); } }
    public static String status() { synchronized(LOCK) { return status+(QUEUE.isEmpty()?"":" · 等待 "+QUEUE.size()+" 項"); } }
    public static JSONArray history(Context context) {
        synchronized(LOCK) { loadHistory(context); return new JSONArray(HISTORY); }
    }
    @Override public void onCreate() {
        super.onCreate();
        synchronized(LOCK) { instance=this; loadHistory(this); }
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"檔案傳輸",NotificationManager.IMPORTANCE_LOW));
        wakeLock=((PowerManager)getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"rclone:transfer");
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        latestStartId=startId;
        if(Build.VERSION.SDK_INT>=29) startForeground(NOTICE,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTICE,notification());
        if(intent!=null && CANCEL.equals(intent.getAction())) cancel();
        synchronized(LOCK) {
            if(!workerRunning) {
                workerRunning=true;
                new Thread(this::work,"rclone-transfers").start();
            }
        }
        return START_NOT_STICKY;
    }
    private void work() {
        wakeLock.acquire(6*60*60*1000L);
        try {
            while(true) {
                Job job;
                synchronized(LOCK) {
                    if(destroyed) { workerRunning=false; break; }
                    job=QUEUE.poll();
                    if(job==null) { workerRunning=false; break; }
                    active=job; ownedJob=job; liveStats=null;
                    job.started=System.currentTimeMillis();
                    job.compare=Settings.compare(this); job.transfers=Settings.transfers(this); job.checkers=Settings.checkers(this);
                    status=job.verb()+"中 · "+job.name();
                    record(this,job,"進行中");
                }
                execute(job);
                synchronized(LOCK) { if(active==job) { active=null; process=null; liveStats=null; } ownedJob=null; }
            }
        } finally {
            if(wakeLock.isHeld()) wakeLock.release();
                                                                                            
            new Handler(Looper.getMainLooper()).post(() -> {
                synchronized(LOCK) {
                    if(instance==this && !workerRunning && QUEUE.isEmpty() && active==null) {
                        stopForeground(STOP_FOREGROUND_REMOVE); stopSelfResult(latestStartId);
                    }
                }
            });
        }
    }
    private void execute(Job job) {
        java.lang.Process owned=null;
        long transferred=-1;
        try {
            NamePolicy.Plan plan=NamePolicy.plan(this,job.src,job.dst);
            boolean sameVolMove=sameVolumeMove(job);
            List<String> xfmArgs=sameVolMove ? Collections.emptyList() : plan.transformArgs();
            List<String> exclArgs=sameVolMove ? Collections.emptyList() : plan.excludeArgs();
            job.report.setNamePolicy(plan);
                                                                                                                
            String effectiveDst=job.dst;
            String origSingleName=nameOf(job.src);
            String dstSingleName=nameOf(job.dst);
            if(!job.directory) {
                if(!exclArgs.isEmpty() && Settings.hasWideChars(origSingleName)) {
                    job.report.skipped(origSingleName,Settings.CARD_REFUSES_WIDE+" 名稱裡的特殊字元："+TransferReport.unusual(origSingleName)+"。");
                    synchronized(LOCK) {
                        job.ended=System.currentTimeMillis();
                        saveDetails(this,job);
                        status="目的地不支援此名稱，已略過 · "+job.name();
                        record(this,job,"失敗（目的地不支援此名稱）");
                    }
                    return;
                }
                if(!sameVolMove && plan.refusesControlChars() && NamePolicy.hasControlChars(origSingleName)) {
                    job.report.skipped(origSingleName,Settings.NAS_REFUSES_CONTROL);
                    synchronized(LOCK) {
                        job.ended=System.currentTimeMillis();
                        saveDetails(this,job);
                        status="目的地不支援此名稱，已略過 · "+job.name();
                        record(this,job,"失敗（目的地不支援此名稱）");
                    }
                    return;
                }
                if(!sameVolMove && plan.hasTransform()) {
                    String mapped=plan.transformSegment(dstSingleName);
                    if(!mapped.equals(dstSingleName)) {
                        int cut=job.dst.length()-dstSingleName.length();
                        effectiveDst=job.dst.substring(0,cut)+mapped;
                    }
                }
            }
            ArrayList<String> args=new ArrayList<>();
            args.add(job.sync?"sync":job.move?(job.directory?"move":"moveto"):(job.directory?"copy":"copyto"));
            if(job.directory) args.add("--create-empty-src-dirs");
            if(job.directory && job.move) args.add("--delete-empty-src-dirs");
            if(!job.sync) args.add("--ignore-existing");
            else {
                args.add("--delete-after");
                                                                                                             
                args.addAll(compareArgs(job));
            }
                                                                                                         
                                                                                                  
                                                                                                                
                                                                                              
            Collections.addAll(args,"--transfers",String.valueOf(job.transfers),"--checkers",String.valueOf(job.checkers),"--stats","1s","--stats-one-line","--use-json-log","--stats-log-level","NOTICE","-v","--combined","-","--retries","1","--low-level-retries","3","--contimeout",Settings.connectTimeout(this),"--timeout",Settings.idleTimeout(this));
            int bandwidth=Settings.bandwidthMB(this);
            if(bandwidth>0) Collections.addAll(args,"--bwlimit",bandwidth+"M");
            if(job.directory && !exclArgs.isEmpty()) { args.addAll(exclArgs); if(plan.refusesWideChars()) job.report.cardNamesLeftOut(); }
            if(job.directory && !xfmArgs.isEmpty()) args.addAll(xfmArgs);
                                                                                                                
                                                                                                    
            if(job.directory && !sameVolMove) args.addAll(plan.caseArgs());
            Collections.addAll(args,"--",plan.rcloneSrc(job.src),plan.rcloneDst(effectiveDst));
            synchronized(LOCK) {
                if(job.cancelled || destroyed) {record(this,job,"已取消"); return;}
                owned=Rclone.start(this,args); process=owned;
            }
            updateNotice();
            long lastSaved=SystemClock.elapsedRealtime(), phaseStart=lastSaved;
                                                                                                                 
                                                                                                                       
            File onlyDstList=job.sync ? new File(getCacheDir(),"only-dst-"+job.id.replaceAll("[^A-Za-z0-9-]","")+".txt") : null;
            HashSet<String> sourceDirs=new HashSet<>();
                                                                                                                 
            HashMap<String,Integer> destFiles=new HashMap<>();
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(owned.getInputStream(),StandardCharsets.UTF_8));
                Writer listOut=onlyDstList==null ? null : new BufferedWriter(new OutputStreamWriter(new FileOutputStream(onlyDstList),StandardCharsets.UTF_8))) {
                String line;
                while((line=reader.readLine())!=null) {
                    if(job.cancelled) { owned.destroyForcibly(); continue; }
                    if(listOut!=null && line.length()>2 && line.charAt(1)==' ') {
                        char k=line.charAt(0);
                        if(k=='-') { listOut.write(line,2,line.length()-2); listOut.write('\n'); }
                        else if(k=='=' || k=='+' || k=='*' || k=='!') {
                            String rel=NamePolicy.fromStandardPath(line.substring(2));
                            if(k=='+' || k=='!') rel=plan.transformPath(rel);
                            for(String d=parentOf(rel);!d.isEmpty() && sourceDirs.add(d);d=parentOf(d)) {}
                            if(k=='=' || k=='*') destFiles.merge(parentOf(rel),1,Integer::sum);
                        }
                    }
                                                                                                                   
                    JSONObject before=job.report.stats();
                    job.report.read(line);
                    JSONObject stats=job.report.stats();
                    if(stats!=null && stats!=before) {
                        transferred=stats.optLong("transfers",transferred);
                        long bytes=stats.optLong("bytes"), total=stats.optLong("totalBytes");
                        double speed=stats.optDouble("speed",0);
                        liveStats=stats;
                                                                                                                                
                        if(total>0 || bytes>0) status=job.verb()+"中 · "+format(bytes)+(total>0?" / "+format(total):"")+" · "+format((long)speed)+"/秒";
                        else status=job.verb()+"中 · 已比對 "+String.format(Locale.US,"%,d",stats.optLong("checks"))+" 項";
                    }
                    long now=SystemClock.elapsedRealtime();
                                                                                                             
                    if(now-lastSaved>10000) { lastSaved=now; synchronized(LOCK) { putResult(job); save(this); } }
                    updateNotice();
                }
            }
            int exit=owned.waitFor();
            job.report.phase("rclone",SystemClock.elapsedRealtime()-phaseStart);
            if(!job.directory && exit==0 && !effectiveDst.equals(job.dst)) {
                String dstLeaf=nameOf(effectiveDst);
                job.report.converted(origSingleName,dstLeaf,NamePolicy.describeConversion(origSingleName,dstLeaf));
            }
            if(exit!=0 && !job.cancelled && job.sync && job.directory) cleanUpAnyway(job,plan,onlyDstList,sourceDirs,destFiles);
            if(onlyDstList!=null) onlyDstList.delete();
            long t0=SystemClock.elapsedRealtime();
            if(job.directory && !exclArgs.isEmpty() && !job.cancelled) { listRefused(job,plan); job.report.phase("cardNames",SystemClock.elapsedRealtime()-t0); }
            t0=SystemClock.elapsedRealtime();
            if(exit==0 && !job.cancelled) { job.timeNotKept=timeCheck(job,plan); job.report.phase("timeCheck",SystemClock.elapsedRealtime()-t0); }
            synchronized(LOCK) {
                job.ended=System.currentTimeMillis();
                saveDetails(this,job);
                if(job.cancelled) status="已取消 · "+job.name();
                else if(exit==0) status=(transferred==0 && !job.sync && !job.report.summary().optBoolean("directoryMoved")?"處理完成，沒有新增檔案":job.verb()+"完成")+" · "+job.name();
                else status="傳輸失敗（"+exit+"）· "+job.name()+"；請檢查連線與目的地權限";
                record(this,job,job.cancelled?"已取消":exit==0?(transferred==0 && !job.sync && !job.report.summary().optBoolean("directoryMoved")?"完成，沒有新增檔案":"完成"):"失敗（"+exit+"）");
            }
        } catch(Exception e) {
            synchronized(LOCK) {
                job.ended=System.currentTimeMillis();
                saveDetails(this,job);
                status=job.cancelled?"已取消":"傳輸失敗，請檢查連線與儲存空間";
                record(this,job,job.cancelled?"已取消":"失敗");
            }
        } finally { if(owned!=null && owned.isAlive()) owned.destroyForcibly(); }
    }
    static String parentOf(String path) { int i=path.lastIndexOf('/'); return i<0 ? "" : path.substring(0,i); }

    static String nameOf(String path) {
        String p=path.endsWith("/") ? path.substring(0,path.length()-1) : path;
        int i=p.lastIndexOf('/');
        if(i<0 && !p.startsWith("/"))i=p.indexOf(':');
        return p.substring(i+1);
    }

                                                                                                                
    private void cleanUpAnyway(Job job,NamePolicy.Plan plan,File list,Set<String> sourceDirs,Map<String,Integer> destFiles) {
        java.lang.Process p=null;
        boolean filesAllowed=job.report.canCleanAnyway();
        long t0=SystemClock.elapsedRealtime();
        try {
            if(filesAllowed && list!=null && list.isFile() && list.length()>0) {
                status="正在刪除目的地多出的檔案 · "+job.name();
                updateNotice();
                ArrayList<String> args=new ArrayList<>();
                Collections.addAll(args,"delete","--files-from-raw",list.getAbsolutePath(),"--use-json-log","-v","--stats","0","--retries","1","--low-level-retries","3","--contimeout",Settings.connectTimeout(this),"--timeout",Settings.idleTimeout(this),"--",plan.rcloneDst(job.dst));
                synchronized(LOCK) { if(job.cancelled) return; p=Rclone.start(this,args); process=p; }
                try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))) {
                    String line;
                    while((line=r.readLine())!=null) { if(job.cancelled) p.destroyForcibly(); else job.report.read(line); }
                }
                filesAllowed=p.waitFor()==0;
                job.report.phase("delete",SystemClock.elapsedRealtime()-t0);
            }
            if(job.cancelled) return;
            status="正在清理目的地多出的空資料夾 · "+job.name();
            updateNotice();
            long t1=SystemClock.elapsedRealtime();
            SyncDirectoryCleanup.Result cleaned=SyncDirectoryCleanup.run(this,job.src,job.dst,sourceDirs,destFiles,plan,()->job.cancelled || destroyed);
            job.report.phase("folders",SystemClock.elapsedRealtime()-t1);
            if(filesAllowed) job.report.cleanedAnyway(cleaned.removed,cleaned.checked,cleaned.kept);
            else job.report.directoriesCleaned(cleaned.removed,cleaned.checked,cleaned.kept);
            job.report.directoryAudit(cleaned);
            if(!cleaned.problem.isEmpty()) job.report.directoryCleanupProblem(cleaned.problem);
        } catch(Exception ignored) {
            job.report.directoryCleanupProblem("空資料夾未清理完，請檢查連線與權限後再同步。");
        } finally { if(p!=null && p.isAlive()) p.destroyForcibly(); }
    }

       
                                                                                                                
                                                                                                                
       
    private void listRefused(Job job, NamePolicy.Plan plan) {
        if(!plan.refusesWideChars() && !plan.refusesControlChars()) return;
        Rclone.Result r=Rclone.run(this,120,"lsf","--max-depth","1","--contimeout",Settings.connectTimeout(this),"--timeout",Settings.idleTimeout(this),"--",plan.rcloneSrc(job.src));
        if(r.code!=0) return;
        for(String rawLine:r.out.split("\n")) {
            String line=NamePolicy.fromStandardPath(rawLine);
            String name=line.endsWith("/") ? line.substring(0,line.length()-1) : line;
            if(name.isEmpty()) continue;
            if(plan.refusesWideChars() && Settings.hasWideChars(name)) job.report.skipped(line,Settings.CARD_REFUSES_WIDE+" 名稱裡的特殊字元："+TransferReport.unusual(name)+"。");
            else if(plan.refusesControlChars() && NamePolicy.hasControlChars(name)) job.report.skipped(line,Settings.NAS_REFUSES_CONTROL);
        }
    }

                                                                                                               
    private List<String> compareArgs(Job job) {
        List<String> a=Settings.compareFlags(job.compare);
        String window=Settings.modifyWindow(job.src,job.dst);
        if(window!=null) { a.add("--modify-window"); a.add(window); }
        return a;
    }
       
                                                                                                         
                                                                                                         
                                                                                                        
                                                                                        
                                                                                                           
       
    private JSONObject timeCheck(Job job, NamePolicy.Plan plan) {
        if(!job.directory || !(job.sync || FILL.equals(job.kind))) return null;
        String srcRel=job.report.firstCopied();
        if(srcRel==null) return null;
        String dstRel=job.report.firstCopiedDst();
        return timeNotKept(this,job.src,job.dst,srcRel,dstRel,job.compare,plan);
    }
                                                                                  
    public static JSONObject timeNotKept(Context c,String src,String dst,String path,int compare) {
        return timeNotKept(c,src,dst,path,path,compare,null);
    }
    private static JSONObject timeNotKept(Context c,String src,String dst,String srcRel,String dstRel,int compare,NamePolicy.Plan plan) {
        String s=join(src,srcRel), d=join(dst,dstRel);
        String rs=plan!=null ? plan.rcloneSrc(s) : NamePolicy.toStandardPathIfRaw(c,s);
        String rd=plan!=null ? plan.rcloneDst(d) : NamePolicy.toStandardPathIfRaw(c,d);
        ArrayList<String> args=new ArrayList<>();
        Collections.addAll(args,"copyto","--dry-run","--use-json-log","-v","--stats","0","--retries","1","--contimeout",Settings.connectTimeout(c),"--timeout",Settings.idleTimeout(c));
        args.addAll(Settings.compareFlags(compare));
        String window=Settings.modifyWindow(src,dst);
        if(window!=null) { args.add("--modify-window"); args.add(window); }
        Collections.addAll(args,"--",rs,rd);
        Rclone.Result r=Rclone.run(c,60,args.toArray(new String[0]));
        if(r.code!=0 || !r.err.contains("\"skipped\":\"copy\"")) return null;
        try {
            return new JSONObject().put("path",srcRel).put("src",modTime(c,rs)).put("dst",modTime(c,rd)).put("compare",compare);
        } catch(JSONException e) { return null; }
    }
    private static String modTime(Context c,String rclonePath) {
        Rclone.Result r=Rclone.run(c,30,"lsjson","--stat","--",rclonePath);
        try { return r.code==0 ? new JSONObject(r.out).optString("ModTime") : ""; } catch(JSONException e) { return ""; }
    }
    static String join(String base,String rel) {
        return base.endsWith("/") || base.endsWith(":") ? base+rel : base+"/"+rel;
    }
    private static File detailsFile(Context c,String id) { return new File(new File(c.getFilesDir(),"transfer-details"),id.replaceAll("[^A-Za-z0-9-]","")+".json"); }
                                                                                                    
    private static void saveDetails(Context c,Job job) {
        File f=detailsFile(c,job.id);
        f.getParentFile().mkdirs();
        AtomicFile file=new AtomicFile(f); FileOutputStream out=null;
        try {
            JSONObject d=job.report.details();
            out=file.startWrite(); out.write(d.toString().getBytes(StandardCharsets.UTF_8)); file.finishWrite(out);
        } catch(IOException e) { if(out!=null) file.failWrite(out); }
    }
                                                                                           
    private static void putResult(Job job) {
        for(JSONObject row:HISTORY) if(row.optString("id").equals(job.id)) {
            try {
                if(job.started>0) row.put("started",job.started).put("result",job.report.summary()).put("transfers",job.transfers).put("checkers",job.checkers);
                if(job.sync) row.put("compare",job.compare);
                if(job.ended>0) row.put("ended",job.ended);
                if(job.timeNotKept!=null) row.put("timeNotKept",job.timeNotKept);
            } catch(JSONException ignored) {}
            return;
        }
    }
    public static String format(long bytes) {
        if(bytes<1024) return bytes+" B";
        if(bytes<1024*1024) return String.format(Locale.US,"%.1f KB",bytes/1024.0);
        if(bytes<1024L*1024*1024) return String.format(Locale.US,"%.1f MB",bytes/(1024.0*1024));
        return String.format(Locale.US,"%.2f GB",bytes/(1024.0*1024*1024));
    }
    private Notification notification() {
        Intent launch=getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent open=PendingIntent.getActivity(this,0,launch,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent cancel=PendingIntent.getService(this,1,new Intent(this,TransferService.class).setAction(CANCEL),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Rclone Browser Next").setContentText(status()).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true).setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(new Notification.Action.Builder(null,"取消全部",cancel).build()).build();
    }
    private void updateNotice() {
        long now=SystemClock.elapsedRealtime();
        if(now-lastNotice<1000) return;
        lastNotice=now; getSystemService(NotificationManager.class).notify(NOTICE,notification());
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        synchronized(LOCK) {
            destroyed=true;
            if(instance==this) {
                                                                                                        
                if(ownedJob!=null && active==ownedJob) {
                    active.cancelled=true; record(this,active,"已中斷");
                    if(process!=null) process.destroyForcibly();
                }
                instance=null;
            }
        }
        if(wakeLock!=null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
    private static AtomicFile historyFile(Context c) { return new AtomicFile(new File(c.getFilesDir(),"transfer-history.json")); }
    private static void loadHistory(Context c) {
        if(historyLoaded) return; historyLoaded=true;
        try {
            JSONArray rows=new JSONArray(new String(historyFile(c).readFully(),StandardCharsets.UTF_8));
            for(int i=0;i<rows.length();i++) {
                JSONObject row=rows.getJSONObject(i);
                String state=row.optString("state");
                if(state.equals("等待中")||state.equals("進行中")) row.put("state","已中斷");
                HISTORY.add(row);
            }
        } catch(Exception ignored) {}
    }
    private static void record(Context c,Job job,String state) {
        try {
            JSONObject row=null;
            for(JSONObject item:HISTORY) if(item.optString("id").equals(job.id)) {row=item;break;}
            if(row==null) {
                                                                                                           
                                                                                                        
                row=new JSONObject();row.put("id",job.id);row.put("name",job.name());row.put("operation",job.verb());
                row.put("kind",job.kind);row.put("src",job.src);row.put("dst",job.dst);row.put("directory",job.directory);
                row.put("created",job.created);
                HISTORY.add(0,row);
            }
            row.put("state",state);row.put("time",System.currentTimeMillis());
            putResult(job);
            for(int i=HISTORY.size()-1;i>=0 && HISTORY.size()>HISTORY_LIMIT;i--) if(finished(HISTORY.get(i))) detailsFile(c,HISTORY.remove(i).optString("id")).delete();
            save(c);
        } catch(JSONException ignored) {}
    }
    private static void save(Context c) {
        AtomicFile file=historyFile(c); FileOutputStream out=null;
        try {out=file.startWrite();out.write(new JSONArray(HISTORY).toString().getBytes(StandardCharsets.UTF_8));file.finishWrite(out);}
        catch(IOException e) {if(out!=null)file.failWrite(out);}
    }
}
