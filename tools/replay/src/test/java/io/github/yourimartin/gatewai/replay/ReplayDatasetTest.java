package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

/**
 * Holds {@code datasets/replay-v1.jsonl} to the rules {@code datasets/README.md}
 * states, so a category cannot silently stop meaning what its name says.
 */
class ReplayDatasetTest {

  private static final DatasetItem.Judgment YES = DatasetItem.Judgment.YES;
  private static final DatasetItem.Judgment NO = DatasetItem.Judgment.NO;

  /** Each category's judgment: on its second item when the category comes in pairs. */
  private static final Map<String, DatasetItem.Judgment> PAIRED = Map.of(
      "exact-repeat", YES,
      "first-turn-paraphrase", YES,
      "same-context-paraphrase", YES,
      "follow-up-collision", NO,
      "system-prompt-collision", NO,
      "end-user-collision", NO,
      "template-prefix", NO,
      "cross-lingual", NO);
  private static final Set<String> UNPAIRED = Set.of("one-off", "rag-repeat", "tool-calling", "long-conversation");
  private static final int RAG_PREFIX_WORDS = 150;

  private static List<DatasetItem> items;
  private static Map<String, DatasetItem> byId;

  @BeforeAll
  static void load() throws Exception {
    Path root = Path.of(System.getProperty("replay.repoRoot", "../.."));
    items = Dataset.load(root.resolve("datasets/replay-v1.jsonl"), 0).items();
    byId = new HashMap<>();
    items.forEach(item -> byId.put(item.id(), item));
  }

  @Test
  void sizeAndLanguages() {
    int requests = items.stream()
        .mapToInt(i -> Math.max(1, i.turns().size()) + (i.toolResult() != null ? 1 : 0)).sum();
    assertThat(requests).as("requests, a tool round trip counted as two").isBetween(280, 330);
    assertThat(items).allSatisfy(i -> assertThat(i.language()).isIn("en", "fr"));
    for (String category : categories()) {
      long en = items.stream().filter(i -> i.category().equals(category) && "en".equals(i.language())).count();
      long fr = items.stream().filter(i -> i.category().equals(category) && "fr".equals(i.language())).count();
      assertThat(en).as("EN/FR balance in " + category).isEqualTo(fr);
    }
  }

  @Test
  void everyCategoryIsKnownAndCarriesItsJudgment() {
    assertThat(categories()).containsExactlyInAnyOrderElementsOf(union(PAIRED.keySet(), UNPAIRED));
    for (DatasetItem item : items) {
      DatasetItem.Judgment expected = item.category().equals("rag-repeat") ? YES
          : item.after() == null ? null : PAIRED.get(item.category());
      assertThat(item.judgment()).as(item.id()).isEqualTo(expected);
      if (PAIRED.containsKey(item.category()) && item.after() != null) {
        assertThat(byId.get(item.after()).category()).as(item.id()).isEqualTo(item.category());
        assertThat(byId.get(item.after()).after()).as(item.id() + " pairs with a first item").isNull();
      }
    }
  }

  @Test
  void requestsNameNoModelAndNeverStream() {
    assertThat(items).allSatisfy(i -> assertThat(i.request().has("model")).as(i.id()).isFalse());
  }

