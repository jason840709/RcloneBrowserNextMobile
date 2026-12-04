package tw.jason.rclone;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

   
                                                                                      
                                                                                          
                                                                                   
                  
  
                                                                                         
                                                                                          
                                                                                           
                                                                                       
                                                                                       
   
public final class NamePolicy {
    private NamePolicy() {}

    public static final char QUOTE = '\u201B';
    public static final char NULL_SYM = '\u2400';
    public static final char DEL_SYM = '\u2421';
    public static final char FULL_SLASH = '\uFF0F';
    public static final char FULL_DOT = '\uFF0E';

                                                                                    
    public static final char SFM_QUOTE = '\uF020';          
    public static final char SFM_ASTERISK = '\uF021';       
    public static final char SFM_COLON = '\uF022';          
    public static final char SFM_LT = '\uF023';             
    public static final char SFM_GT = '\uF024';             
    public static final char SFM_QUESTION = '\uF025';       
    public static final char SFM_BACKSLASH = '\uF026';      
    public static final char SFM_PIPE = '\uF027';           
    public static final char SFM_SPACE = '\uF028';                     
    public static final char SFM_PERIOD = '\uF029';                    

    public enum Direction { NONE, FORWARD, REVERSE }

                                                
    public static final class Caps {
        public final boolean rawBackend;
                                                                                                      
        public final boolean needsSfmChars;
                                                                                                       
        public final boolean needsSfmTrailing;
                                                                                                      
        public final boolean needsSfmSpace;
        public final boolean refusesWideChars;
        public final String kind;

        public Caps(boolean rawBackend, boolean needsSfmChars, boolean needsSfmTrailing, boolean refusesWideChars, String kind) {
            this(rawBackend, needsSfmChars, needsSfmTrailing, needsSfmTrailing, refusesWideChars, kind);
        }

        public Caps(boolean rawBackend, boolean needsSfmChars, boolean needsSfmDot, boolean needsSfmSpace, boolean refusesWideChars, String kind) {
            this.rawBackend = rawBackend;
            this.needsSfmChars = needsSfmChars;
            this.needsSfmTrailing = needsSfmDot;
            this.needsSfmSpace = needsSfmSpace;
            this.refusesWideChars = refusesWideChars;
            this.kind = kind;
        }
    }

                                                                                                   
    static final class RemoteInfo {
        final String type;
        final String vendor;
        final boolean hasCustomEncoding;

        RemoteInfo(String type, String vendor, boolean hasCustomEncoding) {
            this.type = type;
            this.vendor = vendor;
            this.hasCustomEncoding = hasCustomEncoding;
        }
    }

       
                                                                             
      
                                                                                                                   
                                                                                                                   
                                                                                                                    
                                                                                                               
                                                                                                                     
                                                                                                               
                                                                                    
      
                                                                                                                  
                                            
       
    public static final class Plan {
        public final Caps src;
        public final Caps dst;
        public final Direction charsDir;
        public final Direction dotDir;
        public final Direction spaceDir;
                                                       
        public final Direction trailingDir;
                                                                                                                  
                                                                                                               
        private final boolean charsReal, dotReal, spaceReal;

        Plan(Caps src, Caps dst) {
            this.src = src;
            this.dst = dst;
            this.charsDir = dir(src.needsSfmChars, dst.needsSfmChars);
            this.dotDir = dir(src.needsSfmTrailing, dst.needsSfmTrailing);
            this.spaceDir = dir(src.needsSfmSpace, dst.needsSfmSpace);
            this.trailingDir = dotDir;
            this.charsReal = charsDir == Direction.REVERSE || !src.needsSfmChars;
            this.dotReal = dotDir == Direction.REVERSE || !src.needsSfmTrailing;
            this.spaceReal = spaceDir == Direction.REVERSE || !src.needsSfmSpace;
        }

        private static Direction dir(boolean srcNeeds, boolean dstNeeds) {
            if (dstNeeds) return Direction.FORWARD;
            if (srcNeeds) return Direction.REVERSE;
            return Direction.NONE;
        }

