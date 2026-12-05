package dev.ficlibrary;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Html;
import android.util.AtomicFile;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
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
import java.util.zip.ZipFile;

public final class LibraryActivity extends Activity {
    private static final int PICK_FIC = 1;
    private static final int PICK_PICTURE = 2;
    private static final long IMPORT_LIMIT = 128L * 1024 * 1024;
    private static final int PAPER = 0xfffff8ef;
    private static final int INK = 0xff322323;
    private static final int WINE = 0xff842e42;
    private static final String BOOK_HOST = "book.invalid";
    private static final String[] COLOR_NAMES = {"Rose", "Gold", "Green", "Blue", "Purple"};
    private static final int[] COLORS = {0xff9d2345, 0xff825300, 0xff286244, 0xff255c94, 0xff70469a};

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, Epub> books = new HashMap<>();
    private SharedPreferences state;
    private File storage;
    private LinearLayout page;
    private LinearLayout results;
    private TextView position;
    private WebView reader;
    private String folder = "";
    private boolean favorites;
    private String active;
    private int chapter;
    private Integer pendingScroll;
    private boolean loading;
    private boolean importing;
    private boolean loadingLibrary = true;
    private String query = "";
    private String pictureEntry;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(WINE);
        getWindow().setNavigationBarColor(WINE);
        state = getSharedPreferences("library", MODE_PRIVATE);
        storage = new File(getFilesDir(), "books");
        storage.mkdirs();
        if (saved != null) {
            folder = saved.getString("folder", "");
            favorites = saved.getBoolean("favorites");
            query = saved.getString("query", "");
            pictureEntry = saved.getString("pictureEntry");
        }
        showLibrary();
        String reopen = saved == null ? null : saved.getString("active");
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
                else showLibrary();
                if (failed > 0) notifyUser("Some EPUBs could not be opened.");
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        savePosition();
        out.putString("active", active);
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
        if (active != null) showLibrary();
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
        page.setBackgroundColor(PAPER);
        setContentView(page);
    }

    private TextView label(String text, int size, boolean serif) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(INK);
        view.setTextSize(size);
        view.setTypeface(Typeface.create(serif ? "serif" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private LinearLayout row() {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        return line;
    }

    private void button(LinearLayout line, String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextColor(WINE);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setPadding(dp(5), 0, dp(5), 0);
        button.setOnClickListener(view -> action.run());
        line.addView(button, new LinearLayout.LayoutParams(0, dp(50), 1));
    }

    private void navigate(String destination, boolean showFavorites) {
        folder = destination;
        favorites = showFavorites;
        query = "";
        showLibrary();
    }

    private void showLibrary() {
        savePosition();
        releaseReader();
        active = null;
        startPage();
        page.addView(label(favorites ? "Favorites" : folder.isEmpty() ? "Fic Library" : folderName(folder), 31, true));
        LinearLayout actions = row();
        page.addView(actions);
        if (favorites || !folder.isEmpty()) button(actions, "Back", this::onBackPressed);
        else button(actions, "Favorites", () -> navigate(folder, true));
        if (!favorites) {
            button(actions, "New folder", this::addFolder);
            LinearLayout add = row();
            page.addView(add);
            button(add, importing ? "Importing…" : "Import fic", this::pickBook);
            button(add, "New card", () -> editManualCard(null));
        }

        String last = state.getString("last", "");
        if (books.containsKey(last)) {
            TextView resume = label("Continue reading\n" + bookTitle(last), 16, true);
            resume.setTextColor(Color.WHITE);
            resume.setPadding(dp(14), dp(10), dp(14), dp(10));
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(WINE);
            shape.setCornerRadius(dp(10));
            resume.setBackground(shape);
            resume.setOnClickListener(view -> openBook(last));
            page.addView(resume);
        }

        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(16);
        search.setHint(favorites ? "Search favorites" : "Search folders and fics");
        search.setText(query);
        page.addView(search);
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        ScrollView scroll = new ScrollView(this);
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(results);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                query = text.toString();
                fillResults();
            }
            @Override public void afterTextChanged(Editable edited) {}
        });
        fillResults();
    }

    private void fillResults() {
        results.removeAllViews();
        String filter = query.trim().toLowerCase(Locale.ROOT);
        if (!favorites) {
            ArrayList<String> folders = children(folder);
            if (!filter.isEmpty()) {
                folders.clear();
                for (String key : state.getAll().keySet()) {
                    if (key.startsWith("name:")) folders.add(key.substring(5));
                }
                folders.sort(Comparator.comparing(this::folderName, String.CASE_INSENSITIVE_ORDER));
            }
            for (String id : folders) {
                if (!folderName(id).toLowerCase(Locale.ROOT).contains(filter)) continue;
                card(folderName(id), "Folder", "", "", entryImage(id), null,
                        () -> navigate(id, false), () -> folderOptions(id));
            }
        }
        ArrayList<String> ids = new ArrayList<>(entryIds());
        ids.sort(Comparator.comparing(id -> bookTitle(id).toLowerCase(Locale.ROOT)));
        for (String id : ids) {
            Epub book = books.get(id);
            boolean starred = state.getBoolean("favorite:" + id, false);
            if (favorites && !starred) continue;
            if (!favorites && filter.isEmpty() && !folder.equals(state.getString("folder:" + id, ""))) continue;
            JSONObject manual = book == null ? manualCard(id) : null;
            String author = book == null ? manual.optString("author") : book.author;
            String searchable = bookTitle(id) + " " + author
                    + (book == null ? "" : " " + book.title + " " + state.getString("filename:" + id, ""));
            if (!searchable.toLowerCase(Locale.ROOT).contains(filter)) continue;
            String tags = book == null ? asHtml(manual.optString("tags")) : book.tags;
            String summary = book == null ? asHtml(manual.optString("summary")) : book.summary;
            Runnable open = book == null ? () -> editManualCard(id) : () -> openBook(id);
            card((starred ? "★  " : "") + bookTitle(id), author, tags, summary,
                    entryImage(id), book, open, () -> bookOptions(id));
        }
        if (results.getChildCount() == 0) {
            TextView empty = label(loadingLibrary ? "Loading library…" : !filter.isEmpty() ? "No matches." : favorites
                    ? "Favorite a fic from its options menu." : "Import an EPUB or HTML file, or create a folder.", 16, false);
            empty.setPadding(dp(3), dp(18), dp(3), 0);
            results.addView(empty);
        }
    }

    private void card(String title, String detail, String tags, String summary, File picture, Epub book,
                      Runnable open, Runnable options) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(8), dp(8), dp(10));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xfffffdf9);
        shape.setCornerRadius(dp(9));
        shape.setStroke(dp(1), 0xffe8d9cc);
        card.setBackground(shape);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(0, dp(6), 0, dp(4));
        results.addView(card, layout);
        LinearLayout header = row();
        card.addView(header);
        Bitmap bitmap = picture != null && picture.isFile() ? BitmapFactory.decodeFile(picture.getPath()) : null;
        if (bitmap == null) bitmap = coverImage(book);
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
        titles.addView(label(title, 20, true));
        if (!detail.isEmpty()) titles.addView(label(detail, 14, false));
        titles.setOnClickListener(view -> open.run());
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        Button more = new Button(this);
        more.setText("⋮");
        more.setContentDescription("Options for " + title);
        more.setMinWidth(0);
        more.setOnClickListener(view -> options.run());
        header.addView(more, new LinearLayout.LayoutParams(dp(46), dp(48)));
        if (!tags.isEmpty()) {
            TextView tagLine = label(plain(tags), 14, false);
            tagLine.setTextColor(WINE);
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
        return book == null ? manualCard(id).optString("title", "Untitled")
                : state.getString("title:" + id, book.title);
    }

    private void editManualCard(String existingId) {
        JSONObject saved = existingId == null ? new JSONObject() : manualCard(existingId);
        String destination = folder;
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), 0, dp(20), dp(8));
        scroll.addView(form);
        EditText title = cardField(form, "Title", saved.optString("title"), true);
        EditText author = cardField(form, "Author", saved.optString("author"), true);
        EditText tags = cardField(form, "Tags", saved.optString("tags"), false);
        EditText summary = cardField(form, "Description", saved.optString("summary"), false);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(existingId == null ? "New card" : "Edit card").setView(scroll)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = title.getText().toString().trim();
            if (name.isEmpty()) {
                title.setError("Enter a title");
                return;
            }
            try {
                String id = existingId == null ? UUID.randomUUID().toString() : existingId;
                JSONObject card = new JSONObject().put("title", name)
                        .put("author", author.getText().toString().trim())
                        .put("tags", tags.getText().toString().trim())
                        .put("summary", summary.getText().toString().trim());
                SharedPreferences.Editor edit = state.edit().putString("manual:" + id, card.toString());
                if (existingId == null) edit.putString("folder:" + id, destination);
                edit.apply();
                dialog.dismiss();
                fillResults();
            } catch (Exception error) {
                notifyUser("Could not save card.");
            }
        }));
        dialog.show();
    }

    private EditText cardField(LinearLayout form, String field, String value, boolean singleLine) {
        EditText input = new EditText(this);
        input.setSingleLine(singleLine);
        if (!singleLine) input.setMaxLines(6);
        input.setHint(field);
        input.setText(value);
        form.addView(input);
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
            runOnUiThread(() -> { if (!isDestroyed() && active == null) fillResults(); });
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
        promptName("New folder", "", name -> {
            String id = UUID.randomUUID().toString();
            state.edit().putString("name:" + id, name).putString("parent:" + id, parent).apply();
            fillResults();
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
        new AlertDialog.Builder(this).setTitle(folderName(id)).setItems(items.toArray(new String[0]), (dialog, index) -> {
            switch (items.get(index)) {
                case "Rename":
                    promptName("Rename folder", folderName(id), name -> {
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

    private void bookOptions(String id) {
        boolean starred = state.getBoolean("favorite:" + id, false);
        boolean manual = !books.containsKey(id);
        String favorite = starred ? "Remove favorite" : "Add to favorites";
        ArrayList<String> items = new ArrayList<>();
        items.add(favorite);
        items.add(manual ? "Edit card" : "Rename fic");
        items.add("Move to folder");
        items.add("Choose picture");
        if (entryImage(id).exists()) items.add("Remove picture");
        items.add("Remove from library");
        new AlertDialog.Builder(this).setTitle(bookTitle(id)).setItems(items.toArray(new String[0]), (dialog, index) -> {
            switch (items.get(index)) {
                case "Add to favorites":
                case "Remove favorite":
                    state.edit().putBoolean("favorite:" + id, !starred).apply();
                    fillResults();
                    break;
                case "Edit card":
                    editManualCard(id);
                    break;
                case "Rename fic":
                    promptName("Rename fic", bookTitle(id), name -> {
                        state.edit().putString("title:" + id, name).apply();
                        showLibrary();
                    });
                    break;
                case "Move to folder":
                    chooseFolder(id, "");
                    break;
                case "Choose picture":
                    pickPicture(id);
                    break;
                case "Remove picture":
                    new AtomicFile(entryImage(id)).delete();
                    fillResults();
                    break;
                case "Remove from library":
                    confirm(manual ? "Remove this card?" : "Remove this fic and its bookmarks?",
                            () -> removeEntry(id));
                    break;
                default:
                    break;
            }
        }).show();
    }

    private void chooseFolder(String book, String destination) {
        ArrayList<String> folders = children(destination);
        String[] names = new String[folders.size() + 1];
        names[0] = destination.isEmpty() ? "Move to library root" : "Move here";
        for (int index = 0; index < folders.size(); index++) names[index + 1] = folderName(folders.get(index));
        AlertDialog.Builder picker = new AlertDialog.Builder(this)
                .setTitle(destination.isEmpty() ? "Choose folder" : folderName(destination))
                .setItems(names, (dialog, index) -> {
                    if (index == 0) {
                        state.edit().putString("folder:" + book, destination).apply();
                        fillResults();
                    } else chooseFolder(book, folders.get(index - 1));
                });
        if (!destination.isEmpty()) picker.setNeutralButton("Up", (dialog, index) ->
                chooseFolder(book, state.getString("parent:" + destination, "")));
        picker.setNegativeButton("Cancel", null).show();
    }

    private void removeEntry(String id) {
        Epub book = books.get(id);
        if (book != null && !book.file.delete()) {
            notifyUser("Could not remove the stored EPUB.");
            return;
        }
        books.remove(id);
        new AtomicFile(entryImage(id)).delete();
        SharedPreferences.Editor edit = state.edit().remove("manual:" + id)
                .remove("folder:" + id).remove("favorite:" + id)
                .remove("chapter:" + id).remove("scroll:" + id).remove("bookmarks:" + id)
                .remove("anchor:" + id).remove("filename:" + id).remove("title:" + id);
        if (id.equals(state.getString("last", ""))) edit.remove("last");
        edit.apply();
        showLibrary();
    }

    private interface NameAction { void accept(String name); }

    private void promptName(String title, String current, NameAction action) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(current);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError("Enter a name");
                return;
            }
            action.accept(name);
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void confirm(String title, Runnable action) {
        new AlertDialog.Builder(this).setTitle(title).setNegativeButton("Cancel", null)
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
        if (active == null) showLibrary();
        notifyUser(imported == null ? "Could not import this file. Choose an EPUB or an AO3 HTML download." : "Imported " + imported.title);
    }

    private void openBook(String id) {
        Epub book = books.get(id);
        if (book == null) return;
        savePosition();
        releaseReader();
        active = id;
        state.edit().putString("last", id).apply();
        startPage();

        LinearLayout toolbar = row();
        page.addView(toolbar);
        button(toolbar, "Library", this::showLibrary);
        button(toolbar, "Chapters", () -> chooseChapter(book));
        button(toolbar, "Bookmarks", this::showBookmarks);

        TextView heading = label(bookTitle(id), 22, true);
        heading.setMaxLines(2);
        page.addView(heading);
        position = label("", 14, false);
        page.addView(position);
        reader = new WebView(this);
        reader.setBackgroundColor(PAPER);
        reader.getSettings().setAllowFileAccess(false);
        reader.getSettings().setAllowContentAccess(false);
        reader.getSettings().setJavaScriptEnabled(false);
        reader.getSettings().setBlockNetworkLoads(true);
        reader.getSettings().setDefaultFontSize(19);
        reader.getSettings().setBuiltInZoomControls(true);
        reader.getSettings().setDisplayZoomControls(false);
        reader.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (!"https".equals(uri.getScheme()) || !BOOK_HOST.equals(uri.getHost())
                        || uri.getPath() == null || uri.getPath().length() < 2) return denied();
                String path = uri.getPath().substring(1);
                String type = book.media.get(path);
                if (type == null) return denied();
                if ("application/xhtml+xml".equals(type)) type = "text/html";
                try (ZipFile zip = new ZipFile(book.file)) {
                    byte[] data = book.readPage(zip, path);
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
        page.addView(reader, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout controls = row();
        page.addView(controls);
        button(controls, "Previous", () -> step(-1));
        button(controls, "Add bookmark", this::addBookmark);
        button(controls, "Next", () -> step(1));
        loadChapter(Math.min(state.getInt("chapter:" + id, 0), book.chapters.size() - 1),
                state.getString("anchor:" + id, null), state.getInt("scroll:" + id, 0));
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
        position.setText("Section " + (index + 1) + " of " + book.chapters.size());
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

    private void chooseChapter(Epub book) {
        String[] names = new String[book.chapters.size()];
        for (int index = 0; index < names.length; index++) {
            String title = plain(book.chapterNames.get(index));
            names[index] = (index + 1) + ". " + (title.isEmpty() ? "Untitled section" : title);
        }
        new AlertDialog.Builder(this).setTitle("Chapters").setSingleChoiceItems(names, chapter, (dialog, index) -> {
            loadChapter(index, null, 0);
            dialog.dismiss();
        }).setNegativeButton("Cancel", null).show();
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
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("Bookmark name");
        form.addView(name);
        Spinner color = new Spinner(this);
        ArrayAdapter<String> colors = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, COLOR_NAMES);
        colors.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        color.setAdapter(colors);
        form.addView(color);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Add bookmark").setView(form)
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
            new AlertDialog.Builder(this).setTitle("Bookmarks").setMessage("No bookmarks for this fic yet.")
                    .setPositiveButton("Close", null).show();
            return;
        }
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), 0, dp(16), 0);
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Bookmarks").setView(scroll)
                .setNegativeButton("Close", null).create();
        for (int index = 0; index < marks.length(); index++) {
            JSONObject mark = marks.optJSONObject(index);
            if (mark == null) continue;
            int markIndex = index;
            int section = mark.optInt("chapter");
            int color = Math.max(0, Math.min(COLORS.length - 1, mark.optInt("color")));
            LinearLayout line = row();
            TextView name = label(mark.optString("name") + "\nSection " + (section + 1), 17, false);
            name.setTextColor(COLORS[color]);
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
