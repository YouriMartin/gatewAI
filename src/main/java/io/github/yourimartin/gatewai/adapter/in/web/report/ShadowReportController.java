package io.github.yourimartin.gatewai.adapter.in.web.report;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;

import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.port.in.ShadowReportUseCase;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
 *
 * <p>{@code format=json|csv|pdf}; any other value is a 400 rather than a JSON body the
 * caller did not ask for.
 */
@RestController
class ShadowReportController {

  private static final MediaType TEXT_CSV = MediaType.parseMediaType("text/csv");
  private static final Set<String> FORMATS = Set.of("json", "csv", "pdf");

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
    String output = format.toLowerCase(Locale.ROOT);
    if (!start.isBefore(end) || !FORMATS.contains(output)) {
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
    ShadowReport report = useCase.report(start, end, clientId);
    return switch (output) {
      case "csv" -> ResponseEntity.ok()
          .contentType(TEXT_CSV)
          .header(HttpHeaders.CONTENT_DISPOSITION,
              "attachment; filename=\"shadow-report.csv\"")
          .body(ShadowReportCsvWriter.toCsv(report, Instant.now()));
      case "pdf" -> ResponseEntity.ok()
          .contentType(MediaType.APPLICATION_PDF)
          .header(HttpHeaders.CONTENT_DISPOSITION,
              "attachment; filename=\"shadow-report.pdf\"")
          .body(ShadowReportPdfWriter.toPdf(report, Instant.now()));
      default -> ResponseEntity.ok(ShadowReportResponse.of(report));
    };
  }

  private static boolean isAdmin(Authentication authentication) {
    return authentication.getAuthorities().stream()
        .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
  }
}
