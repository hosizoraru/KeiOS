package com.gupdate.app;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;
import android.graphics.Typeface;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A deliberately small Markdown renderer for release notes: headings, bullets, quotes, fenced code,
 * inline code, bold and links. Anything fancier stays as literal text — better than a broken layout.
 */
final class Markdown {

    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)]\\(([^)\\s]+)\\)");
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*");
    private static final Pattern CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+");

    private Markdown() {
    }

    static CharSequence render(String source, int textColor, int faint, int accent, int codeBg) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (source == null) return out;
        String text = source.replace("\r\n", "\n").replace('\r', '\n');
        boolean fenced = false;
        String[] lines = text.split("\n");
        for (String raw : lines) {
            String line = raw;
            if (line.trim().startsWith("```")) {
                fenced = !fenced;
                continue;
            }
            if (fenced) {
                int start = out.length();
                out.append("  ").append(line);
                if (line.trim().length() > 0) {
                    out.setSpan(new TypefaceSpan("monospace"), start, out.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new BackgroundColorSpan(codeBg), start, out.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                out.append('\n');
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            boolean isHeading = heading.find();
            if (isHeading) {
                line = heading.replaceFirst("");
            }
            String trimmed = line.trim();
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ")
                    || trimmed.startsWith("+ ")) {
                line = "  • " + trimmed.substring(2);
            } else if (trimmed.startsWith("> ")) {
                line = "  │ " + trimmed.substring(2);
            }
            int start = out.length();
            appendInline(out, line, accent);
            int end = out.length();
            if (isHeading) {
                out.setSpan(new StyleSpan(Typeface.BOLD), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(1.12f), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(textColor), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            out.append('\n');
        }
        return out;
    }

    private static void appendInline(SpannableStringBuilder out, String line, int accent) {
        int index = 0;
        Matcher link = LINK.matcher(line);
        while (link.find()) {
            appendStyled(out, line.substring(index, link.start()), accent);
            int start = out.length();
            out.append(link.group(1));
            out.setSpan(new URLSpan(link.group(2)), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new ForegroundColorSpan(accent), start, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            index = link.end();
        }
        appendStyled(out, line.substring(index), accent);
    }

    private static void appendStyled(SpannableStringBuilder out, String chunk, int accent) {
        int index = 0;
        Matcher bold = BOLD.matcher(chunk);
        while (bold.find()) {
            int plainStart = out.length();
            appendCode(out, chunk.substring(index, bold.start()), accent);
            int start = out.length();
            appendCode(out, bold.group(1), accent);
            if (out.length() > start) {
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            index = bold.end();
            if (out.length() == plainStart) {
                // nothing appended, keep going
                continue;
            }
        }
        appendCode(out, chunk.substring(index), accent);
    }

    private static void appendCode(SpannableStringBuilder out, String chunk, int accent) {
        int index = 0;
        Matcher code = CODE.matcher(chunk);
        while (code.find()) {
            out.append(chunk.substring(index, code.start()));
            int start = out.length();
            out.append(code.group(1));
            if (out.length() > start) {
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(accent), start, out.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            index = code.end();
        }
        out.append(chunk.substring(index));
    }
}
