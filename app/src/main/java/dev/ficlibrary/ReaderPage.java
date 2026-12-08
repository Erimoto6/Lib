package dev.ficlibrary;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ReaderPage {
    static final String[] FONT_NAMES = {"Serif", "Sans serif", "Monospace"};
    static final int[] FONT_SIZES = {14, 16, 18, 19, 20, 22, 24, 26, 28};
    private static final String[] FONT_FAMILIES = {"serif", "sans-serif", "monospace"};
    private static final Pattern AO3_LAYOUT = Pattern.compile(
            "(?is)\\bid\\s*=\\s*['\"](?:preface|chapters|afterword)['\"]");
    private static final Pattern AO3_MARKER = Pattern.compile(
            "(?is)archiveofourown\\.org|<!--\\s*chapter content\\s*-->|class\\s*=\\s*['\"][^'\"]*\\btoc-heading\\b");
    private static final Pattern ARCHIVE_STYLES = Pattern.compile(
            "(?is)<style\\b[^>]*>.*?</style\\s*>|<link\\b(?=[^>]*\\brel\\s*=\\s*['\"]stylesheet['\"])[^>]*>");
    private static final Pattern BODY_END = Pattern.compile("(?i)</body\\s*>");
    private static final Pattern PREFACE = Pattern.compile(
            "(?is)<div\\b[^>]*\\bid\\s*=\\s*['\"]preface['\"][^>]*>.*");
    private static final Pattern CHAPTERS = Pattern.compile(
            "(?is)<div\\b[^>]*\\bid\\s*=\\s*['\"]chapters['\"][^>]*>");
    private static final Pattern SUMMARY = Pattern.compile(
            "(?is)<(?:p|h[2-6])\\b[^>]*>\\s*Summary:?\\s*</(?:p|h[2-6])>\\s*<blockquote\\b[^>]*>.*?</blockquote>");

    private static final Pattern STORY_BLOCK = Pattern.compile(
            "(?is)<!--\\s*chapter content\\s*-->(.*?)<!--\\s*/chapter content\\s*-->");
    private static final Pattern NON_STORY = Pattern.compile(
            "(?is)<(head|style|script)\\b[^>]*>.*?</\\1\\s*>");

    private static final Pattern AFTERWORD = Pattern.compile(
            "(?is)<div\\b[^>]*\\bid\\s*=\\s*['\"]afterword['\"][^>]*>");
    private static final Pattern DOWNLOAD_HEADING = Pattern.compile(
            "(?is)^\\s*<h2\\b[^>]*\\btoc-heading\\b[^>]*>.*?</h2\\s*>");

    static String editableStory(byte[] page) {
        String html = new String(page, StandardCharsets.UTF_8);
        Matcher story = STORY_BLOCK.matcher(html);
        if (story.find()) return NON_STORY.matcher(story.group(1)).replaceAll("");
        Matcher chapters = CHAPTERS.matcher(html);
        if (AO3_MARKER.matcher(html).find() && chapters.find()) {
            Matcher afterword = AFTERWORD.matcher(html);
            int end = afterword.find(chapters.end()) ? afterword.start() : html.length();
            html = DOWNLOAD_HEADING.matcher(html.substring(chapters.end(), end)).replaceFirst("");
        }
        return NON_STORY.matcher(html).replaceAll("");
    }

    static byte[] render(byte[] page, int font, int size) {
        String html = new String(page, StandardCharsets.UTF_8);
        boolean archive = AO3_LAYOUT.matcher(html).find() && AO3_MARKER.matcher(html).find();
        if (archive) {
            html = ARCHIVE_STYLES.matcher(html).replaceAll("");
            Matcher preface = PREFACE.matcher(html);
            if (preface.find()) {
                Matcher chapters = CHAPTERS.matcher(html);
                int end = chapters.find(preface.start()) ? chapters.start() : html.length();
                Matcher summary = SUMMARY.matcher(html).region(preface.start(), end);
                if (summary.find()) html = html.substring(0, summary.start()) + html.substring(summary.end());
            }
        }
        String style = "<style>html body{margin:8px 5px 20px!important;padding:0!important;"
                + "max-width:none!important;text-align:start!important;line-height:1.55!important}"
                + "html body,html body *{font-family:" + FONT_FAMILIES[font]
                + "!important;font-size:" + FONT_SIZES[size] + "px!important}"
                + "body img,body svg{max-width:100%;height:auto}</style>";
        if (archive) {
            style += "<style>#preface .tags,#preface .message,#preface .byline,#preface h1,"
                    + "#preface .toc-heading,#chapters .toc-heading,#chapters .meta.group > .heading,"
                    + "#afterword .toc-heading,#afterword .message{display:none!important}"
                    + "#preface,#chapters,#afterword,.meta,.userstuff{padding:0!important;"
                    + "border:0!important;max-width:none!important}"
                    + "#preface blockquote,#chapters .meta blockquote,#afterword blockquote{margin-inline:0}"
                    + "</style>";
        }
        Matcher bodyEnd = BODY_END.matcher(html);
        if (bodyEnd.find()) {
            html = html.substring(0, bodyEnd.start()) + style + html.substring(bodyEnd.start());
        } else {
            html += style;
        }
        return html.getBytes(StandardCharsets.UTF_8);
    }
}