        public boolean hasTransform() {
            return charsDir != Direction.NONE || dotDir != Direction.NONE || spaceDir != Direction.NONE;
        }

                                                                                                                  
        public boolean changesNames() {
            return (charsDir != Direction.NONE && charsReal) || (dotDir != Direction.NONE && dotReal) || (spaceDir != Direction.NONE && spaceReal);
        }

        public boolean refusesWideChars() {
            return dst.refusesWideChars;
        }

           
                                                                                                                 
                                                                                                              
                                                                                                      
           
        boolean dstLocalIgnoresCase;

                                                                                                              
        public List<String> caseArgs() {
            return dstLocalIgnoresCase ? Collections.singletonList("--ignore-case-sync") : Collections.<String>emptyList();
        }

                                                                                                                  
        public boolean refusesControlChars() {
            return "SMB (NAS)".equals(dst.kind);
        }

                                                                                                    
        public List<String> transformArgs() {
            ArrayList<String> args = new ArrayList<>();
            if (charsDir == Direction.FORWARD) {
                addPair(args, "all,replace=\":" + SFM_QUOTE);
                addPair(args, "all,replace=*:" + SFM_ASTERISK);
                addPair(args, "all,regex=:/" + SFM_COLON);
                addPair(args, "all,replace=<:" + SFM_LT);
                addPair(args, "all,replace=>:" + SFM_GT);
                addPair(args, "all,replace=?:" + SFM_QUESTION);
                addPair(args, "all,replace=\\:" + SFM_BACKSLASH);
                addPair(args, "all,replace=|:" + SFM_PIPE);
            } else if (charsDir == Direction.REVERSE) {
                addPair(args, "all,replace=" + SFM_QUOTE + ":\"");
                addPair(args, "all,replace=" + SFM_ASTERISK + ":*");
                addPair(args, "all,regex=" + SFM_COLON + "/:");
                addPair(args, "all,replace=" + SFM_LT + ":<");
                addPair(args, "all,replace=" + SFM_GT + ":>");
                addPair(args, "all,replace=" + SFM_QUESTION + ":?");
                addPair(args, "all,replace=" + SFM_BACKSLASH + ":\\");
                addPair(args, "all,replace=" + SFM_PIPE + ":|");
            }
            if (spaceDir == Direction.FORWARD) addPair(args, "all,regex= $/" + SFM_SPACE);
            else if (spaceDir == Direction.REVERSE) addPair(args, "all,regex=" + SFM_SPACE + "$/ ");
            if (dotDir == Direction.FORWARD) addPair(args, "all,regex=\\.$/" + SFM_PERIOD);
            else if (dotDir == Direction.REVERSE) addPair(args, "all,regex=" + SFM_PERIOD + "$/.");
            return args;
        }

        private static void addPair(List<String> args, String rule) {
            args.add("--name-transform");
            args.add(rule);
        }

                                                                                                                 
        public List<String> excludeArgs() {
            if (!dst.refusesWideChars && !refusesControlChars()) return Collections.emptyList();
            ArrayList<String> args = new ArrayList<>(8);
            if (dst.refusesWideChars) {
                args.add("--exclude");
                args.add(Settings.WIDE);
                args.add("--exclude");
                args.add(Settings.WIDE + "/**");
            }
            if (refusesControlChars()) {
                args.add("--exclude");
                args.add(CONTROL);
                args.add("--exclude");
                args.add(CONTROL + "/**");
            }
            return args;
        }

        public String rcloneSrc(String rawPath) {
            return src.rawBackend ? toStandardPath(rawPath) : rawPath;
        }

        public String rcloneDst(String rawPath) {
            return dst.rawBackend ? toStandardPath(rawPath) : rawPath;
        }

                                                                                                                       
        public String transformSegment(String segment) {
            if (segment == null || segment.isEmpty() || !hasTransform()) return segment;
            if (segment.equals(".") || segment.equals("..")) return segment;
            String s = segment;
            if (charsDir == Direction.FORWARD) s = forwardSfmChars(s);
            else if (charsDir == Direction.REVERSE) s = reverseSfmChars(s);
            if (spaceDir == Direction.FORWARD) s = forwardSfmSpace(s);
            else if (spaceDir == Direction.REVERSE) s = reverseSfmSpace(s);
            if (dotDir == Direction.FORWARD) s = forwardSfmDot(s);
            else if (dotDir == Direction.REVERSE) s = reverseSfmDot(s);
            return s;
        }

                                                                                 
        public String transformPath(String relative) {
            if (relative == null || relative.isEmpty() || !hasTransform()) return relative;
            return mapSegments(relative, true);
        }

           
                                                                                                              
                                                                                                                 
                                 
           
        public String inverseTransformPath(String relative) {
            if (relative == null || relative.isEmpty() || !changesNames()) return relative;
            return mapSegments(relative, false);
        }

