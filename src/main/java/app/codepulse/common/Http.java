package app.codepulse.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Small JSON/HTML HTTP helper used by the platform fetchers. Honours the JVM proxy settings. */
@Component
public class Http {
    public static final String UA = "Mozilla/5.0 (compatible; CodePulseBot/0.1)";

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ObjectMapper mapper;

    public Http(ObjectMapper mapper) { this.mapper = mapper; }

    public String get(String url) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
                .GET().build();
        return send(req, url);
    }

    public JsonNode getJson(String url) {
        return parse(get(url), url);
    }

    public JsonNode postJson(String url, Object body, String... headers) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", UA)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json");
            for (int i = 0; i + 1 < headers.length; i += 2) b.header(headers[i], headers[i + 1]);
            b.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            return parse(send(b.build(), url), url);
        } catch (IOException e) {
            throw new FetchException("Could not encode request to " + url, e);
        }
    }

    private String send(HttpRequest req, String url) {
        try {
            HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 404) throw new FetchException.NotFound(url);
            if (res.statusCode() >= 400) throw new FetchException("HTTP " + res.statusCode() + " from " + host(url));
            return res.body();
        } catch (IOException e) {
            throw new FetchException("Network error calling " + host(url), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FetchException("Interrupted calling " + host(url), e);
        }
    }

    private JsonNode parse(String body, String url) {
        try {
            return mapper.readTree(body);
        } catch (IOException e) {
            throw new FetchException("Unexpected response from " + host(url), e);
        }
    }

    private static String host(String url) {
        return URI.create(url).getHost();
    }
}
