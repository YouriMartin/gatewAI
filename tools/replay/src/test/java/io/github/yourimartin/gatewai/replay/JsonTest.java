package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class JsonTest {

  private static final JsonNode NODE = new ObjectMapper().readTree("""
      {"s": "text", "i": 42, "d": 0.5, "b": true, "n": null, "o": {}, "a": []}
      """);

  @Test
  void textReadsScalarsAndNothingElse() {
    assertThat(Json.text(NODE.path("s"))).isEqualTo("text");
    assertThat(Json.text(NODE.path("i"))).isEqualTo("42");
    assertThat(Json.text(NODE.path("b"))).isEqualTo("true");
    assertThat(Json.text(NODE.path("n"))).isNull();
    assertThat(Json.text(NODE.path("o"))).isNull();
    assertThat(Json.text(NODE.path("a"))).isNull();
    assertThat(Json.text(NODE.path("missing"))).isNull();
    assertThat(Json.text(null)).isNull();
  }

  @Test
  void numbersOnlyFromNumbers() {
    assertThat(Json.number(NODE.path("d"))).isEqualTo(0.5);
    assertThat(Json.number(NODE.path("s"))).isNull();
    assertThat(Json.integer(NODE.path("i"))).isEqualTo(42L);
    assertThat(Json.integer(NODE.path("d"))).isNull();
    assertThat(Json.integer(NODE.path("missing"))).isNull();
  }
}
