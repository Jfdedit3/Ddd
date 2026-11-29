package com.ddd.ubuplasma;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.app.job.JobParameters;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UpdateMonitor extends JobService {
    private static final int JOB_ID = 14180;
    private static final int NOTIFICATION_ID = 14181;
    private static final String CHANNEL = "ddd_updates";
    private static final String API = "https://api.github.com/repos/Jfdedit3/Ddd/releases?per_page=100";
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static volatile File activeSession;
    private Future<?> running;

    public static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler != null && scheduler.getPendingJob(JOB_ID) == null) {
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, UpdateMonitor.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(15 * 60 * 1000L)
                    .setPersisted(true)
                    .build();
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS)
                Log.w("DddUpdate", "Could not schedule update checks");
        }
    }

    public static void checkNow(Context context) {
        Context app = context.getApplicationContext();
        EXECUTOR.submit(() -> check(app));
    }

    public static void desktopReady(Context context, File directory) {
        activeSession = directory;
        checkNow(context);
    }
    public static void desktopStopped(File directory) {
        if (directory != null && directory.equals(activeSession)) activeSession = null;
    }

    @Override public boolean onStartJob(JobParameters params) {
        running = EXECUTOR.submit(() -> {
            try { check(getApplicationContext()); }
            finally { if (!Thread.currentThread().isInterrupted()) jobFinished(params, false); }
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) {
        if (running != null) running.cancel(true);
        return true;
    }

    private static void check(Context context) {
        try {
            int installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionCode;
            android.content.SharedPreferences prefs = context.getSharedPreferences("ddd_update_monitor", MODE_PRIVATE);
            int last = prefs.getInt("notified_code", 0);
            JSONArray releases;
            HttpURLConnection connection = (HttpURLConnection) new URL(API).openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent", "Ddd-UpdateMonitor/1.10");
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            try {
                if (connection.getResponseCode() != 200) return;
                try (InputStream in = connection.getInputStream(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                    byte[] bytes = new byte[8192];
                    int n;
                    while ((n = in.read(bytes)) != -1) {
                        if (Thread.currentThread().isInterrupted() || buffer.size() + n > 8 * 1024 * 1024) return;
                        buffer.write(bytes, 0, n);
                    }
                    releases = new JSONArray(buffer.toString("UTF-8"));
                }
            } finally { connection.disconnect(); }
            int newest = installed;
            String label = "";
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.getJSONObject(i);
                if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue;
                Matcher match = Pattern.compile("ddd-apk-([0-9]{1,9})").matcher(release.optString("tag_name"));
                if (!match.matches()) continue;
                int code = Integer.parseInt(match.group(1));
                if (code <= newest) continue;
                JSONArray assets = release.optJSONArray("assets");
                if (assets == null) continue;
                boolean apk = false, checksum = false;
                for (int a = 0; a < assets.length(); a++) {
                    String name = assets.getJSONObject(a).optString("name");
                    if (name.equals("ddd-" + code + ".apk")) apk = true;
                    if (name.equals("ddd-" + code + ".apk.sha256")) checksum = true;
                }
                if (apk && checksum) {
                    newest = code;
                    label = release.optString("name", "Ddd " + code);
                }
            }
            if (newest <= installed) {
                NotificationManager manager = context.getSystemService(NotificationManager.class);
                if (manager != null) manager.cancel(NOTIFICATION_ID);
                return;
            }
            if (newest <= last || Thread.currentThread().isInterrupted()) return;
            if (label.trim().isEmpty()) label = "Ddd " + newest;
            label = label.replaceAll("[\\r\\n]", " ");
            if (label.length() > 100) label = label.substring(0, 100);
            File session = activeSession;
            boolean delivered = session != null && notifyDesktop(session, newest, label);
            if (!delivered && !Thread.currentThread().isInterrupted()) delivered = notifyAndroid(context, label);
            if (delivered) prefs.edit().putInt("notified_code", newest).apply();
        } catch (Exception e) { Log.w("DddUpdate", "Update check deferred", e); }
    }

    private static boolean notifyDesktop(File session, int code, String label) throws Exception {
        if (!session.isDirectory() || !new File(session, "input.ready").isFile()) return false;
        File request = new File(session, "notice.request");
        File temporary = new File(session, "notice.tmp");
        File ack = new File(session, "notice.ack");
        try {
            Files.deleteIfExists(ack.toPath());
            Files.write(temporary.toPath(), (code + "\n" + label + "\n").getBytes(StandardCharsets.UTF_8));
            Files.move(temporary.toPath(), request.toPath(), StandardCopyOption.REPLACE_EXISTING);
            for (int i = 0; i < 32; i++) {
                if (ack.isFile() && new String(Files.readAllBytes(ack.toPath()), StandardCharsets.UTF_8).trim().equals(Integer.toString(code))) return true;
                if (!session.equals(activeSession) || !new File(session, "input.ready").isFile()) break;
                Thread.sleep(250);
            }
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            Log.w("DddUpdate", "Desktop notification unavailable", e);
            return false;
        } finally {
            temporary.delete();
            request.delete();
        }
    }

    private static boolean notifyAndroid(Context context, String label) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return false;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Mises à jour Ddd", NotificationManager.IMPORTANCE_DEFAULT));
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        if (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
        Intent intent = new Intent(context, MainActivity.class).putExtra("update_notice", true);
        PendingIntent open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String message = label + " disponible. Lance Ubuntu puis ddd-update dans Konsole.";
        Notification notification = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Nouvelle version Ddd")
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setContentIntent(open)
                .build();
        manager.notify(NOTIFICATION_ID, notification);
        return true;
    }
}
