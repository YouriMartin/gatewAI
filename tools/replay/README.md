# gatewai-replay

Replays a JSONL of OpenAI chat requests against **any** OpenAI-compatible base URL and
writes down what happened (v4 E.1). Point it at gatewAI to see what the cache and the
router did with the traffic. Point it at the same upstream without gatewAI to get the
baseline. The default dataset is [`datasets/replay-v1.jsonl`](../../datasets/README.md).

This is a separate Maven project, not a module of the gateway build. The gateway jar
does not change, and nothing here runs inside it.

## Build

From the repository root (Java 25, the root Maven wrapper):

```bash
./mvnw -f tools/replay/pom.xml package        # tests, Checkstyle, the dataset rules
# → tools/replay/target/gatewai-replay.jar
```

`verify` adds SpotBugs, as the gateway's own gate does.

## Run it

Against the quickstart on the `mock` preset (no model, no key):

```bash
GATEWAI_RATELIMIT_REQUESTSPERMINUTE=6000 \
  docker compose -f docker-compose.quickstart.yml up -d --wait
java -jar tools/replay/target/gatewai-replay.jar \
  --base-url http://localhost:8080/v1 \
  --api-key gw_quickstart-demo-key --admin-key gw_quickstart-demo-key \
  --commit "$(git rev-parse --short HEAD)" --config "quickstart, mock preset"
```

The variable is optional. Without it, the quickstart allows each client 60 requests
per minute. The replay then waits out each `429` and the run takes about five minutes
instead of a few seconds. `scripts/replay-check.sh` does all of this and checks the
result.

Against an upstream without gatewAI, the baseline, here an Ollama:

```bash
java -jar tools/replay/target/gatewai-replay.jar \
  --base-url http://localhost:11434/v1 --model qwen2.5:0.5b --config "Ollama 0.30.11, direct"
```

Keys come from the environment, so they stay out of the process list:
`GATEWAI_REPLAY_API_KEY` for the chat requests, `GATEWAI_REPLAY_ADMIN_KEY` for gatewAI's
decision trace. `--api-key` and `--admin-key` exist for a target whose key is no secret,
like the quickstart's demo key.

| Option | Default | |
|---|---|---|
| `--base-url URL` | required | ends with `/v1`. `/chat/completions` is appended to it |
| `--dataset PATH` | `datasets/replay-v1.jsonl` | checked in full before anything is sent |
| `--model NAME` | the dataset's, else `auto` | set on every request |
| `--concurrency N` | 4 | items in flight. An item with `after` waits for that item, whatever N |
| `--timeout SECONDS` | 120 | per request |
| `--max-wait SECONDS` | 300 | how long one request may wait on `429` `Retry-After` |
| `--limit N` | all | the first N items only |
| `--out DIR` | `target/replay/<run id>` | |
| `--commit`, `--config`, `--hardware` | not stated | text for the report's head: the gateway commit, the target's configuration, its hardware |
| `--fail-on-error` | off | exit 1 when a request did not get a 2xx, or was not sent |
| `--quiet` | off | no line per request |

Exit codes: `0` the run completed, whatever the answers were; `1` with
`--fail-on-error` when a request failed or was not sent; `2` a bad command line,
dataset or output directory, or an unexpected error; `130` interrupted.

## What it writes

Three files in the output directory, all headed by the run: id, date, target, the
target's `build.version` (from `/actuator/info`), commit, configuration, hardware, the
machine the CLI ran on, the models `GET /models` lists, and the dataset's path and
SHA-256.

- **`report.md`**: requests and failures; the cache by category with hit rate,
  judged `YES` hits and judged `NO` hits; the cross-context hit rate with every such hit
  and the request it was served from; latency p50/p95/max overall and per cache
  outcome; tool calling; the decision trace; cost and CO2.
- **`requests.csv`**: one row per request with every column the report is derived
  from. The head is `#` lines: `pandas.read_csv(path, comment="#")`. `sequence` is the
  order the requests left in. `similarity` and `threshold` are empty where no lookup ran
  (a `BYPASS`) or it found no candidate: the gateway records a `0` there, and a `0`
  would read as a measured similarity.
- **`summary.json`**: the report's figures for a script (rates as fractions, `null`
  when nothing is under them), with the counts per step of each category and the
  gateway's green report embedded as it came. `scripts/replay-check.sh` reads it, and
  `SummaryJsonTest` pins the keys it reads.

### How each figure is made

- **Cache outcome**: the `X-GatewAI-Cache` header of the answer. A target that never
  sends it is reported as a baseline, and the cache, decision and green sections are
  left out rather than shown as zeros.
- **Hit rate**: `HIT` over the 2xx answers of the category.
- **Cross-context hit rate**: hits among the 2xx answers to requests judged `NO`; lower
  is better. With an admin key, each hit names the request it was served from, read
  from the decision's `originCorrelationId`.
- **Latency**: measured by the client, from sending the request to reading the last
  byte, on 2xx answers, nearest-rank percentiles. It includes the network to the target,
  and after a `429` it covers only the attempt that was answered. It is a replay figure,
  not the gateway's overhead: that is E.2's benchmark.
- **Tool calling**: requests that declared `tools` (pass-through on gatewAI, ADR 0016):
  how many were answered 2xx, how many scripted round trips got a tool call, and how many
  got an answer to the tool result.
- **Decision trace** (admin key): each request's `GET /v1/admin/decisions/{id}`, read
  after the run under the `X-Request-Id` the replay set (`rp-<run>-<item>-<step>`). The
  gateway keeps that id as its correlation id. It writes the decision rows off the
  request path, so a `404`, or a decision whose router row is not there yet (anything
  but a hit has one), is read again up to 15 times, 200 ms apart.
- **Not sent**: a conversation stops when a turn fails or is answered without text to
  follow (a tool call, a `null` content). Each turn left is listed with the reason,
  counted in its category, and named beside the rates when it was the judged one. It
  is in no denominator, so it cannot shrink one unseen.
- **Cost and CO2**: gatewAI's own `GET /v1/reports/green` over the run's window, with
  its pricing basis, emissions scope and notes. **Nothing is computed here.** The window
  is the run's, so anything else the gateway served meanwhile is counted too. The report
  prints the window's request count beside the run's own count, so a difference shows.

## What it does not do

- **No streaming.** A request with `stream: true` is refused when the dataset is read.
  The latency would mean the first byte on some requests and the whole answer on others.
- **It does not reset the cache.** A second run against the same gateway finds the
  first run's answers stored. Start from a fresh database (`down -v`) when the numbers
  must be comparable.
- **Only a `429` is retried**, after its `Retry-After`. Any other failure is recorded
  as it happened, and a failed conversation turn ends that conversation.
- **Its versions are not inherited.** This pom declares the gateway's parent, Checkstyle
  and SpotBugs versions a second time, and Dependabot updates it in PRs of its own.
  `scripts/check-replay-versions.sh` fails CI when the two poms disagree.
