package dev.bothub.text;

import java.util.regex.Pattern;

public final class MessageText {
    private static final Pattern NON_BLANK =
            Pattern.compile("[^\\s\\p{Zs}\\x{2028}\\x{2029}\\x{FEFF}]");

    private MessageText() {}

    public static boolean isBlank(String text) {
        return !NON_BLANK.matcher(text).find();
    }

    public static boolean isValidUnicode(String text) {
        return text.codePoints().noneMatch(cp -> cp == 0 || cp >= 0xD800 && cp <= 0xDFFF);
    }
}
