package codes.xct.voice;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

// Live team voice bridge (v9).
// Downlink: core -> UDP 127.0.0.1:19001 [ssrc 4B BE][opus frame] -> decode -> speaker.
//   Garena frames are SILK wideband; MediaCodec opus decoder at 48kHz upsamples
//   them and playback at 48kHz sounds correct (proven live v8).
// Uplink: mic 16kHz mono PCM16 -> UDP 127.0.0.1:19002 raw PCM (640B/20ms) -> core
//   encodes with real libopus (VOIP, 16kHz, 96kbps CBR) exactly like the proven
//   TTS uplink. v7/v8 used Android MediaCodec opus encoder, which emits CELT
//   fullband frames Garena decodes as static.
// Mic state: micActive is true only while AudioRecord is actually capturing;
// toggles reflect it, and apply() reconciles races (dead thread restarts).
public class AudioBridge {
    private static final String TAG = "AudioBridge";
    private static final int RATE_DOWN = 48000;
    private static final int RATE_UP = 16000;
    private static final int FRAME_UP = 320; // 20ms at 16kHz
    public static volatile String lastError = "";
    public static volatile long downFrames = 0, upFrames = 0, micCaptured = 0, micGated = 0, playedFrames = 0;
    public static volatile int micRms = 0, micPeak = 0, micPostRms = 0, micGain100 = 100;
    public static volatile boolean micActive = false, hearActive = false;
    public static String counters() {
        return "audio down=" + downFrames + " played=" + playedFrames
                + " micCap=" + micCaptured + " micSent=" + upFrames + " gated=" + micGated
                + " micRms=" + micRms + " postRms=" + micPostRms
                + " gain=" + (micGain100 / 100.0) + " micPeak=" + micPeak
                + " micActive=" + micActive
                + (lastError.isEmpty() ? "" : " err=" + lastError);
    }

    private static Thread downThread, upThread;
    private static volatile boolean downRun = false, upRun = false;
    private static volatile int downGen = 0, upGen = 0;
    private static DatagramSocket downSock, upSock;
    private static AudioTrack track;
    private static AudioRecord record;
    private static Context appCtx;

