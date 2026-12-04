package tw.jason.rclone.tests;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.FileObserver;
import android.system.Os;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import tw.jason.rclone.MainActivity;
import tw.jason.rclone.TransferService;
import tw.jason.rclone.Rclone;

                                                                                         
public final class OperationTests extends Instrumentation {
    private final StringBuilder log = new StringBuilder();
    private File root;
    private Activity activity;
    private int passes;
    private String fixtureRoot;
    private FileObserver observer;

    @Override public void onCreate(Bundle args) { super.onCreate(args); fixtureRoot=args==null?null:args.getString("fixtureRoot"); start(); }
    private void check(boolean ok, String text) {
        if (!ok) throw new AssertionError(text);
        log.append("PASS: ").append(text).append('\n'); passes++;
    }
    @Override public void onStart() {
        Bundle result = new Bundle(); int status = Activity.RESULT_OK;
        try {
            Context context = getTargetContext();
            root = new File(fixtureRoot==null ? context.getCacheDir() : new File(fixtureRoot), "operation-tests-" + System.currentTimeMillis());
            check(root.mkdirs(), "create isolated fixture");
            File control = new File(root, "control-old"), direct = new File(root, "control-new");
            check(control.mkdir(), "create direct-rename control");
            Os.rename(control.getPath(), direct.getPath());
            check(direct.isDirectory() && !control.exists(), "filesystem itself supports direct directory rename");
            File engineControl = new File(root, "engine-old"), engineDirect = new File(root, "engine-new");
            check(new File(engineControl, "child").mkdirs(), "create unfiltered engine control");
            check(Rclone.run(context, "moveto", "--ignore-existing", "--", engineControl.getPath(), engineDirect.getPath()).code == 0
                    && !engineControl.exists() && new File(engineDirect, "child").isDirectory(), "same engine without transfer filters renames whole folder");
            File source = new File(root, "old"), child = new File(source, "nested");
            check(child.mkdirs(), "create folder with a nested file");
            Files.write(new File(child, "file.txt").toPath(), "unchanged".getBytes(StandardCharsets.UTF_8));
            long inode = Os.stat(source.getPath()).st_ino;
            final java.util.concurrent.atomic.AtomicInteger events = new java.util.concurrent.atomic.AtomicInteger();
            observer = new FileObserver(root.getPath(), FileObserver.CREATE | FileObserver.MOVED_TO) {
                @Override public void onEvent(int event, String path) { if ("new".equals(path)) events.getAndUpdate(value -> value | event); }
            };
            observer.startWatching();
            Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = startActivitySync(intent);
            waitForIdleSync(); SystemClock.sleep(600);
            final Throwable[] problem = new Throwable[1];
            runOnMainSync(() -> {
                try {
                    Field panes = MainActivity.class.getDeclaredField("panes"); panes.setAccessible(true);
                    Object pane = ((Object[]) panes.get(activity))[0];
                    Field path = pane.getClass().getDeclaredField("path"); path.setAccessible(true); path.set(pane, root.getPath());
                    Class<?> entry = Class.forName("tw.jason.rclone.FileOps$Entry");
                    Constructor<?> make = entry.getDeclaredConstructor(String.class, String.class, boolean.class, long.class, long.class); make.setAccessible(true);
                    Object item = make.newInstance("old", source.getPath(), true, 0L, 0L);
                    Method rename = MainActivity.class.getDeclaredMethod("rename", pane.getClass(), entry); rename.setAccessible(true);
                    rename.invoke(activity, pane, item);
                    View decor = activity.getWindow().getDecorView();
                    EditText edit = findEdit(decor); if (edit == null) throw new AssertionError("Rename input missing");
                    edit.setText("new");
                    View button = findText(decor, "確定"); if (button == null) throw new AssertionError("Rename confirm missing");
                    while (!button.isClickable() && button.getParent() instanceof View) button = (View) button.getParent();
                    if (!button.performClick()) throw new AssertionError("Rename confirm did not click");
                } catch (Throwable error) { problem[0] = error; }
            });
            if (problem[0] != null) throw new RuntimeException(problem[0]);
            File destination = new File(root, "new");
            long deadline = SystemClock.elapsedRealtime() + 20000;
            while (SystemClock.elapsedRealtime() < deadline && (!new File(destination, "nested/file.txt").isFile() || TransferService.busy())) SystemClock.sleep(50);
            log.append("RENAME_RESULT: source=").append(source.exists()).append(" destination=").append(destination.exists()).append(" status=").append(TransferService.status()).append('\n');
            check(new File(destination, "nested/file.txt").isFile(), "Rename dialog completes with expected destination contents");
            long after = Os.stat(destination.getPath()).st_ino;
            log.append("DIRECTORY_INODE: before=").append(inode).append(" after=").append(after).append('\n');
            SystemClock.sleep(200);
            log.append("DESTINATION_EVENTS: ").append(events.get()).append('\n');
            check((events.get() & FileObserver.MOVED_TO) != 0 && (events.get() & FileObserver.CREATE) == 0, "Rename moves the directory itself instead of creating a new directory and moving its contents");
            check(!source.exists(), "renamed source path no longer exists");
            check(new String(Files.readAllBytes(new File(destination, "nested/file.txt").toPath()), StandardCharsets.UTF_8).equals("unchanged"), "renamed contents unchanged");
            testRenames(context);
            testMove(context);
            testRemote(context);
            log.append("TOTAL PASS: ").append(passes).append(" assertions\n");
        } catch (Throwable error) {
            status = Activity.RESULT_CANCELED; log.append("FAIL: ").append(error).append('\n');
        } finally {
            if (observer != null) observer.stopWatching();
            if (activity != null) runOnMainSync(() -> activity.finish());
            if (!TransferService.busy()) remove(root);
        }
        result.putString("stream", log.toString()); finish(status, result);
    }
    private Rclone.Result rename(Context context, String path, boolean directory, String name) throws Exception {
        Class<?> ops=Class.forName("tw.jason.rclone.FileOps"), entry=Class.forName("tw.jason.rclone.FileOps$Entry");
        Constructor<?> make=entry.getDeclaredConstructor(String.class,String.class,boolean.class,long.class,long.class);make.setAccessible(true);
        Object item=make.newInstance(new File(path).getName(),path,directory,0L,0L);
        Method method=ops.getDeclaredMethod("rename",Context.class,entry,String.class);method.setAccessible(true);
        return (Rclone.Result)method.invoke(null,context,item,name);
    }
    private void testRenames(Context context) throws Exception {
        File source=new File(root,"original.txt"), collision=new File(root,"existing.txt");
        Files.write(source.toPath(),"source".getBytes(StandardCharsets.UTF_8));Files.write(collision.toPath(),"destination".getBytes(StandardCharsets.UTF_8));
        check(rename(context,source.getPath(),false,"existing.txt").code!=0 && source.isFile()
                && new String(Files.readAllBytes(collision.toPath()),StandardCharsets.UTF_8).equals("destination"),"existing destination is never overwritten");
        check(rename(context,source.getPath(),false,"../outside").code!=0 && source.isFile(),"rename cannot change parent or escape fixture");
        long time=source.lastModified();
        check(rename(context,source.getPath(),false,"名稱 有空白.txt").code==0,"file rename supports Unicode and spaces");
        File named=new File(root,"名稱 有空白.txt");
        check(named.lastModified()==time && new String(Files.readAllBytes(named.toPath()),StandardCharsets.UTF_8).equals("source"),"rename preserves file content and modification time");
        File folder=new File(root,"CaseFolder");check(folder.mkdir(),"create case-only fixture");
        check(rename(context,folder.getPath(),true,"casefolder").code==0 && java.util.Arrays.asList(root.list()).contains("casefolder"),"case-only rename changes spelling on disk");
        check(rename(context,new File(root,"missing").getPath(),true,"not-created").code!=0 && !new File(root,"not-created").exists(),"missing source does not create destination");
        if(fixtureRoot!=null) check(rename(context,named.getPath(),false,"bad.").code!=0 && named.isFile() && !new File(root,"bad").exists(),"card-incompatible name is rejected without silently shortening it");
    }
    private void testMove(Context context) throws Exception {
        File source=new File(root,"move-old"), target=new File(root,"move-new");
        check(new File(source,"child").mkdirs(),"create same-volume move fixture");
        Files.write(new File(source,"child/file.txt").toPath(),new byte[]{1,2,3});
        final java.util.concurrent.atomic.AtomicInteger events=new java.util.concurrent.atomic.AtomicInteger();
        FileObserver watch=new FileObserver(root.getPath(),FileObserver.CREATE|FileObserver.MOVED_TO) {
            @Override public void onEvent(int event,String path){if("move-new".equals(path))events.getAndUpdate(value->value|event);}
        };
        watch.startWatching();
        try {
            String id=TransferService.enqueue(context,source.getPath(),target.getPath(),true,true,false);
            long end=SystemClock.elapsedRealtime()+15000;
            while(TransferService.busy() && SystemClock.elapsedRealtime()<end)SystemClock.sleep(50);
            SystemClock.sleep(150);
            check(!source.exists() && new File(target,"child/file.txt").isFile(),"same-volume queued move completes");
            check((events.get()&FileObserver.MOVED_TO)!=0 && (events.get()&FileObserver.CREATE)==0,"queued folder move also moves directory itself without recreating it");
            org.json.JSONObject summary=TransferService.details(context,id).getJSONObject("summary");
            check(summary.getBoolean("directoryMoved") && !TransferService.status().contains("沒有新增檔案"),"whole-folder move recorded accurately instead of reporting zero files moved");
            File merging=new File(root,"merge-old"), existing=new File(root,"merge-new");
            check(merging.mkdir() && existing.mkdir(),"create existing-target folder move fixture");
            Files.write(new File(merging,"same.txt").toPath(),new byte[]{1});Files.write(new File(existing,"same.txt").toPath(),new byte[]{2});
            Files.write(new File(merging,"new.txt").toPath(),new byte[]{3});
            TransferService.enqueue(context,merging.getPath(),existing.getPath(),true,true,false);
            end=SystemClock.elapsedRealtime()+15000;while(TransferService.busy() && SystemClock.elapsedRealtime()<end)SystemClock.sleep(50);
            check(new File(merging,"same.txt").isFile() && Files.readAllBytes(new File(existing,"same.txt").toPath())[0]==2,"existing-target move still preserves both same-name files");
            check(new File(existing,"new.txt").isFile() && !new File(merging,"new.txt").exists(),"existing-target move still merges only non-conflicting files");
            if (fixtureRoot == null) {
                File link = new File(root,"move-link"); Os.symlink(target.getPath(),link.getPath());
                Class<?> jobType=Class.forName("tw.jason.rclone.TransferService$Job");
                Constructor<?> make=jobType.getDeclaredConstructor(String.class,String.class,boolean.class,boolean.class,boolean.class,String.class);make.setAccessible(true);
                Object job=make.newInstance(link.getPath(),new File(root,"move-link-new").getPath(),true,true,false,TransferService.MOVE);
                Method fast=TransferService.class.getDeclaredMethod("sameVolumeMove",jobType);fast.setAccessible(true);
                check(!(Boolean)fast.invoke(null,job),"symlink source cannot bypass transfer filters as a same-volume directory");
            }
        } finally {watch.stopWatching();}
    }
    private void testRemote(Context context) throws Exception {
        File served=new File(context.getCacheDir(),"operation-dav-"+System.currentTimeMillis());
        File source=new File(served,"old/child");check(source.mkdirs(),"create loopback WebDAV fixture");
        Files.write(new File(source,"file.txt").toPath(),"remote-content".getBytes(StandardCharsets.UTF_8));
        File config=Rclone.config(context);byte[] before=Files.readAllBytes(config.toPath());
        java.lang.Process server=Rclone.start(context,java.util.Arrays.asList("serve","webdav","--addr","127.0.0.1:19844","--user","fixture","--pass","fixture-only","--",served.getPath()));
        Thread drain=new Thread(()->{try(java.io.InputStream in=server.getInputStream()){byte[] b=new byte[4096];while(in.read(b)>=0){}}catch(Exception ignored){}});drain.start();
        try {
            boolean ready=false;
            for(int i=0;i<50;i++){try(java.net.Socket socket=new java.net.Socket()){socket.connect(new java.net.InetSocketAddress("127.0.0.1",19844),100);ready=true;break;}catch(java.io.IOException error){SystemClock.sleep(100);}}
            check(ready,"loopback WebDAV server ready");
            check(Rclone.run(context,"config","create","operation_fixture","webdav","url","http://127.0.0.1:19844","vendor","other","user","fixture","pass","fixture-only","--non-interactive").code==0,"configure synthetic WebDAV remote");
            long inode=Os.stat(new File(served,"old").getPath()).st_ino;
            Rclone.Result result=rename(context,"operation_fixture:old",true,"new");
            log.append("REMOTE_RENAME: ").append(result.code).append(' ').append(result.err).append('\n');
            check(result.code==0 && !new File(served,"old").exists() && Os.stat(new File(served,"new").getPath()).st_ino==inode,"remote folder renamed server-side without recreating directory");
            check(new String(Files.readAllBytes(new File(served,"new/child/file.txt").toPath()),StandardCharsets.UTF_8).equals("remote-content"),"remote rename preserves contents");
            check(rename(context,"operation_fixture:new",true,"new").code==0,"unchanged remote name is a no-op");
            check(Rclone.run(context,"mkdir","--","operation_fixture:collision").code==0 && new File(served,"collision").isDirectory(),"create remote name collision through the server API");
            Rclone.Result collision=rename(context,"operation_fixture:new",true,"collision");
            log.append("REMOTE_COLLISION: ").append(collision.code).append(' ').append(collision.err).append('\n');
            check(collision.code!=0 && new File(served,"new/child/file.txt").isFile(),"remote collision does not merge folders");
            Rclone.run(context,"config","update","operation_fixture","pass","wrong-fixture-password","--non-interactive");
            check(rename(context,"operation_fixture:new",true,"auth-denied").code!=0 && new File(served,"new/child/file.txt").isFile() && !new File(served,"auth-denied").exists(),"authentication failure is not treated as an absent target");
        } finally {
            server.destroyForcibly();server.waitFor();drain.join(1000);Files.write(config.toPath(),before);remove(served);
        }
    }
    private static EditText findEdit(View view) {
        if (view instanceof EditText && ((EditText)view).getText().toString().equals("old")) return (EditText) view;
        if (view instanceof ViewGroup) for (int i=0; i<((ViewGroup)view).getChildCount(); i++) { EditText found=findEdit(((ViewGroup)view).getChildAt(i)); if(found!=null) return found; }
        return null;
    }
    private static View findText(View view, String text) {
        if (view instanceof TextView && ((TextView)view).getText().toString().equals(text)) return view;
        if (view instanceof ViewGroup) for (int i=0; i<((ViewGroup)view).getChildCount(); i++) { View found=findText(((ViewGroup)view).getChildAt(i),text); if(found!=null) return found; }
        return null;
    }
    private static void remove(File file) {
        if (file==null) return;
        if (java.nio.file.Files.isSymbolicLink(file.toPath())) { file.delete(); return; }
        File[] children=file.listFiles(); if(children!=null) for(File child:children) remove(child); file.delete();
    }
}
