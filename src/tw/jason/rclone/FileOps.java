package tw.jason.rclone;

import android.content.Context;
import android.net.Uri;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

                                                                                            
public final class FileOps {
    private FileOps() {}

    static final String PHONE = "/storage/emulated/0";
    static final String DOWNLOADS = PHONE + "/Download";

    public static final class Entry {
        public final String name, path;
        public final boolean dir;
        public final long size, time;
        Entry(String n, String p, boolean d, long s, long t) { name = n; path = p; dir = d; size = s; time = t; }
    }

    static String join(String p, String n) {
        return p + (p.endsWith("/") || p.endsWith(":") ? "" : "/") + n;
    }

    static boolean isLocal(String path) { return path.startsWith("/"); }

    public static List<Entry> list(Context c, String destination) throws IOException {
        ArrayList<Entry> entries = new ArrayList<>();
        if (isLocal(destination)) {
            File[] fs = new File(destination).listFiles();
            if (fs == null) throw new IOException("無法讀取這個資料夾。");
            for (File f : fs) entries.add(new Entry(f.getName(), f.getAbsolutePath(), f.isDirectory(), f.length(), f.lastModified()));
            return entries;
        }
                                                                                                            
                                          
        boolean raw = NamePolicy.usesRawBackend(c, destination);
        Rclone.Result r = Rclone.run(c, 300, "lsjson", "--no-mimetype", "--contimeout", Settings.listConnectTimeout(c), "--timeout", Settings.listIdleTimeout(c), "--retries", "1", "--low-level-retries", "1", "--", raw ? NamePolicy.toStandardPath(destination) : destination);
        if (r.code != 0) throw new IOException(friendlyError(r.err));
        try {
            JSONArray items = new JSONArray(r.out);
            for (int i = 0; i < items.length(); i++) {
                JSONObject j = items.getJSONObject(i);
                String name = raw ? NamePolicy.fromStandardSegment(j.getString("Name"), true) : j.getString("Name");
                entries.add(new Entry(name, join(destination, name), j.getBoolean("IsDir"), j.optLong("Size"), parseTime(j.optString("ModTime"))));
            }
        } catch (JSONException e) {
            throw new IOException("無法讀取資料夾內容。");
        }
        return entries;
    }

    static long parseTime(String value) {
        try { return java.time.Instant.parse(value).toEpochMilli(); } catch (Exception e) { return 0; }
    }

                                                                                                                       
    static String friendlyError(String e) {
        String s = e == null ? "" : e.toLowerCase();
                                                                                       
        if (s.contains("invalid argument")) return "目的地不接受這個名稱，無法建立。";
        if (s.contains("too_long")) return "操作超過等待時間，已停止。這不一定是連線問題。";
        if (s.contains("permission denied") || s.contains("access denied") || s.contains("403")) return "沒有權限，請檢查帳號與資料夾權限。";
        if (s.contains("not found") || s.contains("not exist")) return "找不到這個位置。";
        if (s.contains("timeout") || s.contains("逾時")) return "連線逾時，請檢查網路與主機狀態。";
        if (s.contains("refused") || s.contains("no such host")) return "連不到主機，請確認位址與連接埠。";
        return "請檢查網路、連線設定與檔案權限。";
    }

    static Rclone.Result mkdir(Context c, String path) { return Rclone.run(c, "mkdir", "--", NamePolicy.toStandardPathIfRaw(c, path)); }

