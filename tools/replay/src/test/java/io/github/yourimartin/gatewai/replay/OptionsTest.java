package io.github.yourimartin.gatewai.replay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

class OptionsTest {

  @Test
  void defaults() throws Exception {
    Options options = Options.parse(new String[] {"--base-url", "http://localhost:8080/v1"}, Map.of());

    assertThat(options.dataset()).isEqualTo(Path.of("datasets", "replay-v1.jsonl"));
    assertThat(options.concurrency()).isEqualTo(4);
    assertThat(options.timeout()).isEqualTo(Duration.ofSeconds(120));
    assertThat(options.maxWait()).isEqualTo(Duration.ofSeconds(300));
    assertThat(options.model()).isNull();
    assertThat(options.apiKey()).isNull();
    assertThat(options.adminKey()).isNull();
    assertThat(options.limit()).isZero();
    assertThat(options.failOnError()).isFalse();
  }

  @Test
  void keysComeFromTheEnvironmentAndAnArgumentWins() throws Exception {
    Map<String, String> env = Map.of(Options.API_KEY_ENV, "gw_env", Options.ADMIN_KEY_ENV, "gw_admin_env");

    Options fromEnv = Options.parse(new String[] {"--base-url", "http://x/v1"}, env);
    Options fromArgs = Options.parse(new String[] {"--base-url", "http://x/v1", "--api-key", "gw_arg"}, env);

    assertThat(fromEnv.apiKey()).isEqualTo("gw_env");
    assertThat(fromEnv.adminKey()).isEqualTo("gw_admin_env");
    assertThat(fromArgs.apiKey()).isEqualTo("gw_arg");
  }

  @Test
  void everyOption() throws Exception {
    Options options = Options.parse(new String[] {"--base-url", "https://x/v1", "--dataset", "d.jsonl",
        "--model", "m", "--concurrency", "8", "--timeout", "30", "--max-wait", "0", "--limit", "5",
        "--out", "o", "--commit", "c", "--config", "k", "--hardware", "h", "--fail-on-error", "--quiet"},
        Map.of());

    assertThat(options).isEqualTo(new Options("https://x/v1", Path.of("d.jsonl"), null, null, "m", 8,
        Duration.ofSeconds(30), Duration.ZERO, Path.of("o"), 5, "c", "k", "h", true, true));
  }

  @Test
  void rejectsWhatItCannotUse() {
    assertThatThrownBy(() -> Options.parse(new String[] {}, Map.of())).hasMessage("--base-url is required");
    assertThatThrownBy(() -> Options.parse(new String[] {"--base-url", "localhost:8080"}, Map.of()))
        .hasMessage("--base-url must start with http:// or https://");
    assertThatThrownBy(() -> Options.parse(new String[] {"--base-url", "http://"}, Map.of()))
        .hasMessageStartingWith("--base-url");
    assertThatThrownBy(() -> Options.parse(new String[] {"--base-url", "http://host/v1 "}, Map.of()))
        .hasMessageStartingWith("--base-url is not a valid URL");
    assertThatThrownBy(() -> Options.parse(new String[] {"--base-url", "http://host/v1?x=1"}, Map.of()))
        .hasMessage("--base-url needs a host, and no query or fragment: http://host/v1?x=1");
    assertThatThrownBy(() -> Options.parse(new String[] {"--base-url"}, Map.of()))
        .hasMessage("--base-url needs a value");
    assertThatThrownBy(() -> Options.parse(new String[] {"--model", "--quiet"}, Map.of()))
        .hasMessage("--model needs a value");
    assertThatThrownBy(() -> Options.parse(new String[] {"--limit", "x"}, Map.of()))
        .hasMessage("--limit must be an integer of at least 1, not x");
    assertThatThrownBy(() -> Options.parse(new String[] {"--verbose"}, Map.of()))
        .hasMessage("Unknown option: --verbose");
    assertThatThrownBy(() -> Options.parse(new String[] {"--help"}, Map.of()))
        .isInstanceOf(Options.HelpRequested.class);
  }
}
