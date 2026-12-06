package io.github.yourimartin.gatewai.replay;

import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Renders {@code report.md}. Every figure comes from {@link Summary} or from the
 * gateway's own report, and says what it is over: a rate always shows its
 * numerator and denominator, and a figure the target cannot give says why rather
 * than printing a zero. Text from the dataset (ids, categories) is escaped before it
 * goes into a table, so a {@code |} in it cannot shift a column.
 */
final class MarkdownReport {

  private MarkdownReport() {
  }

  static String render(RunInfo info, Summary summary, GreenFigures green) {
    StringBuilder md = new StringBuilder();
    md.append("# gatewAI replay report\n\n");
    md.append("| | |\n|---|---|\n");
    for (String[] line : info.lines()) {
      md.append("| ").append(line[0]).append(" | ").append(cell(line[1])).append(" |\n");
    }
    md.append('\n');
    if (!summary.gateway()) {
      md.append("> No answer carried `X-GatewAI-Cache`: the target is read as a plain OpenAI-compatible ")
          .append("upstream (a baseline). Cache, decision and green figures do not apply to it.\n\n");
    }
    requests(md, summary);
    if (summary.gateway()) {
      categories(md, summary);
      crossContext(md, summary);
    }
    latency(md, summary);
    passThrough(md, summary);
    if (summary.decisions() != null) {
      decisions(md, summary.decisions());
    }
    green(md, summary, green);
    failures(md, summary);
    notSent(md, summary);
    return md.toString();
  }

