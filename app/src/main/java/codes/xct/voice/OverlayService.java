package codes.xct.voice;

import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Floating semi-transparent window over the game: mini chat, send,
// mic/hear toggles, restart. Draggable bubble <-> panel.
// by ziko · Boss · XCT
public class OverlayService extends Service {
    private static final int RED = Color.parseColor("#E52B3A");
    private WindowManager wm;
    private View bubble, panel;
    private WindowManager.LayoutParams bubbleLp, panelLp;
    private TextView chatView;
    private ScrollView chatScroll;
    private EditText input;
    private Button micBtn, hearBtn, musicBtn, musicPauseBtn;
    private LinearLayout paletteRow, chatSection, musicSection, musicList;
    private TextView musicNow;
    private boolean musicMode = false, libraryLoaded = false;
    private java.util.List<MusicPlayer.Track> library = new java.util.ArrayList<>();
    private String musicFolder = null;
    private ChatColors.Wheel wheel;
    private long lastSeq = 0;
    private final Map<String, String> names = new HashMap<>();
    private final ExecutorService io = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean alive = true;

    @Override public IBinder onBind(Intent i) { return null; }

    private int type() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private GradientDrawable round(int color, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(r);
        return d;
    }

    private Button smallBtn(String text, int icon, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(11);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setTextColor(Color.WHITE);
        b.setBackground(round(primary ? RED : Color.parseColor("#CC1A1A1A"), 28));
        if (icon != 0) {
            b.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
            b.setCompoundDrawablePadding(2);
        }
        b.setPadding(10, 10, 10, 10);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    @Override public void onCreate() {
        super.onCreate();
        AppState.initPrefs(this);
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        wm = getSystemService(WindowManager.class);
        ChatColors.load(this);
        showBubble();
        pollLoop();
    }

    private void showBubble() {
        TextView b = new TextView(this);
        b.setText(Vault.brand());
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(13);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(Color.parseColor("#D9E52B3A"), 999));
        bubble = b;
        bubbleLp = new WindowManager.LayoutParams(150, 150, type(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        bubbleLp.gravity = Gravity.TOP | Gravity.START;
        bubbleLp.x = 24; bubbleLp.y = 320;
        makeDraggable(bubble, bubbleLp, this::showPanel);
        wm.addView(bubble, bubbleLp);
    }

    private void showPanel() {
        if (panel != null) { panel.setVisibility(View.VISIBLE); bubble.setVisibility(View.GONE); return; }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(round(Color.parseColor("#E60A0A0A"), 36));
        root.setPadding(28, 22, 28, 22);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(Vault.appCaps());
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(13);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button min = smallBtn("—", 0, false);
        min.setOnClickListener(v -> { panel.setVisibility(View.GONE); bubble.setVisibility(View.VISIBLE); });
        head.addView(min);
        Button close = smallBtn("✕", 0, false);
        close.setOnClickListener(v -> stopSelf());
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.setMargins(10, 0, 0, 0);
        head.addView(close, cp);
        root.addView(head);

        chatSection = new LinearLayout(this);
        chatSection.setOrientation(LinearLayout.VERTICAL);
        root.addView(chatSection);
        chatScroll = new ScrollView(this);
        chatScroll.setBackground(round(Color.parseColor("#99000000"), 24));
        chatView = new TextView(this);
        chatView.setTextColor(Color.WHITE);
        chatView.setTextSize(12.5f);
        chatView.setPadding(20, 16, 20, 16);
        chatView.setLineSpacing(0, 1.4f);
        chatView.setText("Team chat");
        chatScroll.addView(chatView);
        LinearLayout.LayoutParams chatLp = new LinearLayout.LayoutParams(-1, 430);
        chatLp.setMargins(0, 16, 0, 0);
        chatSection.addView(chatScroll, chatLp);

        LinearLayout sendRow = new LinearLayout(this);
        sendRow.setPadding(0, 14, 0, 0);
        sendRow.setGravity(Gravity.CENTER_VERTICAL);
        wheel = new ChatColors.Wheel(this);
        wheel.setContentDescription("Chat color");
        wheel.setOnClickListener(v -> {
            paletteRow.setVisibility(paletteRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        });
        LinearLayout.LayoutParams wheelLp = new LinearLayout.LayoutParams(72, 72);
        wheelLp.setMargins(0, 0, 12, 0);
        sendRow.addView(wheel, wheelLp);
        input = new EditText(this);
        input.setHint("Message...");
        input.setHintTextColor(Color.GRAY);
        input.setTextColor(Color.WHITE);
        input.setTextSize(13);
        input.setBackground(round(Color.parseColor("#CC161616"), 28));
        input.setPadding(24, 18, 24, 18);
        input.setSingleLine(true);
        sendRow.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        Button send = smallBtn("", R.drawable.ic_send, true);
        send.setOnClickListener(v -> sendMsg());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.setMargins(10, 0, 0, 0);
        sendRow.addView(send, sp);
        chatSection.addView(sendRow);

        paletteRow = ChatColors.palette(this, () -> { wheel.invalidate(); });
        paletteRow.setVisibility(View.GONE);
        chatSection.addView(paletteRow);

        LinearLayout controls = new LinearLayout(this);
        controls.setPadding(0, 14, 0, 0);
        hearBtn = smallBtn(AppState.muteHear ? "Hear off" : "Hear on",
                AppState.muteHear ? R.drawable.ic_volume_off : R.drawable.ic_volume, false);
        hearBtn.setOnClickListener(v -> {
            AppState.muteHear = !AppState.muteHear; AppState.savePrefs(this);
            refreshToggles();
            AudioBridge.apply(this);
        });
        controls.addView(hearBtn, wlp(0));
        micBtn = smallBtn(AppState.muteMic ? "Mic off" : "Mic on",
                AppState.muteMic ? R.drawable.ic_mic_off : R.drawable.ic_mic, !AppState.muteMic);
        micBtn.setOnClickListener(v -> {
            if (AppState.muteMic && !AudioBridge.micPermission(this)) {
                // Overlay cannot request permissions: guide to main UI.
                toast("Mic permission needed: open " + Vault.appName() + " and allow microphone");
                Intent i = new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            }
            AppState.muteMic = !AppState.muteMic; AppState.savePrefs(this);
            refreshToggles();
            AudioBridge.apply(this);
            ui.postDelayed(this::refreshToggles, 600);
        });
        controls.addView(micBtn, wlp(10));
        Button restart = smallBtn("Restart", R.drawable.ic_restart, false);
        restart.setOnClickListener(v -> {
            Intent i = new Intent(this, BotService.class).setAction(BotService.ACTION_RESTART);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            toast("Restarting bot...");
        });
        controls.addView(restart, wlp(10));
        musicBtn = smallBtn("Music", R.drawable.ic_music, false);
        musicBtn.setOnClickListener(v -> setMusicMode(!musicMode));
        controls.addView(musicBtn, wlp(10));
        root.addView(controls);
        // Music mode (v12): one Music button swaps chat <-> compact music.
        musicSection = new LinearLayout(this);
        musicSection.setOrientation(LinearLayout.VERTICAL);
        musicSection.setVisibility(View.GONE);
        musicNow = new TextView(this);
        musicNow.setTextColor(RED);
        musicNow.setTypeface(Typeface.DEFAULT_BOLD);
        musicNow.setTextSize(12);
        musicNow.setSingleLine(true);
        musicNow.setPadding(4, 14, 4, 6);
        musicSection.addView(musicNow);
        LinearLayout transport = new LinearLayout(this);
        Button mPrev = smallBtn("", R.drawable.ic_prev, false);
        mPrev.setContentDescription("Previous");
        mPrev.setOnClickListener(v -> { MusicPlayer.prev(); refreshMusic(); });
        transport.addView(mPrev, wlp(0));
        musicPauseBtn = smallBtn("", R.drawable.ic_play, true);
        musicPauseBtn.setContentDescription("Play or pause");
        musicPauseBtn.setOnClickListener(v -> {
            if (MusicPlayer.playing) { MusicPlayer.togglePause(); refreshMusic(); }
            else toast("Pick a track below");
        });
        transport.addView(musicPauseBtn, wlp(8));
        Button mNext = smallBtn("", R.drawable.ic_next, false);
        mNext.setContentDescription("Next");
        mNext.setOnClickListener(v -> { MusicPlayer.next(); refreshMusic(); });
        transport.addView(mNext, wlp(8));
        Button mStop = smallBtn("", R.drawable.ic_stop, false);
        mStop.setContentDescription("Stop music");
        mStop.setOnClickListener(v -> { MusicPlayer.stop(); toast("Music stopped, mic back"); refreshMusic(); });
        transport.addView(mStop, wlp(8));
        musicSection.addView(transport);
        ScrollView musicScroll = new ScrollView(this);
        musicScroll.setBackground(round(Color.parseColor("#99000000"), 24));
        musicList = new LinearLayout(this);
        musicList.setOrientation(LinearLayout.VERTICAL);
        musicList.setPadding(10, 8, 10, 8);
        musicScroll.addView(musicList);
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(-1, 340);
        msLp.setMargins(0, 12, 0, 0);
        musicSection.addView(musicScroll, msLp);
        root.addView(musicSection);

        panel = root;
        panelLp = new WindowManager.LayoutParams(820, WindowManager.LayoutParams.WRAP_CONTENT, type(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        panelLp.gravity = Gravity.TOP | Gravity.START;
        panelLp.x = 24; panelLp.y = 280;
        makeDraggable(head, panelLp, null);
        wm.addView(panel, panelLp);
        bubble.setVisibility(View.GONE);
        renderChat();
    }


    private void setMusicMode(boolean on) {
        musicMode = on;
        if (chatSection != null) chatSection.setVisibility(on ? View.GONE : View.VISIBLE);
        if (musicSection != null) musicSection.setVisibility(on ? View.VISIBLE : View.GONE);
        if (musicBtn != null) {
            musicBtn.setText(on ? "Chat" : "Music");
            musicBtn.setBackground(round(on ? RED : Color.parseColor("#CC1A1A1A"), 28));
            musicBtn.setCompoundDrawablesWithIntrinsicBounds(0,
                    on ? R.drawable.ic_chat : R.drawable.ic_music, 0, 0);
        }
        if (on) {
            refreshMusic();
            if (!libraryLoaded) {
                libraryLoaded = true;
                io.execute(() -> {
                    library = MusicPlayer.loadLibrary(this);
                    ui.post(this::renderMusicList);
                });
            } else renderMusicList();
        }
    }

    private void refreshMusic() {
        if (musicNow != null) {
            if (MusicPlayer.playing)
                musicNow.setText((MusicPlayer.paused ? "Paused: " : "Playing: ") + MusicPlayer.nowTitle
                        + "  " + (MusicPlayer.posMs / 1000) + "s"
                        + (MusicPlayer.durMs > 0 ? "/" + (MusicPlayer.durMs / 1000) + "s" : ""));
            else musicNow.setText(libraryLoaded ? library.size() + " tracks" : "Loading tracks...");
        }
        if (musicPauseBtn != null)
            musicPauseBtn.setCompoundDrawablesWithIntrinsicBounds(0,
                    MusicPlayer.playing && !MusicPlayer.paused ? R.drawable.ic_pause : R.drawable.ic_play, 0, 0);
    }

    private Button compactRow(String text, int icon) {
        Button b = smallBtn(text, 0, false);
        b.setTextSize(11);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setPadding(14, 8, 14, 8);
        if (icon != 0) {
            b.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
            b.setCompoundDrawablePadding(8);
        }
        return b;
    }

    private void addRow(Button b) {
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.setMargins(0, 0, 0, 6);
        musicList.addView(b, bp);
    }

    private void renderMusicList() {
        if (musicList == null) return;
        musicList.removeAllViews();
        refreshMusic();
        if (musicFolder == null) {
            java.util.Map<String, java.util.List<MusicPlayer.Track>> folders =
                    MusicPlayer.byFolder(library);
            if (folders.isEmpty()) {
                TextView hint = new TextView(this);
                hint.setText("No audio found. Allow media permission in " + Vault.appName() + " > Music, then reopen overlay.");
                hint.setTextColor(Color.GRAY);
                hint.setTextSize(11);
                hint.setPadding(10, 10, 10, 10);
                musicList.addView(hint);
            }
            for (java.util.Map.Entry<String, java.util.List<MusicPlayer.Track>> e : folders.entrySet()) {
                String folder = e.getKey();
                Button b = compactRow(folder + "  (" + e.getValue().size() + ")", R.drawable.ic_folder);
                b.setOnClickListener(v -> { musicFolder = folder; renderMusicList(); });
                addRow(b);
            }
            return;
        }
        Button back = compactRow("Folders", R.drawable.ic_folder);
        back.setOnClickListener(v -> { musicFolder = null; renderMusicList(); });
        addRow(back);
        java.util.List<MusicPlayer.Track> tracks =
                MusicPlayer.byFolder(library).get(musicFolder);
        if (tracks == null) return;
        for (int i = 0; i < tracks.size(); i++) {
            MusicPlayer.Track tr = tracks.get(i);
            String dur = tr.durationMs > 0
                    ? "  " + (tr.durationMs / 60000) + ":" + String.format("%02d", (tr.durationMs / 1000) % 60) : "";
            Button b = compactRow(tr.title + dur, R.drawable.ic_music);
            final int idx = i;
            b.setOnClickListener(v -> {
                if (!AppState.botRunning) { toast("Start the bot first"); return; }
                MusicPlayer.playQueue(this, tracks, idx);
                refreshMusic();
                toast("Playing: " + tr.title);
            });
            addRow(b);
        }
    }

    private LinearLayout.LayoutParams wlp(int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMargins(left, 0, 0, 0);
        return p;
    }

    private void refreshToggles() {
        if (micBtn != null) {
            // Reflect true capture state, not just the toggle wish.
            boolean on = !AppState.muteMic && AudioBridge.micActive;
            boolean starting = !AppState.muteMic && !AudioBridge.micActive;
            micBtn.setText(AppState.muteMic ? "Mic off" : on ? "Mic on" : "Mic...");
            micBtn.setBackground(round(on ? RED : Color.parseColor("#CC1A1A1A"), 28));
            micBtn.setCompoundDrawablesWithIntrinsicBounds(0,
                    AppState.muteMic ? R.drawable.ic_mic_off : R.drawable.ic_mic, 0, 0);
        }
        if (hearBtn != null) {
            hearBtn.setText(AppState.muteHear ? "Hear off" : "Hear on");
            hearBtn.setCompoundDrawablesWithIntrinsicBounds(0,
                    AppState.muteHear ? R.drawable.ic_volume_off : R.drawable.ic_volume, 0, 0);
        }
    }

    private void makeDraggable(View handle, WindowManager.LayoutParams lp, Runnable onTap) {
        final int[] start = new int[4];
        final boolean[] moved = {false};
        handle.setOnTouchListener((v, e) -> {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = lp.x; start[1] = lp.y;
                    start[2] = (int) e.getRawX(); start[3] = (int) e.getRawY();
                    moved[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) e.getRawX() - start[2];
                    int dy = (int) e.getRawY() - start[3];
                    if (Math.abs(dx) + Math.abs(dy) > 18) moved[0] = true;
                    lp.x = start[0] + dx; lp.y = start[1] + dy;
                    try { wm.updateViewLayout(handle == bubble ? bubble : panel, lp); } catch (Exception ignored) {}
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved[0] && onTap != null) onTap.run();
                    return true;
            }
            return false;
        });
    }

    private void sendMsg() {
        String m = input.getText().toString().trim();
        if (m.isEmpty()) return;
        io.execute(() -> {
            try {
                String colored = ChatColors.prefix() + m;
                JSONObject body = new JSONObject();
                body.put("message", colored);
                JSONObject r = CoreClient.post("/say", body);
                ui.post(() -> {
                    if (r.optBoolean("success")) {
                        AppState.addChat("You\n" + colored);
                        input.setText("");
                        renderChat();
                    } else toast("Not in team yet");
                });
            } catch (Exception ignored) {}
        });
    }

    private void pollLoop() {
        ui.postDelayed(() -> {
            if (!alive) return;
            if (AppState.botRunning) {
                io.execute(() -> {
                    JSONObject ev = CoreClient.get("/events?after=" + lastSeq + "&n=50");
                    ui.post(() -> showEvents(ev));
                });
            }
            renderChat();
            refreshToggles();
            if (musicMode) refreshMusic();
            pollLoop();
        }, 2000);
    }

    private void showEvents(JSONObject ev) {
        JSONArray arr = ev.optJSONArray("events");
        if (arr == null) return;
        lastSeq = ev.optLong("next", lastSeq);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null || !"chat".equals(e.optString("type"))) continue;
            String uid = e.optString("sender_uid");
            String msg = e.optString("message");
            String name = names.get(uid);
            long seq = e.optLong("seq");
            if (name != null) { AppState.addChatSeq(seq, name + "  ·  " + uid + "\n" + msg); renderChat(); }
            else io.execute(() -> {
                JSONObject r = CoreClient.http("GET", CoreClient.PROXY + uid, null);
                String n = r.optString("nickname", uid);
                if (n == null || n.isEmpty() || "null".equals(n)) n = uid;
                names.put(uid, n);
                String fn = n;
                ui.post(() -> { AppState.addChatSeq(seq, fn + "  ·  " + uid + "\n" + msg); renderChat(); });
            });
        }
    }

    private void renderChat() {
        if (chatView == null || panel == null || panel.getVisibility() != View.VISIBLE) return;
        CharSequence text = ChatColors.render(AppState.chatLines, "Team chat");
        if (!text.toString().equals(chatView.getText().toString())) {
            chatView.setText(text);
            chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override public void onDestroy() {
        alive = false;
        try { if (bubble != null) wm.removeView(bubble); } catch (Exception ignored) {}
        try { if (panel != null) wm.removeView(panel); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
