package dev.bothub.auth.application;

import java.util.regex.Pattern;

public final class EmailAddress {
    private static final String LOCAL_ATOM = "[a-zA-Z0-9!#$%&'*+/=?^_`{|}~-]+";
    private static final String DOMAIN_LABEL = "[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?";
    private static final Pattern FORMAT =
            Pattern.compile(
                    LOCAL_ATOM
                            + "(?:\\."
                            + LOCAL_ATOM
                            + ")*@"
                            + DOMAIN_LABEL
                            + "(?:\\."
                            + DOMAIN_LABEL
                            + ")+");

    private EmailAddress() {}

    public static boolean isValid(String email) {
        return email != null
                && email.length() <= 254
                && email.indexOf('@') <= 64
                && FORMAT.matcher(email).matches();
    }
}