        private String mapSegments(String relative, boolean forward) {
            String[] parts = relative.split("/", -1);
            boolean changed = false;
            for (int i = 0; i < parts.length; i++) {
                String p = parts[i];
                if (p.isEmpty()) continue;
                String mapped = forward ? transformSegment(p) : inverseSegment(p);
                if (!mapped.equals(p)) {
                    parts[i] = mapped;
                    changed = true;
                }
            }
            return changed ? joinSlash(parts) : relative;
        }

        private String inverseSegment(String segment) {
            if (segment == null || segment.isEmpty()) return segment;
            if (segment.equals(".") || segment.equals("..")) return segment;
            String s = segment;
            if (dotDir == Direction.FORWARD && dotReal) s = reverseSfmDot(s);
            else if (dotDir == Direction.REVERSE) s = forwardSfmDot(s);
            if (spaceDir == Direction.FORWARD && spaceReal) s = reverseSfmSpace(s);
            else if (spaceDir == Direction.REVERSE) s = forwardSfmSpace(s);
            if (charsDir == Direction.FORWARD && charsReal) s = reverseSfmChars(s);
            else if (charsDir == Direction.REVERSE) s = forwardSfmChars(s);
            return s;
        }

                                                              
        public String summaryText() {
            StringBuilder b = new StringBuilder();
            b.append("來源「").append(src.kind).append("」→ 目的地「").append(dst.kind).append("」：");
            b.append("關閉 rclone 預設名稱轉換（Raw），名稱原樣保留");
            boolean fwd = charsDir == Direction.FORWARD || dotDir == Direction.FORWARD || spaceDir == Direction.FORWARD;
            boolean rev = charsDir == Direction.REVERSE || dotDir == Direction.REVERSE || spaceDir == Direction.REVERSE;
            if (fwd) b.append("；目的地存不下的字元（半形 ? : * \" < > | \\、結尾的句點或空格）改存成 Mac 相容的替代字，Mac Finder 顯示原字元，同步回來時還原");
            if (rev) b.append("；來源的 Mac 替代字還原成原本的字元");
            b.append("。");
            if (dst.refusesWideChars) {
                b.append(" 目的地不接受 U+FFFF 以後的字元（多數表情符號），這類項目會略過並列出。");
            }
            return b.toString();
        }
    }

                                                                                                 