    static Rclone.Result stat(Context c, String path) { return Rclone.run(c, "lsjson", "--stat", "--", NamePolicy.toStandardPathIfRaw(c, path)); }

                                                                                                 
    static synchronized Rclone.Result rename(Context c, Entry entry, String name) {
        if (name == null || name.trim().isEmpty() || name.equals(".") || name.equals("..")
                || name.indexOf('/') >= 0 || name.indexOf(':') >= 0 || name.indexOf('\0') >= 0 || name.indexOf('\n') >= 0)
            return new Rclone.Result(1, "", "名稱不能空白，也不能包含 /、: 或換行。");
        if (TransferService.pathInUse(entry.path))
            return new Rclone.Result(1, "", "這個位置正有檔案在傳輸，請完成或取消後再改名。");
        if (isLocal(entry.path)) {
            File source = new File(entry.path), parent = source.getParentFile();
            if (parent == null) return new Rclone.Result(1, "", "這個位置不能重新命名。");
            File target = new File(parent, name);
            try {
                StructStat before = Os.lstat(source.getPath());
                if (source.getName().equals(name)) return new Rclone.Result(0, "", "");
                if (Settings.cardRefuses(name) && NamePolicy.isWindowsRestrictedCard(target.getPath()))
                    return new Rclone.Result(1, "", "這張記憶卡存不了結尾是句點或空格的名稱。");
                boolean caseAlias = false;
                try {
                    StructStat existing = Os.lstat(target.getPath());
                                                                                                    
                                                                                      
                    String[] names = parent.list();
                    boolean literalTarget = names == null || Arrays.asList(names).contains(name);
                    if (literalTarget || before.st_dev != existing.st_dev || before.st_ino != existing.st_ino
                            || !source.getName().equalsIgnoreCase(name))
                        return new Rclone.Result(1, "", "這裡已經有「" + name + "」。");
                    caseAlias = true;
                } catch (ErrnoException missing) { if (missing.errno != OsConstants.ENOENT) throw missing; }
                                                                                      
                if (caseAlias) {
                                                                                             
                                                                                         
                    File temporary;
                    do { temporary = new File(parent, ".rclonenext-rename-" + java.util.UUID.randomUUID()); }
                    while (java.nio.file.Files.exists(temporary.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS));
                    Os.rename(source.getPath(), temporary.getPath());
                    try { Os.rename(temporary.getPath(), target.getPath()); }
                    catch (ErrnoException failed) {
                        try { Os.rename(temporary.getPath(), source.getPath()); }
                        catch (ErrnoException rollback) {
                            return new Rclone.Result(1, "", "改名未完成，內容保留在「" + temporary.getName() + "」。");
                        }
                        throw failed;
                    }
                } else Os.rename(source.getPath(), target.getPath());
                return new Rclone.Result(0, "", "");
            } catch (ErrnoException error) {
                String reason = error.errno == OsConstants.ENOENT ? "找不到原本的檔案或資料夾。"
                        : error.errno == OsConstants.EACCES || error.errno == OsConstants.EPERM ? "沒有重新命名的權限。"
                        : error.errno == OsConstants.EROFS ? "這個儲存空間只能讀取。"
                        : error.errno == OsConstants.EINVAL ? "這個儲存空間不接受新名稱。" : "無法重新命名，請確認存取權限與新名稱。";
                return new Rclone.Result(1, "", reason);
            }
        }
        int separator = Math.max(entry.path.lastIndexOf('/'), entry.path.indexOf(':'));
        if (separator < 1 || entry.path.endsWith(":")) return new Rclone.Result(1, "", "這個位置不能重新命名。");
        String parent = entry.path.substring(0, separator + (entry.path.charAt(separator) == ':' ? 1 : 0));
        String target = join(parent, name);
        if (target.equals(entry.path)) return new Rclone.Result(0, "", "");
        boolean raw = NamePolicy.usesRawBackend(c, parent);
        Rclone.Result features = Rclone.run(c, "backend", "features", "--", raw ? NamePolicy.toStandardPath(parent) : parent);
        if (features.code != 0) return new Rclone.Result(features.code, "", friendlyError(features.err));
        try {
            JSONObject capabilities = new JSONObject(features.out).getJSONObject("Features");
            if (!capabilities.optBoolean(entry.dir ? "DirMove" : "Move"))
                return new Rclone.Result(1, "", "這個連線不支援直接重新命名" + (entry.dir ? "資料夾。" : "檔案。"));
                                                                                               
                                                                    
            Rclone.Result listed = Rclone.run(c, "lsjson", "--no-mimetype", "--no-modtime", "--retries", "1",
                    "--low-level-retries", "1", "--contimeout", Settings.connectTimeout(c), "--timeout", Settings.idleTimeout(c), "--", raw ? NamePolicy.toStandardPath(parent) : parent);
            if (listed.code != 0) return new Rclone.Result(listed.code, "", friendlyError(listed.err));
            JSONArray siblings = new JSONArray(listed.out);
            for (int i=0; i<siblings.length(); i++) {
                String existing = raw ? NamePolicy.fromStandardSegment(siblings.getJSONObject(i).getString("Name"), true) : siblings.getJSONObject(i).getString("Name");
                if (name.equals(existing) || capabilities.optBoolean("CaseInsensitive") && name.equalsIgnoreCase(existing))
                    return new Rclone.Result(1, "", "這裡已經有「" + name + "」。");
            }
        } catch (JSONException error) { return new Rclone.Result(1, "", "無法確認這個連線是否支援重新命名。"); }
        Rclone.Result result = Rclone.run(c, "moveto", "--ignore-existing", "--no-traverse", "--retries", "1",
                "--low-level-retries", "1", "--contimeout", Settings.connectTimeout(c), "--timeout", Settings.idleTimeout(c), "--",
                raw ? NamePolicy.toStandardPath(entry.path) : entry.path, raw ? NamePolicy.toStandardPath(target) : target);
        return result.code == 0 ? result : new Rclone.Result(result.code, "", friendlyError(result.err));
    }

                                                                                                                             
    static Rclone.Result delete(Context c, Entry e) { return Rclone.run(c, 3600, e.dir ? "purge" : "deletefile", "--", NamePolicy.toStandardPathIfRaw(c, e.path)); }

