package dev.ficlibrary;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Ao3Chapters {
    private static final Pattern CHAPTERS = Pattern.compile(
            "(?is)<div\\b[^>]*\\bid\\s*=\\s*['\"]chapters['\"][^>]*>");
    private static final Pattern CHAPTER = Pattern.compile(
            "(?is)<div\\b[^>]*\\bclass\\s*=\\s*['\"][^'\"]*\\bmeta\\b[^'\"]*['\"][^>]*>\\s*"
                    + "<h2\\b[^>]*\\bclass\\s*=\\s*['\"][^'\"]*\\bheading\\b[^'\"]*['\"][^>]*>"
                    + "(.*?)</h2>.*?"
                    + "<!--\\s*chapter content\\s*-->");
    private static final Pattern BODY = Pattern.compile("(?is)<body\\b[^>]*>");
    private static final Pattern AFTERWORD = Pattern.compile(
            "(?is)<div\\b[^>]*\\bid\\s*=\\s*['\"]afterword['\"]");

    final List<String> titles = new ArrayList<>();
    private final List<Integer> starts = new ArrayList<>();
    private int bodyStart;

    Ao3Chapters(byte[] document) {
        // ISO-8859-1 keeps character offsets equal to byte offsets in the UTF-8 source.
        String markup = new String(document, StandardCharsets.ISO_8859_1);
        Matcher chapters = CHAPTERS.matcher(markup);
        Matcher body = BODY.matcher(markup);
        if (!chapters.find() || !body.find() || body.end() > chapters.start()) return;
        bodyStart = body.end();
        Matcher afterword = AFTERWORD.matcher(markup);
        int limit = afterword.find(chapters.end()) ? afterword.start() : markup.length();
        Matcher chapter = CHAPTER.matcher(markup).region(chapters.end(), limit);
        while (chapter.find()) {
            starts.add(chapter.start());
            titles.add(new String(document, chapter.start(1), chapter.end(1) - chapter.start(1),
                    StandardCharsets.UTF_8).trim());
        }
    }

    String path(int index) {
        return "ao3-chapter-" + (index + 1) + ".html";
    }

    byte[] page(byte[] document, int index) {
        int start = index == 0 ? 0 : starts.get(index);
        int end = index + 1 < starts.size() ? starts.get(index + 1) : document.length;
        String prefix = index == 0 ? "" : new String(document, 0, bodyStart, StandardCharsets.UTF_8)
                + "<div id=\"chapters\" class=\"userstuff\">";
        String suffix = index + 1 < starts.size() ? "</div></body></html>" : "";
        return (prefix + new String(document, start, end - start, StandardCharsets.UTF_8) + suffix)
                .getBytes(StandardCharsets.UTF_8);
    }
}
