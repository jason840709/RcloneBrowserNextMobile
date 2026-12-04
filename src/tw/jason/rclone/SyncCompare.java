package tw.jason.rclone;

import android.content.Context;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

   
                                                                                                     
  
                                                                                                        
                                                                                                      
                                                                                                 
                                                                                                 
                                                                                             
                                                                       
   
public final class SyncCompare {
                                                                             
    public static final int KEEP = 300;

                                                                                                 
    public static final class Snapshot {
                                                                                          
        public long listed;
                                                                                                    
        public long checks;
                                                   
        public long bytes;
        public int updates, deletes, folders, timeOnly, other;
        public long elapsedMs;
        public int changes() { return updates + deletes + folders + other; }
    }

    public interface Listener { void progress(Snapshot s); }

                                                                                          
    public static final class Result {
        public final Snapshot totals;
        public final List<FileOps.SyncChange> shown;
        public final String problem;
        public final boolean stopped;
                                                                          
        public final int shownDeletes;
        Result(Snapshot t, List<FileOps.SyncChange> s, int d, String p, boolean stop) { totals = t; shown = s; shownDeletes = d; problem = p; stopped = stop; }
                                                                                
        public int hidden() { return totals.changes() - shown.size(); }
    }

    private volatile Process process;
    private volatile boolean stopped;

                                                                                                          
    public void stop() {
        stopped = true;
        Process p = process;
        if (p != null) p.destroyForcibly();
    }

    public boolean isStopped() { return stopped; }

                                                                                                                             
    static List<String> args(Context c, String src, String dst, boolean mirror) {
        ArrayList<String> a = new ArrayList<>();
                                                                                        
        if (mirror) {
            Collections.addAll(a, "sync", "--dry-run", "--create-empty-src-dirs", "--delete-after");
                                                                                                 
            a.addAll(Settings.compareArgs(c, src, dst));
        }
        else Collections.addAll(a, "copy", "--dry-run", "--create-empty-src-dirs", "--ignore-existing");
        NamePolicy.Plan plan = NamePolicy.plan(c, src, dst);
        a.addAll(plan.excludeArgs());
        a.addAll(plan.transformArgs());
        a.addAll(plan.caseArgs());
                                                                                                                     
        Collections.addAll(a, "--use-json-log", "-v", "--stats", "1s", "--stats-log-level", "NOTICE",
                "--checkers", String.valueOf(Settings.checkers(c)), "--retries", "1", "--low-level-retries", "3",
                "--contimeout", Settings.connectTimeout(c), "--timeout", Settings.idleTimeout(c),
                "--", plan.rcloneSrc(src), plan.rcloneDst(dst));
        return a;
    }

                                                                                                             
    public Result run(Context c, String src, String dst, boolean mirror, Listener listener) {
        Snapshot s = new Snapshot();
        ArrayList<FileOps.SyncChange> deletes = new ArrayList<>(), others = new ArrayList<>();
                                                                                                           
        StringBuilder errors = new StringBuilder();
        long started = android.os.SystemClock.elapsedRealtime(), lastReport = 0;
        int exit;
        try {
            Process p = Rclone.start(c, args(c, src, dst, mirror));
            process = p;
            if (stopped) p.destroyForcibly();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    read(line, s, deletes, others, errors);
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (listener != null && now - lastReport >= 250) {
                        lastReport = now;
                        s.elapsedMs = now - started;
                        listener.progress(copy(s));
                    }
                }
            }
            exit = p.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stop();
            exit = 130;
        } catch (Exception e) {
            exit = -1;
            if (e.getMessage() != null) errors.append(e.getMessage());
        } finally {
            Process p = process;
            if (p != null && p.isAlive()) p.destroyForcibly();
        }
        s.elapsedMs = android.os.SystemClock.elapsedRealtime() - started;
        ArrayList<FileOps.SyncChange> shown = new ArrayList<>(deletes);
        shown.addAll(others);
        String problem = null;
        if (!stopped && exit != 0) problem = "無法比對：" + FileOps.friendlyError(errors.toString());
        return new Result(s, shown, deletes.size(), problem, stopped);
    }

    private static Snapshot copy(Snapshot s) {
        Snapshot o = new Snapshot();
        o.listed = s.listed; o.checks = s.checks; o.bytes = s.bytes; o.elapsedMs = s.elapsedMs;
        o.updates = s.updates; o.deletes = s.deletes; o.folders = s.folders; o.timeOnly = s.timeOnly; o.other = s.other;
        return o;
    }

                                                                               
    static void read(String line, Snapshot s, List<FileOps.SyncChange> deletes, List<FileOps.SyncChange> others, StringBuilder errors) {
        if (line.isEmpty() || line.charAt(0) != '{') return;
        JSONObject o;
        try { o = new JSONObject(line); } catch (JSONException e) { return; }
        JSONObject stats = o.optJSONObject("stats");
        if (stats != null) {
            s.listed = stats.optLong("listed", s.listed);
            s.checks = stats.optLong("checks", s.checks);
            s.bytes = Math.max(s.bytes, stats.optLong("bytes", 0));
            return;
        }
        String action = o.optString("skipped");
        if (!action.isEmpty()) {
            FileOps.SyncChange ch = FileOps.classify(action, NamePolicy.fromStandardPath(o.optString("object")));
            if (ch == null) { s.timeOnly++; return; }
            switch (ch.kind) {
                case FileOps.SyncChange.UPDATE: s.updates++; break;
                case FileOps.SyncChange.DELETE: s.deletes++; break;
                case FileOps.SyncChange.FOLDER: s.folders++; break;
                default: s.other++; break;
            }
            List<FileOps.SyncChange> into = ch.kind == FileOps.SyncChange.DELETE ? deletes : others;
            if (into.size() < KEEP) into.add(ch);
            return;
        }
        if ("error".equals(o.optString("level")) && errors.length() < 8192) errors.append(o.optString("msg")).append('\n');
    }
}
