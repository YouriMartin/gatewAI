package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class ItemPlayerTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private StubUpstream stub;
  private final List<RequestRecord> heard = new ArrayList<>();

  @BeforeEach
  void start() throws Exception {
    stub = StubUpstream.gateway();
  }

  @AfterEach
  void stop() {
    stub.close();
  }

  @Test
  void sendsAConversationTurnByTurnWithTheAnswersReceived() throws Exception {
    DatasetItem item = item("{\"messages\":[{\"role\":\"system\",\"content\":\"Be brief.\"}]}",
        List.of("Explain recursion", "Give me an example"), null, DatasetItem.Judgment.NO);

    List<RequestRecord> records = player(null).play(item).records();

    assertThat(records).extracting(RequestRecord::step).containsExactly("1", "2");
    assertThat(records).extracting(RequestRecord::judgment).containsExactly(null, DatasetItem.Judgment.NO);
    JsonNode second = stub.received().get(1).path("messages");
    assertThat(second).hasSize(4);
    assertThat(second.get(2).path("role").asString()).isEqualTo("assistant");
    assertThat(second.get(2).path("content").asString()).isEqualTo("echo: Explain recursion");
    assertThat(second.get(3).path("content").asString()).isEqualTo("Give me an example");
    assertThat(heard).hasSize(2);
    assertThat(records.get(1).requestId()).isEqualTo("rp-run00001-0007-2");
  }

  @Test
  void aFailedTurnEndsTheConversationAndNamesTheTurnsLeft() throws Exception {
    DatasetItem item = item("{}", List.of("fail", "never sent", "nor this"), null, DatasetItem.Judgment.YES);

    ItemPlayer.Played played = player(null).play(item);

    assertThat(played.records()).hasSize(1);
    assertThat(played.records().getFirst().exchange().status()).isEqualTo(502);
    assertThat(played.records().getFirst().judgment()).isNull();
    assertThat(played.notSent()).extracting(NotSent::step).containsExactly("2", "3");
    assertThat(played.notSent()).extracting(NotSent::judgment).containsExactly(null, DatasetItem.Judgment.YES);
    assertThat(played.notSent()).allSatisfy(n -> assertThat(n.reason()).isEqualTo("turn 1 did not get a 2xx answer"));
  }

  @Test
  void anAnswerWithoutTextEndsTheConversationToo() throws Exception {
    DatasetItem item = item("{}", List.of("silent", "never sent"), null, DatasetItem.Judgment.NO);

    ItemPlayer.Played played = player(null).play(item);

    assertThat(played.records()).singleElement().satisfies(r -> assertThat(r.ok()).isTrue());
    assertThat(played.notSent()).singleElement().satisfies(n -> {
      assertThat(n.step()).isEqualTo("2");
      assertThat(n.judgment()).isEqualTo(DatasetItem.Judgment.NO);
      assertThat(n.reason()).isEqualTo("turn 1 was answered without text to follow");
    });
  }

  @Test
  void sequenceFollowsTheOrderRequestsLeave() throws Exception {
    DatasetItem item = item("{}", List.of("one", "two", "three"), null, null);

    List<RequestRecord> records = player(null).play(item).records();

    assertThat(records).extracting(RequestRecord::sequence).containsExactly(1, 2, 3);
  }

  @Test
  void sendsTheToolResultBackAfterAToolCall() throws Exception {
    DatasetItem item = item("{\"messages\":[{\"role\":\"user\",\"content\":\"weather?\"}],"
        + "\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"lookup\",\"parameters\":{}}}]}",
        List.of(), "{\"temp\":21}", null);

    List<RequestRecord> records = player("gpt-x").play(item).records();

    assertThat(records).extracting(RequestRecord::step).containsExactly("1", "tool");
    assertThat(records.getFirst().toolCall()).isTrue();
    assertThat(records).allMatch(RequestRecord::hasTools);
    JsonNode messages = stub.received().get(1).path("messages");
    assertThat(messages).hasSize(3);
    assertThat(messages.get(1).path("tool_calls").get(0).path("id").asString()).isEqualTo("call_1");
    assertThat(messages.get(1).path("content").isNull()).isTrue();
    assertThat(messages.get(2).path("role").asString()).isEqualTo("tool");
    assertThat(messages.get(2).path("tool_call_id").asString()).isEqualTo("call_1");
    assertThat(messages.get(2).path("content").asString()).isEqualTo("{\"temp\":21}");
    assertThat(stub.received()).allSatisfy(b -> assertThat(b.path("model").asString()).isEqualTo("gpt-x"));
    assertThat(records.get(1).finishReason()).isEqualTo("stop");
  }

  @Test
  void keepsTheDatasetsModelWhenNoneIsForced() throws Exception {
    DatasetItem item = item("{\"model\":\"pinned\",\"messages\":[{\"role\":\"user\",\"content\":\"q\"}]}",
        List.of(), null, DatasetItem.Judgment.YES);

    RequestRecord record = player(null).play(item).records().getFirst();

    assertThat(stub.received().getFirst().path("model").asString()).isEqualTo("pinned");
    assertThat(record.judgment()).isEqualTo(DatasetItem.Judgment.YES);
    assertThat(record.promptTokens()).isEqualTo(7L);
    assertThat(record.completionTokens()).isEqualTo(3L);
    assertThat(record.model()).isEqualTo("stub-model");
  }

  private ItemPlayer player(String model) {
    Target target = new Target(stub.baseUrl(), null, null, Duration.ofSeconds(5), Duration.ZERO, d -> { });
    return new ItemPlayer(target, "run00001", model, new AtomicInteger(), heard::add);
  }

  private static DatasetItem item(String request, List<String> turns, String toolResult,
                                  DatasetItem.Judgment judgment) {
    return new DatasetItem(7, 8, "item", "cat", "en", judgment, null,
        (ObjectNode) MAPPER.readTree(request), turns, toolResult);
  }
}
