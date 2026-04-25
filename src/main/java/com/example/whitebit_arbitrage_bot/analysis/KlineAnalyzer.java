package com.example.whitebit_arbitrage_bot.analysis;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;

@Slf4j
@Component
public class KlineAnalyzer implements CommandLineRunner {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SymbolMapper symbolMapper;

    public KlineAnalyzer(SymbolMapper symbolMapper) {
        this.symbolMapper = symbolMapper;
    }

    @Override
    public void run(String... args) throws Exception {
        log.info("Analyzing 48h candles...");

        List<SymbolStats> results = new ArrayList<>();
        symbolMapper.getSymbols().forEach((binanceSymbol, whitebitSymbol) -> {
            try {
                SymbolStats stats = analyzeSymbol(binanceSymbol, whitebitSymbol);
                if (stats != null) results.add(stats);
                Thread.sleep(200);
            } catch (Exception e) {
                log.error("Analysis error for {}", whitebitSymbol, e);
            }
        });

        results.sort((a, b) -> Double.compare(b.score, a.score));

        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n========== PAIR RANKING ==========%n"));
        sb.append(String.format("%-12s | %8s | %8s | %8s | %8s | %8s | %8s%n",
                "Pair", "Avg%/h", "Range%", "Spread%", "Vol$", "Stab%", "Score"));
        sb.append("-".repeat(80)).append("\n");
        results.forEach(s -> sb.append(String.format(
                "%-12s | %8.4f | %8.4f | %8.4f | %8.0f | %8.4f | %8.4f%n",
                s.symbol, s.avgHourlyRange, s.totalRange,
                s.avgSpread, s.avgVolume, s.stability, s.score)));
        sb.append("=".repeat(80));
        log.info(sb.toString());

        StringBuilder rangesSb = new StringBuilder();
        rangesSb.append(String.format("%n========== PRICE RANGES (48h) ==========%n"));
        rangesSb.append(String.format("%-12s | %12s | %12s | %12s | %8s%n",
                "Pair", "Min", "Avg", "Max", "Range%"));
        rangesSb.append("-".repeat(65)).append("\n");
        results.forEach(s -> {
            String whitebitSymbol = symbolMapper.toWhitebit(s.symbol);
            if (whitebitSymbol == null) return;
            try {
                List<double[]> candles = fetchKlines(whitebitSymbol, "1h", 48);
                if (candles.isEmpty()) return;
                double min   = candles.stream().mapToDouble(c -> c[4]).min().orElse(0);
                double max   = candles.stream().mapToDouble(c -> c[3]).max().orElse(0);
                double avg   = candles.stream().mapToDouble(c -> c[2]).average().orElse(0);
                double range = min > 0 ? (max - min) / min * 100 : 0;
                rangesSb.append(String.format("%-12s | %12.8f | %12.8f | %12.8f | %8.4f%%%n",
                        s.symbol, min, avg, max, range));
            } catch (Exception e) {
                log.error("Range analysis error for {}", s.symbol, e);
            }
        });
        rangesSb.append("=".repeat(65));
        log.info(rangesSb.toString());

        analyzeHourlyPatterns();
    }

    private SymbolStats analyzeSymbol(String binanceSymbol, String whitebitSymbol) throws Exception {
        List<double[]> candles = fetchKlines(whitebitSymbol, "1h", 48);
        if (candles.size() < 24) return null;

        double totalVolume = 0;
        double totalRange  = 0;
        double minClose    = Double.MAX_VALUE;
        double maxClose    = -Double.MAX_VALUE;

        for (double[] candle : candles) {
            totalRange  += (candle[3] - candle[4]) / candle[4] * 100;
            totalVolume += candle[6];
            minClose = Math.min(minClose, candle[2]);
            maxClose = Math.max(maxClose, candle[2]);
        }

        double trend        = Math.abs((candles.get(candles.size() - 1)[4]
                - candles.get(0)[4]) / candles.get(0)[4] * 100);
        double avgHourly    = totalRange / candles.size();
        double avgVolume    = totalVolume / candles.size();
        double overallRange = (maxClose - minClose) / minClose * 100;
        double stability    = overallRange > 0 ? Math.max(0, 100 - trend / overallRange * 100) : 0;
        double score        = avgHourly * 0.4 + Math.log10(Math.max(avgVolume, 1)) * 0.3
                + stability * 0.01 - trend * 0.1;

        return new SymbolStats(binanceSymbol, avgHourly, overallRange,
                getSpread(whitebitSymbol), avgVolume, stability, score);
    }

