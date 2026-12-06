package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatasetTest {

  private static final String SINGLE =
      "{\"id\":\"a\",\"category\":\"c\",\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}}";

  @TempDir
  Path dir;

  @Test
  void readsItemsInFileOrderSkippingBlankLines() throws Exception {
    Dataset dataset = Dataset.load(write(SINGLE + "\n\n"
        + "{\"id\":\"b\",\"category\":\"c\",\"language\":\"fr\",\"judgment\":\"no\",\"after\":\"a\","
        + "\"request\":{},\"turns\":[\"un\",\"deux\"]}\n"), 0);

    assertThat(dataset.items()).extracting(DatasetItem::id).containsExactly("a", "b");
    DatasetItem b = dataset.items().get(1);
    assertThat(b.index()).isEqualTo(1);
    assertThat(b.line()).isEqualTo(3);
    assertThat(b.judgment()).isEqualTo(DatasetItem.Judgment.NO);
    assertThat(b.after()).isEqualTo("a");
    assertThat(b.turns()).containsExactly("un", "deux");
    assertThat(dataset.sha256()).hasSize(64);
  }

  @Test
  void limitKeepsTheFirstItems() throws Exception {
    Dataset dataset = Dataset.load(write(SINGLE + "\n" + SINGLE.replace("\"a\"", "\"b\"")), 1);

    assertThat(dataset.items()).extracting(DatasetItem::id).containsExactly("a");
  }

  @Test
  void reportsEveryProblemWithItsLine() throws IOException {
    Path file = write(String.join("\n",
        SINGLE,
        SINGLE,
        "not json",
        "[1]",
        "{\"id\":\"c\",\"request\":{\"messages\":[]}}",
        "{\"id\":\"d\",\"category\":\"x\",\"judgment\":\"MAYBE\",\"after\":\"zz\","
            + "\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"q\"}],\"stream\":true}}",
        "{\"id\":\"e\",\"category\":\"x\",\"turns\":[\"\"],\"request\":{}}",
        "{\"id\":\"f\",\"category\":\"x\",\"tool_result\":\"r\",\"turns\":[\"t\"],\"request\":{}}",
        "{\"id\":\"g\",\"category\":\"x\",\"request\":\"text\"}",
        "{\"id\":\"h\",\"category\":\"x\",\"after\":[\"a\"],\"language\":1,\"tool_result\":{\"t\":1},"
            + "\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"q\"}],"
            + "\"tools\":[{\"type\":\"function\"}]}}"));

    assertThatThrownBy(() -> Dataset.load(file, 0))
        .isInstanceOf(Dataset.InvalidDatasetException.class)
        .hasMessageContaining("line 2: duplicate id `a`")
        .hasMessageContaining("line 3: not JSON")
        .hasMessageContaining("line 4: not a JSON object")
        .hasMessageContaining("line 5 (c): no `category`")
        .hasMessageContaining("line 5 (c): a request with no `turns` needs `request.messages`")
        .hasMessageContaining("line 6 (d): `judgment` must be YES or NO, not `MAYBE`")
        .hasMessageContaining("line 6 (d): `after` names `zz`, which is not an earlier item")
        .hasMessageContaining("line 6 (d): `stream: true` is not replayed")
        .hasMessageContaining("line 7 (e): every turn must be a non-blank string")
        .hasMessageContaining("line 8 (f): `tool_result` and `turns` cannot be combined")
        .hasMessageContaining("line 8 (f): `tool_result` needs `request.tools`")
        .hasMessageContaining("line 9 (g): `request` must be a JSON object")
        .hasMessageContaining("line 10 (h): `after` must be a string")
        .hasMessageContaining("line 10 (h): `language` must be a string")
        .hasMessageContaining("line 10 (h): `tool_result` must be a string");
  }

  @Test
  void afterMustPointBackwards() throws IOException {
    Path file = write("{\"id\":\"a\",\"category\":\"c\",\"after\":\"b\","
        + "\"request\":{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}}\n"
        + SINGLE.replace("\"a\"", "\"b\""));

    assertThatThrownBy(() -> Dataset.load(file, 0))
        .hasMessageContaining("`after` names `b`, which is not an earlier item");
  }

  @Test
  void anEmptyOrMissingFileIsInvalid() throws IOException {
    assertThatThrownBy(() -> Dataset.load(write("\n"), 0)).hasMessageContaining("the file holds no item");
    assertThatThrownBy(() -> Dataset.load(dir.resolve("nope.jsonl"), 0))
        .hasMessageContaining("Cannot read the dataset");
  }

  @Test
  void anItemsRequestCannotBeChangedFromOutside() throws Exception {
    DatasetItem item = Dataset.load(write(SINGLE), 0).items().getFirst();

    item.request().put("model", "changed");

    assertThat(item.request().has("model")).isFalse();
  }

  private Path write(String content) throws IOException {
    Path file = dir.resolve("data.jsonl");
    Files.writeString(file, content);
    return file;
  }
}