    static Rclone.Result version(Context c) { return Rclone.run(c, "version"); }

                                                                          
    static LinkedHashMap<String, String> remotes(Context c) {
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        Rclone.Result r = Rclone.run(c, "listremotes", "--long");
        if (r.code == 0) {
            for (String line : r.out.split("\n")) {
                String t = line.trim();
                int colon = t.indexOf(':');
                if (colon < 1) continue;
                map.put(t.substring(0, colon + 1), t.substring(colon + 1).trim());
            }
            return map;
        }
        r = Rclone.run(c, "listremotes");
        if (r.code == 0) for (String s : r.out.split("\n")) if (s.trim().endsWith(":")) map.put(s.trim(), "");
        return map;
    }

    static Rclone.Result deleteRemote(Context c, String remoteWithColon) {
        return Rclone.run(c, "config", "delete", "--", remoteWithColon.substring(0, remoteWithColon.length() - 1));
    }

    static final String[] NEW_REMOTE_TYPES = {"smb", "sftp", "webdav"};

                                                                                          
    static Rclone.Result createRemote(Context c, int type, String name, String host, String user, String pass, String extra) {
        ArrayList<String> args = new ArrayList<>(Arrays.asList("config", "create", "--obscure", "--non-interactive", "--",
                name, NEW_REMOTE_TYPES[type], type == 2 ? "url" : "host", host, "user", user, "pass", pass));
        if (!extra.isEmpty()) {
            args.add(type == 0 ? "domain" : type == 1 ? "port" : "vendor");
            args.add(extra);
        }
        return Rclone.run(c, args.toArray(new String[0]));
    }

    static final class SyncChange {
        static final int UPDATE = 0, DELETE = 1, FOLDER = 2, OTHER = 3;
        final int kind; final String object, action;
        SyncChange(int k, String o, String a) { kind = k; object = o; action = a; }
    }

       
                                                                                                     
                                                                                                           
       
