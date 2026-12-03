package tw.jason.rclone;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.text.Normalizer;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.BooleanSupplier;

                                                                                                         
public final class SyncDirectoryCleanup {
    static final class Result {
        final ArrayList<String> removed = new ArrayList<>();
        long checked, kept;
        String problem = "";
        final JSONArray keptDetails = new JSONArray();
        long sourceTopDirs = -1, targetTopDirsBefore = -1, targetTopDirsAfter = -1;
        void keep(String path, String reason) {
            kept++;
            if (keptDetails.length() < 500) keptDetails.put(new JSONArray().put(path).put(reason));
        }
    }

    static Result run(Context context, String source, String destination, Set<String> knownSourceDirs,
                      BooleanSupplier stopped) {
        return run(context, source, destination, knownSourceDirs, null, null, stopped);
    }

       
                                                                                                               
                                                                                                               
                                                                                      
                                                                                                             
                                                                               
       
    static Result run(Context context, String source, String destination, Set<String> knownSourceDirs,
                      Map<String,Integer> destFiles, NamePolicy.Plan plan, BooleanSupplier stopped) {
        Result result = new Result();
        try {
            boolean local = FileOps.isLocal(destination);
            TreeSet<String> directories = local ? localDirs(new File(destination), destFiles, stopped) : remoteDirs(context, destination);
            if (directories == null) { result.problem = "無法完整讀取目的地資料夾，未完成空資料夾清理。"; return result; }
                                                                                                   
            for (String path : directories) if (!safeRelative(path)) throw new IOException("unsafe directory path");
            ArrayList<String> candidates = new ArrayList<>();
            for (String path : directories) if (!knownSourceDirs.contains(path)) candidates.add(path);
            candidates.sort((a,b) -> { int n = depth(b)-depth(a); return n != 0 ? n : a.compareTo(b); });
            SourceIndex index = new SourceIndex(context, source, plan);
            SourceIndex.Children sourceRoot = index.children("");
            if (sourceRoot != null) {
                result.sourceTopDirs = 0;
                for (Boolean dir : sourceRoot.dirs.values()) if (dir) result.sourceTopDirs++;
            }
            result.targetTopDirsBefore = 0;
            for (String path : directories) if (path.indexOf('/') < 0) result.targetTopDirsBefore++;
            result.targetTopDirsAfter = result.targetTopDirsBefore;
            LocalRoot root = local ? new LocalRoot(context, destination) : null;
            boolean wideOnly = plan != null && plan.refusesWideChars();
            for (String path : candidates) {
                if (stopped.getAsBoolean()) break;
                result.checked++;
                                                                                                      
                boolean excluded = false;
                if (wideOnly) for (String part : path.split("/")) if (Settings.hasWideChars(part)) excluded = true;
                if (excluded) { result.keep(path, "名稱符合略過規則"); continue; }
                LocalDirectory empty = root == null ? null : root.empty(path);
                if (root != null && empty == null) { result.keep(path, root.lastReason); continue; }
                if (!index.missing(path) || stopped.getAsBoolean()) { result.keep(path, stopped.getAsBoolean() ? "工作已取消" : index.lastReason); continue; }
                boolean removed;
                if (root != null) removed = root.remove(path, empty);
                else removed = Rclone.run(context, 60, "rmdir", "--retries", "1", "--low-level-retries", "1",
                        "--contimeout", Settings.connectTimeout(context), "--timeout", Settings.idleTimeout(context),
                        "--", NamePolicy.toStandardPathIfRaw(context, FileOps.join(destination, path))).code == 0;
                if (removed) {
                    result.removed.add(path);
                    if (path.indexOf('/') < 0) result.targetTopDirsAfter--;
                } else result.keep(path, "無法移除空資料夾，或資料夾內容已變動");
            }
        } catch (Exception ignored) {
            result.problem = "空資料夾未清理完畢，未確認的項目已保留。請檢查連線與權限後再同步。";
        }
        return result;
    }

       
                                                                                              
      
                                                                                                                  
                                                                                                                
                                                                                           
       
    public static TreeSet<String> localDirs(File root, Map<String,Integer> destFiles, BooleanSupplier stopped) {
        TreeSet<String> out = new TreeSet<>();
        ArrayDeque<String> todo = new ArrayDeque<>();
        todo.add("");
        while (!todo.isEmpty()) {
            if (stopped.getAsBoolean()) return null;
            String rel = todo.poll();
            File dir = rel.isEmpty() ? root : new File(root, rel);
            String[] names = dir.list();
            if (names == null) { if (rel.isEmpty()) return null; continue; }
            Integer files = destFiles == null ? null : destFiles.get(rel);
            if (files != null && files == names.length) continue;
            for (String name : names) {
                try {
                    String child = rel.isEmpty() ? name : rel + "/" + name;
                                                                            
                    if (OsConstants.S_ISDIR(Os.lstat(new File(dir, name).getPath()).st_mode)) { out.add(child); todo.add(child); }
                } catch (Exception ignored) {}
            }
        }
        return out;
    }

