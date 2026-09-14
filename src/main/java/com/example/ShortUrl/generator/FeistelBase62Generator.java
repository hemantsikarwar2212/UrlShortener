package com.example.ShortUrl.generator;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Feistel Cipher Pseudo-Random Permutation (PRP) Base62 Generator.
 *
 * Scrambles sequential database sequence IDs into a pseudo-random, non-enumerable
 * 40-bit integer space using a 4-round balanced Feistel network, then encodes
 * the result into a consistent 7-character Base62 string.
 *
 * Mathematical properties:
 * 1. 100% Collision-Free Bijection: Exactly one unique short code per sequence ID for
 *    the entire domain of 1,099,511,627,776 (1 Trillion+) URLs.
 * 2. High Avalanche Effect: Sequential inputs (1, 2, 3...) produce completely
 *    unpredictable, disparate short codes.
 * 3. Constant O(1) time: Pure in-memory bit-shifting with zero database lookup overhead.
 */
@Component
@Primary
public class FeistelBase62Generator implements ShortCodeGenerator {

    private static final String BASE62 = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 7;

    // 40-bit space = 20 bits Left, 20 bits Right (Domain: 2^40 = ~1.1 Trillion)
    private static final int HALF_BITS = 20;
    private static final long HALF_MASK = (1L << HALF_BITS) - 1;

    // 4 independent round keys derived from mathematical constants
    private static final long[] ROUND_KEYS = {
        0x9E3779B9L,
        0x7F4A7C15L,
        0xBF58476DL,
        0x94D049BBL
    };

    @Override
    public String generate(long id) {
        if (id <= 0) {
            id = 1;
        }

        // Permute sequential ID via 4-round Feistel network
        long permuted = permute(id);

        // Convert permuted integer to 7-character Base62 string
        return toBase62(permuted, CODE_LENGTH);
    }

    /**
     * 4-round balanced Feistel cipher permutation.
     * Guaranteed to be a bijective mapping on [0, 2^40 - 1].
     */
    public long permute(long val) {
        long l = (val >>> HALF_BITS) & HALF_MASK;
        long r = val & HALF_MASK;

        for (long key : ROUND_KEYS) {
            long nextL = r;
            long nextR = l ^ roundFunction(r, key);
            l = nextL;
            r = nextR;
        }

        return (l << HALF_BITS) | r;
    }

    /**
     * Reversible inverse Feistel permutation.
     * Recovers original sequence ID from the permuted integer.
     */
    public long unpermute(long permuted) {
        long l = (permuted >>> HALF_BITS) & HALF_MASK;
        long r = permuted & HALF_MASK;

        for (int i = ROUND_KEYS.length - 1; i >= 0; i--) {
            long prevR = l;
            long prevL = r ^ roundFunction(prevR, ROUND_KEYS[i]);
            l = prevL;
            r = prevR;
        }

        return (l << HALF_BITS) | r;
    }

    private long roundFunction(long val, long key) {
        long x = (val ^ key) * 0x9E3779B97F4A7C15L;
        x ^= (x >>> 22);
        x *= 0xBF58476D1CE4E5B9L;
        x ^= (x >>> 27);
        return x & HALF_MASK;
    }

    private String toBase62(long num, int minLength) {
        StringBuilder sb = new StringBuilder(minLength);
        while (num > 0) {
            sb.append(BASE62.charAt((int) (num % 62)));
            num /= 62;
        }
        while (sb.length() < minLength) {
            sb.append('0');
        }
        return sb.reverse().toString();
    }
}
