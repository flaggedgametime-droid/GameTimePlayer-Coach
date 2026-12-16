package com.flaggedlife.tournamentscores;

import org.junit.Test;
import static org.junit.Assert.*;

public class TeamLogosTest {

    @Test
    public void testSupportsDataUri() {
        assertTrue(TeamLogos.supports("data:image/png;base64,iVBORw0KGgo="));
    }

    @Test
    public void testSupportsHttpsUrl() {
        assertTrue(TeamLogos.supports("https://example.com/logo.png"));
    }

    @Test
    public void testDoesNotSupportHttpUrl() {
        assertFalse(TeamLogos.supports("http://example.com/logo.png"));
    }

    @Test
    public void testDoesNotSupportInvalidSource() {
        assertFalse(TeamLogos.supports("file:///local/path.png"));
    }
}
