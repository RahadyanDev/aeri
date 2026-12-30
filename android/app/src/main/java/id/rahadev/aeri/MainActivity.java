package id.rahadev.aeri;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Aeri for Android: a native remake of the desktop YouTube Music client.
 * Home / Explore shelves, search, album & playlist pages, a local library
 * (liked, history, downloads), synced lyrics, queue, themes and background
 * playback through {@link PlayerService}. No account needed.
 */
public class MainActivity extends Activity implements PlayerService.Listener {
    private static final int BG = 0xFF0F0F12;
    private static final int SURFACE = 0xFF1C1C22;
    private static final int SURFACE2 = 0xFF26262E;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int MUTED = 0xFFA7A7B3;

    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private int accent;

    private PlayerService player;
    private boolean bound = false;

    private FrameLayout content;
    private LinearLayout homeContainer;
    private LinearLayout searchResults;
    private LinearLayout libraryContainer;
    private LinearLayout pageContainer;
    private ScrollView homeScroll;
    private LinearLayout searchScreen;
    private ScrollView libraryScroll;
    private ScrollView pageScroll;
    private TextView homeStatus;
    private TextView searchStatus;
    private EditText searchBox;
    private String searchFilter = Ytm.FILTER_SONGS;
    private final List<TextView> chipViews = new ArrayList<>();
    private String currentScreen = "home";
    private String screenBeforePage = "home";

    private LinearLayout miniPlayer;
    private ImageView miniCover;
    private TextView miniTitle;
    private TextView miniArtist;
    private TextView miniPlay;
    private ProgressBar miniProgress;