    public static boolean supported() { return Build.VERSION.SDK_INT >= 29; }
    public static boolean micPermission(Context ctx) {
        return ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static synchronized void apply(Context ctx) {
        appCtx = ctx.getApplicationContext();
        boolean wantDown = supported() && AppState.botRunning && !AppState.muteHear;
        boolean wantUp = supported() && AppState.botRunning && !AppState.muteMic && !AppState.musicPlaying
                && micPermission(ctx);
        if (wantDown && (downThread == null || !downThread.isAlive())) startDown();
        if (!wantDown && downRun) stopDown();
        if (wantUp && (upThread == null || !upThread.isAlive())) startUp();
        if (!wantUp && upRun) stopUp();
    }

    public static synchronized void stopAll() { stopDown(); stopUp(); }

    // Called by capture/playback threads when they exit: if state still wants
    // audio (toggle race, transient failure), restart instead of staying dead
    // while the button shows "on".
    private static void reconcileSoon() {
        Context ctx = appCtx;
        if (ctx == null) return;
        new Thread(() -> {
            try { Thread.sleep(3000); } catch (Exception ignored) {}
            apply(ctx);
        }, "xct-audio-reconcile").start();
    }

    private static MediaFormat opusFormat() {
        MediaFormat f = MediaFormat.createAudioFormat("audio/opus", RATE_DOWN, 1);
        ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        head.put("OpusHead".getBytes());
        head.put((byte) 1); head.put((byte) 1);
        head.putShort((short) 0); head.putInt(RATE_DOWN);
        head.putShort((short) 0); head.put((byte) 0);
        head.flip();
        f.setByteBuffer("csd-0", head);
        ByteBuffer pre = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        pre.putLong(0); pre.flip();
        f.setByteBuffer("csd-1", pre);
        ByteBuffer seek = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        seek.putLong(80_000_000L); seek.flip();
        f.setByteBuffer("csd-2", seek);
        return f;
    }

    private static void startDown() {
        downRun = true;
        final int gen = ++downGen;
        downThread = new Thread(() -> {
            MediaCodec dec = null;
            DatagramSocket sock = null;
            AudioTrack trk = null;
            try {
                sock = new DatagramSocket(19001, InetAddress.getByName(Vault.host()));
                sock.setReceiveBufferSize(256 * 1024);
                int minBuf = AudioTrack.getMinBufferSize(RATE_DOWN,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                trk = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(RATE_DOWN)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                        .setBufferSizeInBytes(Math.max(minBuf, RATE_DOWN))
                        .setTransferMode(AudioTrack.MODE_STREAM).build();
                trk.play();
                track = trk; downSock = sock;
                dec = MediaCodec.createDecoderByType("audio/opus");
                dec.configure(opusFormat(), null, null, 0);
                dec.start();
                hearActive = true;
                byte[] buf = new byte[2048];
                long curSsrc = -1;
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                while (downRun && gen == downGen) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    sock.receive(p);
                    int len = p.getLength();
                    if (len <= 4) continue;
                    long ssrc = ((buf[0] & 0xffL) << 24) | ((buf[1] & 0xffL) << 16)
                              | ((buf[2] & 0xffL) << 8) | (buf[3] & 0xffL);
                    if (ssrc != curSsrc) { curSsrc = ssrc; try { dec.flush(); } catch (Exception ignored) {} }
                    int in = dec.dequeueInputBuffer(0);
                    if (in >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(in);
                        ib.clear(); ib.put(buf, 4, len - 4);
                        dec.queueInputBuffer(in, 0, len - 4, 0, 0);
                        downFrames++;
                    }
                    int out;
                    while ((out = dec.dequeueOutputBuffer(info, 0)) >= 0) {
                        ByteBuffer ob = dec.getOutputBuffer(out);
                        byte[] pcm = new byte[info.size];
                        ob.position(info.offset); ob.get(pcm);
                        trk.write(pcm, 0, pcm.length); playedFrames++;
                        dec.releaseOutputBuffer(out, false);
                    }
                }
            } catch (Exception e) {
                if (downRun && gen == downGen) { lastError = "hear: " + e; Log.e(TAG, "down", e); }
            } finally {
                if (gen == downGen) { hearActive = false; downRun = false; }
                try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) {}
                try { if (trk != null) { trk.stop(); trk.release(); if (track == trk) track = null; } } catch (Exception ignored) {}
                try { if (sock != null) sock.close(); if (downSock == sock) downSock = null; } catch (Exception ignored) {}
                reconcileSoon();
            }
        }, "xct-audio-down");
        downThread.start();
    }

    private static void stopDown() {
        downRun = false; downGen++;
        hearActive = false;
        try { if (downSock != null) downSock.close(); } catch (Exception ignored) {}
    }

