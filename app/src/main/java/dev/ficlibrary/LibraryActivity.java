package dev.ficlibrary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Html;
import android.text.InputType;
import android.util.AtomicFile;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ArrayAdapter;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

public final class LibraryActivity extends Activity {
    private static final int LIBRARY_CARD_GAP = 10;
    private static final int LIBRARY_ACTION_TEXT_SP = 14;
    private static final int PICK_FIC = 1;
    private static final int PICK_PICTURE = 2;
    private static final long IMPORT_LIMIT = 128L * 1024 * 1024;
    private enum Palette {
        LIGHT(0xfff8f6fc, 0xffe8e1f6, 0xffffffff, 0xffd8ceed, 0xff242034, 0xff625975, 0xff54349a),
        DARK(0xff201e2d, 0xff323047, 0xff292638, 0xff4a4168, 0xfff8f5ff, 0xffc8bfdc, 0xffcbb6ff);

        final int background, tile, card, border, text, secondary, accent;

        Palette(int background, int tile, int card, int border, int text, int secondary, int accent) {
            this.background = background;
            this.tile = tile;
            this.card = card;
            this.border = border;
            this.text = text;
            this.secondary = secondary;
            this.accent = accent;
        }
    }
    private static final Pattern TAG_LINK = Pattern.compile("(?is)<a\\b[^>]*>(.*?)</a>");
    private static final Pattern NUMBERED_CHAPTER = Pattern.compile(
            "(?i)^(?:chapter[\\s\\p{Zs}]+(?:\\p{Nd}+|[ivxlcdm]+)(?=$|[\\s\\p{Zs}:.)–—-])"
                    + "|\\p{Nd}+(?=$|[.):]|\\s*[-–—]))");
    private static final String BOOK_HOST = "book.invalid";
    private static final String[] COLOR_NAMES = {"Rose", "Gold", "Green", "Blue", "Purple"};
    private static final int[] COLORS = {0xff9d2345, 0xff825300, 0xff286244, 0xff255c94, 0xff70469a};
    private static final int[] DARK_BOOKMARK_COLORS = {0xffffa8b9, 0xffffd484, 0xffa5e3bb, 0xffa6cfff, 0xffdfbaff};

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, Epub> books = new HashMap<>();
    private SharedPreferences state;
    private Palette palette;
    private File storage;
    private LinearLayout page;
    private LinearLayout editorReturnPage;
    private LinearLayout results;
    private Button chapterPicker;
    private WebView reader;
    private String folder = "";
    private boolean favorites;
    private String active;
    private String detailsId;
    private int chapter;
    private Integer pendingScroll;
    private boolean loading;
    private boolean importing;
    private boolean loadingLibrary = true;
    private String query = "";
    private String pictureEntry;
    private AlertDialog folderNameDialog;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = getSharedPreferences("library", MODE_PRIVATE);
        palette = state.getBoolean("darkTheme", false) ? Palette.DARK : Palette.LIGHT;
        storage = new File(getFilesDir(), "books");
        storage.mkdirs();
        if (saved != null) {
            folder = saved.getString("folder", "");
            favorites = saved.getBoolean("favorites");
            query = saved.getString("query", "");
            pictureEntry = saved.getString("pictureEntry");
        }
        for (String key : state.getAll().keySet()) {
            if (!key.startsWith("manual:")) continue;
            String id = key.substring("manual:".length());
            Epub written = writtenBook(manualCard(id));
            if (written != null) books.put(id, written);
        }
        showLibrary();
        String reopen = saved == null ? null : saved.getString("active");
        String reopenDetails = saved == null ? null : saved.getString("detailsId");
        worker.execute(() -> {
            Map<String, Epub> loaded = new HashMap<>();
            File[] files = storage.listFiles((dir, name) -> name.endsWith(".epub"));
            int unreadable = 0;
            if (files != null) for (File file : files) {
                try {
                    loaded.put(file.getName().substring(0, file.getName().length() - 5), new Epub(file));
                } catch (Exception error) {
                    unreadable++;
                }
            }
            int failed = unreadable;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                loadingLibrary = false;
                books.putAll(loaded);
                if (books.containsKey(reopen)) openBook(reopen);
                else if (reopenDetails != null && (books.containsKey(reopenDetails)
                        || state.contains("manual:" + reopenDetails))) showFicDetails(reopenDetails);
                else if (detailsId == null && editorReturnPage == null) showLibrary();
                if (failed > 0) notifyUser("Some EPUBs could not be opened.");
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        savePosition();
        out.putString("active", active);
        out.putString("detailsId", detailsId);
        out.putString("folder", folder);
        out.putBoolean("favorites", favorites);
        out.putString("query", query);
        out.putString("pictureEntry", pictureEntry);
        super.onSaveInstanceState(out);
    }

    @Override protected void onPause() {
        savePosition();
        super.onPause();
    }

    @Override protected void onDestroy() {
        releaseReader();
        worker.shutdown();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (editorReturnPage != null) closeChapterEditor();
        else if (active != null || detailsId != null) showLibrary();
        else if (!query.trim().isEmpty()) navigate(folder, favorites);
        else if (favorites) navigate(folder, false);
        else if (!folder.isEmpty()) navigate(state.getString("parent:" + folder, ""), false);
        else super.onBackPressed();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void startPage() {
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(12), dp(16), dp(10));
        page.setBackgroundColor(palette.background);
        getWindow().setStatusBarColor(palette.background);
        boolean darkSystemIcons = palette == Palette.LIGHT;
        getWindow().setNavigationBarColor(darkSystemIcons && Build.VERSION.SDK_INT < 26
                ? Palette.DARK.background : palette.background);
        int flags = darkSystemIcons ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : 0;
        if (darkSystemIcons && Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        setContentView(page);
    }

    private TextView label(String text, int size, boolean serif) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(palette.text);
        view.setTextSize(size);
        view.setTypeface(Typeface.create(serif ? "serif" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private LinearLayout row() {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        return line;
    }

    private GradientDrawable surface(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private void tappable(View view, int color, int radius, Runnable action) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf((palette.accent & 0xffffff) | 0x22000000),
                surface(color, radius), null));
        view.setOnClickListener(clicked -> action.run());
        view.setFocusable(true);
    }

    private Button actionButton(String title, Runnable action) {
        return actionButton(title, view -> action.run());
    }

    private Button actionButton(String title, View.OnClickListener action) {
        Button button = new Button(themedContext());
        button.setText(title);
        button.setTextSize(LIBRARY_ACTION_TEXT_SP);
        button.setTextColor(palette.text);
        button.setAllCaps(false);
        button.setTypeface(Typeface.MONOSPACE);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(4), dp(3), dp(4), dp(3));
        tappable(button, palette.tile, 8, () -> action.onClick(button));
        return button;
    }

    private void button(LinearLayout line, String title, Runnable action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (line.getChildCount() > 0) params.leftMargin = dp(12);
        params.topMargin = dp(3);
        params.bottomMargin = dp(5);
        line.addView(actionButton(title, action), params);
    }

    private Context themedContext() {
        return new ContextThemeWrapper(this, palette == Palette.DARK
                ? R.style.LibraryDark : R.style.LibraryLight);
    }

    private void showThemes() {
        new AlertDialog.Builder(themedContext()).setTitle("Theme")
                .setSingleChoiceItems(new String[]{"Light mode", "Dark mode"}, palette == Palette.DARK ? 1 : 0,
                        (dialog, choice) -> {
                            dialog.dismiss();
                            Palette selected = choice == 1 ? Palette.DARK : Palette.LIGHT;
                            if (selected == palette) return;
                            palette = selected;
                            state.edit().putBoolean("darkTheme", palette == Palette.DARK).apply();
                            showLibrary();
                        })
                .setNegativeButton("Cancel", null).show();
    }

    private void navigate(String destination, boolean showFavorites) {
        folder = destination;
        favorites = showFavorites;
        query = "";
        showLibrary();
    }

    private boolean inFolder() {
        return !favorites && !folder.isEmpty();
    }

    private void showLibrary() {
        savePosition();
        releaseReader();
        active = null;
        detailsId = null;
        startPage();
        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label(favorites ? "Favorites" : folder.isEmpty() ? "Fic Library" : folderName(folder), 24, false);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        if (inFolder()) {
            Button back = actionButton("‹", this::onBackPressed);
            back.setContentDescription("Back to parent folder");
            back.setTextSize(24);
            header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else {
            String description = favorites ? "Search favorites" : "Search folders and fics";
            boolean filtering = !query.trim().isEmpty();
            ImageButton search = imageButton(R.drawable.ic_search,
                    filtering ? description + " (filter active)" : description, this::showLibrarySearch);
            if (filtering) tappable(search, palette.tile, 8, this::showLibrarySearch);
            header.addView(search, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        LinearLayout.LayoutParams headerLayout = new LinearLayout.LayoutParams(-1, -2);
        headerLayout.bottomMargin = dp(12);
        page.addView(header, headerLayout);

        if (!favorites) {
            LinearLayout actions = row();
            actions.setPadding(dp(14), 0, dp(14), 0);
            page.addView(actions);
            if (inFolder()) {
                button(actions, importing ? "Importing…" : "Import fic", this::pickBook);
            } else {
                button(actions, "Favorites", () -> navigate(folder, true));
            }
            button(actions, "New Folder", this::addFolder);
            LinearLayout add = row();
            add.setPadding(dp(14), 0, dp(14), 0);
            page.addView(add);
            if (inFolder()) {
                add.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            } else {
                button(add, importing ? "Importing…" : "Import fic", this::pickBook);
            }
            button(add, "New Fic", () -> editFicCard(null));
        }

        String last = state.getString("last", "");
        if (!favorites && !inFolder() && books.containsKey(last)) {
            LinearLayout resume = new LinearLayout(this);
            resume.setOrientation(LinearLayout.VERTICAL);
            resume.setPadding(dp(12), dp(8), dp(12), dp(8));
            TextView caption = label("Continue Reading", 12, false);
            caption.setTextColor(palette.accent);
            resume.addView(caption);
            TextView book = label(bookTitle(last), 15, false);
            book.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            book.setMaxLines(2);
            book.setEllipsize(TextUtils.TruncateAt.END);
            resume.addView(book);
            TextView author = label(state.getString("author:" + last, books.get(last).author), 13, false);
            author.setTextColor(palette.secondary);
            resume.addView(author);
            tappable(resume, palette.tile, 8, () -> openBook(last));
            LinearLayout.LayoutParams resumeLayout = new LinearLayout.LayoutParams(-1, -2);
            resumeLayout.topMargin = dp(8);
            page.addView(resume, resumeLayout);
        }

        page.setFocusableInTouchMode(true);
        page.requestFocus();
        ScrollView scroll = new ScrollView(this);
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(results);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (!inFolder()) {
            ImageButton theme = imageButton(R.drawable.ic_theme, "Theme", this::showThemes);
            LinearLayout.LayoutParams themeLayout = new LinearLayout.LayoutParams(dp(48), dp(48));
            themeLayout.gravity = Gravity.START;
            themeLayout.topMargin = dp(8);
            page.addView(theme, themeLayout);
        }
        fillResults();
    }

    private void showLibrarySearch() {
        LinearLayout form = dialogForm();
        EditText input = cardField(form, "Search", query, true);
        input.setSelection(input.length());
        AlertDialog dialog = new AlertDialog.Builder(themedContext())
                .setTitle(favorites ? "Search favorites" : "Search folders and fics")
                .setView(form)
                .setPositiveButton("Search", (closed, which) -> {
                    query = input.getText().toString();
                    showLibrary();
                })
                .setNeutralButton("Clear", (closed, which) -> {
                    query = "";
                    showLibrary();
                })
                .setNegativeButton("Cancel", null).create();
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
        input.requestFocus();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private void fillResults() {
        results.removeAllViews();
        String filter = inFolder() ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (!favorites) {
            ArrayList<String> folders = children(folder);
            if (!filter.isEmpty()) {
                folders.clear();
                for (String key : state.getAll().keySet()) {
                    if (key.startsWith("name:")) folders.add(key.substring(5));
                }
                folders.sort(Comparator.comparing(this::folderName, String.CASE_INSENSITIVE_ORDER));
            }
            addFolderGrid(folders, filter);
        }
        ArrayList<String> ids = new ArrayList<>(entryIds());
        ids.sort(Comparator.comparing(id -> bookTitle(id).toLowerCase(Locale.ROOT)));
        for (String id : ids) {
            Epub book = books.get(id);
            boolean starred = state.getBoolean("favorite:" + id, false);
            if (favorites && !starred) continue;
            if (!favorites && filter.isEmpty() && !folder.equals(state.getString("folder:" + id, ""))) continue;
            JSONObject manual = book == null ? manualCard(id) : null;
            String author = book == null ? manual.optString("author") : state.getString("author:" + id, book.author);
            String searchable = bookTitle(id) + " " + author
                    + (book == null ? "" : " " + book.title + " " + state.getString("filename:" + id, ""));
            if (!searchable.toLowerCase(Locale.ROOT).contains(filter)) continue;
            String tags = book == null ? asHtml(manual.optString("tags")) : editedMarkup(id, "tags", book.tags);
            String summary = book == null ? asHtml(manual.optString("summary")) : editedMarkup(id, "summary", book.summary);
            Runnable open = book == null ? () -> editFicStory(id) : () -> openBook(id);
            String title = (starred ? "★  " : "") + bookTitle(id);
            View.OnClickListener options = view -> bookOptions(id, view);
            if (inFolder()) {
                compactCard(title, author, tags, entryImage(id), book, open, options);
            } else {
                card(title, author, tagPreview(tags), summary, entryImage(id), book, open, options);
            }
        }
        if (results.getChildCount() == 0) {
            TextView empty = label(loadingLibrary ? "Loading library…" : !filter.isEmpty() ? "No matches." : favorites
                    ? "Favorite a fic from its options menu." : "Import an EPUB or HTML file, or create a folder.", 16, false);
            empty.setPadding(dp(3), dp(18), dp(3), 0);
            results.addView(empty);
        }
    }

    private void addFolderGrid(ArrayList<String> folders, String filter) {
        LinearLayout pair = null;
        for (String id : folders) {
            String name = folderName(id);
            if (!name.toLowerCase(Locale.ROOT).contains(filter)) continue;
            if (pair == null || pair.getChildCount() == 2) {
                pair = row();
                LinearLayout.LayoutParams rowLayout = new LinearLayout.LayoutParams(-1, -2);
                rowLayout.topMargin = dp(LIBRARY_CARD_GAP);
                results.addView(pair, rowLayout);
            }
            FrameLayout tile = new FrameLayout(this);
            tile.setMinimumHeight(dp(64));
            tappable(tile, palette.tile, 8, () -> navigate(id, false));
            tile.setOnLongClickListener(view -> {
                folderOptions(id);
                return true;
            });
            File picture = entryImage(id);
            Bitmap bitmap = picture.isFile() ? BitmapFactory.decodeFile(picture.getPath()) : null;
            if (bitmap != null) {
                ImageView image = new ImageView(this);
                image.setImageBitmap(bitmap);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                FrameLayout.LayoutParams imageLayout = new FrameLayout.LayoutParams(
                        dp(30), dp(42), Gravity.START | Gravity.CENTER_VERTICAL);
                imageLayout.setMarginStart(dp(6));
                tile.addView(image, imageLayout);
            }
            TextView title = label(name, LIBRARY_ACTION_TEXT_SP, false);
            title.setTypeface(Typeface.MONOSPACE);
            title.setGravity(Gravity.CENTER);
            title.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            title.setIncludeFontPadding(false);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(dp(6), dp(8), dp(6), dp(8));
            // Reserve equal space on both sides so the label is centered on the whole tile.
            FrameLayout.LayoutParams titleLayout = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
            titleLayout.setMarginStart(dp(48));
            titleLayout.setMarginEnd(dp(48));
            tile.addView(title, titleLayout);
            tile.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                title.setTranslationY(0);
                if (title.getLineCount() != 1 || title.getLayout().getEllipsisCount(0) != 0) return;
                Rect ink = new Rect();
                title.getPaint().getTextBounds(name, 0, name.length(), ink);
                if (ink.isEmpty()) return;
                float textCenter = title.getTop() + title.getBaseline() + ink.exactCenterY();
                title.setTranslationY(tile.getHeight() / 2f - textCenter);
            });
            Button menu = toolbarIcon("⋮", "Options for " + name, view -> folderOptions(id));
            tile.addView(menu, new FrameLayout.LayoutParams(dp(48), dp(48),
                    Gravity.END | Gravity.CENTER_VERTICAL));
            // A wrap-content row must measure the folder even when its other cell is a spacer.
            LinearLayout.LayoutParams tileLayout = new LinearLayout.LayoutParams(0, -2, 1);
            if (pair.getChildCount() == 1) tileLayout.leftMargin = dp(12);
            pair.addView(tile, tileLayout);
        }
        if (pair != null && pair.getChildCount() == 1) {
            LinearLayout.LayoutParams spacer = new LinearLayout.LayoutParams(0, 1, 1);
            spacer.leftMargin = dp(12);
            pair.addView(new View(this), spacer);
        }
    }

    private Bitmap cardCover(File picture, Epub book) {
        Bitmap bitmap = picture.isFile() ? BitmapFactory.decodeFile(picture.getPath()) : null;
        return bitmap == null ? coverImage(book) : bitmap;
    }

    private void compactCard(String title, String author, String tags, File picture, Epub book,
                             Runnable open, View.OnClickListener options) {
        LinearLayout card = row();
        card.setMinimumHeight(dp(100));
        card.setPadding(dp(10), dp(8), 0, dp(8));
        tappable(card, palette.tile, 8, open);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(LIBRARY_CARD_GAP);
        results.addView(card, layout);

        Bitmap bitmap = cardCover(picture, book);
        if (bitmap != null) {
            ImageView image = new ImageView(this);
            image.setImageBitmap(bitmap);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackground(surface(palette.card, 8));
            image.setClipToOutline(true);
            LinearLayout.LayoutParams imageLayout = new LinearLayout.LayoutParams(dp(74), dp(78));
            imageLayout.gravity = Gravity.CENTER_VERTICAL;
            imageLayout.rightMargin = dp(10);
            card.addView(image, imageLayout);
        }

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLayout = new LinearLayout.LayoutParams(0, -2, 1);
        textLayout.gravity = Gravity.CENTER_VERTICAL;
        card.addView(text, textLayout);
        text.addView(previewLine(title, 14, 2, palette.text));
        if (!author.isEmpty()) text.addView(previewLine(author, 13, 1, palette.secondary));
        String tagPreview = plain(tags).replaceAll("\\s*\\n\\s*", " · ");
        if (!tagPreview.isEmpty()) {
            TextView tagLine = previewLine(tagPreview, 11, 3, palette.accent);
            tagLine.setPadding(0, dp(4), 0, 0);
            text.addView(tagLine);
        }
        Button menu = toolbarIcon("⋮", "Options for " + title, options);
        card.addView(menu, new LinearLayout.LayoutParams(dp(48), dp(48)));
    }

    private TextView previewLine(String value, int size, int lines, int color) {
        TextView line = label(value, size, false);
        line.setTypeface(Typeface.MONOSPACE);
        line.setTextColor(color);
        line.setMaxLines(lines);
        line.setEllipsize(TextUtils.TruncateAt.END);
        return line;
    }

    private void card(String title, String detail, String tags, String summary, File picture, Epub book,
                      Runnable open, View.OnClickListener options) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(8), dp(8), dp(10));
        GradientDrawable shape = surface(palette.card, 9);
        shape.setStroke(dp(1), palette.border);
        card.setBackground(shape);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(LIBRARY_CARD_GAP);
        results.addView(card, layout);
        LinearLayout header = row();
        card.addView(header);
        Bitmap bitmap = cardCover(picture, book);
        if (bitmap != null) {
            ImageView image = new ImageView(this);
            image.setImageBitmap(bitmap);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setOnClickListener(view -> open.run());
            LinearLayout.LayoutParams imageLayout = new LinearLayout.LayoutParams(dp(68), dp(82));
            imageLayout.setMargins(0, 0, dp(12), 0);
            header.addView(image, imageLayout);
        }
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(0, dp(4), 0, dp(4));
        titles.addView(label(title, 15, true));
        if (!detail.isEmpty()) titles.addView(label(detail, 14, false));
        titles.setOnClickListener(view -> open.run());
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        Button more = toolbarIcon("⋮", "Options for " + title, options);
        header.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        if (!tags.isEmpty()) {
            TextView tagLine = label(tags, 14, false);
            tagLine.setTextColor(palette.accent);
            tagLine.setPadding(0, dp(6), 0, dp(2));
            card.addView(tagLine);
        }
        if (!summary.isEmpty()) {
            TextView description = label(plain(summary), 15, true);
            description.setPadding(0, dp(5), 0, 0);
            description.setOnClickListener(view -> open.run());
            card.addView(description);
        }
    }

    private static String tagPreview(String markup) {
        ArrayList<String> tags = new ArrayList<>();
        Matcher link = TAG_LINK.matcher(markup);
        while (link.find() && tags.size() < 11) {
            String tag = plain(link.group(1));
            if (!tag.isEmpty()) tags.add(tag);
        }
        if (tags.isEmpty()) {
            for (String entry : plain(markup).split("[,\\n]")) {
                String tag = entry.trim();
                if (!tag.isEmpty()) tags.add(tag);
                if (tags.size() == 11) break;
            }
        }
        int visible = Math.min(10, tags.size());
        return TextUtils.join(", ", tags.subList(0, visible)) + (tags.size() > visible ? " ..." : "");
    }

    private static String plain(String html) {
        return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().trim();
    }

    private static String asHtml(String text) {
        return TextUtils.htmlEncode(text).replace("\n", "<br>");
    }

    private Set<String> entryIds() {
        Set<String> ids = new HashSet<>(books.keySet());
        for (String key : state.getAll().keySet()) {
            if (key.startsWith("manual:")) ids.add(key.substring(7));
        }
        return ids;
    }

    private JSONObject manualCard(String id) {
        try {
            return new JSONObject(state.getString("manual:" + id, "{}"));
        } catch (Exception error) {
            return new JSONObject();
        }
    }

    private String bookTitle(String id) {
        Epub book = books.get(id);
        String title = book == null ? manualCard(id).optString("title") : state.getString("title:" + id, book.title);
        return title.isEmpty() ? "Untitled Fic" : title;
    }

    private String editedMarkup(String id, String field, String fallback) {
        String override = state.getString(field + ":" + id, null);
        return override == null ? fallback : asHtml(override);
    }

    private Epub writtenBook(JSONObject fic) {
        JSONArray chapters = fic.optJSONArray("chapters");
        if (chapters == null || chapters.length() == 0) return null;
        ArrayList<String> names = new ArrayList<>();
        ArrayList<String> pages = new ArrayList<>();
        for (int index = 0; index < chapters.length(); index++) {
            JSONObject chapter = chapters.optJSONObject(index);
            if (chapter == null) continue;
            names.add(asHtml(chapter.optString("title")));
            pages.add(chapterMarkup(chapter));
        }
        if (pages.isEmpty()) return null;
        return new Epub(fic.optString("title"), fic.optString("author"), asHtml(fic.optString("tags")),
                asHtml(fic.optString("summary")), names, pages);
    }

    private String chapterMarkup(JSONObject chapter) {
        String notes = chapter.optString("notes");
        String noteMarkup = notes.trim().isEmpty() ? "" : "<aside style=\"margin-bottom:1em;text-align:center\"><em>"
                + asHtml(notes) + "</em></aside>";
        return "<!doctype html><html><head><meta charset=\"utf-8\"></head><body>"
                + noteMarkup + asHtml(chapter.optString("story")) + "</body></html>";
    }

    private JSONObject importedChapterEdit(String id, int index) {
        try {
            return new JSONObject(state.getString("chapterEdit:" + id + ":" + index, "{}"));
        } catch (org.json.JSONException error) {
            return new JSONObject();
        }
    }

    private void editFicStory(String id) {
        Epub book = books.get(id);
        if (book == null) {
            editStoryChapter(id, 0);
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(themedContext()).setTitle("Edit Story");
        ArrayAdapter<String> rows = new ArrayAdapter<>(builder.getContext(), R.layout.chapter_picker_row,
                chapterLabels(id, book));
        builder.setAdapter(rows, (closed, index) -> editStoryChapter(id, index)).setNegativeButton("Cancel", null);
        if (book.file == null) {
            builder.setNeutralButton("Add Chapter", (closed, which) -> editStoryChapter(id, book.chapters.size()));
        }
        AlertDialog picker = builder.show();
        if (id.equals(active)) picker.getListView().setSelection(chapter);
    }

    private void editStoryChapter(String id, int index) {
        Epub book = books.get(id);
        if (book == null || book.file == null) {
            JSONObject fic = manualCard(id);
            JSONArray chapters = fic.optJSONArray("chapters");
            if (chapters == null) chapters = new JSONArray();
            JSONObject current = chapters.optJSONObject(index);
            showChapterEditor(id, index, current == null ? new JSONObject() : current, fic, chapters);
            return;
        }
        LinearLayout sourcePage = page;
        worker.execute(() -> {
            try {
                JSONObject current = importedChapterEdit(id, index);
                if (!current.has("title")) current.put("title", plain(book.chapterNames.get(index)));
                if (!current.has("story")) {
                    current.put("story", plain(ReaderPage.editableStory(book.readPage(book.chapters.get(index)))));
                }
                runOnUiThread(() -> {
                    if (!isDestroyed() && page == sourcePage) showChapterEditor(id, index, current, null, null);
                });
            } catch (Exception error) {
                runOnUiThread(() -> { if (!isDestroyed()) notifyUser("Could not load the chapter."); });
            }
        });
    }

    private void showChapterEditor(String id, int index, JSONObject current, JSONObject fic, JSONArray chapters) {
        if (editorReturnPage != null) return;
        savePosition();
        editorReturnPage = page;
        startPage();
        page.setFocusableInTouchMode(true);

        LinearLayout toolbar = row();
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(toolbar);
        addToolbarIcon(toolbar, "←", "Back from chapter editor", view -> closeChapterEditor());
        TextView heading = label("Edit Chapter " + (index + 1), 16, false);
        heading.setGravity(Gravity.CENTER);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout document = new LinearLayout(this);
        document.setOrientation(LinearLayout.VERTICAL);
        document.setPadding(dp(5), dp(12), dp(5), dp(22));
        scroll.addView(document);

        EditText title = chapterEditorField(document, "Chapter title", current.optString("title"), 19, Gravity.CENTER);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        int font = state.getInt("readerFont", 0);
        int size = ReaderPage.FONT_SIZES[state.getInt("readerFontSize", 3)];
        Typeface bodyFont = Typeface.create(ReaderPage.FONT_FAMILIES[font], Typeface.NORMAL);
        EditText notes = chapterEditorField(document, "Author notes", current.optString("notes"), size, Gravity.CENTER);
        notes.setTypeface(bodyFont, Typeface.ITALIC);
        EditText story = chapterEditorField(document, "Story", current.optString("story"), size, Gravity.TOP | Gravity.START);
        story.setTypeface(bodyFont);
        story.setLineSpacing(0, 1.55f);
        story.setMinLines(6);
        page.requestFocus();

        Button save = actionButton("Save", () -> saveStoryChapter(id, index, current, fic, chapters, title, story, notes));
        toolbar.addView(save, new LinearLayout.LayoutParams(dp(64), dp(48)));
    }

    private EditText chapterEditorField(LinearLayout document, String hint, String value, int size, int gravity) {
        EditText field = new EditText(themedContext());
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setHint(hint);
        field.setText(value);
        field.setTextSize(size);
        field.setTextColor(palette.text);
        field.setHintTextColor(palette.secondary);
        field.setGravity(gravity);
        field.setBackground(null);
        field.setPadding(0, dp(8), 0, dp(8));
        document.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
    }

    private void closeChapterEditor() {
        hideEditorKeyboard();
        LinearLayout previous = editorReturnPage;
        editorReturnPage = null;
        if (active == null && detailsId == null) {
            showLibrary();
        } else {
            page = previous;
            setContentView(page);
        }
    }

    private void hideEditorKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(page.getWindowToken(), 0);
    }

    private void saveStoryChapter(String id, int index, JSONObject current, JSONObject fic, JSONArray chapters,
                                  EditText title, EditText story, EditText notes) {
        String name = title.getText().toString().trim();
        String body = story.getText().toString();
        String noteText = notes.getText().toString();
        if (fic != null && index == chapters.length() && body.trim().isEmpty()
                && name.isEmpty() && noteText.trim().isEmpty()) {
            story.setError("Enter a title, story, or note");
            story.requestFocus();
            return;
        }
        try {
            SharedPreferences.Editor edit = state.edit();
            JSONObject edited = new JSONObject().put("title", name);
            if (fic != null) {
                edited.put("story", body).put("notes", noteText);
                chapters.put(index, edited);
                fic.put("chapters", chapters);
                edit.putString("manual:" + id, fic.toString());
                refreshWrittenBook(id, fic);
            } else {
                JSONObject previous = importedChapterEdit(id, index);
                if (previous.has("story") || !body.equals(current.optString("story"))
                        || !noteText.equals(current.optString("notes"))) {
                    edited.put("story", body).put("notes", noteText);
                }
                edit.putString("chapterEdit:" + id + ":" + index, edited.toString());
            }
            edit.apply();
            hideEditorKeyboard();
            editorReturnPage = null;
            openBook(id);
            if (chapter != index) loadChapter(index, null, 0);
        } catch (org.json.JSONException error) {
            notifyUser("Could not save chapter.");
        }
    }

    private boolean refreshWrittenBook(String id, JSONObject fic) {
        Epub written = writtenBook(fic);
        if (written == null) return false;
        books.put(id, written);
        return true;
    }

    private void editFicCard(String existingId) {
        Epub entry = existingId == null ? null : books.get(existingId);
        Epub book = entry != null && entry.file != null ? entry : null;
        JSONObject saved = existingId == null || book != null ? new JSONObject() : manualCard(existingId);
        String destination = folder;
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = dialogForm();
        scroll.addView(form);
        EditText title = cardField(form, "Title", book == null ? saved.optString("title") : bookTitle(existingId), true);
        EditText author = cardField(form, "Author", book == null ? saved.optString("author")
                : state.getString("author:" + existingId, book.author), true);
        EditText tags = cardField(form, "Tags", book == null ? saved.optString("tags")
                : state.getString("tags:" + existingId, plain(book.tags)), false);
        EditText summary = cardField(form, "Description", book == null ? saved.optString("summary")
                : state.getString("summary:" + existingId, plain(book.summary)), false);
        AlertDialog dialog = new AlertDialog.Builder(themedContext())
                .setTitle(existingId == null ? "New Fic" : "Edit Fic").setView(scroll)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = title.getText().toString().trim();
            try {
                String id = existingId == null ? UUID.randomUUID().toString() : existingId;
                String byline = author.getText().toString().trim();
                String tagText = tags.getText().toString().trim();
                String description = summary.getText().toString().trim();
                SharedPreferences.Editor edit = state.edit();
                if (book == null) {
                    saved.put("title", name).put("author", byline)
                            .put("tags", tagText).put("summary", description);
                    edit.putString("manual:" + id, saved.toString());
                    refreshWrittenBook(id, saved);
                    if (existingId == null) edit.putString("folder:" + id, destination);
                } else {
                    edit.putString("title:" + id, name).putString("author:" + id, byline)
                            .putString("tags:" + id, tagText).putString("summary:" + id, description);
                }
                edit.apply();
                dialog.dismiss();
                if (id.equals(active)) openBook(id);
                else if (id.equals(detailsId)) showFicDetails(id);
                else showLibrary();
            } catch (Exception error) {
                notifyUser("Could not save card.");
            }
        }));
        dialog.show();
    }

    private LinearLayout dialogForm() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), dp(12));
        return form;
    }

    private EditText cardField(LinearLayout form, String field, String value, boolean singleLine) {
        EditText input = new EditText(themedContext());
        input.setSingleLine(singleLine);
        if (!singleLine) input.setMaxLines(6);
        input.setHint(field);
        input.setText(value);
        input.setTextColor(palette.text);
        input.setHintTextColor(palette.secondary);
        input.setTextSize(16);
        input.setMinHeight(dp(48));
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable focused = surface(palette.tile, 9);
        focused.setStroke(dp(2), palette.accent);
        GradientDrawable resting = surface(palette.card, 9);
        resting.setStroke(dp(1), palette.border);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, focused);
        background.addState(new int[0], resting);
        input.setBackground(background);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        if (form.getChildCount() > 0) layout.topMargin = dp(10);
        form.addView(input, layout);
        return input;
    }

    private File entryImage(String id) {
        return new File(getFilesDir(), "picture-" + id + ".jpg");
    }

    private Bitmap coverImage(Epub book) {
        if (book == null || book.cover == null) return null;
        try (ZipFile zip = new ZipFile(book.file)) {
            byte[] bytes = Epub.read(zip, book.cover, Epub.RESOURCE_LIMIT);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            sampleImage(options, 192);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (Exception error) {
            return null;
        }
    }

    private static void sampleImage(BitmapFactory.Options options, int limit) {
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > limit) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
    }

    private void pickPicture(String id) {
        pictureEntry = id;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("image/*");
        startActivityForResult(picker, PICK_PICTURE);
    }

    private void savePicture(String id, Uri uri) {
        AtomicFile image = new AtomicFile(entryImage(id));
        FileOutputStream stream = null;
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(input, null, options);
            }
            sampleImage(options, 768);
            Bitmap bitmap;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                bitmap = BitmapFactory.decodeStream(input, null, options);
            }
            if (bitmap == null) throw new IllegalArgumentException("Invalid picture");
            stream = image.startWrite();
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream)) throw new IllegalStateException();
            image.finishWrite(stream);
            runOnUiThread(() -> {
                if (!isDestroyed() && active == null) refreshFicCards();
            });
        } catch (Exception error) {
            if (stream != null) image.failWrite(stream);
            runOnUiThread(() -> { if (!isDestroyed()) notifyUser("Could not save this picture."); });
        }
    }

    private String folderName(String id) {
        return state.getString("name:" + id, "Folder");
    }

    private ArrayList<String> children(String parent) {
        ArrayList<String> ids = new ArrayList<>();
        for (String key : state.getAll().keySet()) {
            if (key.startsWith("parent:") && parent.equals(state.getString(key, ""))) ids.add(key.substring(7));
        }
        ids.sort(Comparator.comparing(this::folderName, String.CASE_INSENSITIVE_ORDER));
        return ids;
    }

    private void addFolder() {
        String parent = folder;
        // One ID per dialog, so a repeated callback cannot create another folder.
        String id = UUID.randomUUID().toString();
        promptFolderName("New folder", "", name -> {
            if (state.contains("parent:" + id)) return;
            state.edit().putString("name:" + id, name).putString("parent:" + id, parent).apply();
            query = "";
            showLibrary();
        });
    }

    private void folderOptions(String id) {
        boolean empty = !loadingLibrary && children(id).isEmpty() && !entryIds().stream()
                .anyMatch(book -> id.equals(state.getString("folder:" + book, "")));
        ArrayList<String> items = new ArrayList<>();
        items.add("Rename");
        items.add("Choose picture");
        if (entryImage(id).exists()) items.add("Remove picture");
        if (empty) items.add("Delete empty folder");
        new AlertDialog.Builder(themedContext()).setTitle(folderName(id)).setItems(items.toArray(new String[0]), (dialog, index) -> {
            switch (items.get(index)) {
                case "Rename":
                    promptFolderName("Rename folder", folderName(id), name -> {
                        state.edit().putString("name:" + id, name).apply();
                        fillResults();
                    });
                    break;
                case "Choose picture":
                    pickPicture(id);
                    break;
                case "Remove picture":
                    new AtomicFile(entryImage(id)).delete();
                    fillResults();
                    break;
                case "Delete empty folder":
                    confirm("Delete empty folder?", () -> {
                        new AtomicFile(entryImage(id)).delete();
                        state.edit().remove("name:" + id).remove("parent:" + id).apply();
                        fillResults();
                    });
                    break;
                default:
                    break;
            }
        }).show();
    }

    private void bookOptions(String id, View anchor) {
        boolean starred = state.getBoolean("favorite:" + id, false);
        boolean manual = state.contains("manual:" + id);
        PopupMenu popup = new PopupMenu(themedContext(), anchor, Gravity.END);
        if (id.equals(detailsId)) popup.getMenu().add(0, 1, 0, "Edit details");
        popup.getMenu().add(0, 8, 0, "Edit story");
        if (!id.equals(detailsId)) popup.getMenu().add(0, 2, 1, "Details");
        popup.getMenu().add(0, 3, 2, starred ? "Remove favorite" : "Add to favorites");
        popup.getMenu().add(0, 4, 3, "Move to folder");
        popup.getMenu().add(0, 5, 4, "Choose picture");
        if (entryImage(id).exists()) popup.getMenu().add(0, 6, 5, "Remove picture");
        popup.getMenu().add(0, 7, 6, "Remove from library");
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    editFicCard(id);
                    break;
                case 8:
                    editFicStory(id);
                    break;
                case 2:
                    showFicDetails(id);
                    break;
                case 3:
                    state.edit().putBoolean("favorite:" + id, !starred).apply();
                    refreshFicCards();
                    break;
                case 4:
                    chooseFolder(id, "");
                    break;
                case 5:
                    pickPicture(id);
                    break;
                case 6:
                    new AtomicFile(entryImage(id)).delete();
                    refreshFicCards();
                    break;
                case 7:
                    confirm(manual && !books.containsKey(id) ? "Remove this card?" : "Remove this fic and its bookmarks?",
                            () -> removeEntry(id));
                    break;
                default:
                    return false;
            }
            return true;
        });
        popup.show();
    }

    private void refreshFicCards() {
        if (detailsId == null) fillResults();
        else showFicDetails(detailsId);
    }

    private void showFicDetails(String id) {
        savePosition();
        releaseReader();
        active = null;
        detailsId = id;
        startPage();

        LinearLayout toolbar = row();
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(toolbar);
        addToolbarIcon(toolbar, "←", "Back to library", view -> showLibrary());
        toolbar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        addToolbarIcon(toolbar, "⋮", "Fic options", view -> bookOptions(id, view));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToOutline(true);
        scroll.setBackground(surface(palette.card, 8));
        LinearLayout.LayoutParams cardLayout = new LinearLayout.LayoutParams(-1, 0, 1);
        cardLayout.setMargins(dp(7), dp(10), dp(7), dp(12));
        page.addView(scroll, cardLayout);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(18), dp(12), dp(18));
        scroll.addView(content);

        Epub book = books.get(id);
        Bitmap cover = cardCover(entryImage(id), book);
        if (cover != null || book != null) {
            LinearLayout top = row();
            content.addView(top);
            if (cover != null) {
                ImageView image = new ImageView(this);
                image.setImageBitmap(cover);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setBackground(surface(palette.tile, 8));
                image.setClipToOutline(true);
                LinearLayout.LayoutParams coverLayout = new LinearLayout.LayoutParams(dp(98), dp(102));
                coverLayout.rightMargin = dp(12);
                top.addView(image, coverLayout);
            }
            if (book != null) {
                String count = getResources().getQuantityString(R.plurals.fic_chapter_count,
                        book.chapters.size(), book.chapters.size());
                TextView chapters = label(count, 13, false);
                chapters.setTextColor(palette.secondary);
                top.addView(chapters, new LinearLayout.LayoutParams(0, -2, 1));
            }
        }

        TextView title = label(bookTitle(id), 18, false);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(0, dp(14), 0, dp(4));
        content.addView(title);

        JSONObject manual = book == null ? manualCard(id) : null;
        String author = book == null ? manual.optString("author") : state.getString("author:" + id, book.author);
        String tags = book == null ? manual.optString("tags") : state.getString("tags:" + id, plain(book.tags));
        String summary = book == null ? manual.optString("summary") : state.getString("summary:" + id, plain(book.summary));
        if (!author.isEmpty()) content.addView(label(author, 14, false));
        if (!tags.isEmpty()) {
            TextView tagList = label(tags, 13, false);
            tagList.setTextColor(palette.accent);
            tagList.setPadding(0, dp(14), 0, 0);
            content.addView(tagList);
        }
        if (!summary.isEmpty()) {
            TextView description = label(summary, 14, true);
            description.setPadding(0, dp(14), 0, 0);
            content.addView(description);
        }
    }

    private void chooseFolder(String book, String destination) {
        ArrayList<String> folders = children(destination);
        String[] names = new String[folders.size() + 1];
        names[0] = destination.isEmpty() ? "Move to library root" : "Move here";
        for (int index = 0; index < folders.size(); index++) names[index + 1] = folderName(folders.get(index));
        AlertDialog.Builder picker = new AlertDialog.Builder(themedContext())
                .setTitle(destination.isEmpty() ? "Choose folder" : folderName(destination))
                .setItems(names, (dialog, index) -> {
                    if (index == 0) {
                        state.edit().putString("folder:" + book, destination).apply();
                        refreshFicCards();
                    } else chooseFolder(book, folders.get(index - 1));
                });
        if (!destination.isEmpty()) picker.setNeutralButton("Up", (dialog, index) ->
                chooseFolder(book, state.getString("parent:" + destination, "")));
        picker.setNegativeButton("Cancel", null).show();
    }

    private void removeEntry(String id) {
        Epub book = books.get(id);
        if (book != null && book.file != null && !book.file.delete()) {
            notifyUser("Could not remove the stored EPUB.");
            return;
        }
        books.remove(id);
        new AtomicFile(entryImage(id)).delete();
        SharedPreferences.Editor edit = state.edit().remove("manual:" + id)
                .remove("folder:" + id).remove("favorite:" + id)
                .remove("chapter:" + id).remove("scroll:" + id).remove("bookmarks:" + id)
                .remove("anchor:" + id).remove("filename:" + id).remove("title:" + id)
                .remove("author:" + id).remove("tags:" + id).remove("summary:" + id);
        if (id.equals(state.getString("last", ""))) edit.remove("last");
        if (book != null && book.file != null) {
            for (int index = 0; index < book.chapters.size(); index++) {
                edit.remove("chapterEdit:" + id + ":" + index);
            }
        }
        edit.apply();
        showLibrary();
    }

    private interface NameAction { void accept(String name); }

    private void promptFolderName(String title, String current, NameAction action) {
        if (folderNameDialog != null) return;
        LinearLayout form = dialogForm();
        EditText input = cardField(form, "Folder name", current, true);
        AlertDialog dialog = new AlertDialog.Builder(themedContext()).setTitle(title).setView(form)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        folderNameDialog = dialog;
        dialog.setOnDismissListener(closed -> folderNameDialog = null);
        dialog.setOnShowListener(unused -> {
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            save.setOnClickListener(view -> {
                if (folderNameDialog != dialog || !dialog.isShowing() || !save.isEnabled()) return;
                String name = input.getText().toString().trim();
                if (name.isEmpty()) {
                    input.setError("Enter a name");
                    return;
                }
                save.setEnabled(false);
                action.accept(name);
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    private void confirm(String title, Runnable action) {
        new AlertDialog.Builder(themedContext()).setTitle(title).setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dialog, index) -> action.run()).show();
    }

    private void notifyUser(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private void pickBook() {
        if (importing) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("*/*");
        startActivityForResult(picker, PICK_FIC);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_PICTURE) {
            String id = pictureEntry;
            pictureEntry = null;
            if (result == RESULT_OK && id != null && data != null && data.getData() != null) {
                Uri uri = data.getData();
                worker.execute(() -> savePicture(id, uri));
            }
            return;
        }
        if (request != PICK_FIC || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String destination = folder;
        importing = true;
        showLibrary();
        worker.execute(() -> importBook(uri, destination));
    }

    private void importBook(Uri uri, String destination) {
        String id = UUID.randomUUID().toString();
        File temporary = null;
        File packaged = null;
        File output = new File(storage, id + ".epub");
        try {
            temporary = File.createTempFile("import-", ".tmp", getCacheDir());
            try (InputStream input = getContentResolver().openInputStream(uri);
                 FileOutputStream stream = new FileOutputStream(temporary)) {
                if (input == null) throw new IllegalArgumentException("Missing file");
                byte[] bytes = new byte[16384];
                long size = 0;
                int count;
                while ((count = input.read(bytes)) != -1) {
                    size += count;
                    if (size > IMPORT_LIMIT) throw new IllegalArgumentException("File too large");
                    stream.write(bytes, 0, count);
                }
            }
            String filename = "";
            try (Cursor cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) filename = cursor.getString(0);
            } catch (Exception ignored) {
                // Some document providers only expose the file stream.
            }
            String extension = filename.toLowerCase(Locale.ROOT);
            boolean html = extension.endsWith(".html") || extension.endsWith(".htm")
                    || extension.endsWith(".xhtml") || "text/html".equals(getContentResolver().getType(uri))
                    || "application/xhtml+xml".equals(getContentResolver().getType(uri));
            File bookFile = temporary;
            if (html) {
                packaged = File.createTempFile("html-import-", ".tmp", getCacheDir());
                HtmlImport.packageBook(temporary, packaged, filename);
                bookFile = packaged;
            }
            new Epub(bookFile);
            if (!bookFile.renameTo(output)) throw new IllegalStateException("Could not save fic");
            Epub imported = new Epub(output);
            state.edit().putString("folder:" + id, destination).putString("filename:" + id, filename).apply();
            runOnUiThread(() -> finishImport(id, imported));
        } catch (Exception error) {
            output.delete();
            runOnUiThread(() -> finishImport(id, null));
        } finally {
            if (temporary != null) temporary.delete();
            if (packaged != null) packaged.delete();
        }
    }

    private void finishImport(String id, Epub imported) {
        if (isDestroyed()) return;
        importing = false;
        if (imported != null) books.put(id, imported);
        if (active == null && detailsId == null && editorReturnPage == null) showLibrary();
        notifyUser(imported == null ? "Could not import this file. Choose an EPUB or an AO3 HTML download." : "Imported " + imported.title);
    }

    private void openBook(String id) {
        Epub book = books.get(id);
        if (book == null) return;
        savePosition();
        releaseReader();
        active = id;
        detailsId = null;
        state.edit().putString("last", id).apply();
        startPage();

        TextView title = addReaderHeader(id, book);
        reader = new WebView(themedContext());
        reader.setBackgroundColor(palette.background);
        reader.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            int visibility = y > dp(8) ? View.GONE : View.VISIBLE;
            if (title.getVisibility() != visibility) title.setVisibility(visibility);
        });
        if (Build.VERSION.SDK_INT >= 33) {
            reader.getSettings().setAlgorithmicDarkeningAllowed(palette == Palette.DARK);
        } else if (Build.VERSION.SDK_INT >= 29) {
            reader.getSettings().setForceDark(palette == Palette.DARK
                    ? android.webkit.WebSettings.FORCE_DARK_ON : android.webkit.WebSettings.FORCE_DARK_OFF);
        }
        reader.getSettings().setAllowFileAccess(false);
        reader.getSettings().setAllowContentAccess(false);
        reader.getSettings().setJavaScriptEnabled(false);
        reader.getSettings().setBlockNetworkLoads(true);
        reader.getSettings().setDefaultFontSize(19);
        reader.getSettings().setBuiltInZoomControls(true);
        reader.getSettings().setDisplayZoomControls(false);
        int font = state.getInt("readerFont", 0);
        int fontSize = state.getInt("readerFontSize", 3);
        reader.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (!"https".equals(uri.getScheme()) || !BOOK_HOST.equals(uri.getHost())
                        || uri.getPath() == null || uri.getPath().length() < 2) return denied();
                String path = uri.getPath().substring(1);
                String type = book.media.get(path);
                if (type == null) return denied();
                if ("application/xhtml+xml".equals(type)) type = "text/html";
                try {
                    int pageIndex = book.chapters.indexOf(path);
                    JSONObject edited = book.file != null && pageIndex >= 0
                            ? importedChapterEdit(id, pageIndex) : null;
                    byte[] data = edited != null && edited.has("story")
                            ? chapterMarkup(edited).getBytes(java.nio.charset.StandardCharsets.UTF_8)
                            : book.readPage(path);
                    if ("text/html".equals(type)) data = ReaderPage.render(data, font, fontSize);
                    Map<String, String> headers = Collections.singletonMap("Content-Security-Policy",
                            "default-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; font-src 'self'; base-uri 'none'; form-action 'none'");
                    String encoding = type.startsWith("text/") ? "UTF-8" : null;
                    return new WebResourceResponse(type, encoding, 200, "OK", headers,
                            new ByteArrayInputStream(data));
                } catch (Exception error) {
                    return denied();
                }
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (!request.isForMainFrame() || !"https".equals(uri.getScheme())
                        || !BOOK_HOST.equals(uri.getHost()) || uri.getPath() == null
                        || uri.getPath().length() < 2) return true;
                String path = uri.getPath().substring(1);
                int target = book.chapters.indexOf(path);
                if (target < 0) return true;
                target = book.chapterForFragment(target, uri.getFragment());
                if (target == chapter && uri.getFragment() != null) return false;
                loadChapter(target, uri.getFragment(), 0);
                return true;
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (view != reader || !url.equals(view.getUrl())) return;
                int offset = pendingScroll == null ? 0 : pendingScroll;
                pendingScroll = null;
                if (offset <= 0) loading = false;
                if (offset > 0) view.postVisualStateCallback(0, new WebView.VisualStateCallback() {
                    @Override public void onComplete(long requestId) {
                        if (view == reader && url.equals(view.getUrl())) {
                            view.scrollTo(0, offset);
                            loading = false;
                        }
                    }
                });
            }
        });
        LinearLayout.LayoutParams readerLayout = new LinearLayout.LayoutParams(-1, 0, 1);
        readerLayout.topMargin = dp(12);
        page.addView(reader, readerLayout);
        loadChapter(Math.min(state.getInt("chapter:" + id, 0), book.chapters.size() - 1),
                state.getString("anchor:" + id, null), state.getInt("scroll:" + id, 0));
    }

    private TextView addReaderHeader(String id, Epub book) {
        LinearLayout toolbar = row();
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(toolbar);
        addToolbarIcon(toolbar, "←", "Back to library", view -> showLibrary());
        toolbar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        ImageButton favorite = imageButton(R.drawable.ic_heart_outline, "Add to favorites", null);
        updateFavoriteButton(favorite, state.getBoolean("favorite:" + id, false));
        favorite.setOnClickListener(view -> {
            boolean starred = !state.getBoolean("favorite:" + id, false);
            state.edit().putBoolean("favorite:" + id, starred).apply();
            updateFavoriteButton(favorite, starred);
        });
        toolbar.addView(favorite, new LinearLayout.LayoutParams(dp(48), dp(48)));
        toolbar.addView(imageButton(R.drawable.ic_bookmark_outline, "Bookmarks", this::showBookmarks),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        addToolbarIcon(toolbar, "⋮", "Reading options", this::showReaderOptions);

        LinearLayout navigation = row();
        navigation.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams navigationLayout = new LinearLayout.LayoutParams(-1, -2);
        navigationLayout.topMargin = dp(8);
        page.addView(navigation, navigationLayout);
        addToolbarIcon(navigation, "‹", "Previous chapter", view -> step(-1));
        chapterPicker = actionButton("Chapter", () -> chooseChapter(id, book));
        LinearLayout.LayoutParams pickerLayout = new LinearLayout.LayoutParams(-2, -2);
        pickerLayout.gravity = Gravity.CENTER_VERTICAL;
        chapterPicker.setPadding(dp(12), dp(3), dp(12), dp(3));
        navigation.addView(chapterPicker, pickerLayout);
        addToolbarIcon(navigation, "›", "Next chapter", view -> step(1));

        TextView title = label(bookTitle(id), 19, false);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(8), dp(5), dp(8), dp(6));
        page.addView(title);
        return title;
    }

    private void updateFavoriteButton(ImageButton button, boolean starred) {
        button.setImageResource(starred ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline);
        button.setImageTintList(ColorStateList.valueOf(starred ? palette.accent : palette.text));
        button.setContentDescription(starred ? "Remove from favorites" : "Add to favorites");
    }

    private void addToolbarIcon(LinearLayout bar, String glyph, String description, View.OnClickListener action) {
        bar.addView(toolbarIcon(glyph, description, action), new LinearLayout.LayoutParams(dp(48), dp(48)));
    }

    private Button toolbarIcon(String glyph, String description, View.OnClickListener action) {
        Button icon = actionButton(glyph, action);
        icon.setTextSize("⋮".equals(glyph) ? 20 : 24);
        icon.setStateListAnimator(null);
        icon.setElevation(0);
        icon.setContentDescription(description);
        int ripple = (palette.accent & 0xffffff) | 0x22000000;
        icon.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), null,
                surface(palette.text, 8)));
        return icon;
    }

    private ImageButton imageButton(int resource, String description, Runnable action) {
        ImageButton button = new ImageButton(themedContext());
        button.setImageResource(resource);
        button.setImageTintList(ColorStateList.valueOf(palette.text));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setContentDescription(description);
        int ripple = (palette.accent & 0xffffff) | 0x22000000;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), null, surface(palette.text, 8)));
        if (action != null) button.setOnClickListener(view -> action.run());
        return button;
    }

    private void showReaderOptions(View anchor) {
        PopupMenu popup = new PopupMenu(themedContext(), anchor, Gravity.END);
        popup.getMenu().add("Edit story").setOnMenuItemClickListener(item -> {
            editFicStory(active);
            return true;
        });
        popup.getMenu().add("Appearance").setOnMenuItemClickListener(item -> {
            showReaderAppearance();
            return true;
        });
        popup.show();
    }

    private void showReaderAppearance() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(12));
        String[] sizes = new String[ReaderPage.FONT_SIZES.length];
        for (int index = 0; index < sizes.length; index++) {
            sizes[index] = Integer.toString(ReaderPage.FONT_SIZES[index]);
        }
        Spinner font = appearanceChoice(form, "Font style", ReaderPage.FONT_NAMES, state.getInt("readerFont", 0));
        Spinner size = appearanceChoice(form, "Font size", sizes, state.getInt("readerFontSize", 3));
        new AlertDialog.Builder(themedContext()).setTitle("Appearance").setView(form)
                .setNegativeButton("Cancel", null).setPositiveButton("Apply", (dialog, which) -> {
                    state.edit().putInt("readerFont", font.getSelectedItemPosition())
                            .putInt("readerFontSize", size.getSelectedItemPosition()).apply();
                    openBook(active);
                }).show();
    }

    private Spinner appearanceChoice(LinearLayout form, String title, String[] values, int selection) {
        TextView caption = label(title, 14, false);
        caption.setPadding(0, dp(8), 0, 0);
        form.addView(caption);
        Spinner choices = new Spinner(themedContext());
        choices.setId(View.generateViewId());
        caption.setLabelFor(choices.getId());
        ArrayAdapter<String> adapter = new ArrayAdapter<>(themedContext(), android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        choices.setAdapter(adapter);
        choices.setSelection(selection);
        form.addView(choices);
        return choices;
    }

    private static WebResourceResponse denied() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Unavailable",
                Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private void loadChapter(int index, String fragment, int scroll) {
        Epub book = books.get(active);
        chapter = index;
        pendingScroll = scroll;
        loading = true;
        chapterPicker.setText("Chapter " + (index + 1) + " / " + book.chapters.size());
        chapterPicker.setContentDescription("Choose chapter, " + (index + 1) + " of " + book.chapters.size());
        Uri.Builder url = new Uri.Builder().scheme("https").authority(BOOK_HOST)
                .path("/" + book.chapters.get(index));
        if (fragment != null) url.fragment(fragment);
        state.edit().putInt("chapter:" + active, index).putInt("scroll:" + active, scroll)
                .putString("anchor:" + active, fragment).apply();
        reader.loadUrl(url.build().toString());
    }

    private void step(int direction) {
        int target = chapter + direction;
        if (target < 0 || target >= books.get(active).chapters.size()) {
            notifyUser(direction < 0 ? "First section" : "Last section");
            return;
        }
        loadChapter(target, null, 0);
    }

    private String[] chapterLabels(String id, Epub book) {
        String[] names = new String[book.chapters.size()];
        for (int index = 0; index < names.length; index++) {
            String original = plain(book.chapterNames.get(index));
            String title = book.file == null ? original : importedChapterEdit(id, index).optString("title", original);
            if (title.isEmpty()) {
                names[index] = Integer.toString(index + 1);
            } else if (NUMBERED_CHAPTER.matcher(title).find()) {
                names[index] = title;
            } else {
                names[index] = (index + 1) + ". " + title;
            }
        }
        return names;
    }

    private void chooseChapter(String id, Epub book) {
        AlertDialog.Builder builder = new AlertDialog.Builder(themedContext());
        ArrayAdapter<String> rows = new ArrayAdapter<>(builder.getContext(), R.layout.chapter_picker_row, chapterLabels(id, book));
        AlertDialog picker = builder.setTitle("Chapters")
                .setAdapter(rows, (dialog, index) -> loadChapter(index, null, 0))
                .setNegativeButton("Cancel", null).show();
        picker.getListView().setSelection(chapter);
    }

    private void savePosition() {
        if (active != null && reader != null && !loading) {
            Uri url = reader.getUrl() == null ? null : Uri.parse(reader.getUrl());
            state.edit().putInt("chapter:" + active, chapter).putInt("scroll:" + active, reader.getScrollY())
                    .putString("anchor:" + active, url == null ? null : url.getFragment()).apply();
        }
    }

    private void releaseReader() {
        if (reader == null) return;
        ((ViewGroup) reader.getParent()).removeView(reader);
        reader.destroy();
        reader = null;
    }

    private JSONArray bookmarks(String id) {
        try {
            return new JSONArray(state.getString("bookmarks:" + id, "[]"));
        } catch (Exception error) {
            return new JSONArray();
        }
    }

    private void addBookmark() {
        String id = active;
        int section = chapter;
        int offset = reader.getScrollY();
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), 0, dp(20), 0);
        EditText name = new EditText(themedContext());
        name.setSingleLine(true);
        name.setHint("Bookmark name");
        form.addView(name);
        Spinner color = new Spinner(themedContext());
        ArrayAdapter<String> colors = new ArrayAdapter<>(themedContext(), android.R.layout.simple_spinner_item, COLOR_NAMES);
        colors.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        color.setAdapter(colors);
        form.addView(color);
        AlertDialog dialog = new AlertDialog.Builder(themedContext()).setTitle("Add bookmark").setView(form)
                .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String text = name.getText().toString().trim();
            if (text.isEmpty()) {
                name.setError("Enter a name");
                return;
            }
            try {
                JSONArray marks = bookmarks(id);
                marks.put(new JSONObject().put("name", text).put("chapter", section)
                        .put("scroll", offset).put("color", color.getSelectedItemPosition()));
                state.edit().putString("bookmarks:" + id, marks.toString()).apply();
                notifyUser("Bookmark saved");
                dialog.dismiss();
            } catch (Exception error) {
                notifyUser("Could not save bookmark.");
            }
        }));
        dialog.show();
    }

    private void showBookmarks() {
        String id = active;
        JSONArray marks = bookmarks(id);
        if (marks.length() == 0) {
            new AlertDialog.Builder(themedContext()).setTitle("Bookmarks").setMessage("No bookmarks for this fic yet.")
                    .setPositiveButton("Add bookmark", (dialog, which) -> addBookmark())
                    .setNegativeButton("Close", null).show();
            return;
        }
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), 0, dp(16), 0);
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(themedContext()).setTitle("Bookmarks").setView(scroll)
                .setPositiveButton("Add bookmark", (closed, which) -> addBookmark())
                .setNegativeButton("Close", null).create();
        for (int index = 0; index < marks.length(); index++) {
            JSONObject mark = marks.optJSONObject(index);
            if (mark == null) continue;
            int markIndex = index;
            int section = mark.optInt("chapter");
            int color = Math.max(0, Math.min(COLORS.length - 1, mark.optInt("color")));
            LinearLayout line = row();
            TextView name = label(mark.optString("name") + "\nSection " + (section + 1), 17, false);
            int[] bookmarkColors = palette == Palette.DARK ? DARK_BOOKMARK_COLORS : COLORS;
            name.setTextColor(bookmarkColors[color]);
            name.setPadding(0, dp(8), 0, dp(8));
            name.setOnClickListener(view -> {
                loadChapter(section, null, mark.optInt("scroll"));
                dialog.dismiss();
            });
            line.addView(name, new LinearLayout.LayoutParams(0, -2, 2));
            button(line, "Delete", () -> confirm("Delete this bookmark?", () -> {
                marks.remove(markIndex);
                state.edit().putString("bookmarks:" + id, marks.toString()).apply();
                dialog.dismiss();
                showBookmarks();
            }));
            list.addView(line);
        }
        dialog.show();
    }
}
