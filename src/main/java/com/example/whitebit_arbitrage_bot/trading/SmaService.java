package com.example.whitebit_arbitrage_bot.trading;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class SmaService {

    static final int SMA_SHORT_SIZE = 360;
    static final int SMA_LONG_SIZE  = 720;
    private static final int MICRO_LONG = 10;

    private final ObjectMapper mapper = new ObjectMapper();

    private final Map<String, Deque<Double>> shortWindows   = new ConcurrentHashMap<>();
    private final Map<String, Deque<Double>> longWindows    = new ConcurrentHashMap<>();
    private final Map<String, Deque<Double>> microPrices    = new ConcurrentHashMap<>();
    private final Map<String, Double>        previousPrices = new ConcurrentHashMap<>();

    private final SymbolMapper symbolMapper;

    public SmaService(SymbolMapper symbolMapper) {
        this.symbolMapper = symbolMapper;
    }

    @PostConstruct
    public void init() {
        symbolMapper.getSymbols().forEach((binanceSymbol, whitebitSymbol) -> {
            try {
                List<double[]> candles = fetchKlines(whitebitSymbol, 720);
                initFromHistory(binanceSymbol, candles);

                Deque<Double> sw = shortWindows.get(binanceSymbol);
                Deque<Double> lw = longWindows.get(binanceSymbol);
                log.info(String.format(
                        "SMA initialized %s | short(%d): %.8f | long(%d): %.8f",
                        binanceSymbol,
                        sw != null ? sw.size() : 0, getSmaShort(binanceSymbol),
                        lw != null ? lw.size() : 0, getSmaLong(binanceSymbol)));
            } catch (Exception e) {
                log.error("SMA init error for {}", whitebitSymbol, e);
            }
        });
    }

    public void initFromHistory(String symbol, List<double[]> candles) {
        Deque<Double> shortWindow = shortWindows.computeIfAbsent(symbol, k -> new ArrayDeque<>());
        Deque<Double> longWindow  = longWindows.computeIfAbsent(symbol, k -> new ArrayDeque<>());
        candles.forEach(c -> {
            double close = c[2];
            longWindow.addLast(close);
            if (longWindow.size() > SMA_LONG_SIZE) longWindow.pollFirst();
            shortWindow.addLast(close);
            if (shortWindow.size() > SMA_SHORT_SIZE) shortWindow.pollFirst();
        });
    }

    public void addTick(String symbol, double price) {
        Deque<Double> micro = microPrices.computeIfAbsent(symbol, k -> new ArrayDeque<>());
        micro.addLast(price);
        if (micro.size() > MICRO_LONG) micro.pollFirst();
        previousPrices.put(symbol, price);
    }

    public double getSmaShort(String symbol) {
        Deque<Double> w = shortWindows.get(symbol);
        return w == null ? 0 : w.stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    public double getSmaLong(String symbol) {
        Deque<Double> w = longWindows.get(symbol);
        return w == null ? 0 : w.stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    public boolean isReady(String symbol) {
        Deque<Double> sw = shortWindows.get(symbol);
        Deque<Double> lw = longWindows.get(symbol);
        return sw != null && sw.size() >= SMA_SHORT_SIZE
                && lw != null && lw.size() >= SMA_LONG_SIZE;
    }

    public Deque<Double> getMicroPrices(String symbol) {
        return microPrices.getOrDefault(symbol, new ArrayDeque<>());
    }

    public void clearMicroPrices(String symbol) {
        microPrices.getOrDefault(symbol, new ArrayDeque<>()).clear();
    }

    public Deque<Double> getLongWindow(String symbol) {
        return longWindows.getOrDefault(symbol, new ArrayDeque<>());
    }

    // ===================== SIGNAL METHODS =====================

    /** Price has bounced 0.10%+ from the micro-window low. */
    public boolean isReversing(String symbol) {
        Deque<Double> micro = microPrices.getOrDefault(symbol, new ArrayDeque<>());
        if (micro.size() < MICRO_LONG) return false;
        List<Double> list = new ArrayList<>(micro);
        double min     = list.stream().mapToDouble(Double::doubleValue).min().orElse(0);
        double current = list.get(list.size() - 1);
        return (current - min) / min * 100 >= 0.10;
    }

    /** Stricter reversal check (0.20%+) used during a downtrend. */
    public boolean isReversingStrong(String symbol) {
        Deque<Double> micro = microPrices.getOrDefault(symbol, new ArrayDeque<>());
        if (micro.size() < MICRO_LONG) return false;
        List<Double> list = new ArrayList<>(micro);
        double min     = list.stream().mapToDouble(Double::doubleValue).min().orElse(0);
        double current = list.get(list.size() - 1);
        return (current - min) / min * 100 >= 0.20;
    }

    /** 70%+ of tracked symbols are more than 1% below their short SMA. */
    public boolean isMarketInDowntrend(Map<String, Double> currentPrices) {
        long belowSma = currentPrices.entrySet().stream()
                .filter(e -> {
                    Deque<Double> sw = shortWindows.get(e.getKey());
                    if (sw == null || sw.size() < SMA_SHORT_SIZE) return false;
                    double sma = sw.stream().mapToDouble(Double::doubleValue).average().orElse(0);
                    return (e.getValue() - sma) / sma * 100 < -1.0;
                }).count();
        return belowSma >= currentPrices.size() * 0.7;
    }

    // ===================== SCHEDULED =====================

    @Scheduled(fixedDelay = 60000)
    public void updateKlines() {
        symbolMapper.getSymbols().forEach((binanceSymbol, whitebitSymbol) -> {
            try {
                List<double[]> candles = fetchKlines(whitebitSymbol, 2);
                if (candles.size() < 2) return;

                double closePrice = candles.get(candles.size() - 2)[2];

                Deque<Double> shortWindow = shortWindows.get(binanceSymbol);
                Deque<Double> longWindow  = longWindows.get(binanceSymbol);

                if (shortWindow != null) {
                    shortWindow.addLast(closePrice);
                    if (shortWindow.size() > SMA_SHORT_SIZE) shortWindow.pollFirst();
                }
                if (longWindow != null) {
                    longWindow.addLast(closePrice);
                    if (longWindow.size() > SMA_LONG_SIZE) longWindow.pollFirst();
                }
            } catch (Exception e) {
                log.error("Kline update error for {}", whitebitSymbol, e);
            }
        });
    }

    // ===================== HELPERS =====================

    private List<double[]> fetchKlines(String whitebitSymbol, int limit) throws Exception {
        String url = "https://whitebit.com/api/v1/public/kline"
                + "?market=" + whitebitSymbol
                + "&interval=1m&limit=" + limit;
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
}
