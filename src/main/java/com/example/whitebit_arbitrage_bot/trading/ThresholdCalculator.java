package com.example.whitebit_arbitrage_bot.trading;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import com.example.whitebit_arbitrage_bot.config.TradingConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class ThresholdCalculator {

    private final ObjectMapper            mapper     = new ObjectMapper();
    private final Map<String, BigDecimal> thresholds = new ConcurrentHashMap<>();
    private final SymbolMapper            symbolMapper;
    private final TradingConfig           cfg;
    private ZoneId                        zone;

    public ThresholdCalculator(SymbolMapper symbolMapper, TradingConfig cfg) {
        this.symbolMapper = symbolMapper;
        this.cfg          = cfg;
    }

    @PostConstruct
    public void init() {
        zone = ZoneId.of(cfg.getTimezone());
        symbolMapper.getSymbols().forEach((binanceSymbol, whitebitSymbol) -> {
            try {
                List<double[]> candles = fetchCandles(whitebitSymbol);
                if (!candles.isEmpty()) {
                    BigDecimal threshold = calcThreshold(candles);
                    thresholds.put(binanceSymbol, threshold);
                    log.info(String.format("Threshold init %s : %.4f%%",
                            binanceSymbol, threshold.doubleValue()));
                }
            } catch (Exception e) {
                log.error("Threshold init error for {}", whitebitSymbol, e);
            }
        });
    }

    @Scheduled(fixedDelay = 60 * 60 * 1000)
    public void refresh() {
        symbolMapper.getSymbols().forEach((binanceSymbol, whitebitSymbol) -> {
            try {
                List<double[]> candles = fetchCandles(whitebitSymbol);
                if (candles.isEmpty()) return;

                BigDecimal updated  = calcThreshold(candles);
                BigDecimal previous = thresholds.put(binanceSymbol, updated);

                if (previous != null && !previous.equals(updated)) {
                    log.info(String.format("Threshold updated %s : %.4f%% -> %.4f%%",
                            binanceSymbol, previous.doubleValue(), updated.doubleValue()));
                }
            } catch (Exception e) {
                log.error("Threshold refresh error for {}", whitebitSymbol, e);
            }
        });
    }

    public BigDecimal getThreshold(String binanceSymbol) {
        return thresholds.getOrDefault(binanceSymbol, cfg.getThreshold().getDefaultValue());
    }

    // ===================== PRIVATE =====================

    private List<double[]> fetchCandles(String whitebitSymbol) throws Exception {
        String url = "https://whitebit.com/api/v1/public/kline"
                + "?market=" + whitebitSymbol
                + "&interval=1h&limit=48";
        return parseKlines(get(url));
    }

    BigDecimal calcThreshold(List<double[]> candles) {
        double high = candles.stream().mapToDouble(c -> c[3]).max().orElse(0);
        double low  = candles.stream().mapToDouble(c -> c[4]).min().orElse(0);
        double avg  = candles.stream().mapToDouble(c -> c[2]).average().orElse(0);

        if (avg == 0 || low == 0) return cfg.getThreshold().getDefaultValue();

        double downside   = (avg - low)  / avg * 100;
        double upside     = (high - avg) / avg * 100;
        double asymmetry  = upside > 0 ? downside / upside : 1.0;
        double range      = (high - low) / low * 100;
        double multiplier = timeMultiplier();
        double raw        = -(range * cfg.getThreshold().getRatio() * multiplier * asymmetry);

        BigDecimal threshold = BigDecimal.valueOf(raw)
                .max(cfg.getThreshold().getMax())
                .min(cfg.getThreshold().getMin());

        log.debug(String.format(
                "  range=%.2f%% down=%.2f%% up=%.2f%% asym=%.2f mult=%.1f -> %.4f%%",
                range, downside, upside, asymmetry, multiplier, threshold.doubleValue()));

        return threshold;
    }

    double timeMultiplier() {
        TradingConfig.Threshold t = cfg.getThreshold();
        int hour = LocalTime.now(zone).getHour();
        java.time.DayOfWeek day = LocalDate.now(zone).getDayOfWeek();

        boolean isWeekend = day == java.time.DayOfWeek.SATURDAY
                || day == java.time.DayOfWeek.SUNDAY;
        boolean isNight = hour >= t.getNightStart() || hour < t.getNightEnd();
        boolean isDay   = hour >= t.getDayStart()   && hour < t.getDayEnd();

        if (isNight && !isWeekend) return t.getNightMultiplier();
        if (isWeekend && isNight)  return t.getWeekendNightMultiplier();
        if (!isWeekend && isDay)   return t.getDayMultiplier();
        return 1.0;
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
}
