package com.family.camp.booking;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

import com.family.camp.config.AppProperties;

/** Opaque public references FC27-XXXXXX (approved format); no 0/O/1/I/L to avoid misreading. */
@Component
public class BookingReferenceGenerator {

    private static final char[] ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();
    private static final int LENGTH = 6;

    private final SecureRandom random = new SecureRandom();
    private final BookingRepository bookings;
    private final String prefix;

    public BookingReferenceGenerator(BookingRepository bookings, AppProperties props) {
        this.bookings = bookings;
        this.prefix = props.booking().referencePrefix();
    }

    public String next() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder(prefix).append('-');
            for (int i = 0; i < LENGTH; i++) {
                sb.append(ALPHABET[random.nextInt(ALPHABET.length)]);
            }
            String candidate = sb.toString();
            if (!bookings.existsByPublicReference(candidate)) {
                return candidate; // a concurrent duplicate still fails on uk_booking_reference
            }
        }
        throw new IllegalStateException("could not generate a unique booking reference");
    }

    /** Cheap shape check before any database read. */
    public static boolean looksValid(String reference) {
        return reference != null && reference.length() <= 16 && reference.matches("^[A-Z0-9]{2,8}-[2-9A-HJKMNP-Z]{6}$");
    }
}
