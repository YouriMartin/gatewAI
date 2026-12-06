package io.github.yourimartin.gatewai.replay;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Plays one dataset item against the target and records every request it sends.
 *
 * <p>A conversation is sent turn by turn with the answers <b>actually received</b>,
 * never with answers written in the dataset: that is what a client does, and what a
 * conversation-scoped cache (ADR 0014) is keyed on. A turn that fails ends its
 * conversation, since the next turn would have no answer to follow.
 */
final class ItemPlayer {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final Target target;
  private final String runId;
  private final String model;
  private final AtomicInteger sequence;
  private final Consumer<RequestRecord> listener;

  /**
   * @param model    replaces every request's {@code model}; null keeps the dataset's,
   *                 or {@code auto} when the dataset names none
   * @param listener told of each request as soon as it completes (progress output)
   */
  ItemPlayer(Target target, String runId, String model, AtomicInteger sequence,
             Consumer<RequestRecord> listener) {
    this.target = target;
    this.runId = runId;
    this.model = model;
    this.sequence = sequence;
    this.listener = listener;
  }

  List<RequestRecord> play(DatasetItem item) throws InterruptedException {
    List<RequestRecord> records = new ArrayList<>();
    ObjectNode body = item.request();
    body.put("model", model != null ? model : body.path("model").asString("auto"));
    ArrayNode messages = body.has("messages") ? (ArrayNode) body.get("messages") : body.putArray("messages");
    if (item.turns().isEmpty()) {
      RequestRecord first = send(item, "1", body, item.toolResult() == null);
      records.add(first);
      if (item.toolResult() != null && first.ok() && first.toolCall()) {
        appendToolResults(messages, first, item.toolResult());
        records.add(send(item, "tool", body, true));
      }
      return records;
    }
    for (int turn = 0; turn < item.turns().size(); turn++) {
      messages.addObject().put("role", "user").put("content", item.turns().get(turn));
      boolean last = turn == item.turns().size() - 1;
      RequestRecord record = send(item, String.valueOf(turn + 1), body, last);
      records.add(record);
      String answer = answerText(record);
      if (last || answer == null) {
        break;
      }
      messages.addObject().put("role", "assistant").put("content", answer);
    }
    return records;
  }

  private RequestRecord send(DatasetItem item, String step, ObjectNode body, boolean last)
      throws InterruptedException {
    String requestId = String.format(Locale.ROOT, "rp-%s-%04d-%s", runId, item.index(), step);
    Instant startedAt = Instant.now();
    Target.Exchange exchange = target.chat(requestId, MAPPER.writeValueAsString(body));
    JsonNode answer = parse(exchange);
    JsonNode choice = answer.path("choices").path(0);
    JsonNode usage = answer.path("usage");
    JsonNode toolCalls = choice.path("message").path("tool_calls");
    RequestRecord record = new RequestRecord(sequence.incrementAndGet(), item.index(), item.id(),
        step, item.category(), item.language(), last ? item.judgment() : null,
        item.hasTools(), requestId, startedAt, exchange, Json.text(answer.path("model")),
        Json.text(choice.path("finish_reason")), toolCalls.isArray() && !toolCalls.isEmpty(),
        Json.integer(usage.path("prompt_tokens")), Json.integer(usage.path("completion_tokens")),
        null, null);
    listener.accept(record);
    return record;
  }

  /** The assistant message as received, then one tool message per call. */
  private static void appendToolResults(ArrayNode messages, RequestRecord record, String result) {
    JsonNode message = parse(record.exchange()).path("choices").path(0).path("message");
    ObjectNode assistant = messages.addObject();
    assistant.put("role", "assistant");
    assistant.set("content", message.path("content").isString() ? message.get("content") : null);
    assistant.set("tool_calls", message.get("tool_calls").deepCopy());
    for (JsonNode call : message.get("tool_calls")) {
      messages.addObject()
          .put("role", "tool")
          .put("tool_call_id", call.path("id").asString(""))
          .put("content", result);
    }
  }

  private static String answerText(RequestRecord record) {
    if (!record.ok()) {
      return null;
    }
    return Json.text(parse(record.exchange()).path("choices").path(0).path("message").path("content"));
  }

  private static JsonNode parse(Target.Exchange exchange) {
    if (exchange.body() == null || exchange.body().isBlank()) {
      return MAPPER.missingNode();
    }
    try {
      return MAPPER.readTree(exchange.body());
    } catch (JacksonException e) {
      return MAPPER.missingNode();
    }
  }
}
