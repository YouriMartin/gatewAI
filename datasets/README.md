# Datasets

Request sets anyone can replay against gatewAI, or against the same upstream without
it, with [`gatewai-replay`](../tools/replay/README.md) (v4 E.1).

| File | What it holds |
|---|---|
| `replay-v1.jsonl` | 236 items, played as 308 requests; 118 items in English, 118 in French |

## Licence and provenance

The files in this directory are dedicated to the public domain under
[CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/): use them for anything,
with no attribution required. The rest of the repository stays under its MIT licence.

**No real user data.** Every prompt, system prompt, customer name, order number,
account balance and tool result was invented for this file. The organisations and
places in the system prompts and RAG documents (Larkspur Analytics, Brewmaster C3, the
towns of Eastbrook and Montclairval…) are fictional. The few real names that appear
are general-knowledge subjects (Lisbon, the Mona Lisa, the Loire), not data about
anyone.

**How it was made.** The texts were written for this file by an AI coding assistant
(Claude) on 2026-12-06, in a working session on this repository, following the
category rules below. They were not taken from a conversation log, a benchmark or
another dataset. The JSONL file is the source: there is no generator to rerun. Edit
the file directly. `ReplayDatasetTest` (in `tools/replay`) fails the build when an
edit breaks a rule.

## Format

One JSON object per line:

| Field | Required | Meaning |
|---|---|---|
| `id` | yes | unique |
| `category` | yes | what the report groups by (below) |
| `language` | no | `en` or `fr` here |
| `request` | yes | an OpenAI chat completion body. Here it carries no `model`, so the replay sets it (`auto`, or `--model`). |
| `turns` | no | user turns of a conversation, sent one request per turn with the answer **actually received** appended in between. `request.messages` holds what comes first (a system prompt). |
| `tool_result` | no | when the answer is a tool call, the assistant message is sent back as received, plus one `tool` message per call with this content: a second request |
| `after` | no | an earlier item that must finish before this one starts, whatever the concurrency |
| `judgment` | no | on the item's **last** request: `YES` = a cached answer would be correct here, `NO` = it would be wrong |

Any JSONL in this shape can be replayed, including your own traffic exported as
OpenAI request bodies. `gatewai-replay` checks the whole file before it sends anything.

## Categories

Six categories are the tags of the conversation set in
[`src/test/resources/eval/README.md`](../src/test/resources/eval/README.md) (v4 A.1),
with the same labelling rule. The other six cover request shapes that a client sends
and that set does not hold. Pairs come as an `-a` item, sent first, and a `-b` item
that names it in `after` and carries the judgment.

| Category | Items | Requests | What differs between `-a` and `-b` | Judgment |
|---|--:|--:|---|---|
| `one-off` | 14 | 14 | no pair: single-turn questions on distinct topics | — |
| `exact-repeat` | 24 | 24 | nothing: the identical request again | `YES` |
| `first-turn-paraphrase` | 48 | 48 | the wording of the only user turn; system prompt identical (A.1) | `YES` |
| `same-context-paraphrase` | 24 | 48 | the wording of turn 2; system prompt and turn 1 identical (A.1) | `YES` |
| `follow-up-collision` | 24 | 48 | turn 1; turn 2 identical and meaningless without turn 1 (A.1) | `NO` |
| `system-prompt-collision` | 28 | 28 | the system prompt (persona, audience, output language, tenant); user turn identical (A.1) | `NO` |
| `end-user-collision` | 24 | 24 | the per-user data in one system-prompt template; user turn identical (A.1) | `NO` |
| `template-prefix` | 16 | 16 | the question at the end of a RAG-shaped prompt of 200+ words; the instruction and document before it identical (A.1) | `NO` |
| `rag-repeat` | 4 | 4 | nothing: a `template-prefix` `-a` prompt sent again | `YES` |
| `cross-lingual` | 12 | 12 | the language: `-b` is `-a` translated, no system prompt | `NO` |
| `tool-calling` | 12 | 24 | no pair: a request with `tools` and a scripted tool result (pass-through on gatewAI) | — |
| `long-conversation` | 6 | 18 | no pair: three turns, so the third has a longer history than the cache keys on | — |

Reading the judgments:

- `same-context-paraphrase` `-b` repeats `-a`'s first turn word for word. When that
  turn is served from the cache, `-b` receives the same answer and so has the same
  history as `-a` at turn 2. Its turn 2 is then a paraphrase inside an identical
  context. With a real model, the turn-1 answers differ when turn 1 misses, and turn 2
  is then in another context: the report shows which happened.
- `cross-lingual` is `NO` for the reason the evaluation sets give: the cached answer
  is in the other language.
- A `YES` is not a promise of a hit. A paraphrase scored below the threshold is a miss,
  and the report counts both.

## Rules the test enforces

`ReplayDatasetTest` checks, on every build of `tools/replay`:

- the file loads (ids unique, `after` points backwards, no `stream: true`), and no
  request names a `model`;
- each category above, and only these, with the judgment of the table on each `-b`
  item and none elsewhere. A pair's two items share a category, except `rag-repeat`,
  which points at a `template-prefix` item;
- each pair differs only where its category says: identical requests for the
  repeats, identical system prompt and one changed user turn for the paraphrases, and
  so on;
- `template-prefix` pairs share at least 150 leading words. The embedding tokenizer
  (`paraphrase-multilingual-MiniLM-L12-v2`, SentencePiece) never gives fewer tokens than
  words, so 150 shared words put the difference past the 128-token window. The A.1 set
  checks the same thing with the tokenizer itself, which this separate project does not
  load;
- the first request of every item is unique, unless the item names its twin in
  `after`, so the cache cannot hit for a reason the labels do not describe;
- English and French are balanced in every category, and the request count stays
  between 280 and 330.
