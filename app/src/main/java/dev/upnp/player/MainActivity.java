package dev.upnp.player;

import android.app.Activity;
import android.content.Context;
import android.net.wifi.WifiManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@androidx.media3.common.util.UnstableApi
public final class MainActivity extends Activity {
    private static final int BACKGROUND = Color.rgb(12, 17, 26);
    private static final int SURFACE = Color.rgb(26, 35, 49);
    private static final int ACCENT = Color.rgb(157, 219, 203);
    private static final int MUTED = Color.rgb(170, 181, 198);
    private static final long DISCOVERY_RETRY_DELAY_MS = 1000;
    private static final int HISTORY_INITIAL_COUNT = 5;
    private static final int HISTORY_LOAD_COUNT = 10;
    private static final long SEEK_STEP_MS = 15000;
    private static final long SEEK_REPEAT_DELAY_MS = 350;
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final UpnpClient client = new UpnpClient();
    private final List<UpnpClient.Server> servers = new ArrayList<>();
    private final List<Folder> folders = new ArrayList<>();
    private HistoryStore history;
    private FrameLayout root;
    private LinearLayout content;
    private ScrollView scroll;
    private View navigation;
    private String screen = "home";
    private String focusKey = "";
    private int historyLimit = HISTORY_INITIAL_COUNT;
    private String historyFolderFocus;
    private int homeDiscoveryRequest = -1;
    private String discoveryError;
    private int request;
    private boolean foreground;
    private boolean destroyed;
    private ExoPlayer player;
    private PlayerView playerView;
    private FrameLayout playback;
    private LinearLayout playbackStatus;
    private UpnpClient.Server playingServer;
    private List<UpnpClient.Item> playlist = new ArrayList<>();
    private int playlistIndex;
    private UpnpClient.Item playingItem;
    private boolean started;
    private boolean playbackFailed;
    private boolean completed;
    private long suspendedPosition;
    private boolean suspended;
    private int heldSeekKey = KeyEvent.KEYCODE_UNKNOWN;
    private int heldSeekDirection;
    private long seekHoldStarted;
    private boolean seekRepeated;
    private final Runnable repeatSeek = this::repeatHeldSeek;
    private final Runnable saveProgress = new Runnable() {
        @Override public void run() {
            if (player != null && started && !completed) save(false);
            handler.postDelayed(this, 5000);
        }
    };

    private interface ServerMatch {
        boolean accept(List<UpnpClient.Server> servers);
    }

    private interface SearchFailure {
        void show(Exception error);
    }

    private static final class Folder {
        final UpnpClient.Server server;
        final String id;
        final String title;
        List<UpnpClient.Item> items;
        String focus = "";
        int scrollY;
        String error;
        Folder(UpnpClient.Server server, String id, String title) {
            this.server = server;
            this.id = id;
            this.title = title;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        history = new HistoryStore(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(BACKGROUND);
        setContentView(root);
        render();
        handler.postDelayed(saveProgress, 5000);
    }

    @Override protected void onStart() {
        super.onStart();
        foreground = true;
        if (suspended && playingItem != null) {
            suspended = false;
            prepare(suspendedPosition, false);
        }
        if (screen.equals("home") && playback == null && servers.isEmpty()) discover();
    }

    @Override protected void onPause() {
        stopHeldSeek();
        if (player != null) {
            save(completed);
            player.pause();
        }
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) stopHeldSeek();
    }

    @Override protected void onStop() {
        foreground = false;
        if (homeDiscoveryRequest == request) {
            request++;
            render();
        }
        if (playback != null && playingItem == null) closePlayback();
        if (player != null) {
            suspendedPosition = player.getCurrentPosition();
            suspended = !completed;
            releasePlayer();
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        request++;
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        network.shutdownNow();
        history.close();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        return view;
    }

    private GradientDrawable shape(int color, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(10));
        if (stroke != 0) drawable.setStroke(dp(2), stroke);
        return drawable;
    }

