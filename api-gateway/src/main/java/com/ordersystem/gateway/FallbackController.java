package com.ordersystem.gateway;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where the gateway sends a request when the circuit breaker for a route is
 * open (or the service timed out). The client gets a clean 503 straight away
 * instead of waiting on a service that is clearly struggling.
 *
 * For POST /api/orders the client should retry later with the SAME
 * Idempotency-Key. If the original request did reach the order service before
 * the timeout, the retry just returns that order instead of creating a second one.
 */
@RestController
@RequestMapping("/fallback")
public class FallbackController {

    @RequestMapping("/{service}")
    public ResponseEntity<ProblemDetail> fallback(@PathVariable String service) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                service + " is not responding right now. Please retry in a few seconds.");
        problem.setTitle("Service unavailable");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(problem);
    }
}
