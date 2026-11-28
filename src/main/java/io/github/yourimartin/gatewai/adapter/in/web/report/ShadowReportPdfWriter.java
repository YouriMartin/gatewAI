package io.github.yourimartin.gatewai.adapter.in.web.report;

import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.BODY_FONT;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.LABEL_FONT;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.META_FONT;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.SMALL_FONT;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.SUBTITLE_FONT;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.TITLE_FONT;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.VALUE_FONT;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.bullet;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.fmt;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.heading;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.metricRow;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.metricTable;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.note;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.rule;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.td;
import static io.github.yourimartin.gatewai.adapter.in.web.report.ReportPdfStyle.th;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.report.CostSummary;
import io.github.yourimartin.gatewai.domain.model.report.GreenReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoute;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSide;
import io.github.yourimartin.gatewai.domain.model.shadow.WrongHitEstimate;

import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Element;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;

/**
 * Renders a {@link ShadowReport} as PDF (v4 D.4, ADR 0020), for the team deciding
 * whether to turn enforcement on.
 *
 * <p>The basis comes first, before any figure: the would-have side is modelled, the
 * saving is not netted against the wrong-hit estimate, the CO2 is location-based
 * Scope 2. The two sides then sit in one table, each with its own pricing and scope
 * note, and every rate states its sample, so no zero reads as measured.
 */
final class ShadowReportPdfWriter {

  private ShadowReportPdfWriter() {
  }

