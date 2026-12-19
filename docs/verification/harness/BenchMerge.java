package com.altbank.performance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;

/** Merges per-worker-count result files (each produced by the real PerformanceRunner) into one report via the real PerfReportWriter. */
public class BenchMerge {
    public static void main(String[] a) throws Exception {
        ObjectMapper om = new ObjectMapper(); List<PerfResult> all = new ArrayList<>(); JsonNode first = null; List<Integer> ws = new ArrayList<>();
        for (String w : new String[]{"1", "5", "10", "20"}) {
            Path dir = Path.of("/home/claude/bench-runs/w" + w);
            Path json; try (var s = Files.list(dir)) { json = s.filter(p -> p.getFileName().toString().startsWith("perf-") && p.toString().endsWith(".json")).findFirst().orElseThrow(); }
            JsonNode doc = om.readTree(Files.readString(json)); if (first == null) first = doc;
            all.add(om.treeToValue(doc.get("results").get(0), PerfResult.class)); ws.add(Integer.parseInt(w));
        }
        var info = new PerfReportWriter.RunInfo(first.get("requests").asInt(), first.get("accounts").asInt(), first.get("hotAccounts").asInt(), first.get("seed").asLong(),
                first.get("postgres").asText(), first.get("hikariMaxPoolSize").asInt(), first.get("monitorOnSeparateDatabase").asBoolean(), ws);
        Path latest = PerfReportWriter.write(Path.of(a[0]), all, info);
        System.out.println(latest);
    }
}
