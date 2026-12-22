package com.family.camp.common.validation;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Indian mobile numbers only (approved decision 28): 10 digits starting 6–9. Accepts optional +91 / 91 /
 * 0 prefix and spaces, hyphens, dots or brackets; normalises to +91XXXXXXXXXX.
 */
public final class IndianMobile {

    private static final Pattern SEPARATORS = Pattern.compile("[\\s\\-().]");
    private static final Pattern TEN_DIGITS = Pattern.compile("^[6-9][0-9]{9}$");

    private IndianMobile() {
    }

    public static Optional<String> normalize(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String s = SEPARATORS.matcher(raw.trim()).replaceAll("");
        if (s.startsWith("+91")) {
            s = s.substring(3);
        } else if (s.startsWith("+")) {
            return Optional.empty();
        } else if (s.length() == 12 && s.startsWith("91")) {
            s = s.substring(2);
        } else if (s.length() == 11 && s.startsWith("0")) {
            s = s.substring(1);
        }
        return TEN_DIGITS.matcher(s).matches() ? Optional.of("+91" + s) : Optional.empty();
    }

    /** "+919876543210" → "+91 ••••••3210" for display/logs. */
    public static String mask(String normalized) {
        if (normalized == null || normalized.length() < 4) {
            return "••••";
        }
        return "+91 ••••••" + normalized.substring(normalized.length() - 4);
    }
}
