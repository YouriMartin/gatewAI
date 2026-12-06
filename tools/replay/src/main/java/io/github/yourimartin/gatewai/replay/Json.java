package io.github.yourimartin.gatewai.replay;

import tools.jackson.databind.JsonNode;

/** Null-safe reads of the JSON the targets send back, which is never fully trusted. */
final class Json {

  private Json() {
  }

  /** The node's text: a string as is, a number or boolean printed; null otherwise. */
  static String text(JsonNode node) {
    if (node == null || node.isMissingNode() || node.isNull()) {
      return null;
    }
    if (node.isString()) {
      return node.asString();
    }
    if (node.isNumber() || node.isBoolean()) {
      return node.toString();
    }
    return null;
  }

  /** The node's number, or null when it holds none. */
  static Double number(JsonNode node) {
    return node != null && node.isNumber() ? node.asDouble() : null;
  }

  /** The node's integer, or null when it holds none. */
  static Long integer(JsonNode node) {
    return node != null && node.isIntegralNumber() ? node.asLong() : null;
  }
}
