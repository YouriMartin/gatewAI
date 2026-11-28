package io.github.yourimartin.gatewai.adapter.in.web.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import io.github.yourimartin.gatewai.adapter.in.web.security.ApiKeyAuthentication;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The shadow report's golden test (v4 D.4 acceptance): a fixed dataset in Postgres,
 * the real endpoint, and the JSON and CSV it returns pinned to committed files.
 *
 * <p>Two checks, so a golden file cannot pin a wrong answer by accident: the figures
 * re-derived by hand from {@code golden-dataset.sql} are asserted first, then the
 * whole output is compared with {@code golden-*.json} / {@code golden-*.csv}. A
 * double compares within 1e-9, since the database's float sums may round
 * differently; the CSV, formatted to fixed decimals, compares exactly, its
 * generation stamp aside.
 *
 * <p>To regenerate the files after a deliberate change: {@code ./mvnw -Pit test
 * -Dtest=ShadowReportGoldenTest -Dgolden.update=true}, then read the diff before
 * committing it. Needs Postgres, so {@code @Tag("integration")}.
 */
@Tag("integration")
@SpringBootTest(properties = "spring.profiles.active=mock")
@AutoConfigureMockMvc
@Sql(scripts = "/shadow-report/golden-dataset.sql")
@Sql(scripts = "/shadow-report/golden-cleanup.sql",
    executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
class ShadowReportGoldenTest {

  private static final String FROM = "2001-04-01T00:00:00Z";
  private static final String TO = "2001-05-01T00:00:00Z";
  private static final Path GOLDEN = Path.of("src/test/resources/shadow-report");
  private static final ObjectMapper JSON = JsonMapper.builder()
      .enable(SerializationFeature.INDENT_OUTPUT).build();

  @Autowired
  private MockMvc mockMvc;

  private static ApiKeyAuthentication admin() {
    return new ApiKeyAuthentication("golden-admin", "admin",
        List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
  }

  @Test
  void oneClientsFiguresAreTheOnesTheDatasetImplies() throws Exception {
    JsonNode report = JSON.readTree(fetch("json", "golden-a"));

    // Observed: a1..a8 (a9 is enforced, a10 at the exclusive end). Evaluated: a1..a6.
    assertThat(report.path("observed").asLong()).isEqualTo(8);
    assertThat(report.path("evaluated").asLong()).isEqualTo(6);
    assertThat(report.path("not_evaluated").asLong()).isEqualTo(2);
    // Paid, a1..a6: 0.05 + 0.04 + 0.03 + 0.06 + 0.02 + 0.08, all split, all accounted.
    JsonNode paid = report.path("paid");
    assertThat(paid.path("total_cost").asDouble()).isCloseTo(0.28, within(1e-9));
    assertThat(paid.path("pricing_basis").asString()).isEqualTo("SPLIT");
    assertThat(paid.path("grams_co2").asDouble()).isCloseTo(2.8, within(1e-9));
    assertThat(paid.path("emissions_scope").asString()).isEqualTo("ALL_ACCOUNTED");
    // Would have paid: three would-hits, small 0.006, local 0 (unaccounted), a6 0.08.
    JsonNode would = report.path("would_have");
    assertThat(would.path("served_from_cache").asLong()).isEqualTo(3);
    assertThat(would.path("total_cost").asDouble()).isCloseTo(0.086, within(1e-9));
    assertThat(would.path("pricing_basis").asString()).isEqualTo("MIXED");
    assertThat(would.path("grams_co2").asDouble()).isCloseTo(0.88, within(1e-9));
    assertThat(would.path("emissions_scope").asString()).isEqualTo("PARTIALLY_EXCLUDED");
    assertThat(would.path("excluded_model_mix").path("qwen2.5:3b").asLong()).isEqualTo(1);
    assertThat(report.path("cost_difference_by_currency").path("EUR").asDouble())
        .isCloseTo(0.194, within(1e-9));
    // Cache: 3 HIT, 3 MISS, 1 BYPASS; a9's ENFORCE row ignored.
    assertThat(report.path("cache_decided").asLong()).isEqualTo(7);
    assertThat(report.path("would_hit_rate").asDouble()).isCloseTo(3.0 / 7, within(1e-9));
    // Routing: cache 3, small 2 (a4, a7), local 1, pass-through 1; a8 undecided.
    assertThat(routes(report)).isEqualTo(Map.of("cache", 3L, "small", 2L, "qwen2.5:3b", 1L,
        "pass-through", 1L));
    assertThat(report.path("routing_undecided").asLong()).isEqualTo(1);
    // Wrong hits: one YES, one NO by the judge; a3 not sampled, in its own row.
    JsonNode judged = judged(report);
    assertThat(judged.path("judged").asLong()).isEqualTo(2);
    assertThat(judged.path("wrong_hit_rate").asDouble()).isCloseTo(0.5, within(1e-9));
    assertThat(judged.path("mean_answer_similarity").asDouble())
        .isCloseTo(0.83, within(1e-9));
    assertThat(report.path("wrong_hits")).hasSize(2);
  }

  @Test
  void pooledFiguresAddBothClientsAndOneIntervalOverAllVerdicts() throws Exception {
    JsonNode report = JSON.readTree(fetch("json", null));

    assertThat(report.path("pooled").asBoolean()).isTrue();
    assertThat(report.path("observed").asLong()).isEqualTo(10);
    assertThat(report.path("evaluated").asLong()).isEqualTo(8);
    assertThat(report.path("paid").path("total_cost").asDouble())
        .isCloseTo(0.33, within(1e-9));
    assertThat(report.path("would_have").path("total_cost").asDouble())
        .isCloseTo(0.088, within(1e-9));
    assertThat(report.path("paid").path("pricing_basis").asString()).isEqualTo("MIXED");
    // Judged across clients: a1 YES, a2 NO, b2 NO.
    assertThat(judged(report).path("judged").asLong()).isEqualTo(3);
    assertThat(judged(report).path("no").asLong()).isEqualTo(2);
  }

  @Test
  void theJsonMatchesItsGoldenFile() throws Exception {
    compareJson("golden-a.json", fetch("json", "golden-a"));
    compareJson("golden-pooled.json", fetch("json", null));
  }

  @Test
  void theCsvMatchesItsGoldenFile() throws Exception {
    compareText("golden-a.csv", withoutStamp(fetch("csv", "golden-a")));
  }

  @Test
  void thePdfRendersTheSameReport() throws Exception {
    byte[] pdf = mockMvc.perform(get("/v1/reports/shadow").param("from", FROM)
            .param("to", TO).param("client", "golden-a").param("format", "pdf")
            .with(authentication(admin())))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsByteArray();

    assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
  }

  private String fetch(String format, String client) throws Exception {
    var request = get("/v1/reports/shadow").param("from", FROM).param("to", TO)
        .param("format", format).with(authentication(admin()));
    if (client != null) {
      request = request.param("client", client);
    }
    return mockMvc.perform(request).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
  }

  private static Map<String, Long> routes(JsonNode report) {
    Map<String, Long> routes = new TreeMap<>();
    report.path("routing_mix").forEach(route ->
        routes.put(route.path("route").asString(), route.path("requests").asLong()));
    return routes;
  }

  private static JsonNode judged(JsonNode report) {
    for (JsonNode estimate : report.path("wrong_hits")) {
      if (!estimate.path("judge_model").isNull()) {
        return estimate;
      }
    }
    throw new AssertionError("no judged estimate in " + report);
  }

  /** The CSV with its generation stamp blanked: the only line that depends on the clock. */
  private static String withoutStamp(String csv) {
    return csv.replaceAll("(?m)^Report,Report generated,[^,]*,", "Report,Report generated,"
        + "<generated>,");
  }

  private static void compareJson(String file, String actual) throws IOException {
    JsonNode actualNode = sorted(JSON.readTree(actual));
    String rendered = JSON.writeValueAsString(actualNode) + "\n";
    if (update()) {
      Files.writeString(GOLDEN.resolve(file), rendered, StandardCharsets.UTF_8);
      return;
    }
    JsonNode expected = JSON.readTree(golden(file));
    List<String> differences = new ArrayList<>();
    diff("$", expected, actualNode, differences);
    if (!differences.isEmpty()) {
      fail(file + " differs:\n" + String.join("\n", differences) + "\nactual:\n" + rendered);
    }
  }

  private static void compareText(String file, String actual) throws IOException {
    if (update()) {
      Files.writeString(GOLDEN.resolve(file), actual, StandardCharsets.UTF_8);
      return;
    }
    assertThat(actual).as(file).isEqualTo(golden(file));
  }

  /** Field by field, doubles within 1e-9, so a summation order never fails the test. */
  private static void diff(String path, JsonNode expected, JsonNode actual,
                           List<String> differences) {
    if (expected.isNumber() && actual.isNumber()) {
      if (Math.abs(expected.asDouble() - actual.asDouble()) > 1e-9) {
        differences.add(path + ": expected " + expected + ", was " + actual);
      }
      return;
    }
    if (expected.isObject() && actual.isObject()) {
      for (String name : union(expected, actual)) {
        diff(path + "." + name, expected.path(name), actual.path(name), differences);
      }
      return;
    }
    if (expected.isArray() && actual.isArray() && expected.size() == actual.size()) {
      for (int i = 0; i < expected.size(); i++) {
        diff(path + "[" + i + "]", expected.get(i), actual.get(i), differences);
      }
      return;
    }
    if (!expected.equals(actual)) {
      differences.add(path + ": expected " + expected + ", was " + actual);
    }
  }

  private static List<String> union(JsonNode expected, JsonNode actual) {
    TreeMap<String, Boolean> names = new TreeMap<>();
    expected.propertyNames().forEach(name -> names.put(name, true));
    actual.propertyNames().forEach(name -> names.put(name, true));
    return List.copyOf(names.keySet());
  }

  /** Object keys sorted, so the golden file reads and diffs the same on every run. */
  private static JsonNode sorted(JsonNode node) {
    if (node.isObject()) {
      ObjectNode copy = JSON.createObjectNode();
      TreeMap<String, JsonNode> fields = new TreeMap<>();
      Iterator<Map.Entry<String, JsonNode>> it = node.properties().iterator();
      while (it.hasNext()) {
        Map.Entry<String, JsonNode> field = it.next();
        fields.put(field.getKey(), sorted(field.getValue()));
      }
      fields.forEach(copy::set);
      return copy;
    }
    if (node.isArray()) {
      var copy = JSON.createArrayNode();
      node.forEach(element -> copy.add(sorted(element)));
      return copy;
    }
    return node;
  }

  private static boolean update() {
    return Boolean.getBoolean("golden.update");
  }

  private static String golden(String file) throws IOException {
    try (InputStream in = ShadowReportGoldenTest.class
        .getResourceAsStream("/shadow-report/" + file)) {
      if (in == null) {
        throw new AssertionError("missing golden file " + file + ": run with"
            + " -Dgolden.update=true to write it, then review it");
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
