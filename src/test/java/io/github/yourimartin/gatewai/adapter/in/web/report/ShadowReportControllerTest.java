package io.github.yourimartin.gatewai.adapter.in.web.report;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.github.yourimartin.gatewai.adapter.in.web.security.ApiKeyAuthentication;
import io.github.yourimartin.gatewai.adapter.in.web.security.SecurityConfig;
import io.github.yourimartin.gatewai.domain.model.carbon.EnergySource;
import io.github.yourimartin.gatewai.domain.model.decision.CacheOutcome;
import io.github.yourimartin.gatewai.domain.model.llm.PricingBasis;
import io.github.yourimartin.gatewai.domain.model.routing.DecisionReason;
import io.github.yourimartin.gatewai.domain.model.routing.ModelTier;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowReport;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowRoutingRow;
import io.github.yourimartin.gatewai.domain.model.shadow.ShadowSideRow;
import io.github.yourimartin.gatewai.domain.model.shadow.WouldHitCounts;
import io.github.yourimartin.gatewai.domain.port.in.ShadowReportUseCase;
import io.github.yourimartin.gatewai.domain.port.out.ApiClientRepository;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** {@code GET /v1/reports/shadow} (v4 D.4, ADR 0020): who reads what, and the JSON. */
@WebMvcTest(ShadowReportController.class)
@Import(SecurityConfig.class)
class ShadowReportControllerTest {

  private static final String FROM = "2026-11-01T00:00:00Z";
  private static final String TO = "2026-12-01T00:00:00Z";

  @Autowired
  private MockMvc mockMvc;

  @MockitoBean
  private ShadowReportUseCase useCase;

  @MockitoBean
  private ApiClientRepository apiClientRepository;

  private static ApiKeyAuthentication client(String id) {
    return new ApiKeyAuthentication(id, "app");
  }

  private static ApiKeyAuthentication admin() {
    return new ApiKeyAuthentication("admin-id", "admin",
        List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
  }

  private static ShadowReport report(String clientId) {
    return ShadowReport.of(Instant.parse(FROM), Instant.parse(TO), clientId, 5, 4,
        List.of(new ShadowSideRow("gpt-5", "EUR", PricingBasis.SPLIT, EnergySource.MODELLED,
            false, 4, 0.04, 0.004, 1.2, 0)),
        List.of(new ShadowSideRow(null, "EUR", PricingBasis.NONE, EnergySource.NOT_ACCOUNTED,
                true, 1, 0, 0, 0, 0),
            new ShadowSideRow("small", "EUR", PricingBasis.SPLIT, EnergySource.MODELLED,
                false, 3, 0.003, 0.001, 0.3, 0)),
        Map.of(CacheOutcome.HIT, 1L, CacheOutcome.MISS, 3L),
        List.of(new ShadowRoutingRow(ModelTier.CLOUD_ENTRY, "small", DecisionReason.MATCH, 3)),
        List.of(new WouldHitCounts(clientId, "judge", "v1", 1, 0.97, 0, 1, 0, 0, 0)), "EUR");
  }

  @Test
  void aClientReadsItsOwnReportWhenItNamesNone() throws Exception {
    when(useCase.report(any(), any(), eq("client-a"))).thenReturn(report("client-a"));

    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .with(authentication(client("client-a"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.client_id").value("client-a"))
        .andExpect(jsonPath("$.pooled").value(false));
  }

  @Test
  void aClientNamingAnotherIsForbiddenAndNothingIsRead() throws Exception {
    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .param("client", "client-b")
            .with(authentication(client("client-a"))))
        .andExpect(status().isForbidden());

    verifyNoInteractions(useCase);
  }

  @Test
  void anAdminReadsAnyClientOrEveryShadowClientPooled() throws Exception {
    when(useCase.report(any(), any(), eq("client-b"))).thenReturn(report("client-b"));
    when(useCase.report(any(), any(), isNull())).thenReturn(report(null));

    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .param("client", "client-b").with(authentication(admin())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.client_id").value("client-b"));
    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .with(authentication(admin())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.client_id").value(nullValue()))
        .andExpect(jsonPath("$.pooled").value(true));

    verify(useCase).report(Instant.parse(FROM), Instant.parse(TO), null);
  }

  @Test
  void everyFigureTravelsWithItsBasisAndScope() throws Exception {
    when(useCase.report(any(), any(), eq("client-a"))).thenReturn(report("client-a"));

    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .with(authentication(client("client-a"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.observed").value(5))
        .andExpect(jsonPath("$.evaluated").value(4))
        .andExpect(jsonPath("$.not_evaluated").value(1))
        .andExpect(jsonPath("$.not_evaluated_note").isNotEmpty())
        .andExpect(jsonPath("$.paid.currency").value("EUR"))
        .andExpect(jsonPath("$.paid.total_cost").value(0.04))
        .andExpect(jsonPath("$.paid.pricing_basis").value("SPLIT"))
        .andExpect(jsonPath("$.paid.emissions_scope").value("ALL_ACCOUNTED"))
        .andExpect(jsonPath("$.would_have.served_from_cache").value(1))
        .andExpect(jsonPath("$.would_have.pricing_note").isNotEmpty())
        .andExpect(jsonPath("$.would_have.emissions_scope_note").isNotEmpty())
        .andExpect(jsonPath("$.cost_difference_by_currency.EUR").value(0.037))
        .andExpect(jsonPath("$.would_hit_rate").value(0.25))
        .andExpect(jsonPath("$.routing_mix[0].route").value("small"))
        .andExpect(jsonPath("$.routing_mix[0].tier").value("CLOUD_ENTRY"))
        .andExpect(jsonPath("$.routing_mix[1].route").value("cache"))
        .andExpect(jsonPath("$.wrong_hits[0].label").isNotEmpty())
        .andExpect(jsonPath("$.wrong_hits[0].confidence").value(0.95))
        .andExpect(jsonPath("$.modelled_basis").isNotEmpty())
        .andExpect(jsonPath("$.not_netted").isNotEmpty())
        .andExpect(jsonPath("$.scope_basis").isNotEmpty());
  }

  @Test
  void exportsCsvAndPdfUnderTheSameAccessRules() throws Exception {
    when(useCase.report(any(), any(), eq("client-a"))).thenReturn(report("client-a"));

    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .param("format", "csv").with(authentication(client("client-a"))))
        .andExpect(status().isOk())
        .andExpect(content().contentType("text/csv"))
        .andExpect(header().string("Content-Disposition",
            "attachment; filename=\"shadow-report.csv\""))
        .andExpect(content().string(containsString("Report,Shadow client,client-a,,")));
    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .param("format", "PDF").with(authentication(client("client-a"))))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_PDF));
    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .param("format", "csv").param("client", "client-b")
            .with(authentication(client("client-a"))))
        .andExpect(status().isForbidden());
  }

  @Test
  void aBadPeriodOrAnUnknownFormatIsABadRequest() throws Exception {
    mockMvc.perform(get("/v1/reports/shadow").param("from", "yesterday").param("to", TO)
            .with(authentication(client("client-a"))))
        .andExpect(status().isBadRequest());
    mockMvc.perform(get("/v1/reports/shadow").param("from", TO).param("to", FROM)
            .with(authentication(client("client-a"))))
        .andExpect(status().isBadRequest());
    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO)
            .param("format", "xlsx").with(authentication(client("client-a"))))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(useCase);
  }

  @Test
  void anUnauthenticatedCallIsRefused() throws Exception {
    mockMvc.perform(get("/v1/reports/shadow").param("from", FROM).param("to", TO))
        .andExpect(status().isUnauthorized());
  }
}
