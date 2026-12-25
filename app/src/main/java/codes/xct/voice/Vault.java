package codes.xct.voice;

// Public-source build: plain constants only, NO secrets.
//
// The shipped release APK encodes these strings (Vault) and encrypts the
// Python bot core. This repository intentionally does NOT contain:
//   - the real player-info proxy URL (see proxy() placeholder below)
//   - the core decryption key half returned by coreKey()
//   - the release signing-certificate SHA-256 (certHash() returns "")
//   - the encrypted core payload (_coreblob.py) or its second key half
// Those stay in the author's private build tree (tools/gen_hardening.py).
// Replace the placeholders locally before building a functional release.
final class Vault {
    private Vault() {}

    // Branding (also visible in the app UI / manifest label).
    public static String brand()   { return "XCT"; }
    public static String voice()   { return "VOICE"; }
    public static String appName() { return "XCT Voice"; }
    public static String appCaps() { return "XCT VOICE"; }
    public static String byline()  { return "by ziko \u00B7 Boss"; }
    public static String footer()  { return "XCT \u00B7 ziko \u00B7 Boss"; }

    // Player-info proxy: public placeholder. Set your own endpoint, e.g.
    // "https://your-proxy.example.com/api/info?uid="
    public static String proxy() { return "https://YOUR-PROXY.example.com/api/info?uid="; }

    // On-device embedded core bridge (Chaquopy/Flask on loopback only).
    public static String core() { return "http://127.0.0.1:8000"; }
    public static String host() { return "127.0.0.1"; }

    // Public contact handle.
    public static String tgHandle() { return "@FZiko"; }
    public static String tgUrl()    { return "https://t.me/FZiko"; }

    public static String pkg() { return "codes.xct.voice"; }

    // SECRET in release builds (one half of the core decryption key).
    // Never commit the real value. Empty here = public source cannot
    // decrypt any _coreblob.py payload.
    public static String coreKey() { return ""; }

    public static String chanName() { return "XCT Voice bot"; }
    public static String chanDesc() { return "Keeps the XCT Voice bot connected in background"; }

    // Anti-instrumentation indicators used by Guard (standard tool names).
    public static String gFrida()    { return "frida"; }
    public static String gGum()      { return "gum-js-loop"; }
    public static String gAgent()    { return "frida-agent"; }
    public static String gInject()   { return "linjector"; }
    public static String gXposed()   { return "xposed"; }
    public static String gLsposed()  { return "lsposed"; }
    public static String gSubstrate(){ return "substrate"; }
    public static String gMaps()     { return "/proc/self/maps"; }
    public static String gStatus()   { return "/proc/self/status"; }
    public static String gTask()     { return "/proc/self/task"; }
    public static String gTracer()   { return "TracerPid:"; }
    public static String gXClass()   { return "de.robv.android.xposed.XposedBridge"; }
    public static String gPool()     { return "pool-frida"; }
    public static String gGadget()   { return "frida-gadget"; }
    public static String gSrvFile()  { return "/data/local/tmp/frida-server"; }
    public static String gSrvFile2() { return "/data/local/tmp/re.frida.server"; }

    // Release signing-certificate SHA-256 (hex). Empty = log-only mode in
    // Guard (the cert is logged, never enforced). Set via the author's
    // private tooling for release builds; never commit a real value here
    // together with a usable keystore.
    public static String certHash() { return ""; }
}
