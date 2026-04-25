package com.example.whitebit_arbitrage_bot.analysis;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;

@Slf4j
public class PairFinder implements CommandLineRunner {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SymbolMapper symbolMapper;

    public PairFinder(SymbolMapper symbolMapper) {
        this.symbolMapper = symbolMapper;
    }

    @Override
    public void run(String... args) throws Exception {
        log.info("Looking for common pairs...");

        Set<String> whitebitPairs = getWhitebitPairs();
        Set<String> binancePairs  = getBinancePairs();

        log.info("WhiteBit USDT pairs: {}", whitebitPairs.size());
        log.info("Binance USDT pairs:  {}", binancePairs.size());

        Set<String> common = new HashSet<>(binancePairs);
        common.retainAll(whitebitPairs);
        common.removeAll(symbolMapper.getSymbols().keySet());

        log.info("New common pairs: {}", common.size());
        common.stream().sorted().forEach(p -> log.info("  {}", p));
    }

    private Set<String> getWhitebitPairs() throws Exception {
        JsonNode root = mapper.readTree(get("https://whitebit.com/api/v4/public/ticker"));
        Set<String> pairs = new HashSet<>();
        root.fieldNames().forEachRemaining(key -> {
            if (key.endsWith("_USDT") && !key.contains("PERP")) {
                pairs.add(key.replace("_USDT", "USDT"));
            }
        });
        return pairs;
    }

    private Set<String> getBinancePairs() throws Exception {
        JsonNode root = mapper.readTree(get("https://api.binance.com/api/v3/exchangeInfo"));
        Set<String> pairs = new HashSet<>();
        for (JsonNode sym : root.path("symbols")) {
            String symbol = sym.path("symbol").asText();
            if (symbol.endsWith("USDT")) pairs.add(symbol);
        }
        return pairs;
    }

    private String get(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream()));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();
        return sb.toString();
    }
}
