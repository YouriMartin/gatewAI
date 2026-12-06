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
 * conversation-scoped cache (ADR 0014) is keyed on. A turn that fails, or whose
 * answer has no text to follow (a tool call, a {@code null} content), ends its
 * conversation, and each turn left unsent is recorded as {@link NotSent} with the
 * reason.
 */
final class ItemPlayer {

  /** What one item produced: the requests sent, and the ones it described but did not send. */
  record Played(List<RequestRecord> records, List<NotSent> notSent) {

    Played {
      records = List.copyOf(records);
      notSent = List.copyOf(notSent);
    }
  }

  /** A request sent, with the first choice's message read once from its answer. */
  private record Sent(RequestRecord record, JsonNode message) {
  }

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final Target target;
  private final String runId;
  private final String model;
  private final AtomicInteger sequence;
  private final Consumer<RequestRecord> listener;

  /**
   * @param model    replaces every request's {@code model}; null keeps the dataset's,
   *                 or {@code auto} when the dataset names none
   * @param sequence numbers the requests in the order their first attempt leaves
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

  Played play(DatasetItem item) throws InterruptedException {
    List<RequestRecord> records = new ArrayList<>();
    List<NotSent> notSent = new ArrayList<>();
    ObjectNode body = item.request();
    body.put("model", model != null ? model : body.path("model").asString("auto"));
    ArrayNode messages = body.has("messages") ? (ArrayNode) body.get("messages") : body.putArray("messages");
    if (item.turns().isEmpty()) {
      Sent first = send(item, "1", body, item.toolResult() == null);
      records.add(first.record());
      if (item.toolResult() != null && first.record().ok() && first.record().toolCall()) {
        appendToolResults(messages, first.message(), item.toolResult());
        records.add(send(item, "tool", body, true).record());
      }
      return new Played(records, notSent);
    }
    for (int turn = 0; turn < item.turns().size(); turn++) {
      messages.addObject().put("role", "user").put("content", item.turns().get(turn));
      boolean last = turn == item.turns().size() - 1;
      Sent sent = send(item, String.valueOf(turn + 1), body, last);
      records.add(sent.record());
      if (last) {
        break;
      }
      String answer = sent.record().ok() ? Json.text(sent.message().path("content")) : null;
      if (answer == null) {
        String reason = sent.record().ok()
            ? "turn " + (turn + 1) + " was answered without text to follow"
            : "turn " + (turn + 1) + " did not get a 2xx answer";
        for (int skipped = turn + 1; skipped < item.turns().size(); skipped++) {
          boolean judged = skipped == item.turns().size() - 1;
          notSent.add(new NotSent(item.index(), item.id(), String.valueOf(skipped + 1), item.category(),
              judged ? item.judgment() : null, reason));
        }
        break;
      }
      messages.addObject().put("role", "assistant").put("content", answer);
    }
    return new Played(records, notSent);
  }

  private Sent send(DatasetItem item, String step, ObjectNode body, boolean last)
      throws InterruptedException {
    String requestId = String.format(Locale.ROOT, "rp-%s-%04d-%s", runId, item.index(), step);
    int order = sequence.incrementAndGet();
    Instant startedAt = Instant.now();
    Target.Exchange exchange = target.chat(requestId, MAPPER.writeValueAsString(body));
    JsonNode answer = parse(exchange);
    JsonNode choice = answer.path("choices").path(0);
    JsonNode message = choice.path("message");
    JsonNode usage = answer.path("usage");
    JsonNode toolCalls = message.path("tool_calls");
    RequestRecord record = new RequestRecord(order, item.index(), item.id(), step, item.category(),
        item.language(), last ? item.judgment() : null, item.hasTools(), requestId, startedAt, exchange,
        Json.text(answer.path("model")), Json.text(choice.path("finish_reason")),
        toolCalls.isArray() && !toolCalls.isEmpty(), Json.integer(usage.path("prompt_tokens")),
        Json.integer(usage.path("completion_tokens")), null, null);
    listener.accept(record);
    return new Sent(record, message);
  }

  /** The assistant message as received, then one tool message per call. */
  private static void appendToolResults(ArrayNode messages, JsonNode message, String result) {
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
