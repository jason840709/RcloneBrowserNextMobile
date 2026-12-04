package tw.jason.rclone;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.List;

   
                                                                                                 
                                                           
   
public final class Settings {
    private Settings() {}

    static final String FILE = "settings";
    static final String ACCENT = "accent", NIGHT = "night", ICON_FOLLOWS = "iconFollows", DENSE = "dense",
            THUMBNAILS = "thumbnails", HIDDEN = "hidden", START_AT = "startAt", BACK_EXIT = "backExit",
            TRANSFERS = "transfers", CHECKERS = "checkers", COMPARE = "compare", BWLIMIT = "bwlimitMB", SLOW_NETWORK = "slowNetwork", ASK_MOBILE = "askMobileData",
            BOOKMARKS = "bookmarks", CONFIG_STAMP = "configStamp";

    static final String PURPLE = "purple", BLUE = "blue", GREEN = "green";
    static final int NIGHT_SYSTEM = 0, NIGHT_LIGHT = 1, NIGHT_DARK = 2;
    static final int START_LAST = 0, START_HOME = 1;
    static final int BACK_EXIT_NOW = 0, BACK_EXIT_TWICE = 1;
    static final int DEFAULT_TRANSFERS = 4;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(FILE, Context.MODE_PRIVATE); }

    static String accent(Context c) { return prefs(c).getString(ACCENT, PURPLE); }
    static int night(Context c) { return prefs(c).getInt(NIGHT, NIGHT_SYSTEM); }
    static boolean iconFollows(Context c) { return prefs(c).getBoolean(ICON_FOLLOWS, false); }
    static boolean dense(Context c) { return prefs(c).getBoolean(DENSE, false); }
    static boolean thumbnails(Context c) { return prefs(c).getBoolean(THUMBNAILS, true); }
    static boolean hidden(Context c) { return prefs(c).getBoolean(HIDDEN, false); }
    static int startAt(Context c) { return prefs(c).getInt(START_AT, START_LAST); }
    static int backExit(Context c) { return prefs(c).getInt(BACK_EXIT, BACK_EXIT_NOW); }
    static boolean askMobileData(Context c) { return prefs(c).getBoolean(ASK_MOBILE, false); }

                                                                                                 

                                                              
    static int transfers(Context c) {
        int n = prefs(c).getInt(TRANSFERS, DEFAULT_TRANSFERS);
        return n >= 1 && n <= 16 ? n : DEFAULT_TRANSFERS;
    }

       
                                                                                                   
                                                                                              
       
    static int checkers(Context c) {
        int n = prefs(c).getInt(CHECKERS, 0);
        return n >= 1 && n <= 64 ? n : Math.max(8, transfers(c) * 2);
    }

                                                                                                  
                                                                                                    
                                                                                                        
                                                                                                 
                                                                                                      
                        

    public static final int COMPARE_DEFAULT = 0, COMPARE_SIZE = 1, COMPARE_CHECKSUM = 2;
    static final String[] COMPARE_NAMES = {"大小與修改時間（預設）", "只比對大小", "大小與內容"};

    static int compare(Context c) {
        int n = prefs(c).getInt(COMPARE, COMPARE_DEFAULT);
        return n >= 0 && n < COMPARE_NAMES.length ? n : COMPARE_DEFAULT;
    }

    static String compareName(int mode) { return COMPARE_NAMES[mode >= 0 && mode < COMPARE_NAMES.length ? mode : 0]; }

                                                                                                                 
    public static List<String> compareFlags(int mode) {
        ArrayList<String> a = new ArrayList<>();
        if (mode == COMPARE_SIZE) a.add("--size-only");
        else if (mode == COMPARE_CHECKSUM) a.add("--checksum");
        return a;
    }

       
                                                                                                       
                                                                                                       
                                                                                                    
                                          
       
    static String modifyWindow(String src, String dst) {
        String a = removableFormat(src), b = removableFormat(dst);
                                                                                      
        if ("vfat".equals(a) || "vfat".equals(b) || "".equals(a) || "".equals(b)) return "2s";
        if ("exfat".equals(a) || "exfat".equals(b)) return "10ms";
        return null;
    }

                                                                                                                            
    static String removableFormat(String path) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^/storage/([0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})(/|$)").matcher(path == null ? "" : path);
        if (!m.find()) return null;
        try {
            return formatFromMounts(new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("/proc/self/mounts")), java.nio.charset.StandardCharsets.UTF_8), m.group(1));
        } catch (Exception e) { return ""; }
    }

                                                                                                  
    public static String formatFromMounts(String mounts, String id) {
        for (String line : mounts.split("\n")) {
            String[] f = line.split(" ");
            if (f.length < 3 || !f[1].endsWith("/" + id)) continue;
            String type = f[2].toLowerCase(java.util.Locale.ROOT);
            if (type.equals("vfat") || type.equals("msdos") || type.equals("fat")) return "vfat";
            if (type.equals("exfat") || type.equals("sdfat") || type.equals("texfat")) return "exfat";
            if (!type.startsWith("fuse") && !type.equals("sdcardfs")) return "other";
        }
        return "";
    }

                                                                                                        
                                                                                                             
                                                                                                             
                                                                                                         

       
                                                                                                     
                                                                                                 
       
    static List<String> cardNameFilters(String dst) {
        ArrayList<String> a = new ArrayList<>();
        String f = removableFormat(dst);
        if (f == null || f.equals("other")) return a;
        if (refusesWideChars(dst)) for (String p : new String[]{WIDE, WIDE + "/**"}) { a.add("--exclude"); a.add(p); }
        return a;
    }

                                                                                                    
    static final String WIDE = "*{{[\\x{10000}-\\x{10FFFF}]}}*";

    private static final java.util.HashMap<String, Boolean> WIDE_REFUSED = new java.util.HashMap<>();
    private static Boolean wideForTests;
                                                                                                                         
    public static void setWideCharsRefusedForTests(Boolean v) { synchronized (WIDE_REFUSED) { wideForTests = v; WIDE_REFUSED.clear(); } }

       
                                                                                                                  
                                                                                                                   
                                                                                                                     
                                                                                                                 
                                                                                                                  
                                                                                                                    
                                                                                                             
                                                                                          
       
    static boolean refusesWideChars(String dst) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})(/|$)").matcher(dst == null ? "" : dst);
        if (!m.find()) return false;
        synchronized (WIDE_REFUSED) {
            if (wideForTests != null) return wideForTests;
            Boolean known = WIDE_REFUSED.get(m.group(1));
            if (known != null) return known;
            java.io.File base = new java.io.File(dst);
            if (!base.isDirectory()) base = new java.io.File(m.group(1));
            String tag = ".rclone-next-test-" + Long.toHexString(System.nanoTime());
            java.io.File plain = new java.io.File(base, tag), wide = new java.io.File(base, tag + "-\uD83D\uDE00");
            boolean refused = false;
            if (plain.mkdir()) {
                refused = !wide.mkdir();
                wide.delete();
                plain.delete();
                WIDE_REFUSED.put(m.group(1), refused);
            }
                                                                                                         
            return refused;
        }
    }

                                                
    static boolean hasWideChars(String name) {
        for (int i = 0; i < name.length(); i++) if (Character.isHighSurrogate(name.charAt(i))) return true;
        return false;
    }

    static final String NAS_REFUSES_CONTROL = "名稱裡有看不見的控制字元（或代表它的符號 ␀–␡），NAS 會把這種名稱列成一串代號，無法可靠保存，所以略過，沒有複製，也沒有改名；資料夾裡的檔案一起略過。";
    static final String CARD_REFUSES_WIDE = "這張記憶卡不接受名稱裡的表情符號等特殊字元（U+FFFF 以後的字元），所以略過，沒有複製，也沒有改名；資料夾裡的檔案一起略過。";

                                                                                          
    static boolean cardRefuses(String name) { return name.endsWith(".") || name.endsWith(" "); }

    static final String CARD_REFUSES = "記憶卡不支援結尾為句點或空格的名稱（系統會自動截掉結尾），因此直接略過、不改名。";

                                                                                             
    static List<String> compareArgs(Context c, String src, String dst) {
        List<String> a = compareFlags(compare(c));
        String window = modifyWindow(src, dst);
        if (window != null) { a.add("--modify-window"); a.add(window); }
        return a;
    }

                                                                            
    static int bandwidthMB(Context c) {
        int n = prefs(c).getInt(BWLIMIT, 0);
        return Math.max(0, n);
    }

                                                                                                      
    static boolean slowNetwork(Context c) { return prefs(c).getBoolean(SLOW_NETWORK, false); }
    static String connectTimeout(Context c) { return slowNetwork(c) ? "60s" : "15s"; }
    static String idleTimeout(Context c) { return slowNetwork(c) ? "300s" : "60s"; }
                                                          
    static String listConnectTimeout(Context c) { return slowNetwork(c) ? "45s" : "10s"; }
    static String listIdleTimeout(Context c) { return slowNetwork(c) ? "90s" : "20s"; }

                                                                                                  

    static List<String> bookmarks(Context c) {
        ArrayList<String> out = new ArrayList<>();
        String raw = prefs(c).getString(BOOKMARKS, null);
        if (raw == null) { out.add(FileOps.DOWNLOADS); return out; }
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {}
        return out;
    }

    static void setBookmarks(Context c, List<String> paths) {
        prefs(c).edit().putString(BOOKMARKS, new JSONArray(paths).toString()).apply();
    }

    static boolean isBookmarked(Context c, String path) { return bookmarks(c).contains(path); }

    static void toggleBookmark(Context c, String path) {
        List<String> b = bookmarks(c);
        if (!b.remove(path)) b.add(path);
        setBookmarks(c, b);
    }

                                                                                         
    static void migrate(Context c, SharedPreferences old) {
        SharedPreferences p = prefs(c);
        if (p.contains("migrated")) return;
        SharedPreferences.Editor e = p.edit().putBoolean("migrated", true);
        if (old.contains("hidden")) e.putBoolean(HIDDEN, old.getBoolean("hidden", false));
        e.apply();
    }
}