  /** @param generatedAt when the export was made, stated in its header */
  static byte[] toPdf(ShadowReport report, Instant generatedAt) {
    Document document = new Document(PageSize.A4, 48, 48, 54, 48);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      PdfWriter.getInstance(document, out);
      document.open();

      header(document, report, generatedAt);
      basis(document, report);
      coverage(document, report);
      sides(document, report);
      cache(document, report);
      wrongHits(document, report);
      routing(document, report);
      footer(document);

      document.close();
    } catch (DocumentException e) {
      throw new IllegalStateException("Failed to render PDF shadow report", e);
    }
    return out.toByteArray();
  }

  private static void header(Document doc, ShadowReport report, Instant generatedAt)
      throws DocumentException {
    doc.add(new Paragraph("Shadow Mode Report", TITLE_FONT));
    doc.add(new Paragraph("What gatewAI would have done, without changing what clients"
        + " received", SUBTITLE_FONT));
    doc.add(rule());
    Paragraph meta = new Paragraph();
    meta.setFont(META_FONT);
    meta.add("Shadow client: " + ShadowReportLabels.client(report) + "\n");
    meta.add("Reporting period: " + report.from() + " to " + report.to()
        + " (end exclusive)\n");
    meta.add("Report generated: " + ShadowReportLabels.STAMP.format(generatedAt));
    meta.setSpacingBefore(8);
    meta.setSpacingAfter(6);
    doc.add(meta);
  }

  private static void basis(Document doc, ShadowReport report) throws DocumentException {
    heading(doc, "1. Basis");
    doc.add(bullet(ShadowReport.MODELLED_BASIS));
    doc.add(bullet(ShadowReport.NOT_NETTED));
    doc.add(bullet(ShadowReport.ROUTING_VERDICT));
    doc.add(bullet("GHG accounting basis: " + GreenReport.SCOPE_BASIS));
    doc.add(bullet("Every figure is re-derived from the rows stored for the period: the"
        + " registry, the prices and the calibration in force today are not read."));
  }

  private static void coverage(Document doc, ShadowReport report) throws DocumentException {
    heading(doc, "2. Coverage");
    PdfPTable t = metricTable();
    metricRow(t, "Requests observed (served in shadow)", count(report.observed()), false);
    metricRow(t, "Requests evaluated (with a counterfactual)", count(report.evaluated()),
        true);
    metricRow(t, "Requests not evaluated", count(report.notEvaluated()), false);
    doc.add(t);
    if (report.notEvaluated() > 0) {
      doc.add(note(report.notEvaluatedNote()));
    }
  }

  private static void sides(Document doc, ShadowReport report) throws DocumentException {
    heading(doc, "3. Paid against would have paid");
    ShadowSide paid = report.paid();
    ShadowSide would = report.wouldHave();
    PdfPTable t = new PdfPTable(new float[]{3f, 1.6f, 1.6f});
    t.setWidthPercentage(100);
    t.setSpacingBefore(4);
    t.addCell(th("Metric"));
    t.addCell(th("Paid"));
    t.addCell(th("Would have paid (modelled)"));
    boolean zebra = false;
    zebra = pair(t, "Requests", count(paid.requests()), count(would.requests()), zebra);
    zebra = pair(t, "Served from the cache", count(paid.servedFromCache()),
        count(would.servedFromCache()), zebra);
    for (String currency : currencies(paid.costs(), would.costs())) {
      zebra = pair(t, "Cost (" + currency + ")", cost(paid.costs(), currency),
          cost(would.costs(), currency), zebra);
    }
    zebra = pair(t, "Pricing basis", paid.costs().basis(), would.costs().basis(), zebra);
    zebra = pair(t, "Energy (kWh)", fmt(paid.energyKwh(), 6)
        + ShadowReportLabels.scopeSuffix(paid), fmt(would.energyKwh(), 6)
        + ShadowReportLabels.scopeSuffix(would), zebra);
    zebra = pair(t, "GHG emissions (kg CO2e, location-based)",
        fmt(paid.gramsCo2() / 1000.0, 6) + ShadowReportLabels.scopeSuffix(paid),
        fmt(would.gramsCo2() / 1000.0, 6) + ShadowReportLabels.scopeSuffix(would), zebra);
    pair(t, "Emissions scope", paid.emissionsScope().name(), would.emissionsScope().name(),
        zebra);
    doc.add(t);
    doc.add(note("Paid, pricing: " + paid.pricingNote()));
    doc.add(note("Paid, emissions: " + paid.scopeNote()));
    doc.add(note("Would have paid, pricing: " + would.pricingNote()));
    doc.add(note("Would have paid, emissions: " + would.scopeNote()));
    excluded(doc, "Paid", paid);
    excluded(doc, "Would have paid", would);

    PdfPTable difference = metricTable();
    boolean shade = false;
    for (Map.Entry<String, Double> entry : report.costDifferenceByCurrency().entrySet()) {
      metricRow(difference, "Paid minus would have paid (" + entry.getKey() + ")",
          fmt(entry.getValue(), 6), shade);
      shade = !shade;
    }
    if (!report.costDifferenceByCurrency().isEmpty()) {
      doc.add(difference);
      doc.add(note("Modelled, and not netted against the wrong-hit estimate (section 5)."));
    }
  }

  private static void excluded(Document doc, String side, ShadowSide figures)
      throws DocumentException {
    for (Map.Entry<String, Long> entry : figures.excludedModelMix().entrySet()) {
      doc.add(note(side + ": " + entry.getKey() + ", " + entry.getValue()
          + " inference(s) " + EnergySource.NOT_ACCOUNTED.label() + "."));
    }
  }

  private static void cache(Document doc, ShadowReport report) throws DocumentException {
    heading(doc, "4. Cache verdicts");
    PdfPTable t = metricTable();
    metricRow(t, "Cache decisions (SHADOW)", count(report.cacheDecided()), false);
    metricRow(t, "Would-hits", count(report.wouldHits()), true);
    metricRow(t, "Would-hit rate", percent(report.wouldHitRate()), false);
    boolean zebra = true;
    for (Map.Entry<CacheOutcome, Long> entry : new TreeMap<>(report.cacheOutcomes()).entrySet()) {
      metricRow(t, "Outcome " + entry.getKey(), count(entry.getValue()), zebra);
      zebra = !zebra;
    }
    doc.add(t);
    if (report.wouldHitRate() == null) {
      doc.add(note("No cache decision recorded for the observed requests: no rate."));
    }
  }

  private static void wrongHits(Document doc, ShadowReport report) throws DocumentException {
    heading(doc, "5. Would the cached answers have been right?");
    List<WrongHitEstimate> estimates = report.wrongHits();
    if (estimates.isEmpty()) {
      doc.add(note("No would-hit was assessed in this period: no estimate."));
      return;
    }
    PdfPTable t = new PdfPTable(new float[]{2.6f, 1f, 1f, 1.1f, 1.8f});
    t.setWidthPercentage(100);
    t.setSpacingBefore(4);
    t.addCell(th("Judge"));
    t.addCell(th("Judged"));
    t.addCell(th("NO"));
    t.addCell(th("Rate"));
    t.addCell(th("Wilson 95 %"));
    boolean zebra = false;
    for (WrongHitEstimate estimate : estimates) {
      String judge = estimate.counts().judgeModel() == null ? "not judged"
          : estimate.counts().judgeModel() + " (" + estimate.counts().rubricVersion() + ")";
      String interval = estimate.interval() == null ? "n/a"
          : percent(estimate.interval().low()) + " – " + percent(estimate.interval().high());
      t.addCell(td(judge, LABEL_FONT, Element.ALIGN_LEFT, zebra));
      t.addCell(td(count(estimate.judged()), VALUE_FONT, Element.ALIGN_RIGHT, zebra));
      t.addCell(td(count(estimate.counts().no()), VALUE_FONT, Element.ALIGN_RIGHT, zebra));
      t.addCell(td(percent(estimate.rate()), VALUE_FONT, Element.ALIGN_RIGHT, zebra));
      t.addCell(td(interval, VALUE_FONT, Element.ALIGN_RIGHT, zebra));
      zebra = !zebra;
    }
    doc.add(t);
    for (WrongHitEstimate estimate : estimates) {
      doc.add(note(estimate.label() + "; " + estimate.counts().unsure()
          + " UNSURE, excluded from the rate; " + estimate.counts().wouldHits()
          + " would-hit(s) assessed."));
    }
  }

  private static void routing(Document doc, ShadowReport report) throws DocumentException {
    heading(doc, "6. Routing mix gatewAI would have applied");
    PdfPTable t = new PdfPTable(new float[]{2.4f, 1f, 2.6f});
    t.setWidthPercentage(100);
    t.setSpacingBefore(4);
    t.addCell(th("Route"));
    t.addCell(th("Requests"));
    t.addCell(th("Note"));
    boolean zebra = false;
    for (ShadowRoute route : report.routingMix()) {
      t.addCell(td(route.route(), LABEL_FONT, Element.ALIGN_LEFT, zebra));
      t.addCell(td(count(route.requests()), VALUE_FONT, Element.ALIGN_RIGHT, zebra));
      t.addCell(td(ShadowReportLabels.routeNote(route), LABEL_FONT, Element.ALIGN_LEFT,
          zebra));
      zebra = !zebra;
    }
    if (report.routingMix().isEmpty()) {
      PdfPCell empty = new PdfPCell(new Phrase("No routing verdict in this period.",
          BODY_FONT));
      empty.setColspan(3);
      empty.setPadding(6);
      t.addCell(empty);
    }
    doc.add(t);
    doc.add(note(report.routingUndecided() + " observed request(s) have no routing"
        + " verdict recorded."));
  }

  private static void footer(Document doc) throws DocumentException {
    Paragraph p = new Paragraph("Auto-generated by gatewAI from stored shadow-mode rows."
        + " The would-have figures are modelled; see section 1 (Basis).", SMALL_FONT);
    p.setSpacingBefore(18);
    doc.add(p);
  }

  private static boolean pair(PdfPTable t, String label, String paid, String would,
                              boolean zebra) {
    t.addCell(td(label, LABEL_FONT, Element.ALIGN_LEFT, zebra));
    t.addCell(td(paid, VALUE_FONT, Element.ALIGN_RIGHT, zebra));
    t.addCell(td(would, VALUE_FONT, Element.ALIGN_RIGHT, zebra));
    return !zebra;
  }

  /** Both sides' currencies, sorted; the paid side's own when neither has a row. */
  private static List<String> currencies(CostSummary paid, CostSummary would) {
    TreeSet<String> currencies = new TreeSet<>(paid.costByCurrency().keySet());
    currencies.addAll(would.costByCurrency().keySet());
    if (currencies.isEmpty() && paid.currency() != null) {
      currencies.add(paid.currency());
    }
    return List.copyOf(currencies);
  }

  private static String cost(CostSummary costs, String currency) {
    return fmt(costs.costByCurrency().getOrDefault(currency, 0.0), 6);
  }

  private static String count(long value) {
    return String.valueOf(value);
  }

  private static String percent(Double share) {
    return share == null ? "n/a" : fmt(share * 100.0, 2) + " %";
  }
}
