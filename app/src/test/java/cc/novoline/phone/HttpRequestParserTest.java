package cc.novoline.phone;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class HttpRequestParserTest {

    @Test
    public void parsesSyncRequestAndPreservesBodyAfterHeader() throws Exception {
        byte[] body = "{\"hide\":true}".getBytes(StandardCharsets.UTF_8);
        byte[] request = ("POST /sync HTTP/1.1\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "X-Test: value\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] input = new byte[request.length + body.length];
        System.arraycopy(request, 0, input, 0, request.length);
        System.arraycopy(body, 0, input, request.length, body.length);

        HttpRequestParser.Request parsed = HttpRequestParser.readRequest(
                new ByteArrayInputStream(input), 1024, 1024);

        assertTrue(parsed.isSyncPost());
        assertEquals("value", parsed.header("x-test"));
        assertArrayEquals(body, parsed.body);
    }

    @Test
    public void doesNotTreatSyncPrefixAsSyncRoute() throws Exception {
        HttpRequestParser.Request parsed = HttpRequestParser.readRequest(
                request("POST /syncxxx HTTP/1.1\r\nContent-Length: 0\r\n\r\n"),
                1024, 1024);

        assertFalse(parsed.isSyncPost());
    }

    @Test
    public void rejectsNegativeContentLength() throws Exception {
        assertProtocolError("POST /sync HTTP/1.1\r\nContent-Length: -1\r\n\r\n", 400);
    }

    @Test
    public void rejectsContentLengthAboveBodyLimit() throws Exception {
        assertProtocolError("POST /sync HTTP/1.1\r\nContent-Length: 11\r\n\r\n", 413, 10);
    }

    @Test
    public void rejectsIncompleteBody() throws Exception {
        assertProtocolError("POST /sync HTTP/1.1\r\nContent-Length: 5\r\n\r\nabc", 400);
    }

    private void assertProtocolError(String request, int status) throws Exception {
        assertProtocolError(request, status, 1024);
    }

    private void assertProtocolError(String request, int status, int bodyLimit) throws Exception {
        try {
            HttpRequestParser.readRequest(request(request), 1024, bodyLimit);
            fail("expected protocol error");
        } catch (HttpRequestParser.ProtocolException e) {
            assertEquals(status, e.statusCode);
        }
    }

    private ByteArrayInputStream request(String request) {
        return new ByteArrayInputStream(request.getBytes(StandardCharsets.UTF_8));
    }
}