    private double getSpread(String whitebitSymbol) {
        try {
            String url = "https://whitebit.com/api/v4/public/orderbook/"
                    + whitebitSymbol + "?limit=1";
            JsonNode root = mapper.readTree(get(url));
            JsonNode firstAsk = root.path("asks").path(0);
            JsonNode firstBid = root.path("bids").path(0);
            if (firstAsk.isMissingNode() || firstBid.isMissingNode()) return 999;
            double ask = firstAsk.get(0).asDouble();
            double bid = firstBid.get(0).asDouble();
            return bid > 0 ? (ask - bid) / bid * 100 : 999;
        } catch (Exception e) {
            return 999;
        }
    }

    public void analyzeHourlyPatterns() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n========== HOURLY PATTERNS (7 days) ==========%n"));
        sb.append(String.format("%-12s | %s%n", "Pair",
                "00 01 02 03 04 05 06 07 08 09 10 11 12 13 14 15 16 17 18 19 20 21 22 23"));
        sb.append("-".repeat(100)).append("\n");

        symbolMapper.getSymbols().forEach((binanceSymbol, whitebitSymbol) -> {
            try {
                List<double[]> candles = fetchKlines(whitebitSymbol, "1h", 168);
                if (candles.isEmpty()) return;

                Map<Integer, List<Double>> changesByHour = new TreeMap<>();
                for (int i = 0; i < 24; i++) changesByHour.put(i, new ArrayList<>());

                for (double[] candle : candles) {
                    int hour = java.time.LocalDateTime
                            .ofEpochSecond((long) candle[0], 0,
                                    java.time.ZoneOffset.ofHours(2))
                            .getHour();
                    changesByHour.get(hour).add((candle[2] - candle[1]) / candle[1] * 100);
                }

                StringBuilder row = new StringBuilder(String.format("%-12s | ", binanceSymbol));
                changesByHour.forEach((hour, changes) -> {
                    double avg = changes.stream().mapToDouble(Double::doubleValue).average().orElse(0);
                    row.append(avg <= -0.15 ? "🔴" : avg <= -0.05 ? "🟡"
                            : avg >= 0.15 ? "🟢" : avg >= 0.05 ? "🟩" : "⬜").append(" ");
                });
                sb.append(row).append("\n");

                int worst = changesByHour.entrySet().stream()
                        .min(Comparator.comparingDouble(e -> e.getValue().stream()
                                .mapToDouble(Double::doubleValue).average().orElse(0)))
                        .map(Map.Entry::getKey).orElse(0);
                int best = changesByHour.entrySet().stream()
                        .max(Comparator.comparingDouble(e -> e.getValue().stream()
                                .mapToDouble(Double::doubleValue).average().orElse(0)))
                        .map(Map.Entry::getKey).orElse(0);

                sb.append(String.format("              -> worst: %02d:00 (%.3f%%) | best: %02d:00 (%.3f%%)%n",
                        worst, changesByHour.get(worst).stream().mapToDouble(Double::doubleValue).average().orElse(0),
                        best, changesByHour.get(best).stream().mapToDouble(Double::doubleValue).average().orElse(0)));

            } catch (Exception e) {
                log.error("Hourly pattern error for {}", whitebitSymbol, e);
            }
        });

        sb.append("=".repeat(100)).append("\n");
        sb.append("🔴 drop>0.15% | 🟡 drop 0.05-0.15% | ⬜ neutral | 🟩 rise 0.05-0.15% | 🟢 rise>0.15%");
        log.info(sb.toString());
    }

    private List<double[]> fetchKlines(String whitebitSymbol, String interval, int limit) throws Exception {
        String url = "https://whitebit.com/api/v1/public/kline"
                + "?market=" + whitebitSymbol
                + "&interval=" + interval
                + "&limit=" + limit;
        return parseKlines(get(url));
    }

    private List<double[]> parseKlines(String response) throws Exception {
        JsonNode result = mapper.readTree(response).path("result");
        List<double[]> candles = new ArrayList<>();
        for (JsonNode row : result) {
            if (!row.isArray() || row.size() < 7) continue;
            try {
                candles.add(new double[]{
                        row.get(0).asDouble(),
                        row.get(1).asDouble(),
                        row.get(2).asDouble(),
                        row.get(3).asDouble(),
                        row.get(4).asDouble(),
                        row.get(5).asDouble(),
                        row.get(6).asDouble(),
                });
            } catch (Exception ignored) {}
        }
        return candles;
    }

    private String get(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream()));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();
        return sb.toString();
    }

    static class SymbolStats {
        String symbol;
        double avgHourlyRange;
        double totalRange;
        double avgSpread;
        double avgVolume;
        double stability;
        double score;

        SymbolStats(String symbol, double avgHourlyRange, double totalRange,
                    double avgSpread, double avgVolume, double stability, double score) {
            this.symbol         = symbol;
            this.avgHourlyRange = avgHourlyRange;
            this.totalRange     = totalRange;
            this.avgSpread      = avgSpread;
            this.avgVolume      = avgVolume;
            this.stability      = stability;
            this.score          = score;
        }
    }
}
