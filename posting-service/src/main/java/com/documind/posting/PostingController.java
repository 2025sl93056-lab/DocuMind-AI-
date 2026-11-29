package com.documind.posting;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/postings")
public class PostingController {

    private final PostingRepository repository;

    public PostingController(PostingRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> getPosting(@PathVariable("id") String id) {
        return repository.findById(id)
                .<ResponseEntity<Map<String, Object>>>map(p -> ResponseEntity.ok(Map.of(
                        "documentId", p.getDocumentId(),
                        "payload", p.getPayload(),
                        "postedAt", p.getPostedAt().toString())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