    static SyncChange classify(String action, String object) {
        String a = action.toLowerCase();
                                                                                                             
                                                     
        if (a.contains("modification time")) return null;
        if (a.equals("copy")) return new SyncChange(SyncChange.UPDATE, object, action);
        if (a.contains("delete") || a.equals("rmdir") || a.contains("remove directory")) return new SyncChange(SyncChange.DELETE, object, action);
        if (a.equals("mkdir") || a.contains("make directory")) return new SyncChange(SyncChange.FOLDER, object, action);
        return new SyncChange(SyncChange.OTHER, object, action);
    }

                                                                                            
    static void enqueueAll(Context c, List<Entry> items, String target, boolean move) {
        for (Entry e : items) TransferService.validateTransfer(e.path, join(target, e.name), e.dir);
        for (Entry e : items) TransferService.enqueue(c, e.path, join(target, e.name), e.dir, move, false);
    }

                                                                                             
    static int importConfig(Context c, Uri uri) throws IOException {
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("無法開啟這個檔案。");
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > 2 * 1024 * 1024) throw new IOException("設定檔過大。");
            }
            String s = b.toString("UTF-8");
            if (s.startsWith("RCLONE_ENCRYPT") || !s.matches("(?s).*\\[[^\\]\\r\\n]+\\].*"))
                throw new IOException("請選擇未加密的 rclone 設定檔。");
            File tmp = new File(c.getFilesDir(), "import.conf");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(b.toByteArray()); }
            Rclone.Result check = Rclone.run(c, "--config", tmp.getAbsolutePath(), "listremotes");
            if (check.code != 0) { tmp.delete(); throw new IOException("無法讀取這份設定檔。"); }
            File target = new File(c.getFilesDir(), "rclone.conf");
            if (!tmp.renameTo(target)) throw new IOException("無法儲存設定。");
            int count = 0;
            for (String line : check.out.split("\n")) if (line.trim().endsWith(":")) count++;
            return count;
        }
    }

                                                                                      

    static final class Progress {
        boolean busy;
        long bytes = -1, total = -1;
        String speed = "";
        int waiting;
        String headline = "";
        float fraction() { return total > 0 && bytes >= 0 ? Math.min(1f, bytes / (float) total) : -1f; }
    }

    private static final java.util.regex.Pattern BYTES = java.util.regex.Pattern.compile("([\\d.]+) (B|KB|MB|GB)(?: / ([\\d.]+) (B|KB|MB|GB))?");
    private static final java.util.regex.Pattern SPEED = java.util.regex.Pattern.compile("([\\d.]+ (?:B|KB|MB|GB))/秒");
    private static final java.util.regex.Pattern QUEUE = java.util.regex.Pattern.compile("等待 (\\d+) 項$");

    static Progress progress() {
        Progress p = new Progress();
        p.busy = TransferService.busy();
        String s = TransferService.status();
        java.util.regex.Matcher q = QUEUE.matcher(s);
        if (q.find()) { p.waiting = Integer.parseInt(q.group(1)); s = s.substring(0, q.start()).replaceAll("[ ·]+$", ""); }
        p.headline = s;
        int dot = s.indexOf(" · ");
        if (dot > 0 && s.substring(0, dot).endsWith("中")) {
            String rest = s.substring(dot + 3);
            java.util.regex.Matcher m = BYTES.matcher(rest);
            if (m.lookingAt()) {
                p.bytes = bytes(m.group(1), m.group(2));
                if (m.group(3) != null) p.total = bytes(m.group(3), m.group(4));
            }
            java.util.regex.Matcher sp = SPEED.matcher(rest);
            if (sp.find()) p.speed = sp.group(1) + "/秒";
        }
        return p;
    }

    private static long bytes(String number, String unit) {
        double v;
        try { v = Double.parseDouble(number); } catch (NumberFormatException e) { return -1; }
        switch (unit) {
            case "KB": return (long) (v * 1024);
            case "MB": return (long) (v * 1024 * 1024);
            case "GB": return (long) (v * 1024 * 1024 * 1024);
            default: return (long) v;
        }
    }

    static String size(long n) {
        if (n < 1024) return n + " B";
        if (n < 1048576) return String.format(java.util.Locale.US, "%.1f KB", n / 1024.0);
        if (n < 1073741824) return String.format(java.util.Locale.US, "%.1f MB", n / 1048576.0);
        return String.format(java.util.Locale.US, "%.1f GB", n / 1073741824.0);
    }

    static final Map<String, String> TYPE_NAMES = new LinkedHashMap<>();
    static {
        String[][] names = {{"smb", "SMB"}, {"sftp", "SFTP"}, {"ftp", "FTP"}, {"webdav", "WebDAV"}, {"drive", "Google 雲端硬碟"},
                {"onedrive", "OneDrive"}, {"dropbox", "Dropbox"}, {"s3", "S3"}, {"b2", "Backblaze B2"}, {"box", "Box"},
                {"mega", "MEGA"}, {"pcloud", "pCloud"}, {"crypt", "加密"}, {"local", "本機"}, {"http", "HTTP"}, {"azureblob", "Azure Blob"}, {"gphotos", "Google 相簿"}};
        for (String[] n : names) TYPE_NAMES.put(n[0], n[1]);
    }

    static String typeName(String type) {
        String n = TYPE_NAMES.get(type);
        return n != null ? n : type;
    }

    static int typeIcon(String type) {
        if (type == null) return R.drawable.ic_cloud;
        switch (type) {
            case "smb": case "sftp": case "ftp": return R.drawable.ic_server;
            case "crypt": return R.drawable.ic_lock;
            case "local": case "alias": case "union": return R.drawable.ic_folder;
            default: return R.drawable.ic_cloud;
        }
    }
}