    private Button button(String label, String key, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(18);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setPadding(dp(20), dp(14), dp(20), dp(14));
        button.setMinHeight(dp(58));
        button.setMinimumHeight(dp(58));
        button.setMaxLines(2);
        button.setEllipsize(TextUtils.TruncateAt.END);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, shape(Color.rgb(46, 75, 76), ACCENT));
        background.addState(new int[]{android.R.attr.state_pressed}, shape(Color.rgb(46, 75, 76), ACCENT));
        background.addState(new int[]{}, shape(SURFACE, 0));
        button.setBackground(background);
        button.setTag(key);
        button.setFocusable(true);
        button.setOnFocusChangeListener((view, focused) -> {
            if (focused && playback == null) {
                focusKey = key;
                if (!folders.isEmpty() && screen.equals("folder")) currentFolder().focus = key;
            }
        });
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private Button addButton(LinearLayout parent, String label, String key, Runnable action) {
        Button button = button(label, key, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(9);
        parent.addView(button, params);
        return button;
    }

    private void heading(String label) {
        TextView heading = text(label, 22, Color.WHITE);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(22);
        params.bottomMargin = dp(14);
        content.addView(heading, params);
    }

    private void message(String label) {
        TextView message = text(label, 18, MUTED);
        message.setPadding(0, dp(10), 0, dp(18));
        content.addView(message, new LinearLayout.LayoutParams(-1, -2));
    }

    private Folder currentFolder() {
        return folders.get(folders.size() - 1);
    }

    private void rememberScroll() {
        if (scroll != null && screen.equals("folder") && !folders.isEmpty()) {
            currentFolder().scrollY = scroll.getScrollY();
        }
    }

    private void render() {
        if (destroyed) return;
        if (navigation != null) root.removeView(navigation);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(48), dp(28), dp(48), dp(28));
        navigation = page;
        page.setVisibility(playback == null ? View.VISIBLE : View.INVISIBLE);
        root.addView(page, 0, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = text("區網影院", 28, Color.WHITE);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        top.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        Button home = button("首頁", "home", () -> {
            request++;
            screen = "home";
            folders.clear();
            historyFolderFocus = null;
            focusKey = "home";
            render();
            if (servers.isEmpty()) discover();
        });
        top.addView(home, new LinearLayout.LayoutParams(dp(104), -2));
        Button historyButton = button("觀看紀錄", "history", () -> {
            request++;
            screen = "history";
            folders.clear();
            historyFolderFocus = null;
            historyLimit = HISTORY_INITIAL_COUNT;
            focusKey = "history";
            render();
        });
        LinearLayout.LayoutParams historyParams = new LinearLayout.LayoutParams(dp(148), -2);
        historyParams.leftMargin = dp(12);
        top.addView(historyButton, historyParams);
        page.addView(top, new LinearLayout.LayoutParams(-1, -2));
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, dp(6), 0, 0);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (screen.equals("home")) renderHome();
        else if (screen.equals("history")) renderHistory();
        else renderFolder();
        String key = screen.equals("folder") ? currentFolder().focus : focusKey;
        View target = key.isEmpty() ? null : page.findViewWithTag(key);
        if (target == null) target = firstButton(content);
        if (target == null) target = home;
        View focus = target;
        boolean restoreFolderScroll = screen.equals("folder");
        int y = restoreFolderScroll ? currentFolder().scrollY : 0;
        ScrollView currentScroll = scroll;
        page.post(() -> {
            if (playback == null) {
                focus.requestFocus();
                if (restoreFolderScroll) currentScroll.scrollTo(0, y);
            }
        });
    }

