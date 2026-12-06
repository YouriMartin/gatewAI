package io.github.yourimartin.gatewai.replay;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import tools.jackson.databind.JsonNode;

/**
 * {@code gatewai-replay} (v4 E.1): replays a JSONL of OpenAI chat requests against
 * any OpenAI-compatible base URL — gatewAI, or the upstream without it, as the
 * baseline — and writes what happened: {@code report.md}, {@code requests.csv} and
 * {@code summary.json}.
 *
 * <p>Exit codes: 0 the run completed (whatever the answers); 1 with
 * {@code --fail-on-error}, when a request did not get a 2xx or was not sent; 2 a bad
 * command line, dataset or output directory, or an unexpected error; 130 interrupted.
 */
public final class Main {

  private Main() {
  }

  public static void main(String[] args) {
    System.exit(run(args, System.getenv(), System.out, System.err, duration -> Thread.sleep(duration)));
  }

  static int run(String[] args, Map<String, String> env, PrintStream out, PrintStream err,
                 Target.Sleeper sleeper) {
    Options options;
    try {
      options = Options.parse(args, env);
    } catch (Options.HelpRequested e) {
      out.print(Options.USAGE);
      return 0;
    } catch (Options.UsageException e) {
      err.println(e.getMessage());
      err.println();
      err.print(Options.USAGE);
      return 2;
    }
    Dataset dataset;
    try {
      dataset = Dataset.load(options.dataset(), options.limit());
    } catch (Dataset.InvalidDatasetException e) {
      err.println(e.getMessage());
      return 2;
    }
    try {
      return replay(options, dataset, out, err, sleeper);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      err.println("Interrupted");
      return 130;
    } catch (RuntimeException e) {
      err.println("The replay stopped on an unexpected error: " + e);
      return 2;
    }
  }

  private static int replay(Options options, Dataset dataset, PrintStream out, PrintStream err,
                            Target.Sleeper sleeper) throws InterruptedException {
    String runId = UUID.randomUUID().toString().substring(0, 8);
    Target target = new Target(options.baseUrl(), options.apiKey(), options.adminKey(),
        options.timeout(), options.maxWait(), sleeper);
    Target.Fetched models = target.models();
    Target.Fetched info = target.info();
    out.printf(Locale.ROOT, "Replaying %d items from %s against %s (run %s)%n", dataset.size(),
        dataset.path(), target.baseUrl(), runId);

    ItemPlayer player = new ItemPlayer(target, runId, options.model(), new AtomicInteger(),
        options.quiet() ? r -> { } : r -> out.println(progress(r)));
    Replay replay = new Replay(player, target, options.concurrency());
    Instant startedAt = Instant.now();
    Replay.Outcome outcome = replay.run(dataset);
    List<RequestRecord> records = outcome.records();
    Instant finishedAt = Instant.now();

    boolean gateway = isGatewai(info) || records.stream().anyMatch(r -> r.cache() != null);
    boolean pullDecisions = gateway && target.hasAdminKey();
    if (pullDecisions) {
      records = replay.withDecisions(records);
    }
    Instant from = startedAt.truncatedTo(ChronoUnit.SECONDS);
    Instant to = finishedAt.plusSeconds(1).truncatedTo(ChronoUnit.SECONDS);
    GreenFigures green = GreenFigures.unavailable(from, to, "not a gatewAI");
    if (gateway) {
      Target.Fetched report = target.greenReport(from, to);
      green = report.ok() ? new GreenFigures(from, to, report.body(), null)
          : GreenFigures.unavailable(from, to, report.problem());
    }

    Summary summary = Summary.of(dataset, records, outcome.notSent(), pullDecisions, gateway);
    RunInfo run = new RunInfo(runId, startedAt, finishedAt, target.baseUrl(), modelSent(options),
        options.concurrency(), options.timeout(), options.maxWait(), dataset.path().toString(),
        dataset.sha256(), dataset.size(), options.commit(), options.config(), options.hardware(),
        replayHost(), toolVersion(), targetVersion(info), modelIds(models),
        models.ok() ? null : models.problem(), pullDecisions);

    Path dir = options.out() != null ? options.out() : Path.of("target", "replay", runId);
    try {
      Files.createDirectories(dir);
      Files.writeString(dir.resolve("report.md"), MarkdownReport.render(run, summary, green),
          StandardCharsets.UTF_8);
      Files.writeString(dir.resolve("requests.csv"), RequestCsv.render(run, records), StandardCharsets.UTF_8);
      Files.writeString(dir.resolve("summary.json"), SummaryJson.render(run, summary, green),
          StandardCharsets.UTF_8);
    } catch (IOException e) {
      err.println("Cannot write the output to " + dir + ": " + e.getMessage());
      return 2;
    }
    printSummary(out, summary, dir);
    boolean incomplete = summary.ok() < summary.requests() || !summary.notSent().isEmpty();
    return options.failOnError() && incomplete ? 1 : 0;
  }

