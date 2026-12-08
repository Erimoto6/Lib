package dev.ficlibrary;

import java.io.StringReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.xml.sax.InputSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import javax.xml.parsers.DocumentBuilderFactory;

final class Epub {
    static final int RESOURCE_LIMIT = 16 * 1024 * 1024;
    final File file;
    private final Ao3Chapters ao3;
    private final List<String> writtenPages;
    final String title;
    final String author;
    final String tags;
    final String summary;
    final String cover;
    final List<String> chapterNames = new ArrayList<>();
    private static final Pattern AO3_TAGS = Pattern.compile(
            "(?is)<dl\\b[^>]*class=['\"][^'\"]*\\btags\\b[^'\"]*['\"][^>]*>(.*?)</dl>");
    private static final Pattern AO3_SUMMARY = Pattern.compile(
            "(?is)<(?:h[1-6]|p)\\b[^>]*>\\s*Summary:?\\s*</(?:h[1-6]|p)>\\s*<blockquote\\b[^>]*>(.*?)</blockquote>");
    private static final Pattern CHAPTER_TITLE = Pattern.compile("(?is)<h[1-4]\\b[^>]*>(.*?)</h[1-4]>");
    final List<String> chapters = new ArrayList<>();
    final Map<String, String> media = new HashMap<>();

    Epub(File file) throws Exception {
        this.file = file;
        writtenPages = null;
        try (ZipFile zip = new ZipFile(file)) {
            Document container = xml(zip, "META-INF/container.xml");
            NodeList roots = container.getElementsByTagNameNS("*", "rootfile");
            if (roots.getLength() == 0) throw new IOException("Missing EPUB package");
            String packagePath = ((Element) roots.item(0)).getAttribute("full-path");
            Document book = xml(zip, packagePath);
            title = metadata(book, "title", "Untitled");
            author = metadata(book, "creator", "Unknown author");

            Map<String, String> manifest = new HashMap<>();
            String coverPath = null;
            String coverId = null;
            NodeList metadata = book.getElementsByTagNameNS("*", "meta");
            for (int index = 0; index < metadata.getLength(); index++) {
                Element meta = (Element) metadata.item(index);
                if ("cover".equals(meta.getAttribute("name"))) coverId = meta.getAttribute("content");
            }
            NodeList items = book.getElementsByTagNameNS("*", "item");
            for (int index = 0; index < items.getLength(); index++) {
                Element item = (Element) items.item(index);
                URI resolved = new URI(null, null, "/" + packagePath, null)
                        .resolve(item.getAttribute("href")).normalize();
                String path = resolved.getPath();
                if (resolved.getScheme() != null || resolved.getAuthority() != null
                        || path == null || !path.startsWith("/") || path.startsWith("/../")) continue;
                path = path.substring(1);
                if (zip.getEntry(path) == null) continue;
                manifest.put(item.getAttribute("id"), path);
                String type = item.getAttribute("media-type");
                media.put(path, type);
                if (type.startsWith("image/") && (item.getAttribute("id").equals(coverId)
                        || (" " + item.getAttribute("properties") + " ").contains(" cover-image "))) {
                    coverPath = path;
                }
            }
            NodeList spine = book.getElementsByTagNameNS("*", "itemref");
            for (int index = 0; index < spine.getLength(); index++) {
                String path = manifest.get(((Element) spine.item(index)).getAttribute("idref"));
                if (path != null && ("application/xhtml+xml".equals(media.get(path))
                        || "text/html".equals(media.get(path)))) chapters.add(path);
            }
            if (chapters.isEmpty()) throw new IOException("No readable chapters");
            cover = coverPath;
            String preface = chapterStart(zip, chapters.get(0));
            String ao3Tags = match(AO3_TAGS, preface)
                    .replaceAll("(?is)</a>\\s*<a\\b", "</a>, <a")
                    .replaceAll("(?is):?\\s*</dt>", "</dt>: ")
                    .replaceAll("(?is)</dd>", "</dd><br>");
            NodeList subjects = book.getElementsByTagNameNS("*", "subject");
            StringBuilder subjectNames = new StringBuilder();
            for (int index = 0; index < subjects.getLength(); index++) {
                String subject = subjects.item(index).getTextContent().trim();
                if (subject.isEmpty()) continue;
                if (subjectNames.length() > 0) subjectNames.append(", ");
                subjectNames.append(subject);
            }
            tags = ao3Tags.isEmpty() ? subjectNames.toString() : ao3Tags;
            summary = metadata(book, "description", match(AO3_SUMMARY, preface));
            if (packagePath.equals("book.opf") && chapters.size() == 1 && chapters.get(0).equals("work.html")
                    && "work.html".equals(manifest.get("work"))) {
                ao3 = new Ao3Chapters(read(zip, "work.html", RESOURCE_LIMIT));
            } else {
                ao3 = null;
            }
            if (ao3 != null && ao3.titles.size() > 1) {
                chapters.clear();
                for (int index = 0; index < ao3.titles.size(); index++) {
                    String path = ao3.path(index);
                    chapters.add(path);
                    media.put(path, "text/html");
                }
                chapterNames.addAll(ao3.titles);
            } else {
                for (String path : chapters) chapterNames.add(match(CHAPTER_TITLE, chapterStart(zip, path)));
            }
        }
    }