    private View firstButton(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof Button) return child;
            if (child instanceof ViewGroup) {
                View found = firstButton((ViewGroup) child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void renderHome() {
        heading("繼續觀看");
        HistoryStore.Record recent = history.recentUnfinished();
        if (recent == null) message("尚無待續播的影片");
        else {
            HistoryStore.Record record = recent;
            addButton(content, record.title + "    " + progress(record), "continue", () -> openHistory(record, false));
        }
        heading("媒體伺服器");
        boolean discovering = homeDiscoveryRequest == request;
        addButton(content, discovering ? "正在搜尋…" : "重新搜尋", "refresh", this::discover);
        if (discovering) loading();
        else if (discoveryError != null) message(discoveryError);
        for (UpnpClient.Server server : servers) {
            addButton(content, server.name + "  ›", "server:" + server.udn,
                    () -> openFolder(server, "0", server.name));
        }
    }

    private void renderHistory() {
        heading("觀看紀錄");
        List<HistoryStore.Record> records = history.recentFolders(historyLimit + 1);
        if (records.isEmpty()) message("尚無觀看紀錄");
        for (HistoryStore.Record record : records.subList(0, Math.min(historyLimit, records.size()))) {
            Button row = addButton(content, record.title + "    " + progress(record),
                    historyKey(record), () -> openHistory(record, false));
            row.setOnLongClickListener(view -> {
                openHistory(record, true);
                return true;
            });
        }
        if (records.size() > historyLimit) {
            String nextFocus = historyKey(records.get(historyLimit));
            addButton(content, "更多…", "history-more", () -> {
                historyLimit += HISTORY_LOAD_COUNT;
                focusKey = nextFocus;
                render();
            });
        }
    }

    private String historyKey(HistoryStore.Record record) {
        return "record:" + record.udn + ":" + record.parentId;
    }

    private String progress(HistoryStore.Record record) {
        if (record.completed) return "已播完";
        String position = time(record.position);
        return record.duration > 0 ? position + " / " + time(record.duration) : position;
    }

    private String time(long milliseconds) {
        long seconds = Math.max(0, milliseconds / 1000);
        if (seconds >= 3600) return String.format(java.util.Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        return String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private void loading() {
        ProgressBar spinner = new ProgressBar(this);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(38), dp(38));
        params.topMargin = dp(14);
        params.bottomMargin = dp(14);
        content.addView(spinner, params);
    }

    private List<UpnpClient.Server> discoverServers() throws Exception {
        if (!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI)) {
            return client.discover();
        }
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wifi.createMulticastLock("upnp-discovery");
        lock.acquire();
        try {
            return client.discover();
        } finally {
            lock.release();
        }
    }

    private void discover() {
        if (!foreground || homeDiscoveryRequest == request) return;
        int operation = request;
        homeDiscoveryRequest = operation;
        discoveryError = null;
        render();
        searchForServers(operation, found -> {
            if (found.isEmpty()) return false;
            homeDiscoveryRequest = -1;
            servers.clear();
            servers.addAll(found);
            render();
            return true;
        }, error -> {
            homeDiscoveryRequest = -1;
            discoveryError = "搜尋失敗：" + errorMessage(error);
            render();
        });
    }

    private void searchForServers(int operation, ServerMatch match, SearchFailure onError) {
        if (!foreground || !valid(operation)) return;
        network.execute(() -> {
            List<UpnpClient.Server> found;
            try {
                found = discoverServers();
            } catch (IOException unavailable) {
                found = Collections.emptyList();
            } catch (Exception error) {
                handler.post(() -> {
                    if (foreground && valid(operation)) onError.show(error);
                });
                return;
            }
            List<UpnpClient.Server> result = found;
            handler.post(() -> {
                if (!foreground || !valid(operation) || match.accept(result)) return;
                handler.postDelayed(() -> searchForServers(operation, match, onError),
                        DISCOVERY_RETRY_DELAY_MS);
            });
        });
    }

    private void openFolder(UpnpClient.Server server, String id, String title) {
        rememberScroll();
        screen = "folder";
        folders.add(new Folder(server, id, title));
        loadFolder();
    }

    private void renderFolder() {
        Folder folder = currentFolder();
        heading(folder.title);
        addButton(content, "‹ 返回", "up", this::goBack);
        if (folder.error != null) {
            message(folder.error);
            addButton(content, "重試", "retry", this::loadFolder);
        } else if (folder.items == null) loading();
        else if (folder.items.isEmpty()) message("此資料夾沒有可播放的影片");
        else {
            Map<String, HistoryStore.Record> progressByItem = history.forFolder(folder.server.udn, folder.id);
            for (UpnpClient.Item item : folder.items) {
                HistoryStore.Record record = progressByItem.get(item.id);
                String label = (item.folder ? "▸  " : "▶  ") + item.title;
                if (record != null) label += "    " + progress(record);
                addButton(content, label, "item:" + item.id, () -> {
                    rememberScroll();
                    if (item.folder) openFolder(folder.server, item.id, item.title);
                    else startPlayback(folder.server, videos(folder.items), item.id);
                });
            }
        }
    }

    private List<UpnpClient.Item> videos(List<UpnpClient.Item> items) {
        List<UpnpClient.Item> result = new ArrayList<>();
        for (UpnpClient.Item item : items) if (!item.folder) result.add(item);
        return result;
    }

    private void loadFolder() {
        int operation = ++request;
        Folder folder = currentFolder();
        folder.items = null;
        folder.error = null;
        render();
        network.execute(() -> {
            try {
                List<UpnpClient.Item> items = client.browse(folder.server, folder.id);
                handler.post(() -> {
                    if (!valid(operation)) return;
                    history.rememberFolder(folder.server.udn, items);
                    folder.items = items;
                    render();
                });
            } catch (Exception error) {
                handler.post(() -> {
                    if (!valid(operation)) return;
                    folder.items = Collections.emptyList();
                    folder.error = "無法開啟資料夾：" + errorMessage(error);
                    folder.focus = "retry";
                    render();
                });
            }
        });
    }

    private boolean valid(int operation) {
        return !destroyed && request == operation;
    }

    private void openHistory(HistoryStore.Record record, boolean browseFolder) {
        rememberScroll();
        int operation = ++request;
        Runnable retry = () -> openHistory(record, browseFolder);
        showLoadingOverlay("正在搜尋媒體伺服器…");
        searchForServers(operation, found -> {
            for (UpnpClient.Server server : found) {
                if (server.udn.equals(record.udn)) {
                    showPlaybackMessage(browseFolder ? "正在開啟資料夾…" : "正在準備影片…", "取消", this::closePlayback);
                    if (browseFolder) openHistoryFolder(operation, record, server, retry);
                    else resumeHistory(operation, record, server, retry);
                    return true;
                }
            }
            return false;
        }, error -> overlayError((browseFolder ? "無法開啟資料夾：" : "無法續播：") + errorMessage(error), retry));
    }

    private void openHistoryFolder(int operation, HistoryStore.Record record, UpnpClient.Server server, Runnable retry) {
        network.execute(() -> {
            try {
                String title = record.parentId.equals("0") ? server.name : client.metadata(server, record.parentId).title;
                handler.post(() -> {
                    if (!valid(operation)) return;
                    removePlayback();
                    historyFolderFocus = historyKey(record);
                    openFolder(server, record.parentId, title);
                });
            } catch (Exception error) {
                handler.post(() -> {
                    if (!valid(operation)) return;
                    overlayError("無法開啟資料夾：" + errorMessage(error), retry);
                });
            }
        });
    }

    private void resumeHistory(int operation, HistoryStore.Record record, UpnpClient.Server server, Runnable retry) {
        network.execute(() -> {
            try {
                UpnpClient.Item item = client.metadata(server, record.objectId);
                if (item.folder) throw new IllegalStateException("原本的影片已不存在");
                List<UpnpClient.Item> items = videos(client.browse(server, item.parentId));
                boolean included = false;
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i).id.equals(item.id)) {
                        items.set(i, item);
                        included = true;
                        break;
                    }
                }
                if (!included) throw new IllegalStateException("原本的影片已不在資料夾中");
                handler.post(() -> {
                    if (!valid(operation)) return;
                    removePlayback();
                    startPlayback(server, items, item.id);
                });
            } catch (Exception error) {
                handler.post(() -> {
                    if (!valid(operation)) return;
                    overlayError("無法續播：" + errorMessage(error), retry);
                });
            }
        });
    }