    static String forwardSfmChars(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char m = forwardSfmChar(c);
            if (m != 0) {
                if (b == null) { b = new StringBuilder(s.length()); b.append(s, 0, i); }
                b.append(m);
            } else if (b != null) b.append(c);
        }
        return b == null ? s : b.toString();
    }

    static String reverseSfmChars(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char m = reverseSfmChar(c);
            if (m != 0) {
                if (b == null) { b = new StringBuilder(s.length()); b.append(s, 0, i); }
                b.append(m);
            } else if (b != null) b.append(c);
        }
        return b == null ? s : b.toString();
    }

    static String forwardSfmDot(String s) {
        return !s.isEmpty() && s.charAt(s.length() - 1) == '.' ? s.substring(0, s.length() - 1) + SFM_PERIOD : s;
    }

    static String reverseSfmDot(String s) {
        return !s.isEmpty() && s.charAt(s.length() - 1) == SFM_PERIOD ? s.substring(0, s.length() - 1) + '.' : s;
    }

    static String forwardSfmSpace(String s) {
        return !s.isEmpty() && s.charAt(s.length() - 1) == ' ' ? s.substring(0, s.length() - 1) + SFM_SPACE : s;
    }

    static String reverseSfmSpace(String s) {
        return !s.isEmpty() && s.charAt(s.length() - 1) == SFM_SPACE ? s.substring(0, s.length() - 1) + ' ' : s;
    }

    static String forwardSfmTrailing(String s) {
        if (s.isEmpty()) return s;
        char last = s.charAt(s.length() - 1);
        if (last == ' ') return s.substring(0, s.length() - 1) + SFM_SPACE;
        if (last == '.') return s.substring(0, s.length() - 1) + SFM_PERIOD;
        return s;
    }

    static String reverseSfmTrailing(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char m = c == SFM_SPACE ? ' ' : c == SFM_PERIOD ? '.' : 0;
            if (m != 0) {
                if (b == null) { b = new StringBuilder(s.length()); b.append(s, 0, i); }
                b.append(m);
            } else if (b != null) b.append(c);
        }
        return b == null ? s : b.toString();
    }

    private static char forwardSfmChar(char c) {
        switch (c) {
            case '"': return SFM_QUOTE;
            case '*': return SFM_ASTERISK;
            case ':': return SFM_COLON;
            case '<': return SFM_LT;
            case '>': return SFM_GT;
            case '?': return SFM_QUESTION;
            case '\\': return SFM_BACKSLASH;
            case '|': return SFM_PIPE;
            default: return 0;
        }
    }

    private static char reverseSfmChar(char c) {
        switch (c) {
            case SFM_QUOTE: return '"';
            case SFM_ASTERISK: return '*';
            case SFM_COLON: return ':';
            case SFM_LT: return '<';
            case SFM_GT: return '>';
            case SFM_QUESTION: return '?';
            case SFM_BACKSLASH: return '\\';
            case SFM_PIPE: return '|';
            default: return 0;
        }
    }

                                                                                                              
    public static String describeConversion(String from, String to) {
        if (from == null || to == null || from.equals(to)) return "";
        ArrayList<String> items = new ArrayList<>();
        int n = Math.min(from.length(), to.length());
        for (int i = 0; i < n; i++) {
            char a = from.charAt(i), b = to.charAt(i);
            if (a == b) continue;
            String item = describePair(a, b);
            if (!items.contains(item)) items.add(item);
        }
        if (items.isEmpty()) return "已轉換為可逆名稱：" + to;
        StringBuilder out = new StringBuilder("可逆轉換：");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) out.append("、");
            out.append(items.get(i));
        }
        return out.toString();
    }

    private static String describePair(char from, char to) {
        return labelChar(from) + " → " + labelChar(to);
    }

    private static String labelChar(char c) {
        String code = String.format(Locale.ROOT, "U+%04X", (int) c);
        if (c == ' ') return "「空格」（" + code + "）";
        if (c == '.') return "結尾「.」（" + code + "）";
        if (c >= SFM_QUOTE && c <= SFM_PERIOD) return "Mac/SFM " + code;
        return "「" + c + "」（" + code + "）";
    }

                                                                                                

       
                                                                                               
                                                                                              
                                                 
       
    public static String toStandardSegment(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (raw.equals(".")) return String.valueOf(FULL_DOT);
        if (raw.equals("..")) return "\uFF0E\uFF0E";
        if (raw.equals("\uFF0E")) return "\u201B\uFF0E";
        if (raw.equals("\uFF0E\uFF0E")) return "\u201B\uFF0E\u201B\uFF0E";

        StringBuilder out = null;
        for (int i = 0; i < raw.length(); i++) {
            char r = raw.charAt(i);
            String rep = null;
            if (r == 0) rep = String.valueOf(NULL_SYM);
            else if (r == NULL_SYM || r == QUOTE) rep = QUOTE + "" + r;
            else if (r == '/') rep = String.valueOf(FULL_SLASH);
            else if (r == FULL_SLASH) rep = QUOTE + "" + FULL_SLASH;
            else if (r == 0x7F) rep = String.valueOf(DEL_SYM);
            else if (r == DEL_SYM) rep = QUOTE + "" + DEL_SYM;
            else if (r >= 1 && r <= 0x1F) rep = String.valueOf((char) (NULL_SYM + r));
            else if (r > NULL_SYM && r <= NULL_SYM + 0x1F) rep = QUOTE + "" + r;

            if (rep != null) {
                if (out == null) { out = new StringBuilder(raw.length() + 4); out.append(raw, 0, i); }
                out.append(rep);
            } else if (out != null) {
                out.append(r);
            }
        }
        return out == null ? raw : out.toString();
    }

       
                                                                                              
                                                                                               
       
    public static String fromStandardSegment(String std, boolean keepSlash) {
        if (std == null || std.isEmpty()) return "";
        if (std.equals("\uFF0E")) return ".";
        if (std.equals("\uFF0E\uFF0E")) return "..";
        if (std.equals("\u201B\uFF0E")) return "\uFF0E";
        if (std.equals("\u201B\uFF0E\u201B\uFF0E")) return "\uFF0E\uFF0E";

        StringBuilder out = null;
        boolean unquote = false;
        for (int i = 0; i < std.length(); i++) {
            char r = std.charAt(i);
            if (r == QUOTE) {
                if (out == null) { out = new StringBuilder(std.length()); out.append(std, 0, i); }
                if (unquote) { out.append(QUOTE); unquote = false; }
                else unquote = true;
                continue;
            }
            char decoded = 0;
            boolean replace = false;
            if (r == NULL_SYM) { decoded = unquote ? NULL_SYM : '\0'; replace = true; }
            else if (r == FULL_SLASH) { decoded = (unquote || keepSlash) ? FULL_SLASH : '/'; replace = true; }
            else if (r == DEL_SYM) { decoded = unquote ? DEL_SYM : (char) 0x7F; replace = true; }
            else if (r > NULL_SYM && r <= NULL_SYM + 0x1F) { decoded = unquote ? r : (char) (r - NULL_SYM); replace = true; }

            if (replace || unquote) {
                if (out == null) { out = new StringBuilder(std.length()); out.append(std, 0, i); }
                if (unquote && !replace) out.append(QUOTE);
                out.append(replace ? decoded : r);
                unquote = false;
            } else if (out != null) {
                out.append(r);
            }
        }
        if (unquote && out != null) out.append(QUOTE);
        return out == null ? std : out.toString();
    }

                                                                                                                    
    public static String toStandardPath(String path) {
        if (path == null || path.isEmpty()) return path;
        int prefixEnd = 0;
        if (path.startsWith("/")) {
            prefixEnd = 1;
        } else {
            int colon = path.indexOf(':');
            if (colon >= 1) {
                prefixEnd = colon + 1;
                if (prefixEnd < path.length() && path.charAt(prefixEnd) == '/') prefixEnd++;
            }
        }
        String prefix = path.substring(0, prefixEnd);
        String body = path.substring(prefixEnd);
        if (body.isEmpty()) return path;
        boolean trailingSlash = body.endsWith("/");
        String core = trailingSlash ? body.substring(0, body.length() - 1) : body;
        String[] parts = core.split("/", -1);
        boolean changed = false;
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.isEmpty() || p.equals(".") || p.equals("..")) continue;
            String enc = toStandardSegment(p);
            if (!enc.equals(p)) {
                parts[i] = enc;
                changed = true;
            }
        }
        if (!changed) return path;
        return prefix + joinSlash(parts) + (trailingSlash ? "/" : "");
    }

                                                                                                                     
    public static String fromStandardPath(String stdPath) {
        if (stdPath == null || stdPath.isEmpty()) return stdPath;
        boolean leading = stdPath.startsWith("/");
        boolean trailing = stdPath.length() > 1 && stdPath.endsWith("/");
        String core = stdPath;
        if (leading) core = core.substring(1);
        if (trailing) core = core.substring(0, core.length() - 1);
        if (core.isEmpty()) return stdPath;
        String[] parts = core.split("/", -1);
        boolean changed = false;
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.isEmpty()) continue;
            String dec = fromStandardSegment(p, true);
            if (!dec.equals(p)) {
                parts[i] = dec;
                changed = true;
            }
        }
        if (!changed) return stdPath;
        return (leading ? "/" : "") + joinSlash(parts) + (trailing ? "/" : "");
    }

    private static String joinSlash(String[] parts) {
        if (parts.length == 0) return "";
        if (parts.length == 1) return parts[0];
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) b.append('/');
            b.append(parts[i]);
        }
        return b.toString();
    }

                                                                                                 

    private static final Pattern CARD_PATH = Pattern.compile("^/storage/([0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})(/|$)");
    private static final Object PROBE_LOCK = new Object();
    private static Caps phoneEmulatedCaps;
    private static Boolean testEmulatedChars;
    private static Boolean testEmulatedTrailing;

                                                                                                     
    public static void setPhoneStorageCapsForTests(Boolean chars, Boolean trailing) {
        synchronized (PROBE_LOCK) {
            testEmulatedChars = chars;
            testEmulatedTrailing = trailing;
            phoneEmulatedCaps = null;
        }
    }

    public static Plan plan(Context c, String src, String dst) {
        Map<String, RemoteInfo> remotes = readRemotes(c);
        Caps s = capsFor(c, src, remotes, false);
        Caps d = capsFor(c, dst, remotes, true);
        Plan plan = new Plan(s, d);
        plan.dstLocalIgnoresCase = FileOps.isLocal(dst) && localIgnoresCase(dst);
        return plan;
    }

       
                                                                                                                
                                                                                              
       
    static final String CONTROL = "*{{[\\x{2400}-\\x{241F}\\x{2421}]}}*";

                                                                                                          
    public static boolean hasControlChars(String name) {
        if (name == null) return false;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch < 32 || ch == 127 || ch >= 0x2400 && ch <= 0x241F || ch == 0x2421) return true;
        }
        return false;
    }

    private static final HashMap<String, Boolean> LOCAL_CASE = new HashMap<>();
    private static Boolean localCaseForTests;
                                                                                                              
    public static void setLocalIgnoresCaseForTests(Boolean v) { synchronized (LOCAL_CASE) { localCaseForTests = v; LOCAL_CASE.clear(); } }

       
                                                                                                              
                                                                                                           
                                                                                                           
                                                                                             
       
    static boolean localIgnoresCase(String path) {
        if (path == null || !path.startsWith("/")) return false;
        Matcher m = CARD_PATH.matcher(path);
        boolean card = m.find(), shared = isEmulatedStorage(path);
        synchronized (LOCAL_CASE) {
            if (localCaseForTests != null) return localCaseForTests;
            File base = new File(path);
            while (base != null && !base.isDirectory()) base = base.getParentFile();
            String key = card ? "/storage/" + m.group(1) : shared ? "shared" : base == null ? path : base.getPath();
            Boolean known = LOCAL_CASE.get(key);
            if (known != null) return known;
            if (base == null) return card || shared;
            String tag = ".rclone-next-case-" + Long.toHexString(System.nanoTime());
            File lower = new File(base, tag + "-a"), upper = new File(base, tag + "-A");
            boolean created = false;
            try { created = lower.createNewFile(); } catch (java.io.IOException ignored) {}
            if (!created) return card || shared;
            boolean same = upper.exists();
            lower.delete();
            LOCAL_CASE.put(key, same);
            return same;
        }
    }

    public static boolean usesRawBackend(Context c, String path) {
        return capsFor(c, path, readRemotes(c), false).rawBackend;
    }

    static boolean usesSharePointArg(Context c, List<String> args) {
        if (args == null || args.isEmpty()) return false;
        boolean hasRemote = false;
        for (String arg : args) {
            if (arg == null || arg.isEmpty() || arg.startsWith("-") || arg.startsWith("/")) continue;
            if (arg.indexOf(':') >= 1) {
                hasRemote = true;
                break;
            }
        }
        if (!hasRemote) return false;
        return hasSharePointRemote(args, readRemotes(c));
    }

    static boolean hasSharePointRemote(List<String> args, Map<String, RemoteInfo> remotes) {
        if (args == null || remotes == null || remotes.isEmpty()) return false;
        for (String arg : args) {
            if (arg == null || arg.isEmpty() || arg.startsWith("-") || arg.startsWith("/")) continue;
            int colon = arg.indexOf(':');
            if (colon < 1) continue;
            String remoteName = arg.substring(0, colon);
            RemoteInfo info = remotes.get(remoteName);
            if (info != null && !info.hasCustomEncoding
                    && "webdav".equalsIgnoreCase(info.type)
                    && "sharepoint-ntlm".equalsIgnoreCase(info.vendor)) {
                return true;
            }
        }
        return false;
    }

    public static String toStandardPathIfRaw(Context c, String path) {
        return usesRawBackend(c, path) ? toStandardPath(path) : path;
    }

    public static boolean isWindowsRestrictedCard(String path) {
        String f = Settings.removableFormat(path);
        return f != null && !f.equals("other");
    }

    private static Caps capsFor(Context c, String path, Map<String, RemoteInfo> remotes, boolean checkWide) {
        Caps caps = detectCaps(path, remotes,
                checkWide && Settings.refusesWideChars(path),
                isEmulatedStorage(path) ? probePhoneStorage(path) : null);
                                                                                                                 
                                                                                                               
                                                                                                                
                                                                      
        if ("記憶卡".equals(caps.kind) && (caps.needsSfmTrailing || caps.needsSfmSpace)) {
            boolean[] keeps = cardKeepsTrailing(path);
            caps = new Caps(caps.rawBackend, caps.needsSfmChars, !keeps[0], !keeps[1], caps.refusesWideChars, caps.kind);
        }
        return caps;
    }

    private static final HashMap<String, boolean[]> CARD_TRAILING = new HashMap<>();
    private static boolean[] cardTrailingForTests;
                                                                                                                            
    public static void setCardKeepsTrailingForTests(Boolean v) { synchronized (CARD_TRAILING) { cardTrailingForTests = v == null ? null : new boolean[]{v, v}; CARD_TRAILING.clear(); } }
    public static void setCardKeepsTrailingForTests(boolean dot, boolean space) { synchronized (CARD_TRAILING) { cardTrailingForTests = new boolean[]{dot, space}; CARD_TRAILING.clear(); } }

       
                                                                                                                  
                                                                                                                    
                                                                                                                   
                         
       
    static boolean[] cardKeepsTrailing(String path) {
        Matcher m = CARD_PATH.matcher(path == null ? "" : path);
        if (!m.find()) return new boolean[]{false, false};
        synchronized (CARD_TRAILING) {
            if (cardTrailingForTests != null) return cardTrailingForTests.clone();
            String root = "/storage/" + m.group(1);
            boolean[] known = CARD_TRAILING.get(root);
            if (known != null) return known.clone();
            File base = new File(path);
            if (!base.isDirectory()) base = new File(root);
            String tag = ".rclone-next-probe-" + Long.toHexString(System.nanoTime());
            boolean[] keeps = new boolean[2];
            boolean wrote = false;
            String[] ends = {".", " "};
            for (int k = 0; k < 2; k++) {
                File d = new File(base, tag + ends[k]);
                if (!d.mkdir()) continue;
                wrote = true;
                String[] listed = base.list();
                if (listed != null) for (String n : listed) if (n.equals(tag + ends[k])) { keeps[k] = true; break; }
                d.delete();
                File shortened = new File(base, tag);
                if (shortened.isDirectory()) shortened.delete();
            }
            if (wrote) CARD_TRAILING.put(root, keeps.clone());
            return keeps;
        }
    }

    static boolean isEmulatedStorage(String path) {
        if (path == null) return false;
        return path.equals(FileOps.PHONE) || path.startsWith(FileOps.PHONE + "/")
                || path.equals("/sdcard") || path.startsWith("/sdcard/")
                || path.startsWith("/storage/emulated/");
    }

                                                                                 
    static Caps detectCaps(String path, Map<String, RemoteInfo> remotes, boolean wideRefused, Caps emulatedCaps) {
        if (path == null || path.isEmpty()) return new Caps(true, false, false, false, "本機");
        if (path.startsWith("/")) {
            Matcher m = CARD_PATH.matcher(path);
            if (m.find()) {
                String fmt = Settings.removableFormat(path);
                if ("other".equals(fmt)) return new Caps(true, false, false, false, "記憶卡");
                return new Caps(true, true, true, wideRefused, "記憶卡");
            }
            if (isEmulatedStorage(path)) {
                return emulatedCaps != null ? emulatedCaps : new Caps(true, true, false, false, "手機儲存空間");
            }
            return new Caps(true, false, false, false, "手機內部目錄");
        }
        int colon = path.indexOf(':');
        if (colon < 1) return new Caps(true, false, false, false, "連線");
        String remoteName = path.substring(0, colon);
        RemoteInfo info = remotes == null ? null : remotes.get(remoteName);
        if (info == null) return new Caps(false, false, false, false, "連線");
        if (info.hasCustomEncoding) return new Caps(false, false, false, false, FileOps.typeName(info.type));
        String t = info.type == null ? "" : info.type.toLowerCase(Locale.ROOT);
        switch (t) {
            case "smb":
                return new Caps(true, true, true, false, "SMB (NAS)");
            case "sftp":
            case "ftp":
            case "drive":
                return new Caps(true, false, false, false, FileOps.typeName(t));
            case "webdav":
                if ("sharepoint-ntlm".equalsIgnoreCase(info.vendor)) {
                    return new Caps(false, true, true, false, "SharePoint");
                }
                return new Caps(true, false, false, false, "WebDAV");
            case "local":
                return new Caps(true, false, false, false, "本機遠端");
            default:
                return new Caps(false, false, false, false, FileOps.typeName(t));
        }
    }

       
                                                                                                 
                                                                       
       
    private static Caps probePhoneStorage(String path) {
        synchronized (PROBE_LOCK) {
            if (testEmulatedChars != null || testEmulatedTrailing != null) {
                boolean ch = testEmulatedChars != null ? testEmulatedChars : true;
                boolean tr = testEmulatedTrailing != null ? testEmulatedTrailing : false;
                return new Caps(true, ch, tr, false, "手機儲存空間");
            }
            if (phoneEmulatedCaps != null) return phoneEmulatedCaps;

            File base = new File(path);
            if (!base.isDirectory()) base = base.getParentFile();
            if (base == null || !base.isDirectory()) base = new File(FileOps.DOWNLOADS);
            if (!base.isDirectory()) base = new File(FileOps.PHONE);
            String tag = ".rclone-next-probe-" + Long.toHexString(System.nanoTime());
            File plain = new File(base, tag);
            if (!plain.mkdir()) {
                                                                                                  
                return new Caps(true, true, true, false, "手機儲存空間");
            }
            plain.delete();

                                                                                                     
                                                                                                     
                                                                                                     
                                                                                               
            File qFile = new File(base, tag + "-?.tmp");
            boolean refusesChars = true;
            try { refusesChars = !qFile.createNewFile(); } catch (java.io.IOException e) { refusesChars = true; }
            qFile.delete();

            File dDir = new File(base, tag + ".");
            boolean refusesTrailing = true;
            if (dDir.mkdir()) {
                String[] listed = base.list();
                boolean foundExact = false;
                if (listed != null) for (String name : listed) if (name.equals(tag + ".")) { foundExact = true; break; }
                refusesTrailing = !foundExact;
                dDir.delete();
                                                                                              
                File stripped = new File(base, tag);
                if (stripped.isDirectory()) stripped.delete();
            }
            phoneEmulatedCaps = new Caps(true, refusesChars, refusesTrailing, false, "手機儲存空間");
            return phoneEmulatedCaps;
        }
    }

                                                                                                             
    static Map<String, RemoteInfo> readRemotes(Context c) {
        if (c == null) return Collections.emptyMap();
        try {
            File cfg = Rclone.config(c);
            if (!cfg.isFile()) return Collections.emptyMap();
            return parseConfigText(new String(Files.readAllBytes(cfg.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    static Map<String, RemoteInfo> parseConfigText(String text) {
        HashMap<String, RemoteInfo> out = new HashMap<>();
        String section = null, type = "", vendor = "";
        boolean customEnc = false;
        for (String rawLine : text.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue;
            if (line.startsWith("[") && line.endsWith("]") && line.length() > 2) {
                if (section != null) out.put(section, new RemoteInfo(type, vendor, customEnc));
                section = line.substring(1, line.length() - 1).trim();
                type = "";
                vendor = "";
                customEnc = false;
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0 || section == null) continue;
            String k = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String v = line.substring(eq + 1).trim();
            if (k.equals("type")) type = v;
            else if (k.equals("vendor")) vendor = v;
            else if (k.equals("encoding") && !v.isEmpty()) customEnc = true;
        }
        if (section != null) out.put(section, new RemoteInfo(type, vendor, customEnc));
        return out;
    }
}
