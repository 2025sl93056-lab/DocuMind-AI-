package com.documind.validation;

import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/validate")
public class ValidationController {

    private final ValidationService service;

    public ValidationController(ValidationService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> validate(@Valid @RequestBody ValidateRequest request) {
        ValidationResult result = service.validate(request);
        Map<String, Object> body = Map.of(
                "documentId", result.getDocumentId(),
                "outcome", result.getOutcome(),
                "errors", result.getErrors() == null ? "" : result.getErrors());
        // 200 whether PASS or FAIL — validation ran successfully either way.
        return ResponseEntity.ok(body);
    }
}
