package com.flaggedlife.tournamentscores;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class PasswordAuth {
    private static final int ITERATIONS = 210_000;
    private static final int KEY_BITS = 256;
    private static final char[] RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordAuth() {}

    static byte[] newSalt() {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return salt;
    }

    static byte[] hash(String secret, byte[] salt) throws GeneralSecurityException {
        char[] chars = secret.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, salt, ITERATIONS, KEY_BITS);
        Arrays.fill(chars, '\0');
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    static boolean verify(String secret, byte[] salt, byte[] expected) throws GeneralSecurityException {
        return MessageDigest.isEqual(hash(secret, salt), expected);
    }

    static String newRecoveryCode() {
        char[] code = new char[20];
        for (int i = 0; i < code.length; i++) {
            code[i] = RECOVERY_ALPHABET[RANDOM.nextInt(RECOVERY_ALPHABET.length)];
        }
        return new String(code).replaceAll("(.{4})(?!$)", "$1-");
    }

    static String normalizeRecoveryCode(String code) {
        return code.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
    }
}
