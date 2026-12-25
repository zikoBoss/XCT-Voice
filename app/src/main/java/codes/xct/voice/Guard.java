package codes.xct.voice;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Debug;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.Locale;

// Anti-tamper (v15) + anti-instrumentation (v17).
// Any MT Manager edit forces a re-sign with a different key; APK signature
// scheme v2 covers the whole file, so comparing the signing certificate is
// a full-file integrity check. Vault.certHash() set via tools/set_cert.py:
// mismatch => core refuses to start. Package/label checks always enforce.
//
// Anti-Frida/Xposed: strong signals (instrumentation libraries/threads in
// this process, tracer/debugger attached, Xposed bridge class present)
// block startup. Medium signals (frida-server default ports listening,
// frida-server files on disk) block only in combination (>=2), so a
// leftover file or unrelated local service cannot brick a genuine phone.
// Root/emulator are soft signals: logged only, never blocking — ziko's
// normal phone (no root/Frida) must never false-positive.
// Indicator strings live encrypted in Vault, like the branding strings.
final class Guard {
    private Guard() {}

    /** @return null if OK, else reason: package/label/signature/instrumentation. */
    static String check(Context ctx) {
        try {
            if (!Vault.pkg().equals(ctx.getPackageName())) return "package";
            CharSequence label = ctx.getPackageManager()
                    .getApplicationLabel(ctx.getApplicationInfo());
            if (!Vault.appName().contentEquals(label)) return "label";
            String actual = certSha256(ctx);
            String expected = Vault.certHash();
            if (expected == null || expected.isEmpty()) {
                Log.i("Guard", "log-only mode, signing cert SHA-256=" + actual);
            } else if (!expected.equalsIgnoreCase(actual)) {
                return "signature";
            }
            String instr = instrumentation();
            if (instr != null) {
                Log.w("Guard", "instrumentation detected: " + instr);
                return "instrumentation";
            }
            softSignals();
            return null;
        } catch (Exception e) {
            // Never brick the genuine app on a platform quirk.
            Log.w("Guard", "check error: " + e);
            return null;
        }
    }

    private static String instrumentation() {
        // Debugger / tracer attached (strong).
        try {
            if (Debug.isDebuggerConnected() || Debug.waitingForDebugger())
                return "debugger";
        } catch (Throwable ignored) {}
        try (BufferedReader r = new BufferedReader(new FileReader(Vault.gStatus()))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith(Vault.gTracer())) {
                    int pid = Integer.parseInt(line.substring(Vault.gTracer().length()).trim());
                    if (pid != 0) return "tracer";
                    break;
                }
            }
        } catch (Exception ignored) {}
        // Xposed bridge class loaded into this process (strong).
        try {
            Class.forName(Vault.gXClass());
            return "r1";
        } catch (Throwable ignored) {}
        // Instrumentation libraries mapped into this process (strong).
        String[] needles = {Vault.gAgent(), Vault.gGadget(), Vault.gInject(),
                Vault.gLsposed(), Vault.gXposed(), Vault.gSubstrate(), Vault.gFrida()};
        try (BufferedReader r = new BufferedReader(new FileReader(Vault.gMaps()))) {
            String line;
            while ((line = r.readLine()) != null) {
                String low = line.toLowerCase(Locale.ROOT);
                for (String n : needles) if (low.contains(n)) return "maps:" + n;
            }
        } catch (Exception ignored) {}
        // Frida runtime threads (strong).
        try {
            File[] tasks = new File(Vault.gTask()).listFiles();
            if (tasks != null) {
                for (File t : tasks) {
                    try (BufferedReader r = new BufferedReader(
                            new FileReader(new File(t, "comm")))) {
                        String name = r.readLine();
                        if (name == null) continue;
                        String low = name.toLowerCase(Locale.ROOT);
                        if (low.contains(Vault.gGum()) || low.contains(Vault.gPool())
                                || low.contains(Vault.gFrida()))
                            return "thread:" + low;
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {}
        // Medium signals: block only in combination.
        int medium = 0;
        if (portOpen(27042)) medium++;
        if (portOpen(27043)) medium++;
        if (new File(Vault.gSrvFile()).exists()) medium++;
        if (new File(Vault.gSrvFile2()).exists()) medium++;
        if (medium >= 2) return "r2:" + medium;
        if (medium == 1) Log.i("Guard", "single medium signal ignored");
        return null;
    }

    private static boolean portOpen(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(Vault.host(), port), 150);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // Root / emulator: log only, never block.
    private static void softSignals() {
        try {
            String[] su = {"/system/bin/su", "/system/xbin/su", "/sbin/su",
                    "/data/local/xbin/su", "/data/local/bin/su"};
            for (String p : su) if (new File(p).exists()) Log.i("Guard", "root signal: " + p);
            String fp = (Build.FINGERPRINT + " " + Build.MODEL + " " + Build.PRODUCT)
                    .toLowerCase(Locale.ROOT);
            if (fp.contains("generic") || fp.contains("emulator") || fp.contains("sdk_gphone"))
                Log.i("Guard", "emulator signal");
            if (Build.TAGS != null && Build.TAGS.contains("test-keys"))
                Log.i("Guard", "test-keys signal");
        } catch (Throwable ignored) {}
    }

    static String certSha256(Context ctx) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        Signature[] sigs;
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo pi = pm.getPackageInfo(ctx.getPackageName(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            sigs = pi.signingInfo.getApkContentsSigners();
        } else {
            @SuppressWarnings("deprecation")
            PackageInfo pi = pm.getPackageInfo(ctx.getPackageName(),
                    PackageManager.GET_SIGNATURES);
            sigs = pi.signatures;
        }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(sigs[0].toByteArray());
        StringBuilder sb = new StringBuilder(64);
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
