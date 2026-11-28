package io.github.yourimartin.gatewai.adapter.in.web.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;

import org.junit.jupiter.api.Test;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;

/** The shadow report as PDF (v4 D.4): the basis first, every figure with its note. */
class ShadowReportPdfWriterTest {

  private static byte[] pdf(ShadowReport report) {
    return ShadowReportPdfWriter.toPdf(report, ShadowReportFixtures.GENERATED);
  }

  @Test
  void rendersAPdf() {
    byte[] pdf = pdf(ShadowReportFixtures.typical("client-a"));

    assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
  }

  @Test
  void statesTheBasisBeforeAnyFigure() throws IOException {
    String text = text(pdf(ShadowReportFixtures.typical("client-a")));

    assertThat(text).contains("Shadow Mode Report").contains("Shadow client: client-a")
        .contains("Report generated: 2026-12-02 09:30 UTC");
    assertThat(text.indexOf("modelled, not measured"))
        .isPositive().isLessThan(text.indexOf("Paid against would have paid"));
    assertThat(text).contains("not netted").contains("Location-based Scope 2 only");
  }

  @Test
  void bothSidesCarryTheirPricingAndScopeNotes() throws IOException {
    String text = text(pdf(ShadowReportFixtures.typical("client-a")));

    assertThat(text).contains("Would have paid (modelled)").contains("Cost (EUR)")
        .contains("Paid, pricing:").contains("Would have paid, emissions:")
        .contains("served from the cache: no inference, no cost")
        .contains("Paid minus would have paid (EUR)");
    assertThat(text).contains("judged by gpt-5-mini (rubric would-hit-v1), not by a human")
        .contains("UNSURE, excluded from the rate");
    assertThat(text).contains("small").contains("tier CLOUD_ENTRY");
  }

  @Test
  void nothingToDivideIsSaidRatherThanShownAsZero() throws IOException {
    String text = text(pdf(ShadowReportFixtures.nothingEvaluated()));

    assertThat(text).contains("all shadow clients (pooled)")
        .contains("No cache decision recorded for the observed requests: no rate.")
        .contains("No would-hit was assessed in this period: no estimate.")
        .contains("No routing verdict in this period.")
        .contains("2 of 2 observed request(s) were not evaluated");
  }

  @Test
  void anUnaccountedSideNamesItsExcludedModel() throws IOException {
    String text = text(pdf(ShadowReportFixtures.localOnly()));

    assertThat(text).contains("excluded from scope: no accounted inference")
        .contains("local, 1 inference(s) excluded from scope");
  }

  private static String text(byte[] pdf) throws IOException {
    PdfReader reader = new PdfReader(pdf);
    try {
      PdfTextExtractor extractor = new PdfTextExtractor(reader);
      StringBuilder text = new StringBuilder();
      for (int page = 1; page <= reader.getNumberOfPages(); page++) {
        text.append(extractor.getTextFromPage(page)).append('\n');
      }
      return text.toString().replaceAll("\\s+", " ");
    } finally {
      reader.close();
    }
  }
}
