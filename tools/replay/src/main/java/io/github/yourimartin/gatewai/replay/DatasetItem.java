package io.github.yourimartin.gatewai.replay;

import java.util.List;

import tools.jackson.databind.node.ObjectNode;

/**
 * One line of the replay dataset: what to send, and what the cache may do with it.
 *
 * <p>An item is played as one or more requests:
 * <ul>
 *   <li>no {@code turns}: {@code request} is sent once, as written;</li>
 *   <li>{@code turns}: a conversation. {@code request}'s messages (a system prompt,
 *       usually) come first, then each turn is appended as a user message and sent,
 *       with the answer actually received appended before the next turn;</li>
 *   <li>{@code toolResult}: when the answer is a tool call, the assistant message is
 *       appended as received, with one tool message per call carrying this text, and
 *       sent again — a tool round trip.</li>
 * </ul>
 *
 * @param index      position in the file, from 0
 * @param line       line number in the file, from 1 (for error messages)
 * @param id         unique id
 * @param category   free label the report groups by
 * @param language   {@code en}, {@code fr}…; null when not stated
 * @param judgment   may a cached answer be served to the item's <b>last</b> request?
 *                   null when the item states nothing
 * @param after      id of an earlier item that must finish before this one starts;
 *                   null when the item can start at any time
 * @param request    the body to send (its {@code model} is set at send time)
 * @param turns      user turns of a conversation; empty for a single request
 * @param toolResult the tool message content for a round trip; null for none
 */
record DatasetItem(int index, int line, String id, String category, String language,
                   Judgment judgment, String after, ObjectNode request, List<String> turns,
                   String toolResult) {

  /** What the dataset says about serving a cached answer. */
  enum Judgment {
    /** A cached answer would be correct here. */
    YES,
    /** A cached answer would be wrong here: a hit is a cross-context hit. */
    NO
  }

  DatasetItem {
    turns = List.copyOf(turns);
    request = request.deepCopy();
  }

  @Override
  public ObjectNode request() {
    return request.deepCopy();
  }

  /** True when the request declares tools, so a gateway serves it by pass-through. */
  boolean hasTools() {
    return request.path("tools").isArray() && !request.path("tools").isEmpty();
  }
}
