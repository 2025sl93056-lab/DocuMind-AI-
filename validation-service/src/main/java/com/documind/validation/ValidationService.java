package com.documind.validation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies business rules; on PASS, persists the result and publishes {@code doc.validated}.
 * On FAIL, persists the result and publishes nothing.
 */
@Service
public class ValidationService {

    private final ValidationResultRepository repository;
    private final KafkaTemplate<String, DocValidated> kafkaTemplate;

    public ValidationService(ValidationResultRepository repository,
                             KafkaTemplate<String, DocValidated> kafkaTemplate) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
    }

    @Transactional
    public ValidationResult validate(ValidateRequest request) {
        List<String> errors = applyRules(request);

        if (errors.isEmpty()) {
            ValidationResult result = repository.save(
                    new ValidationResult(request.documentId(), "PASS", null));
            DocValidated event = new DocValidated(
                    request.documentId(), request.fields(), Instant.now());
            kafkaTemplate.send(KafkaConfig.TOPIC, request.documentId(), event);
            return result;
        }

        return repository.save(
                new ValidationResult(request.documentId(), "FAIL", String.join("; ", errors)));
    }

    /** Simple, demonstrable business rules — extend as needed. */
    private List<String> applyRules(ValidateRequest request) {
        List<String> errors = new ArrayList<>();
        Map<String, Object> fields = request.fields();

        if (fields == null || fields.isEmpty()) {
            errors.add("no extracted fields present");
            return errors;
        }
        if (isBlank(fields.get("vendor"))) {
            errors.add("vendor is required");
        }
        if (isBlank(fields.get("invoiceNumber"))) {
            errors.add("invoiceNumber is required");
        }
        if (!isPositiveAmount(fields.get("amount"))) {
            errors.add("amount must be a positive number");
        }
        return errors;
    }

    private boolean isBlank(Object value) {
        return value == null || value.toString().isBlank();
    }

    private boolean isPositiveAmount(Object value) {
        if (value == null) {
            return false;
        }
        try {
            return Double.parseDouble(value.toString()) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
