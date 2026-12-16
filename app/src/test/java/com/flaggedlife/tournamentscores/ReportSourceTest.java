package com.flaggedlife.tournamentscores;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class ReportSourceTest {

    @Test
    public void testReadSuccess() throws Exception {
        String data = "{\"test\": true}";
        ByteArrayInputStream input = new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
        String result = ReportSource.read(input, 1024);
        assertEquals(data, result);
    }

    @Test(expected = IOException.class)
    public void testReadTooLarge() throws Exception {
        String data = "Hello World";
        ByteArrayInputStream input = new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
        ReportSource.read(input, 5);
    }

    @Test(expected = IOException.class)
    public void testReadNull() throws Exception {
        ReportSource.read(null, 1024);
    }
}
