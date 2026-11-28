package io.github.yourimartin.gatewai.domain.port.in;

import java.time.Instant;

import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;

/** The shadow report (v4 D.4, ADR 0020). */
public interface ShadowReportUseCase {

  /**
   * What shadow mode observed over {@code [from, to)}, re-derived from stored rows.
   *
   * @param clientId the shadow client, or null for all of them pooled; who may ask
   *                 for which is the caller's to enforce
   * @throws IllegalArgumentException when {@code from} is not before {@code to}
   */
  ShadowReport report(Instant from, Instant to, String clientId);
}
