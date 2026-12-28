package local.lgtm.backend.execution;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Publishes one directory to IPFS through Kubo's RPC API (POST /api/v0/add).
 * Exactly two files are sent, the source file and output.txt: no metadata, paths or request details.
 */
@Component
public class IpfsClient {

    static final String OUTPUT_NAME = "output.txt";

    /** A CID is base32/base58 text. Anything else in a Kubo answer is not used to build a link. */
    private static final Pattern CID = Pattern.compile("[A-Za-z0-9]{40,120}");
    /** The wrapping directory is the entry with an empty name. */
    private static final Pattern DIRECTORY_ENTRY =
            Pattern.compile("\\{[^{}]*\"Name\"\\s*:\\s*\"\"[^{}]*\\}");
    private static final Pattern HASH = Pattern.compile("\"Hash\"\\s*:\\s*\"([^\"]+)\"");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final URI addEndpoint;
    private final String gatewayUrl;
    private final Duration timeout;

    public IpfsClient(@Value("${lgtm.ipfs.api-url}") String apiUrl,
                      @Value("${lgtm.ipfs.gateway-url}") String gatewayUrl,
                      @Value("${lgtm.ipfs.timeout-seconds}") long timeoutSeconds) {
        this.addEndpoint = URI.create(strip(apiUrl)
                + "/api/v0/add?wrap-with-directory=true&cid-version=1&pin=true");
        this.gatewayUrl = strip(gatewayUrl);
        this.timeout = Duration.ofSeconds(timeoutSeconds);
    }

    /** @return the CID of the directory holding both files. */
    String publish(String filename, String source, String output) throws IOException, InterruptedException {
        String boundary = "lgtm-" + UUID.randomUUID();
        HttpRequest request = HttpRequest.newBuilder(addEndpoint)
                .timeout(timeout)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(BodyPublishers.ofByteArray(
                        multipart(boundary, Map.of(filename, source, OUTPUT_NAME, output))))
                .build();

        HttpResponse<String> response = http.send(request, BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("IPFS node answered HTTP " + response.statusCode());
        }
        // Kubo answers with one JSON object per line: each file, then the directory.
        Matcher entry = DIRECTORY_ENTRY.matcher(response.body());
        if (entry.find()) {
            Matcher hash = HASH.matcher(entry.group());
            if (hash.find() && CID.matcher(hash.group(1)).matches()) {
                return hash.group(1);
            }
        }
        throw new IOException("IPFS node did not return a directory CID");
    }

    String linkFor(String cid) {
        return gatewayUrl + "/ipfs/" + cid;
    }

    private static byte[] multipart(String boundary, Map<String, String> files) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (Map.Entry<String, String> file : files.entrySet()) {
            body.write(("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"" + file.getKey() + "\"\r\n"
                    + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.write(file.getValue().getBytes(StandardCharsets.UTF_8));
            body.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return body.toByteArray();
    }

    private static String strip(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
