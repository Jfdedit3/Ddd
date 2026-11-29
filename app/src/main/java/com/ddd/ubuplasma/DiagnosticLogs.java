package com.ddd.ubuplasma;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.ApplicationExitInfo;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.FeatureInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.util.Log;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class DiagnosticLogs {
    private static final String TAG = "DddDiagnostics";
    private static final long LIMIT = 2L * 1024 * 1024;
    private static final AtomicBoolean started = new AtomicBoolean();
    private static final AtomicBoolean exporting = new AtomicBoolean();
    private DiagnosticLogs() {}

    private static File folder(Context c) {
        File f = new File(c.getFilesDir(), "diagnostic-logs");
        f.mkdirs();
        return f;
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(new Date());
    }

    // Best-effort redaction. No whole environment, account DBs or input events are collected.
    private static String redact(String s) {
        return s.replaceAll("(?i)(authorization\\s*[:=]\\s*(?:bearer|basic)\\s+)[^\\s,;]+", "$1[REDACTED]")
                .replaceAll("(?i)((?:access[_-]?token|refresh[_-]?token|token|password|passwd|secret|api[_-]?key|cookie|sessionid)\\s*[:=]\\s*)[^\\s,;]+", "$1[REDACTED]")
                .replaceAll("(?i)(https?://[^\\s?#]+)\\?[^\\s]+", "$1?[REDACTED]")
                .replaceAll("(?i)\\b(?:gh[pousr]_[a-z0-9_]{20,}|github_pat_[a-z0-9_]{20,}|sk-[a-z0-9_-]{20,})\\b", "[REDACTED]")
                .replaceAll("(?i)[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}", "[EMAIL]");
    }

    private static synchronized void append(Context c, String name, String line) {
        try {
            File file = new File(folder(c), name);
            if (file.length() >= LIMIT) {
                File old = new File(file.getParentFile(), name + ".1");
                if (old.exists()) old.delete();
                if (!file.renameTo(old)) return;
            }
            String clean = redact(line);
            if (clean.length() > 16384) clean = clean.substring(0, 16384) + " [truncated]";
            try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8)) {
                w.write(clean); w.write("\n");
            }
        } catch (IOException ignored) {}
    }

    public static void record(Context c, String line) {
        append(c, "console.log", timestamp() + " " + line);
    }

    public static void start(Context context) {
        Context c = context.getApplicationContext();
        if (!started.compareAndSet(false, true)) return;
        record(c, "Diagnostics started; PID=" + Process.myPid());
        Thread t = new Thread(() -> {
            java.lang.Process p = null;
            try {
                p = new ProcessBuilder("/system/bin/logcat", "-v", "threadtime", "-T", "300",
                        "--pid=" + Process.myPid()).redirectErrorStream(true).start();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) append(c, "android.log", line);
                }
                record(c, "App logcat ended (code " + p.waitFor() + ")");
            } catch (Exception e) {
                record(c, "App logcat unavailable: " + e.getClass().getSimpleName());
            } finally { if (p != null) p.destroy(); }
        }, "ddd-logcat");
        t.setDaemon(true);
        t.start();
    }

    public static void share(Activity activity) {
        new AlertDialog.Builder(activity)
                .setTitle("Exporter les logs")
                .setMessage("Créer un ZIP local avec les journaux Ddd, Ubuntu, Steam, Vulkan/FEX et les diagnostics de l'appareil ? Les secrets courants sont masqués au mieux. Vérifie le contenu avant de le partager.")
                .setNegativeButton("Annuler", null)
                .setPositiveButton("Créer le ZIP", (d, w) -> exportAsync(activity))
                .show();
    }

    private static void exportAsync(Activity activity) {
        if (!exporting.compareAndSet(false, true)) {
            Toast.makeText(activity, "Export déjà en cours", Toast.LENGTH_SHORT).show();
            return;
        }
        Context c = activity.getApplicationContext();
        Toast.makeText(activity, "Création du ZIP…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File zip = create(c);
                Uri uri = FileProvider.getUriForFile(c, c.getPackageName() + ".updates", zip);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("application/zip");
                    send.putExtra(Intent.EXTRA_STREAM, uri);
                    send.setClipData(ClipData.newRawUri("Ddd logs", uri));
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { activity.startActivity(Intent.createChooser(send, "Partager les logs Ddd")); }
                    catch (Exception e) { Toast.makeText(activity, "Impossible d'ouvrir le partage", Toast.LENGTH_LONG).show(); }
                });
            } catch (Exception e) {
                Log.w(TAG, "ZIP export failed", e);
                activity.runOnUiThread(() -> Toast.makeText(activity, "Échec de l'export : " + e.getClass().getSimpleName(), Toast.LENGTH_LONG).show());
            } finally { exporting.set(false); }
        }, "ddd-zip-export").start();
    }

    private static void entry(ZipOutputStream zip, String name, String body) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(redact(body).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void add(ZipOutputStream zip, File root, String relative, String name, List<String> notes) {
        File f = new File(root, relative);
        try {
            // Refuse symlinks (including intermediate directories) and anything outside the allowlist root.
            if (!f.getCanonicalFile().equals(f.getAbsoluteFile()) ||
                    !f.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator) ||
                    !f.isFile()) return;
            byte[] data;
            boolean truncated;
            try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
                long size = in.length();
                truncated = size > LIMIT;
                in.seek(Math.max(0, size - LIMIT));
                data = new byte[(int)Math.min(size, LIMIT)];
                int used = 0;
                while (used < data.length) {
                    int n = in.read(data, used, data.length - used);
                    if (n < 0) break;
                    used += n;
                }
                if (used != data.length) data = Arrays.copyOf(data, used);
            }
            entry(zip, name, (truncated ? "[tail only]\n" : "") + new String(data, StandardCharsets.UTF_8));
        } catch (Exception e) { notes.add(name + ": " + e.getClass().getSimpleName()); }
    }

    private static String info(Context c, File root) {
        StringBuilder b = new StringBuilder();
        b.append("Export: ").append(timestamp()).append('\n');
        try {
            android.content.pm.PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            b.append("Ddd: ").append(p.versionName).append(" / ").append(p.versionCode).append('\n');
        } catch (Exception ignored) {}
        b.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append("\nAndroid: ").append(Build.VERSION.RELEASE).append(" SDK ").append(Build.VERSION.SDK_INT)
            .append("\nABIs: ").append(Arrays.toString(Build.SUPPORTED_ABIS))
            .append("\nKernel: ").append(System.getProperty("os.version")).append('\n');
        ActivityManager am = (ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            b.append("RAM total/available: ").append(mi.totalMem).append('/').append(mi.availMem).append('\n');
        }
        b.append("Storage available: ").append(c.getFilesDir().getUsableSpace()).append('\n');
        for (FeatureInfo f : c.getPackageManager().getSystemAvailableFeatures()) {
            if (f.name != null && f.name.contains("vulkan")) b.append(f.name).append(": ").append(f.version).append('\n');
        }
        b.append("Samsung Vulkan HAL: ").append(new File("/vendor/lib64/hw/vulkan.samsung.so").isFile()).append('\n');
        for (int i=128;i<192;i++) {
            File node=new File("/dev/dri/renderD"+i);
            if (node.exists() || node.canRead() || node.canWrite()) b.append(node.getName()).append(" read=").append(node.canRead()).append(" write=").append(node.canWrite()).append('\n');
        }
        for (String p : new String[]{".rootfs-droiddeck-rc6",".plasma-sdl-ready","opt/ddd-runtime/hybris/icd.json","opt/ddd-runtime/fex-fex-2610-r5/usr/local/bin/FEX","usr/local/lib/ddd/xclipse/libVkLayer_droiddeck_xclipse.so"}) {
            b.append(p).append(": ").append(new File(root,p).exists()).append('\n');
        }
        return b.toString();
    }

    private static String exits(Context c) {
        if (Build.VERSION.SDK_INT < 30) return "App exit history requires Android 11+.";
        try {
            ActivityManager am = (ActivityManager)c.getSystemService(Context.ACTIVITY_SERVICE);
            StringBuilder b = new StringBuilder();
            for (ApplicationExitInfo x : am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 10)) {
                b.append(new Date(x.getTimestamp())).append(" reason=").append(x.getReason())
                    .append(" status=").append(x.getStatus()).append(" importance=").append(x.getImportance())
                    .append(" pssKB=").append(x.getPss()).append(" rssKB=").append(x.getRss()).append('\n');
            }
            return b.length()==0 ? "No recorded exits." : b.toString();
        } catch (Exception e) { return "Exit history unavailable: " + e.getClass().getSimpleName(); }
    }

    private static File create(Context c) throws IOException {
        File out = new File(c.getCacheDir(), "ddd-log-exports");
        if (!out.mkdirs() && !out.isDirectory()) throw new IOException("Export directory");
        File[] prior = out.listFiles();
        if (prior != null) for (File f : prior) if (f.isFile() && System.currentTimeMillis()-f.lastModified()>7L*86400000) f.delete();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date());
        File dest = new File(out, "Ddd-logs-" + stamp + ".zip");
        File temp = new File(out, dest.getName()+".part");
        File root = new File(c.getFilesDir(), "ubuntu").getCanonicalFile();
        List<String> notes = new ArrayList<>();
        try {
            try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(temp)))) {
                entry(zip, "device.txt", info(c, root));
                entry(zip, "android-exit-history.txt", exits(c));
                File logs = folder(c).getCanonicalFile();
                for (String name : new String[]{"console.log","console.log.1","android.log","android.log.1"}) add(zip,logs,name,"android/"+name,notes);
                for (String name : new String[]{"etc/os-release","usr/lib/os-release","root/ddd-default-apps.log","root/ddd-steam-launch.log","root/.local/state/ddd/store.log","root/.local/state/ddd/store.log.1","root/.local/state/ddd/runtime.log","root/.local/state/ddd/runtime.log.1","root/.local/state/ddd/gpu-profiles.log","root/.local/state/ddd/gpu-profiles.log.1","root/.local/state/ddd/gpu-profile.conf","root/.local/state/ddd/dxvk.conf"})
                    add(zip,root,name,"ubuntu/"+name,notes);
                for (String name : new String[]{"bootstrap_log.txt","console_log.txt","webhelper.txt","cef_log.txt","connection_log.txt","shader_log.txt","compat_log.txt","systemmanager.txt"})
                    add(zip,root,"root/.local/share/Steam/logs/"+name,"steam/"+name,notes);
                File[] sessions = new File(root,"tmp").listFiles(f -> f.getName().matches("ddd-sdl-[a-f0-9]{12}") && f.isDirectory());
                if (sessions != null) {
                    Arrays.sort(sessions, Comparator.comparingLong(File::lastModified).reversed());
                    for (int i=0;i<Math.min(3,sessions.length);i++) {
                        String session=sessions[i].getName();
                        for (String name : new String[]{"xvfb.log","kwin.log","plasma.log","input.log","runtime-probe.log","network-probe.log","network-manager.log","system-bus.log","appearance.log","panel.log","audio.log","desktop-fix.log"})
                            add(zip,root,"tmp/"+session+"/"+name,"sessions/"+session+"/"+name,notes);
                    }
                }
                entry(zip, "README.txt", "Ddd diagnostic export. Selected logs only, last 2 MiB per file. Missing files are skipped. Redaction is best-effort; inspect before sharing. No framebuffer, input tokens, account databases or full rootfs.\n"+String.join("\n",notes));
            }
            if (!temp.renameTo(dest)) throw new IOException("ZIP rename failed");
            return dest;
        } finally { if (temp.exists()) temp.delete(); }
    }
}
