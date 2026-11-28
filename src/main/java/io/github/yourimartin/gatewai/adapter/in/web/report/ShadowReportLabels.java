package io.github.yourimartin.gatewai.adapter.in.web.report;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoute;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSide;

/** The wording the shadow report's CSV and PDF share (v4 D.4), so they cannot disagree. */
final class ShadowReportLabels {

  static final DateTimeFormatter STAMP =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

  private ShadowReportLabels() {
  }

  /** Whom the report is about: one client, or every shadow client pooled. */
  static String client(ShadowReport report) {
    return report.clientId() == null ? "all shadow clients (pooled)" : report.clientId();
  }

  /**
   * Appended to a side's energy and emission figures, so a zero never stands bare: it
   * names the inferences the figure leaves out.
   */
  static String scopeSuffix(ShadowSide side) {
    return switch (side.emissionsScope()) {
      case NO_ACTIVITY, ALL_ACCOUNTED -> "";
      case ALL_EXCLUDED -> " [" + EnergySource.NOT_ACCOUNTED.label()
          + ": no accounted inference]";
      case PARTIALLY_EXCLUDED -> " [excludes " + side.excludedInferences()
          + " inference(s) out of scope]";
    };
  }

  /** What a routing-mix bucket is. */
  static String routeNote(ShadowRoute route) {
    return switch (route.route()) {
      case ShadowRoute.CACHE -> "would-hits: served from the cache, no model called";
      case ShadowRoute.PASS_THROUGH -> "the chain cannot honour them: passed through";
      default -> route.tier() == null ? "" : "tier " + route.tier().name();
    };
  }
}
