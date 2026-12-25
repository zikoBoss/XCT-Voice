package codes.xct.voice;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

// XCT Voice v4 — polished UI, Keystore-encrypted guest account,
// embedded Python bot core (Chaquopy) serving 127.0.0.1:8000.
// Live mic/speaker audio is NOT wired yet; mute buttons are UI state.
// by ziko · Boss · XCT
public class MainActivity extends Activity {
    private static final int RED = Color.parseColor("#E52B3A");
    private static final int CARD = Color.parseColor("#101010");
    private static final int FIELD = Color.parseColor("#161616");
    private static final String CORE = Vault.core();
    private static final String PROXY = Vault.proxy();

    private boolean arabic = false;
    private static boolean introShown = false;
    private android.media.MediaPlayer introPlayer;
    private View introView;
    private boolean botRunning = false;
    private boolean muteHear = AppState.muteHear;
    private boolean muteMic = AppState.muteMic;
    private long lastSeq = 0;
    private final Map<String, String> names = new HashMap<>();
    private final ExecutorService io = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView statusView, chatView, logView;
    private ScrollView logScroll;
    private boolean showLog = false;
    private String lastErrorShown = "";
    private ScrollView chatScroll;
    private EditText codeInput, msgInput;
    private Button startBtn, hearBtn, micBtn;
    private LinearLayout paletteRow;
    private ChatColors.Wheel wheel;

