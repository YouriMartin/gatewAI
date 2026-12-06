package io.github.yourimartin.gatewai.replay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A replay dataset read from a JSONL file, checked before anything is sent.
 *
 * <p>Every problem in the file is reported at once, with its line number, rather
 * than the first one only: a dataset is edited by hand, and a run that stops at
 * request 140 because of line 141 wastes the 140 requests before it.
 *
 * @param path   the file, as given
 * @param sha256 hex digest of the file's bytes, so a report names the exact data
 * @param items  the items, in file order
 */
record Dataset(Path path, String sha256, List<DatasetItem> items) {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  Dataset {
    items = List.copyOf(items);
  }

  /** The number of items (one item may send several requests). */
  int size() {
    return items.size();
  }

  /** Thrown when the file cannot be read or breaks a rule; the message lists every problem. */
  static final class InvalidDatasetException extends Exception {
    private static final long serialVersionUID = 1L;

    InvalidDatasetException(String message) {
      super(message);
    }
  }

  /** Reads and checks {@code path}; {@code limit} keeps the first items only (0 = all). */
  static Dataset load(Path path, int limit) throws InvalidDatasetException {
    byte[] bytes;
    try {
      bytes = Files.readAllBytes(path);
    } catch (IOException e) {
      throw new InvalidDatasetException("Cannot read the dataset " + path + ": " + e.getMessage());
    }
    List<String> problems = new ArrayList<>();
    List<DatasetItem> items = new ArrayList<>();
    Set<String> ids = new HashSet<>();
    String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\r?\n", -1);
    for (int i = 0; i < lines.length; i++) {
      if (lines[i].isBlank()) {
        continue;
      }
      if (limit > 0 && items.size() == limit) {
        break;
      }
      DatasetItem item = parse(lines[i], i + 1, items.size(), ids, problems);
      if (item != null) {
        items.add(item);
        ids.add(item.id());
      }
    }
    if (items.isEmpty() && problems.isEmpty()) {
      problems.add("the file holds no item");
    }
    if (!problems.isEmpty()) {
      throw new InvalidDatasetException("Invalid dataset " + path + ":\n  - "
          + String.join("\n  - ", problems));
    }
    return new Dataset(path, sha256(bytes), items);
  }

  private static DatasetItem parse(String text, int line, int index, Set<String> earlierIds,
                                   List<String> problems) {
    JsonNode node;
    try {
      node = MAPPER.readTree(text);
    } catch (JacksonException e) {
      problems.add("line " + line + ": not JSON (" + e.getOriginalMessage() + ")");
      return null;
    }
    if (!node.isObject()) {
      problems.add("line " + line + ": not a JSON object");
      return null;
    }
    int before = problems.size();
    String id = string(node, "id", "line " + line + ": ", problems);
    if (id == null || id.isBlank()) {
      problems.add("line " + line + ": no `id`");
    } else if (earlierIds.contains(id)) {
      problems.add("line " + line + ": duplicate id `" + id + "`");
    }
    String where = "line " + line + (id == null ? "" : " (" + id + ")") + ": ";
    String category = string(node, "category", where, problems);
    if (category == null || category.isBlank()) {
      problems.add(where + "no `category`");
    }
    DatasetItem.Judgment judgment = judgment(node.path("judgment"), where, problems);
    String language = string(node, "language", where, problems);
    String after = string(node, "after", where, problems);
    if (after != null && !earlierIds.contains(after)) {
      problems.add(where + "`after` names `" + after + "`, which is not an earlier item");
    }
    List<String> turns = turns(node.path("turns"), where, problems);
    String toolResult = string(node, "tool_result", where, problems);
    ObjectNode request = request(node.path("request"), turns, toolResult, where, problems);
    if (problems.size() > before) {
      return null;
    }
    return new DatasetItem(index, line, id, category, language, judgment, after, request, turns,
        toolResult);
  }

  /**
   * A text field: null when absent or {@code null}, a problem when it holds
   * anything but a string. A number or an array read as "absent" would drop an
   * {@code after} or a {@code tool_result} without a word.
   */
  private static String string(JsonNode item, String field, String where, List<String> problems) {
    JsonNode node = item.path(field);
    if (node.isMissingNode() || node.isNull()) {
      return null;
    }
    if (!node.isString()) {
      problems.add(where + "`" + field + "` must be a string");
      return null;
    }
    return node.asString();
  }

  private static DatasetItem.Judgment judgment(JsonNode node, String where, List<String> problems) {
    if (node.isMissingNode() || node.isNull()) {
      return null;
    }
    String value = node.isString() ? node.asString() : node.toString();
    try {
      return DatasetItem.Judgment.valueOf(value.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      problems.add(where + "`judgment` must be YES or NO, not `" + value + "`");
      return null;
    }
  }

  private static List<String> turns(JsonNode node, String where, List<String> problems) {
    if (node.isMissingNode() || node.isNull()) {
      return List.of();
    }
    List<String> turns = new ArrayList<>();
    if (!node.isArray() || node.isEmpty()) {
      problems.add(where + "`turns` must be a non-empty array of strings");
      return turns;
    }
    for (JsonNode turn : node) {
      String text = turn.isString() ? turn.asString() : null;
      if (text == null || text.isBlank()) {
        problems.add(where + "every turn must be a non-blank string");
        return turns;
      }
      turns.add(text);
    }
    return turns;
  }

  private static ObjectNode request(JsonNode node, List<String> turns, String toolResult,
                                    String where, List<String> problems) {
    if (!node.isObject()) {
      problems.add(where + "`request` must be a JSON object (an OpenAI chat completion body)");
      return null;
    }
    ObjectNode request = (ObjectNode) node;
    JsonNode messages = request.path("messages");
    if (!messages.isMissingNode() && !messages.isArray()) {
      problems.add(where + "`request.messages` must be an array");
    } else if (turns.isEmpty() && (messages.isMissingNode() || messages.isEmpty())) {
      problems.add(where + "a request with no `turns` needs `request.messages`");
    }
    if (request.path("stream").asBoolean(false)) {
      problems.add(where + "`stream: true` is not replayed: latency would measure the first "
          + "byte on some requests and the whole answer on others");
    }
    if (toolResult != null) {
      if (!turns.isEmpty()) {
        problems.add(where + "`tool_result` and `turns` cannot be combined");
      }
      if (!request.path("tools").isArray() || request.path("tools").isEmpty()) {
        problems.add(where + "`tool_result` needs `request.tools`");
      }
    }
    return request;
  }

  private static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required of every JVM", e);
    }
  }
}