    private FrameLayout nowPlaying;
    private ImageView npBackdrop;
    private ImageView npCover;
    private ScrollView npLyricsScroll;
    private LinearLayout npLyricsContainer;
    private ScrollView npQueueScroll;
    private LinearLayout npQueueContainer;
    private TextView npTitle;
    private TextView npArtist;
    private TextView npLike;
    private TextView npPlay;
    private TextView npShuffle;
    private TextView npRepeat;
    private SeekBar npSeek;
    private TextView npPosition;
    private TextView npDuration;
    private boolean seekDragging = false;
    private String npPanel = "cover"; // cover | lyrics | queue
    private List<Ytm.LyricLine> lyricLines = new ArrayList<>();
    private String lyricsForVideoId = null;
    private int highlightedLyric = -1;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            player = ((PlayerService.LocalBinder) service).getService();
            player.setListener(MainActivity.this);
            bound = true;
            refreshPlayerUi();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            player = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        accent = store.accentColor();
        String lang = Locale.getDefault().getLanguage();
        String country = Locale.getDefault().getCountry();
        Ytm.setLocale(lang.isEmpty() ? "en" : lang, country.isEmpty() ? "ID" : country);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }

        setContentView(buildRoot());
        loadHome();

        Intent serviceIntent = new Intent(this, PlayerService.class);
        startService(serviceIntent);
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE);
        handleDeepLink(getIntent());
        main.post(pollRunnable);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleDeepLink(intent);
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(pollRunnable);
        if (bound) {
            if (player != null) player.setListener(null);
            unbindService(connection);
            bound = false;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (nowPlaying.getVisibility() == View.VISIBLE) {
            nowPlaying.setVisibility(View.GONE);
        } else if ("page".equals(currentScreen)) {
            showScreen(screenBeforePage);
        } else {
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------ root layout

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        // Targeting Android 15 draws edge-to-edge; keep content clear of the bars.
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(
                    View v, android.view.WindowInsets insets) {
                int top, bottom, left, right;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars =
                            insets.getInsets(android.view.WindowInsets.Type.systemBars());
                    top = bars.top; bottom = bars.bottom; left = bars.left; right = bars.right;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                    left = insets.getSystemWindowInsetLeft();
                    right = insets.getSystemWindowInsetRight();
                }
                v.setPadding(left, top, right, bottom);
                return insets;
            }
        });

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, matchParent());

        column.addView(buildTopBar());
        content = new FrameLayout(this);
        column.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        column.addView(buildMiniPlayer());
        column.addView(buildBottomNav());

        buildHomeScreen();
        buildSearchScreen();
        buildLibraryScreen();
        buildPageScreen();
        content.addView(homeScroll, matchParent());
        content.addView(searchScreen, matchParent());
        content.addView(libraryScroll, matchParent());
        content.addView(pageScroll, matchParent());
        showScreen("home");

        nowPlaying = buildNowPlaying();
        nowPlaying.setVisibility(View.GONE);
        root.addView(nowPlaying, matchParent());
        return root;
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(14), dp(8), dp(10));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        bar.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));

        TextView title = text("Aeri", 22, TEXT, true);
        title.setPadding(dp(10), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView refresh = iconButton("⟳", 20, MUTED);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if ("home".equals(currentScreen)) loadHome();
                else if ("library".equals(currentScreen)) loadLibrary();
            }
        });
        bar.addView(refresh);

        TextView settings = iconButton("⚙", 20, MUTED);
        settings.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSettings(); }
        });
        bar.addView(settings);
        return bar;
    }

    private View buildBottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(SURFACE);
        nav.setPadding(0, dp(6), 0, dp(10));
        String[][] items = {{"⌂", "Home", "home"}, {"⌕", "Search", "search"},
                {"♥", "Library", "library"}};
        for (final String[] item : items) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            final TextView glyph = text(item[0], 20, MUTED, false);
            glyph.setGravity(Gravity.CENTER);
            final TextView label = text(item[1], 11, MUTED, false);
            label.setGravity(Gravity.CENTER);
            cell.addView(glyph);
            cell.addView(label);
            cell.setTag(new TextView[]{glyph, label});
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showScreen(item[2]); }
            });
            nav.addView(cell, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            navCells.add(cell);
        }
        return nav;
    }

    private final List<LinearLayout> navCells = new ArrayList<>();
    private static final String[] NAV_KEYS = {"home", "search", "library"};

    private void showScreen(String screen) {
        currentScreen = screen;
        homeScroll.setVisibility("home".equals(screen) ? View.VISIBLE : View.GONE);
        searchScreen.setVisibility("search".equals(screen) ? View.VISIBLE : View.GONE);
        libraryScroll.setVisibility("library".equals(screen) ? View.VISIBLE : View.GONE);
        pageScroll.setVisibility("page".equals(screen) ? View.VISIBLE : View.GONE);
        for (int i = 0; i < navCells.size(); i++) {
            TextView[] views = (TextView[]) navCells.get(i).getTag();
            int color = NAV_KEYS[i].equals(screen) ? accent : MUTED;
            views[0].setTextColor(color);
            views[1].setTextColor(color);
        }
        if ("library".equals(screen)) loadLibrary();
    }

    // --------------------------------------------------------------- home

    private void buildHomeScreen() {
        homeScroll = new ScrollView(this);
        homeContainer = vertical();
        homeContainer.setPadding(dp(16), dp(4), dp(16), dp(24));
        homeStatus = text("Loading your feed…", 15, MUTED, false);
        homeContainer.addView(homeStatus);
        homeScroll.addView(homeContainer);
    }

    private void loadHome() {
        homeStatus.setText("Loading your feed…");
        homeStatus.setVisibility(View.VISIBLE);
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    final List<Ytm.Shelf> shelves = Ytm.homeShelves();
                    main.post(new Runnable() {
                        @Override public void run() { renderShelves(homeContainer, shelves, homeStatus); }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            homeStatus.setText("Could not load the feed. Check your connection and tap ⟳.");
                        }
                    });
                }
            }
        });
    }

    private void renderShelves(LinearLayout container, List<Ytm.Shelf> shelves, TextView status) {
        container.removeAllViews();
        if (shelves.isEmpty()) {
            status.setText("Nothing here yet.");
            container.addView(status);
            return;
        }
        for (Ytm.Shelf shelf : shelves) {
            if (!shelf.title.isEmpty()) {
                TextView title = text(shelf.title, 19, TEXT, true);
                title.setPadding(0, dp(18), 0, dp(10));
                container.addView(title);
            }
            HorizontalScrollView scroller = new HorizontalScrollView(this);
            scroller.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (Track item : shelf.items) {
                row.addView(cardView(item, shelf.items));
            }
            scroller.addView(row);
            container.addView(scroller);
        }
    }

    private View cardView(final Track item, final List<Track> context) {
        LinearLayout card = vertical();
        card.setPadding(0, 0, dp(14), dp(4));
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(rounded(SURFACE2, 12));
        ImageLoader.get().loadInto(cover, Ytm.upgradeThumb(item.thumbUrl, 320));
        card.addView(cover, new LinearLayout.LayoutParams(dp(148), dp(148)));

        TextView title = text(item.title, 14, TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(0, dp(8), 0, 0);
        card.addView(title, new LinearLayout.LayoutParams(dp(148),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        String sub = item.isSong() ? item.artist : item.subtitle;
        TextView subtitle = text(sub == null ? "" : sub, 12, MUTED, false);
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(subtitle, new LinearLayout.LayoutParams(dp(148),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openItem(item, context); }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                showItemMenu(v, item);
                return true;
            }
        });
        return card;
    }

    // --------------------------------------------------------------- search

    private void buildSearchScreen() {
        searchScreen = vertical();
        searchScreen.setPadding(dp(16), dp(4), dp(16), 0);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchBox = new EditText(this);
        searchBox.setHint("Search songs, albums, artists…");
        searchBox.setHintTextColor(MUTED);
        searchBox.setTextColor(TEXT);
        searchBox.setSingleLine(true);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setBackground(rounded(SURFACE, 24));
        searchBox.setPadding(dp(18), dp(12), dp(18), dp(12));
        searchBox.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    runSearch();
                    return true;
                }
                return false;
            }
        });
        searchRow.addView(searchBox, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = iconButton("⌕", 24, accent);
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runSearch(); }
        });
        searchRow.addView(go);
        searchScreen.addView(searchRow);

        HorizontalScrollView chipScroller = new HorizontalScrollView(this);
        chipScroller.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(12), 0, dp(4));
        String[][] filters = {{"Songs", Ytm.FILTER_SONGS}, {"Videos", Ytm.FILTER_VIDEOS},
                {"Albums", Ytm.FILTER_ALBUMS}, {"Artists", Ytm.FILTER_ARTISTS},
                {"Playlists", Ytm.FILTER_PLAYLISTS}};
        for (final String[] filter : filters) {
            final TextView chip = text(filter[0], 14, TEXT, false);
            chip.setPadding(dp(16), dp(8), dp(16), dp(8));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, 0, dp(8), 0);
            chip.setLayoutParams(params);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    searchFilter = filter[1];
                    paintChips();
                    if (!searchBox.getText().toString().trim().isEmpty()) runSearch();
                }
            });
            chip.setTag(filter[1]);
            chipViews.add(chip);
            chips.addView(chip);
        }
        chipScroller.addView(chips);
        searchScreen.addView(chipScroller);
        paintChips();

        searchStatus = text("Search YouTube Music — no account needed.", 14, MUTED, false);
        searchStatus.setPadding(0, dp(14), 0, dp(8));
        searchScreen.addView(searchStatus);

        ScrollView resultsScroll = new ScrollView(this);
        searchResults = vertical();
        searchResults.setPadding(0, 0, 0, dp(24));
        resultsScroll.addView(searchResults);
        searchScreen.addView(resultsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void paintChips() {
        for (TextView chip : chipViews) {
            boolean selected = searchFilter.equals(chip.getTag());
            chip.setBackground(rounded(selected ? accent : SURFACE, 20));
            chip.setTextColor(selected ? Color.WHITE : TEXT);
        }
    }

    private void runSearch() {
        final String query = searchBox.getText().toString().trim();
        if (query.isEmpty()) return;
        hideKeyboard();
        searchStatus.setText("Searching for “" + query + "”…");
        searchResults.removeAllViews();
        final String filter = searchFilter;
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    final List<Track> results = Ytm.search(query, filter);
                    main.post(new Runnable() {
                        @Override public void run() {
                            searchStatus.setText(results.isEmpty()
                                    ? "No results for “" + query + "”."
                                    : results.size() + " results");
                            renderRows(searchResults, results);
                        }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            searchStatus.setText("Search failed. Check your connection.");
                        }
                    });
                }
            }
        });
    }

    // --------------------------------------------------------------- library

    private void buildLibraryScreen() {
        libraryScroll = new ScrollView(this);
        libraryContainer = vertical();
        libraryContainer.setPadding(dp(16), dp(4), dp(16), dp(24));
        libraryScroll.addView(libraryContainer);
    }

    private void loadLibrary() {
        libraryContainer.removeAllViews();
        addLibrarySection("♥  Liked songs", store.liked(),
                "Songs you heart will live here.");
        addLibrarySection("⬇  Downloads", store.downloads(),
                "Downloaded songs play offline.");
        addLibrarySection("◷  History", store.history(),
                "Songs you play will show up here.");
        if (!store.history().isEmpty()) {
            Button clear = plainButton("Clear history");
            clear.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    store.clearHistory();
                    loadLibrary();
                }
            });
            libraryContainer.addView(clear);
        }
    }

    private void addLibrarySection(String title, List<Track> tracks, String emptyText) {
        TextView header = text(title, 19, TEXT, true);
        header.setPadding(0, dp(18), 0, dp(8));
        libraryContainer.addView(header);
        if (tracks.isEmpty()) {
            TextView empty = text(emptyText, 14, MUTED, false);
            libraryContainer.addView(empty);
            return;
        }
        List<Track> shown = tracks.size() > 60 ? tracks.subList(0, 60) : tracks;
        for (Track track : shown) {
            libraryContainer.addView(rowView(track, tracks));
        }
    }

    // --------------------------------------------------------------- page

    private void buildPageScreen() {
        pageScroll = new ScrollView(this);
        pageContainer = vertical();
        pageContainer.setPadding(dp(16), dp(4), dp(16), dp(24));
        pageScroll.addView(pageContainer);
    }

    private void openItem(Track item, List<Track> context) {
        if (item.isSong()) {
            if (player == null) return;
            List<Track> songs = new ArrayList<>();
            int start = 0;
            if (context != null) {
                for (Track t : context) {
                    if (t.isSong()) {
                        if (t.equals(item)) start = songs.size();
                        songs.add(t);
                    }
                }
            }
            if (songs.isEmpty()) {
                songs.add(item);
                start = 0;
            }
            player.playQueue(songs, start, false);
        } else if (item.browseId != null) {
            openPage(item.browseId, item.browseParams, item.title);
        }
    }

    private void openPage(final String browseId, final String params, String fallbackTitle) {
        if (!"page".equals(currentScreen)) screenBeforePage = currentScreen;
        showScreen("page");
        pageScroll.scrollTo(0, 0);
        pageContainer.removeAllViews();
        pageContainer.addView(backRow(fallbackTitle == null ? "" : fallbackTitle));
        final TextView status = text("Loading…", 15, MUTED, false);
        pageContainer.addView(status);
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    final Ytm.Page page = Ytm.browse(browseId, params);
                    main.post(new Runnable() {
                        @Override public void run() { renderPage(page); }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            status.setText("Could not load this page.");
                        }
                    });
                }
            }
        });
    }

    private View backRow(String title) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = iconButton("←", 22, TEXT);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showScreen(screenBeforePage); }
        });
        row.addView(back);
        TextView label = text(title, 16, MUTED, false);
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private void renderPage(final Ytm.Page page) {
        pageContainer.removeAllViews();
        pageContainer.addView(backRow(""));

        if (!page.thumbUrl.isEmpty()) {
            ImageView cover = new ImageView(this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(rounded(SURFACE2, 16));
            ImageLoader.get().loadInto(cover, Ytm.upgradeThumb(page.thumbUrl, 544));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(200), dp(200));
            params.gravity = Gravity.CENTER_HORIZONTAL;
            params.setMargins(0, dp(8), 0, dp(16));
            pageContainer.addView(cover, params);
        }
        TextView title = text(page.title, 24, TEXT, true);
        title.setGravity(Gravity.CENTER);
        pageContainer.addView(title);
        if (!page.subtitle.isEmpty()) {
            TextView subtitle = text(page.subtitle, 14, MUTED, false);
            subtitle.setGravity(Gravity.CENTER);
            subtitle.setPadding(dp(12), dp(6), dp(12), 0);
            pageContainer.addView(subtitle);
        }

        if (!page.tracks.isEmpty()) {
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER);
            actions.setPadding(0, dp(18), 0, dp(6));
            Button playAll = accentButton("▶  Play all");
            playAll.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (player != null) player.playQueue(page.tracks, 0, false);
                }
            });
            Button shuffle = plainButton("⇄  Shuffle");
            shuffle.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (player != null) player.playQueue(page.tracks, 0, true);
                }
            });
            actions.addView(playAll);
            actions.addView(shuffle);
            pageContainer.addView(actions);
        }

        boolean singleList = page.shelves.size() == 1
                && page.shelves.get(0).title.isEmpty();
        if (singleList) {
            for (Track track : page.shelves.get(0).items) {
                pageContainer.addView(rowView(track, page.tracks));
            }
        } else {
            for (Ytm.Shelf shelf : page.shelves) {
                if (!shelf.title.isEmpty()) {
                    TextView shelfTitle = text(shelf.title, 18, TEXT, true);
                    shelfTitle.setPadding(0, dp(20), 0, dp(10));
                    pageContainer.addView(shelfTitle);
                }
                boolean songs = !shelf.items.isEmpty() && shelf.items.get(0).isSong();
                if (songs) {
                    for (Track track : shelf.items) {
                        pageContainer.addView(rowView(track, shelf.items));
                    }
                } else {
                    HorizontalScrollView scroller = new HorizontalScrollView(this);
                    scroller.setHorizontalScrollBarEnabled(false);
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    for (Track item : shelf.items) row.addView(cardView(item, shelf.items));
                    scroller.addView(row);
                    pageContainer.addView(scroller);
                }
            }
        }
    }

    // --------------------------------------------------------------- rows

    private void renderRows(LinearLayout container, List<Track> tracks) {
        container.removeAllViews();
        for (Track track : tracks) {
            container.addView(rowView(track, tracks));
        }
    }

    private View rowView(final Track track, final List<Track> context) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(rounded(SURFACE2, 8));
        ImageLoader.get().loadInto(cover, Ytm.upgradeThumb(track.thumbUrl, 160));
        row.addView(cover, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout texts = vertical();
        texts.setPadding(dp(12), 0, dp(8), 0);
        boolean isCurrent = player != null && track.equals(player.current());
        TextView title = text((isCurrent ? "♪ " : "") + track.title, 15,
                isCurrent ? accent : TEXT, false);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        TextView subtitle = text(track.displaySubtitle(), 13, MUTED, false);
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(subtitle);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!track.durationText.isEmpty()) {
            row.addView(text(track.durationText, 12, MUTED, false));
        }
        TextView menu = iconButton("⋮", 20, MUTED);
        menu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showItemMenu(v, track); }
        });
        row.addView(menu);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openItem(track, context); }
        });
        return row;
    }

    private void showItemMenu(View anchor, final Track track) {
        PopupMenu menu = new PopupMenu(this, anchor);
        if (track.isSong()) {
            menu.getMenu().add("Play");
            menu.getMenu().add("Play next");
            menu.getMenu().add("Add to queue");
            menu.getMenu().add(store.isLiked(track) ? "Unlike" : "Like");
            menu.getMenu().add(store.downloadFor(track.videoId) != null
                    ? "Downloaded ✓" : "Download");
            menu.getMenu().add("Start radio");
        } else {
            menu.getMenu().add("Open");
        }
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(android.view.MenuItem item) {
                String label = String.valueOf(item.getTitle());
                if (player == null && !"Like".equals(label) && !"Unlike".equals(label)) {
                    return true;
                }
                switch (label) {
                    case "Play": player.playTrack(track); break;
                    case "Play next": player.playNext(track); toast("Playing next"); break;
                    case "Add to queue": player.addToQueue(track); toast("Added to queue"); break;
                    case "Like":
                    case "Unlike":
                        toast(store.toggleLiked(track) ? "Liked ♥" : "Removed from liked");
                        if ("library".equals(currentScreen)) loadLibrary();
                        refreshPlayerUi();
                        break;
                    case "Download": download(track); break;
                    case "Start radio": startRadio(track); break;
                    case "Open": openItem(track, null); break;
                    default: break;
                }
                return true;
            }
        });
        menu.show();
    }

    private void startRadio(final Track track) {
        toast("Starting radio…");
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    final List<Track> radio = Ytm.radio(track.videoId);
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (player == null) return;
                            List<Track> queue = new ArrayList<>();
                            queue.add(track);
                            for (Track t : radio) if (!queue.contains(t)) queue.add(t);
                            player.playQueue(queue, 0, false);
                        }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override public void run() { toast("Radio failed"); }
                    });
                }
            }
        });
    }

    // --------------------------------------------------------------- downloads

    private void download(final Track track) {
        if (store.downloadFor(track.videoId) != null) {
            toast("Already downloaded");
            return;
        }
        toast("Downloading “" + track.title + "”…");
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    Ytm.Stream stream = Ytm.stream(track.videoId);
                    String name = sanitize((track.artist.isEmpty() ? "" : track.artist + " - ")
                            + track.title) + (stream.opus ? ".opus" : ".m4a");
                    Uri uri = saveDownload(stream.url, name,
                            stream.opus ? "audio/ogg" : "audio/mp4");
                    Track copy = Track.fromJson(track.toJson());
                    copy.localUri = uri.toString();
                    store.addDownload(copy);
                    main.post(new Runnable() {
                        @Override public void run() {
                            toast("Downloaded ✓  Music/Aeri");
                            if ("library".equals(currentScreen)) loadLibrary();
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            toast("Download failed: " + e.getMessage());
                        }
                    });
                }
            }
        });
    }

    private Uri saveDownload(String url, String name, String mime) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", Ytm.VISIONOS_UA);
        InputStream in = conn.getInputStream();

        Uri uri;
        OutputStream out;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Audio.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Audio.Media.MIME_TYPE, mime);
            values.put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Aeri");
            values.put(MediaStore.Audio.Media.IS_PENDING, 1);
            uri = getContentResolver().insert(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("Could not create file");
            out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new Exception("Could not open file");
            copy(in, out);
            values.clear();
            values.put(MediaStore.Audio.Media.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
        } else {
            java.io.File dir = getExternalFilesDir("Music");
            if (dir != null && !dir.exists()) dir.mkdirs();
            java.io.File file = new java.io.File(dir, name);
            out = new java.io.FileOutputStream(file);
            copy(in, out);
            uri = Uri.fromFile(file);
        }
        in.close();
        return uri;
    }

    private void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        out.close();
    }

    private String sanitize(String name) {
        String cleaned = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        return cleaned.isEmpty() ? "song" : cleaned;
    }

    // --------------------------------------------------------------- mini player

    private View buildMiniPlayer() {
        miniPlayer = new LinearLayout(this);
        miniPlayer.setOrientation(LinearLayout.VERTICAL);
        miniPlayer.setBackgroundColor(SURFACE);
        miniPlayer.setVisibility(View.GONE);

        miniProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        miniProgress.setMax(1000);
        miniProgress.getProgressDrawable().setColorFilter(accent,
                android.graphics.PorterDuff.Mode.SRC_IN);
        miniPlayer.addView(miniProgress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(4), dp(8));

        miniCover = new ImageView(this);
        miniCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniCover.setBackground(rounded(SURFACE2, 8));
        row.addView(miniCover, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout texts = vertical();
        texts.setPadding(dp(12), 0, dp(8), 0);
        miniTitle = text("", 15, TEXT, true);
        miniTitle.setMaxLines(1);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(miniTitle);
        miniArtist = text("", 13, MUTED, false);
        miniArtist.setMaxLines(1);
        miniArtist.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(miniArtist);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        miniPlay = iconButton("▶", 24, TEXT);
        miniPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (player != null) player.toggle(); }
        });
        row.addView(miniPlay);
        TextView next = iconButton("⏭", 20, TEXT);
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (player != null) player.next(true); }
        });
        row.addView(next);
        miniPlayer.addView(row);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openNowPlaying(); }
        });
        return miniPlayer;
    }

    // --------------------------------------------------------------- now playing

    private FrameLayout buildNowPlaying() {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);

        npBackdrop = new ImageView(this);
        npBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        npBackdrop.setAlpha(0.35f);
        frame.addView(npBackdrop, matchParent());
        View shade = new View(this);
        shade.setBackgroundColor(0x660F0F12);
        frame.addView(shade, matchParent());

        LinearLayout column = vertical();
        column.setPadding(dp(20), dp(14), dp(20), dp(20));
        frame.addView(column, matchParent());

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView close = iconButton("⌄", 26, TEXT);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { nowPlaying.setVisibility(View.GONE); }
        });
        top.addView(close);
        TextView label = text("Now playing", 14, MUTED, true);
        label.setGravity(Gravity.CENTER);
        top.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView menu = iconButton("⋮", 22, TEXT);
        menu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (player != null && player.current() != null) {
                    showItemMenu(v, player.current());
                }
            }
        });
        top.addView(menu);
        column.addView(top);

        FrameLayout stage = new FrameLayout(this);
        column.addView(stage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        npCover = new ImageView(this);
        npCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        npCover.setBackground(rounded(SURFACE2, 16));
        FrameLayout.LayoutParams coverParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        coverParams.setMargins(dp(6), dp(18), dp(6), dp(18));
        stage.addView(npCover, coverParams);

        npLyricsScroll = new ScrollView(this);
        npLyricsContainer = vertical();
        npLyricsContainer.setPadding(dp(8), dp(24), dp(8), dp(24));
        npLyricsScroll.addView(npLyricsContainer);
        npLyricsScroll.setVisibility(View.GONE);
        stage.addView(npLyricsScroll, matchParent());

        npQueueScroll = new ScrollView(this);
        npQueueContainer = vertical();
        npQueueContainer.setPadding(0, dp(12), 0, dp(12));
        npQueueScroll.addView(npQueueContainer);
        npQueueScroll.setVisibility(View.GONE);
        stage.addView(npQueueScroll, matchParent());

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleTexts = vertical();
        npTitle = text("", 21, TEXT, true);
        npTitle.setMaxLines(2);
        npTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleTexts.addView(npTitle);
        npArtist = text("", 15, MUTED, false);
        npArtist.setMaxLines(1);
        npArtist.setEllipsize(TextUtils.TruncateAt.END);
        titleTexts.addView(npArtist);
        titleRow.addView(titleTexts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        npLike = iconButton("♡", 26, MUTED);
        npLike.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (player == null || player.current() == null) return;
                boolean liked = store.toggleLiked(player.current());
                toast(liked ? "Liked ♥" : "Removed from liked");
                refreshPlayerUi();
            }
        });
        titleRow.addView(npLike);
        column.addView(titleRow);

        npSeek = new SeekBar(this);
        npSeek.setMax(1000);
        npSeek.getProgressDrawable().setColorFilter(accent,
                android.graphics.PorterDuff.Mode.SRC_IN);
        npSeek.getThumb().setColorFilter(accent, android.graphics.PorterDuff.Mode.SRC_IN);
        npSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && player != null) {
                    npPosition.setText(formatTime(player.durationMs() * progress / 1000));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { seekDragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                seekDragging = false;
                if (player != null) {
                    player.seekTo(player.durationMs() * bar.getProgress() / 1000);
                }
            }
        });
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seekParams.setMargins(0, dp(14), 0, 0);
        column.addView(npSeek, seekParams);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        npPosition = text("0:00", 12, MUTED, false);
        times.addView(npPosition, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        npDuration = text("0:00", 12, MUTED, false);
        times.addView(npDuration);
        column.addView(times);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(10), 0, dp(6));

        npShuffle = iconButton("⇄", 22, MUTED);
        npShuffle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (player != null) player.setShuffle(!player.isShuffle());
            }
        });
        controls.addView(npShuffle, weightCell());

        TextView prev = iconButton("⏮", 30, TEXT);
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (player != null) player.previous(); }
        });
        controls.addView(prev, weightCell());

        npPlay = text("▶", 30, Color.WHITE, true);
        npPlay.setGravity(Gravity.CENTER);
        npPlay.setBackground(rounded(accent, 40));
        npPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (player != null) player.toggle(); }
        });
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(dp(72), dp(72));
        playParams.setMargins(dp(8), 0, dp(8), 0);
        controls.addView(npPlay, playParams);

        TextView next = iconButton("⏭", 30, TEXT);
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (player != null) player.next(true); }
        });
        controls.addView(next, weightCell());

        npRepeat = iconButton("🔁", 20, MUTED);
        npRepeat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (player == null) return;
                int mode = player.cycleRepeat();
                toast(mode == PlayerService.REPEAT_ALL ? "Repeat all"
                        : mode == PlayerService.REPEAT_ONE ? "Repeat one" : "Repeat off");
            }
        });
        controls.addView(npRepeat, weightCell());
        column.addView(controls);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        String[][] actionItems = {{"Lyrics", "lyrics"}, {"Queue", "queue"},
                {"Download", "download"}, {"Speed", "speed"}, {"Sleep", "sleep"}};
        for (final String[] action : actionItems) {
            TextView button = text(action[0], 13, TEXT, false);
            button.setGravity(Gravity.CENTER);
            button.setPadding(dp(6), dp(10), dp(6), dp(10));
            button.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { nowPlayingAction(action[1]); }
            });
            actions.addView(button, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        column.addView(actions);
        return frame;
    }

    private LinearLayout.LayoutParams weightCell() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private void openNowPlaying() {
        if (player == null || player.current() == null) return;
        nowPlaying.setVisibility(View.VISIBLE);
        refreshPlayerUi();
    }

    private void nowPlayingAction(String action) {
        if (player == null || player.current() == null) return;
        switch (action) {
            case "lyrics":
                setNpPanel("lyrics".equals(npPanel) ? "cover" : "lyrics");
                if ("lyrics".equals(npPanel)) loadLyrics(player.current());
                break;
            case "queue":
                setNpPanel("queue".equals(npPanel) ? "cover" : "queue");
                if ("queue".equals(npPanel)) renderQueue();
                break;
            case "download":
                download(player.current());
                break;
            case "speed":
                showSpeedPicker();
                break;
            case "sleep":
                showSleepPicker();
                break;
            default:
                break;
        }
    }

    private void setNpPanel(String panel) {
        npPanel = panel;
        npCover.setVisibility("cover".equals(panel) ? View.VISIBLE : View.GONE);
        npLyricsScroll.setVisibility("lyrics".equals(panel) ? View.VISIBLE : View.GONE);
        npQueueScroll.setVisibility("queue".equals(panel) ? View.VISIBLE : View.GONE);
    }

    private void renderQueue() {
        npQueueContainer.removeAllViews();
        if (player == null) return;
        TextView header = text("Up next", 18, TEXT, true);
        header.setPadding(0, 0, 0, dp(8));
        npQueueContainer.addView(header);
        List<Track> queue = player.queue();
        for (int i = 0; i < queue.size(); i++) {
            final int position = i;
            View row = rowView(queue.get(i), queue);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (player != null) player.jumpTo(position);
                }
            });
            npQueueContainer.addView(row);
        }
    }

    private void loadLyrics(final Track track) {
        if (track.videoId != null && track.videoId.equals(lyricsForVideoId)
                && !lyricLines.isEmpty()) {
            renderLyrics();
            return;
        }
        lyricsForVideoId = track.videoId;
        lyricLines = new ArrayList<>();
        highlightedLyric = -1;
        npLyricsContainer.removeAllViews();
        npLyricsContainer.addView(text("Loading lyrics…", 16, MUTED, false));
        executor.execute(new Runnable() {
            @Override public void run() {
                final List<Ytm.LyricLine> lines = Ytm.lyrics(track);
                main.post(new Runnable() {
                    @Override public void run() {
                        if (!track.videoId.equals(lyricsForVideoId)) return;
                        lyricLines = lines;
                        renderLyrics();
                    }
                });
            }
        });
    }

    private void renderLyrics() {
        npLyricsContainer.removeAllViews();
        highlightedLyric = -1;
        if (lyricLines.isEmpty()) {
            TextView empty = text("No lyrics found for this song.", 16, MUTED, false);
            empty.setGravity(Gravity.CENTER);
            npLyricsContainer.addView(empty);
            return;
        }
        for (int i = 0; i < lyricLines.size(); i++) {
            final Ytm.LyricLine line = lyricLines.get(i);
            TextView view = text(line.text.isEmpty() ? "♪" : line.text, 20, MUTED, true);
            view.setPadding(dp(4), dp(7), dp(4), dp(7));
            view.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (player != null) player.seekTo(line.startMs);
                }
            });
            npLyricsContainer.addView(view);
        }
    }

    private void updateLyricsHighlight(long positionMs) {
        if (lyricLines.isEmpty() || !"lyrics".equals(npPanel)) return;
        int current = -1;
        for (int i = 0; i < lyricLines.size(); i++) {
            if (positionMs >= lyricLines.get(i).startMs) current = i;
            else break;
        }
        if (current == highlightedLyric) return;
        if (highlightedLyric >= 0 && highlightedLyric < npLyricsContainer.getChildCount()) {
            ((TextView) npLyricsContainer.getChildAt(highlightedLyric)).setTextColor(MUTED);
        }
        highlightedLyric = current;
        if (current >= 0 && current < npLyricsContainer.getChildCount()) {
            View line = npLyricsContainer.getChildAt(current);
            ((TextView) line).setTextColor(accent);
            final int top = line.getTop();
            npLyricsScroll.post(new Runnable() {
                @Override public void run() {
                    npLyricsScroll.smoothScrollTo(0,
                            Math.max(0, top - npLyricsScroll.getHeight() / 3));
                }
            });
        }
    }

    // --------------------------------------------------------------- settings

    private void showSettings() {
        LinearLayout layout = vertical();
        layout.setPadding(dp(24), dp(16), dp(24), dp(8));

        layout.addView(text("Theme color", 15, TEXT, true));
        LinearLayout colors = new LinearLayout(this);
        colors.setOrientation(LinearLayout.HORIZONTAL);
        colors.setPadding(0, dp(10), 0, dp(18));
        int[] palette = {0xFFFF4E45, 0xFF8B5CF6, 0xFF3B82F6, 0xFF10B981,
                0xFFEC4899, 0xFFF59E0B, 0xFF06B6D4};
        for (final int color : palette) {
            TextView dot = text(color == accent ? "✓" : "", 16, Color.WHITE, true);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(rounded(color, 20));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(38), dp(38));
            params.setMargins(0, 0, dp(10), 0);
            dot.setLayoutParams(params);
            dot.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    store.setAccentColor(color);
                    recreate();
                }
            });
            colors.addView(dot);
        }
        layout.addView(colors);

        LinearLayout autoplayRow = new LinearLayout(this);
        autoplayRow.setOrientation(LinearLayout.HORIZONTAL);
        autoplayRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView autoplayLabel = text("Autoplay radio when the queue ends", 15, TEXT, false);
        autoplayRow.addView(autoplayLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch autoplaySwitch = new Switch(this);
        autoplaySwitch.setChecked(store.autoplay());
        autoplaySwitch.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(android.widget.CompoundButton button,
                                                 boolean checked) {
                        store.setAutoplay(checked);
                    }
                });
        autoplayRow.addView(autoplaySwitch);
        layout.addView(autoplayRow);

        TextView about = text("\nAeri for Android — a native remake of the desktop app "
                + "by grapedjuice, forked at RahadyanDev/aeri. GPL-3.0. "
                + "Streams and lyrics come from YouTube Music; no account needed.",
                13, MUTED, false);
        layout.addView(about);

        new AlertDialog.Builder(this)
                .setTitle("Settings")
                .setView(layout)
                .setPositiveButton("Done", null)
                .show();
    }

    private void showSpeedPicker() {
        final float[] speeds = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f};
        String[] labels = new String[speeds.length];
        int checked = 2;
        for (int i = 0; i < speeds.length; i++) {
            labels[i] = speeds[i] + "×";
            if (player != null && Math.abs(player.speed() - speeds[i]) < 0.01f) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Playback speed")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (player != null) player.setSpeed(speeds[which]);
                        dialog.dismiss();
                    }
                })
                .show();
    }

    private void showSleepPicker() {
        final int[] minutes = {0, 5, 10, 15, 30, 45, 60};
        String[] labels = {"Off", "5 minutes", "10 minutes", "15 minutes",
                "30 minutes", "45 minutes", "1 hour"};
        new AlertDialog.Builder(this)
                .setTitle("Sleep timer")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (player == null) return;
                        player.setSleepTimerMinutes(minutes[which]);
                        toast(minutes[which] == 0 ? "Sleep timer off"
                                : "Music stops in " + labels[which]);
                    }
                })
                .show();
    }

    // --------------------------------------------------------------- deep links

    private void handleDeepLink(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        String videoId = uri.getQueryParameter("v");
        if (videoId == null && "youtu.be".equals(uri.getHost())) {
            videoId = uri.getLastPathSegment();
        }
        String list = uri.getQueryParameter("list");
        if (videoId != null && !videoId.isEmpty()) {
            final String id = videoId;
            executor.execute(new Runnable() {
                @Override public void run() {
                    try {
                        final List<Track> radio = Ytm.radio(id);
                        main.post(new Runnable() {
                            @Override public void run() {
                                if (player != null && !radio.isEmpty()) {
                                    player.playQueue(radio, 0, false);
                                    openNowPlaying();
                                }
                            }
                        });
                    } catch (Exception ignored) {
                    }
                }
            });
        } else if (list != null && !list.isEmpty()) {
            openPage("VL" + list, null, "Playlist");
        }
    }

    // --------------------------------------------------------------- player UI

    @Override
    public void onPlayerStateChanged() {
        main.post(new Runnable() {
            @Override public void run() { refreshPlayerUi(); }
        });
    }

    @Override
    public void onPlayerError(final String message) {
        main.post(new Runnable() {
            @Override public void run() { toast(message); }
        });
    }

    private String lastShownVideoId = null;

    private void refreshPlayerUi() {
        if (player == null) return;
        Track track = player.current();
        if (track == null) {
            miniPlayer.setVisibility(View.GONE);
            return;
        }
        miniPlayer.setVisibility(View.VISIBLE);
        miniTitle.setText(track.title);
        miniArtist.setText(player.isBuffering() ? "Loading…" : track.artist);
        miniPlay.setText(player.isPlaying() ? "❚❚" : "▶");

        npTitle.setText(track.title);
        npArtist.setText(track.displaySubtitle());
        npPlay.setText(player.isBuffering() ? "…" : player.isPlaying() ? "❚❚" : "▶");
        boolean liked = store.isLiked(track);
        npLike.setText(liked ? "♥" : "♡");
        npLike.setTextColor(liked ? accent : MUTED);
        npShuffle.setTextColor(player.isShuffle() ? accent : MUTED);
        npRepeat.setText(player.repeatMode() == PlayerService.REPEAT_ONE ? "🔂" : "🔁");
        npRepeat.setTextColor(player.repeatMode() == PlayerService.REPEAT_OFF ? MUTED : accent);

        if (track.videoId != null && !track.videoId.equals(lastShownVideoId)) {
            lastShownVideoId = track.videoId;
            ImageLoader.get().loadInto(miniCover, Ytm.upgradeThumb(track.thumbUrl, 160));
            ImageLoader.get().loadInto(npCover, track.bigThumbUrl());
            ImageLoader.get().load(Ytm.upgradeThumb(track.thumbUrl, 120),
                    new ImageLoader.Callback() {
                        @Override public void onBitmap(Bitmap bitmap) {
                            if (bitmap != null) {
                                // Tiny bitmap stretched = soft blurred backdrop.
                                Bitmap small = Bitmap.createScaledBitmap(bitmap, 24, 24, true);
                                npBackdrop.setImageBitmap(small);
                            }
                        }
                    });
            if ("lyrics".equals(npPanel)) loadLyrics(track);
            if ("queue".equals(npPanel)) renderQueue();
        }
    }

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (player != null && player.current() != null) {
                long position = player.positionMs();
                long duration = player.durationMs();
                if (duration > 0) {
                    int progress = (int) (position * 1000 / duration);
                    miniProgress.setProgress(progress);
                    if (!seekDragging) npSeek.setProgress(progress);
                }
                npPosition.setText(formatTime(position));
                npDuration.setText(formatTime(duration));
                updateLyricsHighlight(position);
            }
            main.postDelayed(this, 500);
        }
    };

    // --------------------------------------------------------------- helpers

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sizeSp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private TextView iconButton(String glyph, int sizeSp, int color) {
        TextView view = text(glyph, sizeSp, color, false);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(10), dp(8), dp(10), dp(8));
        return view;
    }

    private Button plainButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(TEXT);
        button.setBackground(rounded(SURFACE2, 24));
        button.setPadding(dp(22), dp(10), dp(22), dp(10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(6), dp(6), dp(6), dp(6));
        button.setLayoutParams(params);
        return button;
    }

    private Button accentButton(String label) {
        Button button = plainButton(label);
        button.setBackground(rounded(accent, 24));
        button.setTextColor(Color.WHITE);
        return button;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private String formatTime(long ms) {
        if (ms <= 0) return "0:00";
        long seconds = ms / 1000;
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        if (hours > 0) return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs);
        return String.format(Locale.US, "%d:%02d", minutes, secs);
    }

    private void hideKeyboard() {
        InputMethodManager imm =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && getCurrentFocus() != null) {
            imm.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