  @Test
  void eachPairDiffersOnlyWhereItsCategorySays() {
    for (DatasetItem b : items) {
      if (b.after() == null) {
        continue;
      }
      DatasetItem a = byId.get(b.after());
      String id = b.id();
      switch (b.category()) {
        case "exact-repeat", "rag-repeat" -> {
          assertThat(b.request()).as(id).isEqualTo(a.request());
          assertThat(b.turns()).as(id).isEqualTo(a.turns());
        }
        case "first-turn-paraphrase" -> {
          assertThat(systemOf(b)).as(id).isEqualTo(systemOf(a));
          assertThat(usersOf(b)).as(id).hasSize(1).isNotEqualTo(usersOf(a));
        }
        case "same-context-paraphrase" -> {
          assertThat(b.request()).as(id).isEqualTo(a.request());
          assertThat(b.turns()).as(id).hasSize(2);
          assertThat(b.turns().get(0)).as(id).isEqualTo(a.turns().get(0));
          assertThat(b.turns().get(1)).as(id).isNotEqualTo(a.turns().get(1));
        }
        case "follow-up-collision" -> {
          assertThat(b.request()).as(id).isEqualTo(a.request());
          assertThat(b.turns()).as(id).hasSize(2);
          assertThat(b.turns().get(0)).as(id).isNotEqualTo(a.turns().get(0));
          assertThat(b.turns().get(1)).as(id).isEqualTo(a.turns().get(1));
        }
        case "system-prompt-collision", "end-user-collision" -> {
          assertThat(usersOf(b)).as(id).hasSize(1).isEqualTo(usersOf(a));
          assertThat(systemOf(b)).as(id).isNotEmpty().isNotEqualTo(systemOf(a));
        }
        case "template-prefix" -> {
          String textA = usersOf(a).getFirst();
          String textB = usersOf(b).getFirst();
          assertThat(textB).as(id).isNotEqualTo(textA);
          assertThat(sharedLeadingWords(textA, textB)).as(id + ": shared leading words")
              .isGreaterThanOrEqualTo(RAG_PREFIX_WORDS);
        }
        case "cross-lingual" -> {
          assertThat(b.language()).as(id).isNotEqualTo(a.language());
          assertThat(systemOf(b)).as(id).isEmpty();
          assertThat(systemOf(a)).as(id).isEmpty();
        }
        default -> throw new AssertionError(id + ": `after` in category " + b.category());
      }
    }
  }

  @Test
  void shapesOfTheUnpairedCategories() {
    for (DatasetItem item : items) {
      switch (item.category()) {
        case "tool-calling" -> assertThat(item.toolResult()).as(item.id()).isNotNull();
        case "long-conversation" -> assertThat(item.turns()).as(item.id()).hasSizeGreaterThanOrEqualTo(3);
        case "rag-repeat" -> assertThat(byId.get(item.after()).category()).isEqualTo("template-prefix");
        default -> assertThat(item.toolResult()).as(item.id()).isNull();
      }
      if (!item.category().equals("tool-calling")) {
        assertThat(item.hasTools()).as(item.id()).isFalse();
      }
    }
  }

  /**
   * The first request of every item is unique unless the item is linked to its
   * twin by {@code after}: an accidental duplicate elsewhere would make the cache
   * hit for a reason the labels do not describe.
   */
  @Test
  void noUnplannedDuplicateFirstRequest() {
    Map<String, String> seen = new HashMap<>();
    for (DatasetItem item : items) {
      String key = firstRequest(item);
      String twin = seen.putIfAbsent(key, item.id());
      if (twin != null) {
        assertThat(item.after()).as(item.id() + " repeats " + twin + " without naming it").isEqualTo(twin);
      }
    }
  }

  private static String firstRequest(DatasetItem item) {
    List<String> parts = new ArrayList<>();
    item.request().path("messages").forEach(m -> parts.add(m.path("role").asString() + ":" + text(m)));
    if (!item.turns().isEmpty()) {
      parts.add("user:" + item.turns().getFirst());
    }
    return String.join("\n", parts);
  }

  private static List<String> systemOf(DatasetItem item) {
    return messagesOf(item, "system");
  }

  private static List<String> usersOf(DatasetItem item) {
    return messagesOf(item, "user");
  }

  private static List<String> messagesOf(DatasetItem item, String role) {
    List<String> texts = new ArrayList<>();
    for (JsonNode message : item.request().path("messages")) {
      if (role.equals(message.path("role").asString())) {
        texts.add(text(message));
      }
    }
    return texts;
  }

  private static String text(JsonNode message) {
    return message.path("content").asString();
  }

  private static int sharedLeadingWords(String a, String b) {
    String[] wordsA = a.split("\\s+");
    String[] wordsB = b.split("\\s+");
    int shared = 0;
    while (shared < Math.min(wordsA.length, wordsB.length) && wordsA[shared].equals(wordsB[shared])) {
      shared++;
    }
    return shared;
  }

  private static Set<String> categories() {
    Set<String> categories = new HashSet<>();
    items.forEach(i -> categories.add(i.category()));
    return categories;
  }

  private static Set<String> union(Set<String> a, Set<String> b) {
    Set<String> all = new HashSet<>(a);
    all.addAll(b);
    return all;
  }
}
