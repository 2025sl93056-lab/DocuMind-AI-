package com.documind.ingestion.grpc;

import com.documind.grpc.DocumentRequest;
import com.documind.grpc.ExtractionResult;
import com.documind.grpc.ExtractionServiceGrpc;
import com.documind.grpc.ExtractionStatus;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
public class ExtractionGrpcClient {

    private static final Logger log = LoggerFactory.getLogger(ExtractionGrpcClient.class);

    @GrpcClient("extraction-service")
    private ExtractionServiceGrpc.ExtractionServiceBlockingStub stub;

    // Per-call gRPC deadline. Default 2s matches the circuit-breaker spec (fast-fail on the
    // mock path). Raise it (EXTRACTION_GRPC_DEADLINE_SECONDS) when a slower real AI provider
    // is configured so legitimate inference latency isn't counted as a breaker failure.
    @Value("${extraction.grpc.deadline-seconds:2}")
    private long deadlineSeconds;

    // Circuit breaker: window=10, failure-rate=50%, open-wait=10s, half-open=3 trials
    @CircuitBreaker(name = "extractionService", fallbackMethod = "extractionFallback")
    public ExtractionResult extract(DocumentRequest request) {
        return stub.withDeadlineAfter(deadlineSeconds, TimeUnit.SECONDS).extract(request);
    }

    private ExtractionResult extractionFallback(DocumentRequest request, Throwable t) {
        log.warn("Extraction circuit breaker fired for document {}: {}",
                request.getDocumentId(), t.getMessage());
        return ExtractionResult.newBuilder()
                .setDocumentId(request.getDocumentId())
                .setStatus(ExtractionStatus.PENDING)
                .setMessage("Circuit open: " + t.getClass().getSimpleName())
                .build();
    }
}
