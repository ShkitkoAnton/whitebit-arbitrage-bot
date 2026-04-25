package com.example.whitebit_arbitrage_bot.watcher;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import com.example.whitebit_arbitrage_bot.trading.MeanReversionTrader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.springframework.stereotype.Component;

import java.net.URI;

@Slf4j
@Component
public class WhitebitWebSocketWatcher {

    private final MeanReversionTrader meanReversionTrader;
    private final SymbolMapper        symbolMapper;
    private final ObjectMapper        mapper = new ObjectMapper();
    private WebSocketClient           client;

    public WhitebitWebSocketWatcher(MeanReversionTrader meanReversionTrader,
                                    SymbolMapper symbolMapper) {
        this.meanReversionTrader = meanReversionTrader;
        this.symbolMapper        = symbolMapper;
    }

    @PostConstruct
    public void connect() {
        try {
            client = new WebSocketClient(new URI("wss://api.whitebit.com/ws")) {

                @Override
                public void onOpen(ServerHandshake handshake) {
                    log.info("[WhiteBit WS] Connected");

                    StringBuilder params = new StringBuilder("[");
                    symbolMapper.getSymbols().values()
                            .forEach(s -> params.append("\"").append(s).append("\","));
                    if (params.charAt(params.length() - 1) == ',')
                        params.setLength(params.length() - 1);
                    params.append("]");

                    send(String.format(
                            "{\"id\":1,\"method\":\"lastprice_subscribe\",\"params\":%s}",
                            params));
                    log.debug("[WhiteBit WS] Subscribed to {} symbols",
                            symbolMapper.getSymbols().size());
                }

                @Override
                public void onMessage(String message) {
                    try {
                        JsonNode root = mapper.readTree(message);
                        if (!"lastprice_update".equals(root.path("method").asText())) return;

                        JsonNode params = root.path("params");
                        if (!params.isArray() || params.size() < 2) return;

                        String whitebitSymbol = params.get(0).asText();
                        double price          = params.get(1).asDouble();

                        String binanceSymbol = symbolMapper.toBinance(whitebitSymbol);
                        if (binanceSymbol == null) return;

                        meanReversionTrader.onTick(binanceSymbol, price);

                    } catch (Exception e) {
                        log.error("[WhiteBit WS] Message processing error", e);
                    }
                }

                @Override
                public void onClose(int code, String reason, boolean remote) {
                    log.warn("[WhiteBit WS] Closed: {}", reason);
                    new Thread(() -> {
                        try {
                            Thread.sleep(5000);
                            log.info("[WhiteBit WS] Reconnecting...");
                            reconnect();
                        } catch (Exception e) {
                            log.error("[WhiteBit WS] Reconnection failed", e);
                        }
                    }).start();
                }

                @Override
                public void onError(Exception ex) {
                    log.error("[WhiteBit WS] Error", ex);
                }
            };

            client.connect();

        } catch (Exception e) {
            log.error("[WhiteBit WS] Connection failed", e);
        }
    }
}