    private String errorMessage(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty() ? error.getClass().getSimpleName() : message;
    }

    private void startPlayback(UpnpClient.Server server, List<UpnpClient.Item> items, String id) {
        request++;
        playingServer = server;
        playlist = new ArrayList<>(items);
        for (int i = 0; i < playlist.size(); i++) {
            if (playlist.get(i).id.equals(id)) {
                playEpisode(i);
                return;
            }
        }
        throw new IllegalStateException("影片不在播放清單中");
    }

    private void playEpisode(int index) {
        playlistIndex = index;
        playingItem = playlist.get(playlistIndex);
        HistoryStore.Record record = history.find(playingServer.udn, playingItem.id);
        prepare(record == null || record.completed ? 0 : record.position, true);
    }

    private void prepare(long position, boolean autoplay) {
        releasePlayer();
        removePlayback();
        suspended = false;
        started = false;
        completed = false;
        playbackFailed = false;
        playback = new FrameLayout(this);
        playback.setBackgroundColor(Color.BLACK);
        root.addView(playback, new FrameLayout.LayoutParams(-1, -1));
        navigation.setVisibility(View.INVISIBLE);
        playerView = new PlayerView(this);
        playerView.setKeepScreenOn(true);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        playerView.setControllerAutoShow(true);
        playerView.setControllerShowTimeoutMs(5000);
        playerView.setUseController(true);
        View controller = playerView.findViewById(androidx.media3.ui.R.id.exo_controller);
        controller.setPadding(dp(40), dp(24), dp(40), dp(28));
        controller.findViewById(androidx.media3.ui.R.id.exo_prev).setContentDescription("上一集");
        controller.findViewById(androidx.media3.ui.R.id.exo_next).setContentDescription("下一集");
        playback.addView(playerView, new FrameLayout.LayoutParams(-1, -1));
        TextView title = text(playingItem.title, 20, Color.WHITE);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(48), dp(28), dp(48), dp(18));
        title.setBackgroundColor(0x99000000);
        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        playback.addView(title, titleParams);
        playerView.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) visibility -> title.setVisibility(visibility));
        ExoPlayer engine = new ExoPlayer.Builder(this)
                .setSeekBackIncrementMs(SEEK_STEP_MS)
                .setSeekForwardIncrementMs(SEEK_STEP_MS)
                .build();
        player = engine;
        boolean hasPrevious = playlistIndex > 0;
        boolean hasNext = playlistIndex + 1 < playlist.size();
        playerView.setPlayer(new ForwardingPlayer(engine) {
            @Override public Commands getAvailableCommands() {
                return super.getAvailableCommands().buildUpon()
                        .addIf(COMMAND_SEEK_TO_PREVIOUS, hasPrevious)
                        .addIf(COMMAND_SEEK_TO_NEXT, hasNext)
                        .removeIf(COMMAND_SEEK_TO_PREVIOUS, !hasPrevious)
                        .removeIf(COMMAND_SEEK_TO_NEXT, !hasNext)
                        .build();
            }

            @Override public boolean isCommandAvailable(int command) {
                if (command == COMMAND_SEEK_TO_PREVIOUS) return hasPrevious;
                if (command == COMMAND_SEEK_TO_NEXT) return hasNext;
                return super.isCommandAvailable(command);
            }

            @Override public void seekToPrevious() {
                if (MainActivity.this.player == engine && hasPrevious) {
                    save(completed);
                    playEpisode(playlistIndex - 1);
                }
            }

            @Override public void seekToNext() {
                if (MainActivity.this.player == engine && hasNext) {
                    save(completed);
                    playEpisode(playlistIndex + 1);
                }
            }
        });
        engine.addListener(new Player.Listener() {
            @Override public void onIsPlayingChanged(boolean isPlaying) {
                if (player != engine) return;
                if (isPlaying) {
                    started = true;
                    save(false);
                }
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (player != engine || playbackFailed) return;
                if (state == Player.STATE_ENDED && started && !completed) {
                    completed = true;
                    save(true);
                    if (hasNext) {
                        playEpisode(playlistIndex + 1);
                    } else {
                        engine.setPlayWhenReady(false);
                        showPlaybackMessage("已播放完畢", "返回", MainActivity.this::closePlayback);
                    }
                }
            }
            @Override public void onPlayerError(PlaybackException error) {
                if (player != engine) return;
                playbackFailed = true;
                save(false);
                long retryPosition = engine.getCurrentPosition();
                showPlaybackMessage("播放失敗：" + errorMessage(error), "重試", () -> prepare(retryPosition, true));
            }
        });
        engine.setMediaItem(MediaItem.fromUri(playingItem.url));
        engine.seekTo(Math.max(0, position));
        engine.setPlayWhenReady(autoplay);
        engine.prepare();
        playerView.showController();
        playerView.findViewById(androidx.media3.ui.R.id.exo_play_pause).requestFocus();
    }

    private void save(boolean finished) {
        if (player == null || playingItem == null || (!started && !finished)) return;
        long duration = player.getDuration();
        if (duration == C.TIME_UNSET || duration < 0) duration = 0;
        long position = finished && duration > 0 ? duration : Math.max(0, player.getCurrentPosition());
        history.save(playingServer.udn, playingItem, position, duration, finished);
    }

    private void showLoadingOverlay(String title) {
        removePlayback();
        playback = new FrameLayout(this);
        playback.setBackgroundColor(0xf20c111a);
        root.addView(playback, new FrameLayout.LayoutParams(-1, -1));
        navigation.setVisibility(View.INVISIBLE);
        showPlaybackMessage(title, "取消", this::closePlayback);
    }

    private void overlayError(String message, Runnable retry) {
        showPlaybackMessage(message, "重試", retry);
    }

    private void showPlaybackMessage(String message, String action, Runnable callback) {
        stopHeldSeek();
        if (playbackStatus != null) playback.removeView(playbackStatus);
        playbackStatus = new LinearLayout(this);
        playbackStatus.setOrientation(LinearLayout.VERTICAL);
        playbackStatus.setPadding(dp(28), dp(28), dp(28), dp(28));
        playbackStatus.setBackground(shape(SURFACE, 0));
        TextView status = text(message, 22, Color.WHITE);
        playbackStatus.addView(status, new LinearLayout.LayoutParams(-1, -2));
        Button button = button(action, "playback-action", callback);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, -2);
        buttonParams.topMargin = dp(24);
        playbackStatus.addView(button, buttonParams);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(Math.min(dp(560), getResources().getDisplayMetrics().widthPixels - dp(96)), -2, Gravity.CENTER);
        playback.addView(playbackStatus, params);
        button.requestFocus();
    }

    private void releasePlayer() {
        stopHeldSeek();
        if (playerView != null) playerView.setPlayer(null);
        if (player != null) {
            ExoPlayer old = player;
            player = null;
            old.release();
        }
    }

    private void removePlayback() {
        if (playback != null) root.removeView(playback);
        playback = null;
        playbackStatus = null;
        playerView = null;
        if (navigation != null) navigation.setVisibility(View.VISIBLE);
    }

    private void closePlayback() {
        request++;
        save(completed);
        releasePlayer();
        removePlayback();
        playingItem = null;
        playingServer = null;
        suspended = false;
        render();
        if (screen.equals("home") && servers.isEmpty()) discover();
    }

    private void goBack() {
        request++;
        if (playback != null) {
            closePlayback();
            return;
        }
        if (screen.equals("folder") && folders.size() > 1) {
            folders.remove(folders.size() - 1);
            render();
            if (currentFolder().items == null) loadFolder();
        } else if (screen.equals("folder") && historyFolderFocus != null) {
            screen = "history";
            folders.clear();
            focusKey = historyFolderFocus;
            historyFolderFocus = null;
            render();
        } else if (!screen.equals("home")) {
            screen = "home";
            folders.clear();
            focusKey = "";
            render();
            if (servers.isEmpty()) discover();
        } else super.onBackPressed();
    }

    @Override public void onBackPressed() {
        goBack();
    }

    private boolean handleSeekKey(KeyEvent event) {
        int key = event.getKeyCode();
        if (heldSeekKey != KeyEvent.KEYCODE_UNKNOWN && key == heldSeekKey) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                int direction = heldSeekDirection;
                boolean shortPress = !seekRepeated && !event.isCanceled();
                stopHeldSeek();
                if (shortPress) {
                    if (direction > 0) player.seekForward();
                    else player.seekBack();
                }
            }
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;

        int direction = 0;
        if (key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) direction = 1;
        else if (key == KeyEvent.KEYCODE_MEDIA_REWIND) direction = -1;
        else if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            View focus = getCurrentFocus();
            if (focus != null && playerView.isControllerFullyVisible()) {
                int id = focus.getId();
                if (id == androidx.media3.ui.R.id.exo_ffwd || id == androidx.media3.ui.R.id.exo_ffwd_with_amount) direction = 1;
                if (id == androidx.media3.ui.R.id.exo_rew || id == androidx.media3.ui.R.id.exo_rew_with_amount) direction = -1;
            }
        }
        if (direction == 0 || !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return false;
        if (event.getRepeatCount() == 0) {
            stopHeldSeek();
            heldSeekKey = key;
            heldSeekDirection = direction;
            seekHoldStarted = SystemClock.uptimeMillis();
            playerView.showController();
            handler.postDelayed(repeatSeek, ViewConfiguration.getLongPressTimeout());
        }
        return true;
    }

    private void repeatHeldSeek() {
        seekRepeated = true;
        long duration = player.getDuration();
        if (duration <= 0 || !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return;
        long elapsed = SystemClock.uptimeMillis() - seekHoldStarted;
        long step = elapsed >= 5000 ? 120000 : elapsed >= 2000 ? 60000 : SEEK_STEP_MS;
        long current = player.getCurrentPosition();
        long target = Math.max(0, Math.min(duration, current + heldSeekDirection * step));
        playerView.showController();
        if (target != current) player.seekTo(target);
        if (heldSeekKey != KeyEvent.KEYCODE_UNKNOWN && target > 0 && target < duration) {
            handler.postDelayed(repeatSeek, SEEK_REPEAT_DELAY_MS);
        }
    }

    private void stopHeldSeek() {
        handler.removeCallbacks(repeatSeek);
        heldSeekKey = KeyEvent.KEYCODE_UNKNOWN;
        seekRepeated = false;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event);
        if (playerView != null && player != null && playbackStatus == null
                && (handleSeekKey(event) || playerView.dispatchKeyEvent(event))) return true;
        return super.dispatchKeyEvent(event);
    }
}
