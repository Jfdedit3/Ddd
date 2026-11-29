package com.ddd.ubuplasma;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ApkUpdateBridge {
    private static final String SIGNER = "6956973257dd1238e23dec3f52e79e61a4e2f760c66c2398b301ab8e92ee5235";
    private final Activity activity;
    private final File session;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean busy;
    private volatile boolean closed;
    private File pending;
    ApkUpdateBridge(Activity activity, File session) {
        this.activity = activity;
        this.session = session;
    }
    void poll() {
        if (busy || closed || session == null) return;
        File request = new File(session, "update.request");
        if (!request.isFile() || !request.delete()) return;
        busy = true;
        worker.execute(() -> {
            File target = null;
            try {
                status("Vérification Android de l'APK signé...");
                File source = new File(session, "update.apk");
                if (!source.isFile() || source.length() <= 0 || source.length() > 200L * 1024 * 1024)
                    throw new IllegalStateException("APK absent ou taille invalide.");
                File cache = new File(activity.getCacheDir(), "ddd-updates");
                if (!cache.isDirectory() && !cache.mkdirs()) throw new IllegalStateException("Cache indisponible.");
                target = new File(cache, "update.apk");
                try (FileInputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buf = new byte[128 * 1024];
                    int n; long count = 0;
                    while ((n = in.read(buf)) != -1) {
                        count += n;
                        if (count > 200L * 1024 * 1024) throw new IllegalStateException("APK trop volumineux.");
                        out.write(buf, 0, n);
                    }
                }
                verify(target);
                source.delete();
                final File verified = target;
                activity.runOnUiThread(() -> {
                    if (closed || activity.isFinishing()) { status("ERROR: Ouvre le bureau et relance ddd-update."); busy = false; return; }
                    pending = verified;
                    if (!activity.getPackageManager().canRequestPackageInstalls()) {
                        status("Autorise les installations depuis Ubuntu Plasma dans les paramètres Android.");
                        try {
                            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName())));
                        } catch (Exception e) { fail(e); }
                    } else {
                        launchInstaller();
                    }
                });
            } catch (Exception e) {
                if (target != null) target.delete();
                fail(e);
            }
        });
    }
    private void verify(File apk) throws Exception {
        PackageManager pm = activity.getPackageManager();
        PackageInfo incoming = pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
        PackageInfo installed = pm.getPackageInfo(activity.getPackageName(), PackageManager.GET_SIGNATURES);
        if (incoming == null || !activity.getPackageName().equals(incoming.packageName) ||
            incoming.versionCode <= installed.versionCode) throw new IllegalStateException("Package ou version incorrecte.");
        if (!signerMatches(incoming.signatures) || !signerMatches(installed.signatures))
            throw new SecurityException("Signature APK incompatible.");
    }
    private boolean signerMatches(Signature[] signatures) throws Exception {
        if (signatures == null || signatures.length != 1) return false;
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray());
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) hex.append(String.format(java.util.Locale.ROOT,"%02x", b & 255));
        return SIGNER.equals(hex.toString());
    }
    void resumePending() {
        if (pending != null && activity.getPackageManager().canRequestPackageInstalls()) launchInstaller();
    }
    private void launchInstaller() {
        try {
            if (pending == null) return;
            Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", pending);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(intent);
            pending = null;
            busy = false;
            status("DONE: Confirme la mise à jour dans Android. Ubuntu est conservé.");
        } catch (Exception e) { fail(e); }
    }
    private void fail(Exception e) {
        pending = null;
        busy = false;
        status("ERROR: " + e.getMessage());
    }
    private void status(String message) {
        try {
            File temp = new File(session, "update.status.tmp");
            Files.write(temp.toPath(), message.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Files.move(temp.toPath(), new File(session, "update.status").toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) { }
    }
    void close() { closed = true; worker.shutdownNow(); }
}
