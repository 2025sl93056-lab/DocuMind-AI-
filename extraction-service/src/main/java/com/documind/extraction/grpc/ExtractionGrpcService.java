package com.documind.extraction.grpc;

import com.documind.extraction.service.ExtractionProcessor;
import com.documind.grpc.DocumentRequest;
import com.documind.grpc.ExtractionResult;
import com.documind.grpc.ExtractionServiceGrpc;
import io.grpc.stub.StreamObserver;
import net.devh.boot.grpc.server.service.GrpcService;

/**
 * gRPC entry point. ingestion-service calls Extract() on the pipeline hot path;
 * that call is wrapped by a resilience4j circuit breaker on the ingestion side.
 */
@GrpcService
public class ExtractionGrpcService extends ExtractionServiceGrpc.ExtractionServiceImplBase {

    private final ExtractionProcessor processor;

    public ExtractionGrpcService(ExtractionProcessor processor) {
        this.processor = processor;
    }

    @Override
    public void extract(DocumentRequest request, StreamObserver<ExtractionResult> responseObserver) {
        responseObserver.onNext(processor.extract(request));
        responseObserver.onCompleted();
    }
}