    Epub(String title, String author, String tags, String summary,
         List<String> names, List<String> pages) {
        this.file = null;
        this.ao3 = null;
        this.cover = null;
        this.title = title;
        this.author = author;
        this.tags = tags;
        this.summary = summary;
        writtenPages = new ArrayList<>(pages);
        chapterNames.addAll(names);
        for (int index = 0; index < pages.size(); index++) {
            String path = "chapter-" + (index + 1) + ".html";
            chapters.add(path);
            media.put(path, "text/html");
        }
    }

    byte[] readPage(String path) throws IOException {
        if (writtenPages != null) {
            int index = chapters.indexOf(path);
            if (index < 0) throw new IOException("Unknown chapter");
            return writtenPages.get(index).getBytes(StandardCharsets.UTF_8);
        }
        try (ZipFile zip = new ZipFile(file)) {
            return readPage(zip, path);
        }
    }

    byte[] readPage(ZipFile zip, String path) throws IOException {
        int index = chapters.indexOf(path);
        if (ao3 != null && ao3.titles.size() > 1 && index >= 0) {
            return ao3.page(read(zip, "work.html", RESOURCE_LIMIT), index);
        }
        return read(zip, path, RESOURCE_LIMIT);
    }

    int chapterForFragment(int current, String fragment) {
        if (ao3 == null || ao3.titles.size() <= 1 || fragment == null) return current;
        return fragment.equals("endnotes") ? chapters.size() - 1 : current;
    }

    private static String metadata(Document book, String name, String fallback) {
        NodeList values = book.getElementsByTagNameNS("*", name);
        if (values.getLength() == 0) return fallback;
        String value = values.item(0).getTextContent().trim();
        return value.isEmpty() ? fallback : value;
    }

    private static Document xml(ZipFile zip, String path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        String source = new String(read(zip, path, 2 * 1024 * 1024), StandardCharsets.UTF_8);
        if (source.contains("<!DOCTYPE")) throw new IOException("Unexpected XML document type");
        if (source.startsWith("\ufeff")) source = source.substring(1);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(source)));
    }

    private static String chapterStart(ZipFile zip, String path) throws IOException {
        try (InputStream stream = zip.getInputStream(zip.getEntry(path))) {
            byte[] sample = new byte[64 * 1024];
            int filled = 0;
            while (filled < sample.length) {
                int count = stream.read(sample, filled, sample.length - filled);
                if (count < 0) break;
                filled += count;
            }
            return new String(sample, 0, filled, StandardCharsets.UTF_8);
        }
    }

    private static String match(Pattern expression, String input) {
        Matcher match = expression.matcher(input);
        return match.find() ? match.group(1).trim() : "";
    }

    static byte[] read(ZipFile zip, String path, int limit) throws IOException {
        ZipEntry entry = zip.getEntry(path);
        if (entry == null || entry.isDirectory() || entry.getSize() > limit) {
            throw new IOException("Missing or oversized EPUB resource");
        }
        try (InputStream stream = zip.getInputStream(entry);
             ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int count;
            while ((count = stream.read(chunk)) != -1) {
                if (buffer.size() + count > limit) throw new IOException("EPUB resource too large");
                buffer.write(chunk, 0, count);
            }
            return buffer.toByteArray();
        }
    }
}
