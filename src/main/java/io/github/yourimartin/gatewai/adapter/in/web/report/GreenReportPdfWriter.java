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
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.carbon.GreenProvenance;
import io.github.yourimartin.gatewai.domain.model.report.CostSummary;
import io.github.yourimartin.gatewai.domain.model.report.EmissionsScope;
import io.github.yourimartin.gatewai.domain.model.report.GreenReport;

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
 * Renders a {@link GreenReport} as a sustainability-report-style PDF, structured
 * with reference to <b>ESRS E1 — Climate Change</b> (the EU CSRD climate
 * standard): a basis of preparation, energy consumption (E1-5) and estimated GHG
 * emissions (E1-6), plus supplementary resource-efficiency indicators.
 *
 * <p>Honest framing matters for CSRD: the figures are <em>estimates</em>, and
 * "avoided" emissions/cost are reported as a separate efficiency indicator —
 * <b>not</b> deducted from the GHG inventory (consistent with the GHG Protocol).
 *
 * <p>Same rule for the scope boundary (v3 lot C.1): models whose energy is
 * {@link EnergySource#NOT_ACCOUNTED} are reported as <b>excluded from scope</b> —
 * in the basis of preparation, next to the emission figures and in the model mix
 * — so a zero is never presented as a measured zero.
 *
 * <p>Since v3 lot C.5 the basis of preparation states the GHG accounting basis
 * (location-based Scope 2 only) and names any <b>assumed</b> region, and section 5
 * attributes the emissions by grid zone and by provider.
 */
final class GreenReportPdfWriter {

  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
  private static final DateTimeFormatter STAMP =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

  private GreenReportPdfWriter() {
  }

  static byte[] toPdf(GreenReport report) {
    Document document = new Document(PageSize.A4, 48, 48, 54, 48);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      PdfWriter.getInstance(document, out);
      document.open();

      header(document, report);
      basisOfPreparation(document, report);
      energySection(document, report);
      emissionsSection(document, report);
      efficiencySection(document, report);
      attributionSection(document, report);
      modelMixSection(document, report);
      footer(document);

      document.close();
    } catch (DocumentException e) {
      throw new IllegalStateException("Failed to render PDF report", e);
    }
    return out.toByteArray();
  }

  private static void header(Document doc, GreenReport report) throws DocumentException {
    Paragraph title = new Paragraph("AI Carbon Footprint Report", TITLE_FONT);
    doc.add(title);
    doc.add(new Paragraph(
        "Prepared with reference to ESRS E1 — Climate Change (CSRD)", SUBTITLE_FONT));
    doc.add(rule());

    Paragraph meta = new Paragraph();
    meta.setFont(META_FONT);
    meta.add("Reporting entity: ____________________________\n");
    meta.add("Reporting period: " + DATE.format(report.from())
        + " to " + DATE.format(report.to()) + "\n");
    meta.add("Report generated: " + STAMP.format(Instant.now()) + "\n");
    meta.add("Scope of report: greenhouse-gas emissions and energy from AI (LLM) "
        + "inference routed through the gateway.");
    meta.setSpacingBefore(8);
    meta.setSpacingAfter(6);
    doc.add(meta);
  }

  private static void basisOfPreparation(Document doc, GreenReport report)
      throws DocumentException {
    heading(doc, "1. Basis of preparation");
    doc.add(bullet("Boundary: energy and emissions attributable to LLM inference "
        + "served through the gateway. Requests answered from the semantic cache "
        + "incur no inference and therefore no emissions."));
    doc.add(bullet("GHG classification: emissions are electricity-related. They fall "
        + "under Scope 2 when the models are self-hosted, or Scope 3 (purchased "
        + "services) when served via a third-party API — classify per your "
        + "deployment."));
    doc.add(bullet("Emission factor: location-based electricity-grid carbon intensity "
        + "(gCO2e/kWh), taken from the grid that served each request. Greenhouse "
        + "gases expressed as CO2-equivalent (GWP-100)."));
    doc.add(bullet("GHG accounting basis: " + GreenReport.SCOPE_BASIS));
    doc.add(bullet("Estimation basis: energy = tokens x per-model energy intensity "
        + "(estimated coefficients); emissions = energy x grid intensity."));
    doc.add(bullet("Scope boundary: self-hosted (local) inference is EXCLUDED FROM "
        + "SCOPE — its energy is not metered by the gateway and is therefore not "
        + "estimated at all. Excluded activity is reported as such, never as a "
        + "measured zero."));
    doc.add(bullet("Emissions scope for this period: " + report.scopeNote()));
    if (report.breakdown().hasAssumedRegions()) {
      doc.add(bullet("Region attribution: " + report.assumedRegionNote()));
    }
    doc.add(bullet("Limitations: figures are estimates from indicative coefficients, "
        + "not externally assured. They are directional and intended to support, "
        + "not replace, an audited disclosure."));
  }

  private static void energySection(Document doc, GreenReport r) throws DocumentException {
    heading(doc, "2. Energy consumption (ESRS E1-5)");
    PdfPTable t = metricTable();
    metricRow(t, "Total energy consumed", fmt(r.totalEnergyKwh(), 4) + " kWh", false);
    metricRow(t, "Total energy consumed (equiv.)",
        fmt(r.totalEnergyKwh() / 1000.0, 6) + " MWh", true);
    doc.add(t);
  }

  private static void emissionsSection(Document doc, GreenReport r) throws DocumentException {
    heading(doc, "3. GHG emissions — estimated (ESRS E1-6)");
    double kg = r.totalGramsCo2() / 1000.0;
    double tonnes = r.totalGramsCo2() / 1_000_000.0;
    double perRequest = r.totalRequests() == 0 ? 0.0
        : r.totalGramsCo2() / r.totalRequests();
    if (r.emissionsScope() != EmissionsScope.ALL_ACCOUNTED) {
      doc.add(note(r.scopeNote()));
    }
    String scope = scopeSuffix(r);
    PdfPTable t = metricTable();
    metricRow(t, "GHG emissions (location-based)" + scope,
        fmt(kg, 3) + " kg CO2e", false);
    metricRow(t, "GHG emissions (equiv.)" + scope, fmt(tonnes, 6) + " t CO2e", true);
    metricRow(t, "Emissions intensity" + scope,
        fmt(perRequest, 3) + " g CO2e / request", false);
    metricRow(t, "Inferences in scope", String.valueOf(r.accountedRequests()), true);
    metricRow(t, "Inferences excluded from scope",
        String.valueOf(r.excludedRequests()), false);
    doc.add(t);
  }

  /**
   * Suffix for the avoided figure: it is derived from the same coefficients, so
   * with part of the activity unaccounted it cannot be read as complete either.
   */
  private static String avoidedScopeSuffix(GreenReport r) {
    EmissionsScope scope = r.emissionsScope();
    return scope == EmissionsScope.ALL_ACCOUNTED || scope == EmissionsScope.NO_ACTIVITY
        ? ""
        : " (basis " + EnergySource.NOT_ACCOUNTED.label() + " for "
            + r.excludedRequests() + " inference(s))";
  }

  /**
   * Suffix that keeps an emission figure from reading as measured when part or
   * all of the period is out of scope.
   */
  private static String scopeSuffix(GreenReport r) {
    return switch (r.emissionsScope()) {
      case NO_ACTIVITY, ALL_ACCOUNTED -> "";
      case ALL_EXCLUDED -> " — " + EnergySource.NOT_ACCOUNTED.label();
      case PARTIALLY_EXCLUDED -> " — excludes " + r.excludedRequests()
          + " inference(s) out of scope";
    };
  }

  private static void efficiencySection(Document doc, GreenReport r) throws DocumentException {
    heading(doc, "4. Resource efficiency (supplementary, non-inventory)");
    doc.add(note("\"Avoided\" emissions and cost quantify the effect of semantic "
        + "caching and model routing versus a premium-default baseline. Per the "
        + "GHG Protocol they are an efficiency indicator reported separately and are "
        + "NOT deducted from the GHG inventory above."));
    PdfPTable t = metricTable();
    metricRow(t, "Requests served", String.valueOf(r.totalRequests()), false);
    metricRow(t, "Cache hit rate",
        fmt(r.cacheHitRate() * 100.0, 1) + " %", true);
    metricRow(t, "Avoided emissions" + avoidedScopeSuffix(r),
        fmt(r.totalGramsCo2Avoided() / 1000.0, 3) + " kg CO2e", false);
    // Per currency, never summed across currencies (v4 B.6).
    CostSummary costs = r.costs();
    List<String> currencies = costs.costByCurrency().isEmpty() && costs.currency() != null
        ? List.of(costs.currency())
        : costs.costByCurrency().keySet().stream().sorted().toList();
    for (String currency : currencies) {
      metricRow(t, "Cost incurred (" + costs.basis() + ")",
          fmt(costs.costByCurrency().getOrDefault(currency, 0.0), 4) + " " + currency, true);
      metricRow(t, "Cost avoided (" + costs.basis() + ")",
          fmt(costs.costAvoidedByCurrency().getOrDefault(currency, 0.0), 4) + " " + currency,
          false);
    }
    doc.add(t);
    doc.add(note("Pricing: " + costs.pricingNote()));
    if (r.avoidedBasisDiffers()) {
      doc.add(note(GreenReport.AVOIDED_BASIS_NOTE));
    }
  }

  /**
   * Where the emissions were produced and by whom (v3 lot C.5), read off the stored
   * rows rather than recomputed, so an export of an old period stays true to it.
   */
  private static void attributionSection(Document doc, GreenReport r)
      throws DocumentException {
    heading(doc, "5. Emissions attribution — region and provider");
    if (r.breakdown().gramsCo2ByRegion().isEmpty()) {
      doc.add(note("No attributed activity in this period."));
      return;
    }
    PdfPTable regions = new PdfPTable(new float[]{2.4f, 1.4f, 2.2f});
    regions.setWidthPercentage(100);
    regions.setSpacingBefore(4);
    regions.addCell(th("Grid zone"));
    regions.addCell(th("kg CO2e"));
    regions.addCell(th("Region attribution"));
    boolean zebra = false;
    for (Map.Entry<String, Double> entry : r.breakdown().gramsCo2ByRegion().entrySet()) {
      String attribution = regionAttribution(r, entry.getKey());
      regions.addCell(td(entry.getKey(), LABEL_FONT, Element.ALIGN_LEFT, zebra));
      regions.addCell(td(fmt(entry.getValue() / 1000.0, 6), VALUE_FONT,
          Element.ALIGN_RIGHT, zebra));
      regions.addCell(td(attribution, LABEL_FONT, Element.ALIGN_LEFT, zebra));
      zebra = !zebra;
    }
    doc.add(regions);

    PdfPTable providers = new PdfPTable(new float[]{2.4f, 1.4f});
    providers.setWidthPercentage(100);
    providers.setSpacingBefore(8);
    providers.addCell(th("Provider"));
    providers.addCell(th("kg CO2e"));
    zebra = false;
    for (Map.Entry<String, Double> entry
        : r.breakdown().gramsCo2ByProvider().entrySet()) {
      providers.addCell(td(entry.getKey(), LABEL_FONT, Element.ALIGN_LEFT, zebra));
      providers.addCell(td(fmt(entry.getValue() / 1000.0, 6), VALUE_FONT,
          Element.ALIGN_RIGHT, zebra));
      zebra = !zebra;
    }
    doc.add(providers);
    if (r.breakdown().hasAssumedRegions()) {
      doc.add(note(r.assumedRegionNote()));
    }
  }

  /**
   * How well a zone is known. The unattributed bucket is neither known nor assumed —
   * calling it "known" would be the false claim this lot exists to prevent.
   */
  private static String regionAttribution(GreenReport r, String zone) {
    if (GreenProvenance.UNATTRIBUTED_ZONE.equals(zone)) {
      return "no region attributed";
    }
    return r.breakdown().assumedRegions().contains(zone)
        ? "assumed, not known" : "known";
  }

  private static void modelMixSection(Document doc, GreenReport r) throws DocumentException {
    heading(doc, "6. Activity breakdown — model mix");
    PdfPTable t = new PdfPTable(new float[]{3f, 1.2f, 1.2f, 2f});
    t.setWidthPercentage(100);
    t.setSpacingBefore(4);
    t.addCell(th("Model"));
    t.addCell(th("Requests"));
    t.addCell(th("Share"));
    t.addCell(th("Energy accounting"));
    boolean zebra = false;
    long total = Math.max(1L, r.totalRequests());
    for (Map.Entry<String, Long> e : r.modelMix().entrySet()) {
      double share = (e.getValue() * 100.0) / total;
      String accounting = r.excludedModelMix().containsKey(e.getKey())
          ? EnergySource.NOT_ACCOUNTED.label() : "accounted";
      t.addCell(td(e.getKey(), LABEL_FONT, Element.ALIGN_LEFT, zebra));
      t.addCell(td(String.valueOf(e.getValue()), VALUE_FONT, Element.ALIGN_RIGHT, zebra));
      t.addCell(td(fmt(share, 1) + " %", VALUE_FONT, Element.ALIGN_RIGHT, zebra));
      t.addCell(td(accounting, LABEL_FONT, Element.ALIGN_LEFT, zebra));
      zebra = !zebra;
    }
    if (r.modelMix().isEmpty()) {
      PdfPCell empty = new PdfPCell(new Phrase("No requests in this period.", BODY_FONT));
      empty.setColspan(4);
      empty.setPadding(6);
      t.addCell(empty);
    }
    doc.add(t);
  }

  private static void footer(Document doc) throws DocumentException {
    Paragraph p = new Paragraph(
        "Auto-generated by gatewAI from estimated data. Not an externally assured "
        + "disclosure — see section 1 (Basis of preparation).", SMALL_FONT);
    p.setSpacingBefore(18);
    doc.add(p);
  }
}
