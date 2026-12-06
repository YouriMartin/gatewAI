package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Pins the keys {@code scripts/replay-check.sh} reads with jq. A renamed key would
 * not fail the check: {@code null == 0} is false, but {@code .x == .y} on two
 * missing keys is true. So the keys are pinned here, where a rename fails the build.
 */
class SummaryJsonTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void carriesEveryKeyTheCiCheckReads() {
    Decision tooLong = new Decision("BYPASS", "HISTORY_TOO_LONG", null, null, null, "MATCH", "LOCAL", null, null);
    Decision passThrough = new Decision("BYPASS", "PASSTHROUGH_TOOLS", null, null, null,
        "PASSTHROUGH_DEFAULT", "CLOUD_PREMIUM", null, null);
    List<RequestRecord> records = List.of(
        SummaryTest.record(0, "r-a", "1", "exact-repeat", null, 200, "MISS", 5, null),
        SummaryTest.record(1, "r-b", "1", "exact-repeat", DatasetItem.Judgment.YES, 200, "HIT", 2, null),
        SummaryTest.record(2, "f-b", "2", "follow-up-collision", DatasetItem.Judgment.NO, 200, "MISS", 5, null),
        SummaryTest.record(3, "long", "3", "long-conversation", null, 200, "BYPASS", 5, tooLong),
        toolLeg(4, "1", passThrough), toolLeg(4, "tool", passThrough));

    JsonNode json = MAPPER.readTree(SummaryJson.render(info(), Summary.of(dataset(), records,
        List.of(new NotSent(5, "gone", "2", "exact-repeat", null, "turn 1 did not get a 2xx answer")), true, true),
        GreenFigures.unavailable(Instant.EPOCH, Instant.EPOCH, "HTTP 500")));

    assertThat(json.path("requests").asInt()).isEqualTo(6);
    assertThat(json.path("ok").asInt()).isEqualTo(6);
    assertThat(json.path("failed").asInt()).isZero();
    assertThat(json.path("not_sent").asInt()).isEqualTo(1);
    assertThat(json.path("not_sent_requests").get(0).path("item_id").asString()).isEqualTo("gone");
    JsonNode repeat = json.path("categories").path("exact-repeat");
    assertThat(repeat.path("judged_yes").asInt()).isEqualTo(1);
    assertThat(repeat.path("judged_yes_hits").asInt()).isEqualTo(1);
    assertThat(repeat.path("not_sent").asInt()).isEqualTo(1);
    JsonNode collision = json.path("categories").path("follow-up-collision");
    assertThat(collision.path("judged_no").asInt()).isEqualTo(1);
    assertThat(collision.path("judged_no_hits").isInt()).isTrue();
    JsonNode third = json.path("categories").path("long-conversation").path("steps").path("3");
    assertThat(third.path("requests").asInt()).isEqualTo(1);
    assertThat(third.path("bypass").asInt()).isEqualTo(1);
    assertThat(third.path("cache_reasons").path("HISTORY_TOO_LONG").asInt()).isEqualTo(1);
    JsonNode tools = json.path("tool_calling");
    assertThat(tools.path("requests").asInt()).isEqualTo(2);
    assertThat(tools.path("ok").asInt()).isEqualTo(2);
    assertThat(tools.path("round_trips").asInt()).isEqualTo(1);
    assertThat(tools.path("completed").asInt()).isEqualTo(1);
    assertThat(tools.path("traced_as_pass_through").asInt()).isEqualTo(2);
    assertThat(json.path("cross_context").path("hits").isInt()).isTrue();
    assertThat(json.path("same_context").path("rate").asDouble()).isEqualTo(1.0);
    assertThat(json.path("decisions").path("cache_reasons").path("HISTORY_TOO_LONG").asInt()).isEqualTo(1);
    assertThat(json.path("green_report_unavailable").asString()).isEqualTo("HTTP 500");
    assertThat(json.path("run").path("Commit").asString()).isEqualTo("abc1234");
  }

  @Test
  void aRateWithNothingUnderItIsNullNotZero() {
    JsonNode json = MAPPER.readTree(SummaryJson.render(info(),
        Summary.of(dataset(), List.of(), List.of(), false, false),
        GreenFigures.unavailable(Instant.EPOCH, Instant.EPOCH, "not a gatewAI")));

    assertThat(json.path("cross_context").path("rate").isNull()).isTrue();
    assertThat(json.path("tool_calling").path("success_rate").isNull()).isTrue();
    assertThat(json.path("tool_calling").path("traced_as_pass_through").isNull()).isTrue();
    assertThat(json.has("decisions")).isFalse();
    assertThat(json.path("green_report_unavailable").asString()).isEqualTo("not a gatewAI");
  }

  private static RequestRecord toolLeg(int index, String step, Decision decision) {
    Target.Exchange exchange = new Target.Exchange(200, "BYPASS", null, null, "{}", 3, 1, 0, null);
    return new RequestRecord(index + 1, index, "tool", step, "tool-calling", "en", null, true, "rp-t" + step,
        Instant.EPOCH, exchange, null, null, "1".equals(step), null, null, decision, null);
  }

  private static Dataset dataset() {
    ObjectNode tool = MAPPER.createObjectNode();
    tool.putArray("messages").addObject().put("role", "user").put("content", "weather?");
    tool.putArray("tools").addObject().put("type", "function");
    return new Dataset(Path.of("x"), "0", List.of(
        new DatasetItem(4, 5, "tool", "tool-calling", "en", null, null, tool, List.of(), "{}")));
  }

  private static RunInfo info() {
    return new RunInfo("run1", Instant.EPOCH, Instant.EPOCH, "http://x/v1", "auto", 4, Duration.ofSeconds(120),
        Duration.ofSeconds(300), "d.jsonl", "abc", 1, "abc1234", null, null, "host", "dev", "1.0",
        List.of(), null, true);
  }
}
