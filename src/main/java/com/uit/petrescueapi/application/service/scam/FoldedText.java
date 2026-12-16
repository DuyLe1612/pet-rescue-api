package com.uit.petrescueapi.application.service.scam;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Text folded for matching (lower case, no Vietnamese diacritics, "đ" as "d") that keeps one
 * character per character of the original, so a match position in the folded text is the same
 * position in the original and evidence can be quoted as the author wrote it.
 */
final class FoldedText {

    final String original;
    final String folded;

    private FoldedText(String original, String folded) {
        this.original = original;
        this.folded = folded;
    }

    static FoldedText of(String text) {
        String original = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFC);
        StringBuilder folded = new StringBuilder(original.length());
        for (int i = 0; i < original.length(); i++) {
            folded.append(fold(original.charAt(i)));
        }
        return new FoldedText(original, folded.toString());
    }

    /** One character in, one character out: the base letter of a precomposed Vietnamese letter. */
    private static char fold(char c) {
        if (c == 'đ' || c == 'Đ') return 'd';
        if (c < 128) return Character.toLowerCase(c);
        String decomposed = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD);
        char base = decomposed.charAt(0);
        if (Character.getType(base) == Character.NON_SPACING_MARK) {
            return ' '; // a stray combining mark: keep the length, drop the mark
        }
        return String.valueOf(base).toLowerCase(Locale.ROOT).charAt(0);
    }

    /** The author's own words around [start, end), widened to whole words and at most ~140 characters. */
    String quote(int start, int end) {
        int from = Math.max(0, Math.min(start, end) - 30);
        int to = Math.min(original.length(), Math.max(start, end) + 30);
        while (from > 0 && !Character.isWhitespace(original.charAt(from - 1)) && start - from < 50) from--;
        while (to < original.length() && !Character.isWhitespace(original.charAt(to)) && to - end < 50) to++;
        String quote = original.substring(from, to).replaceAll("\\s+", " ").trim();
        return quote.length() > 160 ? quote.substring(0, 157).trim() + "…" : quote;
    }
}
