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
    private int BG = 0xFF0C0A0E;
    private int SURFACE = 0xFF1C1820;
    private int SURFACE2 = 0xFF26222A;
    private int TEXT = 0xFFF2F0F5;
    private int MUTED = 0xFFB2ACBA;
    private boolean lightMode = false;
    private Themes.Preset themePreset;
    private Scrobble scrobble;
    private long trackStartedAtSec = 0;
    private String scrobbledVideoId = null;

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
        applyStoredSettings();
        scrobble = new Scrobble(store);
        String lang = Locale.getDefault().getLanguage();
        String country = Locale.getDefault().getCountry();
        Ytm.setLocale(lang.isEmpty() ? "en" : lang, country.isEmpty() ? "ID" : country);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }

        setContentView(buildRoot());
        String startPage = store.getString("startPage", "home");
        if ("search".equals(startPage) || "library".equals(startPage)) {
            showScreen(startPage);
        }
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
        if (loginOverlay != null && loginOverlay.getVisibility() == View.VISIBLE) {
            closeLogin();
        } else if (nowPlaying.getVisibility() == View.VISIBLE) {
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
        bar.setPadding(dp(18), dp(16), dp(10), dp(8));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        bar.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));

        LinearLayout titles = vertical();
        titles.setPadding(dp(12), 0, 0, 0);
        TextView title = text("Aeri", 23, TEXT, true);
        title.setLetterSpacing(0.01f);
        titles.addView(title);
        titles.addView(text("YouTube Music", 11, MUTED, false));
        bar.addView(titles, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView jam = iconButton("👥", 17, MUTED);
        jam.setBackground(pressable(SURFACE, 22));
        jam.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showJam(); }
        });
        bar.addView(jam);
        TextView commands = iconButton("⌘", 19, MUTED);
        commands.setBackground(pressable(SURFACE, 22));
        commands.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showCommandPalette(); }
        });
        bar.addView(commands);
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
        nav.setBackground(stroked(SURFACE, lightMode ? 0xFFE3DEE8 : 0xFF26222A, 0));
        nav.setPadding(dp(18), dp(8), dp(18), dp(12));
        nav.setElevation(dp(10));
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
            cell.setPadding(dp(6), dp(6), dp(6), dp(6));
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cellParams.setMargins(dp(6), 0, dp(6), 0);
            cell.setLayoutParams(cellParams);
            cell.setTag(new TextView[]{glyph, label});
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showScreen(item[2]); }
            });
            nav.addView(cell);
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
            boolean selected = NAV_KEYS[i].equals(screen);
            int color = selected ? accent : MUTED;
            views[0].setTextColor(color);
            views[1].setTextColor(color);
            views[1].setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            int pill = (accent & 0x00FFFFFF) | 0x26000000;
            navCells.get(i).setBackground(selected ? pressable(pill, 22)
                    : pressable(Color.TRANSPARENT, 22));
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
                    List<Ytm.Mood> moods = new ArrayList<>();
                    try {
                        moods = Ytm.moods();
                    } catch (Exception ignored) {
                    }
                    final List<Ytm.Mood> finalMoods = moods;
                    main.post(new Runnable() {
                        @Override public void run() {
                            renderShelves(homeContainer, shelves, homeStatus);
                            homeContainer.addView(homeExtrasView(finalMoods), 0);
                        }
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
                TextView title = text(shelf.title, 20, TEXT, true);
                title.setLetterSpacing(0.01f);
                title.setPadding(0, dp(24), 0, dp(12));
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
        card.setPadding(dp(4), dp(4), dp(16), dp(6));
        card.setBackground(pressable(Color.TRANSPARENT, 18));
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(rounded(SURFACE2, 16));
        roundImage(cover, 16);
        cover.setElevation(dp(3));
        ImageLoader.get().loadInto(cover, Ytm.upgradeThumb(item.thumbUrl, 360));
        card.addView(cover, new LinearLayout.LayoutParams(dp(156), dp(156)));

        TextView title = text(item.title, 14, TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(0, dp(8), 0, 0);
        card.addView(title, new LinearLayout.LayoutParams(dp(156),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        String sub = item.isSong() ? item.artist : item.subtitle;
        TextView subtitle = text(sub == null ? "" : sub, 12, MUTED, false);
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(subtitle, new LinearLayout.LayoutParams(dp(156),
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
        searchBox.setBackground(stroked(SURFACE, lightMode ? 0xFFE3DEE8 : 0xFF2C2733, 28));
        searchBox.setPadding(dp(20), dp(14), dp(20), dp(14));
        searchBox.setTextSize(16);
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
                {"Playlists", Ytm.FILTER_PLAYLISTS}, {"Podcasts", Ytm.FILTER_PODCASTS},
                {"Episodes", Ytm.FILTER_EPISODES}};
        for (final String[] filter : filters) {
            final TextView chip = text(filter[0], 14, TEXT, false);
            chip.setPadding(dp(18), dp(9), dp(18), dp(9));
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

        suggestionsContainer = vertical();
        searchScreen.addView(suggestionsContainer);
        searchBox.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                onSearchTextChanged(s.toString());
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        searchStatus = text("Search, or paste a YouTube / Spotify link.", 14, MUTED, false);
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
            chip.setBackground(pressable(selected ? accent : SURFACE, 22));
            chip.setTextColor(selected ? Color.WHITE : TEXT);
            chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void runSearch() {
        final String query = searchBox.getText().toString().trim();
        if (query.isEmpty()) return;
        hideKeyboard();
        if (suggestionsContainer != null) suggestionsContainer.removeAllViews();
        if (handleSearchLink(query)) return;
        store.addSearchHistory(query);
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
        loadLibraryV2();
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
            cover.setBackground(rounded(SURFACE2, 20));
            roundImage(cover, 20);
            cover.setElevation(dp(10));
            ImageLoader.get().loadInto(cover, Ytm.upgradeThumb(page.thumbUrl, 544));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(200), dp(200));
            params.gravity = Gravity.CENTER_HORIZONTAL;
            params.setMargins(0, dp(8), 0, dp(16));
            pageContainer.addView(cover, params);
        }
        TextView title = text(page.title, 26, TEXT, true);
        title.setLetterSpacing(0.01f);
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
            Button downloadAll = plainButton("⬇  Download all");
            downloadAll.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    downloadAll(page.tracks, page.title);
                }
            });
            actions.addView(downloadAll);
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
        boolean hideExplicit = store.getBool("hideExplicit", false);
        for (Track track : tracks) {
            if (hideExplicit && track.explicit) continue;
            container.addView(rowView(track, tracks));
        }
    }

    private View rowView(final Track track, final List<Track> context) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(8), dp(2), dp(8));
        row.setBackground(pressable(Color.TRANSPARENT, 16));

        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(rounded(SURFACE2, 10));
        roundImage(cover, 10);
        ImageLoader.get().loadInto(cover, Ytm.upgradeThumb(track.thumbUrl, 180));
        row.addView(cover, new LinearLayout.LayoutParams(dp(54), dp(54)));

        LinearLayout texts = vertical();
        texts.setPadding(dp(14), 0, dp(8), 0);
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
            menu.getMenu().add("Add to local playlist");
            if (Ytm.isSignedIn()) {
                menu.getMenu().add("Add to account playlist");
                menu.getMenu().add("Dislike");
                if (track.channelId != null) menu.getMenu().add("Follow artist");
            }
            if (jamClient != null && !jamHosting) {
                menu.getMenu().add("Send to jam");
            }
        } else {
            menu.getMenu().add("Open");
            if (Ytm.isSignedIn() && track.browseId != null) {
                menu.getMenu().add("Save to library");
                menu.getMenu().add("Remove from library");
            }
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
                    case "Add to local playlist": promptAddToLocalPlaylist(track); break;
                    case "Add to account playlist": promptAddToAccountPlaylist(track); break;
                    case "Dislike":
                        executor.execute(new Runnable() {
                            @Override public void run() {
                                try { Ytm.setDislike(track.videoId); } catch (Exception ignored) { }
                            }
                        });
                        toast("Disliked");
                        break;
                    case "Follow artist":
                        executor.execute(new Runnable() {
                            @Override public void run() {
                                try { Ytm.setSubscribed(track.channelId, true); } catch (Exception ignored) { }
                            }
                        });
                        toast("Following artist");
                        break;
                    case "Send to jam": jamRequestAdd(track, false); break;
                    case "Save to library":
                    case "Remove from library": {
                        final boolean save = "Save to library".equals(label);
                        executor.execute(new Runnable() {
                            @Override public void run() {
                                try {
                                    Ytm.setSavedCollection(track.browseId, save);
                                    main.post(new Runnable() {
                                        @Override public void run() {
                                            toast(save ? "Saved to library" : "Removed from library");
                                        }
                                    });
                                } catch (Exception ignored) { }
                            }
                        });
                        break;
                    }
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
        return saveDownload(url, name, mime, null);
    }

    private Uri saveDownload(String url, String name, String mime, String folder)
            throws Exception {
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
            values.put(MediaStore.Audio.Media.RELATIVE_PATH,
                    folder == null ? "Music/Aeri" : "Music/Aeri/" + sanitize(folder));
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
        miniPlayer.setBackground(pressable(SURFACE, 20));
        miniPlayer.setElevation(dp(12));
        miniPlayer.setClipToOutline(true);
        LinearLayout.LayoutParams miniParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        miniParams.setMargins(dp(12), dp(6), dp(12), dp(8));
        miniPlayer.setLayoutParams(miniParams);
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
        row.setPadding(dp(10), dp(10), dp(6), dp(10));

        miniCover = new ImageView(this);
        miniCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniCover.setBackground(rounded(SURFACE2, 12));
        roundImage(miniCover, 12);
        row.addView(miniCover, new LinearLayout.LayoutParams(dp(50), dp(50)));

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

        miniPlay = iconButton("▶", 20, Color.WHITE);
        miniPlay.setBackground(pressable(accent, 24));
        miniPlay.setMinWidth(dp(48));
        miniPlay.setMinHeight(dp(48));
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
        npBackdrop.setAlpha(0.5f);
        frame.addView(npBackdrop, matchParent());
        View shade = new View(this);
        GradientDrawable gradient = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x330F0F12, 0xB30F0F12, BG});
        shade.setBackground(gradient);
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
        npCover.setBackground(rounded(SURFACE2, 22));
        roundImage(npCover, 22);
        npCover.setElevation(dp(16));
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

        npCommentsScroll = new ScrollView(this);
        npCommentsContainer = vertical();
        npCommentsContainer.setPadding(0, dp(12), 0, dp(12));
        npCommentsScroll.addView(npCommentsContainer);
        npCommentsScroll.setVisibility(View.GONE);
        stage.addView(npCommentsScroll, matchParent());

        npRelatedScroll = new ScrollView(this);
        npRelatedContainer = vertical();
        npRelatedContainer.setPadding(0, dp(12), 0, dp(12));
        npRelatedScroll.addView(npRelatedContainer);
        npRelatedScroll.setVisibility(View.GONE);
        stage.addView(npRelatedScroll, matchParent());

        npVideoView = new android.view.SurfaceView(this);
        npVideoView.setVisibility(View.GONE);
        npVideoView.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(android.view.SurfaceHolder holder) {
                if (player != null) player.setVideoSurface(holder.getSurface());
            }
            @Override
            public void surfaceChanged(android.view.SurfaceHolder holder, int format,
                                       int width, int height) { }
            @Override
            public void surfaceDestroyed(android.view.SurfaceHolder holder) {
                if (player != null) player.setVideoSurface(null);
            }
        });
        FrameLayout.LayoutParams videoParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        videoParams.setMargins(dp(6), dp(18), dp(6), dp(18));
        stage.addView(npVideoView, videoParams);

        npVisualizer = new VisualizerView(this);
        npVisualizer.setVisibility(View.GONE);
        FrameLayout.LayoutParams vizParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(120));
        vizParams.gravity = Gravity.BOTTOM;
        vizParams.setMargins(dp(12), 0, dp(12), dp(24));
        stage.addView(npVisualizer, vizParams);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleTexts = vertical();
        npTitle = text("", 23, TEXT, true);
        npTitle.setLetterSpacing(0.01f);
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
                final Track track = player.current();
                final boolean liked = store.toggleLiked(track);
                toast(liked ? "Liked ♥" : "Removed from liked");
                if (Ytm.isSignedIn() && track.isSong()) {
                    executor.execute(new Runnable() {
                        @Override public void run() {
                            try { Ytm.setLike(track.videoId, liked); } catch (Exception ignored) { }
                        }
                    });
                }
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
        npShuffle.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (player == null) return true;
                boolean on = !player.isSmartShuffle();
                player.setSmartShuffle(on);
                toast(on ? "Smart shuffle on" : "Smart shuffle off");
                return true;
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
        npPlay.setBackground(pressable(accent, 40));
        npPlay.setElevation(dp(10));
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
                {"Comments", "comments"}, {"Related", "related"}, {"Video", "video"},
                {"Visualizer", "visualizer"}, {"EQ", "eq"}, {"A-B", "ab"},
                {"Download", "download"}, {"Speed", "speed"}, {"Sleep", "sleep"}};
        for (final String[] action : actionItems) {
            TextView button = text(action[0], 13, TEXT, false);
            button.setGravity(Gravity.CENTER);
            button.setPadding(dp(16), dp(9), dp(16), dp(9));
            button.setBackground(pressable(SURFACE, 20));
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipParams.setMargins(dp(4), dp(8), dp(4), dp(4));
            button.setLayoutParams(chipParams);
            button.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { nowPlayingAction(action[1]); }
            });
            button.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    if ("lyrics".equals(action[1])) {
                        showLyricsOptions();
                        return true;
                    }
                    return false;
                }
            });
            actions.addView(button);
        }
        HorizontalScrollView actionScroller = new HorizontalScrollView(this);
        actionScroller.setHorizontalScrollBarEnabled(false);
        actionScroller.addView(actions);
        column.addView(actionScroller);
        return frame;
    }

    private LinearLayout.LayoutParams weightCell() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private void openNowPlaying() {
        if (player == null || player.current() == null) return;
        nowPlaying.setVisibility(View.VISIBLE);
        slideUp(nowPlaying);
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
            case "comments":
                setNpPanel("comments".equals(npPanel) ? "cover" : "comments");
                if ("comments".equals(npPanel)) loadComments(player.current());
                break;
            case "related":
                setNpPanel("related".equals(npPanel) ? "cover" : "related");
                if ("related".equals(npPanel)) loadRelated(player.current());
                break;
            case "video": {
                boolean on = !player.isVideoMode();
                npVideoView.setVisibility(on ? View.VISIBLE : View.GONE);
                if (on) setNpPanel("cover");
                player.setVideoMode(on);
                toast(on ? "Switching to video…" : "Back to audio");
                break;
            }
            case "visualizer":
                toggleVisualizer();
                break;
            case "eq":
                showEqualizer();
                break;
            case "ab": {
                long[] ab = player.abRepeat();
                if (ab[1] > ab[0]) {
                    player.setAbRepeat(0, 0);
                    toast("A-B repeat off");
                } else if (ab[0] == 0) {
                    player.setAbRepeat(player.positionMs(), 0);
                    toast("A set — tap A-B again for B");
                } else {
                    player.setAbRepeat(ab[0], player.positionMs());
                    toast("A-B repeat on");
                }
                break;
            }
            default:
                break;
        }
    }

    private void setNpPanel(String panel) {
        npPanel = panel;
        npCover.setVisibility("cover".equals(panel) ? View.VISIBLE : View.GONE);
        npLyricsScroll.setVisibility("lyrics".equals(panel) ? View.VISIBLE : View.GONE);
        npQueueScroll.setVisibility("queue".equals(panel) ? View.VISIBLE : View.GONE);
        if (npCommentsScroll != null) {
            npCommentsScroll.setVisibility("comments".equals(panel) ? View.VISIBLE : View.GONE);
        }
        if (npRelatedScroll != null) {
            npRelatedScroll.setVisibility("related".equals(panel) ? View.VISIBLE : View.GONE);
        }
    }

    private void renderQueue() {
        renderQueue("");
    }

    private void renderQueue(final String filter) {
        npQueueContainer.removeAllViews();
        if (player == null) return;
        TextView header = text("Up next", 18, TEXT, true);
        header.setPadding(0, 0, 0, dp(8));
        npQueueContainer.addView(header);
        final EditText find = new EditText(this);
        find.setHint("Find in queue…");
        find.setHintTextColor(MUTED);
        find.setTextColor(TEXT);
        find.setSingleLine(true);
        find.setText(filter);
        find.setBackground(rounded(SURFACE, 20));
        find.setPadding(dp(16), dp(9), dp(16), dp(9));
        find.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                String value = s.toString();
                if (!value.equals(filter)) {
                    renderQueue(value);
                    View newFind = npQueueContainer.getChildAt(1);
                    newFind.requestFocus();
                    if (newFind instanceof EditText) {
                        ((EditText) newFind).setSelection(value.length());
                    }
                }
            }
        });
        npQueueContainer.addView(find);
        Button clear = plainButton("Clear queue (keep current)");
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                player.clearQueue();
                renderQueue();
            }
        });
        npQueueContainer.addView(clear);
        List<Track> queue = player.queue();
        String needle = filter.toLowerCase(Locale.US);
        for (int i = 0; i < queue.size(); i++) {
            final int position = i;
            Track track = queue.get(i);
            if (!needle.isEmpty()
                    && !track.title.toLowerCase(Locale.US).contains(needle)
                    && !track.artist.toLowerCase(Locale.US).contains(needle)) {
                continue;
            }
            View row = rowView(track, queue);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (player != null) player.jumpTo(position);
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    showQueueMenu(v, position);
                    return true;
                }
            });
            npQueueContainer.addView(row);
        }
    }

    private void showQueueMenu(View anchor, final int position) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add("Play now");
        menu.getMenu().add("Move up");
        menu.getMenu().add("Move down");
        menu.getMenu().add("Remove from queue");
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(android.view.MenuItem item) {
                String label = String.valueOf(item.getTitle());
                if (player == null) return true;
                switch (label) {
                    case "Play now": player.jumpTo(position); break;
                    case "Move up": player.moveInQueue(position, position - 1); break;
                    case "Move down": player.moveInQueue(position, position + 1); break;
                    case "Remove from queue": player.removeFromQueue(position); break;
                    default: break;
                }
                renderQueue();
                return true;
            }
        });
        menu.show();
    }

    private void promptAddToLocalPlaylist(final Track track) {
        List<Store.LocalPlaylist> playlists = store.localPlaylists();
        String[] names = new String[playlists.size() + 1];
        names[0] = "+ New playlist";
        for (int i = 0; i < playlists.size(); i++) names[i + 1] = playlists.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Add to local playlist")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            promptCreateLocalPlaylist(track);
                        } else {
                            Store.LocalPlaylist playlist = playlists.get(which - 1);
                            playlist.tracks.add(track);
                            store.updateLocalPlaylist(playlist);
                            toast("Added to " + playlist.name);
                        }
                    }
                })
                .show();
    }

    private void promptAddToAccountPlaylist(final Track track) {
        toast("Loading your playlists…");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Track> playlists = Ytm.accountPlaylists();
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            String[] names = new String[playlists.size() + 1];
                            names[0] = "+ New playlist";
                            for (int i = 0; i < playlists.size(); i++) {
                                names[i + 1] = playlists.get(i).title;
                            }
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Add to playlist")
                                    .setItems(names, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            executor.execute(new Runnable() {
                                                @Override
                                                public void run() {
                                                    try {
                                                        if (which == 0) {
                                                            List<String> ids = new ArrayList<>();
                                                            ids.add(track.videoId);
                                                            Ytm.createPlaylist(
                                                                    "My playlist", ids);
                                                        } else {
                                                            Track playlist = playlists.get(which - 1);
                                                            List<String> ids = new ArrayList<>();
                                                            ids.add(track.videoId);
                                                            Ytm.addToPlaylist(
                                                                    playlist.browseId, ids);
                                                        }
                                                        main.post(new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                toast("Added to playlist ✓");
                                                            }
                                                        });
                                                    } catch (final Exception e) {
                                                        main.post(new Runnable() {
                                                            @Override
                                                            public void run() {
                                                                toast("Failed: " + e.getMessage());
                                                            }
                                                        });
                                                    }
                                                }
                                            });
                                        }
                                    })
                                    .show();
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() { toast("Playlists failed: " + e.getMessage()); }
                    });
                }
            }
        });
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
        TextView options = text("Lyrics options (translate, romanize, offset) ›",
                13, accent, false);
        options.setPadding(dp(4), 0, dp(4), dp(10));
        options.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showLyricsOptions(); }
        });
        npLyricsContainer.addView(options);
        for (int i = 0; i < lyricLines.size(); i++) {
            final Ytm.LyricLine line = lyricLines.get(i);
            LinearLayout lineView = vertical();
            TextView view = text(line.text.isEmpty() ? "♪" : line.text, 20, MUTED, true);
            view.setTag("lyric");
            lineView.addView(view);
            if (!line.romanization.isEmpty()) {
                lineView.addView(text(line.romanization, 14, MUTED, false));
            }
            if (!line.translation.isEmpty()
                    && !line.translation.equals(line.text)) {
                lineView.addView(text(line.translation, 14, MUTED, false));
            }
            lineView.setPadding(dp(4), dp(7), dp(4), dp(7));
            lineView.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (player != null) player.seekTo(line.startMs);
                }
            });
            npLyricsContainer.addView(lineView);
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
        positionMs += store.getInt("lyricsOffsetMs", 0);
        current = -1;
        for (int i = 0; i < lyricLines.size(); i++) {
            if (positionMs >= lyricLines.get(i).startMs) current = i;
            else break;
        }
        if (highlightedLyric >= 0
                && highlightedLyric + 1 < npLyricsContainer.getChildCount()) {
            View old = npLyricsContainer.getChildAt(highlightedLyric + 1);
            if (old instanceof LinearLayout
                    && ((LinearLayout) old).getChildCount() > 0) {
                ((TextView) ((LinearLayout) old).getChildAt(0)).setTextColor(MUTED);
            }
        }
        highlightedLyric = current;
        if (current >= 0 && current + 1 < npLyricsContainer.getChildCount()) {
            View line = npLyricsContainer.getChildAt(current + 1);
            if (line instanceof LinearLayout
                    && ((LinearLayout) line).getChildCount() > 0) {
                ((TextView) ((LinearLayout) line).getChildAt(0)).setTextColor(accent);
            }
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
        showSettingsV2();
    }

    private void showSettingsOld() {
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
    public void onTrackStarted(final Track track) {
        trackStartedAtSec = System.currentTimeMillis() / 1000;
        scrobbledVideoId = null;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                if (scrobble != null) scrobble.nowPlaying(track);
            }
        });
        if (jamClient != null && jamHosting) jamSendState();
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
                // Scrobble once past half the song (or 4 minutes).
                Track current = player.current();
                if (current != null && current.isSong() && duration > 30000
                        && position > Math.min(duration / 2, 240000)
                        && !current.videoId.equals(scrobbledVideoId)) {
                    scrobbledVideoId = current.videoId;
                    final Track toScrobble = current;
                    final long startedAt = trackStartedAtSec;
                    executor.execute(new Runnable() {
                        @Override
                        public void run() {
                            if (scrobble != null) scrobble.scrobble(toScrobble, startedAt);
                        }
                    });
                }
                if (jamClient != null && jamHosting && player.isPlaying()) {
                    long now = System.currentTimeMillis();
                    if (now - jamLastTickMs > 15000) {
                        jamLastTickMs = now;
                        if (current != null) {
                            jamClient.sendTick(current.videoId, position, true);
                        }
                    }
                }
            }
            main.postDelayed(this, 500);
        }
    };

    // ------------------------------------------------- v2: theme & settings

    private void applyStoredSettings() {
        String presetJson = store.getString("themePresetJson", "");
        if (!presetJson.isEmpty()) {
            try {
                themePreset = Themes.presetFromJson(new org.json.JSONObject(presetJson));
            } catch (Exception e) {
                themePreset = Themes.byId(store.getString("themePreset", "aeri"));
            }
        } else {
            themePreset = Themes.byId(store.getString("themePreset", "aeri"));
        }
        String mode = store.getString("themeMode", "dark");
        if ("system".equals(mode)) {
            int night = getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            lightMode = night != android.content.res.Configuration.UI_MODE_NIGHT_YES;
        } else {
            lightMode = "light".equals(mode);
        }
        if (lightMode) {
            BG = themePreset.bgLight;
            SURFACE = themePreset.surfaceLight;
            SURFACE2 = blend(SURFACE, BG, 0.5f);
            TEXT = 0xFF16141A;
            MUTED = 0xFF56525E;
        } else {
            BG = themePreset.bgDark;
            SURFACE = themePreset.surfaceDark;
            SURFACE2 = blend(SURFACE, 0xFFFFFFFF, 0.06f);
            TEXT = 0xFFF2F0F5;
            MUTED = themePreset.textDimDark;
        }
        accent = themePreset.accent != 0 ? themePreset.accent : store.accentColor();
        // Session + API settings
        Ytm.setSession(store.sessionCookie());
        String oauthAccess = store.oauthAccessToken();
        if (oauthAccess != null) {
            Ytm.setBearerToken(oauthAccess);
            if (System.currentTimeMillis() > store.oauthExpiresAtMs() - 60000) {
                final String refresh = store.oauthRefreshToken();
                if (refresh != null) {
                    executor.execute(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Ytm.OAuthTokens tokens = Ytm.oauthRefresh(refresh);
                                Ytm.setBearerToken(tokens.accessToken);
                                store.saveOAuth(refresh, tokens.accessToken,
                                        tokens.expiresAtMs, store.accountName(),
                                        store.accountPhoto());
                                main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        loadHome();
                                        if ("library".equals(currentScreen)) {
                                            loadLibrary();
                                        }
                                    }
                                });
                            } catch (Exception ignored) {
                            }
                        }
                    });
                }
            }
        }
        Ytm.setSessionListener(new Ytm.SessionListener() {
            @Override
            public void onSessionCookiesChanged(String cookie) {
                store.saveSession(cookie, store.accountName(), store.accountPhoto());
            }
        });
        Ytm.setRestrictedMode(store.getBool("restricted", false));
        String proxy = store.getString("proxy", "");
        if (proxy.contains(":")) {
            String[] parts = proxy.split(":", 2);
            try {
                Ytm.setProxy(parts[0], Integer.parseInt(parts[1].trim()));
            } catch (Exception ignored) {
            }
        } else {
            Ytm.setProxy(null, 0);
        }
        String langOverride = store.getString("songLang", "");
        String countryOverride = store.getString("songCountry", "");
        if (!langOverride.isEmpty() || !countryOverride.isEmpty()) {
            Ytm.setLocale(langOverride.isEmpty() ? Locale.getDefault().getLanguage()
                            : langOverride,
                    countryOverride.isEmpty() ? Locale.getDefault().getCountry()
                            : countryOverride);
        }
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if (lightMode) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        if (store.getBool("keepScreenOn", false)) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private int blend(int a, int b, float ratio) {
        int r = (int) (Color.red(a) * (1 - ratio) + Color.red(b) * ratio);
        int g = (int) (Color.green(a) * (1 - ratio) + Color.green(b) * ratio);
        int bl = (int) (Color.blue(a) * (1 - ratio) + Color.blue(b) * ratio);
        return Color.rgb(r, g, bl);
    }

    private void restartUi() {
        recreate();
    }

    private Switch settingSwitch(LinearLayout container, String label, String key,
                                 boolean fallback) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));
        TextView text = text(label, 15, TEXT, false);
        row.addView(text, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch toggle = new Switch(this);
        toggle.setChecked(store.getBool(key, fallback));
        toggle.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton button, boolean checked) {
                store.setBool(key, checked);
                if ("restricted".equals(key)) Ytm.setRestrictedMode(checked);
                if ("keepScreenOn".equals(key)) {
                    if (checked) {
                        getWindow().addFlags(
                                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    } else {
                        getWindow().clearFlags(
                                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    }
                }
            }
        });
        row.addView(toggle);
        container.addView(row);
        return toggle;
    }

    private void settingChoice(LinearLayout container, String label, String key,
                               String[] labels, String[] values, boolean restart) {
        Button button = plainButton(label + ": " + currentChoiceLabel(key, labels, values));
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(label)
                        .setItems(labels, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                store.setString(key, values[which]);
                                if (restart) restartUi();
                                else button.setText(label + ": " + labels[which]);
                            }
                        })
                        .show();
            }
        });
        container.addView(button);
    }

    private String currentChoiceLabel(String key, String[] labels, String[] values) {
        String current = store.getString(key, values[0]);
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) return labels[i];
        }
        return labels[0];
    }

    private EditText settingField(LinearLayout container, String label, String key,
                                  String hint) {
        TextView text = text(label, 14, MUTED, false);
        text.setPadding(0, dp(10), 0, dp(4));
        container.addView(text);
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setHintTextColor(MUTED);
        field.setTextColor(TEXT);
        field.setSingleLine(true);
        field.setText(store.getString(key, ""));
        field.setBackground(rounded(SURFACE2, 12));
        field.setPadding(dp(14), dp(10), dp(14), dp(10));
        field.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (!hasFocus) store.setString(key, field.getText().toString().trim());
            }
        });
        container.addView(field);
        return field;
    }

    private TextView sectionHeader(String title) {
        TextView header = text(title.toUpperCase(Locale.US), 12, accent, true);
        header.setLetterSpacing(0.12f);
        header.setPadding(0, dp(24), 0, dp(8));
        return header;
    }

    // ------------------------------------------------- v2: sign in

    private FrameLayout loginOverlay;
    private android.webkit.WebView loginWebView;
    private ProgressBar loginProgress;
    private boolean loginCompleting = false;
    private AlertDialog activeDialog;

    private void showLogin() {
        if (loginOverlay == null) {
            loginOverlay = new FrameLayout(this);
            loginOverlay.setBackgroundColor(BG);
            LinearLayout column = vertical();
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(dp(12), dp(12), dp(16), dp(8));
            TextView close = iconButton("✕", 18, TEXT);
            close.setBackground(pressable(SURFACE, 22));
            close.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { closeLogin(); }
            });
            bar.addView(close);
            LinearLayout titles = vertical();
            titles.setPadding(dp(14), 0, 0, 0);
            titles.addView(text("Sign in", 19, TEXT, true));
            titles.addView(text("Your YouTube Music library, playlists and likes",
                    12, MUTED, false));
            bar.addView(titles, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView useCode = text("Use code", 13, Color.WHITE, true);
            useCode.setPadding(dp(14), dp(10), dp(14), dp(10));
            useCode.setBackground(pressable(accent, 20));
            useCode.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { startOAuthSignIn(); }
            });
            LinearLayout.LayoutParams codeBtnParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            codeBtnParams.setMargins(0, 0, dp(8), 0);
            bar.addView(useCode, codeBtnParams);
            TextView paste = text("Paste cookie", 13, accent, true);
            paste.setPadding(dp(14), dp(10), dp(14), dp(10));
            paste.setBackground(pressable(SURFACE, 20));
            paste.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { promptPasteCookie(); }
            });
            bar.addView(paste);
            column.addView(bar);
            loginProgress = new ProgressBar(this, null,
                    android.R.attr.progressBarStyleHorizontal);
            loginProgress.setIndeterminate(true);
            loginProgress.getIndeterminateDrawable().setColorFilter(accent,
                    android.graphics.PorterDuff.Mode.SRC_IN);
            column.addView(loginProgress, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
            loginWebView = new android.webkit.WebView(this);
            android.webkit.WebSettings settings = loginWebView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            // Google blocks sign-in from embedded WebViews ("browser or app
            // may not be secure"). A Firefox UA is the workaround other
            // YouTube Music clients use; desktop Chrome UA gets blocked.
            settings.setUserAgentString(
                    "Mozilla/5.0 (Android 14; Mobile; rv:128.0) "
                            + "Gecko/128.0 Firefox/128.0");
            settings.setUseWideViewPort(true);
            settings.setLoadWithOverviewMode(true);
            settings.setSupportZoom(true);
            settings.setBuiltInZoomControls(true);
            settings.setDisplayZoomControls(false);
            settings.setDatabaseEnabled(true);
            android.webkit.CookieManager.getInstance().setAcceptCookie(true);
            android.webkit.CookieManager.getInstance()
                    .setAcceptThirdPartyCookies(loginWebView, true);
            loginWebView.setWebViewClient(new android.webkit.WebViewClient() {
                @Override
                public void onPageStarted(android.webkit.WebView view, String url,
                                          android.graphics.Bitmap favicon) {
                    if (loginProgress != null) loginProgress.setVisibility(View.VISIBLE);
                }

                @Override
                public void onPageFinished(android.webkit.WebView view, String url) {
                    if (loginProgress != null) loginProgress.setVisibility(View.GONE);
                    checkLoginCookies(url);
                }
            });
            LinearLayout.LayoutParams webParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            webParams.setMargins(dp(12), dp(6), dp(12), dp(16));
            column.addView(loginWebView, webParams);
            loginOverlay.addView(column, matchParent());
            loginOverlay.setClickable(true);
            loginOverlay.setFocusable(true);
            loginOverlay.setElevation(dp(24));
        }
        // Always (re)attach on top: dialogs (Settings, command palette) used
        // to cover the overlay, leaving it in the background until Done.
        if (activeDialog != null && activeDialog.isShowing()) activeDialog.dismiss();
        FrameLayout root = (FrameLayout) findViewById(android.R.id.content);
        if (loginOverlay.getParent() != null) {
            ((ViewGroup) loginOverlay.getParent()).removeView(loginOverlay);
        }
        root.addView(loginOverlay, matchParent());
        loginCompleting = false;
        loginOverlay.setVisibility(View.VISIBLE);
        loginOverlay.bringToFront();
        loginOverlay.requestFocus();
        slideUp(loginOverlay);
        loginWebView.loadUrl("https://accounts.google.com/ServiceLogin"
                + "?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F");
    }

    private void closeLogin() {
        if (loginOverlay == null || loginOverlay.getVisibility() != View.VISIBLE) return;
        if (loginWebView != null) loginWebView.stopLoading();
        final FrameLayout overlay = loginOverlay;
        overlay.animate().alpha(0f).translationY(dp(32)).setDuration(180)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        overlay.setVisibility(View.GONE);
                        overlay.setAlpha(1f);
                        overlay.setTranslationY(0f);
                    }
                }).start();
    }

    private void promptPasteCookie() {
        LinearLayout container = vertical();
        container.setPadding(dp(20), dp(8), dp(20), dp(8));
        container.addView(text("If Google blocks sign-in here, paste your "
                + "YouTube Music cookie instead:\n\n"
                + "1. On a computer, open music.youtube.com and sign in.\n"
                + "2. Press F12 → Network tab → reload.\n"
                + "3. Click any request → copy the whole \"cookie:\" "
                + "request header value.\n"
                + "4. Paste it below. It is stored encrypted on this phone only.",
                13, MUTED, false));
        final EditText field = new EditText(this);
        field.setHint("VISITOR_INFO1_LIVE=…; SAPISID=…; …");
        field.setHintTextColor(MUTED);
        field.setTextColor(TEXT);
        field.setMinLines(3);
        field.setBackground(stroked(SURFACE, SURFACE2, 16));
        field.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams fieldParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fieldParams.setMargins(0, dp(14), 0, 0);
        container.addView(field, fieldParams);
        new AlertDialog.Builder(this)
                .setTitle("Paste cookie")
                .setView(container)
                .setPositiveButton("Sign in", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String cookie = field.getText().toString().trim();
                        if (cookie.toLowerCase(Locale.US).startsWith("cookie:")) {
                            cookie = cookie.substring(7).trim();
                        }
                        if (!cookie.contains("SAPISID=")
                                && !cookie.contains("__Secure-1PAPISID=")) {
                            toast("That does not look like a YouTube cookie (no SAPISID)");
                            return;
                        }
                        finishSignIn(cookie);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void finishSignIn(final String merged) {
        loginCompleting = true;
        closeLogin();
        toast("Signing in…");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                Ytm.setSession(merged);
                try {
                    Ytm.Account account = Ytm.account();
                    store.saveSession(merged, account.name, account.photoUrl);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            toast("Signed in as " + account.name);
                            loadHome();
                            if ("library".equals(currentScreen)) loadLibrary();
                        }
                    });
                } catch (final Exception e) {
                    Ytm.setSession(store.sessionCookie());
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            toast("Sign-in failed: " + e.getMessage());
                        }
                    });
                }
            }
        });
    }

    private void checkLoginCookies(String url) {
        if (loginCompleting) return;
        if (url == null || !url.contains("music.youtube.com")) return;
        android.webkit.CookieManager cookies = android.webkit.CookieManager.getInstance();
        String music = cookies.getCookie("https://music.youtube.com");
        String youtube = cookies.getCookie("https://www.youtube.com");
        String merged = mergeCookies(music, youtube);
        if (merged == null || (!merged.contains("SAPISID=")
                && !merged.contains("__Secure-1PAPISID="))) {
            return;
        }
        finishSignIn(merged);
    }

    // ------------------------------------------------- OAuth TV device flow

    private volatile boolean oauthPolling = false;

    private void startOAuthSignIn() {
        toast("Getting a sign-in code…");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final Ytm.DeviceCode code = Ytm.oauthDeviceCode();
                    main.post(new Runnable() {
                        @Override
                        public void run() { showOAuthCode(code); }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            toast("Could not get a code: " + e.getMessage());
                        }
                    });
                }
            }
        });
    }

    private void showOAuthCode(final Ytm.DeviceCode code) {
        LinearLayout container = vertical();
        container.setPadding(dp(24), dp(12), dp(24), dp(8));
        container.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView step = text("1. Open " + code.verificationUrl
                + " in your browser (phone or computer)\n"
                + "2. Sign in and enter this code:", 14, MUTED, false);
        step.setGravity(Gravity.CENTER);
        container.addView(step);
        TextView userCode = text(code.userCode, 34, TEXT, true);
        userCode.setGravity(Gravity.CENTER);
        userCode.setLetterSpacing(0.08f);
        userCode.setPadding(dp(20), dp(16), dp(20), dp(16));
        userCode.setBackground(stroked(SURFACE, SURFACE2, 20));
        LinearLayout.LayoutParams codeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        codeParams.setMargins(0, dp(16), 0, dp(8));
        codeParams.gravity = Gravity.CENTER_HORIZONTAL;
        container.addView(userCode, codeParams);
        TextView waiting = text("Waiting for approval…", 13, MUTED, false);
        waiting.setGravity(Gravity.CENTER);
        container.addView(waiting);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Sign in with a code")
                .setView(container)
                .setPositiveButton("Open browser", null)
                .setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        oauthPolling = false;
                    }
                })
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                startActivity(new Intent(Intent.ACTION_VIEW,
                                        Uri.parse(code.verificationUrl)));
                            }
                        });
            }
        });
        dialog.show();
        oauthPolling = true;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                long deadline = System.currentTimeMillis()
                        + code.expiresInSec * 1000L;
                while (oauthPolling && System.currentTimeMillis() < deadline) {
                    try {
                        Thread.sleep(code.intervalSec * 1000L);
                        final Ytm.OAuthTokens tokens = Ytm.oauthPoll(code.deviceCode);
                        if (tokens == null) continue;
                        oauthPolling = false;
                        Ytm.setBearerToken(tokens.accessToken);
                        try {
                            final Ytm.Account account = Ytm.account();
                            store.saveOAuth(tokens.refreshToken, tokens.accessToken,
                                    tokens.expiresAtMs, account.name, account.photoUrl);
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    dialog.dismiss();
                                    closeLogin();
                                    toast("Signed in as " + account.name);
                                    loadHome();
                                    if ("library".equals(currentScreen)) loadLibrary();
                                }
                            });
                        } catch (final Exception e) {
                            Ytm.setBearerToken(null);
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    dialog.dismiss();
                                    toast("Approved, but account check failed: "
                                            + e.getMessage());
                                }
                            });
                        }
                        return;
                    } catch (final Exception e) {
                        oauthPolling = false;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                dialog.dismiss();
                                toast("Sign-in failed: " + e.getMessage());
                            }
                        });
                        return;
                    }
                }
                if (oauthPolling) {
                    oauthPolling = false;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            dialog.dismiss();
                            toast("Code expired, try again");
                        }
                    });
                }
            }
        });
    }

    private String mergeCookies(String a, String b) {
        java.util.Map<String, String> jar = new java.util.LinkedHashMap<>();
        for (String source : new String[]{a, b}) {
            if (source == null) continue;
            for (String part : source.split(";")) {
                String kv = part.trim();
                int eq = kv.indexOf('=');
                if (eq > 0) jar.put(kv.substring(0, eq), kv.substring(eq + 1));
            }
        }
        if (jar.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : jar.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append("=").append(e.getValue());
        }
        return sb.toString();
    }

    private void signOut() {
        store.clearSession();
        Ytm.setSession(null);
        Ytm.setBearerToken(null);
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        toast("Signed out");
        loadHome();
        if ("library".equals(currentScreen)) loadLibrary();
    }

    // ------------------------------------------------- v2: command palette

    private void showCommandPalette() {
        String[] actions = {
                "Search", "Home", "Library", "Sign in / account", "Settings",
                "Listen together (jam)", "Create local playlist", "Import Spotify playlist",
                "Add local files", "Equalizer", "Theme marketplace", "Check for updates",
                "Backup / restore", "Charts", "New releases", "Moods & genres",
        };
        EditText filter = new EditText(this);
        filter.setHint("Type a command…");
        filter.setTextColor(TEXT);
        filter.setHintTextColor(MUTED);
        filter.setPadding(dp(20), dp(14), dp(20), dp(14));
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1, actions);
        android.widget.ListView list = new android.widget.ListView(this);
        list.setAdapter(adapter);
        LinearLayout container = vertical();
        container.addView(filter);
        container.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(420)));
        AlertDialog dialog = activeDialog = new AlertDialog.Builder(this)
                .setTitle("Commands")
                .setView(container)
                .create();
        filter.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                adapter.getFilter().filter(s);
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        list.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view,
                                    int position, long id) {
                String action = adapter.getItem(position);
                dialog.dismiss();
                runCommand(action);
            }
        });
        dialog.show();
    }

    private void runCommand(String action) {
        if (action == null) return;
        switch (action) {
            case "Search": showScreen("search"); break;
            case "Home": showScreen("home"); break;
            case "Library": showScreen("library"); break;
            case "Sign in / account":
                if (Ytm.isSignedIn()) toast("Signed in as " + store.accountName());
                else showLogin();
                break;
            case "Settings": showSettings(); break;
            case "Listen together (jam)": showJam(); break;
            case "Create local playlist": promptCreateLocalPlaylist(null); break;
            case "Import Spotify playlist": promptSpotifyImport(); break;
            case "Add local files": pickLocalFiles(); break;
            case "Equalizer": showEqualizer(); break;
            case "Theme marketplace": showThemeMarketplace(); break;
            case "Check for updates": checkForUpdates(true); break;
            case "Backup / restore": showBackup(); break;
            case "Charts": openCharts(); break;
            case "New releases": openNewReleases(); break;
            case "Moods & genres": showScreen("home"); loadHome(); break;
            default: break;
        }
    }

    // ------------------------------------------------- v2: jam

    private JamClient jamClient;
    private boolean jamHosting = false;
    private String jamCode = "";
    private String jamYouId = "";
    private String jamHostId = "";
    private boolean jamControl = false;
    private boolean jamQueueAllowed = true;
    private long jamLastTickMs = 0;
    private String jamLastStateSignature = "";

    private void showJam() {
        LinearLayout container = vertical();
        container.setPadding(dp(20), dp(8), dp(20), dp(8));
        if (jamClient != null) {
            TextView info = text("Room " + jamCode + (jamHosting ? " (you host)" : "")
                    + "\nShare: https://aerimusic.app/jam/?c=" + jamCode, 15, TEXT, false);
            container.addView(info);
            if (jamHosting) {
                settingSwitch(container, "Guests can control playback", "jamControl", false);
                settingSwitch(container, "Guests can add to queue", "jamQueue", true);
                Button apply = plainButton("Apply guest permissions");
                apply.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        jamClient.sendControl(store.getBool("jamControl", false),
                                store.getBool("jamQueue", true));
                        toast("Permissions sent");
                    }
                });
                container.addView(apply);
            }
            Button leave = plainButton(jamHosting ? "End jam for everyone" : "Leave jam");
            AlertDialog[] holder = new AlertDialog[1];
            leave.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (jamHosting) jamClient.end();
                    else jamClient.close();
                    jamClient = null;
                    jamHosting = false;
                    toast("Jam ended");
                    if (holder[0] != null) holder[0].dismiss();
                }
            });
            container.addView(leave);
            holder[0] = new AlertDialog.Builder(this)
                    .setTitle("Listen together")
                    .setView(container)
                    .setNegativeButton("Close", null)
                    .show();
            return;
        }
        TextView intro = text("Play the same song at the same time as friends, "
                + "even on desktop Aeri. Everyone streams from YouTube themselves.",
                14, MUTED, false);
        container.addView(intro);
        EditText nameField = settingField(container, "Your name", "jamName", "Guest");
        EditText codeField = new EditText(this);
        codeField.setHint("Room code (to join)");
        codeField.setHintTextColor(MUTED);
        codeField.setTextColor(TEXT);
        codeField.setSingleLine(true);
        codeField.setBackground(rounded(SURFACE2, 12));
        codeField.setPadding(dp(14), dp(10), dp(14), dp(10));
        container.addView(codeField);
        AlertDialog[] holder = new AlertDialog[1];
        Button host = plainButton("Host a jam");
        host.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setString("jamName", nameField.getText().toString().trim());
                startJam(JamClient.generateCode(), true);
                if (holder[0] != null) holder[0].dismiss();
            }
        });
        container.addView(host);
        Button join = plainButton("Join with code");
        join.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setString("jamName", nameField.getText().toString().trim());
                String code = JamClient.normalizeCode(codeField.getText().toString());
                if (code.length() != 6) {
                    toast("Enter the 6-character room code");
                    return;
                }
                startJam(code, false);
                if (holder[0] != null) holder[0].dismiss();
            }
        });
        container.addView(join);
        holder[0] = new AlertDialog.Builder(this)
                .setTitle("Listen together")
                .setView(container)
                .setNegativeButton("Close", null)
                .show();
    }

    private void startJam(String code, boolean create) {
        jamCode = code;
        jamHosting = create;
        String name = store.getString("jamName", "");
        if (name.isEmpty()) name = "Guest";
        toast(create ? "Hosting jam " + code : "Joining jam " + code + "…");
        jamClient = new JamClient(new JamClient.Listener() {
            @Override
            public void onWelcome(String youId, String hostId, boolean control,
                                  boolean queue, List<String> memberNames,
                                  org.json.JSONObject state, org.json.JSONObject tick) {
                jamYouId = youId;
                jamHostId = hostId;
                jamControl = control;
                jamQueueAllowed = queue;
                jamHosting = youId.equals(hostId);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        toast("Jam " + jamCode + " · " + memberNames.size() + " here");
                        if (jamHosting) {
                            jamClient.sendControl(store.getBool("jamControl", false),
                                    store.getBool("jamQueue", true));
                            jamSendState();
                        } else if (state != null) {
                            jamApplyState(state);
                        }
                    }
                });
            }

            @Override
            public void onMembers(String hostId, List<String> memberNames) {
                jamHostId = hostId;
                boolean promoted = jamYouId.equals(hostId) && !jamHosting;
                jamHosting = jamYouId.equals(hostId);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        toast("Jam: " + memberNames.size() + " here"
                                + (promoted ? " · you are host now" : ""));
                        if (promoted) jamSendState();
                    }
                });
            }

            @Override
            public void onState(final org.json.JSONObject state) {
                if (!jamHosting) {
                    main.post(new Runnable() {
                        @Override public void run() { jamApplyState(state); }
                    });
                }
            }

            @Override
            public void onTick(final org.json.JSONObject tick) {
                if (!jamHosting) {
                    main.post(new Runnable() {
                        @Override public void run() { jamApplyTick(tick); }
                    });
                }
            }

            @Override
            public void onControl(boolean control, boolean queue) {
                jamControl = control;
                jamQueueAllowed = queue;
            }

            @Override
            public void onRequest(final String fromName, final org.json.JSONObject cmd) {
                main.post(new Runnable() {
                    @Override public void run() { jamHandleRequest(fromName, cmd); }
                });
            }

            @Override
            public void onError(final String code, final String message) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        toast("Jam: " + (message == null || message.isEmpty() ? code : message));
                        if ("not_found".equals(code) || "taken".equals(code)
                                || "full".equals(code)) {
                            jamClient = null;
                            jamHosting = false;
                        }
                    }
                });
            }

            @Override
            public void onEnded() {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        toast("Jam ended by host");
                        jamClient = null;
                        jamHosting = false;
                    }
                });
            }

            @Override
            public void onDisconnected() {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (jamClient != null) toast("Jam disconnected");
                        jamClient = null;
                        jamHosting = false;
                    }
                });
            }
        });
        jamClient.connect(code, create, name);
    }

    private void jamSendState() {
        if (jamClient == null || !jamHosting || player == null) return;
        List<Track> queue = player.queue();
        int index = player.index();
        if (queue.isEmpty() || index < 0) return;
        int from = Math.max(0, index - 20);
        int to = Math.min(queue.size(), index + 100);
        org.json.JSONArray tracks = new org.json.JSONArray();
        for (int i = from; i < to; i++) tracks.put(JamClient.trackJson(queue.get(i)));
        Track current = player.current();
        org.json.JSONObject state = new org.json.JSONObject();
        try {
            state.put("queue", tracks);
            state.put("index", index - from);
            state.put("by", new org.json.JSONObject());
            state.put("owner", new org.json.JSONObject());
            state.put("vid", current == null ? "" : current.videoId);
            state.put("pos", player.positionMs());
            state.put("playing", player.isPlaying());
        } catch (Exception ignored) {
        }
        String signature = state.toString();
        if (signature.equals(jamLastStateSignature)) return;
        jamLastStateSignature = signature;
        jamClient.sendState(state);
    }

    private long jamTargetPosition(org.json.JSONObject stateOrTick) {
        long pos = stateOrTick.optLong("pos");
        long ts = stateOrTick.optLong("ts");
        boolean playing = stateOrTick.optBoolean("playing");
        if (playing && ts > 0 && jamClient != null) {
            long serverNow = System.currentTimeMillis() + jamClient.clockOffsetMs();
            long age = Math.max(0, Math.min(60000, serverNow - ts));
            pos += age;
        }
        return pos;
    }

    private void jamApplyState(org.json.JSONObject state) {
        if (player == null) return;
        org.json.JSONArray tracks = state.optJSONArray("queue");
        if (tracks == null) return;
        List<Track> queue = new ArrayList<>();
        for (int i = 0; i < tracks.length(); i++) {
            Track track = JamClient.trackFromJson(tracks.optJSONObject(i));
            if (track != null) queue.add(track);
        }
        int index = state.optInt("index");
        if (queue.isEmpty() || index < 0 || index >= queue.size()) return;
        Track current = player.current();
        Track target = queue.get(index);
        long targetPos = jamTargetPosition(state);
        if (current == null || !target.videoId.equals(current.videoId)) {
            player.playQueue(queue, index, false);
            final long seek = targetPos;
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (player != null) player.seekTo(seek);
                }
            }, 1200);
        } else if (state.optBoolean("playing") != player.isPlaying()) {
            if (state.optBoolean("playing")) player.play();
            else player.pause();
        }
    }

    private void jamApplyTick(org.json.JSONObject tick) {
        if (player == null) return;
        Track current = player.current();
        if (current == null || !tick.optString("vid").equals(current.videoId)) return;
        boolean playing = tick.optBoolean("playing");
        if (playing != player.isPlaying()) {
            if (playing) player.play();
            else player.pause();
        }
        long target = jamTargetPosition(tick);
        if (Math.abs(target - player.positionMs()) > 350) {
            player.seekTo(target);
        }
    }

    private void jamHandleRequest(String fromName, org.json.JSONObject cmd) {
        if (player == null || cmd == null) return;
        String kind = cmd.optString("k");
        switch (kind) {
            case "add": {
                Track track = JamClient.trackFromJson(cmd.optJSONObject("track"));
                if (track != null) {
                    player.addToQueue(track);
                    toast(fromName + " added “" + track.title + "”");
                    jamSendState();
                }
                break;
            }
            case "next": {
                Track track = JamClient.trackFromJson(cmd.optJSONObject("track"));
                if (track != null) {
                    if (cmd.optBoolean("now")) player.playTrack(track);
                    else player.playNext(track);
                    toast(fromName + " queued “" + track.title + "”");
                    jamSendState();
                }
                break;
            }
            case "toggle": player.toggle(); jamSendState(); break;
            case "skip": player.next(true); jamSendState(); break;
            case "prev": player.previous(); jamSendState(); break;
            case "seek": player.seekTo(cmd.optLong("pos")); jamSendState(); break;
            case "jump": player.jumpTo(cmd.optInt("index")); jamSendState(); break;
            default: break;
        }
    }

    /** Guest: ask the host to add/play a song, when the room allows it. */
    private void jamRequestAdd(Track track, boolean playNext) {
        if (jamClient == null) return;
        try {
            org.json.JSONObject cmd = new org.json.JSONObject();
            cmd.put("k", playNext ? "next" : "add");
            cmd.put("track", JamClient.trackJson(track));
            jamClient.sendRequest(cmd);
            toast("Sent to jam host");
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------- v2: home extras

    private View homeExtrasView(List<Ytm.Mood> moods) {
        LinearLayout container = vertical();
        LinearLayout entries = new LinearLayout(this);
        entries.setOrientation(LinearLayout.HORIZONTAL);
        String[][] buttons = {{"🏆 Charts", "charts"}, {"✨ New releases", "new"},
                {"👥 Jam", "jam"}, {"⌘ Commands", "commands"}};
        for (final String[] entry : buttons) {
            TextView chip = text(entry[0], 14, TEXT, false);
            chip.setPadding(dp(14), dp(9), dp(14), dp(9));
            chip.setBackground(rounded(SURFACE, 20));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, 0, dp(8), 0);
            chip.setLayoutParams(params);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if ("charts".equals(entry[1])) openCharts();
                    else if ("new".equals(entry[1])) openNewReleases();
                    else if ("jam".equals(entry[1])) showJam();
                    else showCommandPalette();
                }
            });
            entries.addView(chip);
        }
        HorizontalScrollView entryScroller = new HorizontalScrollView(this);
        entryScroller.setHorizontalScrollBarEnabled(false);
        entryScroller.addView(entries);
        container.addView(entryScroller);

        if (moods != null && !moods.isEmpty()) {
            TextView title = text("Moods & genres", 19, TEXT, true);
            title.setPadding(0, dp(18), 0, dp(10));
            container.addView(title);
            LinearLayout moodRow = new LinearLayout(this);
            moodRow.setOrientation(LinearLayout.HORIZONTAL);
            for (final Ytm.Mood mood : moods) {
                TextView chip = text(mood.title, 14, Color.WHITE, true);
                chip.setPadding(dp(16), dp(12), dp(16), dp(12));
                int color = mood.color != 0 ? (0xFF000000 | (mood.color & 0xFFFFFF)) : SURFACE2;
                chip.setBackground(rounded(color, 12));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.setMargins(0, 0, dp(8), 0);
                chip.setLayoutParams(params);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) { openMood(mood); }
                });
                moodRow.addView(chip);
            }
            HorizontalScrollView moodScroller = new HorizontalScrollView(this);
            moodScroller.setHorizontalScrollBarEnabled(false);
            moodScroller.addView(moodRow);
            container.addView(moodScroller);
        }
        return container;
    }

    private void openMood(final Ytm.Mood mood) {
        screenBeforePage = currentScreen;
        showScreen("page");
        pageContainer.removeAllViews();
        pageContainer.addView(text("Loading " + mood.title + "…", 15, MUTED, false));
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final Ytm.Page page = Ytm.moodPage(mood.params);
                    if (page.title.isEmpty()) page.title = mood.title;
                    main.post(new Runnable() {
                        @Override public void run() { renderPage(page); }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            pageContainer.removeAllViews();
                            pageContainer.addView(text("Could not load this mood.", 15, MUTED, false));
                        }
                    });
                }
            }
        });
    }

    private void openCharts() {
        screenBeforePage = currentScreen;
        showScreen("page");
        pageContainer.removeAllViews();
        pageContainer.addView(text("Loading charts…", 15, MUTED, false));
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Ytm.Shelf> shelves = Ytm.charts();
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            Ytm.Page page = new Ytm.Page();
                            page.title = "Charts";
                            page.shelves = shelves;
                            renderPage(page);
                        }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            pageContainer.removeAllViews();
                            pageContainer.addView(text("Could not load charts.", 15, MUTED, false));
                        }
                    });
                }
            }
        });
    }

    private void openNewReleases() {
        screenBeforePage = currentScreen;
        showScreen("page");
        pageContainer.removeAllViews();
        pageContainer.addView(text("Loading new releases…", 15, MUTED, false));
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Track> releases = Ytm.newReleases();
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            Ytm.Page page = new Ytm.Page();
                            page.title = "New releases";
                            Ytm.Shelf shelf = new Ytm.Shelf();
                            shelf.title = "New albums & singles";
                            shelf.items = releases;
                            page.shelves.add(shelf);
                            renderPage(page);
                        }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            pageContainer.removeAllViews();
                            pageContainer.addView(text("Could not load new releases.", 15, MUTED, false));
                        }
                    });
                }
            }
        });
    }

    // ------------------------------------------------- v2: search extras

    private LinearLayout suggestionsContainer;
    private long suggestionsAtMs = 0;

    private void onSearchTextChanged(final String query) {
        if (suggestionsContainer == null) return;
        if (query.trim().length() < 2) {
            renderSearchHistory();
            return;
        }
        final long at = System.currentTimeMillis();
        suggestionsAtMs = at;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (suggestionsAtMs != at) return;
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final List<String> suggestions = Ytm.suggestions(query.trim());
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (suggestionsAtMs != at) return;
                                    suggestionsContainer.removeAllViews();
                                    for (final String suggestion : suggestions) {
                                        TextView row = text("⌕  " + suggestion, 15, TEXT, false);
                                        row.setPadding(dp(6), dp(10), dp(6), dp(10));
                                        row.setOnClickListener(new View.OnClickListener() {
                                            @Override
                                            public void onClick(View v) {
                                                searchBox.setText(suggestion);
                                                runSearch();
                                            }
                                        });
                                        suggestionsContainer.addView(row);
                                    }
                                }
                            });
                        } catch (Exception ignored) {
                        }
                    }
                });
            }
        }, 300);
    }

    private void renderSearchHistory() {
        if (suggestionsContainer == null) return;
        suggestionsContainer.removeAllViews();
        List<String> history = store.searchHistory();
        if (history.isEmpty()) return;
        TextView header = text("Recent searches", 14, MUTED, true);
        header.setPadding(0, dp(8), 0, dp(4));
        suggestionsContainer.addView(header);
        for (final String query : history) {
            TextView row = text("◷  " + query, 15, TEXT, false);
            row.setPadding(dp(6), dp(9), dp(6), dp(9));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    searchBox.setText(query);
                    runSearch();
                }
            });
            suggestionsContainer.addView(row);
        }
        Button clear = plainButton("Clear search history");
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.clearSearchHistory();
                renderSearchHistory();
            }
        });
        suggestionsContainer.addView(clear);
    }

    /** Paste-a-link: YouTube / YouTube Music / Spotify links in search. */
    private boolean handleSearchLink(final String query) {
        String lower = query.toLowerCase(Locale.US);
        if (lower.contains("open.spotify.com/")) {
            toast("Reading Spotify link…");
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        List<Ytm.SpotifyTrack> tracks = Ytm.spotifyTracks(query);
                        if (tracks.isEmpty()) throw new Exception("No tracks found");
                        if (tracks.size() == 1) {
                            Ytm.SpotifyTrack only = tracks.get(0);
                            List<Track> results = Ytm.search(
                                    only.artist + " " + only.title, Ytm.FILTER_SONGS);
                            final Track match = results.isEmpty() ? null : results.get(0);
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (match != null && player != null) player.playTrack(match);
                                    else toast("Song not found on YouTube Music");
                                }
                            });
                        } else {
                            importSpotifyTracks(tracks, "Spotify import");
                        }
                    } catch (final Exception e) {
                        main.post(new Runnable() {
                            @Override
                            public void run() { toast("Spotify link failed: " + e.getMessage()); }
                        });
                    }
                }
            });
            return true;
        }
        if (lower.contains("youtube.com/") || lower.contains("youtu.be/")
                || lower.contains("music.youtube.com/")) {
            handleDeepLink(new Intent(Intent.ACTION_VIEW, Uri.parse(query)));
            return true;
        }
        return false;
    }

    private void promptSpotifyImport() {
        EditText field = new EditText(this);
        field.setHint("https://open.spotify.com/playlist/…");
        field.setTextColor(TEXT);
        field.setHintTextColor(MUTED);
        field.setPadding(dp(20), dp(14), dp(20), dp(14));
        new AlertDialog.Builder(this)
                .setTitle("Import Spotify playlist")
                .setMessage("Paste a Spotify playlist/album link. Songs are matched "
                        + "on YouTube Music and saved as a local playlist"
                        + (Ytm.isSignedIn() ? " (and offered for your account)." : "."))
                .setView(field)
                .setPositiveButton("Import", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String url = field.getText().toString().trim();
                        if (url.isEmpty()) return;
                        toast("Reading Spotify playlist…");
                        executor.execute(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    List<Ytm.SpotifyTrack> tracks = Ytm.spotifyTracks(url);
                                    if (tracks.isEmpty()) throw new Exception("No tracks found");
                                    importSpotifyTracks(tracks, "Spotify import");
                                } catch (final Exception e) {
                                    main.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            toast("Import failed: " + e.getMessage());
                                        }
                                    });
                                }
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void importSpotifyTracks(List<Ytm.SpotifyTrack> spotifyTracks, String name) {
        List<Track> matched = new ArrayList<>();
        for (Ytm.SpotifyTrack spotify : spotifyTracks) {
            try {
                List<Track> results = Ytm.search(
                        spotify.artist + " " + spotify.title, Ytm.FILTER_SONGS);
                if (!results.isEmpty()) matched.add(results.get(0));
            } catch (Exception ignored) {
            }
        }
        final Store.LocalPlaylist playlist = store.createLocalPlaylist(name);
        playlist.tracks = matched;
        store.updateLocalPlaylist(playlist);
        final int total = spotifyTracks.size();
        main.post(new Runnable() {
            @Override
            public void run() {
                toast("Imported " + matched.size() + "/" + total + " songs");
                showScreen("library");
            }
        });
    }

    // ------------------------------------------------- v2: library

    private void loadLibraryV2() {
        // Account header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(10), 0, dp(4));
        ImageView avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setBackground(rounded(SURFACE2, 24));
        if (Ytm.isSignedIn() && !store.accountPhoto().isEmpty()) {
            ImageLoader.get().loadInto(avatar, store.accountPhoto());
        } else {
            avatar.setImageResource(R.mipmap.ic_launcher);
        }
        header.addView(avatar, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout texts = vertical();
        texts.setPadding(dp(14), 0, dp(8), 0);
        texts.addView(text(Ytm.isSignedIn() ? store.accountName() : "Not signed in",
                18, TEXT, true));
        texts.addView(text(Ytm.isSignedIn()
                ? "Your YouTube Music library, synced"
                : "Sign in for your playlists, liked songs & history",
                13, MUTED, false));
        header.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button accountButton = plainButton(Ytm.isSignedIn() ? "Sign out" : "Sign in");
        accountButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Ytm.isSignedIn()) signOut();
                else showLogin();
            }
        });
        header.addView(accountButton);
        libraryContainer.addView(header);

        if (Ytm.isSignedIn()) {
            addAccountSection("♥  Liked music (account)", "liked");
            addAccountSection("☰  Your playlists", "playlists");
            addAccountSection("◎  Your albums", "albums");
            addAccountSection("★  Artists you follow", "artists");
            if (store.getBool("podcasts", true)) {
                addAccountSection("🎙  Your podcasts", "podcasts");
            }
            addAccountSection("◷  Listening history (account)", "history");
            addAccountSection("⬆  Uploads", "uploads");
        }

        // Local playlists
        TextView playlistsHeader = text("☰  Local playlists", 19, TEXT, true);
        playlistsHeader.setPadding(0, dp(18), 0, dp(8));
        libraryContainer.addView(playlistsHeader);
        for (final Store.LocalPlaylist playlist : store.localPlaylists()) {
            libraryContainer.addView(localPlaylistRow(playlist));
        }
        Button create = plainButton("+ New local playlist");
        create.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptCreateLocalPlaylist(null); }
        });
        libraryContainer.addView(create);
        Button importSpotify = plainButton("Import Spotify playlist");
        importSpotify.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptSpotifyImport(); }
        });
        libraryContainer.addView(importSpotify);

        // Local files
        addLibrarySection("♪  Local files", store.localSongs(),
                "Audio files from this phone will live here.");
        Button addFiles = plainButton("+ Add local files");
        addFiles.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickLocalFiles(); }
        });
        libraryContainer.addView(addFiles);
    }

    private void addAccountSection(String title, final String kind) {
        TextView header = text(title, 19, TEXT, true);
        header.setPadding(0, dp(18), 0, dp(8));
        libraryContainer.addView(header);
        final LinearLayout container = vertical();
        container.addView(text("Loading…", 14, MUTED, false));
        libraryContainer.addView(container);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Track> tracks;
                    switch (kind) {
                        case "liked": tracks = Ytm.accountLikedSongs(); break;
                        case "playlists": tracks = Ytm.accountPlaylists(); break;
                        case "albums": tracks = Ytm.accountAlbums(); break;
                        case "artists": tracks = Ytm.accountArtists(); break;
                        case "podcasts": tracks = Ytm.accountPodcasts(); break;
                        case "history": tracks = Ytm.accountHistory(); break;
                        case "uploads": tracks = Ytm.accountUploads(); break;
                        default: tracks = new ArrayList<>(); break;
                    }
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            container.removeAllViews();
                            if (tracks.isEmpty()) {
                                container.addView(text("Nothing here yet.", 14, MUTED, false));
                                return;
                            }
                            List<Track> shown = tracks.size() > 60
                                    ? tracks.subList(0, 60) : tracks;
                            for (Track track : shown) {
                                container.addView(rowView(track, tracks));
                            }
                        }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            container.removeAllViews();
                            container.addView(text("Could not load. Session may have expired.",
                                    14, MUTED, false));
                        }
                    });
                }
            }
        });
    }

    private View localPlaylistRow(final Store.LocalPlaylist playlist) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(rounded(SURFACE2, 8));
        String coverUrl = playlist.coverUri;
        if ((coverUrl == null || coverUrl.isEmpty()) && !playlist.tracks.isEmpty()) {
            coverUrl = playlist.tracks.get(0).thumbUrl;
        }
        if (coverUrl != null && coverUrl.startsWith("http")) {
            ImageLoader.get().loadInto(cover, Ytm.upgradeThumb(coverUrl, 160));
        } else if (coverUrl != null && !coverUrl.isEmpty()) {
            cover.setImageURI(Uri.parse(coverUrl));
        }
        row.addView(cover, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout texts = vertical();
        texts.setPadding(dp(14), 0, dp(8), 0);
        texts.addView(text(playlist.name, 16, TEXT, true));
        texts.addView(text(playlist.tracks.size() + " songs"
                + (playlist.keepDownloaded ? " · kept downloaded" : ""), 13, MUTED, false));
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView menu = iconButton("⋮", 20, MUTED);
        menu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showLocalPlaylistMenu(v, playlist); }
        });
        row.addView(menu);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openLocalPlaylist(playlist); }
        });
        return row;
    }

    private void promptCreateLocalPlaylist(final Track firstTrack) {
        EditText field = new EditText(this);
        field.setHint("Playlist name");
        field.setTextColor(TEXT);
        field.setHintTextColor(MUTED);
        field.setPadding(dp(20), dp(14), dp(20), dp(14));
        new AlertDialog.Builder(this)
                .setTitle("New local playlist")
                .setView(field)
                .setPositiveButton("Create", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String name = field.getText().toString().trim();
                        if (name.isEmpty()) name = "My playlist";
                        Store.LocalPlaylist playlist = store.createLocalPlaylist(name);
                        if (firstTrack != null) {
                            playlist.tracks.add(firstTrack);
                            store.updateLocalPlaylist(playlist);
                        }
                        toast("Playlist created");
                        if ("library".equals(currentScreen)) loadLibrary();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showLocalPlaylistMenu(View anchor, final Store.LocalPlaylist playlist) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add("Play");
        menu.getMenu().add("Shuffle play");
        menu.getMenu().add("Download all");
        menu.getMenu().add(playlist.keepDownloaded
                ? "Stop keeping downloaded" : "Keep downloaded");
        menu.getMenu().add("Rename");
        menu.getMenu().add("Export M3U");
        menu.getMenu().add("Delete playlist");
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(android.view.MenuItem item) {
                String label = String.valueOf(item.getTitle());
                switch (label) {
                    case "Play":
                        if (player != null && !playlist.tracks.isEmpty()) {
                            player.playQueue(playlist.tracks, 0, false);
                        }
                        break;
                    case "Shuffle play":
                        if (player != null && !playlist.tracks.isEmpty()) {
                            player.playQueue(playlist.tracks, 0, true);
                        }
                        break;
                    case "Download all":
                        downloadAll(playlist.tracks, playlist.name);
                        break;
                    case "Keep downloaded":
                    case "Stop keeping downloaded":
                        playlist.keepDownloaded = !playlist.keepDownloaded;
                        store.updateLocalPlaylist(playlist);
                        if (playlist.keepDownloaded) {
                            downloadAll(playlist.tracks, playlist.name);
                        }
                        loadLibrary();
                        break;
                    case "Rename": promptRenameLocalPlaylist(playlist); break;
                    case "Export M3U": exportPlaylistM3u(playlist); break;
                    case "Delete playlist":
                        store.deleteLocalPlaylist(playlist.id);
                        toast("Playlist deleted");
                        loadLibrary();
                        break;
                    default: break;
                }
                return true;
            }
        });
        menu.show();
    }

    private void promptRenameLocalPlaylist(final Store.LocalPlaylist playlist) {
        EditText field = new EditText(this);
        field.setText(playlist.name);
        field.setTextColor(TEXT);
        field.setPadding(dp(20), dp(14), dp(20), dp(14));
        new AlertDialog.Builder(this)
                .setTitle("Rename playlist")
                .setView(field)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        playlist.name = field.getText().toString().trim();
                        store.updateLocalPlaylist(playlist);
                        loadLibrary();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void openLocalPlaylist(final Store.LocalPlaylist playlist) {
        screenBeforePage = "library";
        showScreen("page");
        pageContainer.removeAllViews();
        TextView back = text("‹ Library", 16, accent, true);
        back.setPadding(0, dp(6), 0, dp(12));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showScreen("library"); }
        });
        pageContainer.addView(back);
        pageContainer.addView(text(playlist.name, 26, TEXT, true));
        TextView subtitle = text(playlist.tracks.size() + " songs · local playlist",
                14, MUTED, false);
        subtitle.setPadding(0, dp(4), 0, dp(14));
        pageContainer.addView(subtitle);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button playAll = plainButton("▶ Play all");
        playAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (player != null && !playlist.tracks.isEmpty()) {
                    player.playQueue(playlist.tracks, 0, false);
                }
            }
        });
        actions.addView(playAll);
        Button shuffle = plainButton("⇄ Shuffle");
        shuffle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (player != null && !playlist.tracks.isEmpty()) {
                    player.playQueue(playlist.tracks, 0, true);
                }
            }
        });
        actions.addView(shuffle);
        Button downloadAll = plainButton("⬇ Download all");
        downloadAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { downloadAll(playlist.tracks, playlist.name); }
        });
        actions.addView(downloadAll);
        pageContainer.addView(actions);
        for (int i = 0; i < playlist.tracks.size(); i++) {
            final int position = i;
            final Track track = playlist.tracks.get(i);
            View row = rowView(track, playlist.tracks);
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showLocalPlaylistTrackMenu(v, playlist, position);
                    return true;
                }
            });
            pageContainer.addView(row);
        }
    }

    private void showLocalPlaylistTrackMenu(View anchor,
                                            final Store.LocalPlaylist playlist,
                                            final int position) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add("Move up");
        menu.getMenu().add("Move down");
        menu.getMenu().add("Remove from playlist");
        menu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(android.view.MenuItem item) {
                String label = String.valueOf(item.getTitle());
                if ("Move up".equals(label) && position > 0) {
                    Track track = playlist.tracks.remove(position);
                    playlist.tracks.add(position - 1, track);
                } else if ("Move down".equals(label)
                        && position < playlist.tracks.size() - 1) {
                    Track track = playlist.tracks.remove(position);
                    playlist.tracks.add(position + 1, track);
                } else if ("Remove from playlist".equals(label)) {
                    playlist.tracks.remove(position);
                } else {
                    return true;
                }
                store.updateLocalPlaylist(playlist);
                openLocalPlaylist(playlist);
                return true;
            }
        });
        menu.show();
    }

    private void exportPlaylistM3u(Store.LocalPlaylist playlist) {
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        for (Track track : playlist.tracks) {
            sb.append("#EXTINF:").append(track.durationMs / 1000).append(",")
                    .append(track.artist).append(" - ").append(track.title).append("\n");
            if (track.localUri != null) sb.append(track.localUri).append("\n");
            else sb.append("https://music.youtube.com/watch?v=")
                    .append(track.videoId).append("\n");
        }
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("audio/x-mpegurl");
        share.putExtra(Intent.EXTRA_SUBJECT, playlist.name + ".m3u");
        share.putExtra(Intent.EXTRA_TEXT, sb.toString());
        startActivity(Intent.createChooser(share, "Export playlist"));
    }

    private void downloadAll(final List<Track> tracks, final String folder) {
        toast("Downloading " + tracks.size() + " songs…");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                int done = 0;
                for (Track track : tracks) {
                    if (!track.isSong() || store.downloadFor(track.videoId) != null) continue;
                    try {
                        Ytm.Stream stream = Ytm.stream(track.videoId);
                        String name = sanitize((track.artist.isEmpty() ? ""
                                : track.artist + " - ") + track.title)
                                + (stream.opus ? ".opus" : ".m4a");
                        Uri uri = saveDownload(stream.url, name,
                                stream.opus ? "audio/ogg" : "audio/mp4", folder);
                        Track copy = Track.fromJson(track.toJson());
                        copy.localUri = uri.toString();
                        store.addDownload(copy);
                        done++;
                    } catch (Exception ignored) {
                    }
                }
                final int downloaded = done;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        toast("Downloaded " + downloaded + " songs ✓");
                        if ("library".equals(currentScreen)) loadLibrary();
                    }
                });
            }
        });
    }

    // ------------------------------------------------- v2: local files

    private static final int REQUEST_LOCAL_FILES = 41;
    private static final int REQUEST_BACKUP_IMPORT = 42;

    private void pickLocalFiles() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("audio/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, REQUEST_LOCAL_FILES);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQUEST_LOCAL_FILES) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    uris.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            for (Uri uri : uris) {
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {
                }
                store.addLocalSong(localTrackFromUri(uri));
            }
            toast("Added " + uris.size() + " local files");
            loadLibrary();
        } else if (requestCode == REQUEST_BACKUP_IMPORT && data.getData() != null) {
            final Uri uri = data.getData();
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        InputStream in = getContentResolver().openInputStream(uri);
                        StringBuilder sb = new StringBuilder();
                        byte[] buffer = new byte[8192];
                        int read;
                        while (in != null && (read = in.read(buffer)) != -1) {
                            sb.append(new String(buffer, 0, read, "UTF-8"));
                        }
                        final boolean ok = store.importBackup(sb.toString());
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                toast(ok ? "Backup restored ✓" : "Backup file not recognized");
                                loadLibrary();
                            }
                        });
                    } catch (Exception e) {
                        main.post(new Runnable() {
                            @Override public void run() { toast("Restore failed"); }
                        });
                    }
                }
            });
        }
    }

    private Track localTrackFromUri(Uri uri) {
        Track track = new Track();
        track.localUri = uri.toString();
        track.title = "Local file";
        track.artist = "On this phone";
        android.media.MediaMetadataRetriever retriever =
                new android.media.MediaMetadataRetriever();
        try {
            retriever.setDataSource(this, uri);
            String title = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_TITLE);
            String artist = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String album = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM);
            String duration = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (title != null && !title.isEmpty()) track.title = title;
            if (artist != null && !artist.isEmpty()) track.artist = artist;
            if (album != null) track.album = album;
            if (duration != null) track.durationMs = Long.parseLong(duration);
        } catch (Exception ignored) {
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
        return track;
    }

    // ------------------------------------------------- v2: equalizer

    private void showEqualizer() {
        if (player == null) {
            toast("Play a song first");
            return;
        }
        LinearLayout container = vertical();
        container.setPadding(dp(20), dp(8), dp(20), dp(8));
        settingSwitch(container, "Equalizer on", "eqEnabled", false)
                .setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                        store.setBool("eqEnabled", checked);
                        player.applyEffects();
                    }
                });
        String[] presetNames = {"Flat", "Bass boost", "Treble", "Vocal", "Rock", "Pop", "Jazz"};
        final int[][] presetLevels = {
                {0, 0, 0, 0, 0},
                {600, 400, 0, -100, 0},
                {-200, -100, 100, 400, 600},
                {-300, 0, 500, 400, 0},
                {500, 200, -200, 300, 500},
                {300, 100, 300, 200, 100},
                {400, 200, 0, 200, 300},
        };
        HorizontalScrollView presetScroller = new HorizontalScrollView(this);
        presetScroller.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        final List<SeekBar> sliders = new ArrayList<>();
        for (int i = 0; i < presetNames.length; i++) {
            final int presetIndex = i;
            TextView chip = text(presetNames[i], 13, TEXT, false);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setBackground(rounded(SURFACE2, 16));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, 0, dp(6), 0);
            chip.setLayoutParams(params);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    store.setBool("eqEnabled", true);
                    for (int band = 0; band < sliders.size(); band++) {
                        int level = presetLevels[presetIndex][Math.min(band, 4)];
                        store.setInt("eqBand" + band, level);
                        sliders.get(band).setProgress(level + 1500);
                    }
                    player.applyEffects();
                }
            });
            presetRow.addView(chip);
        }
        presetScroller.addView(presetRow);
        container.addView(presetScroller);

        int[] frequencies = player.eqBandFrequencies();
        for (int band = 0; band < frequencies.length; band++) {
            final int bandIndex = band;
            TextView label = text(frequencies[band] >= 1000
                    ? (frequencies[band] / 1000) + " kHz"
                    : frequencies[band] + " Hz", 13, MUTED, false);
            label.setPadding(0, dp(10), 0, 0);
            container.addView(label);
            SeekBar slider = new SeekBar(this);
            slider.setMax(3000);
            slider.setProgress(store.getInt("eqBand" + band, 0) + 1500);
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    store.setInt("eqBand" + bandIndex, progress - 1500);
                    store.setBool("eqEnabled", true);
                    player.applyEffects();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) { }
                @Override public void onStopTrackingTouch(SeekBar seekBar) { }
            });
            sliders.add(slider);
            container.addView(slider);
        }
        container.addView(sectionHeader("Bass boost"));
        SeekBar bass = new SeekBar(this);
        bass.setMax(1000);
        bass.setProgress(store.getInt("bassBoost", 0));
        bass.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    store.setInt("bassBoost", progress);
                    player.applyEffects();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        container.addView(bass);
        container.addView(sectionHeader("Virtualizer (surround)"));
        SeekBar virtualizer = new SeekBar(this);
        virtualizer.setMax(1000);
        virtualizer.setProgress(store.getInt("virtualizer", 0));
        virtualizer.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    store.setInt("virtualizer", progress);
                    player.applyEffects();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        container.addView(virtualizer);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(container);
        new AlertDialog.Builder(this)
                .setTitle("Equalizer")
                .setView(scroll)
                .setPositiveButton("Done", null)
                .show();
    }

    // ------------------------------------------------- v2: themes marketplace

    private void showThemeMarketplace() {
        toast("Loading themes…");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Themes.Preset> themes = Themes.marketplace();
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            LinearLayout container = vertical();
                            container.setPadding(dp(20), dp(8), dp(20), dp(8));
                            for (Themes.Preset preset : Themes.bundled()) {
                                container.addView(themeRow(preset, "Bundled"));
                            }
                            TextView header = sectionHeader("Marketplace · themes.aerimusic.app");
                            container.addView(header);
                            for (Themes.Preset preset : themes) {
                                container.addView(themeRow(preset, preset.blurb));
                            }
                            ScrollView scroll = new ScrollView(MainActivity.this);
                            scroll.addView(container);
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Themes")
                                    .setView(scroll)
                                    .setNegativeButton("Close", null)
                                    .show();
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() { toast("Themes failed: " + e.getMessage()); }
                    });
                }
            }
        });
    }

    private View themeRow(final Themes.Preset preset, String subtitle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        View swatch = new View(this);
        swatch.setBackground(rounded(preset.accent != 0 ? preset.accent : 0xFFFF4E45, 12));
        row.addView(swatch, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout texts = vertical();
        texts.setPadding(dp(14), 0, dp(8), 0);
        texts.addView(text(preset.name, 16, TEXT, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(subtitle, 12, MUTED, false);
            sub.setMaxLines(2);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(sub);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button apply = plainButton("Apply");
        apply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setString("themePreset", preset.id);
                store.setString("themePresetJson",
                        Themes.presetToJson(preset).toString());
                if (preset.accent != 0) store.setAccentColor(preset.accent);
                toast("Theme: " + preset.name);
                restartUi();
            }
        });
        row.addView(apply);
        return row;
    }

    // ------------------------------------------------- v2: backup & updates

    private void showBackup() {
        LinearLayout container = vertical();
        container.setPadding(dp(20), dp(8), dp(20), dp(8));
        container.addView(text("Export liked songs, history, downloads list, "
                + "local playlists and settings to a file, or restore one.",
                14, MUTED, false));
        Button export = plainButton("Export backup");
        export.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("application/json");
                share.putExtra(Intent.EXTRA_SUBJECT, "aeri-backup.json");
                share.putExtra(Intent.EXTRA_TEXT, store.exportBackup());
                startActivity(Intent.createChooser(share, "Export backup"));
            }
        });
        container.addView(export);
        Button restore = plainButton("Restore backup");
        restore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.setType("application/json");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(intent, REQUEST_BACKUP_IMPORT);
            }
        });
        container.addView(restore);
        new AlertDialog.Builder(this)
                .setTitle("Backup / restore")
                .setView(container)
                .setNegativeButton("Close", null)
                .show();
    }

    private void checkForUpdates(final boolean announce) {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    HttpURLConnection conn = (HttpURLConnection) new URL(
                            "https://api.github.com/repos/RahadyanDev/aeri/commits/main")
                            .openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    conn.setRequestProperty("User-Agent", "Aeri Android");
                    StringBuilder sb = new StringBuilder();
                    java.io.BufferedReader reader = new java.io.BufferedReader(
                            new java.io.InputStreamReader(conn.getInputStream(), "UTF-8"));
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                    reader.close();
                    org.json.JSONObject commit = new org.json.JSONObject(sb.toString());
                    final String sha = commit.optString("sha", "");
                    final String message = commit.optJSONObject("commit") == null ? ""
                            : commit.optJSONObject("commit").optString("message", "");
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!announce) return;
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Aeri Android")
                                    .setMessage("Latest build on GitHub: "
                                            + sha.substring(0, Math.min(7, sha.length()))
                                            + "\n" + message.split("\n")[0]
                                            + "\n\nAPK builds are in the repo's Actions tab "
                                            + "(Android workflow artifact).")
                                    .setPositiveButton("Open GitHub", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            startActivity(new Intent(Intent.ACTION_VIEW,
                                                    Uri.parse("https://github.com/RahadyanDev/aeri/actions")));
                                        }
                                    })
                                    .setNegativeButton("Close", null)
                                    .show();
                        }
                    });
                } catch (Exception e) {
                    if (announce) {
                        main.post(new Runnable() {
                            @Override public void run() { toast("Update check failed"); }
                        });
                    }
                }
            }
        });
    }

    // ------------------------------------------------- v2: comments & related

    private ScrollView npCommentsScroll;
    private LinearLayout npCommentsContainer;
    private ScrollView npRelatedScroll;
    private LinearLayout npRelatedContainer;
    private android.view.SurfaceView npVideoView;
    private VisualizerView npVisualizer;
    private String commentsForVideoId = null;
    private String relatedForVideoId = null;

    private void loadComments(final Track track) {
        if (track.videoId != null && track.videoId.equals(commentsForVideoId)) return;
        commentsForVideoId = track.videoId;
        npCommentsContainer.removeAllViews();
        npCommentsContainer.addView(text("Loading comments…", 15, MUTED, false));
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final Ytm.CommentsPage page = Ytm.comments(track.videoId);
                    main.post(new Runnable() {
                        @Override public void run() { renderComments(page); }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            npCommentsContainer.removeAllViews();
                            npCommentsContainer.addView(
                                    text("Comments are unavailable for this song.",
                                            15, MUTED, false));
                        }
                    });
                }
            }
        });
    }

    private void renderComments(final Ytm.CommentsPage page) {
        npCommentsContainer.removeAllViews();
        TextView header = text("Comments" + (page.countText.isEmpty()
                ? "" : " · " + page.countText), 18, TEXT, true);
        header.setPadding(0, 0, 0, dp(10));
        npCommentsContainer.addView(header);
        if (Ytm.isSignedIn() && page.createCommentParams != null) {
            LinearLayout compose = new LinearLayout(this);
            compose.setOrientation(LinearLayout.HORIZONTAL);
            compose.setGravity(Gravity.CENTER_VERTICAL);
            final EditText field = new EditText(this);
            field.setHint("Add a comment…");
            field.setHintTextColor(MUTED);
            field.setTextColor(TEXT);
            field.setBackground(rounded(SURFACE, 20));
            field.setPadding(dp(16), dp(10), dp(16), dp(10));
            compose.addView(field, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button post = plainButton("Post");
            post.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    final String text = field.getText().toString().trim();
                    if (text.isEmpty()) return;
                    executor.execute(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Ytm.postComment(page.createCommentParams, text);
                                commentsForVideoId = null;
                                main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        toast("Comment posted");
                                        if (player != null && player.current() != null) {
                                            loadComments(player.current());
                                        }
                                    }
                                });
                            } catch (final Exception e) {
                                main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        toast("Could not post: " + e.getMessage());
                                    }
                                });
                            }
                        }
                    });
                }
            });
            compose.addView(post);
            npCommentsContainer.addView(compose);
        } else if (!Ytm.isSignedIn()) {
            TextView hint = text("Sign in to comment.", 13, MUTED, false);
            hint.setPadding(0, 0, 0, dp(10));
            npCommentsContainer.addView(hint);
        }
        if (page.comments.isEmpty()) {
            npCommentsContainer.addView(text("No comments yet.", 15, MUTED, false));
        }
        for (Ytm.Comment comment : page.comments) {
            npCommentsContainer.addView(commentView(comment));
        }
        if (page.moreToken != null) {
            Button more = plainButton("Show more comments");
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    executor.execute(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                final Ytm.CommentsPage next =
                                        Ytm.commentsPage(page.moreToken);
                                main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        page.comments.addAll(next.comments);
                                        page.moreToken = next.moreToken;
                                        renderComments(page);
                                    }
                                });
                            } catch (Exception ignored) {
                            }
                        }
                    });
                }
            });
            npCommentsContainer.addView(more);
        }
    }

    private View commentView(final Ytm.Comment comment) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(comment.depth * 24), dp(10), 0, dp(10));
        ImageView avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setBackground(rounded(SURFACE2, 18));
        if (!comment.avatarUrl.isEmpty()) {
            ImageLoader.get().loadInto(avatar, comment.avatarUrl);
        }
        row.addView(avatar, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout texts = vertical();
        texts.setPadding(dp(12), 0, 0, 0);
        texts.addView(text(comment.author + (comment.time.isEmpty()
                ? "" : "  ·  " + comment.time), 13, MUTED, true));
        TextView body = text(comment.text, 15, TEXT, false);
        body.setPadding(0, dp(3), 0, dp(5));
        texts.addView(body);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        final TextView like = text((comment.liked ? "♥ " : "♡ ")
                + comment.likeCount, 13, comment.liked ? accent : MUTED, false);
        like.setPadding(0, dp(4), dp(18), dp(4));
        like.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Ytm.isSignedIn()) {
                    toast("Sign in to like comments");
                    return;
                }
                final String action = comment.liked
                        ? comment.unlikeAction : comment.likeAction;
                if (action == null) return;
                comment.liked = !comment.liked;
                like.setText((comment.liked ? "♥ " : "♡ ") + comment.likeCount);
                like.setTextColor(comment.liked ? accent : MUTED);
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Ytm.performCommentAction(action);
                        } catch (Exception ignored) {
                        }
                    }
                });
            }
        });
        actions.addView(like);
        if (comment.createReplyParams != null && Ytm.isSignedIn()) {
            TextView reply = text("Reply", 13, MUTED, false);
            reply.setPadding(0, dp(4), dp(18), dp(4));
            reply.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) { promptReply(comment); }
            });
            actions.addView(reply);
        }
        if (comment.repliesToken != null && !comment.replyCount.isEmpty()) {
            TextView replies = text(comment.replyCount + " replies", 13, accent, false);
            replies.setPadding(0, dp(4), 0, dp(4));
            replies.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    executor.execute(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                final Ytm.CommentsPage page =
                                        Ytm.commentsPage(comment.repliesToken);
                                main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        int at = npCommentsContainer.indexOfChild(
                                                (View) v.getParent().getParent().getParent());
                                        for (Ytm.Comment replyComment : page.comments) {
                                            replyComment.depth = comment.depth + 1;
                                            npCommentsContainer.addView(
                                                    commentView(replyComment), ++at);
                                        }
                                    }
                                });
                            } catch (Exception ignored) {
                            }
                        }
                    });
                }
            });
            actions.addView(replies);
        }
        texts.addView(actions);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private void promptReply(final Ytm.Comment comment) {
        EditText field = new EditText(this);
        field.setHint("Reply to " + comment.author + "…");
        field.setTextColor(TEXT);
        field.setHintTextColor(MUTED);
        field.setPadding(dp(20), dp(14), dp(20), dp(14));
        new AlertDialog.Builder(this)
                .setTitle("Reply")
                .setView(field)
                .setPositiveButton("Reply", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String text = field.getText().toString().trim();
                        if (text.isEmpty()) return;
                        executor.execute(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    Ytm.replyComment(comment.createReplyParams, text);
                                    main.post(new Runnable() {
                                        @Override
                                        public void run() { toast("Reply posted"); }
                                    });
                                } catch (final Exception e) {
                                    main.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            toast("Could not reply: " + e.getMessage());
                                        }
                                    });
                                }
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void loadRelated(final Track track) {
        if (track.videoId != null && track.videoId.equals(relatedForVideoId)) return;
        relatedForVideoId = track.videoId;
        npRelatedContainer.removeAllViews();
        npRelatedContainer.addView(text("Loading related…", 15, MUTED, false));
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Ytm.Shelf> shelves = Ytm.related(track.videoId);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            npRelatedContainer.removeAllViews();
                            if (shelves.isEmpty()) {
                                npRelatedContainer.addView(
                                        text("Nothing related found.", 15, MUTED, false));
                                return;
                            }
                            for (Ytm.Shelf shelf : shelves) {
                                if (!shelf.title.isEmpty()) {
                                    TextView title = text(shelf.title, 17, TEXT, true);
                                    title.setPadding(0, dp(14), 0, dp(8));
                                    npRelatedContainer.addView(title);
                                }
                                for (Track item : shelf.items) {
                                    npRelatedContainer.addView(rowView(item, shelf.items));
                                }
                            }
                        }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            npRelatedContainer.removeAllViews();
                            npRelatedContainer.addView(
                                    text("Could not load related.", 15, MUTED, false));
                        }
                    });
                }
            }
        });
    }

    // ------------------------------------------------- v2: visualizer

    private class VisualizerView extends View {
        private android.media.audiofx.Visualizer visualizer;
        private byte[] waveform = new byte[0];

        VisualizerView(Context context) {
            super(context);
        }

        void start(int audioSessionId) {
            stop();
            if (audioSessionId == 0) return;
            try {
                visualizer = new android.media.audiofx.Visualizer(audioSessionId);
                visualizer.setCaptureSize(
                        android.media.audiofx.Visualizer.getCaptureSizeRange()[1]);
                visualizer.setDataCaptureListener(
                        new android.media.audiofx.Visualizer.OnDataCaptureListener() {
                            @Override
                            public void onWaveFormDataCapture(
                                    android.media.audiofx.Visualizer v, byte[] wave,
                                    int samplingRate) {
                                waveform = wave;
                                postInvalidate();
                            }

                            @Override
                            public void onFftDataCapture(
                                    android.media.audiofx.Visualizer v, byte[] fft,
                                    int samplingRate) {
                            }
                        }, android.media.audiofx.Visualizer.getMaxCaptureRate() / 2,
                        true, false);
                visualizer.setEnabled(true);
            } catch (Exception ignored) {
            }
        }

        void stop() {
            try {
                if (visualizer != null) {
                    visualizer.setEnabled(false);
                    visualizer.release();
                }
            } catch (Exception ignored) {
            }
            visualizer = null;
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            if (waveform.length == 0) return;
            android.graphics.Paint paint = new android.graphics.Paint();
            paint.setColor(accent);
            paint.setStrokeWidth(dp(3));
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            int bars = 48;
            float width = getWidth();
            float height = getHeight();
            float barWidth = width / bars;
            for (int i = 0; i < bars; i++) {
                int index = (int) ((i / (float) bars) * waveform.length);
                int value = Math.abs((waveform[index] & 0xFF) - 128);
                float barHeight = Math.max(dp(4), value / 128f * height);
                float x = i * barWidth + barWidth / 2;
                canvas.drawLine(x, (height - barHeight) / 2,
                        x, (height + barHeight) / 2, paint);
            }
        }
    }

    private void toggleVisualizer() {
        if (npVisualizer.getVisibility() == View.VISIBLE) {
            npVisualizer.setVisibility(View.GONE);
            npVisualizer.stop();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 8);
            toast("Allow microphone access for the visualizer, then tap again");
            return;
        }
        npVisualizer.setVisibility(View.VISIBLE);
        if (player != null) npVisualizer.start(player.audioSessionId());
    }

    // ------------------------------------------------- v2: lyrics extras

    private void translateLyrics() {
        if (lyricLines.isEmpty()) {
            toast("Load lyrics first");
            return;
        }
        toast("Translating lyrics…");
        final List<String> lines = new ArrayList<>();
        for (Ytm.LyricLine line : lyricLines) lines.add(line.text);
        final String target = store.getString("lyricsLang",
                Locale.getDefault().getLanguage());
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final List<Ytm.TranslatedLine> translated =
                        Ytm.translateLines(lines, target);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        for (int i = 0; i < Math.min(translated.size(), lyricLines.size()); i++) {
                            lyricLines.get(i).translation = translated.get(i).translation;
                            lyricLines.get(i).romanization = translated.get(i).romanization;
                        }
                        renderLyrics();
                        toast("Lyrics translated");
                    }
                });
            }
        });
    }

    private void showLyricsOptions() {
        String[] items = {"Translate + romanize", "Timing offset…",
                "Lyrics language: " + store.getString("lyricsLang",
                        Locale.getDefault().getLanguage())};
        new AlertDialog.Builder(this)
                .setTitle("Lyrics")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            translateLyrics();
                        } else if (which == 1) {
                            showLyricsOffset();
                        } else {
                            String[] langs = {"id", "en", "ja", "ko", "zh", "es", "ar"};
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Translate lyrics to")
                                    .setItems(langs, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int w) {
                                            store.setString("lyricsLang", langs[w]);
                                            translateLyrics();
                                        }
                                    })
                                    .show();
                        }
                    }
                })
                .show();
    }

    private void showLyricsOffset() {
        LinearLayout container = vertical();
        container.setPadding(dp(20), dp(8), dp(20), dp(8));
        final TextView label = text("Offset: " + store.getInt("lyricsOffsetMs", 0) + " ms",
                15, TEXT, false);
        container.addView(label);
        SeekBar slider = new SeekBar(this);
        slider.setMax(40);
        slider.setProgress(store.getInt("lyricsOffsetMs", 0) / 100 + 20);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int offset = (progress - 20) * 100;
                store.setInt("lyricsOffsetMs", offset);
                label.setText("Offset: " + offset + " ms");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        container.addView(slider);
        new AlertDialog.Builder(this)
                .setTitle("Lyrics timing offset")
                .setView(container)
                .setPositiveButton("Done", null)
                .show();
    }

    // ------------------------------------------------- v2: settings

    private void showSettingsV2() {
        LinearLayout container = vertical();
        container.setPadding(dp(20), dp(8), dp(20), dp(16));

        container.addView(sectionHeader("Account"));
        if (Ytm.isSignedIn()) {
            container.addView(text("Signed in as " + store.accountName(), 15, TEXT, false));
            Button signOut = plainButton("Sign out");
            signOut.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { signOut(); }
            });
            container.addView(signOut);
        } else {
            Button signIn = plainButton("Sign in with Google");
            signIn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showLogin(); }
            });
            container.addView(signIn);
        }

        container.addView(sectionHeader("Look"));
        Button themes = plainButton("Themes & marketplace");
        themes.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showThemeMarketplace(); }
        });
        container.addView(themes);
        settingChoice(container, "Appearance", "themeMode",
                new String[]{"Dark", "Light", "System"},
                new String[]{"dark", "light", "system"}, true);
        settingChoice(container, "Start page", "startPage",
                new String[]{"Home", "Search", "Library"},
                new String[]{"home", "search", "library"}, false);
        TextView fontLabel = text("Font size", 14, MUTED, false);
        fontLabel.setPadding(0, dp(10), 0, 0);
        container.addView(fontLabel);
        SeekBar fontSlider = new SeekBar(this);
        fontSlider.setMax(60);
        fontSlider.setProgress((int) ((store.getFloat("fontScale", 1f) - 0.7f) * 100));
        fontSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) store.setFloat("fontScale", 0.7f + progress / 100f);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { restartUi(); }
        });
        container.addView(fontSlider);
        settingSwitch(container, "Keep screen on", "keepScreenOn", false);

        container.addView(sectionHeader("Playback"));
        settingSwitch(container, "Autoplay radio (Up next)", "autoplay", true);
        settingSwitch(container, "Gapless playback", "gapless", true);
        TextView crossfadeLabel = text("Crossfade: "
                + store.getInt("crossfadeSec", 0) + "s", 14, MUTED, false);
        crossfadeLabel.setPadding(0, dp(10), 0, 0);
        container.addView(crossfadeLabel);
        SeekBar crossfade = new SeekBar(this);
        crossfade.setMax(12);
        crossfade.setProgress(store.getInt("crossfadeSec", 0));
        crossfade.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    store.setInt("crossfadeSec", progress);
                    crossfadeLabel.setText("Crossfade: " + progress + "s");
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { }
        });
        container.addView(crossfade);
        settingSwitch(container, "Volume normalization", "normalize", true);
        settingSwitch(container, "SponsorBlock (skip non-music parts)", "sponsorBlock", true);
        settingSwitch(container, "Skip silence at song end", "skipSilence", false);
        settingChoice(container, "Speed pitch", "speedModeLabel",
                new String[]{"Keep pitch", "Vinyl (pitch follows speed)"},
                new String[]{"keep", "vinyl"}, false);
        Button equalizer = plainButton("Equalizer");
        equalizer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showEqualizer(); }
        });
        container.addView(equalizer);

        container.addView(sectionHeader("Content"));
        settingSwitch(container, "Hide explicit songs", "hideExplicit", false);
        settingSwitch(container, "Restricted Mode", "restricted", false);
        settingSwitch(container, "Podcasts", "podcasts", true);
        settingField(container, "Song info language (hl)", "songLang", "id / en / ja…");
        settingField(container, "Song info country (gl)", "songCountry", "ID / US / JP…");

        container.addView(sectionHeader("Scrobbling"));
        settingField(container, "Last.fm API key", "lastfmApiKey", "");
        settingField(container, "Last.fm shared secret", "lastfmSecret", "");
        final EditText lastFmToken = settingField(container, "Last.fm auth token",
                "lastfmToken", "from last.fm/api/auth");
        Button lastFmConnect = plainButton(Ytm.isSignedIn() || scrobble.lastFmReady()
                ? "Last.fm connected" : "Connect Last.fm");
        lastFmConnect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setString("lastfmToken", lastFmToken.getText().toString().trim());
                String apiKey = store.getString("lastfmApiKey", "");
                if (apiKey.isEmpty()) {
                    toast("Add your Last.fm API key first (last.fm/api/account/create)");
                    return;
                }
                if (lastFmToken.getText().toString().trim().isEmpty()) {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                            "https://www.last.fm/api/auth/?api_key=" + apiKey)));
                    toast("Approve, copy the token from the URL, paste it here");
                    return;
                }
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final String user = scrobble.lastFmGetSession(
                                    lastFmToken.getText().toString());
                            main.post(new Runnable() {
                                @Override
                                public void run() { toast("Last.fm connected as " + user); }
                            });
                        } catch (final Exception e) {
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    toast("Last.fm failed: " + e.getMessage());
                                }
                            });
                        }
                    }
                });
            }
        });
        container.addView(lastFmConnect);
        settingField(container, "ListenBrainz token", "listenBrainzToken", "");

        container.addView(sectionHeader("Network"));
        settingField(container, "HTTP proxy (host:port)", "proxy", "127.0.0.1:8080");
        container.addView(text("Proxy applies to API requests after restart.",
                12, MUTED, false));

        container.addView(sectionHeader("Data"));
        Button backup = plainButton("Backup / restore");
        backup.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showBackup(); }
        });
        container.addView(backup);
        Button updates = plainButton("Check for updates");
        updates.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { checkForUpdates(true); }
        });
        container.addView(updates);
        container.addView(text("Aeri Android · native remake of the desktop app "
                + "(GPL-3.0). Fork: github.com/RahadyanDev/aeri",
                12, MUTED, false));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(container);
        activeDialog = new AlertDialog.Builder(this)
                .setTitle("Settings")
                .setView(scroll)
                .setPositiveButton("Done", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        // Persist any field still focused.
                        View focused = getCurrentFocus();
                        if (focused != null) focused.clearFocus();
                        String mode = store.getString("speedModeLabel", "keep");
                        store.setInt("speedMode", "vinyl".equals(mode) ? 1 : 0);
                    }
                })
                .show();
    }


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
        view.setTextSize(sizeSp * store.getFloat("fontScale", 1f));
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLineSpacing(0f, 1.08f);
        return view;
    }

    private TextView iconButton(String glyph, int sizeSp, int color) {
        TextView view = text(glyph, sizeSp, color, false);
        view.setGravity(Gravity.CENTER);
        view.setMinWidth(dp(44));
        view.setMinHeight(dp(44));
        view.setPadding(dp(8), dp(6), dp(8), dp(6));
        view.setBackground(pressable(Color.TRANSPARENT, 22));
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private Button plainButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14 * store.getFloat("fontScale", 1f));
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(TEXT);
        button.setBackground(pressable(SURFACE2, 24));
        button.setStateListAnimator(null);
        button.setMinHeight(dp(44));
        button.setPadding(dp(20), dp(10), dp(20), dp(10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(6), dp(6), dp(6), dp(6));
        button.setLayoutParams(params);
        return button;
    }

    private Button accentButton(String label) {
        Button button = plainButton(label);
        button.setBackground(pressable(accent, 24));
        button.setTextColor(Color.WHITE);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setElevation(dp(4));
        return button;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private GradientDrawable stroked(int fill, int stroke, int radiusDp) {
        GradientDrawable drawable = rounded(fill, radiusDp);
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    /** Rounded background with a Material ripple on top. */
    private android.graphics.drawable.Drawable pressable(int fill, int radiusDp) {
        int rippleColor = lightMode ? 0x22000000 : 0x33FFFFFF;
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(rippleColor),
                rounded(fill, radiusDp), rounded(Color.WHITE, radiusDp));
    }

    /** Clip an ImageView's bitmap to rounded corners. */
    private void roundImage(ImageView image, final int radiusDp) {
        image.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(radiusDp));
            }
        });
        image.setClipToOutline(true);
    }

    private void fadeIn(View view) {
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(220).start();
    }

    private void slideUp(View view) {
        view.setAlpha(0f);
        view.setTranslationY(dp(48));
        view.animate().alpha(1f).translationY(0f).setDuration(280)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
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