  private static void requests(StringBuilder md, Summary s) {
    md.append("## Requests\n\n");
    md.append(String.format(Locale.ROOT, "%d items played as %d requests; %d answered 2xx, %d did not.",
        s.items(), s.requests(), s.ok(), s.requests() - s.ok()));
    if (!s.notSent().isEmpty()) {
      md.append(String.format(Locale.ROOT, " **%d requests the dataset describes were not sent** (listed at the "
          + "end).", s.notSent().size()));
    }
    if (s.retries() > 0) {
      md.append(String.format(Locale.ROOT, " %d answers were 429 and retried after their Retry-After "
          + "(%.1f s waited in all); latency is the attempt that was answered.", s.retries(),
          s.waitedMs() / 1000.0));
    }
    md.append("\n\n");
    if (s.gateway()) {
      md.append("`X-GatewAI-Cache` over the 2xx answers: ");
      md.append(s.outcomes().entrySet().stream()
          .map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", ")));
      md.append(".\n\n");
    }
  }

  private static void categories(StringBuilder md, Summary s) {
    md.append("## Cache by category\n\n");
    md.append("Hit rate is HIT over the category's 2xx answers. *Judged* columns count only the ")
        .append("requests the dataset labels: YES = a cached answer would be right, NO = it would ")
        .append("be wrong (a hit there is a cross-context hit).\n\n");
    md.append("| Category | Requests | 2xx | HIT | MISS | BYPASS | Hit rate | Judged YES: hits | ")
        .append("Judged NO: hits | Not sent |\n");
    md.append("|---|--:|--:|--:|--:|--:|--:|--:|--:|--:|\n");
    for (Summary.CategoryStats c : s.categories()) {
      md.append(String.format(Locale.ROOT, "| %s | %d | %d | %d | %d | %d | %s | %s | %s | %d |%n",
          cell(c.name()), c.requests(), c.ok(), c.hit(), c.miss(), c.bypass(), percent(c.hitRate()),
          c.judgedYes() == 0 ? "—" : c.yesHits() + " / " + c.judgedYes(),
          c.judgedNo() == 0 ? "—" : c.noHits() + " / " + c.judgedNo(), c.notSent()));
    }
    md.append('\n');
  }

  private static void crossContext(StringBuilder md, Summary s) {
    md.append("## Cross-context hits\n\n");
    Summary.Judged no = s.crossContext();
    Summary.Judged yes = s.sameContext();
    md.append(String.format(Locale.ROOT, "- **Cross-context hit rate: %s** (%d of %d 2xx answers judged NO "
        + "were served from the cache — lower is better)%s.%n", percent(no.rate()), no.hits(), no.ok(),
        unsent(no)));
    md.append(String.format(Locale.ROOT, "- Same-context hit rate: %s (%d of %d 2xx answers judged YES)%s.%n%n",
        percent(yes.rate()), yes.hits(), yes.ok(), unsent(yes)));
    if (s.crossHits().isEmpty()) {
      return;
    }
    md.append("| Request | Category | Served from | Similarity |\n|---|---|---|--:|\n");
    for (Summary.CrossHit hit : s.crossHits()) {
      Decision decision = hit.record().decision();
      md.append(String.format(Locale.ROOT, "| %s #%s | %s | %s | %s |%n", code(hit.record().itemId()),
          hit.record().step(), cell(hit.record().category()),
          hit.servedFrom() != null ? code(hit.servedFrom())
              : decision == null ? "unknown (no decision trace)" : "outside this run",
          decision == null || decision.similarity() == null ? "—"
              : String.format(Locale.ROOT, "%.4f", decision.similarity())));
    }
    md.append('\n');
  }

  private static void latency(StringBuilder md, Summary s) {
    md.append("## Latency\n\n");
    md.append("Measured by the client, from sending the request to reading the last byte of the ")
        .append("answer, over 2xx answers; nearest-rank percentiles, in milliseconds. It includes ")
        .append("the network between the replay host and the target.\n\n");
    md.append("| Answers | Count | p50 | p95 | max |\n|---|--:|--:|--:|--:|\n");
    for (Summary.Latency row : s.latency()) {
      md.append(String.format(Locale.ROOT, "| %s | %d | %d | %d | %d |%n", row.label(), row.count(),
          row.p50(), row.p95(), row.max()));
    }
    md.append('\n');
  }

  private static void passThrough(StringBuilder md, Summary s) {
    Summary.PassThrough p = s.passThrough();
    md.append("## Tool calling (pass-through on gatewAI)\n\n");
    if (p.requests() == 0) {
      md.append("No request declared tools.\n\n");
      return;
    }
    md.append(String.format(Locale.ROOT, "- Requests with tools: %d, answered 2xx: %d (**%s**).%n",
        p.requests(), p.ok(), percent(p.successRate())));
    md.append(String.format(Locale.ROOT, "- Round trips scripted: %d; a tool call came back on %d; "
        + "the tool result got a 2xx answer on %d.%n", p.roundTrips(), p.toolCalls(), p.completed()));
    if (p.routed() != null) {
      md.append(String.format(Locale.ROOT, "- Marked as pass-through in the decision trace: %d of %d.%n",
          p.routed(), p.requests()));
    }
    md.append('\n');
  }

  private static void decisions(StringBuilder md, Summary.Decisions d) {
    md.append("## Decision trace\n\n");
    md.append(String.format(Locale.ROOT, "- Decisions read back: %d.%n", d.pulled()));
    if (!d.missing().isEmpty()) {
      md.append("- Without one: ").append(join(d.missing())).append(".\n");
    }
    if (!d.tiers().isEmpty()) {
      md.append("- Tier chosen by the router (cache hits never reach it): ").append(join(d.tiers()))
          .append(".\n");
    }
    if (!d.reasons().isEmpty()) {
      md.append("- Cache decisions that were not a plain lookup: ").append(join(d.reasons())).append(".\n");
    }
    md.append('\n');
  }

  private static void green(StringBuilder md, Summary s, GreenFigures g) {
    md.append("## Cost and CO2\n\n");
    if (!s.gateway()) {
      md.append("Not available: the target is not a gatewAI, and this tool computes no cost or CO2 ")
          .append("of its own.\n\n");
      return;
    }
    if (g.body() == null) {
      md.append("Not available: `GET /v1/reports/green` failed (").append(g.problem()).append(").\n\n");
      return;
    }
    md.append("From the gateway's `GET /v1/reports/green?from=").append(g.from()).append("&to=")
        .append(g.to()).append("`, not computed here. **The window is the run's**: whatever else the ")
        .append("gateway served in it is counted too — compare its request count with this run's.\n\n");
    md.append("| | |\n|---|---|\n");
    row(md, "Requests in the window", g.text("total_requests") + " (this run: " + s.requests() + ")");
    String currency = g.text("currency");
    row(md, "Cost", money(g.text("total_cost"), currency));
    row(md, "Cost avoided by the cache", money(g.text("total_cost_avoided"), currency));
    row(md, "Pricing basis", g.text("pricing_basis"));
    row(md, "Pricing note", g.text("pricing_note"));
    row(md, "CO2 (g)", g.text("total_grams_co2"));
    row(md, "CO2 avoided (g)", g.text("total_grams_co2_avoided"));
    row(md, "Emissions scope", g.text("emissions_scope"));
    row(md, "Scope note", g.text("emissions_scope_note"));
    row(md, "Scope basis", g.text("scope_basis"));
    md.append('\n');
  }

  /** An amount with its currency; the gateway gives no single figure across a currency change. */
  private static String money(String amount, String currency) {
    if (currency == null) {
      return "no single currency in the window (see the gateway's report)";
    }
    return amount == null ? null : amount + " " + currency;
  }

  private static void failures(StringBuilder md, Summary s) {
    if (s.failures().isEmpty()) {
      return;
    }
    md.append("## Requests without a 2xx answer\n\n| Request | Status | Error |\n|---|--:|---|\n");
    for (RequestRecord record : s.failures()) {
      md.append(String.format(Locale.ROOT, "| %s #%s | %s | %s |%n", code(record.itemId()), record.step(),
          record.exchange().status() == 0 ? "none" : String.valueOf(record.exchange().status()),
          cell(RequestCsv.errorText(record))));
    }
    md.append('\n');
  }

  private static void notSent(StringBuilder md, Summary s) {
    if (s.notSent().isEmpty()) {
      return;
    }
    md.append("## Requests not sent\n\n")
        .append("Described by the dataset, never sent: they are in no count above, judged or not.\n\n")
        .append("| Request | Category | Judged | Why |\n|---|---|---|---|\n");
    for (NotSent n : s.notSent()) {
      md.append(String.format(Locale.ROOT, "| %s #%s | %s | %s | %s |%n", code(n.itemId()), n.step(),
          cell(n.category()), n.judgment() == null ? "—" : n.judgment(), cell(n.reason())));
    }
    md.append('\n');
  }

  /** "; 2 judged requests not sent" when there are some, nothing otherwise. */
  private static String unsent(Summary.Judged judged) {
    return judged.notSent() == 0 ? ""
        : String.format(Locale.ROOT, "; **%d judged requests not sent**", judged.notSent());
  }

  private static void row(StringBuilder md, String label, String value) {
    md.append("| ").append(label).append(" | ").append(value == null ? "—" : cell(value)).append(" |\n");
  }

  private static String join(Map<String, Integer> counts) {
    return counts.entrySet().stream().map(e -> e.getKey() + " " + e.getValue())
        .collect(Collectors.joining(", "));
  }

  static String percent(Double rate) {
    return rate == null ? "—" : String.format(Locale.ROOT, "%.1f %%", rate * 100);
  }

  private static String cell(String text) {
    return text.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
  }

  /** Dataset text as inline code in a table cell: no backtick to close it, no pipe to split it. */
  private static String code(String text) {
    return "`" + cell(text.replace('`', '\'')) + "`";
  }
}