    private String t(String en, String ar) { return arabic ? ar : en; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String guardReason = Guard.check(this);
        if (guardReason != null) {
            TextView blocked = new TextView(this);
            blocked.setText(("instrumentation".equals(guardReason)
                    ? "Instrumentation / hooking tools detected. " + Vault.appName()
                      + " will not run under hooking tools or a debugger.\n\n"
                    : "This copy of " + Vault.appName() + " was modified and will not run.\n\n")
                    + "Get the original from " + Vault.tgHandle() + " on Telegram.\n"
                    + Vault.footer());
            blocked.setTextColor(Color.WHITE);
            blocked.setTextSize(16);
            blocked.setGravity(Gravity.CENTER);
            blocked.setBackgroundColor(Color.BLACK);
            blocked.setPadding(64, 64, 64, 64);
            setContentView(blocked);
            return;
        }
        if (!Python.isStarted()) Python.start(new AndroidPlatform(this));
        java.util.List<String> perms=new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) perms.add("android.permission.POST_NOTIFICATIONS");
        requestPermissions(perms.toArray(new String[0]), 7);
        AppState.initPrefs(this);
        muteMic = AppState.muteMic; muteHear = AppState.muteHear;
        botRunning = AppState.botRunning;
        ChatColors.load(this);
        build();
        pollLoop();
        if (b == null && !introShown) { introShown = true; showIntro(); }
    }

    // ---------- encrypted account (Android Keystore AES-GCM) ----------
    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias("xct_voice_key")) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry("xct_voice_key", null)).getSecretKey();
        }
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder("xct_voice_key",
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return g.generateKey();
    }

    private void saveAccount(String uid, String pass) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal((uid + "\n" + pass).getBytes(StandardCharsets.UTF_8));
            getSharedPreferences("xct", MODE_PRIVATE).edit()
                    .putString("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                    .putString("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
                    .apply();
        } catch (Exception e) { toast(t("Save failed", "فشل الحفظ")); }
    }

    private String[] loadAccount() {
        try {
            SharedPreferences p = getSharedPreferences("xct", MODE_PRIVATE);
            String iv = p.getString("iv", null), ct = p.getString("ct", null);
            if (iv == null || ct == null) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            String plain = new String(c.doFinal(Base64.decode(ct, Base64.NO_WRAP)), StandardCharsets.UTF_8);
            String[] parts = plain.split("\n", 2);
            return parts.length == 2 ? parts : null;
        } catch (Exception e) { return null; }
    }

    // ---------- UI helpers ----------
    private GradientDrawable round(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private TextView label(String s, float size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private Button btn(String s, boolean primary) {
        Button v = new Button(this);
        v.setText(s);
        v.setTextColor(Color.WHITE);
        v.setTextSize(13);
        v.setAllCaps(false);
        v.setBackground(round(primary ? RED : FIELD, 36));
        v.setElevation(6);
        v.setPadding(24, 18, 24, 18);
        return v;
    }

    private Button iconBtn(String text, int icon, boolean primary) {
        Button v = btn(text, primary);
        v.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
        v.setCompoundDrawablePadding(14);
        v.setSingleLine(true);
        return v;
    }

    private Button controlBtn(String text, int icon, boolean primary) {
        Button v = btn(text, primary);
        v.setTextSize(11);
        v.setSingleLine(true);
        v.setPadding(6, 14, 6, 14);
        v.setMinWidth(0);
        v.setMinimumWidth(0);
        v.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        v.setCompoundDrawablePadding(4);
        return v;
    }

    private EditText input(String hint, boolean password) {
        EditText v = new EditText(this);
        v.setHint(hint);
        v.setHintTextColor(Color.GRAY);
        v.setTextColor(Color.WHITE);
        v.setBackground(round(FIELD, 36));
        v.setPadding(36, 26, 36, 26);
        if (password) v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return v;
    }

    private LinearLayout.LayoutParams lp(float weight, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, weight);
        p.setMargins(left, top, right, bottom);
        return p;
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setPadding(40, 44, 40, 36);
        root.setLayoutDirection(arabic ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = label(Vault.brand() + " ", 24, Color.WHITE, true);
        logo.setLetterSpacing(0.1f);
        top.addView(logo);
        TextView logo2 = label(Vault.voice(), 24, RED, true);
        logo2.setLetterSpacing(0.1f);
        top.addView(logo2, lp(1, 0, 0, 0, 0));
        Button lang = btn(arabic ? "EN" : "عربي", false);
        lang.setOnClickListener(v -> { arabic = !arabic; build(); });
        top.addView(lang, lp(0, 8, 0, 8, 0));
        Button gear = iconBtn("", R.drawable.ic_gear, false);
        gear.setOnClickListener(v -> settings());
        top.addView(gear);
        root.addView(top);
        root.addView(label(Vault.byline(), 12, Color.GRAY, false));

        LinearLayout codeRow = new LinearLayout(this);
        codeRow.setPadding(0, 28, 0, 0);
        codeInput = input(t("Team code", "كود الفريق"), false);
        codeInput.setGravity(Gravity.CENTER);
        codeInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        codeRow.addView(codeInput, lp(1, 0, 0, 12, 0));
        Button join = btn(t("Join team", "دخول الفريق"), true);
        join.setOnClickListener(v -> joinTeam());
        codeRow.addView(join);
        root.addView(codeRow);

        LinearLayout botRow = new LinearLayout(this);
        botRow.setPadding(0, 16, 0, 0);
        startBtn = iconBtn(botRunning ? t("Stop bot", "إيقاف البوت") : t("Start bot", "تشغيل البوت"), botRunning ? R.drawable.ic_stop : R.drawable.ic_play, !botRunning);
        startBtn.setOnClickListener(v -> { if (botRunning) stopBot(); else startBot(); });
        botRow.addView(startBtn, lp(1, 0, 0, 12, 0));
        Button restart = iconBtn("Restart", R.drawable.ic_restart, false);
        restart.setOnClickListener(v -> {
            Intent i = new Intent(this, BotService.class).setAction(BotService.ACTION_RESTART);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            botRunning = true; build();
        });
        botRow.addView(restart, lp(1, 0, 0, 0, 0));
        root.addView(botRow);

        statusView = label(t("● Bot stopped", "● البوت واقف"), 13, Color.GRAY, false);
        statusView.setPadding(8, 20, 8, 12);
        root.addView(statusView);

        chatScroll = new ScrollView(this);
        chatScroll.setBackground(round(CARD, 40));
        chatScroll.setElevation(4);
        chatView = label(t("Team chat will appear here.", "شات الفريق غادي يظهر هنا."), 15, Color.WHITE, false);
        chatView.setPadding(36, 32, 36, 32);
        chatView.setLineSpacing(0, 1.55f);
        chatScroll.addView(chatView);
        root.addView(chatScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        logScroll = new ScrollView(this);
        logScroll.setBackground(round(Color.parseColor("#0A0A0A"), 32));
        logView = label("", 11, Color.parseColor("#9BE29B"), false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setPadding(28, 24, 28, 24);
        logScroll.addView(logView);
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(-1, 520);
        logLp.setMargins(0, 16, 0, 0);
        logScroll.setVisibility(showLog ? View.VISIBLE : View.GONE);
        root.addView(logScroll, logLp);

        LinearLayout sendRow = new LinearLayout(this);
        sendRow.setPadding(0, 18, 0, 0);
        sendRow.setGravity(Gravity.CENTER_VERTICAL);
        wheel = new ChatColors.Wheel(this);
        wheel.setContentDescription(t("Chat color", "لون الكتابة"));
        wheel.setOnClickListener(v -> {
            paletteRow.setVisibility(paletteRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        });
        LinearLayout.LayoutParams wheelLp = new LinearLayout.LayoutParams(84, 84);
        wheelLp.setMargins(0, 0, 14, 0);
        sendRow.addView(wheel, wheelLp);
        msgInput = input(t("Message the team...", "اكتب رسالة للفريق..."), false);
        sendRow.addView(msgInput, lp(1, 0, 0, 12, 0));
        Button send = iconBtn("", R.drawable.ic_send, true);
        send.setOnClickListener(v -> sendMsg());
        sendRow.addView(send);
        root.addView(sendRow);

        paletteRow = ChatColors.palette(this, () -> { wheel.invalidate(); });
        paletteRow.setVisibility(View.GONE);
        root.addView(paletteRow);

        LinearLayout floatRow = new LinearLayout(this);
        floatRow.setPadding(0, 16, 0, 0);
        Button floatBtn = btn(t("Floating window over game", "نافذة عائمة فوق اللعبة"), false);
        floatBtn.setSingleLine(true);
        floatBtn.setOnClickListener(v -> toggleOverlay());
        floatRow.addView(floatBtn, lp(1, 0, 0, 0, 0));
        root.addView(floatRow);

        LinearLayout controls = new LinearLayout(this);
        controls.setPadding(0, 18, 0, 0);
        hearBtn = controlBtn(muteHear ? t("Hear off", "سماع ✕") : t("Hear on", "سماع ✓"), muteHear ? R.drawable.ic_volume_off : R.drawable.ic_volume, false);
        hearBtn.setOnClickListener(v -> { muteHear = !muteHear; AppState.muteHear = muteHear; AppState.savePrefs(this); AudioBridge.apply(this); if(!AudioBridge.supported()) toast(t("Live audio needs Android 10+", "الصوت الحي يحتاج أندرويد 10+")); build(); });
        controls.addView(hearBtn, lp(1, 0, 0, 10, 0));
        micBtn = controlBtn(muteMic ? t("Mic off", "مايك ✕") : t("Mic on", "مايك ✓"), muteMic ? R.drawable.ic_mic_off : R.drawable.ic_mic, !muteMic);
        micBtn.setOnClickListener(v -> { muteMic = !muteMic; AppState.muteMic = muteMic; AppState.savePrefs(this); if(!muteMic) requestPermissions(new String[]{"android.permission.RECORD_AUDIO"}, 8); AudioBridge.apply(this); if(!AudioBridge.supported()) toast(t("Live audio needs Android 10+", "الصوت الحي يحتاج أندرويد 10+")); build(); });
        controls.addView(micBtn, lp(1, 0, 0, 10, 0));
        Button music = controlBtn(t("Music", "موسيقى"), R.drawable.ic_music, false);
        music.setOnClickListener(v -> showMusic());
        controls.addView(music, lp(1, 0, 0, 10, 0));
        Button leave = controlBtn(t("Leave", "خروج"), R.drawable.ic_leave, false);
        leave.setOnClickListener(v -> post("/leave", new JSONObject(), r -> toast(t("Left team", "خرجتي من الفريق"))));
        controls.addView(leave, lp(1, 0, 0, 10, 0));
        Button logBtn = controlBtn(t("Log", "السجل"), R.drawable.ic_log, showLog);
        logBtn.setOnClickListener(v -> { showLog = !showLog; build(); });
        controls.addView(logBtn, lp(1, 0, 0, 0, 0));
        root.addView(controls);

        TextView foot = label(Vault.footer(), 11, Color.DKGRAY, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, 22, 0, 0);
        root.addView(foot);

        setContentView(root);
    }


    // ---------- music player (v11) ----------
    private java.util.List<MusicPlayer.Track> library = new java.util.ArrayList<>();
    private String musicFolder = null; // null = folder list
    private AlertDialog musicDialog;
    private LinearLayout musicList;
    private TextView musicNow;
    private Button musicPauseBtn;

    private void showMusic() {
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{"android.permission.READ_MEDIA_AUDIO"}, 9);
        else requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE"}, 9);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setPadding(36, 30, 36, 30);
        root.setLayoutDirection(arabic ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        musicNow = label("", 14, RED, true);
        root.addView(musicNow);
        // Link row: YouTube or direct audio URL
        LinearLayout linkRow = new LinearLayout(this);
        linkRow.setPadding(0, 16, 0, 0);
        EditText link = input(t("Paste YouTube / audio link...", "لصق رابط يوتيوب / صوت..."), false);
        linkRow.addView(link, lp(1, 0, 0, 12, 0));
        Button playLink = btn(t("Play", "تشغيل"), true);
        playLink.setOnClickListener(v -> {
            String url = link.getText().toString().trim();
            if (url.isEmpty()) return;
            if (!botRunning) { toast(t("Start the bot first", "شغل البوت أولاً")); return; }
            musicNow.setText(t("Resolving link...", "كنحضر الرابط..."));
            MusicPlayer.resolveLink(url, (stream, title, err) -> ui.post(() -> {
                if (stream != null) { MusicPlayer.playUrl(this, stream, title); refreshMusicNow(); }
                else toast(t("Link failed: ", "فشل الرابط: ") + err);
            }));
        });
        linkRow.addView(playLink);
        root.addView(linkRow);
        // Search
        EditText search = input(t("Search tracks...", "قلب في المقاطع..."), false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(0, 16, 0, 16);
        root.addView(search, sp);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) { renderMusicList(c.toString()); }
            public void afterTextChanged(android.text.Editable e) {}
        });
        ScrollView scroll = new ScrollView(this);
        musicList = new LinearLayout(this);
        musicList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(musicList);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        // Transport controls
        LinearLayout ctl = new LinearLayout(this);
        ctl.setPadding(0, 18, 0, 0);
        Button prev = iconBtn("", R.drawable.ic_prev, false); prev.setContentDescription(t("Previous", "السابق")); prev.setOnClickListener(v -> { MusicPlayer.prev(); refreshMusicNow(); });
        musicPauseBtn = iconBtn("", MusicPlayer.paused || !MusicPlayer.playing ? R.drawable.ic_play : R.drawable.ic_pause, true);
        musicPauseBtn.setContentDescription(t("Play or pause", "تشغيل أو إيقاف مؤقت"));
        musicPauseBtn.setOnClickListener(v -> { MusicPlayer.togglePause(); refreshMusicNow(); });
        Button pause = musicPauseBtn;
        Button next = iconBtn("", R.drawable.ic_next, false); next.setContentDescription(t("Next", "التالي")); next.setOnClickListener(v -> { MusicPlayer.next(); refreshMusicNow(); });
        Button stop = iconBtn("", R.drawable.ic_stop, false); stop.setContentDescription(t("Stop music", "إيقاف الموسيقى")); stop.setOnClickListener(v -> { MusicPlayer.stop(); refreshMusicNow(); });
        ctl.addView(prev, lp(1, 0, 0, 10, 0)); ctl.addView(pause, lp(1, 0, 0, 10, 0));
        ctl.addView(next, lp(1, 0, 0, 10, 0)); ctl.addView(stop, lp(1, 0, 0, 0, 0));
        root.addView(ctl);
        musicDialog = new AlertDialog.Builder(this)
                .setTitle(t(Vault.brand() + " Music — plays into team voice", "موسيقى " + Vault.brand() + " — كتتلعب في صوت الفريق"))
                .setView(root)
                .setNegativeButton(t("Close", "إغلاق"), null)
                .show();
        musicNow.setText(t("Loading library...", "كنحمل المكتبة..."));
        io.execute(() -> {
            library = MusicPlayer.loadLibrary(this);
            ui.post(() -> { refreshMusicNow(); renderMusicList(""); });
        });
    }

    private void refreshMusicNow() {
        if (musicPauseBtn != null)
            musicPauseBtn.setCompoundDrawablesWithIntrinsicBounds(
                    MusicPlayer.playing && !MusicPlayer.paused ? R.drawable.ic_pause : R.drawable.ic_play, 0, 0, 0);
        if (musicNow == null) return;
        if (MusicPlayer.playing)
            musicNow.setText((MusicPlayer.paused ? t("Paused: ", "موقوف: ") : t("Playing: ", "كيتلعب: ")) + MusicPlayer.nowTitle
                    + "  " + (MusicPlayer.posMs / 1000) + "s"
                    + (MusicPlayer.durMs > 0 ? "/" + (MusicPlayer.durMs / 1000) + "s" : ""));
        else musicNow.setText(library.size() + t(" tracks on phone", " مقطع في الهاتف"));
    }

    private void renderMusicList(String query) {
        if (musicList == null) return;
        musicList.removeAllViews();
        String q = query == null ? "" : query.trim().toLowerCase();
        if (!q.isEmpty()) { // search across all tracks
            java.util.List<MusicPlayer.Track> hits = new java.util.ArrayList<>();
            for (MusicPlayer.Track tr : library)
                if (tr.title.toLowerCase().contains(q) || tr.artist.toLowerCase().contains(q))
                    hits.add(tr);
            addTrackRows(hits);
            return;
        }
        if (musicFolder == null) { // folder list
            java.util.Map<String, java.util.List<MusicPlayer.Track>> folders =
                    MusicPlayer.byFolder(library);
            if (folders.isEmpty())
                musicList.addView(label(t("No audio found. Allow media permission, then reopen.",
                        "ما لقينا حتى صوت. سمح بإذن الوسائط وعاود فتح."), 13, Color.GRAY, false));
            for (java.util.Map.Entry<String, java.util.List<MusicPlayer.Track>> e : folders.entrySet()) {
                Button b = btn("📁 " + e.getKey() + "  (" + e.getValue().size() + ")", false);
                b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                String folder = e.getKey();
                b.setOnClickListener(v -> { musicFolder = folder; renderMusicList(""); });
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
                bp.setMargins(0, 0, 0, 10);
                musicList.addView(b, bp);
            }
            return;
        }
        Button back = btn(t("← Folders", "المجلدات →"), false);
        back.setOnClickListener(v -> { musicFolder = null; renderMusicList(""); });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.setMargins(0, 0, 0, 14);
        musicList.addView(back, bp);
        musicList.addView(label(musicFolder, 13, RED, true));
        java.util.List<MusicPlayer.Track> tracks =
                MusicPlayer.byFolder(library).get(musicFolder);
        if (tracks != null) addTrackRows(tracks);
    }

    private void addTrackRows(java.util.List<MusicPlayer.Track> tracks) {
        for (int i = 0; i < tracks.size(); i++) {
            MusicPlayer.Track tr = tracks.get(i);
            String dur = tr.durationMs > 0
                    ? "  " + (tr.durationMs / 60000) + ":" + String.format("%02d", (tr.durationMs / 1000) % 60) : "";
            Button b = btn("♪ " + tr.title + (tr.artist.isEmpty() ? "" : " — " + tr.artist) + dur, false);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setSingleLine(true);
            final int idx = i;
            b.setOnClickListener(v -> {
                if (!botRunning) { toast(t("Start the bot first", "شغل البوت أولاً")); return; }
                MusicPlayer.playQueue(this, tracks, idx);
                refreshMusicNow();
                toast(t("Playing into team voice: ", "كيتلعب في صوت الفريق: ") + tr.title);
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
            bp.setMargins(0, 0, 0, 8);
            musicList.addView(b, bp);
        }
    }

    private void settings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 24, 48, 0);
        EditText uid = input("UID", false);
        uid.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText pass = input(t("Password", "كلمة السر"), true);
        String[] saved = loadAccount();
        if (saved != null) { uid.setText(saved[0]); pass.setText(saved[1]); }
        box.addView(uid);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.setMargins(0, 20, 0, 20);
        box.addView(pass, pp);
        TextView contact = label(t("Contact / feedback: " + Vault.tgHandle(), "التواصل / التعليقات: " + Vault.tgHandle()), 13, RED, true);
        contact.setGravity(Gravity.CENTER);
        contact.setPadding(0, 4, 0, 20);
        contact.setClickable(true);
        contact.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Vault.tgUrl())));
            } catch (Exception e) {
                toast(t("Could not open Telegram: " + Vault.tgHandle(), "ما قدرناش نفتحو تيليغرام: " + Vault.tgHandle()));
            }
        });
        box.addView(contact);
        EditText ver = input(t("Client version override (optional, e.g. 1.135.7)", "نسخة العميل (اختياري)"), false);
        ver.setText(getSharedPreferences("xct", MODE_PRIVATE).getString("version_override", ""));
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, -2);
        vp.setMargins(0, 0, 0, 20);
        box.addView(ver, vp);
        box.addView(label(t("Saved encrypted on your phone (Android Keystore). Never sent to our server.",
                            "كيتحفظ مشفر في هاتفك، ما كيتصيفط حتى لخادم."), 12, Color.GRAY, false));
        new AlertDialog.Builder(this)
                .setTitle(t("Settings — your guest account", "الإعدادات — حساب الضيف ديالك"))
                .setView(box)
                .setPositiveButton(t("Save", "حفظ"), (d, w) -> {
                    saveAccount(uid.getText().toString().trim(), pass.getText().toString());
                    getSharedPreferences("xct", MODE_PRIVATE).edit()
                            .putString("version_override", ver.getText().toString().trim()).apply();
                    toast(t("Account saved encrypted", "تحفظ الحساب مشفر"));
                })
                .setNegativeButton(t("Cancel", "إلغاء"), null)
                .show();
    }

    // ---------- bot core ----------
    private void startBot() {
        String[] acc = loadAccount();
        if (acc == null) { toast(t("Save your guest account first (⚙)", "حفظ حساب الضيف أولاً من الترس")); settings(); return; }
        setStatus(t("● Starting bot...", "● كنبدا البوت..."));
        Intent i = new Intent(this, BotService.class).setAction(BotService.ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        botRunning = true;
        build();
        setStatus(t("● Bot connecting...", "● البوت كيتصل..."));
    }

    private void stopBot() {
        Intent i = new Intent(this, BotService.class).setAction(BotService.ACTION_STOP);
        startService(i);
        botRunning = false;
        build();
    }

    private void toggleOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            toast(t("Allow display over other apps, then tap again", "سمح بالظهور فوق التطبيقات، ثم اضغط من جديد"));
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
            return;
        }
        startService(new Intent(this, OverlayService.class));
        toast(t("Floating window on — drag the " + Vault.brand() + " bubble", "النافذة العائمة خدامة — حرك فقاعة " + Vault.brand()));
    }

    private void joinTeam() {
        String code = codeInput.getText().toString().trim();
        if (code.isEmpty()) { toast(t("Enter team code", "دخل كود الفريق")); return; }
        if (!botRunning) { toast(t("Start the bot first", "شغل البوت أولاً")); return; }
        setStatus(t("● Joining team ", "● كندخل للفريق ") + code + "...");
        try {
            JSONObject body = new JSONObject();
            body.put("team_code", code);
            post("/join", body, r -> setStatus(r.optBoolean("success")
                    ? t("● In team ", "● داخل الفريق ") + code
                    : t("● Join failed, check code", "● فشل الدخول، تحقق من الكود")));
        } catch (Exception ignored) {}
    }

    private void sendMsg() {
        String m = msgInput.getText().toString().trim();
        if (m.isEmpty()) return;
        try {
            String colored = ChatColors.prefix() + m;
            JSONObject body = new JSONObject();
            body.put("message", colored);
            post("/say", body, r -> {
                if (r.optBoolean("success")) { appendChat(t("You", "أنت"), "", colored); msgInput.setText(""); }
                else toast(t("Not in team yet", "ما زال ما دخلتيش للفريق"));
            });
        } catch (Exception ignored) {}
    }

    // ---------- HTTP ----------
    private interface Cb { void run(JSONObject r); }

    private void post(String path, JSONObject body, Cb cb) {
        io.execute(() -> {
            JSONObject r = http("POST", CORE + path, body.toString());
            ui.post(() -> cb.run(r));
        });
    }

    private JSONObject http(String method, String urlStr, String body) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setConnectTimeout(4000); c.setReadTimeout(20000);
            c.setRequestMethod(method);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int code = c.getResponseCode();
            BufferedReader br = new BufferedReader(new InputStreamReader(
                    code < 400 ? c.getInputStream() : c.getErrorStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            return new JSONObject(sb.toString());
        } catch (Exception e) {
            JSONObject r = new JSONObject();
            try { r.put("success", false); r.put("error", String.valueOf(e.getMessage())); } catch (Exception ignored) {}
            return r;
        }
    }

    private void pollLoop() {
        ui.postDelayed(() -> {
            if (botRunning || AppState.botRunning) {
                botRunning = AppState.botRunning;
                io.execute(() -> {
                    JSONObject st = http("GET", CORE + "/status", null);
                    JSONObject ev = http("GET", CORE + "/events?after=" + lastSeq + "&n=50", null);
                    ui.post(() -> { showStatus(st); showEvents(ev); renderChat(); });
                });
            }
            pollLoop();
        }, 2000);
    }

    private void showStatus(JSONObject st) {
        if (statusView == null) return;
        if (st.has("error")) { setStatus(t("● Core starting...", "● القلب كيبدا...")); return; }
        boolean inTeam = st.optBoolean("in_team");
        int accounts = st.optInt("accounts");
        JSONObject le = st.optJSONObject("last_error");
        String err = le == null ? "" : le.optString("error", "");
        if (err == null || "null".equals(err)) err = "";
        JSONArray logArr = st.optJSONArray("log");
        if (logArr != null && logView != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < logArr.length(); i++) sb.append(logArr.optString(i)).append("\n");
            sb.insert(0, AudioBridge.counters() + "\n" + MusicPlayer.counters() + "\n");
            if (!sb.toString().equals(logView.getText().toString())) {
                logView.setText(sb.toString());
                logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
            }
        }
        if (accounts == 0 && !err.isEmpty()) {
            setStatus(t("● Login failed: ", "● فشل الدخول: ") + err);
            if (!err.equals(lastErrorShown)) {
                lastErrorShown = err;
                appendChat(Vault.brand(), "", t("Login failed: ", "فشل الدخول: ") + err);
            }
            return;
        }
        setStatus(inTeam ? t("● In team", "● داخل الفريق")
                : accounts > 0 ? t("● Connected, enter team code", "● متصل، دخل كود الفريق")
                : t("● Logging in...", "● كنسجل الدخول..."));
    }

    private void showEvents(JSONObject ev) {
        JSONArray arr = ev.optJSONArray("events");
        if (arr == null) return;
        lastSeq = ev.optLong("next", lastSeq);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null) continue;
            String type = e.optString("type");
            if ("chat".equals(type)) {
                String uid = e.optString("sender_uid");
                String msg = e.optString("message");
                String name = names.get(uid);
                long seq = e.optLong("seq");
                if (name != null) appendChat(name, uid, msg, seq);
                else resolveName(uid, msg, seq);
            } else if ("login_error".equals(type)) {
                appendChat(Vault.brand(), "", t("Error: ", "خطأ: ") + e.optString("message"), e.optLong("seq"));
            } else if ("joined".equals(type)) {
                appendChat(Vault.brand(), "", t("Joined the team", "دخلنا للفريق"), e.optLong("seq"));
            } else if ("session_dead".equals(type)) {
                appendChat(Vault.brand(), "", t("Session died, reconnecting...", "ماتت الجلسة، كنعاود الاتصال..."), e.optLong("seq"));
            } else if ("reconnected".equals(type)) {
                appendChat(Vault.brand(), "", t("Reconnected", "رجع الاتصال"), e.optLong("seq"));
            }
        }
    }

    private void resolveName(String uid, String msg, long seq) {
        io.execute(() -> {
            JSONObject r = http("GET", PROXY + uid, null);
            String name = r.optString("nickname", uid);
            if (name == null || name.isEmpty() || "null".equals(name)) name = uid;
            names.put(uid, name);
            String n = name;
            ui.post(() -> appendChat(n, uid, msg, seq));
        });
    }

    private void appendChat(String who, String uid, String msg) { appendChat(who, uid, msg, 0); }

    private void appendChat(String who, String uid, String msg, long seq) {
        String head = uid == null || uid.isEmpty() ? who : who + "  ·  " + uid;
        if (seq > 0) { if (!AppState.addChatSeq(seq, head + "\n" + msg)) return; }
        else AppState.addChat(head + "\n" + msg);
        renderChat();
    }

    private void renderChat() {
        if (chatView == null) return;
        CharSequence text = ChatColors.render(AppState.chatLines,
                t("Team chat will appear here.", "شات الفريق غادي يظهر هنا."));
        if (!text.toString().equals(chatView.getText().toString())) {
            chatView.setText(text);
            chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void setStatus(String s) { if (statusView != null) statusView.setText(s); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    // ---------- intro splash: logo reveal + sting with fade-out ----------
    private void showIntro() {
        final android.widget.FrameLayout overlay = new android.widget.FrameLayout(this);
        overlay.setBackgroundColor(Color.BLACK);
        overlay.setClickable(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        TextView logo = new TextView(this);
        android.text.SpannableString sp = new android.text.SpannableString(Vault.appCaps());
        sp.setSpan(new android.text.style.ForegroundColorSpan(Color.WHITE), 0, 3, 0);
        sp.setSpan(new android.text.style.ForegroundColorSpan(RED), 4, 9, 0);
        logo.setText(sp);
        logo.setTextSize(44);
        logo.setTypeface(Typeface.DEFAULT_BOLD);
        logo.setLetterSpacing(0.14f);
        logo.setGravity(Gravity.CENTER);
        logo.setShadowLayer(28f, 0, 0, RED);
        View line = new View(this);
        line.setBackgroundColor(RED);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(220, 5);
        lp.gravity = Gravity.CENTER_HORIZONTAL; lp.topMargin = 18; lp.bottomMargin = 18;
        TextView tag = label(Vault.byline(), 14, Color.GRAY, false);
        tag.setGravity(Gravity.CENTER);
        col.addView(logo); col.addView(line, lp); col.addView(tag);
        overlay.addView(col, new android.widget.FrameLayout.LayoutParams(-1, -1));
        introView = overlay;
        addContentView(overlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        logo.setAlpha(0f); logo.setScaleX(0.82f); logo.setScaleY(0.82f);
        tag.setAlpha(0f); line.setScaleX(0f);
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(900)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        line.animate().scaleX(1f).setStartDelay(450).setDuration(700).start();
        tag.animate().alpha(1f).setStartDelay(800).setDuration(600).start();
        try {
            introPlayer = android.media.MediaPlayer.create(this, R.raw.intro_sting);
            if (introPlayer != null) { introPlayer.setVolume(0.9f, 0.9f); introPlayer.start(); }
        } catch (Exception ignored) {}
        final Runnable finish = this::dismissIntro;
        overlay.setOnClickListener(v -> { ui.removeCallbacks(finish); dismissIntro(); });
        // fade sting + overlay out over the last second
        ui.postDelayed(() -> fadeIntro(0), 1900);
        ui.postDelayed(finish, 2900);
    }
    private void fadeIntro(int step) {
        if (introView == null) return;
        float v = Math.max(0f, 0.9f - step * 0.09f);
        try { if (introPlayer != null) introPlayer.setVolume(v, v); } catch (Exception ignored) {}
        if (step >= 10) return;
        ui.postDelayed(() -> fadeIntro(step + 1), 95);
    }
    private void dismissIntro() {
        if (introView == null) return;
        View v = introView; introView = null;
        v.animate().alpha(0f).setDuration(280).withEndAction(() -> {
            if (v.getParent() instanceof android.view.ViewGroup)
                ((android.view.ViewGroup) v.getParent()).removeView(v);
        }).start();
        try { if (introPlayer != null) { introPlayer.stop(); introPlayer.release(); } } catch (Exception ignored) {}
        introPlayer = null;
    }

}