    private static void startUp() {
        upRun = true;
        final int gen = ++upGen;
        upThread = new Thread(() -> {
            DatagramSocket sock = null;
            AudioRecord rec = null;
            try {
                sock = new DatagramSocket(); upSock = sock;
                InetAddress core = InetAddress.getByName(Vault.host());
                int minBuf = AudioRecord.getMinBufferSize(RATE_UP,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                // VOICE_RECOGNITION: flatter capture than VOICE_COMMUNICATION,
                // whose built-in AGC/NS pumped quiet speech down and loud
                // speech into clipping (v9 live report). AEC/NS still enabled
                // manually below for same-phone echo.
                rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        RATE_UP, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minBuf, FRAME_UP * 2 * 10));
                record = rec;
                if (rec.getState() != AudioRecord.STATE_INITIALIZED)
                    throw new IllegalStateException("mic init failed (permission or in use)");
                try {
                    if (AcousticEchoCanceler.isAvailable())
                        AcousticEchoCanceler.create(rec.getAudioSessionId()).setEnabled(true);
                    if (NoiseSuppressor.isAvailable())
                        NoiseSuppressor.create(rec.getAudioSessionId()).setEnabled(true);
                } catch (Exception ignored) {}
                rec.startRecording();
                if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                    throw new IllegalStateException("mic did not start recording");
                micActive = true;
                lastError = "";
                byte[] pcm = new byte[FRAME_UP * 2];
                // v10 voice DSP state: DC-block highpass, soft gate, AGC,
                // soft limiter. Quiet speech was gated out (RMS 350 hard
                // gate) and loud speech clipped (no gain control).
                double hpPrevIn = 0, hpPrevOut = 0;
                double gain = 1.0, speechRmsEst = 0, gateGain = 0.0;
                int gateHold = 0;
                final double GATE_OPEN = 110;      // was 350: cut quiet speech
                final double TARGET_RMS = 2600;    // AGC target speech level
                final double MAX_GAIN = 6.0, MIN_GAIN = 0.2;
                while (upRun && gen == upGen) {
                    int read = 0;
                    while (read < pcm.length && upRun && gen == upGen) {
                        int r = rec.read(pcm, read, pcm.length - read);
                        if (r <= 0) break;
                        read += r;
                    }
                    if (!upRun || gen != upGen) break;
                    if (read < pcm.length) {
                        // Capture stalled (e.g. background mic restriction):
                        // surface it instead of silently showing "Mic on".
                        throw new IllegalStateException("mic read stalled r=" + read);
                    }
                    micCaptured++;
                    // Decode + DC-block highpass (~80Hz) to kill rumble/DC.
                    double[] s = new double[FRAME_UP];
                    double sum = 0;
                    for (int i = 0; i < FRAME_UP; i++) {
                        int v = (pcm[i * 2] & 0xff) | (pcm[i * 2 + 1] << 8);
                        double y = 0.97 * (hpPrevOut + v - hpPrevIn);
                        hpPrevIn = v; hpPrevOut = y;
                        s[i] = y; sum += y * y;
                    }
                    double rms = Math.sqrt(sum / FRAME_UP);
                    micRms = (int) rms;
                    micPeak = Math.max((int) (micPeak * 0.98), (int) rms);
                    // Soft gate: open fast on speech, close slowly after
                    // 500ms hangover, attenuate to 12% instead of hard
                    // silence so word starts/ends are not chopped.
                    if (rms >= GATE_OPEN) gateHold = 25; else if (gateHold > 0) gateHold--;
                    double gateTarget = gateHold > 0 ? 1.0 : 0.12;
                    gateGain += (gateTarget - gateGain) * (gateTarget > gateGain ? 0.6 : 0.08);
                    if (gateTarget < 1.0) micGated++;
                    // AGC: track speech level only while gate open; slow
                    // release so pauses/static are not pumped up.
                    if (rms >= GATE_OPEN) {
                        speechRmsEst = speechRmsEst == 0 ? rms
                                : speechRmsEst * 0.92 + rms * 0.08;
                        double want = Math.max(MIN_GAIN,
                                Math.min(MAX_GAIN, TARGET_RMS / Math.max(speechRmsEst, 1)));
                        gain += (want - gain) * (want < gain ? 0.25 : 0.04);
                    }
                    micGain100 = (int) (gain * 100);
                    // Apply gate+gain with soft limiter (tanh knee above
                    // 18000) so loud speech compresses instead of clipping.
                    byte[] send = new byte[pcm.length];
                    double postSum = 0;
                    double total = gain * gateGain;
                    for (int i = 0; i < FRAME_UP; i++) {
                        double x = s[i] * total;
                        double ax = Math.abs(x);
                        if (ax > 18000) x = Math.signum(x)
                                * (18000 + 12000 * Math.tanh((ax - 18000) / 12000));
                        int v = (int) Math.max(-32767, Math.min(32767, Math.round(x)));
                        postSum += (double) v * v;
                        send[i * 2] = (byte) (v & 0xff);
                        send[i * 2 + 1] = (byte) ((v >> 8) & 0xff);
                    }
                    micPostRms = (int) Math.sqrt(postSum / FRAME_UP);
                    sock.send(new DatagramPacket(send, send.length, core, 19002));
                    upFrames++;
                }
            } catch (Exception e) {
                if (upRun && gen == upGen) { lastError = "mic: " + e.getMessage(); Log.e(TAG, "up", e); }
            } finally {
                if (gen == upGen) { micActive = false; micRms = 0; upRun = false; }
                try { if (rec != null) { rec.stop(); rec.release(); if (record == rec) record = null; } } catch (Exception ignored) {}
                try { if (sock != null) { sock.close(); if (upSock == sock) upSock = null; } } catch (Exception ignored) {}
                reconcileSoon();
            }
        }, "xct-audio-up");
        upThread.start();
    }

    private static void stopUp() {
        upRun = false; upGen++;
        micActive = false;
        try { if (record != null) record.stop(); } catch (Exception ignored) {}
    }
}
