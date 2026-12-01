package com.documind.ingestion.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

/**
 * Read-only passthrough used only by the bundled test console (static/index.html).
 * It lets the single-origin UI display the final posting record without the browser
 * having to make a cross-origin call to posting-service. The call runs server-side
 * over the internal service DNS name, so no CORS is involved.
 */
@RestController
public class UiController {

    private final RestTemplate restTemplate;
    private final String postingUrl;

    public UiController(RestTemplate restTemplate,
                        @Value("${posting.service.url:http://posting-service:8083}") String postingUrl) {
        this.restTemplate = restTemplate;
        this.postingUrl = postingUrl;
    }

    @GetMapping(value = "/ui/posting/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> posting(@PathVariable String id) {
        try {
            return restTemplate.getForEntity(postingUrl + "/postings/" + id, String.class);
        } catch (RestClientResponseException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(e.getResponseBodyAsString());
        } catch (Exception e) {
            return ResponseEntity.status(502)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"posting-service unreachable\"}");
        }
    }
}
