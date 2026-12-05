package dev.ficlibrary;

import android.text.Html;
import android.text.TextUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Packages a standalone AO3 download for the existing offline reader. */
final class HtmlImport {
    private static final Pattern DOCUMENT = Pattern.compile("(?is)<(?:html|body)\\b");
    private static final Pattern TITLE = Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");
    private static final Pattern AUTHOR = Pattern.compile(
            "(?is)<a\\b[^>]*\\brel\\s*=\\s*[\"']author[\"'][^>]*>(.*?)</a>");

    static void packageBook(File html, File output, String filename) throws IOException {
        long length = html.length();
        if (length == 0 || length > Epub.RESOURCE_LIMIT) throw new IOException("Invalid HTML size");
        byte[] prefix = new byte[(int) Math.min(length, 64 * 1024)];
        try (FileInputStream input = new FileInputStream(html)) {
            int offset = 0;
            while (offset < prefix.length) {
                int count = input.read(prefix, offset, prefix.length - offset);
                if (count < 0) throw new IOException("Incomplete HTML");
                offset += count;
            }
            String header = new String(prefix, StandardCharsets.UTF_8);
            if (!DOCUMENT.matcher(header).find()) throw new IOException("Missing HTML document");
            String title = text(TITLE, header).replaceFirst("(?i)\\s*\\[Archive of Our Own\\]\\s*$", "");
            if (title.isEmpty()) title = filename.replaceFirst("(?i)\\.(?:html?|xhtml)$", "");
            String author = text(AUTHOR, header);

            try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output))) {
                entry(zip, "META-INF/container.xml",
                        "<container><rootfiles><rootfile full-path=\"book.opf\"/></rootfiles></container>");
                entry(zip, "book.opf", "<package xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                        + "<metadata><dc:title>" + TextUtils.htmlEncode(title) + "</dc:title><dc:creator>"
                        + TextUtils.htmlEncode(author) + "</dc:creator></metadata>"
                        + "<manifest><item id=\"work\" href=\"work.html\" media-type=\"text/html\"/></manifest>"
                        + "<spine><itemref idref=\"work\"/></spine></package>");
                zip.putNextEntry(new ZipEntry("work.html"));
                zip.write(prefix);
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) zip.write(buffer, 0, count);
                zip.closeEntry();
            }
        }
    }

    private static String text(Pattern pattern, String html) {
        Matcher match = pattern.matcher(html);
        return match.find() ? Html.fromHtml(match.group(1), Html.FROM_HTML_MODE_COMPACT).toString().trim() : "";
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
