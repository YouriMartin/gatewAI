package io.github.yourimartin.gatewai.adapter.in.web.report;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;

import io.github.yourimartin.gatewai.domain.port.in.ShadowReportUseCase;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The shadow report (v4 D.4, ADR 0020): what a shadow client paid against what it
 * would have paid, the would-hit and wrong-hit rates and the routing mix, re-derived
 * from stored rows.
 *
 * <p>Who reads what (ADR 0020, point 7): an admin key reads any client, or every
 * shadow client pooled when it names none. Any other key reads its own client only:
 * the report carries a per-client wrong-hit estimate, which D.2 keeps admin-only
 * across clients. Naming another client is a 403, never an empty report.
 */
@RestController
class ShadowReportController {

  private final ShadowReportUseCase useCase;

  ShadowReportController(ShadowReportUseCase useCase) {
    this.useCase = useCase;
  }

  @GetMapping("/v1/reports/shadow")
  ResponseEntity<?> report(@RequestParam String from,
                           @RequestParam String to,
                           @RequestParam(required = false) String client,
                           @RequestParam(defaultValue = "json") String format,
                           Authentication authentication) {
    Instant start;
    Instant end;
    try {
      start = Instant.parse(from);
      end = Instant.parse(to);
    } catch (DateTimeParseException e) {
      return ResponseEntity.badRequest().build();
    }
    if (!start.isBefore(end) || !"json".equals(format.toLowerCase(Locale.ROOT))) {
      return ResponseEntity.badRequest().build();
    }
    String requested = client == null || client.isBlank() ? null : client.strip();
    String clientId;
    if (isAdmin(authentication)) {
      clientId = requested;
    } else if (requested == null || requested.equals(authentication.getName())) {
      clientId = authentication.getName();
    } else {
      return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
    }
    return ResponseEntity.ok(ShadowReportResponse.of(useCase.report(start, end, clientId)));
  }

  private static boolean isAdmin(Authentication authentication) {
    return authentication.getAuthorities().stream()
        .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
  }
}