    private static boolean safeRelative(String path) {
        if (path.isEmpty() || path.indexOf('\0') >= 0) return false;
        String[] parts = path.split("/", -1);
        if (parts.length > 1024) return false;
        for (String part : parts) if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return true;
    }
    private static int depth(String path) { int n=0; for (int i=0;i<path.length();i++) if(path.charAt(i)=='/') n++; return n; }

    private static TreeSet<String> remoteDirs(Context context, String destination) throws Exception {
        Rclone.Result listed = Rclone.run(context, 900, "lsjson", "--recursive", "--dirs-only", "--no-modtime", "--no-mimetype",
                "--retries", "1", "--low-level-retries", "1", "--contimeout", Settings.connectTimeout(context),
                "--timeout", Settings.idleTimeout(context), "--", NamePolicy.toStandardPathIfRaw(context, destination));
        if (listed.code != 0) return null;
        TreeSet<String> paths = new TreeSet<>();
        JSONArray entries = new JSONArray(listed.out);
        for (int i=0;i<entries.length();i++) {
            JSONObject entry = entries.getJSONObject(i);
            if (!entry.getBoolean("IsDir")) throw new IOException("unexpected listing entry");
            paths.add(NamePolicy.fromStandardPath(entry.getString("Path")));
        }
        return paths;
    }

                                                                                                                   
    private static final class SourceIndex {
        static final class Children {
            final Map<String,Boolean> dirs = new HashMap<>();
            final Map<String,String> origNames = new HashMap<>();
        }
        final Context context;
        final String source;
        final NamePolicy.Plan plan;
        String lastReason = "無法確認來源是否存在，已保留";
        final Map<String,Children> parents = new LinkedHashMap<String,Children>(16,0.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String,Children> e) { return size()>32; }
        };
        SourceIndex(Context c, String s, NamePolicy.Plan p) { context=c; source=s; plan=p; }
        Children children(String parent) {
            if (parents.containsKey(parent)) return parents.get(parent);
            Children res = new Children();
            try {
                if (FileOps.isLocal(source)) {
                    File current=new File(source).getCanonicalFile();
                    if (!parent.isEmpty()) for (String part:parent.split("/")) {
                        current=new File(current,part);
                        if (!OsConstants.S_ISDIR(Os.lstat(current.toString()).st_mode)) throw new IOException("source directory link");
                    }
                }
                for (FileOps.Entry entry : FileOps.list(context, parent.isEmpty() ? source : FileOps.join(source,parent))) {
                    String mapped = plan != null && plan.hasTransform() ? plan.transformSegment(entry.name) : entry.name;
                    if (!safeRelative(mapped) || mapped.indexOf('/')>=0 || res.dirs.containsKey(mapped)) throw new IOException("invalid source entry");
                    res.dirs.put(mapped, entry.dir);
                    res.origNames.put(mapped, entry.name);
                }
            } catch (Exception ignored) { res=null; }
            parents.put(parent,res);
            return res;
        }
        boolean missing(String path) {
            String srcParent="";
            String[] parts=path.split("/");
            for (int i=0;i<parts.length;i++) {
                Children ch=children(srcParent);
                if (ch==null) { lastReason = "無法讀取來源上層資料夾，已保留"; return false; }
                String part=parts[i];
                if (!ch.dirs.containsKey(part)) {
                                                                                                                  
                    String normalized=Normalizer.normalize(part,Normalizer.Form.NFC);
                    for (String name:ch.dirs.keySet()) if (Normalizer.normalize(name,Normalizer.Form.NFC).equalsIgnoreCase(normalized)) {
                        lastReason = "來源有大小寫或字元正規化相同的名稱"; return false;
                    }
                    return true;
                }
                if (i==parts.length-1 || !ch.dirs.get(part)) { lastReason = "來源有同名項目"; return false; }
                String origPart = ch.origNames.get(part);
                srcParent=srcParent.isEmpty()?origPart:srcParent+"/"+origPart;
            }
            return false;
        }
    }

    private static final class LocalDirectory {
        final long device, inode;
        final Object fileKey;
        LocalDirectory(StructStat stat, Object key) { device=stat.st_dev; inode=stat.st_ino; fileKey=key; }
        boolean matches(StructStat stat) { return device==stat.st_dev && inode==stat.st_ino && OsConstants.S_ISDIR(stat.st_mode); }
    }
    private static final class LocalRoot {
        final Context context;
        final File original, root;
        final LocalDirectory identity;
        String lastReason = "無法讀取目的地資料夾";
        LocalRoot(Context c, String path) throws Exception {
            context=c;
            original=new File(path); root=original.getCanonicalFile();
            StructStat stat=Os.lstat(root.toString());
            if (!OsConstants.S_ISDIR(stat.st_mode)) throw new IOException("destination is not a directory");
            identity=new LocalDirectory(stat, Files.readAttributes(root.toPath(),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey());
        }
        File validated(String relative) throws Exception {
            if (!original.getCanonicalFile().equals(root) || !identity.matches(Os.lstat(root.toString()))) throw new IOException("destination changed");
            File current=root;
            if (relative == null) return current;
            for (String part:relative.split("/")) {
                current=new File(current,part);
                StructStat stat=Os.lstat(current.toString());
                if (!OsConstants.S_ISDIR(stat.st_mode) || stat.st_dev!=identity.device) throw new IOException("directory link or other volume");
            }
            return current;
        }
        LocalDirectory empty(String path) {
            try {
                File directory=validated(path);
                String[] children=directory.list();
                if (children == null) { lastReason = "讀取目的地資料夾失敗"; return null; }
                if (children.length != 0) {
                    lastReason = "目的地仍有 " + children.length + " 個項目，非空資料夾";
                    return null;
                }
                return new LocalDirectory(Os.lstat(directory.toString()),
                        Files.readAttributes(directory.toPath(),BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey());
            } catch (Exception ignored) { lastReason = "路徑已變動、指向其他位置，或無法安全讀取"; return null; }
        }
        boolean remove(String path, LocalDirectory expected) {
            ArrayList<DirectoryStream<Path>> opened=new ArrayList<>();
            try {
                File directory=validated(path);
                if (!expected.matches(Os.lstat(directory.toString()))) return false;
                DirectoryStream<Path> stream=Files.newDirectoryStream(root.toPath());
                opened.add(stream);
                if (!(stream instanceof SecureDirectoryStream) || expected.fileKey==null || identity.fileKey==null) {
                                                                                                          
                    return Rclone.run(context,60,"rmdir","--retries","1","--low-level-retries","1",
                            "--",NamePolicy.toStandardPath(directory.toString())).code==0;
                }
                SecureDirectoryStream<Path> parent=(SecureDirectoryStream<Path>)stream;
                if (!identity.fileKey.equals(parent.getFileAttributeView(BasicFileAttributeView.class).readAttributes().fileKey())) return false;
                String[] parts=path.split("/");
                for (int i=0;i<parts.length-1;i++) {
                    parent=parent.newDirectoryStream(Paths.get(parts[i]),LinkOption.NOFOLLOW_LINKS);
                    opened.add(parent);
                }
                Path leaf=Paths.get(parts[parts.length-1]);
                BasicFileAttributes current=parent.getFileAttributeView(leaf,BasicFileAttributeView.class,LinkOption.NOFOLLOW_LINKS).readAttributes();
                if (!current.isDirectory() || !expected.fileKey.equals(current.fileKey())) return false;
                                                                                                                     
                parent.deleteDirectory(leaf);
                return true;
            } catch (Exception ignored) { return false; }
            finally { for (int i=opened.size()-1;i>=0;i--) try { opened.get(i).close(); } catch (IOException ignored) {} }
        }
    }
}
