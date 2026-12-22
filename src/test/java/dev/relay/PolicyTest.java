package dev.relay;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PolicyTest {
    @Test void transientFailuresAreBounded() {
        for(int code:new int[]{0,408,429,500,503}) {
            assertEquals("RETRY",Jobs.next(code,4));
            assertEquals("DEAD",Jobs.next(code,5));
        }
    }
    @Test void permanentRejectionsAndRedirectsStop() {
        for(int code:new int[]{301,400,401,403,404,422}) assertEquals("DEAD",Jobs.next(code,1));
        assertEquals("SENT",Jobs.next(204,5));
    }
    @Test void destinationsAreConfiguredOrigins() {
        for(String url:new String[]{"http://example.com","https://user@example.org","https://example.org/path"})
            assertThrows(IllegalArgumentException.class,()->Worker.destination(url));
        assertEquals("example.org",Worker.destination("https://example.org").getHost());
    }
    @Test void signatureCoversMessage() throws Exception {
        assertNotEquals(Worker.sign("test","one"),Worker.sign("test","two"));
    }
}
