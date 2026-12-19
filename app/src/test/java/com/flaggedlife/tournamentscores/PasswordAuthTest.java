package com.flaggedlife.tournamentscores;

import org.junit.Test;
import static org.junit.Assert.*;

public class PasswordAuthTest {
    @Test public void hashesVerifyOnlyMatchingSecrets() throws Exception {
        byte[] salt = PasswordAuth.newSalt();
        byte[] hash = PasswordAuth.hash("correct horse battery staple", salt);

        assertTrue(PasswordAuth.verify("correct horse battery staple", salt, hash));
        assertFalse(PasswordAuth.verify("incorrect password", salt, hash));
    }

    @Test public void eachSaltProducesADifferentHash() throws Exception {
        byte[] first = PasswordAuth.hash("same password", PasswordAuth.newSalt());
        byte[] second = PasswordAuth.hash("same password", PasswordAuth.newSalt());

        assertFalse(java.util.Arrays.equals(first, second));
    }

    @Test public void recoveryCodesAreRandomAndNormalizeFormatting() throws Exception {
        String first = PasswordAuth.newRecoveryCode();
        String second = PasswordAuth.newRecoveryCode();

        assertEquals(24, first.length());
        assertFalse(first.equals(second));
        assertTrue(PasswordAuth.verify(PasswordAuth.normalizeRecoveryCode(first),
            PasswordAuth.newSalt(), new byte[32]) == false);
        assertEquals(PasswordAuth.normalizeRecoveryCode(first),
            PasswordAuth.normalizeRecoveryCode(first.toLowerCase(java.util.Locale.ROOT)));
    }
}
