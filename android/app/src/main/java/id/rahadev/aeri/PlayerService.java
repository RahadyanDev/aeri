package id.rahadev.aeri;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Background playback: queue, shuffle / repeat, autoplay radio,
 * media session (lock screen, headset buttons) and the notification.
 */
public class PlayerService extends Service {
    public static final String ACTION_TOGGLE = "id.rahadev.aeri.TOGGLE";
    public static final String ACTION_NEXT = "id.rahadev.aeri.NEXT";
    public static final String ACTION_PREV = "id.rahadev.aeri.PREV";
    public static final String ACTION_CLOSE = "id.rahadev.aeri.CLOSE";

    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    private static final int NOTIFICATION_ID = 42;
    private static final String CHANNEL_ID = "playback";

    public interface Listener {
        void onPlayerStateChanged();
        void onPlayerError(String message);
    }

    public class LocalBinder extends Binder {
        public PlayerService getService() {
            return PlayerService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private Store store;
    private Listener listener;

    private final List<Track> queue = new ArrayList<>();
    private final List<Integer> shuffleOrder = new ArrayList<>();
    private int index = -1;
    private boolean shuffle = false;
    private int repeat = REPEAT_OFF;
    private boolean playing = false;
    private boolean buffering = false;
    private boolean prepared = false;
    private float speed = 1.0f;
    private long sleepAtMs = 0;
    private int generation = 0;
    private boolean retriedCurrent = false;
    private boolean resumeOnFocusGain = false;
    private Bitmap currentArt;

    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                pause();
            }
        }
    };

    private final AudioManager.OnAudioFocusChangeListener focusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int change) {
                    if (change == AudioManager.AUDIOFOCUS_LOSS) {
                        resumeOnFocusGain = false;
                        pause();
                    } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        resumeOnFocusGain = playing;
                        pause();
                    } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        if (player != null && prepared) player.setVolume(0.25f, 0.25f);
                    } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                        if (player != null && prepared) player.setVolume(1f, 1f);
                        if (resumeOnFocusGain) {
                            resumeOnFocusGain = false;
                            play();
                        }
                    }
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        store = new Store(this);
        speed = store.speed();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);

        session = new MediaSession(this, "Aeri");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(true); }
            @Override public void onSkipToPrevious() { previous(); }
            @Override public void onSeekTo(long pos) { seekTo(pos); }
            @Override public void onStop() { pause(); }
        });
        session.setActive(true);

        registerReceiver(noisyReceiver,
                new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_TOGGLE: toggle(); break;
                case ACTION_NEXT: next(true); break;
                case ACTION_PREV: previous(); break;
                case ACTION_CLOSE:
                    pause();
                    stopForeground(true);
                    stopSelf();
                    break;
                default: break;
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(noisyReceiver);
        } catch (Exception ignored) {
        }
        releasePlayer();
        if (session != null) {
            session.setActive(false);
            session.release();
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    // -------------------------------------------------------------- queue

    public synchronized void playQueue(List<Track> tracks, int startIndex, boolean shufflePlay) {
        List<Track> songs = new ArrayList<>();
        for (Track t : tracks) if (t.isSong()) songs.add(t);
        if (songs.isEmpty()) return;
        queue.clear();
        queue.addAll(songs);
        shuffle = shufflePlay;
        rebuildShuffleOrder();
        index = Math.max(0, Math.min(startIndex, queue.size() - 1));
        if (shufflePlay) {
            // Start from the tapped song, then shuffle the rest behind it.
            shuffleOrder.remove(Integer.valueOf(index));
            shuffleOrder.add(0, index);
        }
        startCurrent();
    }

    public synchronized void playTrack(Track track) {
        List<Track> single = new ArrayList<>();
        single.add(track);
        playQueue(single, 0, false);
    }

    public synchronized void addToQueue(Track track) {
        if (!track.isSong()) return;
        queue.add(track);
        rebuildShuffleOrder();
        notifyChanged();
    }

    public synchronized void playNext(Track track) {
        if (!track.isSong()) return;
        int at = index >= 0 ? index + 1 : 0;
        queue.add(Math.min(at, queue.size()), track);
        rebuildShuffleOrder();
        notifyChanged();
    }

    public synchronized List<Track> queue() {
        return new ArrayList<>(queue);
    }

    public synchronized int index() {
        return index;
    }

    public synchronized Track current() {
        return index >= 0 && index < queue.size() ? queue.get(index) : null;
    }

    public synchronized void jumpTo(int queueIndex) {
        if (queueIndex < 0 || queueIndex >= queue.size()) return;
        index = queueIndex;
        startCurrent();
    }

    private void rebuildShuffleOrder() {
        shuffleOrder.clear();
        for (int i = 0; i < queue.size(); i++) shuffleOrder.add(i);
        Collections.shuffle(shuffleOrder);
    }

    private int orderPosition() {
        if (!shuffle) return index;
        int pos = shuffleOrder.indexOf(index);
        return pos >= 0 ? pos : 0;
    }

    private Integer nextIndex(boolean user) {
        if (queue.isEmpty()) return null;
        if (!user && repeat == REPEAT_ONE) return index;
        int pos = orderPosition() + 1;
        if (pos < queue.size()) {
            return shuffle ? shuffleOrder.get(pos) : pos;
        }
        if (repeat == REPEAT_ALL) {
            return shuffle ? shuffleOrder.get(0) : 0;
        }
        return null;
    }

    private Integer previousIndex() {
        if (queue.isEmpty()) return null;
        int pos = orderPosition() - 1;
        if (pos >= 0) return shuffle ? shuffleOrder.get(pos) : pos;
        if (repeat == REPEAT_ALL) {
            return shuffle ? shuffleOrder.get(shuffleOrder.size() - 1) : queue.size() - 1;
        }
        return null;
    }

    // ----------------------------------------------------------- playback

    private synchronized void startCurrent() {
        final Track track = current();
        if (track == null) return;
        retriedCurrent = false;
        final int gen = ++generation;
        buffering = true;
        playing = true;
        prepared = false;
        currentArt = null;
        loadArt(track);
        updateNotification();
        notifyChanged();

        // A downloaded copy plays offline, no stream lookup needed.
        String local = track.localUri;
        if (local == null) {
            Track downloaded = store.downloadFor(track.videoId);
            if (downloaded != null) local = downloaded.localUri;
        }
        if (local != null) {
            prepare(Uri.parse(local), null, gen);
            return;
        }

        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Ytm.Stream stream = Ytm.stream(track.videoId);
                    final Map<String, String> headers = new HashMap<>();
                    headers.put("User-Agent", Ytm.VISIONOS_UA);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (PlayerService.this) {
                                if (gen == generation) {
                                    prepare(Uri.parse(stream.url), headers, gen);
                                }
                            }
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (PlayerService.this) {
                                if (gen != generation) return;
                                buffering = false;
                                playing = false;
                                if (listener != null) {
                                    listener.onPlayerError("Could not play “" + track.title
                                            + "”: " + e.getMessage());
                                }
                                notifyChanged();
                            }
                        }
                    });
                }
            }
        });
        maybeAutoplayRadio(track);
    }

    private void prepare(Uri uri, Map<String, String> headers, final int gen) {
        releasePlayer();
        player = new MediaPlayer();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer mp) {
                synchronized (PlayerService.this) {
                    if (gen != generation) return;
                    prepared = true;
                    buffering = false;
                    applySpeed();
                    Track track = current();
                    if (track != null) {
                        if (track.durationMs <= 0 && mp.getDuration() > 0) {
                            track.durationMs = mp.getDuration();
                        }
                        store.addHistory(track);
                    }
                    if (playing) {
                        requestFocus();
                        mp.start();
                    }
                    updateSession();
                    updateNotification();
                    notifyChanged();
                }
            }
        });
        player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer mp) {
                synchronized (PlayerService.this) {
                    if (gen == generation) next(false);
                }
            }
        });
        player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer mp, int what, int extra) {
                synchronized (PlayerService.this) {
                    if (gen != generation) return true;
                    Track track = current();
                    if (track != null && !retriedCurrent) {
                        // The cached stream URL may have expired; fetch a fresh one.
                        retriedCurrent = true;
                        Ytm.forgetStream(track.videoId);
                        int keepIndex = index;
                        index = keepIndex;
                        startCurrent();
                    } else {
                        buffering = false;
                        playing = false;
                        if (listener != null) {
                            listener.onPlayerError("Playback failed"
                                    + (track != null ? " for “" + track.title + "”" : ""));
                        }
                        notifyChanged();
                    }
                }
                return true;
            }
        });
        player.setOnBufferingUpdateListener(new MediaPlayer.OnBufferingUpdateListener() {
            @Override
            public void onBufferingUpdate(MediaPlayer mp, int percent) {
                // Position polling in the UI covers progress display.
            }
        });
        try {
            if (headers != null) player.setDataSource(this, uri, headers);
            else player.setDataSource(this, uri);
            player.prepareAsync();
        } catch (Exception e) {
            buffering = false;
            playing = false;
            if (listener != null) listener.onPlayerError("Could not open stream: " + e.getMessage());
            notifyChanged();
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        prepared = false;
    }

    public synchronized void play() {
        if (current() == null) return;
        if (player == null || !prepared) {
            playing = true;
            startCurrent();
            return;
        }
        requestFocus();
        player.start();
        playing = true;
        updateSession();
        updateNotification();
        notifyChanged();
    }

    public synchronized void pause() {
        if (player != null && prepared && player.isPlaying()) player.pause();
        playing = false;
        updateSession();
        updateNotification();
        notifyChanged();
    }

    public synchronized void toggle() {
        if (playing) pause();
        else play();
    }

    public synchronized void next(boolean user) {
        Integer next = nextIndex(user);
        if (next == null) {
            // End of the queue: autoplay radio may still refill it.
            Track track = current();
            if (track != null && store.autoplay() && repeat == REPEAT_OFF) {
                buffering = true;
                notifyChanged();
                fetchRadioAndContinue(track);
                return;
            }
            playing = false;
            if (player != null && prepared) {
                player.pause();
                player.seekTo(0);
            }
            updateSession();
            updateNotification();
            notifyChanged();
            return;
        }
        index = next;
        startCurrent();
    }

    public synchronized void previous() {
        if (player != null && prepared && player.getCurrentPosition() > 3000) {
            player.seekTo(0);
            notifyChanged();
            return;
        }
        Integer prev = previousIndex();
        if (prev == null) {
            if (player != null && prepared) player.seekTo(0);
            return;
        }
        index = prev;
        startCurrent();
    }

    public synchronized void seekTo(long positionMs) {
        if (player != null && prepared) {
            player.seekTo((int) Math.max(0, positionMs));
            updateSession();
            notifyChanged();
        }
    }

    public synchronized boolean isPlaying() {
        return playing;
    }

    public synchronized boolean isBuffering() {
        return buffering;
    }

    public synchronized long positionMs() {
        if (player != null && prepared) {
            try {
                return player.getCurrentPosition();
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    public synchronized long durationMs() {
        if (player != null && prepared) {
            try {
                int d = player.getDuration();
                if (d > 0) return d;
            } catch (Exception ignored) {
            }
        }
        Track track = current();
        return track != null ? track.durationMs : 0;
    }

    // ------------------------------------------------------------- options

    public synchronized boolean isShuffle() {
        return shuffle;
    }

    public synchronized void setShuffle(boolean value) {
        shuffle = value;
        if (value) {
            rebuildShuffleOrder();
            shuffleOrder.remove(Integer.valueOf(index));
            shuffleOrder.add(0, index);
        }
        notifyChanged();
    }

    public synchronized int repeatMode() {
        return repeat;
    }

    public synchronized int cycleRepeat() {
        repeat = (repeat + 1) % 3;
        notifyChanged();
        return repeat;
    }

    public synchronized float speed() {
        return speed;
    }

    public synchronized void setSpeed(float value) {
        speed = value;
        store.setSpeed(value);
        applySpeed();
        updateSession();
        notifyChanged();
    }

    private void applySpeed() {
        if (player != null && prepared) {
            try {
                PlaybackParams params = new PlaybackParams();
                params.setSpeed(speed);
                params.setPitch(1.0f);
                player.setPlaybackParams(params);
            } catch (Exception ignored) {
            }
        }
    }

    public synchronized void setSleepTimerMinutes(int minutes) {
        main.removeCallbacks(sleepRunnable);
        if (minutes <= 0) {
            sleepAtMs = 0;
        } else {
            sleepAtMs = System.currentTimeMillis() + minutes * 60_000L;
            main.postDelayed(sleepRunnable, minutes * 60_000L);
        }
        notifyChanged();
    }

    public synchronized long sleepRemainingMs() {
        return sleepAtMs == 0 ? 0 : Math.max(0, sleepAtMs - System.currentTimeMillis());
    }

    private final Runnable sleepRunnable = new Runnable() {
        @Override
        public void run() {
            synchronized (PlayerService.this) {
                sleepAtMs = 0;
                pause();
            }
        }
    };

    // --------------------------------------------------------------- radio

    private void maybeAutoplayRadio(final Track track) {
        if (!store.autoplay() || repeat != REPEAT_OFF) return;
        synchronized (this) {
            if (queue.size() - orderPosition() > 2) return;
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Track> radio = Ytm.radio(track.videoId);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (PlayerService.this) {
                                boolean added = false;
                                for (Track t : radio) {
                                    if (!queue.contains(t)) {
                                        queue.add(t);
                                        added = true;
                                    }
                                }
                                if (added) {
                                    rebuildShuffleOrderKeepingCurrent();
                                    notifyChanged();
                                }
                            }
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void fetchRadioAndContinue(final Track track) {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                List<Track> radio;
                try {
                    radio = Ytm.radio(track.videoId);
                } catch (Exception e) {
                    radio = new ArrayList<>();
                }
                final List<Track> result = radio;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        synchronized (PlayerService.this) {
                            int before = queue.size();
                            for (Track t : result) {
                                if (!queue.contains(t)) queue.add(t);
                            }
                            if (queue.size() > before) {
                                rebuildShuffleOrderKeepingCurrent();
                                index = before;
                                startCurrent();
                            } else {
                                buffering = false;
                                playing = false;
                                notifyChanged();
                            }
                        }
                    }
                });
            }
        });
    }

    private void rebuildShuffleOrderKeepingCurrent() {
        if (!shuffle) return;
        List<Integer> played = new ArrayList<>();
        int pos = orderPosition();
        for (int i = 0; i <= pos && i < shuffleOrder.size(); i++) {
            played.add(shuffleOrder.get(i));
        }
        List<Integer> rest = new ArrayList<>();
        for (int i = 0; i < queue.size(); i++) {
            if (!played.contains(i)) rest.add(i);
        }
        Collections.shuffle(rest);
        shuffleOrder.clear();
        shuffleOrder.addAll(played);
        shuffleOrder.addAll(rest);
    }

    // ------------------------------------------------- session & notification

    private void requestFocus() {
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(focusListener, main)
                        .build();
            }
            audioManager.requestAudioFocus(focusRequest);
        }
    }

    private void loadArt(final Track track) {
        ImageLoader.get().load(track.bigThumbUrl(), new ImageLoader.Callback() {
            @Override
            public void onBitmap(Bitmap bitmap) {
                synchronized (PlayerService.this) {
                    Track now = current();
                    if (now != null && track.videoId != null
                            && track.videoId.equals(now.videoId)) {
                        currentArt = bitmap;
                        updateSession();
                        updateNotification();
                    }
                }
            }
        });
    }

    private void updateSession() {
        Track track = current();
        if (track == null || session == null) return;
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, track.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs());
        if (currentArt != null) {
            metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, currentArt);
        }
        session.setMetadata(metadata.build());

        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO;
        int state = buffering ? PlaybackState.STATE_BUFFERING
                : playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, positionMs(), playing ? speed : 0f)
                .build());
    }

    private PendingIntent serviceIntent(String action, int requestCode) {
        Intent intent = new Intent(this, PlayerService.class).setAction(action);
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void updateNotification() {
        Track track = current();
        if (track == null) return;
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Bitmap largeIcon = currentArt;
        if (largeIcon == null) {
            largeIcon = BitmapFactory.decodeResource(getResources(), R.mipmap.ic_launcher);
        }
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(track.title)
                .setContentText(track.artist)
                .setSubText(track.album)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setLargeIcon(largeIcon)
                .setContentIntent(contentIntent)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(playing)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "Previous",
                        serviceIntent(ACTION_PREV, 1)).build())
                .addAction(new Notification.Action.Builder(
                        playing ? android.R.drawable.ic_media_pause
                                : android.R.drawable.ic_media_play,
                        playing ? "Pause" : "Play",
                        serviceIntent(ACTION_TOGGLE, 2)).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "Next",
                        serviceIntent(ACTION_NEXT, 3)).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, "Close",
                        serviceIntent(ACTION_CLOSE, 4)).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        Notification notification = builder.build();
        boolean foreground = false;
        if (playing || buffering) {
            try {
                startForeground(NOTIFICATION_ID, notification);
                foreground = true;
            } catch (Exception ignored) {
                // Background foreground-service start refused; the plain
                // notification below still carries the controls.
            }
        }
        if (!foreground) {
            stopForeground(false);
            NotificationManager nm =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(NOTIFICATION_ID, notification);
        }
        updateSession();
    }

    private void notifyChanged() {
        if (listener != null) listener.onPlayerStateChanged();
    }
}
