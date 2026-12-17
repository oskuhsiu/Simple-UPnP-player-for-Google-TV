package dev.upnp.lab;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.ExoPlayer;

import java.io.File;
import java.io.IOException;

import static android.os.SystemClock.elapsedRealtime;
import static dev.upnp.lab.HeadGestures.*;

@androidx.media3.common.util.UnstableApi
public final class LabActivity extends Activity implements SensorEventListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float[] matrix = new float[9];
    private SensorManager sensors;
    private Sensor sensor;
    private String trialName, trace, mode;
    private Trial trial;
    private ExoPlayer player;
    private Stereo stereo;
    private Overlay overlay;
    private boolean countdown, active, panel, calibrating;
    private long start = -1, lastSample = -1, nextSeek;
    private int rotation = -1, seekStep;
    private Limits horizontal, vertical;
    private HeadGestures detector;
    private Calibration calibration;
    private final Runnable silence = () -> interrupt(lastSample + GAP_MS + 1, "gap");

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        sensors = getSystemService(SensorManager.class);
        if (!getIntent().getBooleanExtra("nosensor", false)) {
            sensor = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
            if (sensor == null) sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        }
        trialName = getIntent().getStringExtra("trial");
        if (trialName == null) trialName = "run" + System.currentTimeMillis();
        trace = getIntent().getStringExtra("trace");
        mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = "standard";
        if (!trialName.matches("[a-zA-Z0-9_-]{1,48}") || trace != null && !trace.matches("[a-zA-Z0-9_-]{1,48}")
                || !mode.matches("personal|standard|small")) {
            message("試次設定錯誤");
        } else if (!new File(getFilesDir(), "video.mp4").isFile()) {
            message("請先載入 video.mp4");
        } else if (trace == null) {
            setup();
        } else {
            countdown(mode);
        }
    }

    private void message(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(22);
        label.setGravity(Gravity.CENTER);
        label.setOnLongClickListener(v -> { finish(); return true; });
        setContentView(label);
    }

    private void setup() {
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setGravity(Gravity.CENTER);
        if (sensor == null && trace == null) {
            TextView label = new TextView(this);
            label.setText("無頭向感測，僅限手持操作");
            label.setTextSize(20);
            menu.addView(label);
        } else {
            option(menu, "校準後觀看", "personal");
            option(menu, "小幅動作", "small");
        }
        option(menu, "開始播放", "standard");
        setContentView(menu);
    }

    private void option(LinearLayout menu, String title, String choice) {
        Button button = new Button(this);
        button.setText(title);
        button.setOnClickListener(v -> countdown(choice));
        menu.addView(button);
    }

    private void countdown(String choice) {
        mode = choice;
        countdown = true;
        message("請入盒   ·   5 秒後開始");
        main.postDelayed(this::begin, 5000);
    }

    private void begin() {
        countdown = false;
        try {
            trial = new Trial(new File(getFilesDir(), trialName),
                    trace == null ? null : new File(getFilesDir(), trace + ".csv"));
        } catch (IOException e) {
            message("無法開啟試次  " + e.getMessage());
            return;
        }
        horizontal = vertical = mode.equals("small") ? SMALL : STANDARD;
        calibrating = mode.equals("personal");
        player = new ExoPlayer.Builder(this).build();
        stereo = new Stereo(this, player);
        overlay = new Overlay();
        FrameLayout root = new FrameLayout(this);
        root.addView(stereo);
        root.addView(overlay);
        setContentView(root);
        active = true;
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY && start < 0 && active) startInput();
                if (state == Player.STATE_ENDED && active) {
                    stopSeek(now());
                    player.pause();
                    log(now(), "ended");
                }
            }

            @Override public void onPlayerError(PlaybackException error) {
                fail("播放失敗  " + error.getErrorCodeName());
            }
        });
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(new File(getFilesDir(), "video.mp4"))),
                getIntent().getLongExtra("position", 0));
        player.prepare();
        player.setPlayWhenReady(!getIntent().getBooleanExtra("paused", false));
    }

    private long now() {
        return start < 0 ? 0 : elapsedRealtime() - start;
    }

    private void startInput() {
        start = elapsedRealtime();
        log(0, "start," + mode + "," + (sensor == null ? "none" : sensor.getType()));
        listen();
    }

    private void listen() {
        if (trace != null) replay();
        else if (sensor != null) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
    }

    private void replay() {
        try {
            while (active && trial.kind() != null) {
                long ms = trial.time;
                long delay = ms - now();
                if (delay > 0) {
                    main.postDelayed(this::replay, delay);
                    return;
                }
                switch (trial.kind()) {
                    case "demo", "pose" -> sample(ms, trial.rotation(), trial.matrix());
                    case "tap" -> tap(ms);
                    case "background" -> {
                        player.pause();
                        interrupt(ms, "background");
                    }
                    case "resume" -> interrupt(ms, "resume");
                    case "gap" -> {
                        if (lastSample >= 0) interrupt(ms, "gap");
                    }
                    case "error" -> {
                        interrupt(ms, "error");
                        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(new File(getFilesDir(), "missing.mp4"))));
                        player.prepare();
                        return;
                    }
                    case "exit" -> { finish(); return; }
                    default -> throw new IOException("未知輸入");
                }
                trial.advance();
                if (lastSample >= 0 && (trial.kind() == null || trial.time - lastSample > GAP_MS)) {
                    main.postDelayed(silence, Math.max(0, lastSample + GAP_MS + 1 - now()));
                }
            }
        } catch (IOException | NumberFormatException | IndexOutOfBoundsException e) {
            fail("軌跡格式錯誤");
        }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        long ms = event.timestamp / 1_000_000 - start;
        if (!active || ms < 0 || now() - ms > GAP_MS) return;
        SensorManager.getRotationMatrixFromVector(matrix, event.values);
        sample(ms, getWindowManager().getDefaultDisplay().getRotation(), matrix);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void sample(long ms, int display, float[] values) {
        if (lastSample >= 0 && (ms <= lastSample || ms - lastSample > GAP_MS || rotation != display)) {
            interrupt(ms - lastSample > GAP_MS ? lastSample + GAP_MS + 1 : ms, "gap");
        }
        if (lastSample < 0) {
            rotation = display;
            if (calibrating) calibration = new Calibration(display);
            else detector = new HeadGestures(display, horizontal, vertical);
        }
        lastSample = ms;
        main.removeCallbacks(silence);
        if (trace == null) main.postDelayed(silence, GAP_MS + 1);
        trial.sample(ms, calibrating, display, values);
        if (calibrating) {
            if (calibration.sample(ms, values)) {
                horizontal = calibration.horizontal();
                vertical = calibration.vertical();
                detector = new HeadGestures(display, horizontal, vertical);
                calibrating = false;
            }
            if (calibration.measurement != null) log(ms, calibration.measurement);
            if (!calibrating) log(ms, "settings," + horizontal + "," + vertical);
            overlay.invalidate();
            return;
        }
        Gesture gesture = detector.sample(ms, values);
        if (gesture != null) {
            log(ms, "gesture," + gesture);
            switch (gesture) {
                case UP -> {
                    panel = !panel;
                    log(ms, "panel");
                    overlay.invalidate();
                }
                case DOWN -> toggle(ms);
                case LEFT, RIGHT -> seek(ms, gesture == Gesture.LEFT ? -15000 : 15000);
                case VERTICAL -> {}
                case HORIZONTAL -> {
                    if (panel) {
                        panel = false;
                        log(ms, "cancel");
                        overlay.invalidate();
                    }
                }
                case HOLD_LEFT, HOLD_RIGHT -> {
                    seekStep = gesture == Gesture.HOLD_LEFT ? -15000 : 15000;
                    nextSeek = ms;
                }
                case STOP -> stopSeek(ms);
            }
        }
        if (seekStep != 0 && ms >= nextSeek) {
            seek(ms, seekStep);
            nextSeek = ms + 350;
        }
    }

    private void seek(long ms, int step) {
        long before = player.getCurrentPosition();
        long end = player.getDuration();
        long after = Math.max(0, Math.min(before + step, end));
        if (before != after) {
            player.seekTo(after);
            trial.log(ms, "seek", before, player.getCurrentPosition(), player.getPlayWhenReady(), panel);
            overlay.flash(step < 0 ? "−15 秒" : "+15 秒");
        }
        if (after <= 0 || after >= end) stopSeek(ms);
    }

    private void stopSeek(long ms) {
        if (seekStep == 0) return;
        seekStep = 0;
        log(ms, "stop");
    }

    private void tap(long ms) {
        if (!active || start < 0 || calibrating) return;
        trial.interrupt(ms, "tap");
        toggle(ms);
    }

    private void toggle(long ms) {
        if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
        player.setPlayWhenReady(!player.getPlayWhenReady());
        log(ms, "toggle");
        overlay.flash(player.getPlayWhenReady() ? "播放" : "暫停");
    }

    private void interrupt(long ms, String reason) {
        main.removeCallbacks(silence);
        stopSeek(ms);
        lastSample = -1;
        trial.interrupt(ms, reason);
        log(ms, reason);
    }

    private void log(long ms, String action) {
        long position = player.getCurrentPosition();
        trial.log(ms, action, position, position, player.getPlayWhenReady(), panel);
    }

    private void fail(String text) {
        if (player == null) return;
        if (!"error".equals(trial.kind())) interrupt(now(), "error");
        log(now(), "failure");
        release();
        message(text);
    }

    @Override public void onBackPressed() {
        finish();
    }

    @Override protected void onPause() {
        if (countdown) {
            countdown = false;
            main.removeCallbacksAndMessages(null);
            setup();
        }
        if (active) {
            active = false;
            player.pause();
            overlay.clear.run();
            sensors.unregisterListener(this);
            main.removeCallbacksAndMessages(null);
            interrupt(now(), isFinishing() ? "exit" : "background");
            stereo.onPause();
        }
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (player == null || active) return;
        active = true;
        stereo.onResume();
        overlay.invalidate();
        if (start >= 0) {
            interrupt(now(), "resume");
            if (trace != null) {
                try {
                    while (trial.kind() != null && trial.time < now()) trial.advance();
                } catch (IOException e) {
                    fail("軌跡格式錯誤");
                    return;
                }
            }
            listen();
        } else if (player.getPlaybackState() == Player.STATE_READY) startInput();
    }

    @Override protected void onDestroy() {
        if (player != null) release();
        super.onDestroy();
    }

    private void release() {
        active = false;
        main.removeCallbacksAndMessages(null);
        sensors.unregisterListener(this);
        DecoderCounters counters = player.getVideoDecoderCounters();
        if (counters != null) {
            counters.ensureUpdated();
            log(now(), "decoder," + counters.decoderInitCount + "," + counters.renderedOutputBufferCount);
        }
        stereo.release();
        player.release();
        player = null;
        try {
            trial.close();
        } catch (IOException e) {
            android.util.Log.e("Cardboard", "試次儲存失敗", e);
        }
    }

    private final class Overlay extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String feedback = "";
        private final Runnable clear = () -> { feedback = ""; invalidate(); };

        Overlay() {
            super(LabActivity.this);
            ink.setTextAlign(Paint.Align.CENTER);
            setOnClickListener(v -> tap(now()));
            setOnLongClickListener(v -> { finish(); return true; });
        }

        void flash(String value) {
            feedback = value;
            invalidate();
            main.removeCallbacks(clear);
            main.postDelayed(clear, 700);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (!active) return;
            float eye = getWidth() / 2f;
            ink.setTextSize(eye / 22);
            String title = calibrating ? calibration == null ? "保持自然姿勢" : calibration.prompt() : feedback;
            for (int i = 0; i < 2; i++) {
                float x = (i + .5f) * eye;
                if (!title.isEmpty()) badge(canvas, x, getHeight() * .35f, title);
                if (panel) badge(canvas, x, getHeight() * .65f,
                        player.getPlayWhenReady() ? "← −15     ↓ 暫停     +15 →" : "← −15     ↓ 播放     +15 →");
            }
        }

        private void badge(Canvas canvas, float x, float y, String text) {
            float pad = ink.getTextSize();
            float half = ink.measureText(text) / 2 + pad;
            ink.setColor(0xdc101820);
            canvas.drawRoundRect(x - half, y - pad, x + half, y + pad, pad, pad, ink);
            ink.setColor(0xffffffff);
            canvas.drawText(text, x, y + pad * .35f, ink);
        }
    }
}
