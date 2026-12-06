package io.github.yourimartin.gatewai.replay;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/**
 * The command line. Keys are read from the environment by default: a key given as
 * an argument shows in the process list of the machine it runs on.
 *
 * @param baseUrl      OpenAI-compatible base URL, ending with {@code /v1}
 * @param dataset      the JSONL to replay
 * @param apiKey       Bearer key for the chat requests; null sends none
 * @param adminKey     gatewAI admin key; pulls each decision by id when set
 * @param model        replaces every request's {@code model}; null keeps the dataset's ({@code auto}
 *                     when it names none)
 * @param concurrency  items in flight at most
 * @param timeout      per request
 * @param maxWait      time one request may spend waiting on 429 Retry-After
 * @param out          output directory; null for {@code target/replay/<run id>}
 * @param limit        replay the first items only; 0 for all
 * @param commit       the gateway commit, for the report's head
 * @param config       the target's configuration, for the report's head
 * @param hardware     the target's hardware, for the report's head
 * @param failOnError  exit 1 when a request did not get a 2xx or was not sent
 * @param quiet        no line per request
 */
record Options(String baseUrl, Path dataset, String apiKey, String adminKey, String model,
               int concurrency, Duration timeout, Duration maxWait, Path out, int limit, String commit,
               String config, String hardware, boolean failOnError, boolean quiet) {

  static final String API_KEY_ENV = "GATEWAI_REPLAY_API_KEY";
  static final String ADMIN_KEY_ENV = "GATEWAI_REPLAY_ADMIN_KEY";

  static final String USAGE = """
      Usage: java -jar gatewai-replay.jar --base-url URL [options]

      Replays a JSONL of OpenAI chat requests against an OpenAI-compatible endpoint
      and writes report.md, requests.csv and summary.json.

        --base-url URL      OpenAI-compatible base URL, e.g. http://localhost:8080/v1 (required)
        --dataset PATH      JSONL to replay (default: datasets/replay-v1.jsonl)
        --model NAME        set every request's model (default: the dataset's, else auto)
        --concurrency N     items in flight at most (default: 4)
        --timeout SECONDS   per request (default: 120)
        --max-wait SECONDS  time one request may wait on 429 Retry-After (default: 300)
        --limit N           replay the first N items only
        --out DIR           output directory (default: target/replay/<run id>)
        --commit TEXT       the gateway commit under test, for the report's head
        --config TEXT       the target's configuration, for the report's head
        --hardware TEXT     the target's hardware, for the report's head
        --fail-on-error     exit 1 when a request did not get a 2xx answer or was not sent
        --quiet             no line per request
        --help              this text

      Keys come from the environment, so they stay out of the process list:
        GATEWAI_REPLAY_API_KEY    Bearer key for the chat requests (none sent when unset)
        GATEWAI_REPLAY_ADMIN_KEY  gatewAI admin key: pulls each decision by its X-Request-Id
      --api-key and --admin-key exist for a target without a secret, such as the quickstart.
      """;

  /** Thrown on a bad command line; the message says what, and {@link #USAGE} how. */
  static final class UsageException extends Exception {
    private static final long serialVersionUID = 1L;

    UsageException(String message) {
      super(message);
    }
  }

  /** Thrown for {@code --help}. */
  static final class HelpRequested extends Exception {
    private static final long serialVersionUID = 1L;
  }

  static Options parse(String[] args, Map<String, String> env) throws UsageException, HelpRequested {
    String baseUrl = null;
    Path dataset = Path.of("datasets", "replay-v1.jsonl");
    String apiKey = blankToNull(env.get(API_KEY_ENV));
    String adminKey = blankToNull(env.get(ADMIN_KEY_ENV));
    String model = null;
    int concurrency = 4;
    Duration timeout = Duration.ofSeconds(120);
    Duration maxWait = Duration.ofSeconds(300);
    Path out = null;
    int limit = 0;
    String commit = null;
    String config = null;
    String hardware = null;
    boolean failOnError = false;
    boolean quiet = false;
    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      switch (arg) {
        case "--help", "-h" -> throw new HelpRequested();
        case "--fail-on-error" -> failOnError = true;
        case "--quiet" -> quiet = true;
        case "--base-url" -> baseUrl = value(args, ++i, arg);
        case "--dataset" -> dataset = Path.of(value(args, ++i, arg));
        case "--api-key" -> apiKey = value(args, ++i, arg);
        case "--admin-key" -> adminKey = value(args, ++i, arg);
        case "--model" -> model = value(args, ++i, arg);
        case "--concurrency" -> concurrency = positive(value(args, ++i, arg), arg, 1);
        case "--timeout" -> timeout = Duration.ofSeconds(positive(value(args, ++i, arg), arg, 1));
        case "--max-wait" -> maxWait = Duration.ofSeconds(positive(value(args, ++i, arg), arg, 0));
        case "--limit" -> limit = positive(value(args, ++i, arg), arg, 1);
        case "--out" -> out = Path.of(value(args, ++i, arg));
        case "--commit" -> commit = value(args, ++i, arg);
        case "--config" -> config = value(args, ++i, arg);
        case "--hardware" -> hardware = value(args, ++i, arg);
        default -> throw new UsageException("Unknown option: " + arg);
      }
    }
    if (baseUrl == null) {
      throw new UsageException("--base-url is required");
    }
    checkBaseUrl(baseUrl);
    return new Options(baseUrl, dataset, apiKey, adminKey, model, concurrency, timeout, maxWait,
        out, limit, commit, config, hardware, failOnError, quiet);
  }

  /** An absolute http(s) URL with a host, so every request built from it is valid. */
  private static void checkBaseUrl(String baseUrl) throws UsageException {
    if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
      throw new UsageException("--base-url must start with http:// or https://");
    }
    URI uri;
    try {
      uri = new URI(baseUrl);
    } catch (URISyntaxException e) {
      throw new UsageException("--base-url is not a valid URL: " + e.getMessage());
    }
    if (uri.getHost() == null || uri.getQuery() != null || uri.getFragment() != null) {
      throw new UsageException("--base-url needs a host, and no query or fragment: " + baseUrl);
    }
  }

  private static String value(String[] args, int index, String option) throws UsageException {
    if (index >= args.length || args[index].startsWith("--")) {
      throw new UsageException(option + " needs a value");
    }
    return args[index];
  }

  private static int positive(String value, String option, int min) throws UsageException {
    try {
      int parsed = Integer.parseInt(value);
      if (parsed >= min) {
        return parsed;
      }
    } catch (NumberFormatException e) {
      // Reported below.
    }
    throw new UsageException(option + " must be an integer of at least " + min + ", not " + value);
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
