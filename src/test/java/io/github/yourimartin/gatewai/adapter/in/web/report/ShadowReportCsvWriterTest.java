package io.github.yourimartin.gatewai.adapter.in.web.report;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;

import org.junit.jupiter.api.Test;

/** The shadow report as CSV (v4 D.4): basis and scope on its face, never a bare zero. */
class ShadowReportCsvWriterTest {

  private static String csv(ShadowReport report) {
    return ShadowReportCsvWriter.toCsv(report, ShadowReportFixtures.GENERATED);
  }

  @Test
  void theHeaderStatesWhoWhenAndOnWhatBasis() {
    String csv = csv(ShadowReportFixtures.typical("client-a"));

    assertThat(csv).startsWith("section,metric,value,unit,reference\n");
    assertThat(csv).contains("Report,Shadow client,client-a,,\n");
    assertThat(csv).contains("Report,Report generated,2026-12-02 09:30 UTC,,\n");
    assertThat(csv).contains("Would-have basis,\"" + ShadowReport.MODELLED_BASIS
        .replace("\"", "\"\"") + "\"");
    assertThat(csv).contains("Saving and wrong hits").contains("Location-based Scope 2 only");
  }

  @Test
  void everyCostNamesItsCurrencyAndBasisAndTheDifferenceIsSaidModelled() {
    String csv = csv(ShadowReportFixtures.typical("client-a"));

    assertThat(csv).contains("Paid,Cost,0.040000,EUR,pricing basis: SPLIT\n");
    assertThat(csv).contains("Would have paid (modelled),Cost,0.003000,EUR,"
        + "pricing basis: SPLIT\n");
    assertThat(csv).contains("Would have paid (modelled),Served from the cache,1,count,"
        + "\"no inference, no cost\"\n");
    assertThat(csv).contains("Comparison,Paid minus would have paid,0.037000,EUR,"
        + "modelled; not netted against the wrong-hit estimate\n");
  }

  @Test
  void ratesStateTheirSampleAndTheWrongHitEstimateItsJudge() {
    String csv = csv(ShadowReportFixtures.typical("client-a"));

    assertThat(csv).contains("Cache verdicts,Would-hit rate,25.00,%,\n");
    assertThat(csv).contains("Wrong-hit estimate (gpt-5-mini),Label,"
        + "\"judged by gpt-5-mini (rubric would-hit-v1), not by a human\"");
    assertThat(csv).contains("Wrong-hit estimate (gpt-5-mini),Judged (YES + NO),1,count,"
        + "the sample size\n");
    assertThat(csv).contains("Wrong-hit estimate (gpt-5-mini),Interval low,");
    assertThat(csv).contains("Routing mix,small,3,requests,tier CLOUD_ENTRY\n");
    assertThat(csv).contains("Routing mix,cache,1,requests,");
  }

  @Test
  void nothingToDivideIsNotAvailableNeverZero() {
    String csv = csv(ShadowReportFixtures.nothingEvaluated());

    assertThat(csv).contains("Report,Shadow client,all shadow clients (pooled),,\n");
    assertThat(csv).contains("Coverage,Requests not evaluated,2,count,\"2 of 2 observed");
    assertThat(csv).contains("Cache verdicts,Would-hit rate,n/a,%,no cache decision recorded\n");
    assertThat(csv).contains("Wrong-hit estimate,Estimate,n/a,,"
        + "no would-hit assessed in this period\n");
    assertThat(csv).contains("Paid,Pricing basis,NONE,,No evaluated requests.\n");
  }

  @Test
  void anUnaccountedSidesEmissionsCarryTheExclusionInTheMetricItself() {
    String csv = csv(ShadowReportFixtures.localOnly());

    assertThat(csv).contains("Paid,GHG emissions (location-based) [excluded from scope: no"
        + " accounted inference],0.000000,kg CO2e,");
    assertThat(csv).contains("Paid,Emissions scope,ALL_EXCLUDED,,");
    assertThat(csv).contains("Paid,Excluded from scope: local,1,inferences,"
        + "excluded from scope\n");
  }

  @Test
  void oneDatasetAlwaysRendersTheSameBytes() {
    assertThat(csv(ShadowReportFixtures.typical("client-a")))
        .isEqualTo(csv(ShadowReportFixtures.typical("client-a")));
  }
}
