package com.offlineupi.gateway.ingest;

import com.offlineupi.gateway.auth.BridgeAuthFilter;
import com.offlineupi.gateway.ingest.IngestModels.IngestResponse;
import com.offlineupi.gateway.ingest.IngestModels.UploadRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/bridge")
class IngestController {

    private final IngestService ingest;

    IngestController(IngestService ingest) {
        this.ingest = ingest;
    }

    /** 202 Accepted: the packets are durably queued for settlement, not yet settled. */
    @PostMapping("/packets")
    ResponseEntity<IngestResponse> upload(@RequestAttribute(BridgeAuthFilter.BRIDGE_ID_ATTRIBUTE) String bridgeId,
                                          @Valid @RequestBody UploadRequest request) {
        return ResponseEntity.accepted().body(ingest.ingest(bridgeId, request.packets()));
    }

    @ExceptionHandler(IngestException.RateLimited.class)
    ResponseEntity<ProblemDetail> rateLimited(IngestException e) {
        return problem(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", e.getMessage(), "1");
    }

    @ExceptionHandler(IngestException.Overloaded.class)
    ResponseEntity<ProblemDetail> overloaded(IngestException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "OVERLOADED", e.getMessage(), "5");
    }

    @ExceptionHandler(IngestException.BadRequest.class)
    ResponseEntity<ProblemDetail> badRequest(IngestException e) {
        return problem(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e.getMessage(), null);
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, String detail,
                                                         String retryAfterSeconds) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setProperty("code", code);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (retryAfterSeconds != null) {
            response.header(HttpHeaders.RETRY_AFTER, retryAfterSeconds);
        }
        return response.body(body);
    }
}
