package com.urlshortener.util;

import org.springframework.stereotype.Component;

/**
 * Encodes a positive long (database auto-increment ID) into a Base62 string.
 *
 * Alphabet: a-z A-Z 0-9  (62 characters)
 *
 * Properties:
 *  - ID  1       →  "b"   (1 char)
 *  - ID  3,521   →  "ZZ"  (2 chars)
 *  - ID  238,329 →  "ZZZ" (3 chars)
 *  - 6-char codes cover ~56 billion unique URLs — far beyond practical limits.
 *
 * Why Base62 over UUID?
 *  - Short (typically 5-7 chars vs 36 for UUID)
 *  - URL-safe, no special characters
 *  - Deterministic from the DB ID, so no separate uniqueness check is needed
 */
@Component
public class Base62Encoder {

    private static final String ALPHABET =
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final int BASE = ALPHABET.length(); // 62

    /**
     * Encodes a positive database ID to a Base62 string.
     *
     * @param id auto-incremented primary key (must be > 0)
     * @return Base62 encoded string (never null, never empty)
     * @throws IllegalArgumentException if id is not positive
     */
    public String encode(long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("ID must be a positive number, got: " + id);
        }

        StringBuilder sb = new StringBuilder();
        long n = id;

        while (n > 0) {
            sb.append(ALPHABET.charAt((int) (n % BASE)));
            n /= BASE;
        }

        // Reverse because we built the string in LSB-first order
        return sb.reverse().toString();
    }

    /**
     * Decodes a Base62 string back to its numeric value.
     * Useful for debugging and analytics lookups.
     *
     * @param code Base62 string to decode
     * @return original numeric value
     */
    public long decode(String code) {
        long result = 0;
        for (char c : code.toCharArray()) {
            result = result * BASE + ALPHABET.indexOf(c);
        }
        return result;
    }
}
