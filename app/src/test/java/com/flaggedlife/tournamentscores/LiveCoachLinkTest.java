package com.flaggedlife.tournamentscores;

import org.junit.Test;
import static org.junit.Assert.*;

public class LiveCoachLinkTest {
    private static final String TOKEN = "0123456789abcdef0123456789abcdef";
    @Test public void acceptsRefereePrivateLinks() throws Exception {
        for(String host : new String[]{"192.168.1.20","10.0.0.7","172.16.2.5","172.31.254.9"}) {
            String link = "http://" + host + ":8765/coach/" + TOKEN;
            assertEquals(link, LiveCoachActivity.validatedLink(link + "/"));
        }
    }
    @Test public void rejectsWrongGameRoutesAndUntrustedAddresses() throws Exception {
        for(String link : new String[]{
            "http://8.8.8.8:8765/coach/"+TOKEN,
            "http://127.0.0.1:8765/coach/"+TOKEN,
            "http://172.32.0.1:8765/coach/"+TOKEN,
            "https://192.168.1.20:8765/coach/"+TOKEN,
            "http://192.168.1.20:8765/tv/"+TOKEN,
            "http://192.168.1.20:8765/coach/"+TOKEN+"?x=1",
            "http://192.168.1.20:8765/coach/"+TOKEN+"/state",
            "http://192.168.1.20:8765/coach/incorrect",
            "http://coach.local:8765/coach/"+TOKEN
        }) {
            try { LiveCoachActivity.validatedLink(link); fail("Accepted invalid link: "+link); }
            catch(java.io.IOException | java.net.URISyntaxException expected) { /* expected */ }
        }
    }
}
