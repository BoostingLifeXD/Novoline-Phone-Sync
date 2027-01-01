package cc.novoline.phone;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Small bounded HTTP request parser for the local sync endpoint.
 *
 * <p>This intentionally implements only the request features used by the
 * phone sync protocol. It does not buffer more than the configured header and
 * body limits.</p>
 */
public final class HttpRequestParser {

    private static final int READ_BUFFER_BYTES = 1024;

    private HttpRequestParser() {
    }

    public static Request readRequest(InputStream raw, int maxHeaderBytes, int maxBodyBytes)
            throws IOException {
        if (raw == null || maxHeaderBytes < 4 || maxBodyBytes < 0) {
            throw new IllegalArgumentException("invalid parser limits");
        }

        final PushbackInputStream input = new PushbackInputStream(raw, READ_BUFFER_BYTES);
        final byte[] headerBytes = readHeader(input, maxHeaderBytes);
        final String headerText = new String(headerBytes, StandardCharsets.UTF_8);
        final String[] lines = headerText.substring(0, headerText.length() - 4).split("\\r\\n", -1);

        if (lines.length == 0 || lines[0].isEmpty()) {
            throw protocolError(400, "missing request line");
        }

        final String[] requestParts = lines[0].split(" ", 3);

        if (requestParts.length != 3 || requestParts[0].isEmpty()
                || requestParts[1].isEmpty() || requestParts[2].isEmpty()
                || !requestParts[2].startsWith("HTTP/")) {
            throw protocolError(400, "invalid request line");
        }

        final Map<String, String> headers = new HashMap<>();
        long contentLength = 0L;
        boolean hasContentLength = false;

        for (int i = 1; i < lines.length; i++) {
            final String line = lines[i];

            if (line.isEmpty()) {
                continue;
            }

            final int colon = line.indexOf(':');

            if (colon <= 0) {
                throw protocolError(400, "invalid header");
            }

            final String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            final String value = line.substring(colon + 1).trim();

            if (name.isEmpty()) {
                throw protocolError(400, "invalid header name");
            }

            if ("content-length".equals(name)) {
                if (hasContentLength || value.isEmpty()) {
                    throw protocolError(400, "invalid content length");
                }

                try {
                    contentLength = Long.parseLong(value);
                } catch (NumberFormatException e) {
                    throw protocolError(400, "invalid content length");
                }

                if (contentLength < 0) {
                    throw protocolError(400, "negative content length");
                }

                if (contentLength > maxBodyBytes) {
                    throw protocolError(413, "body too large");
                }

                hasContentLength = true;
            }

            headers.put(name, value);
        }

        final byte[] body = new byte[(int) contentLength];
        int offset = 0;

        while (offset < body.length) {
            final int read = input.read(body, offset, body.length - offset);

            if (read < 0) {
                throw protocolError(400, "incomplete body");
            }

            if (read == 0) {
                continue;
            }

            offset += read;
        }

        return new Request(requestParts[0], requestParts[1], requestParts[2], headers, body);
    }

    private static byte[] readHeader(PushbackInputStream input, int maxHeaderBytes)
            throws IOException {
        final ByteArrayOutputStream header = new ByteArrayOutputStream(
                Math.min(maxHeaderBytes, READ_BUFFER_BYTES));
        final byte[] buffer = new byte[READ_BUFFER_BYTES];
        int total = 0;
        int terminatorState = 0;

        while (total < maxHeaderBytes) {
            final int read = input.read(buffer, 0, Math.min(buffer.length, maxHeaderBytes - total));

            if (read < 0) {
                throw protocolError(400, "incomplete headers");
            }

            if (read == 0) {
                continue;
            }

            for (int i = 0; i < read; i++) {
                final int value = buffer[i] & 0xFF;
                header.write(value);
                total++;

                switch (terminatorState) {
                    case 0:
                        terminatorState = value == '\r' ? 1 : 0;
                        break;
                    case 1:
                        terminatorState = value == '\n' ? 2 : value == '\r' ? 1 : 0;
                        break;
                    case 2:
                        terminatorState = value == '\r' ? 3 : 0;
                        break;
                    default:
                        terminatorState = value == '\n' ? 4 : value == '\r' ? 3 : 0;
                        break;
                }

                if (terminatorState == 4) {
                    final int remaining = read - i - 1;

                    if (remaining > 0) {
                        input.unread(buffer, i + 1, remaining);
                    }

                    return header.toByteArray();
                }
            }
        }

        throw protocolError(413, "headers too large");
    }

    private static ProtocolException protocolError(int statusCode, String message) {
        return new ProtocolException(statusCode, message);
    }

    public static final class Request {
        public final String method;
        public final String target;
        public final String version;
        public final byte[] body;

        private final Map<String, String> headers;

        private Request(String method, String target, String version,
                Map<String, String> headers, byte[] body) {
            this.method = method;
            this.target = target;
            this.version = version;
            this.headers = Collections.unmodifiableMap(new HashMap<>(headers));
            this.body = body;
        }

        public boolean isSyncPost() {
            return "POST".equals(method) && "/sync".equals(target);
        }

        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    public static final class ProtocolException extends IOException {
        public final int statusCode;

        private ProtocolException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }
    }
}
