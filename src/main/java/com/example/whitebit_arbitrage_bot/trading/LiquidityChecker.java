package com.example.whitebit_arbitrage_bot.trading;

import com.example.whitebit_arbitrage_bot.model.OrderBookData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class LiquidityChecker {

    private static final long CACHE_MS = 1000;

    private final ObjectMapper mapper = new ObjectMapper();

    private final Map<String, OrderBookData> cache     = new ConcurrentHashMap<>();
    private final Map<String, Long>          cacheTime = new ConcurrentHashMap<>();

    public OrderBookData getOrderBook(String whitebitSymbol) {
        Long lastFetch = cacheTime.get(whitebitSymbol);
        if (lastFetch != null && System.currentTimeMillis() - lastFetch < CACHE_MS) {
            return cache.get(whitebitSymbol);
        }
        OrderBookData data = fetchOrderBook(whitebitSymbol);
        if (data != null) {
            cache.put(whitebitSymbol, data);
            cacheTime.put(whitebitSymbol, System.currentTimeMillis());
        }
        return data;
    }

    private OrderBookData fetchOrderBook(String whitebitSymbol) {
        try {
            String url = "https://whitebit.com/api/v4/public/orderbook/"
                    + whitebitSymbol + "?limit=20";
            JsonNode root = mapper.readTree(get(url));

            JsonNode asksNode = root.path("asks");
            JsonNode bidsNode = root.path("bids");
            if (asksNode.isMissingNode() || bidsNode.isMissingNode()) return null;

            List<BigDecimal[]> asks = parseOrders(asksNode);
            List<BigDecimal[]> bids = parseOrders(bidsNode);
            if (asks.isEmpty() || bids.isEmpty()) return null;

            BigDecimal totalAskUsdt = BigDecimal.ZERO;
            for (BigDecimal[] order : asks) {
                totalAskUsdt = totalAskUsdt.add(
                        order[0].multiply(order[1]).setScale(8, RoundingMode.HALF_UP));
            }

            return new OrderBookData(asks.get(0)[0], bids.get(0)[0], totalAskUsdt, asks, bids);

        } catch (Exception e) {
            log.error("OrderBook fetch error for {}", whitebitSymbol, e);
            return null;
        }
    }

    public BigDecimal calcEffectivePrice(List<BigDecimal[]> asks, BigDecimal capitalUsdt) {
        if (asks == null || asks.isEmpty()) return null;
        if (capitalUsdt == null) return asks.get(0)[0];

        BigDecimal remaining  = capitalUsdt;
        BigDecimal totalCoins = BigDecimal.ZERO;
        BigDecimal totalSpent = BigDecimal.ZERO;

        for (BigDecimal[] order : asks) {
            BigDecimal price     = order[0];
            BigDecimal available = order[1];
            BigDecimal orderUsdt = price.multiply(available).setScale(8, RoundingMode.HALF_UP);

            if (remaining.compareTo(orderUsdt) <= 0) {
                totalCoins = totalCoins.add(remaining.divide(price, 8, RoundingMode.HALF_UP));
                totalSpent = totalSpent.add(remaining);
                break;
            } else {
                totalCoins = totalCoins.add(available);
                totalSpent = totalSpent.add(orderUsdt);
                remaining  = remaining.subtract(orderUsdt);
            }
        }

        if (totalCoins.compareTo(BigDecimal.ZERO) == 0) return null;
        return totalSpent.divide(totalCoins, 8, RoundingMode.HALF_UP);
    }

    public BigDecimal calcEffectiveBidPrice(List<BigDecimal[]> bids, BigDecimal coinsAmount) {
        if (bids == null || bids.isEmpty()) return null;
        if (coinsAmount == null) return bids.get(0)[0];

        BigDecimal remaining     = coinsAmount;
        BigDecimal totalReceived = BigDecimal.ZERO;
        BigDecimal totalSold     = BigDecimal.ZERO;

        for (BigDecimal[] order : bids) {
            BigDecimal price     = order[0];
            BigDecimal available = order[1];

            if (remaining.compareTo(available) <= 0) {
                totalReceived = totalReceived.add(remaining.multiply(price));
                totalSold     = totalSold.add(remaining);
                break;
            } else {
                totalReceived = totalReceived.add(available.multiply(price));
                totalSold     = totalSold.add(available);
                remaining     = remaining.subtract(available);
            }
        }

        if (totalSold.compareTo(BigDecimal.ZERO) == 0) return null;
        return totalReceived.divide(totalSold, 8, RoundingMode.HALF_UP);
    }

    private List<BigDecimal[]> parseOrders(JsonNode array) {
        List<BigDecimal[]> orders = new ArrayList<>();
        for (JsonNode entry : array) {
            if (!entry.isArray() || entry.size() < 2) continue;
            try {
                orders.add(new BigDecimal[]{
                        new BigDecimal(entry.get(0).asText()),
                        new BigDecimal(entry.get(1).asText())
                });
            } catch (NumberFormatException ignored) {}
        }
        return orders;
    }

    private String get(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(3000);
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
