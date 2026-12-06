package io.github.yourimartin.gatewai.replay;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * What a run was, so its numbers can be read and rerun: the head of the report,
 * of {@code requests.csv} and of {@code summary.json}.
 *
 * @param runId           the run's id, inside every {@code X-Request-Id} it sent
 * @param startedAt       when the first request left
 * @param finishedAt      when the last answer came back
 * @param baseUrl         the target
 * @param model           what every request's {@code model} was set to, in words
 * @param concurrency     items in flight at most
 * @param timeout         per request
 * @param maxWait         time one request may wait on 429 Retry-After
 * @param dataset         the dataset file, as given
 * @param datasetSha256   its digest
 * @param items           items in it (after {@code --limit})
 * @param commit          the gateway commit, as the operator stated it; null when not stated
 * @param configuration   the target's configuration, as the operator stated it; null when not stated
 * @param hardware        the target's hardware, as the operator stated it; null when not stated
 * @param replayHost      the machine the CLI ran on, read from the JVM
 * @param toolVersion     this tool's version
 * @param targetVersion   {@code build.version} from the target's {@code /actuator/info}, or why
 *                        there is none
 * @param models          ids from the target's {@code GET /models}; empty when unavailable
 * @param modelsProblem   why {@code models} is empty; null when it was read
 * @param decisionsPulled the decision trace was read back with an admin key
 */
record RunInfo(String runId, Instant startedAt, Instant finishedAt, String baseUrl, String model,
               int concurrency, Duration timeout, Duration maxWait, String dataset,
               String datasetSha256, int items, String commit, String configuration,
               String hardware, String replayHost, String toolVersion, String targetVersion,
               List<String> models, String modelsProblem, boolean decisionsPulled) {

  RunInfo {
    models = List.copyOf(models);
  }

  static final String NOT_STATED = "not stated";

  /** The header lines, in order, as (label, value) pairs. */
  List<String[]> lines() {
    return List.of(
        new String[] {"Run", runId},
        new String[] {"Date", startedAt + " to " + finishedAt
            + " (" + Duration.between(startedAt, finishedAt).toSeconds() + " s)"},
        new String[] {"Target", baseUrl},
        new String[] {"Target version", targetVersion},
        new String[] {"Commit", orNotStated(commit)},
        new String[] {"Configuration", orNotStated(configuration)},
        new String[] {"Hardware", orNotStated(hardware)},
        new String[] {"Replay host", replayHost},
        new String[] {"Models offered", !models.isEmpty() ? String.join(", ", models)
            : modelsProblem == null ? "none listed by GET /models" : "unknown (GET /models: " + modelsProblem + ")"},
        new String[] {"Model sent", model},
        new String[] {"Dataset", dataset + " (" + items + " items, sha256 " + datasetSha256 + ")"},
        new String[] {"Concurrency", concurrency + " items in flight, timeout " + timeout.toSeconds()
            + " s, a 429 retried after its Retry-After for up to " + maxWait.toSeconds() + " s"},
        new String[] {"Decision trace", decisionsPulled ? "pulled by id with an admin key" : "not pulled"},
        new String[] {"Tool", "gatewai-replay " + toolVersion});
  }

  private static String orNotStated(String value) {
    return value == null || value.isBlank() ? NOT_STATED : value;
  }
}