  static String progress(RequestRecord r) {
    Target.Exchange e = r.exchange();
    return String.format(Locale.ROOT, "%4d  %-30s %-4s %-4s %-6s %-24s %6d ms", r.sequence(), r.itemId(),
        "#" + r.step(), e.status() == 0 ? "---" : String.valueOf(e.status()),
        e.cache() == null ? "-" : e.cache(), e.model() != null ? e.model() : r.model() == null ? "-" : r.model(),
        e.latencyMs());
  }

  private static void printSummary(PrintStream out, Summary s, Path dir) {
    out.println();
    out.printf(Locale.ROOT, "%d items, %d requests: %d answered 2xx, %d did not%s%n", s.items(),
        s.requests(), s.ok(), s.requests() - s.ok(),
        s.notSent().isEmpty() ? "" : "; " + s.notSent().size() + " not sent (see the report)");
    if (s.gateway()) {
      out.printf(Locale.ROOT, "Cache: %s; cross-context hits %d of %d judged NO%n", s.outcomes(),
          s.crossContext().hits(), s.crossContext().ok());
    }
    Summary.Latency all = s.latency().getFirst();
    out.printf(Locale.ROOT, "Latency: p50 %d ms, p95 %d ms over %d answers%n", all.p50(), all.p95(),
        all.count());
    out.println("Report:  " + dir.resolve("report.md"));
    out.println("CSV:     " + dir.resolve("requests.csv"));
    out.println("Summary: " + dir.resolve("summary.json"));
  }

  private static String modelSent(Options options) {
    return options.model() != null ? options.model() + " (--model, on every request)"
        : "the dataset's own, else auto";
  }

  private static String replayHost() {
    return String.format(Locale.ROOT, "%s %s %s, %d CPUs, Java %s", System.getProperty("os.name"),
        System.getProperty("os.version"), System.getProperty("os.arch"),
        Runtime.getRuntime().availableProcessors(), System.getProperty("java.version"));
  }

  private static String toolVersion() {
    String version = Main.class.getPackage().getImplementationVersion();
    return version == null ? "dev" : version;
  }

  /** gatewAI's {@code /actuator/info} names it, so a run where every request failed is not a baseline. */
  static boolean isGatewai(Target.Fetched info) {
    return info.ok() && "gatewAI".equals(Json.text(info.body().path("build").path("name")));
  }

  private static String targetVersion(Target.Fetched info) {
    if (!info.ok()) {
      return "unknown (/actuator/info: " + info.problem() + ")";
    }
    String version = Json.text(info.body().path("build").path("version"));
    return version == null ? "unknown (/actuator/info has no build.version)" : version;
  }

  private static List<String> modelIds(Target.Fetched models) {
    List<String> ids = new ArrayList<>();
    if (models.ok()) {
      for (JsonNode model : models.body().path("data")) {
        String id = Json.text(model.path("id"));
        if (id != null) {
          ids.add(id);
        }
      }
    }
    return ids;
  }
}
